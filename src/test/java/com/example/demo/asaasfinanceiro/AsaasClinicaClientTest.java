package com.example.demo.asaasfinanceiro;

import com.example.demo.asaasfinanceiro.AsaasClinicaClient.Acesso;
import com.example.demo.enums.AmbienteAsaasEnum;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;

import java.io.IOException;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.header;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.jsonPath;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withException;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withStatus;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

/** Cliente sem estado da conta Asaas de cada clínica, contra um servidor simulado. */
class AsaasClinicaClientTest {

    private static final String PROD = "https://api.asaas.com/v3";
    private static final String SANDBOX = "https://api-sandbox.asaas.com/v3";
    private static final Acesso CLINICA_A = new Acesso(AmbienteAsaasEnum.PRODUCAO, "$aact_prod_chave_da_clinica_A");
    private static final Acesso CLINICA_B = new Acesso(AmbienteAsaasEnum.SANDBOX, "$aact_hmlg_chave_da_clinica_B");

    private MockRestServiceServer servidor;
    private AsaasClinicaClient client;

    @BeforeEach
    void montar() {
        RestClient.Builder builder = RestClient.builder();
        servidor = MockRestServiceServer.bindTo(builder).build();
        client = new AsaasClinicaClient(builder);
    }

    @Test
    void cadaChamadaUsaAChaveEOAmbienteRecebidos_SemMisturarEntreClinicas() {
        servidor.expect(requestTo(PROD + "/myAccount/status/"))
                .andExpect(method(HttpMethod.GET))
                .andExpect(header("access_token", CLINICA_A.apiKey()))
                .andExpect(header("User-Agent", "Bokka/1.0"))
                .andRespond(withSuccess("{\"id\":\"acc\",\"general\":\"APPROVED\",\"commercialInfo\":\"APPROVED\","
                        + "\"bankAccountInfo\":\"PENDING\",\"documentation\":\"AWAITING_APPROVAL\"}", MediaType.APPLICATION_JSON));
        servidor.expect(requestTo(SANDBOX + "/myAccount/status/"))
                .andExpect(header("access_token", CLINICA_B.apiKey()))
                .andRespond(withSuccess("{\"general\":\"PENDING\"}", MediaType.APPLICATION_JSON));

        assertEquals(new AsaasClinicaClient.StatusConta("APPROVED", "APPROVED", "PENDING", "AWAITING_APPROVAL"),
                client.statusConta(CLINICA_A));
        assertEquals("PENDING", client.statusConta(CLINICA_B).geral());
        servidor.verify();
    }

    @Test
    void dadosComerciais_PreferemRazaoSocialETrazemOEmailDaConta() {
        servidor.expect(requestTo(PROD + "/myAccount/commercialInfo/"))
                .andExpect(header("access_token", CLINICA_A.apiKey()))
                .andRespond(withSuccess("{\"name\":\"Ana Souza\",\"companyName\":\"Sorriso Ltda\",\"tradingName\":\"Sorriso\","
                        + "\"email\":\"fin@sorriso.com\",\"cpfCnpj\":\"00000000000191\"}", MediaType.APPLICATION_JSON));
        servidor.expect(requestTo(PROD + "/myAccount/commercialInfo/"))
                .andRespond(withSuccess("{\"name\":\"Ana Souza\",\"companyName\":null,\"tradingName\":\"\",\"email\":null}",
                        MediaType.APPLICATION_JSON));

        assertEquals(new AsaasClinicaClient.DadosComerciais("Sorriso Ltda", "fin@sorriso.com"), client.dadosComerciais(CLINICA_A));
        assertEquals(new AsaasClinicaClient.DadosComerciais("Ana Souza", null), client.dadosComerciais(CLINICA_A));
        servidor.verify();
    }

    @Test
    void opcoesMunicipais() {
        servidor.expect(requestTo(PROD + "/fiscalInfo/municipalOptions"))
                .andExpect(method(HttpMethod.GET))
                .andExpect(header("access_token", CLINICA_A.apiKey()))
                .andRespond(withSuccess("{\"authenticationType\":\"CERTIFICATE\",\"supportsCancellation\":true}",
                        MediaType.APPLICATION_JSON));

        assertEquals(new AsaasClinicaClient.OpcoesMunicipais("CERTIFICATE", true), client.opcoesMunicipais(CLINICA_A));
        servidor.verify();
    }

    @Test
    void criarWebhook_SequencialComTokenProprioEEmailDaConta() {
        String token = "a".repeat(32) + "b".repeat(32);
        servidor.expect(requestTo(PROD + "/webhooks"))
                .andExpect(method(HttpMethod.POST))
                .andExpect(header("access_token", CLINICA_A.apiKey()))
                .andExpect(jsonPath("$.name").value("Bokka"))
                .andExpect(jsonPath("$.url").value("https://api.bokka.com.br/api/public/webhooks/asaas-financeiro/c1"))
                .andExpect(jsonPath("$.email").value("fin@sorriso.com"))
                .andExpect(jsonPath("$.enabled").value(true))
                .andExpect(jsonPath("$.interrupted").value(false))
                .andExpect(jsonPath("$.apiVersion").value(3))
                .andExpect(jsonPath("$.authToken").value(token))
                .andExpect(jsonPath("$.sendType").value("SEQUENTIALLY"))
                .andExpect(jsonPath("$.events[0]").value("PAYMENT_RECEIVED"))
                .andRespond(withSuccess("{\"id\":\"wh_123\",\"hasAuthToken\":true}", MediaType.APPLICATION_JSON));

        assertEquals("wh_123", client.criarWebhook(CLINICA_A, new AsaasClinicaClient.NovoWebhook("Bokka",
                "https://api.bokka.com.br/api/public/webhooks/asaas-financeiro/c1", "fin@sorriso.com", token,
                List.of("PAYMENT_RECEIVED"))));
        servidor.verify();
    }

