package com.example.demo.controller;

import com.example.demo.asaas.AsaasProperties;
import com.example.demo.enums.CicloAssinaturaEnum;
import com.example.demo.enums.PlanoEnum;
import com.example.demo.enums.RoleEnum;
import com.example.demo.enums.StatusAssinaturaEnum;
import com.example.demo.model.AsaasCobranca;
import com.example.demo.model.AsaasWebhookEvento;
import com.example.demo.model.Assinatura;
import com.example.demo.model.Clinica;
import com.example.demo.model.GoogleCalendarConexao;
import com.example.demo.enums.SyncStatusGoogleEnum;
import com.example.demo.repository.GoogleCalendarConexaoRepository;
import com.example.demo.model.User;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIf;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.util.ReflectionTestUtils;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.timeout;
import static org.mockito.Mockito.verify;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.request;

/**
 * Checklist da seção 10 (itens 5 e 6): autenticação do webhook, idempotência por evento, guarda de ordem por
 * cobrança, prazo pago determinístico e efeito de cada evento no acesso. Banco temporário próprio.
 */
@SpringBootTest(properties = {"spring.mongodb.uri=mongodb://localhost:27017/tmp_teste_asaas_webhook",
        "asaas.webhook-token=" + AssinaturaTestBase.TOKEN_WEBHOOK})
@AutoConfigureMockMvc
@EnabledIf("com.example.demo.controller.AssinaturaTestBase#mongoLocalDisponivel")
class AsaasWebhookIntegracaoTest extends AssinaturaTestBase {

    private static final String SUSPENSA = "O acesso do consultório está suspenso por pendência financeira. Regularize a fatura para voltar a usar o sistema.";
    private static final String CANCELADA = "A assinatura deste consultório está cancelada. Assine um plano para reativar o acesso.";

    @Autowired AsaasProperties asaasProperties;
    @Autowired GoogleCalendarConexaoRepository conexaoRepository;

    private record Cenario(Clinica clinica, User dono, String sub, String customer) {}

    /** Clínica ATIVA no Pro mensal, pago até {@code pagoAte}. */
    private Cenario ativa(LocalDate pagoAte) {
        Clinica c = clinica();
        String sub = "sub_" + UUID.randomUUID();
        Assinatura a = ativa(c, PlanoEnum.PRO, CicloAssinaturaEnum.MENSAL, sub, pagoAte);
        return new Cenario(c, usuario(c, RoleEnum.PROPRIETARIO), sub, a.getAsaasCustomerId());
    }

    private static String id() {
        return "evt_" + UUID.randomUUID();
    }

    private void ok(String corpo) throws Exception {
        MockHttpServletResponse r = webhook(corpo);
        assertEquals(200, r.getStatus(), r.getContentAsString());
    }

    private String resultado(String eventId) {
        return eventoRepository.findByEventId(eventId).orElseThrow().getResultado();
    }

    // ───────────── 5. segurança ─────────────

    @Test
    void semTokenOuTokenErrado_401_SemGravarNada() throws Exception {
        Cenario s = ativa(HOJE.plusDays(5));
        String eventId = id();
        String corpo = evento(eventId, "PAYMENT_OVERDUE", pagamento("pay_x" + eventId, s.sub(), s.customer(), HOJE, null));

        assertEquals(401, mvc.perform(request(HttpMethod.POST, "/api/public/webhooks/asaas")
                .contentType(MediaType.APPLICATION_JSON).content(corpo)).andReturn().getResponse().getStatus());
        for (String errado : List.of("x", TOKEN_WEBHOOK + "x", TOKEN_WEBHOOK.substring(1), "", asaasProperties.apiKey())) {
            assertEquals(401, mvc.perform(request(HttpMethod.POST, "/api/public/webhooks/asaas")
                    .contentType(MediaType.APPLICATION_JSON).header("asaas-access-token", errado).content(corpo))
                    .andReturn().getResponse().getStatus(), errado);
        }
        assertTrue(eventoRepository.findByEventId(eventId).isEmpty());
        assertEquals(StatusAssinaturaEnum.ATIVA, de(s.clinica()).getStatus());
    }

    @Test
    void segredoNaoConfiguradoNoServidor_503() throws Exception {
        String original = asaasProperties.webhookToken();
        ReflectionTestUtils.setField(asaasProperties, "webhookToken", "");
        try {
            assertEquals(503, webhook(evento(id(), "PAYMENT_CREATED", "{}")).getStatus());
            assertEquals(503, mvc.perform(request(HttpMethod.POST, "/api/public/webhooks/asaas")
                    .contentType(MediaType.APPLICATION_JSON).header("asaas-access-token", "").content("{}"))
                    .andReturn().getResponse().getStatus());
        } finally {
            ReflectionTestUtils.setField(asaasProperties, "webhookToken", original);
        }
    }

