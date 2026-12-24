package com.example.demo.controller;

import com.example.demo.asaasfinanceiro.AsaasClinicaApiException;
import com.example.demo.asaasfinanceiro.AsaasClinicaClient;
import com.example.demo.asaasfinanceiro.AsaasClinicaClient.Acesso;
import com.example.demo.asaasfinanceiro.AsaasFinanceiroIndices;
import com.example.demo.asaasfinanceiro.CriptografiaAsaasFinanceiro;
import com.example.demo.enums.AmbienteAsaasEnum;
import com.example.demo.enums.CicloAssinaturaEnum;
import com.example.demo.enums.PlanoEnum;
import com.example.demo.enums.RoleEnum;
import com.example.demo.enums.StatusAssinaturaEnum;
import com.example.demo.enums.SyncStatusAsaasEnum;
import com.example.demo.model.AsaasFinanceiroConexao;
import com.example.demo.model.Clinica;
import com.example.demo.model.User;
import com.example.demo.repository.AsaasFinanceiroConexaoRepository;
import org.bson.Document;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIf;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import tools.jackson.databind.JsonNode;

import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.reset;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.request;

/**
 * Conexão da conta Asaas da própria clínica: só dono/sócio, só Pro/Master para conectar, chave cifrada e nunca
 * devolvida, webhook próprio por clínica, e nenhum contato com a integração da assinatura do Bokka.
 */
@SpringBootTest(properties = {"spring.mongodb.uri=mongodb://localhost:27017/tmp_teste_asaas_financeiro",
        "asaas-financeiro.encryption-key=" + AsaasFinanceiroIntegracaoTest.CHAVE_AES,
        "asaas-financeiro.webhook-base-url=https://api.bokka.test/",
        "asaas-financeiro.ambiente=PRODUCAO",
        "asaas-financeiro.consulta-timeout-ms=2000"})
@AutoConfigureMockMvc
@ExtendWith(OutputCaptureExtension.class)
@EnabledIf("com.example.demo.controller.AssinaturaTestBase#mongoLocalDisponivel")
class AsaasFinanceiroIntegracaoTest extends AssinaturaTestBase {

    static final String CHAVE_AES = "AAECAwQFBgcICQoLDA0ODxAREhMUFRYXGBkaGxwdHh8=";
    static final String CHAVE_ASAAS = "$aact_prod_000MzkwODA2MWY2OGM3MWRlMDU2NWM3MzJlNzZmNGZhZGY6OmNsaW5pY2FfYQ";
    private static final String STATUS = "/api/financeiro/asaas/status";
    private static final String CONECTAR = "/api/financeiro/asaas/conectar";
    private static final String DESCONECTAR = "/api/financeiro/asaas/desconectar";

    @MockitoBean AsaasClinicaClient asaasClinica;
    @Autowired AsaasFinanceiroConexaoRepository conexaoRepository;
    @Autowired CriptografiaAsaasFinanceiro cripto;
    @Autowired AsaasFinanceiroIndices indices;

    private Clinica clinica;
    private User dono;

    @BeforeEach
    void prepararAsaasDaClinica() {
        indices.criar();
        reset(asaasClinica);
        when(asaasClinica.statusConta(any())).thenReturn(new AsaasClinicaClient.StatusConta("APPROVED", "APPROVED", "APPROVED", "APPROVED"));
        when(asaasClinica.dadosComerciais(any())).thenReturn(new AsaasClinicaClient.DadosComerciais("Sorriso Ltda", "fin@sorriso.com"));
        when(asaasClinica.opcoesMunicipais(any())).thenReturn(new AsaasClinicaClient.OpcoesMunicipais("CERTIFICATE", true));
        when(asaasClinica.criarWebhook(any(), any())).thenReturn("wh_1");
        clinica = clinica();
        ativa(clinica, PlanoEnum.PRO, CicloAssinaturaEnum.MENSAL, "sub_" + clinica.getId(), HOJE.plusDays(20));
        dono = usuario(clinica, RoleEnum.PROPRIETARIO);
    }

    private MockHttpServletResponse conectar(User ator, String chave) throws Exception {
        return chamar(HttpMethod.POST, CONECTAR, ator, chave == null ? "{}" : JSON.writeValueAsString(java.util.Map.of("apiKey", chave)));
    }

    private Document documento(Clinica c) {
        return mongoTemplate.findOne(Query.query(Criteria.where("clinicaId").is(c.getId())), Document.class,
                "asaas_financeiro_conexoes");
    }

    private Acesso acessoEsperado() {
        return new Acesso(AmbienteAsaasEnum.PRODUCAO, CHAVE_ASAAS);
    }

    // ───────────── conectar ─────────────

