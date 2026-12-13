package com.example.demo.asaasfinanceiro;

import com.example.demo.asaasfinanceiro.AsaasClinicaClient.Acesso;
import com.example.demo.asaasfinanceiro.AsaasClinicaClient.EnderecoCliente;
import com.example.demo.asaasfinanceiro.AsaasClinicaClient.InformacoesFiscais;
import com.example.demo.asaasfinanceiro.AsaasClinicaClient.NovoCliente;
import com.example.demo.asaasfinanceiro.AsaasClinicaClient.PaginaServicos;
import com.example.demo.enums.AmbienteAsaasEnum;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;

import java.math.BigDecimal;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.header;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.jsonPath;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withStatus;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

/** Leituras fiscais e endereço do cliente na conta Asaas da clínica, contra um servidor simulado. */
class AsaasClinicaClientFiscalTest {

    private static final String PROD = "https://api.asaas.com/v3";
    private static final Acesso CLINICA = new Acesso(AmbienteAsaasEnum.PRODUCAO, "$aact_prod_chave_da_clinica_fiscal");

    private MockRestServiceServer servidor;
    private AsaasClinicaClient client;

    @BeforeEach
    void montar() {
        RestClient.Builder builder = RestClient.builder();
        servidor = MockRestServiceServer.bindTo(builder).build();
        client = new AsaasClinicaClient(builder);
    }

    @Test
    void informacoesFiscais_SoIndicadores_SemGuardarUsuarioOuSenhaDaPrefeitura() {
        servidor.expect(requestTo(PROD + "/fiscalInfo/"))
                .andExpect(method(HttpMethod.GET))
                .andExpect(header("access_token", CLINICA.apiKey()))
                .andRespond(withSuccess("{\"object\":\"customerFiscalInfo\",\"email\":\"fiscal@sorriso.com\","
                        + "\"municipalInscription\":\"123456\",\"simplesNacional\":true,\"simpleNationalType\":\"ME_EPP\","
                        + "\"username\":\"usuario.prefeitura\",\"passwordSent\":false,\"accessTokenSent\":false,"
                        + "\"certificateSent\":true,\"rpsSerie\":\"E\",\"rpsNumber\":10}", MediaType.APPLICATION_JSON));

        InformacoesFiscais info = client.informacoesFiscais(CLINICA);

        assertEquals(new InformacoesFiscais("ME_EPP", true, true, true), info);
        assertFalse(info.toString().contains("usuario.prefeitura") || info.toString().contains("123456"));
        servidor.verify();
    }

    @Test
    void informacoesFiscais_RegimeNaoOptanteEContaSemCredencial() {
        servidor.expect(requestTo(PROD + "/fiscalInfo/"))
                .andRespond(withSuccess("{\"simpleNationalType\":\"NOT_OPTANT\",\"simplesNacional\":true}", MediaType.APPLICATION_JSON));
        servidor.expect(requestTo(PROD + "/fiscalInfo/"))
                .andRespond(withSuccess("{\"simplesNacional\":false,\"municipalInscription\":\"\"}", MediaType.APPLICATION_JSON));

        assertEquals(new InformacoesFiscais("NOT_OPTANT", false, false, false), client.informacoesFiscais(CLINICA));
        assertEquals(new InformacoesFiscais(null, false, false, false), client.informacoesFiscais(CLINICA),
                "sem simpleNationalType vale o campo antigo");
        servidor.verify();
    }

    @Test
    void informacoesFiscais_404EContaSemDadosFiscais_OutrosErrosContinuamErro() {
        servidor.expect(requestTo(PROD + "/fiscalInfo/")).andRespond(withStatus(HttpStatus.NOT_FOUND));
        servidor.expect(requestTo(PROD + "/fiscalInfo/")).andRespond(withStatus(HttpStatus.BAD_GATEWAY));

        assertNull(client.informacoesFiscais(CLINICA));
        AsaasClinicaApiException e = assertThrows(AsaasClinicaApiException.class, () -> client.informacoesFiscais(CLINICA));
        assertTrue(e.indisponivel());
        servidor.verify();
    }