    @Test
    void criarWebhook_RespostaSemIdEFalha() {
        servidor.expect(requestTo(PROD + "/webhooks")).andRespond(withSuccess("{}", MediaType.APPLICATION_JSON));
        assertThrows(AsaasClinicaApiException.class, () -> client.criarWebhook(CLINICA_A,
                new AsaasClinicaClient.NovoWebhook("Bokka", "https://x", "e@x.com", "t".repeat(64), List.of())));
    }

    @Test
    void atualizarEventosWebhook_SoOsEventosEOMesmoToken() {
        String token = "a".repeat(64);
        servidor.expect(requestTo(PROD + "/webhooks/wh_9"))
                .andExpect(method(HttpMethod.PUT))
                .andExpect(header("access_token", CLINICA_A.apiKey()))
                .andExpect(jsonPath("$.length()").value(2))
                .andExpect(jsonPath("$.authToken").value(token))
                .andExpect(jsonPath("$.events.length()").value(2))
                .andExpect(jsonPath("$.events[1]").value("PAYMENT_CHARGEBACK_REQUESTED"))
                .andRespond(withSuccess("{\"id\":\"wh_9\",\"hasAuthToken\":true}", MediaType.APPLICATION_JSON));
        client.atualizarEventosWebhook(CLINICA_A, "wh_9", token, List.of("PAYMENT_RECEIVED", "PAYMENT_CHARGEBACK_REQUESTED"));
        servidor.verify();
    }

    @Test
    void removerWebhook() {
        servidor.expect(requestTo(SANDBOX + "/webhooks/wh_9"))
                .andExpect(method(HttpMethod.DELETE))
                .andExpect(header("access_token", CLINICA_B.apiKey()))
                .andRespond(withSuccess("{\"deleted\":true,\"id\":\"wh_9\"}", MediaType.APPLICATION_JSON));
        client.removerWebhook(CLINICA_B, "wh_9");
        servidor.verify();
    }

    @Test
    void errosViramStatusECodigos_SemAChave() {
        servidor.expect(requestTo(PROD + "/myAccount/status/")).andRespond(withStatus(HttpStatus.UNAUTHORIZED)
                .contentType(MediaType.APPLICATION_JSON)
                .body("{\"errors\":[{\"code\":\"invalid_access_token\",\"description\":\"A chave de API fornecida é inválida\"}]}"));
        servidor.expect(requestTo(PROD + "/webhooks/x")).andRespond(withStatus(HttpStatus.NOT_FOUND));
        servidor.expect(requestTo(PROD + "/fiscalInfo/municipalOptions")).andRespond(withStatus(HttpStatus.TOO_MANY_REQUESTS));
        servidor.expect(requestTo(PROD + "/myAccount/commercialInfo/")).andRespond(withStatus(HttpStatus.BAD_GATEWAY));
        servidor.expect(requestTo(PROD + "/myAccount/status/")).andRespond(withException(new IOException("rede caiu")));

        AsaasClinicaApiException e401 = assertThrows(AsaasClinicaApiException.class, () -> client.statusConta(CLINICA_A));
        assertEquals(401, e401.status());
        assertTrue(e401.chaveRecusada() && !e401.indisponivel());
        assertTrue(e401.getMessage().contains("invalid_access_token"));
        AsaasClinicaApiException e404 = assertThrows(AsaasClinicaApiException.class, () -> client.removerWebhook(CLINICA_A, "x"));
        assertTrue(e404.naoEncontrado() && !e404.indisponivel());
        assertTrue(assertThrows(AsaasClinicaApiException.class, () -> client.opcoesMunicipais(CLINICA_A)).indisponivel());
        assertTrue(assertThrows(AsaasClinicaApiException.class, () -> client.dadosComerciais(CLINICA_A)).indisponivel());
        AsaasClinicaApiException rede = assertThrows(AsaasClinicaApiException.class, () -> client.statusConta(CLINICA_A));
        assertEquals(0, rede.status());
        assertNull(rede.getCause());
        for (AsaasClinicaApiException e : List.of(e401, e404, rede)) {
            assertFalse(e.getMessage().contains(CLINICA_A.apiKey()));
        }
    }

    @Test
    void toStringNuncaMostraChaveNemToken() {
        String token = "segredo-do-webhook-".repeat(4);
        assertFalse(CLINICA_A.toString().contains(CLINICA_A.apiKey()));
        assertFalse(new AsaasClinicaClient.NovoWebhook("Bokka", "https://x", "e@x.com", token, List.of()).toString().contains(token));
        assertThrows(IllegalArgumentException.class, () -> new Acesso(AmbienteAsaasEnum.PRODUCAO, " "));
        assertThrows(IllegalArgumentException.class, () -> new Acesso(null, "$aact"));
    }
}