    @Test
    void corpoInvalidoOuSemId_400() throws Exception {
        assertEquals(400, webhook("{nao é json").getStatus());
        assertEquals(400, webhook("{\"event\":\"PAYMENT_CREATED\"}").getStatus());
        assertEquals(400, webhook("{\"id\":\"evt_1\"}").getStatus());
        assertEquals(400, webhook("").getStatus());
    }

    // ───────────── 6. idempotência e ordem ─────────────

    @Test
    void mesmoEventoDuasVezes_SegundaNaoMudaNada() throws Exception {
        Cenario s = ativa(HOJE.minusDays(1));
        String eventId = id();
        String corpo = evento(eventId, "PAYMENT_RECEIVED", pagamento("pay_" + eventId, s.sub(), s.customer(), HOJE, HOJE));

        ok(corpo);
        Assinatura depois = de(s.clinica());
        assertEquals(HOJE.plusMonths(1), depois.getAcessoPagoAte());
        ok(corpo);
        assertEquals(depois.getVersion(), de(s.clinica()).getVersion());
        assertEquals(1, eventoRepository.findAll().stream().filter(e -> e.getEventId().equals(eventId)).count());
        assertEquals(AsaasWebhookEvento.PROCESSADO, resultado(eventId));

        // Um evento que regrava a assinatura a cada processamento: a reentrega não pode passar do registro do evento
        String criada = id();
        String corpoCriada = evento(criada, "PAYMENT_CREATED", pagamento("pay_" + criada, s.sub(), s.customer(), HOJE.plusMonths(1), null));
        ok(corpoCriada);
        Long versao = de(s.clinica()).getVersion();
        ok(corpoCriada);
        ok(corpoCriada);
        assertEquals(versao, de(s.clinica()).getVersion());
    }

    @Test
    void mesmoEventoAoMesmoTempo_AplicadoUmaVez() throws Exception {
        Cenario s = ativa(HOJE.minusDays(1));
        String eventId = id();
        String corpo = evento(eventId, "PAYMENT_CONFIRMED", pagamento("pay_" + eventId, s.sub(), s.customer(), HOJE, HOJE));
        ExecutorService pool = Executors.newFixedThreadPool(6);
        try {
            List<Callable<Integer>> envios = new ArrayList<>();
            for (int i = 0; i < 6; i++) {
                envios.add(() -> webhook(corpo).getStatus());
            }
            for (Future<Integer> f : pool.invokeAll(envios)) {
                int status = f.get();
                assertTrue(status == 200 || status == 409, "200 (aplicado ou já concluído) ou 409 (outra entrega processando): " + status);
            }
        } finally {
            pool.shutdownNow();
        }
        Assinatura a = de(s.clinica());
        assertEquals(HOJE.plusMonths(1), a.getAcessoPagoAte());
        assertEquals(StatusAssinaturaEnum.ATIVA, a.getStatus());
        assertEquals(1, a.getVersion() - 0, "uma gravação só depois da criação");
    }

    @Test
    void confirmadoDepoisRecebido_NaoSomaDoisMeses() throws Exception {
        Cenario s = ativa(HOJE.minusDays(1));
        String pay = "pay_" + UUID.randomUUID();
        LocalDate vencimento = HOJE.minusDays(2);

        ok(evento(id(), "PAYMENT_CONFIRMED", pagamento(pay, s.sub(), s.customer(), vencimento, HOJE, new BigDecimal("119.90"), "CREDIT_CARD")));
        Assinatura confirmada = de(s.clinica());
        assertEquals(HOJE.plusMonths(1), confirmada.getAcessoPagoAte(), "base = data do pagamento (depois do vencimento)");
        AsaasCobranca confirmadaLocal = cobrancaRepository.findByAsaasPaymentId(pay).orElseThrow();
        assertEquals("CONFIRMED", confirmadaLocal.getStatus());

        // O recebimento do cartão chega 30 dias depois, com outra data de liquidação: o prazo não muda
        hoje(HOJE.plusDays(30));
        ok(evento(id(), "PAYMENT_RECEIVED", pagamento(pay, s.sub(), s.customer(), vencimento, HOJE, new BigDecimal("119.90"), "CREDIT_CARD")
                .replace("}", ",\"paymentDate\":\"" + HOJE.plusDays(30) + "\"}")));
        Assinatura recebida = de(s.clinica());
        assertEquals(HOJE.plusMonths(1), recebida.getAcessoPagoAte());
        AsaasCobranca recebidaLocal = cobrancaRepository.findByAsaasPaymentId(pay).orElseThrow();
        assertEquals("RECEIVED", recebidaLocal.getStatus());
        assertEquals(confirmadaLocal.getPaidAt(), recebidaLocal.getPaidAt(), "a confirmação não é refeita");
        assertEquals(confirmada.getVersion(), recebida.getVersion(), "a assinatura não é regravada");
        assertEquals("CREDIT_CARD", recebida.getBillingTypeAtual());
        assertEquals(pay, recebida.getUltimoAsaasPaymentId());
    }