    @Test
    void conectar_ValidaCadastraWebhookECifra_SemNuncaDevolverOuLogarAChave(CapturedOutput saida) throws Exception {
        // Só a saída deste teste: o MockMvc imprime a requisição (com a chave de teste) quando OUTRO teste falha
        int inicioDaSaida = saida.getAll().length();
        MockHttpServletResponse r = conectar(dono, "  " + CHAVE_ASAAS + "\n");

        assertEquals(200, r.getStatus(), r.getContentAsString());
        JsonNode j = json(r);
        assertTrue(j.get("conectado").asBoolean());
        assertEquals("PRODUCAO", j.get("ambiente").asString());
        assertEquals(CHAVE_ASAAS.substring(CHAVE_ASAAS.length() - 4), j.get("apiKeyUltimos4").asString());
        assertEquals("Sorriso Ltda", j.get("contaNome").asString());
        assertEquals("APPROVED", j.get("contaStatusKyc").asString());
        assertTrue(j.get("municipioIntegrado").asBoolean());
        assertEquals("ATIVO", j.get("syncStatus").asString());

        ArgumentCaptor<AsaasClinicaClient.NovoWebhook> webhook = ArgumentCaptor.forClass(AsaasClinicaClient.NovoWebhook.class);
        verify(asaasClinica).statusConta(acessoEsperado());
        verify(asaasClinica).criarWebhook(eq(acessoEsperado()), webhook.capture());
        AsaasClinicaClient.NovoWebhook w = webhook.getValue();
        assertEquals("https://api.bokka.test/api/public/webhooks/asaas-financeiro/" + clinica.getId(), w.url());
        assertEquals("fin@sorriso.com", w.email());
        assertTrue(w.authToken().matches("[0-9a-f]{64}"), "token de 64 caracteres, sem espaços");
        assertTrue(w.eventos().containsAll(List.of("PAYMENT_RECEIVED", "PAYMENT_CONFIRMED", "PAYMENT_OVERDUE")));

        Document d = documento(clinica);
        String chaveCifrada = d.getString("apiKeyEncrypted");
        String tokenCifrado = d.getString("webhookTokenEncrypted");
        assertTrue(chaveCifrada.startsWith("v1.") && tokenCifrado.startsWith("v1."));
        assertEquals(CHAVE_ASAAS, cripto.decifrar(clinica.getId(), CriptografiaAsaasFinanceiro.CAMPO_API_KEY, chaveCifrada));
        assertEquals(w.authToken(), cripto.decifrar(clinica.getId(), CriptografiaAsaasFinanceiro.CAMPO_WEBHOOK_TOKEN, tokenCifrado));
        assertEquals("wh_1", d.getString("webhookIdAsaas"));
        assertEquals(dono.getId(), d.getString("conectadoPorUserId"));
        assertFalse(d.toJson().contains(CHAVE_ASAAS) || d.toJson().contains(w.authToken()));

        // A chave e o token não aparecem em nenhuma resposta nem em nenhum log
        String status = get(STATUS, dono).getContentAsString();
        for (String resposta : List.of(r.getContentAsString(), status)) {
            assertFalse(resposta.contains(CHAVE_ASAAS) || resposta.contains(chaveCifrada) || resposta.contains(w.authToken())
                    || resposta.contains(tokenCifrado), resposta);
        }
        chamar(HttpMethod.POST, DESCONECTAR, dono, null);
        String tudo = saida.getAll().substring(inicioDaSaida);
        int ondeChave = tudo.indexOf(CHAVE_ASAAS);
        int ondeToken = tudo.indexOf(w.authToken());
        int onde = Math.max(ondeChave, ondeToken);
        assertTrue(onde < 0, "vazou (chave=" + ondeChave + ", token=" + ondeToken + "): "
                + (onde < 0 ? "" : tudo.substring(Math.max(0, onde - 600), Math.min(tudo.length(), onde + 100))));
        assertFalse(tudo.contains(CHAVE_ASAAS.substring(10, 40)));
        verifyNoInteractions(asaas);
    }

    @Test
    void conectar_SoProprietarioOuSocio_PermissaoConfiguracoesNaoBasta() throws Exception {
        assertEquals(200, conectar(usuario(clinica, RoleEnum.SOCIO), CHAVE_ASAAS).getStatus());
        for (RoleEnum role : List.of(RoleEnum.ADMINISTRADOR, RoleEnum.DENTISTA, RoleEnum.FINANCEIRO, RoleEnum.RECEPCIONISTA)) {
            User outro = usuario(clinica, role);
            erro(conectar(outro, CHAVE_ASAAS), 403, "Somente o proprietário ou sócio pode gerenciar a conta Asaas do consultório.");
            erro(get(STATUS, outro), 403, "Somente o proprietário ou sócio pode gerenciar a conta Asaas do consultório.");
            erro(chamar(HttpMethod.POST, DESCONECTAR, outro, null), 403,
                    "Somente o proprietário ou sócio pode gerenciar a conta Asaas do consultório.");
        }
        assertTrue(json(get(STATUS, dono)).get("conectado").asBoolean(), "ninguém sem cargo desconectou");
        int semLogin = chamar(HttpMethod.GET, STATUS, null, null).getStatus();
        assertTrue(semLogin == 401 || semLogin == 403, "sem login: " + semLogin);
    }

