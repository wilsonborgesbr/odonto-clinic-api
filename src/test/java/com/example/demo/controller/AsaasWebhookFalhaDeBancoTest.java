package com.example.demo.controller;

import com.example.demo.enums.CicloAssinaturaEnum;
import com.example.demo.enums.PlanoEnum;
import com.example.demo.enums.RoleEnum;
import com.example.demo.enums.StatusAssinaturaEnum;
import com.example.demo.model.AsaasWebhookEvento;
import com.example.demo.model.Assinatura;
import com.example.demo.model.Clinica;
import com.example.demo.model.User;
import com.example.demo.util.FusoBrasil;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIf;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.UpdateDefinition;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;

import java.time.Clock;
import java.time.Instant;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.doThrow;

/**
 * O Mongo cai no meio do webhook e nem o ERRO consegue ser gravado: o evento fica PROCESSANDO e o Asaas recebe 500.
 * Na reentrega de 30s o evento tem de ser processado (não respondido como já concluído), senão o pagamento se perde.
 */
@SpringBootTest(properties = {"spring.mongodb.uri=mongodb://localhost:27017/tmp_teste_asaas_webhook_falha",
        "asaas.webhook-token=" + AssinaturaTestBase.TOKEN_WEBHOOK})
@AutoConfigureMockMvc
@EnabledIf("com.example.demo.controller.AssinaturaTestBase#mongoLocalDisponivel")
class AsaasWebhookFalhaDeBancoTest extends AssinaturaTestBase {

    private static final String SUSPENSA = "O acesso do consultório está suspenso por pendência financeira. Regularize a fatura para voltar a usar o sistema.";

    @MockitoSpyBean MongoTemplate mongoEspiao;

    /** O repositório grava pelo MongoTemplate: a próxima gravação de assinatura falha como se o banco tivesse caído. */
    private void falharUmaGravacaoDaAssinatura() {
        doThrow(new DataAccessResourceFailureException("Mongo fora")).doCallRealMethod()
                .when(mongoEspiao).save(any(Assinatura.class), anyString());
    }

    private void em(Instant instante) {
        relogio.usar(Clock.fixed(instante, FusoBrasil.ZONA));
    }

    @Test
    void pagamentoQueFalhouNoBancoEAplicadoNaReentregaDe30s() throws Exception {
        Clinica c = clinica();
        String sub = "sub_" + UUID.randomUUID();
        assinatura(c, b -> b.status(StatusAssinaturaEnum.INADIMPLENTE).plano(PlanoEnum.PRO).ciclo(CicloAssinaturaEnum.MENSAL)
                .asaasCustomerId("cus_" + c.getId()).asaasSubscriptionId(sub).acessoPagoAte(HOJE.minusDays(10))
                .atrasadoDesde(HOJE.minusDays(10)));
        User dono = usuario(c, RoleEnum.PROPRIETARIO);
        erro(get("/api/pacientes", dono), 402, SUSPENSA);

        Instant t0 = HOJE.atTime(12, 0).atZone(FusoBrasil.ZONA).toInstant();
        em(t0);
        String eventId = "evt_" + UUID.randomUUID();
        String corpo = evento(eventId, "PAYMENT_RECEIVED", pagamento("pay_" + eventId, sub, "cus_" + c.getId(),
                HOJE.minusDays(10), HOJE));

        falharUmaGravacaoDaAssinatura();
        doThrow(new DataAccessResourceFailureException("Mongo fora")).doCallRealMethod()
                .when(mongoEspiao).updateFirst(any(Query.class), any(UpdateDefinition.class), eq(AsaasWebhookEvento.class));

        assertEquals(500, webhook(corpo).getStatus());
        assertEquals(AsaasWebhookEvento.PROCESSANDO, eventoRepository.findByEventId(eventId).orElseThrow().getResultado());

        // Reenvio enquanto a primeira entrega ainda poderia estar rodando: recusa (o Asaas tenta de novo), nunca 200
        em(t0.plusSeconds(5));
        assertEquals(409, webhook(corpo).getStatus());
        erro(get("/api/pacientes", dono), 402, SUSPENSA);

        em(t0.plusSeconds(30));
        assertEquals(200, webhook(corpo).getStatus());
        assertEquals(AsaasWebhookEvento.PROCESSADO, eventoRepository.findByEventId(eventId).orElseThrow().getResultado());
        Assinatura a = de(c);
        assertEquals(StatusAssinaturaEnum.ATIVA, a.getStatus());
        assertEquals(HOJE.plusMonths(1), a.getAcessoPagoAte());
        assertEquals(200, get("/api/pacientes", dono).getStatus());

        Long versao = a.getVersion();
        em(t0.plusSeconds(210));
        assertEquals(200, webhook(corpo).getStatus());
        assertEquals(versao, de(c).getVersion(), "concluído: a reentrega não reaplica");
    }