    @Test
    void pagoAntesDoVencimentoMantemODiaDaCobranca_AnualSomaUmAno() throws Exception {
        Clinica c = clinica();
        String sub = "sub_" + UUID.randomUUID();
        Assinatura a = ativa(c, PlanoEnum.MASTER, CicloAssinaturaEnum.ANUAL, sub, HOJE.plusDays(3));
        LocalDate vencimento = HOJE.plusDays(3);
        ok(evento(id(), "PAYMENT_RECEIVED", pagamento("pay_" + UUID.randomUUID(), sub, a.getAsaasCustomerId(), vencimento, HOJE)));
        assertEquals(vencimento.plusYears(1), de(c).getAcessoPagoAte());
    }

    @Test
    void atrasoDepoisDoPagamentoDaMesmaCobranca_Ignorado() throws Exception {
        Cenario s = ativa(HOJE.minusDays(1));
        String pay = "pay_" + UUID.randomUUID();
        ok(evento(id(), "PAYMENT_RECEIVED", pagamento(pay, s.sub(), s.customer(), HOJE.minusDays(1), HOJE)));
        String atraso = id();
        ok(evento(atraso, "PAYMENT_OVERDUE", pagamento(pay, s.sub(), s.customer(), HOJE.minusDays(1), null)));

        assertEquals(AsaasWebhookEvento.IGNORADO_FORA_DE_ORDEM, resultado(atraso));
        assertEquals(StatusAssinaturaEnum.ATIVA, de(s.clinica()).getStatus());
        assertEquals("RECEIVED", cobrancaRepository.findByAsaasPaymentId(pay).orElseThrow().getStatus());
    }

    @Test
    void atrasoDaCarenciaAoBloqueioERegularizacao() throws Exception {
        Cenario s = ativa(HOJE);
        String pay = "pay_" + UUID.randomUUID();
        hoje(HOJE.plusDays(1));
        ok(evento(id(), "PAYMENT_OVERDUE", pagamento(pay, s.sub(), s.customer(), HOJE, null)));
        Assinatura a = de(s.clinica());
        assertEquals(StatusAssinaturaEnum.INADIMPLENTE, a.getStatus());
        assertEquals(HOJE, a.getAtrasadoDesde());
        assertEquals("https://sandbox.asaas.com/i/" + pay, a.getUltimaInvoiceUrl());

        for (int dia = 1; dia <= 5; dia++) {
            hoje(HOJE.plusDays(dia));
            assertEquals(200, get("/api/pacientes", s.dono()).getStatus(), "carência, dia " + dia);
        }
        assertEquals(0, json(get("/api/assinatura", s.dono())).get("diasRestantesCarencia").asInt(), "último dia da carência");
        hoje(HOJE.plusDays(6));
        erro(get("/api/pacientes", s.dono()), 402, SUSPENSA);
        assertEquals("SUSPENSA", json(get("/api/assinatura", s.dono())).get("status").asString());
        assertEquals("https://sandbox.asaas.com/i/" + pay, json(get("/api/assinatura", s.dono())).get("ultimaInvoiceUrl").asString());

        ok(evento(id(), "PAYMENT_RECEIVED", pagamento(pay, s.sub(), s.customer(), HOJE, HOJE.plusDays(6))));
        assertEquals(200, get("/api/pacientes", s.dono()).getStatus());
        Assinatura regularizada = de(s.clinica());
        assertEquals(StatusAssinaturaEnum.ATIVA, regularizada.getStatus());
        assertNull(regularizada.getAtrasadoDesde());
        assertNull(regularizada.getUltimaInvoiceUrl());
        assertEquals(HOJE.plusDays(6).plusMonths(1), regularizada.getAcessoPagoAte());
    }