    @Test
    void planoStart_BloqueiaSoConectar_StatusEDesconectarContinuamLiberados() throws Exception {
        assertEquals(200, conectar(dono, CHAVE_ASAAS).getStatus());
        // Rebaixou para o Start depois de conectar
        mongoTemplate.updateFirst(Query.query(Criteria.where("clinicaId").is(clinica.getId())),
                new org.springframework.data.mongodb.core.query.Update().set("plano", PlanoEnum.START), "assinaturas");

        MockHttpServletResponse bloqueado = conectar(dono, CHAVE_ASAAS);
        assertEquals(403, bloqueado.getStatus());
        assertEquals("FORA_DO_PLANO", json(bloqueado).get("codigo").asString());
        assertEquals(200, get(STATUS, dono).getStatus());
        MockHttpServletResponse saiu = chamar(HttpMethod.POST, DESCONECTAR, dono, null);
        assertEquals(200, saiu.getStatus(), saiu.getContentAsString());
        assertFalse(json(saiu).get("conectado").asBoolean());

        Clinica start = clinica();
        ativa(start, PlanoEnum.START, CicloAssinaturaEnum.MENSAL, "sub_s", HOJE.plusDays(10));
        assertEquals(403, conectar(usuario(start, RoleEnum.PROPRIETARIO), CHAVE_ASAAS).getStatus());
        assertTrue(PlanoEnum.PRO.asaasFinanceiro() && PlanoEnum.MASTER.asaasFinanceiro() && !PlanoEnum.START.asaasFinanceiro());
    }

    @Test
    void testeGratisECortesia_ConectamComoNoRestoDoSistema() throws Exception {
        Clinica trial = clinica();
        assinatura(trial, b -> b.status(StatusAssinaturaEnum.TRIAL).trialInicio(HOJE).trialFim(HOJE.plusDays(7)));
        Clinica cortesia = clinica();
        assinatura(cortesia, b -> b.status(StatusAssinaturaEnum.CORTESIA));

        assertEquals(200, conectar(usuario(trial, RoleEnum.PROPRIETARIO), CHAVE_ASAAS).getStatus());
        assertEquals(200, conectar(usuario(cortesia, RoleEnum.PROPRIETARIO), CHAVE_ASAAS).getStatus());
    }

    @Test
    void chaveRecusadaPeloAsaas_ErroNoCampoSemGravarNemCriarWebhook() throws Exception {
        when(asaasClinica.statusConta(any())).thenThrow(new AsaasClinicaApiException(401, "invalid_access_token"));

        MockHttpServletResponse r = conectar(dono, CHAVE_ASAAS);

        assertEquals(400, r.getStatus());
        assertEquals("Chave de API recusada pelo Asaas. Confira se copiou a chave inteira e se ela é da conta de produção.",
                json(r).get("mensagem").get("apiKey").asString());
        verify(asaasClinica, never()).criarWebhook(any(), any());
        assertNull(documento(clinica));
    }

    @Test
    void asaasForaDoAr_503SemGravarNemCriarWebhook() throws Exception {
        for (int status : new int[]{0, 429, 500}) {
            reset(asaasClinica);
            when(asaasClinica.statusConta(any())).thenThrow(status == 0
                    ? new AsaasClinicaApiException("Falha de comunicação com o Asaas.", null)
                    : new AsaasClinicaApiException(status, ""));
            erro(conectar(dono, CHAVE_ASAAS), 503, "O Asaas não respondeu. Tente novamente em alguns minutos.");
        }
        verify(asaasClinica, never()).criarWebhook(any(), any());
        assertNull(documento(clinica));
    }

    @Test
    void webhookRecusadoOuContaSemEmail_NaoGrava() throws Exception {
        when(asaasClinica.criarWebhook(any(), any())).thenThrow(new AsaasClinicaApiException(400, "invalid_url"));
        assertEquals(400, conectar(dono, CHAVE_ASAAS).getStatus());
        assertNull(documento(clinica));

        when(asaasClinica.dadosComerciais(any())).thenReturn(new AsaasClinicaClient.DadosComerciais("Ana", null));
        erro(conectar(dono, CHAVE_ASAAS), 400,
                "A conta Asaas não tem e-mail cadastrado. Complete os dados comerciais no Asaas e tente novamente.");
        assertNull(documento(clinica));
    }

