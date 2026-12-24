package com.example.demo.controller;

import com.example.demo.asaas.AsaasApiException;
import com.example.demo.asaas.AsaasClient;
import com.example.demo.enums.CicloAssinaturaEnum;
import com.example.demo.enums.PlanoEnum;
import com.example.demo.enums.RoleEnum;
import com.example.demo.enums.StatusAssinaturaEnum;
import com.example.demo.model.AsaasCobranca;
import com.example.demo.model.Assinatura;
import com.example.demo.model.Clinica;
import com.example.demo.model.User;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIf;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.HttpMethod;
import org.springframework.mock.web.MockHttpServletResponse;
import tools.jackson.databind.JsonNode;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

/** Pix e boleto de uma fatura em aberto, para pagar dentro do Bokka. Banco temporário próprio. */
@SpringBootTest(properties = {"spring.mongodb.uri=mongodb://localhost:27017/tmp_teste_dados_pagamento",
        "asaas.webhook-token=" + AssinaturaTestBase.TOKEN_WEBHOOK, "asaas.consulta-timeout-ms=2000"})
@AutoConfigureMockMvc
@EnabledIf("com.example.demo.controller.AssinaturaTestBase#mongoLocalDisponivel")
class DadosPagamentoIntegracaoTest extends AssinaturaTestBase {

    private static final String SO_GESTOR = "Somente o proprietário ou sócio pode gerenciar a assinatura.";
    private static final String INDISPONIVEL = "O serviço de pagamento está indisponível no momento. Tente novamente em alguns minutos.";
    private static final String NAO_ENCONTRADA = "Fatura não encontrada.";
    private static final String FECHADA = "Esta fatura não está mais em aberto. Atualize a página para ver a situação atual.";

    private static final AsaasClient.PixQrCode PIX = new AsaasClient.PixQrCode("iVBORw0KGgo=",
            "00020101021226820014br.gov.bcb.pix", LocalDateTime.of(2027, 12, 2, 23, 59, 59));
    private static final AsaasClient.LinhaDigitavel BOLETO = new AsaasClient.LinhaDigitavel(
            "00190000090275928800021932978170187890000005000", "00191878900000050000000002759288002193297817", "6543");

    private Clinica clinica;
    private User dono;

    @BeforeEach
    void preparar() {
        clinica = clinica();
        dono = usuario(clinica, RoleEnum.PROPRIETARIO);
        ativa(clinica, PlanoEnum.PRO, CicloAssinaturaEnum.MENSAL, "sub_" + UUID.randomUUID(), HOJE.plusDays(3));
        doReturn(PIX).when(asaas).pixQrCode(anyString());
        doReturn(BOLETO).when(asaas).linhaDigitavel(anyString());
    }

    private AsaasCobranca cobranca(Clinica dona, String status) {
        String id = "pay_" + UUID.randomUUID();
        return cobrancaRepository.save(AsaasCobranca.builder().clinicaId(dona.getId()).asaasPaymentId(id)
                .asaasSubscriptionId("sub_x").plano(PlanoEnum.PRO).ciclo(CicloAssinaturaEnum.MENSAL)
                .valor(new BigDecimal("119.90")).status(status).billingType("UNDEFINED").dueDate(HOJE.plusDays(3))
                .invoiceUrl("https://sandbox.asaas.com/i/" + id).bankSlipUrl("https://sandbox.asaas.com/b/pdf/" + id).build());
    }

    private MockHttpServletResponse pagamentoDa(String paymentId, User ator) throws Exception {
        return get("/api/assinatura/faturas/" + paymentId + "/pagamento", ator);
    }

    private static List<String> campos(JsonNode no) {
        List<String> nomes = new ArrayList<>();
        no.propertyNames().forEach(nomes::add);
        return nomes;
    }