    @Test
    void confirmacaoAtrasadaDeUmaCobrancaMaisAntiga_NaoTiraDaInadimplencia() throws Exception {
        Cenario s = ativa(HOJE);
        ok(evento(id(), "PAYMENT_OVERDUE", pagamento("pay_fev" + s.sub(), s.sub(), s.customer(), HOJE, null)));
        ok(evento(id(), "PAYMENT_CONFIRMED", pagamento("pay_jan" + s.sub(), s.sub(), s.customer(), HOJE.minusMonths(1), HOJE.minusMonths(1))));
        Assinatura a = de(s.clinica());
        assertEquals(StatusAssinaturaEnum.INADIMPLENTE, a.getStatus());
        assertEquals(HOJE, a.getAtrasadoDesde());
    }

    @Test
    void estornoOuChargebackDaCobrancaVigente_BloqueiaNaHora() throws Exception {
        for (String tipo : List.of("PAYMENT_REFUNDED", "PAYMENT_CHARGEBACK_REQUESTED")) {
            Cenario s = ativa(HOJE.minusDays(1));
            String pay = "pay_" + UUID.randomUUID();
            ok(evento(id(), "PAYMENT_RECEIVED", pagamento(pay, s.sub(), s.customer(), HOJE, HOJE)));
            assertEquals(200, get("/api/pacientes", s.dono()).getStatus());

            ok(evento(id(), tipo, pagamento(pay, s.sub(), s.customer(), HOJE, HOJE)));
            erro(get("/api/pacientes", s.dono()), 402, SUSPENSA);
            Assinatura a = de(s.clinica());
            assertEquals(StatusAssinaturaEnum.SUSPENSA, a.getStatus(), tipo);
            assertEquals(HOJE.minusDays(1), a.getAcessoPagoAte());

            // Confirmação da mesma cobrança chegando depois do estorno não devolve o acesso
            String tardia = id();
            ok(evento(tardia, "PAYMENT_CONFIRMED", pagamento(pay, s.sub(), s.customer(), HOJE, HOJE)));
            assertEquals(AsaasWebhookEvento.IGNORADO_FORA_DE_ORDEM, resultado(tardia));
            erro(get("/api/pacientes", s.dono()), 402, SUSPENSA);

            // A cobrança seguinte paga regulariza
            ok(evento(id(), "PAYMENT_RECEIVED", pagamento("pay_" + UUID.randomUUID(), s.sub(), s.customer(), HOJE.plusMonths(1), HOJE)));
            assertEquals(200, get("/api/pacientes", s.dono()).getStatus(), tipo);
        }
    }

    @Test
    void estornoDeCobrancaAntiga_NaoMexeNoAcesso() throws Exception {
        Cenario s = ativa(HOJE.minusDays(1));
        String antiga = "pay_" + UUID.randomUUID();
        ok(evento(id(), "PAYMENT_RECEIVED", pagamento(antiga, s.sub(), s.customer(), HOJE.minusMonths(1), HOJE.minusMonths(1))));
        ok(evento(id(), "PAYMENT_RECEIVED", pagamento("pay_" + UUID.randomUUID(), s.sub(), s.customer(), HOJE, HOJE)));
        ok(evento(id(), "PAYMENT_REFUNDED", pagamento(antiga, s.sub(), s.customer(), HOJE.minusMonths(1), HOJE.minusMonths(1))));
        assertEquals(StatusAssinaturaEnum.ATIVA, de(s.clinica()).getStatus());
        assertEquals("REFUNDED", cobrancaRepository.findByAsaasPaymentId(antiga).orElseThrow().getStatus());
    }

    @Test
    void cancelarEDepoisSubscriptionDeleted_AcessoAteOFimDoPeriodo() throws Exception {
        Cenario s = ativa(HOJE.plusDays(12));
        assertEquals(200, chamar(HttpMethod.POST, "/api/assinatura/cancelar", s.dono(), null).getStatus());
        LocalDateTime agendadoEm = de(s.clinica()).getCancelamentoAgendadoEm();
        String evento = id();
        ok(eventoAssinatura(evento, "SUBSCRIPTION_DELETED", s.sub(), s.customer()));
        assertEquals(AsaasWebhookEvento.PROCESSADO, resultado(evento));
        Assinatura a = de(s.clinica());
        assertEquals(StatusAssinaturaEnum.CANCELAMENTO_AGENDADO, a.getStatus());
        assertEquals(agendadoEm, a.getCancelamentoAgendadoEm());

        hoje(HOJE.plusDays(12));
        assertEquals(200, get("/api/pacientes", s.dono()).getStatus());
        hoje(HOJE.plusDays(13));
        erro(get("/api/pacientes", s.dono()), 402, CANCELADA);
    }