    @Test
    void municipioNaoAtendidoOuSemResposta_NaoImpedeAConexao() throws Exception {
        when(asaasClinica.opcoesMunicipais(any())).thenThrow(new AsaasClinicaApiException(400, ""));
        assertFalse(json(conectar(dono, CHAVE_ASAAS)).get("municipioIntegrado").asBoolean());

        Clinica outra = clinica();
        ativa(outra, PlanoEnum.MASTER, CicloAssinaturaEnum.ANUAL, "sub_o", HOJE.plusDays(100));
        doThrow(new AsaasClinicaApiException(503, "")).when(asaasClinica).opcoesMunicipais(any());
        assertTrue(json(conectar(usuario(outra, RoleEnum.PROPRIETARIO), CHAVE_ASAAS)).get("municipioIntegrado").isNull());
    }

    @Test
    void jaConectada_409SemChamarOAsaas() throws Exception {
        assertEquals(200, conectar(dono, CHAVE_ASAAS).getStatus());
        reset(asaasClinica);

        erro(conectar(dono, "$aact_prod_outra_chave_qualquer_da_mesma_clinica"), 409,
                "Já existe uma conta Asaas conectada. Desconecte a conta atual antes de conectar outra.");
        verifyNoInteractions(asaasClinica);
    }

    @Test
    void conexaoSimultanea_QuemPerdeRemoveOWebhookQueCriou() throws Exception {
        // Outra requisição grava a conexão enquanto esta cadastrava o webhook
        when(asaasClinica.criarWebhook(any(), any())).thenAnswer(i -> {
            conexaoRepository.save(AsaasFinanceiroConexao.builder().clinicaId(clinica.getId())
                    .apiKeyEncrypted("v1.outra").syncStatus(SyncStatusAsaasEnum.ATIVO).build());
            return "wh_perdedor";
        });

        erro(conectar(dono, CHAVE_ASAAS), 409,
                "Já existe uma conta Asaas conectada. Desconecte a conta atual antes de conectar outra.");
        verify(asaasClinica).removerWebhook(acessoEsperado(), "wh_perdedor");
        assertEquals("v1.outra", documento(clinica).getString("apiKeyEncrypted"));
    }

    @Test
    void limiteDeTentativasPorClinica() throws Exception {
        when(asaasClinica.statusConta(any())).thenThrow(new AsaasClinicaApiException(401, ""));
        for (int i = 0; i < 10; i++) {
            assertEquals(400, conectar(dono, CHAVE_ASAAS).getStatus());
        }
        erro(conectar(dono, CHAVE_ASAAS), 429, "Muitas tentativas de conexão. Aguarde alguns minutos e tente novamente.");
    }

    @Test
    void chaveVaziaOuCurta_400DeValidacaoSemChamarOAsaas() throws Exception {
        assertEquals(400, conectar(dono, null).getStatus());
        assertEquals(400, conectar(dono, "curta").getStatus());
        verifyNoInteractions(asaasClinica);
    }

    @Test
    void chaveCurtaDepoisDoTrim_400NoCampoSemGastarTentativaNemChamarOAsaas() throws Exception {
        for (int i = 0; i < 12; i++) {
            MockHttpServletResponse r = conectar(dono, " ".repeat(18) + "abc\n");
            assertEquals(400, r.getStatus(), r.getContentAsString());
            assertEquals("Chave de API do Asaas com tamanho inválido.", json(r).get("mensagem").get("apiKey").asString());
        }
        verifyNoInteractions(asaasClinica);
        assertEquals(200, conectar(dono, CHAVE_ASAAS).getStatus(), "a validação não consome o limite de 10 tentativas");
    }

    // ───────────── status ─────────────

    @Test
    void status_SemConexao() throws Exception {
        JsonNode j = json(get(STATUS, dono));
        assertFalse(j.get("conectado").asBoolean());
        assertEquals("DESCONECTADO", j.get("syncStatus").asString());
        assertTrue(j.get("apiKeyUltimos4").isNull());
        verifyNoInteractions(asaasClinica);
    }

