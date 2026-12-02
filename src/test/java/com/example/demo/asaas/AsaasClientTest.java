package com.example.demo.asaas;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;

import java.math.BigDecimal;
import java.time.LocalDate;

import static org.hamcrest.Matchers.containsString;
import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.content;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.header;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.jsonPath;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withStatus;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

/** Cliente HTTP do Asaas contra um servidor simulado: cabeçalhos, corpo dos pedidos e leitura das respostas. */
class AsaasClientTest {

    private static final String BASE = "https://api-sandbox.asaas.com/v3";
    private static final String CHAVE = "$aact_chave_de_teste";

    private MockRestServiceServer servidor;
    private AsaasClient asaas;

    @BeforeEach
    void montar() {
        RestClient.Builder builder = RestClient.builder();
        servidor = MockRestServiceServer.bindTo(builder).build();
        asaas = new AsaasClient(builder, new AsaasProperties(CHAVE, BASE + "/", "segredo", "Bokka/1.0"));
    }

    @Test
    void criarCliente_CabecalhosObrigatoriosEDados() {
        servidor.expect(requestTo(BASE + "/customers"))
                .andExpect(method(HttpMethod.POST))
                .andExpect(header("access_token", CHAVE))
                .andExpect(header("User-Agent", "Bokka/1.0"))
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
                .andExpect(jsonPath("$.name").value("Clínica Sorriso"))
                .andExpect(jsonPath("$.cpfCnpj").value("52998224725"))
                .andExpect(jsonPath("$.email").value("fin@sorriso.com"))
                .andExpect(jsonPath("$.mobilePhone").value("11987654321"))
                .andExpect(jsonPath("$.externalReference").value("clinica-1"))
                .andExpect(jsonPath("$.notificationDisabled").value(false))
                .andRespond(withSuccess("{\"object\":\"customer\",\"id\":\"cus_000005\"}", MediaType.APPLICATION_JSON));

        assertEquals("cus_000005", asaas.criarCliente(new AsaasClient.Cliente("Clínica Sorriso", "52998224725", "fin@sorriso.com",
                "11987654321", "clinica-1")));
        servidor.verify();
    }

    @Test
    void atualizarCliente_SemTelefoneNaoEnviaOCampo() {
        servidor.expect(requestTo(BASE + "/customers/cus_1"))
                .andExpect(method(HttpMethod.PUT))
                .andExpect(header("access_token", CHAVE))
                .andExpect(jsonPath("$.email").value("novo@sorriso.com"))
                .andExpect(jsonPath("$.mobilePhone").doesNotExist())
                .andExpect(jsonPath("$.externalReference").doesNotExist())
                .andRespond(withSuccess("{\"id\":\"cus_1\"}", MediaType.APPLICATION_JSON));
        asaas.atualizarCliente("cus_1", new AsaasClient.Cliente("C", "52998224725", "novo@sorriso.com", null, "clinica-1"));
        servidor.verify();
    }

    @Test
    void criarAssinatura_FaturaAbertaParaOClienteEscolherOMeioDePagamento() {
        servidor.expect(requestTo(BASE + "/subscriptions"))
                .andExpect(method(HttpMethod.POST))
                .andExpect(header("access_token", CHAVE))
                .andExpect(jsonPath("$.customer").value("cus_1"))
                .andExpect(jsonPath("$.billingType").value("UNDEFINED"))
                .andExpect(jsonPath("$.value").value(1198.80))
                .andExpect(content().string(containsString("\"value\":1198.80")))
                .andExpect(jsonPath("$.nextDueDate").value("2026-12-02"))
                .andExpect(jsonPath("$.cycle").value("YEARLY"))
                .andExpect(jsonPath("$.description").value("Bokka — Plano Pro (Anual)"))
                .andExpect(jsonPath("$.externalReference").value("clinica:c1:PRO:ANUAL"))
                .andRespond(withSuccess("{\"object\":\"subscription\",\"id\":\"sub_9\"}", MediaType.APPLICATION_JSON));

        assertEquals("sub_9", asaas.criarAssinatura(new AsaasClient.NovaAssinatura("cus_1", new BigDecimal("1198.80"),
                LocalDate.of(2026, 12, 2), "YEARLY", "Bokka — Plano Pro (Anual)", "clinica:c1:PRO:ANUAL")));
        servidor.verify();
    }

