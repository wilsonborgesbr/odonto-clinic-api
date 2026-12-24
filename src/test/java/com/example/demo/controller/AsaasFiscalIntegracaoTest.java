package com.example.demo.controller;

import com.example.demo.asaasfinanceiro.AsaasClinicaApiException;
import com.example.demo.asaasfinanceiro.AsaasClinicaClient;
import com.example.demo.asaasfinanceiro.AsaasClinicaClient.InformacoesFiscais;
import com.example.demo.asaasfinanceiro.AsaasClinicaClient.OpcoesMunicipais;
import com.example.demo.asaasfinanceiro.AsaasClinicaClient.PaginaServicos;
import com.example.demo.asaasfinanceiro.AsaasClinicaClient.ServicoMunicipal;
import com.example.demo.asaasfinanceiro.AsaasFinanceiroIndices;
import com.example.demo.asaasfinanceiro.CriptografiaAsaasFinanceiro;
import com.example.demo.enums.AmbienteAsaasEnum;
import com.example.demo.enums.CicloAssinaturaEnum;
import com.example.demo.enums.PlanoEnum;
import com.example.demo.enums.RoleEnum;
import com.example.demo.enums.StatusAssinaturaEnum;
import com.example.demo.enums.SyncStatusAsaasEnum;
import com.example.demo.model.AsaasConfiguracaoFiscal;
import com.example.demo.model.AsaasFinanceiroConexao;
import com.example.demo.model.Clinica;
import com.example.demo.model.User;
import com.example.demo.repository.AsaasConfiguracaoFiscalRepository;
import com.example.demo.repository.AsaasFinanceiroConexaoRepository;
import org.bson.Document;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIf;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;
import org.springframework.http.HttpMethod;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import tools.jackson.databind.JsonNode;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.reset;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * Configuração de NFS-e da clínica (Fase 1): situação lida no Asaas, padrões guardados no Bokka e lista de serviços
 * municipais. Só dono/sócio, só Pro/Master, cada clínica com a sua, e nada de certificado ou senha da prefeitura.
 */
@SpringBootTest(properties = {"spring.mongodb.uri=mongodb://localhost:27017/tmp_teste_asaas_fiscal",
        "asaas-financeiro.encryption-key=" + AsaasFinanceiroIntegracaoTest.CHAVE_AES,
        "asaas-financeiro.webhook-base-url=https://api.bokka.test",
        "asaas-financeiro.ambiente=PRODUCAO",
        "asaas-financeiro.consulta-timeout-ms=2000"})
@AutoConfigureMockMvc
@ExtendWith(OutputCaptureExtension.class)
@EnabledIf("com.example.demo.controller.AssinaturaTestBase#mongoLocalDisponivel")
class AsaasFiscalIntegracaoTest extends AssinaturaTestBase {

    private static final String CHAVE_ASAAS = AsaasFinanceiroIntegracaoTest.CHAVE_ASAAS;
    private static final String FISCAL = "/api/financeiro/asaas/fiscal";
    private static final String SERVICOS = "/api/financeiro/asaas/fiscal/servicos";
    private static final String MSG_SO_GESTOR = "Somente o proprietário ou sócio pode configurar a emissão de notas fiscais.";
    private static final String MSG_CONECTE = "Conecte a conta Asaas do consultório para configurar a emissão de notas fiscais.";
    private static final String MSG_PLANO = "A emissão de notas fiscais pelo Asaas faz parte do plano Pro. Mude de plano para usar este recurso.";
    private static final InformacoesFiscais CONFIGURADA = new InformacoesFiscais("ME_EPP", true, true, true);

    @MockitoBean AsaasClinicaClient asaasClinica;
    @Autowired AsaasFinanceiroConexaoRepository conexaoRepository;
    @Autowired AsaasConfiguracaoFiscalRepository configuracaoRepository;
    @Autowired CriptografiaAsaasFinanceiro cripto;
    @Autowired AsaasFinanceiroIndices indices;

    private Clinica clinica;
    private User dono;