    @Test
    void assinaturaInativadaPeloPainel_SemPeriodoPagoCancelaNaHora() throws Exception {
        Cenario comSaldo = ativa(HOJE.plusDays(3));
        ok(eventoAssinatura(id(), "SUBSCRIPTION_INACTIVATED", comSaldo.sub(), comSaldo.customer()));
        assertEquals(StatusAssinaturaEnum.CANCELAMENTO_AGENDADO, de(comSaldo.clinica()).getStatus());

        Cenario semSaldo = ativa(HOJE.minusDays(1));
        Assinatura atrasada = de(semSaldo.clinica());
        atrasada.setStatus(StatusAssinaturaEnum.INADIMPLENTE);
        atrasada.setAtrasadoDesde(HOJE.minusDays(2));
        atrasada.setUltimaInvoiceUrl("https://sandbox.asaas.com/i/velha");
        atrasada.setProximoVencimento(HOJE.plusDays(28));
        assinaturaRepository.save(atrasada);
        ok(eventoAssinatura(id(), "SUBSCRIPTION_DELETED", semSaldo.sub(), semSaldo.customer()));
        Assinatura encerrada = de(semSaldo.clinica());
        assertEquals(StatusAssinaturaEnum.CANCELADA, encerrada.getStatus());
        assertNull(encerrada.getAtrasadoDesde());
        assertNull(encerrada.getUltimaInvoiceUrl());
        assertNull(encerrada.getProximoVencimento());
        erro(get("/api/pacientes", semSaldo.dono()), 402, CANCELADA);
    }

    @Test
    void eventoDesconhecidoOuNaoTratado_200SemTravarAFila() throws Exception {
        Cenario s = ativa(HOJE.plusDays(3));
        String semDono = id();
        ok(evento(semDono, "PAYMENT_RECEIVED", pagamento("pay_" + UUID.randomUUID(), "sub_de_ninguem", "cus_de_ninguem", HOJE, HOJE)));
        assertEquals(AsaasWebhookEvento.IGNORADO_ASSINATURA_DESCONHECIDA, resultado(semDono));

        String doCliente = id();
        String avulsa = "pay_" + UUID.randomUUID();
        ok(evento(doCliente, "PAYMENT_RECEIVED", pagamento(avulsa, null, s.customer(), HOJE, HOJE)));
        AsaasWebhookEvento registrado = eventoRepository.findByEventId(doCliente).orElseThrow();
        assertEquals(AsaasWebhookEvento.IGNORADO_ASSINATURA_DESCONHECIDA, registrado.getResultado());
        assertEquals(s.clinica().getId(), registrado.getClinicaId());
        assertEquals(s.clinica().getId(), cobrancaRepository.findByAsaasPaymentId(avulsa).orElseThrow().getClinicaId());

        String naoTratado = id();
        ok(evento(naoTratado, "PAYMENT_AWAITING_RISK_ANALYSIS", pagamento("pay_" + UUID.randomUUID(), s.sub(), s.customer(), HOJE, null)));
        assertEquals(AsaasWebhookEvento.IGNORADO_EVENTO_NAO_TRATADO, resultado(naoTratado));

        Assinatura a = de(s.clinica());
        assertEquals(StatusAssinaturaEnum.ATIVA, a.getStatus());
        assertEquals(HOJE.plusDays(3), a.getAcessoPagoAte());
    }

    @Test
    void novaCobrancaDoCiclo_AtualizaFaturaEVencimento() throws Exception {
        Cenario s = ativa(HOJE.plusDays(3));
        String pay = "pay_" + UUID.randomUUID();
        ok(evento(id(), "PAYMENT_CREATED", pagamento(pay, s.sub(), s.customer(), HOJE.plusDays(3), null)));
        Assinatura a = de(s.clinica());
        assertEquals(HOJE.plusDays(3), a.getProximoVencimento());
        assertEquals("https://sandbox.asaas.com/i/" + pay, a.getUltimaInvoiceUrl());
        AsaasCobranca c = cobrancaRepository.findByAsaasPaymentId(pay).orElseThrow();
        assertEquals("PENDING", c.getStatus());
        assertEquals(PlanoEnum.PRO, c.getPlano());
        assertEquals(s.clinica().getId(), c.getClinicaId());

        // Criação chegando depois da confirmação não rebaixa a cobrança
        ok(evento(id(), "PAYMENT_RECEIVED", pagamento(pay, s.sub(), s.customer(), HOJE.plusDays(3), HOJE)));
        assertNull(de(s.clinica()).getUltimaInvoiceUrl(), "fatura paga sai do aviso");
        ok(evento(id(), "PAYMENT_CREATED", pagamento(pay, s.sub(), s.customer(), HOJE.plusDays(3), null)));
        assertEquals("RECEIVED", cobrancaRepository.findByAsaasPaymentId(pay).orElseThrow().getStatus());
        assertNull(de(s.clinica()).getUltimaInvoiceUrl());
        ok(evento(id(), "PAYMENT_DELETED", pagamento(pay, s.sub(), s.customer(), HOJE.plusDays(3), null)));
        assertEquals("RECEIVED", cobrancaRepository.findByAsaasPaymentId(pay).orElseThrow().getStatus());
    }