    @Test
    void primeiraCobranca_LeOLinkDaFatura() {
        servidor.expect(requestTo(BASE + "/subscriptions/sub_9/payments?limit=1"))
                .andExpect(method(HttpMethod.GET))
                .andExpect(header("access_token", CHAVE))
                .andRespond(withSuccess("{\"object\":\"list\",\"hasMore\":false,\"totalCount\":1,\"data\":[{\"object\":\"payment\","
                        + "\"id\":\"pay_1\",\"subscription\":\"sub_9\",\"value\":119.9,\"billingType\":\"UNDEFINED\",\"status\":\"PENDING\","
                        + "\"dueDate\":\"2026-12-02\",\"invoiceUrl\":\"https://sandbox.asaas.com/i/abc\"}]}", MediaType.APPLICATION_JSON));

        AsaasClient.Cobranca c = asaas.primeiraCobranca("sub_9").orElseThrow();
        assertEquals("pay_1", c.id());
        assertEquals("https://sandbox.asaas.com/i/abc", c.invoiceUrl());
        assertEquals(LocalDate.of(2026, 12, 2), c.vencimento());
        assertEquals("PENDING", c.status());
        assertEquals(0, new BigDecimal("119.90").compareTo(c.valor()));
    }

    @Test
    void primeiraCobranca_ListaVazia() {
        servidor.expect(requestTo(BASE + "/subscriptions/sub_9/payments?limit=1"))
                .andRespond(withSuccess("{\"data\":[]}", MediaType.APPLICATION_JSON));
        assertTrue(asaas.primeiraCobranca("sub_9").isEmpty());
    }

    @Test
    void removerAssinatura_JaRemovidaContaComoSucesso() {
        servidor.expect(requestTo(BASE + "/subscriptions/sub_9")).andExpect(method(HttpMethod.DELETE))
                .andExpect(header("access_token", CHAVE))
                .andRespond(withSuccess("{\"deleted\":true,\"id\":\"sub_9\"}", MediaType.APPLICATION_JSON));
        servidor.expect(requestTo(BASE + "/subscriptions/sub_8")).andExpect(method(HttpMethod.DELETE))
                .andRespond(withStatus(HttpStatus.NOT_FOUND));
        asaas.removerAssinatura("sub_9");
        asaas.removerAssinatura("sub_8");
        servidor.verify();
    }

    @Test
    void erroDoAsaas_SoStatusECodigos_NuncaODocumentoNemAChave() {
        servidor.expect(requestTo(BASE + "/customers"))
                .andRespond(withStatus(HttpStatus.BAD_REQUEST).contentType(MediaType.APPLICATION_JSON)
                        .body("{\"errors\":[{\"code\":\"invalid_cpfCnpj\",\"description\":\"O CPF/CNPJ 52998224725 informado é inválido.\"}]}"));
        AsaasApiException e = assertThrows(AsaasApiException.class, () -> asaas.criarCliente(
                new AsaasClient.Cliente("C", "52998224725", "a@b.com", null, "c1")));
        assertEquals(400, e.status());
        assertTrue(e.dadosRecusados());
        assertTrue(e.getMessage().contains("invalid_cpfCnpj"));
        assertFalse(e.getMessage().contains("52998224725"));
        assertFalse(e.getMessage().contains(CHAVE));

        servidor.reset();
        servidor.expect(requestTo(BASE + "/subscriptions")).andRespond(withStatus(HttpStatus.BAD_GATEWAY).body("<html>proxy</html>"));
        AsaasApiException fora = assertThrows(AsaasApiException.class, () -> asaas.criarAssinatura(new AsaasClient.NovaAssinatura(
                "cus_1", BigDecimal.ONE, LocalDate.now(), "MONTHLY", "d", "r")));
        assertEquals(502, fora.status());
        assertFalse(fora.dadosRecusados());
    }

    @Test
    void semChave_NaoChamaORede() {
        AsaasClient desligado = new AsaasClient(RestClient.builder(), new AsaasProperties("", BASE, "", "Bokka/1.0"));
        assertFalse(desligado.habilitado());
        AsaasApiException e = assertThrows(AsaasApiException.class, () -> desligado.removerAssinatura("sub_1"));
        assertTrue(e.getMessage().contains("desligada"));
        assertFalse(new AsaasProperties(CHAVE, BASE, "x", "y").toString().contains(CHAVE));
    }
}