    @BeforeEach
    void preparar() {
        indices.criar();
        reset(asaasClinica);
        when(asaasClinica.informacoesFiscais(any())).thenReturn(CONFIGURADA);
        when(asaasClinica.opcoesMunicipais(any())).thenReturn(new OpcoesMunicipais("CERTIFICATE", true, false, "Informe o código CTISS."));
        clinica = clinica();
        ativa(clinica, PlanoEnum.PRO, CicloAssinaturaEnum.MENSAL, "sub_" + clinica.getId(), HOJE.plusDays(20));
        dono = usuario(clinica, RoleEnum.PROPRIETARIO);
        conectar(clinica);
    }

    // ───────────── apoio ─────────────

    private void conectar(Clinica c) {
        conexaoRepository.save(AsaasFinanceiroConexao.builder().clinicaId(c.getId()).ambiente(AmbienteAsaasEnum.PRODUCAO)
                .apiKeyEncrypted(cripto.cifrar(c.getId(), CriptografiaAsaasFinanceiro.CAMPO_API_KEY, CHAVE_ASAAS))
                .apiKeyUltimos4(CHAVE_ASAAS.substring(CHAVE_ASAAS.length() - 4)).webhookIdAsaas("wh_" + c.getId())
                .webhookTokenEncrypted(cripto.cifrar(c.getId(), CriptografiaAsaasFinanceiro.CAMPO_WEBHOOK_TOKEN, "f".repeat(64)))
                .syncStatus(SyncStatusAsaasEnum.ATIVO).conectadoEm(LocalDateTime.now().withNano(0)).build());
    }

    private static Map<String, Object> padroes() {
        Map<String, Object> m = new HashMap<>();
        m.put("servicoMunicipalId", "3544");
        m.put("servicoMunicipalNome", "4.12 - Odontologia");
        m.put("iss", 2.5);
        m.put("reterIss", false);
        m.put("descricaoPadrao", "Prestação de serviços odontológicos");
        return m;
    }

    private MockHttpServletResponse salvar(User ator, Map<String, Object> corpo) throws Exception {
        return chamar(HttpMethod.PUT, FISCAL, ator, JSON.writeValueAsString(corpo));
    }

    private void erroNoCampo(MockHttpServletResponse r, String campo, String mensagem) throws Exception {
        assertEquals(400, r.getStatus(), r.getContentAsString());
        assertEquals(mensagem, json(r).get("mensagem").get(campo).asString(), r.getContentAsString());
    }

    private Document documento(Clinica c) {
        return mongoTemplate.findOne(Query.query(Criteria.where("clinicaId").is(c.getId())), Document.class,
                "asaas_configuracao_fiscal");
    }

    // ───────────── situação ─────────────

    @Test
    void situacao_ContaConfiguradaEPadroesSalvos_AptaParaEmitir() throws Exception {
        assertEquals(200, salvar(dono, padroes()).getStatus());

        MockHttpServletResponse r = get(FISCAL, dono);

        assertEquals(200, r.getStatus(), r.getContentAsString());
        JsonNode j = json(r);
        assertTrue(j.get("asaasConectado").asBoolean());
        assertTrue(j.get("asaasRespondeu").asBoolean());
        assertTrue(j.get("municipioIntegrado").asBoolean());
        assertTrue(j.get("dadosFiscaisConfigurados").asBoolean());
        assertTrue(j.get("credencialPrefeituraEnviada").asBoolean());
        assertEquals("CERTIFICATE", j.get("tipoAutenticacao").asString());
        assertTrue(j.get("suportaCancelamento").asBoolean());
        assertTrue(j.get("simplesNacional").asBoolean());
        assertEquals("ME_EPP", j.get("regimeSimplesNacional").asString());
        assertEquals("Informe o código CTISS.", j.get("ajudaCodigoServico").asString());
        assertEquals("3544", j.get("padroes").get("servicoMunicipalId").asString());
        assertTrue(j.get("aptaParaEmitir").asBoolean());
        assertTrue(j.get("aviso").isNull());
        assertTrue(j.get("contaPessoaJuridica").asBoolean());
        assertTrue(documento(clinica).getBoolean("suportaCancelamento"), "o valor lido do Asaas fica guardado para a Fase 2");
        verify(asaasClinica).informacoesFiscais(any());
        verify(asaasClinica).opcoesMunicipais(any());
    }