    @Test
    void opcoesMunicipais_TrazRegimesEspeciaisEAjudaDoCodigo() {
        servidor.expect(requestTo(PROD + "/fiscalInfo/municipalOptions"))
                .andRespond(withSuccess("{\"authenticationType\":\"TOKEN\",\"supportsCancellation\":false,"
                        + "\"usesSpecialTaxRegimes\":true,\"municipalServiceCodeHelp\":\"Informe o código CTISS.\"}",
                        MediaType.APPLICATION_JSON));

        assertEquals(new AsaasClinicaClient.OpcoesMunicipais("TOKEN", false, true, "Informe o código CTISS."),
                client.opcoesMunicipais(CLINICA));
        servidor.verify();
    }

    @Test
    void servicosMunicipais_PaginadoComESemBusca() {
        servidor.expect(requestTo(PROD + "/fiscalInfo/services?description=odonto&offset=20&limit=10"))
                .andExpect(method(HttpMethod.GET))
                .andExpect(header("access_token", CLINICA.apiKey()))
                .andRespond(withSuccess("{\"object\":\"list\",\"hasMore\":true,\"totalCount\":31,\"limit\":10,\"offset\":20,"
                        + "\"data\":[{\"id\":\"3544\",\"description\":\"4.12 - Odontologia\",\"issTax\":2.5},"
                        + "{\"id\":null,\"description\":\"sem id\"}]}", MediaType.APPLICATION_JSON));
        servidor.expect(requestTo(PROD + "/fiscalInfo/services?offset=0&limit=100"))
                .andRespond(withSuccess("{\"object\":\"list\",\"hasMore\":false,\"totalCount\":0,\"data\":[]}",
                        MediaType.APPLICATION_JSON));

        PaginaServicos pagina = client.servicosMunicipais(CLINICA, " odonto ", 20, 10);
        assertEquals(1, pagina.servicos().size(), "item sem id é descartado");
        assertEquals(new AsaasClinicaClient.ServicoMunicipal("3544", "4.12 - Odontologia", new BigDecimal("2.5")),
                pagina.servicos().get(0));
        assertTrue(pagina.temMais());
        assertEquals(31, pagina.total());

        PaginaServicos vazia = client.servicosMunicipais(CLINICA, "  ", 0, 100);
        assertTrue(vazia.servicos().isEmpty());
        assertEquals(0, vazia.total());
        servidor.verify();
    }

    @Test
    void criarCliente_EnviaOEnderecoSemCidade_EOToStringNaoMostra() {
        servidor.expect(requestTo(PROD + "/customers"))
                .andExpect(method(HttpMethod.POST))
                .andExpect(jsonPath("$.postalCode").value("01310100"))
                .andExpect(jsonPath("$.address").value("Avenida Paulista"))
                .andExpect(jsonPath("$.addressNumber").value("1000"))
                .andExpect(jsonPath("$.complement").value("Sala 5"))
                .andExpect(jsonPath("$.province").value("Bela Vista"))
                .andExpect(jsonPath("$.city").doesNotExist())
                .andRespond(withSuccess("{\"id\":\"cus_1\"}", MediaType.APPLICATION_JSON));
        NovoCliente novo = new NovoCliente("Maria Souza", "52998224725", null, null, null,
                new EnderecoCliente("01310-100", " Avenida Paulista ", "1000", "Sala 5", "Bela Vista"));

        assertEquals("cus_1", client.criarCliente(CLINICA, novo));
        assertFalse(novo.toString().contains("Paulista") || novo.toString().contains("01310"));
        servidor.verify();
    }

    @Test
    void atualizarCliente_CampoVazioOuCepMalformadoNaoVai() {
        servidor.expect(requestTo(PROD + "/customers/cus_1"))
                .andExpect(method(HttpMethod.PUT))
                .andExpect(jsonPath("$.postalCode").doesNotExist())
                .andExpect(jsonPath("$.address").value("Rua A"))
                .andExpect(jsonPath("$.addressNumber").doesNotExist())
                .andExpect(jsonPath("$.complement").doesNotExist())
                .andExpect(jsonPath("$.province").doesNotExist())
                .andRespond(withSuccess("{\"id\":\"cus_1\"}", MediaType.APPLICATION_JSON));
        servidor.expect(requestTo(PROD + "/customers/cus_1"))
                .andExpect(jsonPath("$.postalCode").doesNotExist())
                .andExpect(jsonPath("$.address").doesNotExist())
                .andRespond(withSuccess("{\"id\":\"cus_1\"}", MediaType.APPLICATION_JSON));

        client.atualizarCliente(CLINICA, "cus_1", new NovoCliente("Maria", "52998224725", null, null, null,
                new EnderecoCliente("0131", "Rua A", " ", null, "")));
        client.atualizarCliente(CLINICA, "cus_1", new NovoCliente("Maria", "52998224725", null, null, null));
        servidor.verify();
    }
    // ───────────── notas fiscais (Fase 2) ─────────────