    @Test
    void status_ConsultaKycEMunicipioEmParalelo() throws Exception {
        assertEquals(200, conectar(dono, CHAVE_ASAAS).getStatus());
        CountDownLatch juntas = new CountDownLatch(2);
        doAnswer(i -> {
            juntas.countDown();
            if (!juntas.await(1500, TimeUnit.MILLISECONDS)) {
                throw new AsaasClinicaApiException("sequencial", null);
            }
            return new AsaasClinicaClient.StatusConta("AWAITING_APPROVAL", null, null, null);
        }).when(asaasClinica).statusConta(any());
        doAnswer(i -> {
            juntas.countDown();
            if (!juntas.await(1500, TimeUnit.MILLISECONDS)) {
                throw new AsaasClinicaApiException("sequencial", null);
            }
            return new AsaasClinicaClient.OpcoesMunicipais("TOKEN", false);
        }).when(asaasClinica).opcoesMunicipais(any());

        JsonNode j = json(get(STATUS, dono));

        assertTrue(j.get("asaasRespondeu").asBoolean(), j.toString());
        assertEquals("AWAITING_APPROVAL", j.get("contaStatusKyc").asString());
        assertTrue(j.get("municipioIntegrado").asBoolean());
        assertEquals("AWAITING_APPROVAL", documento(clinica).getString("contaStatusKyc"));
    }

    @Test
    void status_ChaveRevogadaMarcaErroAuthEAvisa_EVoltaAoNormalQuandoOAsaasAceita() throws Exception {
        assertEquals(200, conectar(dono, CHAVE_ASAAS).getStatus());
        when(asaasClinica.statusConta(any())).thenThrow(new AsaasClinicaApiException(401, "invalid_access_token"));

        JsonNode j = json(get(STATUS, dono));
        assertEquals("ERRO_AUTH", j.get("syncStatus").asString());
        assertTrue(j.get("conectado").asBoolean());
        assertFalse(j.get("asaasRespondeu").asBoolean());
        assertTrue(j.get("aviso").asString().startsWith("O Asaas recusou a chave salva"));
        assertEquals("ERRO_AUTH", documento(clinica).getString("syncStatus"));

        reset(asaasClinica);
        when(asaasClinica.statusConta(any())).thenReturn(new AsaasClinicaClient.StatusConta("APPROVED", null, null, null));
        when(asaasClinica.opcoesMunicipais(any())).thenReturn(new AsaasClinicaClient.OpcoesMunicipais("TOKEN", true));
        assertEquals("ATIVO", json(get(STATUS, dono)).get("syncStatus").asString());
    }

    @Test
    void status_403SoNoMunicipioNaoEhChaveRecusada_Mas401E() throws Exception {
        assertEquals(200, conectar(dono, CHAVE_ASAAS).getStatus());
        when(asaasClinica.statusConta(any())).thenReturn(new AsaasClinicaClient.StatusConta("PENDING", null, null, null));
        doThrow(new AsaasClinicaApiException(403, "")).when(asaasClinica).opcoesMunicipais(any());

        JsonNode j = json(get(STATUS, dono));
        assertEquals("ATIVO", j.get("syncStatus").asString(), j.toString());
        assertTrue(j.get("aviso").isNull());
        assertEquals("PENDING", j.get("contaStatusKyc").asString());
        assertTrue(j.get("municipioIntegrado").asBoolean(), "403 não diz nada sobre o município: fica o último valor");

        doThrow(new AsaasClinicaApiException(401, "invalid_access_token")).when(asaasClinica).opcoesMunicipais(any());
        assertEquals("ERRO_AUTH", json(get(STATUS, dono)).get("syncStatus").asString());
    }

    @Test
    void status_AsaasLentoRespondeNoPrazoComOsDadosGuardados() throws Exception {
        assertEquals(200, conectar(dono, CHAVE_ASAAS).getStatus());
        doAnswer(i -> {
            Thread.sleep(5000);
            return null;
        }).when(asaasClinica).statusConta(any());
        doAnswer(i -> {
            Thread.sleep(5000);
            return null;
        }).when(asaasClinica).opcoesMunicipais(any());

        long inicio = System.nanoTime();
        JsonNode j = json(get(STATUS, dono));
        long ms = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - inicio);