    /**
     * Conta de pessoa física, como o QA viu no sandbox: fiscalInfo 404 com corpo vazio e municipalOptions 400
     * invalid_person_type. Não é o município que está fora: a conta não emite NFS-e.
     */
    @Test
    void situacao_ContaPessoaFisica_AvisoClaroENaoMunicipio() throws Exception {
        when(asaasClinica.informacoesFiscais(any())).thenReturn(null);
        doThrow(new AsaasClinicaApiException(400, "invalid_person_type",
                List.of("Esta funcionalidade está disponível apenas para pessoa jurídica.")))
                .when(asaasClinica).opcoesMunicipais(any());
        assertEquals(200, salvar(dono, padroes()).getStatus());

        JsonNode j = json(get(FISCAL, dono));

        assertFalse(j.get("contaPessoaJuridica").asBoolean());
        assertTrue(j.get("asaasRespondeu").asBoolean());
        assertTrue(j.get("municipioIntegrado").isNull(), "não diz que o município está indisponível");
        assertFalse(j.get("aptaParaEmitir").asBoolean());
        assertEquals("A emissão de notas fiscais exige uma conta Asaas de pessoa jurídica (CNPJ). A conta conectada é de "
                + "pessoa física.", j.get("aviso").asString());
        assertEquals("3544", j.get("padroes").get("servicoMunicipalId").asString());
    }

    @Test
    void situacao_AsaasFora_PessoaJuridicaDesconhecida() throws Exception {
        doThrow(new AsaasClinicaApiException(503, "")).when(asaasClinica).informacoesFiscais(any());
        doThrow(new AsaasClinicaApiException(0, "")).when(asaasClinica).opcoesMunicipais(any());
        assertTrue(json(get(FISCAL, dono)).get("contaPessoaJuridica").isNull());
    }

    /** [confirmar no sandbox] Município que exige credencial: sem ela enviada ao Asaas, a prefeitura recusa a nota. */
    @Test
    void situacao_CredencialDaPrefeituraNaoEnviada_NaoEstaApta() throws Exception {
        when(asaasClinica.informacoesFiscais(any())).thenReturn(new InformacoesFiscais("ME_EPP", true, true, false));
        assertEquals(200, salvar(dono, padroes()).getStatus());

        JsonNode j = json(get(FISCAL, dono));

        assertFalse(j.get("credencialPrefeituraEnviada").asBoolean());
        assertFalse(j.get("aptaParaEmitir").asBoolean());
        assertEquals("A credencial da prefeitura (certificado digital, token ou usuário e senha) ainda não foi enviada ao "
                + "Asaas. Envie a credencial no painel do Asaas, na área de notas fiscais, e depois clique em Verificar novamente.",
                j.get("aviso").asString());
    }

    @Test
    void situacao_SemPadroes_NaoEstaAptaEPedeOServico() throws Exception {
        JsonNode j = json(get(FISCAL, dono));
        assertTrue(j.get("padroes").isNull());
        assertFalse(j.get("aptaParaEmitir").asBoolean());
        assertEquals("Escolha o serviço municipal e confira as alíquotas para liberar a emissão de notas fiscais.",
                j.get("aviso").asString());
    }

    @Test
    void situacao_DadosFiscaisPendentesNoAsaas() throws Exception {
        when(asaasClinica.informacoesFiscais(any())).thenReturn(null);
        salvar(dono, padroes());

        JsonNode j = json(get(FISCAL, dono));

        assertFalse(j.get("dadosFiscaisConfigurados").asBoolean());
        assertFalse(j.get("aptaParaEmitir").asBoolean());
        assertTrue(j.get("aviso").asString().startsWith("Os dados fiscais do consultório ainda não foram configurados no Asaas."));
    }

    @Test
    void situacao_MunicipioNaoIntegrado() throws Exception {
        when(asaasClinica.opcoesMunicipais(any())).thenThrow(new AsaasClinicaApiException(400, "invalid_city"));
        salvar(dono, padroes());

        JsonNode j = json(get(FISCAL, dono));

        assertFalse(j.get("municipioIntegrado").asBoolean());
        assertFalse(j.get("aptaParaEmitir").asBoolean());
        assertEquals("O município da conta Asaas não está disponível para emissão de notas fiscais pelo Asaas.",
                j.get("aviso").asString());
    }