    private static final AsaasClinicaClient.Impostos IMPOSTOS = new AsaasClinicaClient.Impostos(false, new BigDecimal("2.5"),
            BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO);

    @Test
    void agendarNotaFiscal_VinculadaLevaOPagamentoEOServicoDaLista() {
        servidor.expect(requestTo(PROD + "/invoices"))
                .andExpect(method(HttpMethod.POST))
                .andExpect(header("access_token", CLINICA.apiKey()))
                .andExpect(jsonPath("$.payment").value("pay_1"))
                .andExpect(jsonPath("$.customer").doesNotExist())
                .andExpect(jsonPath("$.serviceDescription").value("Prestação de serviços odontológicos"))
                .andExpect(jsonPath("$.observations").value(""))
                .andExpect(jsonPath("$.value").value(150.5))
                .andExpect(jsonPath("$.deductions").value(0))
                .andExpect(jsonPath("$.effectiveDate").value("2026-12-13"))
                .andExpect(jsonPath("$.municipalServiceId").value("3544"))
                .andExpect(jsonPath("$.municipalServiceCode").doesNotExist())
                .andExpect(jsonPath("$.municipalServiceName").value("4.12 - Odontologia"))
                .andExpect(jsonPath("$.externalReference").value("nota_1"))
                .andExpect(jsonPath("$.updatePayment").doesNotExist())
                .andExpect(jsonPath("$.taxes.retainIss").value(false))
                .andExpect(jsonPath("$.taxes.iss").value(2.5))
                .andExpect(jsonPath("$.taxes.ir").value(0))
                .andRespond(withSuccess("{\"object\":\"invoice\",\"id\":\"inv_1\",\"status\":\"SCHEDULED\",\"value\":150.5,"
                        + "\"effectiveDate\":\"2026-12-13\",\"payment\":\"pay_1\",\"externalReference\":\"nota_1\"}",
                        MediaType.APPLICATION_JSON));

        AsaasClinicaClient.NotaFiscal n = client.agendarNotaFiscal(CLINICA, new AsaasClinicaClient.NovaNotaFiscal("pay_1", null,
                "Prestação de serviços odontológicos", null, new BigDecimal("150.50"), java.time.LocalDate.of(2026, 12, 13),
                "3544", null, "4.12 - Odontologia", IMPOSTOS, "nota_1"));

        assertEquals("inv_1", n.id());
        assertEquals("SCHEDULED", n.status());
        assertEquals("nota_1", n.externalReference());
        servidor.verify();
    }

    @Test
    void agendarNotaFiscal_AvulsaLevaOClienteEOCodigoManual() {
        servidor.expect(requestTo(PROD + "/invoices"))
                .andExpect(jsonPath("$.customer").value("cus_1"))
                .andExpect(jsonPath("$.payment").doesNotExist())
                .andExpect(jsonPath("$.municipalServiceCode").value("0412"))
                .andExpect(jsonPath("$.municipalServiceId").doesNotExist())
                .andRespond(withSuccess("{\"id\":\"inv_2\",\"status\":\"SCHEDULED\"}", MediaType.APPLICATION_JSON));

        client.agendarNotaFiscal(CLINICA, new AsaasClinicaClient.NovaNotaFiscal(null, "cus_1", "Serviços", null,
                BigDecimal.TEN, java.time.LocalDate.of(2026, 12, 13), null, "0412", "Odontologia", IMPOSTOS, "nota_2"));
        servidor.verify();
    }