        assertTrue(ms < 4500, "levou " + ms + " ms");
        assertFalse(j.get("asaasRespondeu").asBoolean());
        assertEquals("APPROVED", j.get("contaStatusKyc").asString());
        assertEquals("ATIVO", j.get("syncStatus").asString());
    }

    // ───────────── eventos do webhook ─────────────

    private static final List<String> EVENTOS_DO_CARTAO = List.of("PAYMENT_PARTIALLY_REFUNDED", "PAYMENT_REFUND_IN_PROGRESS",
            "PAYMENT_CHARGEBACK_REQUESTED", "PAYMENT_CHARGEBACK_DISPUTE", "PAYMENT_AWAITING_CHARGEBACK_REVERSAL");

    private void esperarEventosGravados() throws Exception {
        for (int i = 0; i < 100 && documento(clinica).get("webhookEventos") == null; i++) {
            Thread.sleep(50);
        }
        assertTrue(documento(clinica).getList("webhookEventos", String.class).containsAll(EVENTOS_DO_CARTAO));
    }

    @Test
    void conexaoNova_AssinaOsEventosDoCartao_ENaoAtualizaDeNovo() throws Exception {
        assertEquals(200, conectar(dono, CHAVE_ASAAS).getStatus());
        ArgumentCaptor<AsaasClinicaClient.NovoWebhook> webhook = ArgumentCaptor.forClass(AsaasClinicaClient.NovoWebhook.class);
        verify(asaasClinica).criarWebhook(any(), webhook.capture());
        assertTrue(webhook.getValue().eventos().containsAll(EVENTOS_DO_CARTAO));
        esperarEventosGravados();
        assertEquals(200, get(STATUS, dono).getStatus());
        Thread.sleep(300);
        verify(asaasClinica, never()).atualizarEventosWebhook(any(), any(), any(), any());

        assertEquals(200, chamar(HttpMethod.POST, DESCONECTAR, dono, null).getStatus());
        assertFalse(documento(clinica).containsKey("webhookEventos"));
    }

    /** Clínica conectada antes do cartão: o webhook dela no Asaas não assina o chargeback, e ele nunca chegaria. */
    @Test
    void conexaoAntiga_OStatusAtualizaOsEventosUmaVez_MantendoOToken_ETentaDeNovoSeFalhar(CapturedOutput saida) throws Exception {
        int inicioDaSaida = saida.getAll().length();
        assertEquals(200, conectar(dono, CHAVE_ASAAS).getStatus());
        ArgumentCaptor<AsaasClinicaClient.NovoWebhook> webhook = ArgumentCaptor.forClass(AsaasClinicaClient.NovoWebhook.class);
        verify(asaasClinica).criarWebhook(any(), webhook.capture());
        String token = webhook.getValue().authToken();
        mongoTemplate.updateFirst(Query.query(Criteria.where("clinicaId").is(clinica.getId())),
                new org.springframework.data.mongodb.core.query.Update().unset("webhookEventos"), "asaas_financeiro_conexoes");

        doThrow(new AsaasClinicaApiException(400, "invalid " + token)).doNothing()
                .when(asaasClinica).atualizarEventosWebhook(any(), any(), any(), any());
        assertTrue(json(get(STATUS, dono)).get("asaasRespondeu").asBoolean(), "a falha não aparece para a clínica");
        verify(asaasClinica, org.mockito.Mockito.timeout(3000)).atualizarEventosWebhook(any(), any(), any(), any());
        Thread.sleep(300);
        assertNull(documento(clinica).get("webhookEventos"));

        assertEquals("ATIVO", json(get(STATUS, dono)).get("syncStatus").asString());
        esperarEventosGravados();
        ArgumentCaptor<List<String>> eventos = ArgumentCaptor.captor();
        verify(asaasClinica, org.mockito.Mockito.times(2))
                .atualizarEventosWebhook(eq(acessoEsperado()), eq("wh_1"), eq(token), eventos.capture());
        assertTrue(eventos.getValue().containsAll(EVENTOS_DO_CARTAO) && eventos.getValue().contains("PAYMENT_RECEIVED"));

        assertEquals(200, get(STATUS, dono).getStatus());
        Thread.sleep(300);
        verify(asaasClinica, org.mockito.Mockito.times(2)).atualizarEventosWebhook(any(), any(), any(), any());
        assertFalse(saida.getAll().substring(inicioDaSaida).contains(token), "o token nunca vai para o log, nem no erro do Asaas");
    }

    // ───────────── desconectar ─────────────

    @Test
    void desconectar_RemoveWebhookApagaSegredosEGuardaHistorico() throws Exception {
        assertEquals(200, conectar(dono, CHAVE_ASAAS).getStatus());
        User socio = usuario(clinica, RoleEnum.SOCIO);

        MockHttpServletResponse r = chamar(HttpMethod.POST, DESCONECTAR, socio, null);

        assertEquals(200, r.getStatus(), r.getContentAsString());
        JsonNode j = json(r);
        assertFalse(j.get("conectado").asBoolean());
        assertEquals("DESCONECTADO", j.get("syncStatus").asString());
        assertTrue(j.get("aviso").isNull());
        verify(asaasClinica).removerWebhook(acessoEsperado(), "wh_1");
        Document d = documento(clinica);
        assertFalse(d.containsKey("apiKeyEncrypted") || d.containsKey("webhookTokenEncrypted"));
        assertEquals("DESCONECTADO", d.getString("syncStatus"));
        assertEquals(socio.getId(), d.getString("desconectadoPorUserId"));
        assertEquals(dono.getId(), d.getString("conectadoPorUserId"), "histórico de quem conectou");
        assertNotNull(d.get("desconectadoEm"));

        // Desconectar de novo não chama o Asaas; conectar de novo reaproveita o histórico
        reset(asaasClinica);
        assertEquals(200, chamar(HttpMethod.POST, DESCONECTAR, dono, null).getStatus());
        verifyNoInteractions(asaasClinica);
        prepararMocksDeNovo();
        assertEquals(200, conectar(dono, CHAVE_ASAAS).getStatus());
        assertEquals(1, conexaoRepository.findAll().stream().filter(c -> clinica.getId().equals(c.getClinicaId())).count());
        assertTrue(documento(clinica).get("desconectadoEm") == null);
    }

    private void prepararMocksDeNovo() {
        when(asaasClinica.statusConta(any())).thenReturn(new AsaasClinicaClient.StatusConta("APPROVED", null, null, null));
        when(asaasClinica.dadosComerciais(any())).thenReturn(new AsaasClinicaClient.DadosComerciais("Sorriso Ltda", "fin@sorriso.com"));
        when(asaasClinica.opcoesMunicipais(any())).thenReturn(new AsaasClinicaClient.OpcoesMunicipais("TOKEN", true));
        when(asaasClinica.criarWebhook(any(), any())).thenReturn("wh_2");
    }

    @Test
    void desconectar_WebhookJaRemovidoNoAsaas_SegueNormal() throws Exception {
        assertEquals(200, conectar(dono, CHAVE_ASAAS).getStatus());
        doThrow(new AsaasClinicaApiException(404, "")).when(asaasClinica).removerWebhook(any(), any());

        JsonNode j = json(chamar(HttpMethod.POST, DESCONECTAR, dono, null));

        assertFalse(j.get("conectado").asBoolean());
        assertTrue(j.get("aviso").isNull());
    }

    @Test
    void desconectar_ChaveRecusada_ApagaAquiEAvisaParaRemoverNoPainel() throws Exception {
        assertEquals(200, conectar(dono, CHAVE_ASAAS).getStatus());
        doThrow(new AsaasClinicaApiException(401, "invalid_access_token")).when(asaasClinica).removerWebhook(any(), any());

        JsonNode j = json(chamar(HttpMethod.POST, DESCONECTAR, dono, null));

        assertFalse(j.get("conectado").asBoolean());
        assertTrue(j.get("aviso").asString().contains("Remova o webhook"));
        assertFalse(documento(clinica).containsKey("apiKeyEncrypted"));
    }

    @Test
    void desconectar_AsaasForaDoAr_503ENadaMuda() throws Exception {
        assertEquals(200, conectar(dono, CHAVE_ASAAS).getStatus());
        String antes = documento(clinica).getString("apiKeyEncrypted");
        doThrow(new AsaasClinicaApiException(502, "")).when(asaasClinica).removerWebhook(any(), any());

        erro(chamar(HttpMethod.POST, DESCONECTAR, dono, null), 503, "O Asaas não respondeu. Tente novamente em alguns minutos.");
        assertEquals(antes, documento(clinica).getString("apiKeyEncrypted"));
        assertEquals("ATIVO", documento(clinica).getString("syncStatus"));
    }

    // ───────────── isolamento entre clínicas ─────────────

    @Test
    void outraClinicaNaoVeNemMexeNaConexao() throws Exception {
        assertEquals(200, conectar(dono, CHAVE_ASAAS).getStatus());
        Clinica b = clinica();
        ativa(b, PlanoEnum.PRO, CicloAssinaturaEnum.MENSAL, "sub_b", HOJE.plusDays(10));
        User donoB = usuario(b, RoleEnum.PROPRIETARIO);
        reset(asaasClinica);

        JsonNode statusB = json(get(STATUS, donoB));
        assertFalse(statusB.get("conectado").asBoolean());
        assertTrue(statusB.get("contaNome").isNull());
        assertEquals(200, chamar(HttpMethod.POST, DESCONECTAR, donoB, null).getStatus());
        verifyNoInteractions(asaasClinica);
        assertEquals("ATIVO", documento(clinica).getString("syncStatus"));
    }

    @Test
    void indiceUnicoPorClinicaExiste() {
        assertTrue(mongoTemplate.indexOps(AsaasFinanceiroConexao.class).getIndexInfo().stream()
                .anyMatch(i -> i.isUnique() && i.getName().equals("clinica_unique")));
    }

    // ───────────── webhook (stub) ─────────────

    private MockHttpServletResponse webhookFinanceiro(String clinicaId, String token) throws Exception {
        var req = request(HttpMethod.POST, "/api/public/webhooks/asaas-financeiro/" + clinicaId)
                .contentType(MediaType.APPLICATION_JSON).content("{\"id\":\"evt_1\",\"event\":\"PAYMENT_RECEIVED\"}");
        if (token != null) {
            req.header("asaas-access-token", token);
        }
        return mvc.perform(req).andReturn().getResponse();
    }

    private MockHttpServletResponse webhookFinanceiroDoIp(String ip, String clinicaId, String token) throws Exception {
        return mvc.perform(request(HttpMethod.POST, "/api/public/webhooks/asaas-financeiro/" + clinicaId)
                .contentType(MediaType.APPLICATION_JSON).content("{\"id\":\"evt_" + UUID.randomUUID() + "\",\"event\":\"PAYMENT_CREATED\"}").header("asaas-access-token", token)
                .with(r -> {
                    r.setRemoteAddr(ip);
                    return r;
                })).andReturn().getResponse();
    }

    @Test
    void webhook_VarrerClinicaIdOuChutarTokenBloqueiaOIp_SemAfetarOutros() throws Exception {
        assertEquals(200, conectar(dono, CHAVE_ASAAS).getStatus());
        ArgumentCaptor<AsaasClinicaClient.NovoWebhook> w = ArgumentCaptor.forClass(AsaasClinicaClient.NovoWebhook.class);
        verify(asaasClinica).criarWebhook(any(), w.capture());
        String token = w.getValue().authToken();

        for (int i = 0; i < 60; i++) {
            assertEquals(401, webhookFinanceiroDoIp("10.66.0.1", "clinica-" + i, token).getStatus(), "tentativa " + i);
        }
        assertEquals(429, webhookFinanceiroDoIp("10.66.0.1", "clinica-60", token).getStatus());
        assertEquals(429, webhookFinanceiroDoIp("10.66.0.1", clinica.getId(), token).getStatus(),
                "bloqueado antes de consultar o banco, mesmo com o token certo");
        assertEquals(200, webhookFinanceiroDoIp("10.66.0.2", clinica.getId(), token).getStatus(), "outro IP segue normal");
        for (int i = 0; i < 100; i++) {
            assertEquals(200, webhookFinanceiroDoIp("10.66.0.3", clinica.getId(), token).getStatus(),
                    "acerto não conta como falha");
        }
    }

    @Test
    void webhook_SoAceitaOTokenDaPropriaClinica_SemLogin() throws Exception {
        assertEquals(200, conectar(dono, CHAVE_ASAAS).getStatus());
        ArgumentCaptor<AsaasClinicaClient.NovoWebhook> w = ArgumentCaptor.forClass(AsaasClinicaClient.NovoWebhook.class);
        verify(asaasClinica).criarWebhook(any(), w.capture());
        String token = w.getValue().authToken();

        Clinica b = clinica();
        ativa(b, PlanoEnum.PRO, CicloAssinaturaEnum.MENSAL, "sub_wb", HOJE.plusDays(10));
        when(asaasClinica.criarWebhook(any(), any())).thenReturn("wh_b");
        assertEquals(200, conectar(usuario(b, RoleEnum.PROPRIETARIO), CHAVE_ASAAS).getStatus());

        assertEquals(200, webhookFinanceiro(clinica.getId(), token).getStatus());
        assertEquals(401, webhookFinanceiro(b.getId(), token).getStatus(), "token da A não vale na B");
        assertEquals(401, webhookFinanceiro(clinica.getId(), token.substring(1) + "0").getStatus());
        assertEquals(401, webhookFinanceiro(clinica.getId(), null).getStatus());
        assertEquals(401, webhookFinanceiro("clinica-que-nao-existe", token).getStatus());
        assertEquals(401, webhookFinanceiro(clinica.getId(), TOKEN_WEBHOOK).getStatus(), "token da assinatura do Bokka não vale aqui");

        assertEquals(200, chamar(HttpMethod.POST, DESCONECTAR, dono, null).getStatus());
        assertEquals(401, webhookFinanceiro(clinica.getId(), token).getStatus(), "desconectada: token apagado");
        verifyNoInteractions(asaas);
    }

    @Test
    void clinicaBloqueadaPorFalta_DePagamentoContinuaComOs402DeSempre() throws Exception {
        Clinica suspensa = clinica();
        assinatura(suspensa, b -> b.status(StatusAssinaturaEnum.SUSPENSA).plano(PlanoEnum.PRO).acessoPagoAte(LocalDate.of(2026, 1, 1)));
        assertEquals(402, conectar(usuario(suspensa, RoleEnum.PROPRIETARIO), CHAVE_ASAAS).getStatus());
        verifyNoInteractions(asaasClinica);
    }
}