    // ───────────── checkout pendente ─────────────

    @Test
    void pagamentoDoCheckout_PromoveOPlanoERemoveAAssinaturaAntiga() throws Exception {
        Cenario s = ativa(HOJE.plusDays(10));
        Clinica c = s.clinica();
        Assinatura comPendente = de(c);
        comPendente.setAssinaturaPendenteTroca(Assinatura.CheckoutPendente.builder().asaasSubscriptionId("sub_nova" + c.getId())
                .plano(PlanoEnum.MASTER).ciclo(CicloAssinaturaEnum.ANUAL).asaasPaymentId("pay_nova" + c.getId())
                .invoiceUrl("https://sandbox.asaas.com/i/nova").vencimento(HOJE).criadaEm(LocalDateTime.now()).build());
        assinaturaRepository.save(comPendente);

        ok(evento(id(), "PAYMENT_CONFIRMED", pagamento("pay_nova" + c.getId(), "sub_nova" + c.getId(), s.customer(), HOJE, HOJE,
                new BigDecimal("2038.80"), "PIX")));
        Assinatura a = de(c);
        assertEquals(StatusAssinaturaEnum.ATIVA, a.getStatus());
        assertEquals(PlanoEnum.MASTER, a.getPlano());
        assertEquals(CicloAssinaturaEnum.ANUAL, a.getCiclo());
        assertEquals("sub_nova" + c.getId(), a.getAsaasSubscriptionId());
        assertNull(a.getAssinaturaPendenteTroca());
        assertEquals(HOJE.plusYears(1), a.getAcessoPagoAte());
        assertEquals(HOJE.plusYears(1), a.getProximoVencimento());
        verify(asaas, timeout(5000)).removerAssinatura(s.sub());

        // O aviso de remoção da antiga não mexe na assinatura nova
        String remocao = id();
        ok(eventoAssinatura(remocao, "SUBSCRIPTION_DELETED", s.sub(), s.customer()));
        assertEquals(AsaasWebhookEvento.IGNORADO_ASSINATURA_DESCONHECIDA, resultado(remocao));
        assertEquals(StatusAssinaturaEnum.ATIVA, de(c).getStatus());
    }

    @Test
    void contratarPlanoSemGoogle_PausaAsConexoesAtivasDaClinica() throws Exception {
        for (PlanoEnum plano : List.of(PlanoEnum.START, PlanoEnum.PRO)) {
            Clinica c = clinica();
            User dono = usuario(c, RoleEnum.PROPRIETARIO);
            User outro = usuario(c, RoleEnum.DENTISTA);
            assinatura(c, b -> b.status(StatusAssinaturaEnum.TRIAL).trialInicio(HOJE).trialFim(HOJE.plusDays(7)));
            for (User u : List.of(dono, outro)) {
                conexaoRepository.save(GoogleCalendarConexao.builder().clinicaId(c.getId()).userId(u.getId())
                        .syncStatus(SyncStatusGoogleEnum.ATIVO).build());
            }
            Clinica vizinha = clinica();
            GoogleCalendarConexao daVizinha = conexaoRepository.save(GoogleCalendarConexao.builder().clinicaId(vizinha.getId())
                    .userId("u-vizinha").syncStatus(SyncStatusGoogleEnum.ATIVO).build());

            JsonNodeCheckout checkout = checkout(dono, plano, CicloAssinaturaEnum.MENSAL);
            ok(evento(id(), "PAYMENT_CONFIRMED", pagamento(checkout.pay(), checkout.sub(), de(c).getAsaasCustomerId(), HOJE, HOJE)));

            SyncStatusGoogleEnum esperado = plano.googleAgenda() ? SyncStatusGoogleEnum.ATIVO : SyncStatusGoogleEnum.PAUSADO_PELO_DONO;
            conexaoRepository.findByClinicaId(c.getId()).forEach(x -> assertEquals(esperado, x.getSyncStatus(), plano.name()));
            assertEquals(SyncStatusGoogleEnum.ATIVO, conexaoRepository.findById(daVizinha.getId()).orElseThrow().getSyncStatus());
        }
    }