    @Test
    void situacao_AsaasFora_200SemInventarNada() throws Exception {
        when(asaasClinica.informacoesFiscais(any())).thenThrow(new AsaasClinicaApiException(503, ""));
        when(asaasClinica.opcoesMunicipais(any())).thenThrow(new AsaasClinicaApiException(0, ""));
        salvar(dono, padroes());

        MockHttpServletResponse r = get(FISCAL, dono);

        assertEquals(200, r.getStatus());
        JsonNode j = json(r);
        assertTrue(j.get("asaasConectado").asBoolean());
        assertFalse(j.get("asaasRespondeu").asBoolean());
        assertTrue(j.get("municipioIntegrado").isNull() && j.get("dadosFiscaisConfigurados").isNull());
        assertFalse(j.get("aptaParaEmitir").asBoolean());
        assertEquals("O Asaas não respondeu. Tente novamente em alguns minutos.", j.get("aviso").asString());
        assertEquals("3544", j.get("padroes").get("servicoMunicipalId").asString());
    }

    @Test
    void situacao_ChaveRecusada_ConexaoViraErroAuth() throws Exception {
        when(asaasClinica.informacoesFiscais(any())).thenThrow(new AsaasClinicaApiException(401, "invalid_access_token"));

        JsonNode j = json(get(FISCAL, dono));

        assertFalse(j.get("asaasConectado").asBoolean());
        assertTrue(j.get("aviso").asString().startsWith("O Asaas recusou a chave salva"));
        assertEquals(SyncStatusAsaasEnum.ERRO_AUTH, conexaoRepository.findByClinicaId(clinica.getId()).orElseThrow().getSyncStatus());
    }

    @Test
    void situacao_ChaveSemPermissaoFiscal_NaoDerrubaAConexao() throws Exception {
        when(asaasClinica.informacoesFiscais(any())).thenThrow(new AsaasClinicaApiException(403, "forbidden"));

        JsonNode j = json(get(FISCAL, dono));

        assertTrue(j.get("asaasConectado").asBoolean());
        assertTrue(j.get("aviso").asString().startsWith("A chave de API conectada não tem permissão"));
        assertEquals(SyncStatusAsaasEnum.ATIVO, conexaoRepository.findByClinicaId(clinica.getId()).orElseThrow().getSyncStatus());
    }

    @Test
    void situacao_SemContaAsaas_MostraOsPadroesSemChamarOAsaas() throws Exception {
        salvar(dono, padroes());
        conexaoRepository.deleteAll(conexaoRepository.findAll().stream().filter(c -> c.getClinicaId().equals(clinica.getId())).toList());
        reset(asaasClinica);

        MockHttpServletResponse r = get(FISCAL, dono);

        assertEquals(200, r.getStatus());
        JsonNode j = json(r);
        assertFalse(j.get("asaasConectado").asBoolean());
        assertEquals(MSG_CONECTE, j.get("aviso").asString());
        assertEquals("3544", j.get("padroes").get("servicoMunicipalId").asString());
        verifyNoInteractions(asaasClinica);
    }

    // ───────────── padrões ─────────────

    @Test
    void salvar_GravaSemChamarOAsaas_ComAuditoriaEDescricaoPadrao() throws Exception {
        Map<String, Object> corpo = padroes();
        corpo.put("descricaoPadrao", "   ");
        corpo.put("pis", 0.65);

        MockHttpServletResponse r = salvar(dono, corpo);

        assertEquals(200, r.getStatus(), r.getContentAsString());
        JsonNode j = json(r);
        assertEquals("Prestação de serviços odontológicos", j.get("descricaoPadrao").asString());
        assertEquals("U PROPRIETARIO", j.get("atualizadoPorNome").asString());
        assertEquals(0, new BigDecimal("0.65").compareTo(j.get("pis").decimalValue()));
        assertEquals(0, BigDecimal.ZERO.compareTo(j.get("cofins").decimalValue()), "alíquota vazia vale 0");
        verifyNoInteractions(asaasClinica);

        corpo.remove("servicoMunicipalId");
        corpo.put("servicoMunicipalCodigo", "04.12.01");
        corpo.put("servicoMunicipalNome", "Odontologia");
        assertEquals(200, salvar(dono, corpo).getStatus(), "trocar para o código manual (Portal Nacional)");
        AsaasConfiguracaoFiscal salva = configuracaoRepository.findByClinicaId(clinica.getId()).orElseThrow();
        assertNull(salva.getServicoMunicipalId());
        assertEquals("04.12.01", salva.getServicoMunicipalCodigo());
        assertEquals(1, configuracaoRepository.findAll().stream().filter(c -> c.getClinicaId().equals(clinica.getId())).count());
    }