    @Test
    void autorizarCancelarEConsultar() {
        servidor.expect(requestTo(PROD + "/invoices/inv_1/authorize")).andExpect(method(HttpMethod.POST))
                .andRespond(withSuccess("{\"id\":\"inv_1\",\"status\":\"AUTHORIZED\",\"number\":\"77\",\"validationCode\":\"X9\","
                        + "\"rpsSerie\":\"A\",\"rpsNumber\":12,\"pdfUrl\":\"https://a/n.pdf\",\"xmlUrl\":\"https://a/n.xml\"}",
                        MediaType.APPLICATION_JSON));
        servidor.expect(requestTo(PROD + "/invoices/inv_1/cancel")).andExpect(method(HttpMethod.POST))
                .andRespond(withSuccess("{\"id\":\"inv_1\",\"status\":\"PROCESSING_CANCELLATION\"}", MediaType.APPLICATION_JSON));
        servidor.expect(requestTo(PROD + "/invoices/inv_1")).andExpect(method(HttpMethod.GET))
                .andRespond(withSuccess("{\"id\":\"inv_1\",\"status\":\"CANCELED\"}", MediaType.APPLICATION_JSON));

        AsaasClinicaClient.NotaFiscal a = client.autorizarNotaFiscal(CLINICA, "inv_1");
        assertEquals("77", a.numero());
        assertEquals("X9", a.codigoVerificacao());
        assertEquals("12", a.rpsNumero());
        assertEquals("https://a/n.pdf", a.pdfUrl());
        assertEquals("PROCESSING_CANCELLATION", client.cancelarNotaFiscal(CLINICA, "inv_1").status());
        assertEquals("CANCELED", client.consultarNotaFiscal(CLINICA, "inv_1").status());
        servidor.verify();
    }

    @Test
    void buscarNotasPorReferencia_SoAsDaMesmaReferencia() {
        servidor.expect(requestTo(PROD + "/invoices?externalReference=nota_1&limit=10"))
                .andRespond(withSuccess("{\"data\":[{\"id\":\"inv_1\",\"status\":\"SCHEDULED\",\"externalReference\":\"nota_1\"},"
                        + "{\"id\":\"inv_9\",\"status\":\"SCHEDULED\",\"externalReference\":\"outra\"}]}", MediaType.APPLICATION_JSON));

        List<AsaasClinicaClient.NotaFiscal> notas = client.buscarNotasPorReferencia(CLINICA, "nota_1");

        assertEquals(1, notas.size());
        assertEquals("inv_1", notas.get(0).id());
        servidor.verify();
    }

    @Test
    void notaFiscal_MensagemDaPrefeituraSemDocumentoEToStringSemDados() throws Exception {
        AsaasClinicaClient.NotaFiscal n = AsaasClinicaClient.notaFiscal(tools.jackson.databind.json.JsonMapper.builder().build()
                .readTree("{\"id\":\"inv_1\",\"status\":\"ERROR\",\"statusDescription\":\"CPF 529.982.247-25 irregular\"}"));

        assertFalse(n.mensagem().contains("529.982.247-25"), n.mensagem());
        assertTrue(n.mensagem().startsWith("CPF "));
        assertFalse(n.toString().contains("CPF"));
    }

    @Test
    void agendarNotaFiscal_RespostaSemId_Erro() {
        servidor.expect(requestTo(PROD + "/invoices")).andRespond(withSuccess("{}", MediaType.APPLICATION_JSON));
        assertThrows(AsaasClinicaApiException.class, () -> client.agendarNotaFiscal(CLINICA, new AsaasClinicaClient.NovaNotaFiscal(
                null, "cus_1", "Serviços", null, BigDecimal.TEN, java.time.LocalDate.of(2026, 12, 13), "1", null, "x", IMPOSTOS, "n")));
    }

    /** Conta de pessoa física no sandbox: municipalOptions 400 invalid_person_type. O código fica disponível para a regra. */
    @Test
    void opcoesMunicipais_ContaPessoaFisica_CodigoInvalidPersonType() {
        servidor.expect(requestTo(PROD + "/fiscalInfo/municipalOptions"))
                .andRespond(withStatus(HttpStatus.BAD_REQUEST).contentType(MediaType.APPLICATION_JSON)
                        .body("{\"errors\":[{\"code\":\"invalid_person_type\",\"description\":\"Disponível apenas para pessoa jurídica.\"}]}"));

        AsaasClinicaApiException e = assertThrows(AsaasClinicaApiException.class, () -> client.opcoesMunicipais(CLINICA));

        assertEquals(400, e.status());
        assertTrue(e.temCodigo("invalid_person_type"));
        assertFalse(e.temCodigo("invalid_fiscal_info"));
        servidor.verify();
    }
}