    @Test
    void gestor_RecebePixEBoletoNumaRespostaSo_NoContratoCombinado() throws Exception {
        AsaasCobranca c = cobranca(clinica, AsaasCobranca.PENDING);

        MockHttpServletResponse r = pagamentoDa(c.getAsaasPaymentId(), dono);
        assertEquals(200, r.getStatus(), r.getContentAsString());
        JsonNode j = json(r);
        assertEquals(List.of("id", "valor", "status", "dueDate", "invoiceUrl", "pix", "boleto"), campos(j));
        assertEquals(c.getAsaasPaymentId(), j.get("id").asString());
        assertEquals(0, new BigDecimal("119.90").compareTo(j.get("valor").decimalValue()));
        assertEquals("PENDING", j.get("status").asString());
        assertEquals(HOJE.plusDays(3).toString(), j.get("dueDate").asString());
        assertEquals(c.getInvoiceUrl(), j.get("invoiceUrl").asString());

        JsonNode pix = j.get("pix");
        assertEquals(List.of("encodedImage", "payload", "expirationDate"), campos(pix));
        assertEquals("iVBORw0KGgo=", pix.get("encodedImage").asString());
        assertEquals("00020101021226820014br.gov.bcb.pix", pix.get("payload").asString());
        assertEquals("2027-12-02T23:59:59", pix.get("expirationDate").asString());

        JsonNode boleto = j.get("boleto");
        assertEquals(List.of("identificationField", "barCode", "nossoNumero", "bankSlipUrl"), campos(boleto));
        assertEquals(BOLETO.identificationField(), boleto.get("identificationField").asString());
        assertEquals(BOLETO.barCode(), boleto.get("barCode").asString());
        assertEquals("6543", boleto.get("nossoNumero").asString());
        assertEquals(c.getBankSlipUrl(), boleto.get("bankSlipUrl").asString());
    }

    @Test
    void socio_TambemGerencia_FaturaVencidaAindaSePaga() throws Exception {
        AsaasCobranca c = cobranca(clinica, AsaasCobranca.OVERDUE);
        assertEquals(200, pagamentoDa(c.getAsaasPaymentId(), usuario(clinica, RoleEnum.SOCIO)).getStatus());
    }

    @Test
    void quemNaoEGestor_403_SemConsultarOAsaas() throws Exception {
        AsaasCobranca c = cobranca(clinica, AsaasCobranca.PENDING);
        for (RoleEnum role : List.of(RoleEnum.ADMINISTRADOR, RoleEnum.DENTISTA, RoleEnum.RECEPCIONISTA, RoleEnum.FINANCEIRO)) {
            erro(pagamentoDa(c.getAsaasPaymentId(), usuario(clinica, role)), 403, SO_GESTOR);
        }
        assertTrue(pagamentoDa(c.getAsaasPaymentId(), null).getStatus() >= 401);
        verify(asaas, never()).pixQrCode(anyString());
        verify(asaas, never()).linhaDigitavel(anyString());
    }

    @Test
    void faturaDeOutraClinicaOuInexistente_404_SemConsultarOAsaas() throws Exception {
        Clinica outra = clinica();
        AsaasCobranca alheia = cobranca(outra, AsaasCobranca.PENDING);

        erro(pagamentoDa(alheia.getAsaasPaymentId(), dono), 404, NAO_ENCONTRADA);
        erro(pagamentoDa("pay_que_nao_existe", dono), 404, NAO_ENCONTRADA);
        verify(asaas, never()).pixQrCode(anyString());
        verify(asaas, never()).linhaDigitavel(anyString());
    }

    @Test
    void faturaPagaEstornadaOuRemovida_409_SemConsultarOAsaas() throws Exception {
        for (String status : List.of(AsaasCobranca.RECEIVED, AsaasCobranca.CONFIRMED, AsaasCobranca.REFUNDED,
                AsaasCobranca.CHARGEBACK_REQUESTED, AsaasCobranca.DELETED)) {
            erro(pagamentoDa(cobranca(clinica, status).getAsaasPaymentId(), dono), 409, FECHADA);
        }
        verify(asaas, never()).pixQrCode(anyString());
        verify(asaas, never()).linhaDigitavel(anyString());
    }