    @Test
    void salvar_NuncaGuardaCertificadoNemSenhaDaPrefeitura() throws Exception {
        Map<String, Object> corpo = padroes();
        corpo.put("certificado", "MIIKbase64doPfx");
        corpo.put("senhaCertificado", "senha-secreta-123");
        corpo.put("senhaPrefeitura", "outra-senha");
        corpo.put("clinicaId", "outra-clinica");

        assertEquals(200, salvar(dono, corpo).getStatus());

        Document d = documento(clinica);
        String tudo = d.toJson();
        assertFalse(tudo.contains("MIIKbase64doPfx") || tudo.contains("senha-secreta-123") || tudo.contains("outra-senha"), tudo);
        assertEquals(clinica.getId(), d.getString("clinicaId"));
        assertFalse(d.keySet().stream().anyMatch(k -> k.toLowerCase().contains("senha") || k.toLowerCase().contains("certificado")));
    }

    @Test
    void salvar_Validacoes() throws Exception {
        Map<String, Object> semServico = padroes();
        semServico.remove("servicoMunicipalId");
        erroNoCampo(salvar(dono, semServico), "servicoMunicipalId",
                "Escolha o serviço municipal da lista ou informe o código do serviço.");

        Map<String, Object> dois = padroes();
        dois.put("servicoMunicipalCodigo", "4.12");
        erroNoCampo(salvar(dono, dois), "servicoMunicipalCodigo", "Informe o serviço da lista ou o código manual, não os dois.");

        Map<String, Object> clinico = padroes();
        clinico.put("descricaoPadrao", "Restauração em resina no dente 36");
        erroNoCampo(salvar(dono, clinico), "descricaoPadrao", "A descrição padrão não pode citar procedimento, dente, face ou "
                + "diagnóstico. Use um texto administrativo, como \"Prestação de serviços odontológicos\".");

        Map<String, Object> documento = padroes();
        documento.put("descricaoPadrao", "Serviços para 529.982.247-25");
        erroNoCampo(salvar(dono, documento), "descricaoPadrao", "A descrição padrão não pode conter número de documento.");

        Map<String, Object> issAlto = padroes();
        issAlto.put("iss", 6);
        erroNoCampo(salvar(dono, issAlto), "iss", "A alíquota de ISS não pode passar de 5%.");

        Map<String, Object> negativo = padroes();
        negativo.put("ir", -1);
        erroNoCampo(salvar(dono, negativo), "ir", "A alíquota de IR não pode ser negativa.");

        Map<String, Object> semNome = padroes();
        semNome.remove("servicoMunicipalNome");
        erroNoCampo(salvar(dono, semNome), "servicoMunicipalNome", "Informe o nome do serviço municipal.");

        Map<String, Object> codigoRuim = padroes();
        codigoRuim.remove("servicoMunicipalId");
        codigoRuim.put("servicoMunicipalCodigo", "4.12; DROP");
        erroNoCampo(salvar(dono, codigoRuim), "servicoMunicipalCodigo",
                "Use apenas letras, números, ponto, barra e hífen no código do serviço.");

        Map<String, Object> semRetencao = padroes();
        semRetencao.remove("reterIss");
        erroNoCampo(salvar(dono, semRetencao), "reterIss", "Informe se o ISS é retido pelo tomador.");

        assertNull(documento(clinica), "nada é gravado quando a validação falha");
    }