    @Test
    void cobrancaRegistradaSemPlano_GanhaPlanoECicloNoEventoSeguinte() throws Exception {
        Clinica c = clinica();
        User dono = usuario(c, RoleEnum.PROPRIETARIO);
        assinatura(c, b -> b.status(StatusAssinaturaEnum.TRIAL).trialInicio(HOJE).trialFim(HOJE.plusDays(7)));
        JsonNodeCheckout checkout = checkout(dono, PlanoEnum.PRO, CicloAssinaturaEnum.ANUAL);
        AsaasCobranca semPlano = cobrancaRepository.findByAsaasPaymentId(checkout.pay()).orElseThrow();
        semPlano.setPlano(null);
        semPlano.setCiclo(null);
        cobrancaRepository.save(semPlano);

        ok(evento(id(), "PAYMENT_CONFIRMED", pagamento(checkout.pay(), checkout.sub(), de(c).getAsaasCustomerId(), HOJE, HOJE)));
        AsaasCobranca depois = cobrancaRepository.findByAsaasPaymentId(checkout.pay()).orElseThrow();
        assertEquals(PlanoEnum.PRO, depois.getPlano());
        assertEquals(CicloAssinaturaEnum.ANUAL, depois.getCiclo());
    }

    @Test
    void pagamentoNoTesteGratis_DiasQueFaltavamViramBonus() throws Exception {
        Clinica c = clinica();
        User dono = usuario(c, RoleEnum.PROPRIETARIO);
        assinatura(c, b -> b.status(StatusAssinaturaEnum.TRIAL).trialInicio(HOJE).trialFim(HOJE.plusDays(7)));
        hoje(HOJE.plusDays(3));
        String sub = json(chamar(HttpMethod.POST, "/api/assinatura/assinar", dono, pedido(PlanoEnum.START, CicloAssinaturaEnum.MENSAL)))
                .get("subscriptionId").asString();
        Assinatura comPendente = de(c);
        String pay = comPendente.getAssinaturaPendenteTroca().getAsaasPaymentId();

        ok(evento(id(), "PAYMENT_RECEIVED", pagamento(pay, sub, comPendente.getAsaasCustomerId(), HOJE.plusDays(3), HOJE.plusDays(3),
                new BigDecimal("69.90"), "PIX")));
        Assinatura a = de(c);
        assertEquals(StatusAssinaturaEnum.ATIVA, a.getStatus());
        assertEquals(PlanoEnum.START, a.getPlano());
        assertEquals(HOJE.plusDays(3).plusMonths(1).plusDays(4), a.getAcessoPagoAte());
        verify(asaas, never()).removerAssinatura(sub);
        assertEquals("RECEIVED", cobrancaRepository.findByAsaasPaymentId(pay).orElseThrow().getStatus());
    }

    @Test
    void depoisDoTesteExpirado_PagamentoLiberaNaHora() throws Exception {
        Clinica c = clinica();
        User dono = usuario(c, RoleEnum.PROPRIETARIO);
        assinatura(c, b -> b.status(StatusAssinaturaEnum.TRIAL).trialInicio(HOJE.minusDays(20)).trialFim(HOJE.minusDays(13)));
        erro(get("/api/pacientes", dono), 402, "Seu período de teste terminou. Escolha um plano para continuar usando o Bokka.");

        JsonNodeCheckout checkout = checkout(dono, PlanoEnum.PRO, CicloAssinaturaEnum.MENSAL);
        ok(evento(id(), "PAYMENT_CONFIRMED", pagamento(checkout.pay(), checkout.sub(), de(c).getAsaasCustomerId(), HOJE, HOJE)));
        assertEquals(200, get("/api/pacientes", dono).getStatus());
        assertEquals(HOJE.plusMonths(1), de(c).getAcessoPagoAte(), "teste já vencido: sem bônus");
    }

    @Test
    void canceladaVoltaComNovaAssinaturaPaga() throws Exception {
        Cenario s = ativa(HOJE.minusDays(1));
        assertEquals("CANCELADA", json(chamar(HttpMethod.POST, "/api/assinatura/cancelar", s.dono(), null)).get("status").asString());
        erro(get("/api/pacientes", s.dono()), 402, CANCELADA);

        JsonNodeCheckout checkout = checkout(s.dono(), PlanoEnum.START, CicloAssinaturaEnum.MENSAL);
        ok(evento(id(), "PAYMENT_RECEIVED", pagamento(checkout.pay(), checkout.sub(), s.customer(), HOJE, HOJE)));
        assertEquals(200, get("/api/pacientes", s.dono()).getStatus());
        Assinatura a = de(s.clinica());
        assertEquals(StatusAssinaturaEnum.ATIVA, a.getStatus());
        assertNull(a.getCancelamentoAgendadoEm());
        assertEquals(PlanoEnum.START, a.getPlano());
    }