    @Test
    void formaQueOAsaasNaoOferece_VemNula_EAOutraContinua() throws Exception {
        AsaasCobranca semPix = cobranca(clinica, AsaasCobranca.PENDING);
        doThrow(new AsaasApiException(400, "invalid_billingType")).when(asaas).pixQrCode(semPix.getAsaasPaymentId());
        JsonNode j = json(pagamentoDa(semPix.getAsaasPaymentId(), dono));
        assertTrue(j.get("pix").isNull());
        assertEquals(BOLETO.identificationField(), j.get("boleto").get("identificationField").asString());

        AsaasCobranca semBoleto = cobranca(clinica, AsaasCobranca.PENDING);
        doThrow(new AsaasApiException(404, "")).when(asaas).linhaDigitavel(semBoleto.getAsaasPaymentId());
        j = json(pagamentoDa(semBoleto.getAsaasPaymentId(), dono));
        assertTrue(j.get("boleto").isNull());
        assertEquals(PIX.payload(), j.get("pix").get("payload").asString());

        // Nenhuma das duas: o cartão (e o resto) segue pelo link da fatura
        AsaasCobranca nenhuma = cobranca(clinica, AsaasCobranca.PENDING);
        doThrow(new AsaasApiException(400, "")).when(asaas).pixQrCode(nenhuma.getAsaasPaymentId());
        doThrow(new AsaasApiException(400, "")).when(asaas).linhaDigitavel(nenhuma.getAsaasPaymentId());
        MockHttpServletResponse r = pagamentoDa(nenhuma.getAsaasPaymentId(), dono);
        assertEquals(200, r.getStatus());
        j = json(r);
        assertTrue(j.get("pix").isNull());
        assertTrue(j.get("boleto").isNull());
        assertEquals(nenhuma.getInvoiceUrl(), j.get("invoiceUrl").asString());
    }

    @Test
    void cobrancaJaRemovidaNoAsaas_AntesDoWebhook_409() throws Exception {
        AsaasCobranca c = cobranca(clinica, AsaasCobranca.PENDING);
        doThrow(new AsaasApiException(404, "")).when(asaas).pixQrCode(c.getAsaasPaymentId());
        doThrow(new AsaasApiException(404, "")).when(asaas).linhaDigitavel(c.getAsaasPaymentId());
        erro(pagamentoDa(c.getAsaasPaymentId(), dono), 409, FECHADA);
    }

    private static List<AsaasApiException> falhasTransitorias() {
        return List.of(
                new AsaasApiException("Falha de comunicação com o Asaas.", null),
                new AsaasApiException("Integração com o Asaas desligada (asaas.api-key vazia).", null),
                new AsaasApiException(500, ""), new AsaasApiException(502, ""), new AsaasApiException(429, ""),
                new AsaasApiException(401, ""), new AsaasApiException(403, ""));
    }

    @Test
    void asaasForaDoArNasDuas_503() throws Exception {
        for (AsaasApiException falha : falhasTransitorias()) {
            AsaasCobranca c = cobranca(clinica, AsaasCobranca.PENDING);
            doThrow(falha).when(asaas).pixQrCode(c.getAsaasPaymentId());
            doThrow(falha).when(asaas).linhaDigitavel(c.getAsaasPaymentId());
            erro(pagamentoDa(c.getAsaasPaymentId(), dono), 503, INDISPONIVEL);
        }
    }

    @Test
    void umaFalhaPorIndisponibilidade_EAOutraVem_200ComAQueFuncionou() throws Exception {
        for (AsaasApiException falha : falhasTransitorias()) {
            AsaasCobranca semBoleto = cobranca(clinica, AsaasCobranca.PENDING);
            doThrow(falha).when(asaas).linhaDigitavel(semBoleto.getAsaasPaymentId());
            MockHttpServletResponse r = pagamentoDa(semBoleto.getAsaasPaymentId(), dono);
            assertEquals(200, r.getStatus(), falha.getMessage());
            assertEquals(PIX.payload(), json(r).get("pix").get("payload").asString());
            assertTrue(json(r).get("boleto").isNull());

            AsaasCobranca semPix = cobranca(clinica, AsaasCobranca.PENDING);
            doThrow(falha).when(asaas).pixQrCode(semPix.getAsaasPaymentId());
            r = pagamentoDa(semPix.getAsaasPaymentId(), dono);
            assertEquals(200, r.getStatus(), falha.getMessage());
            assertTrue(json(r).get("pix").isNull());
            assertEquals(BOLETO.identificationField(), json(r).get("boleto").get("identificationField").asString());
        }
    }