    @Test
    void indiceUnico_UmaConfiguracaoPorClinica() {
        configuracaoRepository.save(AsaasConfiguracaoFiscal.builder().clinicaId(clinica.getId()).build());
        assertThrows(DuplicateKeyException.class,
                () -> configuracaoRepository.save(AsaasConfiguracaoFiscal.builder().clinicaId(clinica.getId()).build()));
    }

    // ───────────── serviços municipais ─────────────

    @Test
    void servicos_ListaPaginadaDaPrefeitura() throws Exception {
        when(asaasClinica.servicosMunicipais(any(), eq("odonto"), eq(20), eq(10))).thenReturn(new PaginaServicos(
                List.of(new ServicoMunicipal("3544", "4.12 - Odontologia", new BigDecimal("2.5"))), true, 31, 20, 10));

        MockHttpServletResponse r = get(SERVICOS + "?busca=odonto&pagina=2&tamanho=10", dono);

        assertEquals(200, r.getStatus(), r.getContentAsString());
        JsonNode j = json(r);
        assertEquals("3544", j.get("servicos").get(0).get("id").asString());
        assertEquals("4.12 - Odontologia", j.get("servicos").get(0).get("descricao").asString());
        assertTrue(j.get("temMais").asBoolean());
        assertEquals(31, j.get("total").asInt());
        assertTrue(j.get("listaDisponivel").asBoolean());
        assertTrue(j.get("orientacao").isNull());
    }

    @Test
    void servicos_PortalNacional_ListaIndisponivelComOrientacaoParaOCodigoManual() throws Exception {
        when(asaasClinica.servicosMunicipais(any(), isNull(), anyInt(), anyInt()))
                .thenReturn(new PaginaServicos(List.of(), false, 0, 0, 20));
        JsonNode vazia = json(get(SERVICOS, dono));
        assertFalse(vazia.get("listaDisponivel").asBoolean());
        assertTrue(vazia.get("orientacao").asString().startsWith("A prefeitura da conta não oferece a lista de serviços"));

        when(asaasClinica.servicosMunicipais(any(), isNull(), anyInt(), anyInt()))
                .thenThrow(new AsaasClinicaApiException(400, "not_available"));
        MockHttpServletResponse recusada = get(SERVICOS, dono);
        assertEquals(200, recusada.getStatus());
        assertFalse(json(recusada).get("listaDisponivel").asBoolean());
    }

    @Test
    void servicos_Erros() throws Exception {
        when(asaasClinica.servicosMunicipais(any(), any(), anyInt(), anyInt())).thenThrow(new AsaasClinicaApiException(502, ""));
        erro(get(SERVICOS, dono), 503, "O Asaas não respondeu. Tente novamente em alguns minutos.");

        erroNoCampo(get(SERVICOS + "?tamanho=101", dono), "tamanho", "O tamanho da página deve ficar entre 1 e 100.");
        erroNoCampo(get(SERVICOS + "?pagina=-1", dono), "pagina", "Página inválida.");
        erroNoCampo(get(SERVICOS + "?busca=" + "a".repeat(101), dono), "busca", "A busca pode ter no máximo 100 caracteres.");

        Clinica semConta = clinica();
        ativa(semConta, PlanoEnum.PRO, CicloAssinaturaEnum.MENSAL, "sub_sc", HOJE.plusDays(20));
        erro(get(SERVICOS, usuario(semConta, RoleEnum.PROPRIETARIO)), 409, MSG_CONECTE);
    }

    // ───────────── permissão, plano e clínica ─────────────

    @Test
    void soProprietarioESocio_MesmoComEmitirNotaFiscal() throws Exception {
        for (RoleEnum role : List.of(RoleEnum.ADMINISTRADOR, RoleEnum.FINANCEIRO, RoleEnum.DENTISTA, RoleEnum.RECEPCIONISTA)) {
            User outro = usuario(clinica, role);
            erro(get(FISCAL, outro), 403, MSG_SO_GESTOR);
            erro(salvar(outro, padroes()), 403, MSG_SO_GESTOR);
            erro(get(SERVICOS, outro), 403, MSG_SO_GESTOR);
        }
        assertNull(documento(clinica));
        User socio = usuario(clinica, RoleEnum.SOCIO);
        assertEquals(200, salvar(socio, padroes()).getStatus());
        assertEquals(200, get(FISCAL, socio).getStatus());
        int semLogin = get(FISCAL, null).getStatus();
        assertTrue(semLogin == 401 || semLogin == 403, "sem login: " + semLogin);
    }

