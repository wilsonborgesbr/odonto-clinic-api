package com.example.demo.asaasfinanceiro;

import com.example.demo.asaasfinanceiro.AsaasClinicaClient.Acesso;
import com.example.demo.asaasfinanceiro.AsaasClinicaClient.NovaCobranca;
import com.example.demo.asaasfinanceiro.AsaasClinicaClient.NovoCliente;
import com.example.demo.enums.AmbienteAsaasEnum;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.header;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.jsonPath;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withStatus;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

/** Clientes, cobranças, Pix e boleto na conta Asaas da clínica, contra um servidor simulado. */
class AsaasClinicaClientCobrancaTest {

    private static final String PROD = "https://api.asaas.com/v3";
    private static final Acesso CLINICA = new Acesso(AmbienteAsaasEnum.PRODUCAO, "$aact_prod_chave_da_clinica");

    private MockRestServiceServer servidor;
    private AsaasClinicaClient client;

    @BeforeEach
    void montar() {
        RestClient.Builder builder = RestClient.builder();
        servidor = MockRestServiceServer.bindTo(builder).build();
        client = new AsaasClinicaClient(builder);
    }

    @Test
    void buscaClientePorCpf_IgnoraRemovidos() {
        servidor.expect(requestTo(PROD + "/customers?cpfCnpj=52998224725&limit=10"))
                .andExpect(method(HttpMethod.GET))
                .andExpect(header("access_token", CLINICA.apiKey()))
                .andRespond(withSuccess("{\"data\":[{\"id\":\"cus_velho\",\"deleted\":true},{\"id\":\"cus_ok\",\"deleted\":false}]}",
                        MediaType.APPLICATION_JSON));
        servidor.expect(requestTo(PROD + "/customers?cpfCnpj=11144477735&limit=10"))
                .andRespond(withSuccess("{\"data\":[]}", MediaType.APPLICATION_JSON));

        assertEquals("cus_ok", client.buscarClientePorCpfCnpj(CLINICA, "52998224725"));
        assertNull(client.buscarClientePorCpfCnpj(CLINICA, "11144477735"));
        servidor.verify();
    }

    @Test
    void criaEAtualizaCliente_SoComOsCamposPreenchidos_EToStringSemDadosPessoais() {
        servidor.expect(requestTo(PROD + "/customers"))
                .andExpect(method(HttpMethod.POST))
                .andExpect(jsonPath("$.name").value("Maria Souza"))
                .andExpect(jsonPath("$.cpfCnpj").value("52998224725"))
                .andExpect(jsonPath("$.mobilePhone").value("11987654321"))
                .andExpect(jsonPath("$.email").doesNotExist())
                .andRespond(withSuccess("{\"id\":\"cus_novo\"}", MediaType.APPLICATION_JSON));
        servidor.expect(requestTo(PROD + "/customers/cus_novo"))
                .andExpect(method(HttpMethod.PUT))
                .andExpect(jsonPath("$.email").value("maria@exemplo.com"))
                .andRespond(withSuccess("{\"id\":\"cus_novo\"}", MediaType.APPLICATION_JSON));

        NovoCliente novo = new NovoCliente("Maria Souza", "52998224725", null, "11987654321", null);
        assertEquals("cus_novo", client.criarCliente(CLINICA, novo));
        client.atualizarCliente(CLINICA, "cus_novo", new NovoCliente("Maria Souza", "52998224725", "maria@exemplo.com", null, null));
        servidor.verify();
        assertFalse(novo.toString().contains("52998224725") || novo.toString().contains("Maria") || novo.toString().contains("98765"));
    }

    @Test
    void criaCobranca_ComReferenciaDaConta_ELeOsDadosDaResposta() {
        servidor.expect(requestTo(PROD + "/payments"))
                .andExpect(method(HttpMethod.POST))
                .andExpect(jsonPath("$.customer").value("cus_1"))
                .andExpect(jsonPath("$.billingType").value("PIX"))
                .andExpect(jsonPath("$.value").value(200.5))
                .andExpect(jsonPath("$.dueDate").value("2026-12-20"))
                .andExpect(jsonPath("$.description").value("Atendimento odontológico"))
                .andExpect(jsonPath("$.externalReference").value("conta_1"))
                .andRespond(withSuccess("{\"id\":\"pay_1\",\"status\":\"PENDING\",\"billingType\":\"PIX\",\"value\":200.50,"
                        + "\"netValue\":198.51,\"dueDate\":\"2026-12-20\",\"invoiceUrl\":\"https://www.asaas.com/i/pay_1\","
                        + "\"bankSlipUrl\":null,\"externalReference\":\"conta_1\",\"deleted\":false}", MediaType.APPLICATION_JSON));

        AsaasClinicaClient.Cobranca c = client.criarCobranca(CLINICA, new NovaCobranca("cus_1", "PIX", new BigDecimal("200.50"),
                LocalDate.of(2026, 12, 20), "Atendimento odontológico", "conta_1"));

        assertEquals(new AsaasClinicaClient.Cobranca("pay_1", "PENDING", "PIX", new BigDecimal("200.5"), new BigDecimal("198.51"),
                LocalDate.of(2026, 12, 20), "https://www.asaas.com/i/pay_1", null, "conta_1", false, null, null, null), c);
        servidor.verify();
    }