    @Test
    void nenhumaVeio_UmaRecusadaOuRemovidaEAOutraIndisponivel_503() throws Exception {
        AsaasCobranca recusadaEFora = cobranca(clinica, AsaasCobranca.PENDING);
        doThrow(new AsaasApiException(400, "")).when(asaas).pixQrCode(recusadaEFora.getAsaasPaymentId());
        doThrow(new AsaasApiException(429, "")).when(asaas).linhaDigitavel(recusadaEFora.getAsaasPaymentId());
        erro(pagamentoDa(recusadaEFora.getAsaasPaymentId(), dono), 503, INDISPONIVEL);

        AsaasCobranca removidaEFora = cobranca(clinica, AsaasCobranca.PENDING);
        doThrow(new AsaasApiException(500, "")).when(asaas).pixQrCode(removidaEFora.getAsaasPaymentId());
        doThrow(new AsaasApiException(404, "")).when(asaas).linhaDigitavel(removidaEFora.getAsaasPaymentId());
        erro(pagamentoDa(removidaEFora.getAsaasPaymentId(), dono), 503, INDISPONIVEL);
    }

    @Test
    void falhaInesperadaNumaDasConsultas_NaoDerrubaAOutra() throws Exception {
        AsaasCobranca c = cobranca(clinica, AsaasCobranca.PENDING);
        doThrow(new IllegalStateException("x")).when(asaas).pixQrCode(c.getAsaasPaymentId());
        MockHttpServletResponse r = pagamentoDa(c.getAsaasPaymentId(), dono);
        assertEquals(200, r.getStatus());
        assertTrue(json(r).get("pix").isNull());
        assertEquals(BOLETO.barCode(), json(r).get("boleto").get("barCode").asString());
    }

    /** Cada consulta só responde quando a outra já começou: em sequência, a primeira esperaria à toa até desistir. */
    @Test
    void pixEBoleto_ConsultadosAoMesmoTempo() throws Exception {
        AsaasCobranca c = cobranca(clinica, AsaasCobranca.PENDING);
        CountDownLatch ambasComecaram = new CountDownLatch(2);
        doAnswer(i -> {
            ambasComecaram.countDown();
            if (!ambasComecaram.await(1500, TimeUnit.MILLISECONDS)) throw new AsaasApiException(500, "");
            return PIX;
        }).when(asaas).pixQrCode(c.getAsaasPaymentId());
        doAnswer(i -> {
            ambasComecaram.countDown();
            if (!ambasComecaram.await(1500, TimeUnit.MILLISECONDS)) throw new AsaasApiException(500, "");
            return BOLETO;
        }).when(asaas).linhaDigitavel(c.getAsaasPaymentId());

        JsonNode j = json(pagamentoDa(c.getAsaasPaymentId(), dono));
        assertEquals(PIX.payload(), j.get("pix").get("payload").asString());
        assertEquals(BOLETO.identificationField(), j.get("boleto").get("identificationField").asString());
    }