    @Test
    void checkoutRemovidoNoAsaas_LimpaOPendente() throws Exception {
        Clinica c = clinica();
        User dono = usuario(c, RoleEnum.PROPRIETARIO);
        assinatura(c, b -> b.status(StatusAssinaturaEnum.TRIAL).trialInicio(HOJE).trialFim(HOJE.plusDays(7)));
        JsonNodeCheckout checkout = checkout(dono, PlanoEnum.PRO, CicloAssinaturaEnum.MENSAL);
        ok(eventoAssinatura(id(), "SUBSCRIPTION_DELETED", checkout.sub(), de(c).getAsaasCustomerId()));
        assertNull(de(c).getAssinaturaPendenteTroca());
        assertEquals(StatusAssinaturaEnum.TRIAL, de(c).getStatus());
    }

    // ───────────── reprocessamento ─────────────

    @Test
    void eventoQueTerminouEmErroOuFicouNoMeio_EReprocessadoNaReentrega() throws Exception {
        Cenario s = ativa(HOJE.minusDays(1));
        String comErro = id();
        String abandonado = id();
        String emAndamento = id();
        String passouDoLimite = id();
        eventoRepository.save(AsaasWebhookEvento.builder().eventId(passouDoLimite).resultado(AsaasWebhookEvento.PROCESSANDO)
                .recebidoEm(relogio.agora().minusSeconds(20)).build());
        eventoRepository.save(AsaasWebhookEvento.builder().eventId(comErro).resultado(AsaasWebhookEvento.ERRO)
                .recebidoEm(LocalDateTime.now()).build());
        eventoRepository.save(AsaasWebhookEvento.builder().eventId(abandonado).resultado(AsaasWebhookEvento.PROCESSANDO)
                .recebidoEm(relogio.agora().minusMinutes(10)).build());
        eventoRepository.save(AsaasWebhookEvento.builder().eventId(emAndamento).resultado(AsaasWebhookEvento.PROCESSANDO)
                .recebidoEm(relogio.agora()).build());

        ok(evento(comErro, "PAYMENT_CREATED", pagamento("pay_1" + comErro, s.sub(), s.customer(), HOJE, null)));
        ok(evento(abandonado, "PAYMENT_CREATED", pagamento("pay_2" + abandonado, s.sub(), s.customer(), HOJE, null)));
        ok(evento(passouDoLimite, "PAYMENT_CREATED", pagamento("pay_4" + passouDoLimite, s.sub(), s.customer(), HOJE, null)));
        assertEquals(409, webhook(evento(emAndamento, "PAYMENT_CREATED",
                pagamento("pay_3" + emAndamento, s.sub(), s.customer(), HOJE, null))).getStatus(), "nunca 200 sobre evento em andamento");

        assertEquals(AsaasWebhookEvento.PROCESSADO, resultado(comErro));
        assertEquals(AsaasWebhookEvento.PROCESSADO, resultado(abandonado));
        assertEquals(AsaasWebhookEvento.PROCESSADO, resultado(passouDoLimite), "15s sem concluir: retomado na reentrega de 30s");
        assertEquals(AsaasWebhookEvento.PROCESSANDO, resultado(emAndamento), "outra entrega ainda está processando");
        assertTrue(cobrancaRepository.findByAsaasPaymentId("pay_3" + emAndamento).isEmpty());
    }

    @Test
    void eventosDeUmaClinicaNaoTocamOutra() throws Exception {
        Cenario a = ativa(HOJE.plusDays(3));
        Cenario b = ativa(HOJE.plusDays(3));
        ok(evento(id(), "PAYMENT_OVERDUE", pagamento("pay_" + UUID.randomUUID(), a.sub(), a.customer(), HOJE, null)));
        ok(eventoAssinatura(id(), "SUBSCRIPTION_DELETED", a.sub(), a.customer()));
        Assinatura daOutra = de(b.clinica());
        assertEquals(StatusAssinaturaEnum.ATIVA, daOutra.getStatus());
        assertEquals(0L, daOutra.getVersion());
    }

    private record JsonNodeCheckout(String sub, String pay) {}

    private JsonNodeCheckout checkout(User dono, PlanoEnum plano, CicloAssinaturaEnum ciclo) throws Exception {
        MockHttpServletResponse r = chamar(HttpMethod.POST, "/api/assinatura/assinar", dono, pedido(plano, ciclo));
        assertEquals(201, r.getStatus(), r.getContentAsString());
        var json = json(r);
        return new JsonNodeCheckout(json.get("subscriptionId").asString(), json.get("paymentId").asString());
    }
}