    @Test
    void falhaQueConsegueMarcarErro_ReprocessadaNaPrimeiraReentrega() throws Exception {
        Clinica c = clinica();
        String sub = "sub_" + UUID.randomUUID();
        ativa(c, PlanoEnum.PRO, CicloAssinaturaEnum.MENSAL, sub, HOJE.minusDays(1));
        String eventId = "evt_" + UUID.randomUUID();
        String corpo = evento(eventId, "PAYMENT_RECEIVED", pagamento("pay_" + eventId, sub, "cus_" + c.getId(), HOJE, HOJE));

        falharUmaGravacaoDaAssinatura();
        assertEquals(500, webhook(corpo).getStatus());
        assertEquals(AsaasWebhookEvento.ERRO, eventoRepository.findByEventId(eventId).orElseThrow().getResultado());

        assertEquals(200, webhook(corpo).getStatus());
        assertEquals(HOJE.plusMonths(1), de(c).getAcessoPagoAte());
        assertEquals(AsaasWebhookEvento.PROCESSADO, eventoRepository.findByEventId(eventId).orElseThrow().getResultado());
    }

    /**
     * Duas entregas ao mesmo tempo: a segunda tenta retomar enquanto a primeira ainda está PROCESSANDO (não retoma) e,
     * antes de ela ler o registro, a primeira falha e marca ERRO. A segunda não pode responder 200 como se estivesse concluído.
     */
    @Test
    void erroGravadoNoMeioDaCorrida_NaoERespondidoComoConcluido() throws Exception {
        Clinica c = clinica();
        String sub = "sub_" + UUID.randomUUID();
        ativa(c, PlanoEnum.PRO, CicloAssinaturaEnum.MENSAL, sub, HOJE.minusDays(1));
        String eventId = "evt_" + UUID.randomUUID();
        String corpo = evento(eventId, "PAYMENT_RECEIVED", pagamento("pay_" + eventId, sub, "cus_" + c.getId(), HOJE, HOJE));
        eventoRepository.save(AsaasWebhookEvento.builder().eventId(eventId).resultado(AsaasWebhookEvento.ERRO)
                .recebidoEm(relogio.agora()).build());

        // A tentativa de retomar perde a corrida (viu PROCESSANDO); quando lê o registro, ele já está em ERRO
        doReturn(null).doCallRealMethod().when(mongoEspiao)
                .findAndModify(any(Query.class), any(UpdateDefinition.class), eq(AsaasWebhookEvento.class));
        assertEquals(409, webhook(corpo).getStatus());
        assertEquals(HOJE.minusDays(1), de(c).getAcessoPagoAte());

        assertEquals(200, webhook(corpo).getStatus(), "a reentrega retoma o ERRO");
        assertEquals(HOJE.plusMonths(1), de(c).getAcessoPagoAte());
        assertEquals(AsaasWebhookEvento.PROCESSADO, eventoRepository.findByEventId(eventId).orElseThrow().getResultado());
    }
}