    /** Prazo total de 2 s neste teste (asaas.consulta-timeout-ms): o Asaas parado não segura a resposta. */
    @Test
    void asaasQueNaoResponde_NaoPassaDoPrazoTotal() throws Exception {
        AsaasCobranca lentoNoPix = cobranca(clinica, AsaasCobranca.PENDING);
        doAnswer(i -> { Thread.sleep(6000); return PIX; }).when(asaas).pixQrCode(lentoNoPix.getAsaasPaymentId());
        long inicio = System.nanoTime();
        MockHttpServletResponse r = pagamentoDa(lentoNoPix.getAsaasPaymentId(), dono);
        assertTrue(System.nanoTime() - inicio < TimeUnit.MILLISECONDS.toNanos(4500));
        assertEquals(200, r.getStatus());
        assertTrue(json(r).get("pix").isNull());
        assertEquals(BOLETO.identificationField(), json(r).get("boleto").get("identificationField").asString());

        AsaasCobranca parado = cobranca(clinica, AsaasCobranca.PENDING);
        doAnswer(i -> { Thread.sleep(6000); return PIX; }).when(asaas).pixQrCode(parado.getAsaasPaymentId());
        doAnswer(i -> { Thread.sleep(6000); return BOLETO; }).when(asaas).linhaDigitavel(parado.getAsaasPaymentId());
        inicio = System.nanoTime();
        erro(pagamentoDa(parado.getAsaasPaymentId(), dono), 503, INDISPONIVEL);
        assertTrue(System.nanoTime() - inicio < TimeUnit.MILLISECONDS.toNanos(4500));
    }

    @Test
    void faturaJaNoCartao_NaoConsultaOAsaas_SoOLinkDaFatura() throws Exception {
        AsaasCobranca c = cobranca(clinica, AsaasCobranca.PENDING);
        c.setBillingType("CREDIT_CARD");
        cobrancaRepository.save(c);

        MockHttpServletResponse r = pagamentoDa(c.getAsaasPaymentId(), dono);
        assertEquals(200, r.getStatus());
        JsonNode j = json(r);
        assertTrue(j.get("pix").isNull());
        assertTrue(j.get("boleto").isNull());
        assertEquals(c.getInvoiceUrl(), j.get("invoiceUrl").asString());
        verify(asaas, never()).pixQrCode(anyString());
        verify(asaas, never()).linhaDigitavel(anyString());
    }

    @Test
    void clinicaSuspensa_AindaConsegueBuscarPixParaRegularizar() throws Exception {
        Assinatura a = de(clinica);
        a.setStatus(StatusAssinaturaEnum.SUSPENSA);
        assinaturaRepository.save(a);
        AsaasCobranca c = cobranca(clinica, AsaasCobranca.OVERDUE);
        erro(get("/api/pacientes", dono), 402,
                "O acesso do consultório está suspenso por pendência financeira. Regularize a fatura para voltar a usar o sistema.");
        assertEquals(200, pagamentoDa(c.getAsaasPaymentId(), dono).getStatus());
    }

    @Test
    void pdfDoBoleto_GravadoNoCheckoutENoWebhook() throws Exception {
        Clinica nova = clinica();
        User dona = usuario(nova, RoleEnum.PROPRIETARIO);
        assinatura(nova, b -> b.status(StatusAssinaturaEnum.TRIAL).trialInicio(HOJE).trialFim(HOJE.plusDays(7)));
        MockHttpServletResponse checkout = chamar(HttpMethod.POST, "/api/assinatura/assinar", dona,
                pedido(PlanoEnum.PRO, CicloAssinaturaEnum.MENSAL));
        assertEquals(201, checkout.getStatus(), checkout.getContentAsString());
        String pagamentoCheckout = json(checkout).get("paymentId").asString();
        String pdf = json(pagamentoDa(pagamentoCheckout, dona)).get("boleto").get("bankSlipUrl").asString();
        assertTrue(pdf.startsWith("https://sandbox.asaas.com/b/pdf/"), pdf);

        Assinatura a = de(clinica);
        String paymentId = "pay_wh_" + UUID.randomUUID();
        String corpo = pagamento(paymentId, a.getAsaasSubscriptionId(), a.getAsaasCustomerId(), HOJE.plusDays(3), null);
        corpo = corpo.substring(0, corpo.length() - 1) + ",\"bankSlipUrl\":\"https://sandbox.asaas.com/b/pdf/" + paymentId + "\"}";
        assertEquals(200, webhook(evento("evt_" + UUID.randomUUID(), "PAYMENT_CREATED", corpo)).getStatus());
        assertEquals("https://sandbox.asaas.com/b/pdf/" + paymentId,
                json(pagamentoDa(paymentId, dono)).get("boleto").get("bankSlipUrl").asString());
    }
}
