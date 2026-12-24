package com.example.demo.asaasfinanceiro;

import com.example.demo.dto.AsaasFinanceiroDTOs;
import com.example.demo.enums.AmbienteAsaasEnum;
import com.example.demo.model.AsaasFinanceiroConexao;
import com.example.demo.enums.RoleEnum;
import com.example.demo.model.User;
import com.example.demo.repository.AsaasFinanceiroConexaoRepository;
import com.example.demo.service.RateLimitService;
import org.junit.jupiter.api.Test;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.web.server.ResponseStatusException;

import java.util.Base64;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;

/** Sem a URL pública do webhook não dá para conectar: 503 antes de qualquer chamada ao Asaas ou ao banco. */
class ConexaoAsaasFinanceiroServiceTest {

    @Test
    void semUrlPublicaDoWebhook_Conectar503SemTocarEmNada() {
        AsaasFinanceiroConexaoRepository repository = mock(AsaasFinanceiroConexaoRepository.class);
        AsaasClinicaClient client = mock(AsaasClinicaClient.class);
        RateLimitService rateLimit = mock(RateLimitService.class);
        CriptografiaAsaasFinanceiro cripto = new CriptografiaAsaasFinanceiro(Base64.getEncoder().encodeToString(new byte[32]));
        ConexaoAsaasFinanceiroService service = new ConexaoAsaasFinanceiroService(repository, mock(MongoTemplate.class),
                client, cripto, new AsaasFinanceiroProperties(AmbienteAsaasEnum.PRODUCAO, "  ", 2000), rateLimit, Runnable::run,
                mock(com.example.demo.service.DenominacaoService.class));
        User dono = User.builder().id("u1").clinicaId("c1").role(RoleEnum.PROPRIETARIO).build();

        ResponseStatusException e = assertThrows(ResponseStatusException.class,
                () -> service.conectar(dono, "$aact_prod_chave_qualquer_com_tamanho"));

        assertEquals(503, e.getStatusCode().value());
        verifyNoInteractions(repository, client, rateLimit);
    }

    @Test
    void toStringDoPedidoEDoDocumentoNaoMostraSegredos() {
        String chave = "$aact_prod_chave_que_nao_pode_ir_para_log";
        assertFalse(new AsaasFinanceiroDTOs.ConectarRequest(chave).toString().contains(chave));
        String doc = AsaasFinanceiroConexao.builder().clinicaId("c1").apiKeyEncrypted("v1.CHAVECIFRADA")
                .webhookTokenEncrypted("v1.TOKENCIFRADO").apiKeyUltimos4("1234").build().toString();
        assertFalse(doc.contains("CHAVECIFRADA") || doc.contains("TOKENCIFRADO"), doc);
    }

    @Test
    void urlDoWebhookSemBarraDuplicada() {
        assertEquals("https://api.bokka.com.br/api/public/webhooks/asaas-financeiro/c1",
                new AsaasFinanceiroProperties(AmbienteAsaasEnum.PRODUCAO, " https://api.bokka.com.br/ ", 1).urlWebhook("c1"));
    }
}