    @Test
    void cobranca_LeAPrevisaoDoCreditoESomaSoOsEstornosConcluidos() {
        tools.jackson.databind.json.JsonMapper json = tools.jackson.databind.json.JsonMapper.builder().build();
        AsaasClinicaClient.Cobranca c = AsaasClinicaClient.cobranca(json.readTree("{\"id\":\"pay_1\","
                + "\"estimatedCreditDate\":\"2027-01-06\",\"refunds\":[{\"status\":\"DONE\",\"value\":10.50},"
                + "{\"status\":\"PENDING\",\"value\":7},{\"status\":\"DONE\",\"value\":2},"
                + "{\"status\":\"CANCELLED\",\"value\":3},{\"status\":\"DONE\"}]}"));
        assertEquals(LocalDate.of(2027, 1, 6), c.creditoPrevistoEm());
        assertEquals(0, new BigDecimal("12.50").compareTo(c.valorDevolvido()));

        for (String refunds : List.of("null", "[]", "[{\"status\":\"PENDING\",\"value\":7}]")) {
            AsaasClinicaClient.Cobranca sem = AsaasClinicaClient.cobranca(
                    json.readTree("{\"id\":\"pay_1\",\"refunds\":" + refunds + "}"));
            org.junit.jupiter.api.Assertions.assertNull(sem.valorDevolvido());
            org.junit.jupiter.api.Assertions.assertNull(sem.creditoPrevistoEm());
        }
    }

    @Test
    void buscaCobrancasPorReferencia_SemAsRemovidas() {
        servidor.expect(requestTo(PROD + "/payments?externalReference=conta_1&limit=20"))
                .andRespond(withSuccess("{\"data\":[{\"id\":\"pay_a\",\"status\":\"PENDING\",\"deleted\":true},"
                        + "{\"id\":\"pay_b\",\"status\":\"PENDING\",\"deleted\":false}]}", MediaType.APPLICATION_JSON));

        List<AsaasClinicaClient.Cobranca> lista = client.buscarCobrancasPorReferencia(CLINICA, "conta_1");
        assertEquals(1, lista.size());
        assertEquals("pay_b", lista.get(0).id());
        servidor.verify();
    }

    @Test
    void pixELinhaDigitavel() {
        servidor.expect(requestTo(PROD + "/payments/pay_1/pixQrCode"))
                .andRespond(withSuccess("{\"encodedImage\":\"iVBOR\",\"payload\":\"000201\",\"expirationDate\":\"2026-12-21 23:59:59\"}",
                        MediaType.APPLICATION_JSON));
        servidor.expect(requestTo(PROD + "/payments/pay_2/identificationField"))
                .andRespond(withSuccess("{\"identificationField\":\"23793.38128\",\"nossoNumero\":\"1\",\"barCode\":\"2379\"}",
                        MediaType.APPLICATION_JSON));
        servidor.expect(requestTo(PROD + "/payments/pay_3/pixQrCode"))
                .andRespond(withSuccess("{\"success\":false}", MediaType.APPLICATION_JSON));

        assertEquals(new AsaasClinicaClient.PixQrCode("iVBOR", "000201", LocalDateTime.of(2026, 12, 21, 23, 59, 59)),
                client.pixQrCode(CLINICA, "pay_1"));
        assertEquals(new AsaasClinicaClient.LinhaDigitavel("23793.38128", "2379"), client.linhaDigitavel(CLINICA, "pay_2"));
        assertEquals(0, assertThrows(AsaasClinicaApiException.class, () -> client.pixQrCode(CLINICA, "pay_3")).status());
        servidor.verify();
    }

    @Test
    void recusaDoAsaas_GuardaADescricaoParaOUsuario_ForaDaMensagemDoLog() {
        servidor.expect(requestTo(PROD + "/payments"))
                .andRespond(withStatus(HttpStatus.BAD_REQUEST).contentType(MediaType.APPLICATION_JSON)
                        .body("{\"errors\":[{\"code\":\"invalid_customer\",\"description\":\"O CPF 529.982.247-25 está bloqueado.\"},"
                                + "{\"code\":\"invalid_cpfCnpj\",\"description\":\"CPF 52998224725 ou CNPJ 11.222.333/0001-81 inválido. Valor mínimo R$ 5,00 em 20/12/2026.\"}]}"));

        AsaasClinicaApiException e = assertThrows(AsaasClinicaApiException.class, () -> client.criarCobranca(CLINICA,
                new NovaCobranca("cus_1", "BOLETO", BigDecimal.TEN, LocalDate.of(2026, 12, 20), "Atendimento odontológico", "c")));

        assertEquals(400, e.status());
        assertEquals(List.of("O CPF *** está bloqueado.", "CPF *** ou CNPJ *** inválido. Valor mínimo R$ 5,00 em 20/12/2026."),
                e.descricoes(), "documento nunca chega à resposta da tela");
        assertEquals("Asaas (conta da clínica) 400 (invalid_customer,invalid_cpfCnpj)", e.getMessage());
        servidor.verify();
    }

    @Test
    void payloadDoWebhook_DataDoPagamentoPreferidaDoPagador() throws Exception {
        var json = tools.jackson.databind.json.JsonMapper.builder().build();
        assertEquals(LocalDate.of(2026, 12, 4), AsaasClinicaClient.dataPagamento(json.readTree(
                "{\"clientPaymentDate\":\"2026-12-04\",\"confirmedDate\":\"2026-12-05\",\"paymentDate\":\"2026-12-06\"}")));
        assertEquals(LocalDate.of(2026, 12, 6), AsaasClinicaClient.dataPagamento(json.readTree("{\"paymentDate\":\"2026-12-06\"}")));
        assertTrue(AsaasClinicaClient.cobranca(json.readTree("{\"id\":\"pay_1\",\"deleted\":true}")).removida());
    }
}