    @Test
    void planoStart_ForaDoPlanoEmTodasAsRotasFiscais() throws Exception {
        mongoTemplate.updateFirst(Query.query(Criteria.where("clinicaId").is(clinica.getId())),
                new Update().set("plano", PlanoEnum.START), "assinaturas");

        for (MockHttpServletResponse r : List.of(get(FISCAL, dono), salvar(dono, padroes()), get(SERVICOS, dono))) {
            assertEquals(403, r.getStatus(), r.getContentAsString());
            assertEquals("FORA_DO_PLANO", json(r).get("codigo").asString());
            assertEquals(MSG_PLANO, json(r).get("mensagem").asString());
        }
        assertNull(documento(clinica));
        verifyNoInteractions(asaasClinica);
        when(asaasClinica.statusConta(any())).thenReturn(new AsaasClinicaClient.StatusConta("APPROVED", "APPROVED", "APPROVED", "APPROVED"));
        assertEquals(200, get("/api/financeiro/asaas/status", dono).getStatus(), "a conexão continua visível no Start");
    }

    @Test
    void testeGratisEMaster_Liberados() throws Exception {
        Clinica trial = clinica();
        assinatura(trial, b -> b.status(StatusAssinaturaEnum.TRIAL).trialInicio(HOJE).trialFim(HOJE.plusDays(7)));
        assertEquals(200, salvar(usuario(trial, RoleEnum.PROPRIETARIO), padroes()).getStatus());
        Clinica master = clinica();
        ativa(master, PlanoEnum.MASTER, CicloAssinaturaEnum.ANUAL, "sub_m", HOJE.plusDays(100));
        assertEquals(200, salvar(usuario(master, RoleEnum.PROPRIETARIO), padroes()).getStatus());
    }

    @Test
    void cadaClinicaComASuaConfiguracao() throws Exception {
        assertEquals(200, salvar(dono, padroes()).getStatus());
        Clinica outra = clinica();
        ativa(outra, PlanoEnum.PRO, CicloAssinaturaEnum.MENSAL, "sub_o", HOJE.plusDays(20));
        User donoOutra = usuario(outra, RoleEnum.PROPRIETARIO);

        JsonNode daOutra = json(get(FISCAL, donoOutra));
        assertTrue(daOutra.get("padroes").isNull(), "não enxerga a configuração da primeira clínica");
        assertFalse(daOutra.get("asaasConectado").asBoolean(), "nem usa a conta Asaas dela");

        Map<String, Object> corpo = padroes();
        corpo.put("servicoMunicipalId", "9999");
        assertEquals(200, salvar(donoOutra, corpo).getStatus());
        assertEquals("3544", documento(clinica).getString("servicoMunicipalId"), "a primeira clínica não muda");
        assertEquals("9999", documento(outra).getString("servicoMunicipalId"));
    }

    @Test
    void nadaSensivelNoLog(CapturedOutput saida) throws Exception {
        int inicio = saida.getAll().length();
        when(asaasClinica.servicosMunicipais(any(), any(), anyInt(), anyInt()))
                .thenThrow(new AsaasClinicaApiException(400, "x", List.of("Conta 529.982.247-25 sem lista")));

        salvar(dono, padroes());
        get(FISCAL, dono);
        get(SERVICOS + "?busca=odontologia", dono);

        String log = saida.getAll().substring(inicio);
        assertFalse(log.contains(CHAVE_ASAAS), "chave do Asaas no log");
        assertFalse(log.contains("529.982.247-25") || log.contains("52998224725"), "documento no log");
        assertFalse(log.contains("Prestação de serviços odontológicos"), "texto digitado pela clínica no log");
        assertFalse(log.contains("CTISS"), "resposta do Asaas no log");
    }
}
