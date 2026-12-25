package com.example.demo.config;

import com.example.demo.enums.PermissaoEnum;
import com.example.demo.enums.RoleEnum;
import com.example.demo.model.Clinica;
import com.example.demo.model.User;
import com.example.demo.repository.UserRepository;
import com.example.demo.service.TokenService;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIf;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.Arrays;
import java.util.Collections;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

import static com.example.demo.enums.PermissaoEnum.*;
import static org.junit.jupiter.api.Assertions.*;

/**
 * Matriz endpoint x permissão, com servidor HTTP real: cada endpoint é chamado com cada permissão isolada e com cada
 * cargo padrão. Usa um banco temporário próprio (derrubado ao final); é ignorado quando não há Mongo local.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = "spring.mongodb.uri=mongodb://localhost:27017/tmp_teste_permissao_modulo")
@EnabledIf("mongoLocalDisponivel")
class PermissaoPorModuloIntegracaoTest {

    private static final HttpClient HTTP = HttpClient.newHttpClient();
    private static final String ID = "000000000000000000000001";

    /** Só exigem login: cada um confere a permissão por dentro ou é do próprio usuário. */
    /** /api/assinatura: o resumo é de todo logado e o resto é só de dono/sócio, conferido em AssinaturaFluxoIntegracaoTest. */
    /** Conexão do Asaas (status/conectar/desconectar), saldo e configuração fiscal: só dono/sócio, conferido em AsaasFinanceiroIntegracaoTest, CaixaFinanceiroIntegracaoTest e AsaasFiscalIntegracaoTest. */
    /** Logotipo e dados da clínica: leitura de todo logado e alteração só de dono/sócio, conferido em LogoClinicaIntegracaoTest e PerfilClinicaIntegracaoTest. */
    private static final List<String> SEM_REGRA_DE_MODULO = List.of("/api/usuarios", "/api/dashboard", "/api/cadastros",
            "/api/google-calendar", "/api/public", "/api/assinatura", "/api/financeiro/asaas/status",
            "/api/financeiro/asaas/conectar", "/api/financeiro/asaas/desconectar", "/api/financeiro/asaas/saldo",
            "/api/financeiro/asaas/fiscal", "/api/clinica/logo", "/api/clinica/dados");

    private record Rota(String metodo, String url, Set<PermissaoEnum> permissoes, boolean exigeTodas, boolean soDono) {
        boolean permite(Set<PermissaoEnum> efetivas) {
            return exigeTodas ? efetivas.containsAll(permissoes) : !Collections.disjoint(efetivas, permissoes);
        }
    }

    /** Basta uma das permissões. */
    private static Rota rota(String metodo, String url, PermissaoEnum... permissoes) {
        return new Rota(metodo, url, EnumSet.copyOf(Arrays.asList(permissoes)), false, false);
    }

    private static Rota rotaComTodas(String metodo, String url, PermissaoEnum... permissoes) {
        return new Rota(metodo, url, EnumSet.copyOf(Arrays.asList(permissoes)), true, false);
    }

    /** Além da permissão, só proprietário ou sócio. */
    private static Rota rotaSoDono(String metodo, String url, PermissaoEnum permissao) {
        return new Rota(metodo, url, EnumSet.of(permissao), false, true);
    }

    private static final List<Rota> ROTAS = List.of(
            rota("GET", "/api/pacientes", PACIENTES, AGENDAMENTOS, AUDITORIA_FINANCEIRA),
            rota("GET", "/api/pacientes/resumo?ids=" + ID, PACIENTES, AGENDAMENTOS, AUDITORIA_FINANCEIRA),
            rota("GET", "/api/pacientes/" + ID, PACIENTES, AGENDAMENTOS, ODONTOGRAMA),
            rota("POST", "/api/pacientes", PACIENTES),
            rota("PUT", "/api/pacientes/" + ID, PACIENTES),
            rota("DELETE", "/api/pacientes/" + ID, PACIENTES),
            rota("PATCH", "/api/pacientes/" + ID + "/reativar", PACIENTES),
            rota("GET", "/api/pacientes/" + ID + "/foto", PACIENTES, AGENDAMENTOS, ODONTOGRAMA),
            rota("PUT", "/api/pacientes/" + ID + "/foto", PACIENTES),
            rota("DELETE", "/api/pacientes/" + ID + "/foto", PACIENTES),
            rota("POST", "/api/anamneses", ANAMNESE),
            rota("GET", "/api/anamneses/paciente/" + ID, ANAMNESE),
            rota("GET", "/api/anamneses/paciente/" + ID + "/recente", ANAMNESE),
            rota("GET", "/api/anamneses/" + ID, ANAMNESE),
            rota("PUT", "/api/anamneses/" + ID, ANAMNESE),
            rota("DELETE", "/api/anamneses/" + ID, ANAMNESE),
            rota("POST", "/api/documentos", DOCUMENTOS),
            rota("GET", "/api/documentos", DOCUMENTOS),
            rota("GET", "/api/documentos/paciente/" + ID, DOCUMENTOS),
            rota("GET", "/api/documentos/" + ID, DOCUMENTOS),
            rota("DELETE", "/api/documentos/" + ID, DOCUMENTOS),
            rota("POST", "/api/contas-receber", AUDITORIA_FINANCEIRA),
            rota("POST", "/api/financeiro/asaas/cobrancas", AUDITORIA_FINANCEIRA),
            rota("GET", "/api/financeiro/asaas/cobrancas/conta/" + ID, AUDITORIA_FINANCEIRA),
            rota("GET", "/api/financeiro/asaas/cobrancas/paciente/" + ID, AUDITORIA_FINANCEIRA),
            rota("POST", "/api/financeiro/asaas/notas", EMITIR_NOTA_FISCAL),
            rota("GET", "/api/financeiro/asaas/notas", EMITIR_NOTA_FISCAL),
            rota("GET", "/api/financeiro/asaas/notas/conta/" + ID, EMITIR_NOTA_FISCAL),
            rota("GET", "/api/financeiro/asaas/notas/" + ID, EMITIR_NOTA_FISCAL),
            rota("POST", "/api/financeiro/asaas/notas/" + ID + "/atualizar", EMITIR_NOTA_FISCAL),
            rota("POST", "/api/financeiro/asaas/notas/" + ID + "/cancelar", EMITIR_NOTA_FISCAL),
            rota("GET", "/api/financeiro/versao", AUDITORIA_FINANCEIRA),
            rota("GET", "/api/relatorios/faturamento", AUDITORIA_FINANCEIRA),
            rota("GET", "/api/relatorios/fluxo-caixa", AUDITORIA_FINANCEIRA),
            rota("GET", "/api/relatorios/dre", AUDITORIA_FINANCEIRA),
            rota("GET", "/api/relatorios/inadimplencia", AUDITORIA_FINANCEIRA),
            rota("GET", "/api/relatorios/produtividade/dentistas", AGENDAMENTOS),
            rota("GET", "/api/relatorios/procedimentos", PROCEDIMENTOS),
            rotaComTodas("GET", "/api/relatorios/retencao", PACIENTES, AGENDAMENTOS),
            rota("GET", "/api/relatorios/origem-pacientes", PACIENTES),
            rota("GET", "/api/relatorios/estoque", ESTOQUE),
            rota("GET", "/api/relatorios/comissoes", AUDITORIA_FINANCEIRA),
            rota("POST", "/api/relatorios/comissoes/fechamentos", AUDITORIA_FINANCEIRA),
            rota("GET", "/api/relatorios/comissoes/fechamentos", AUDITORIA_FINANCEIRA),
            rota("GET", "/api/relatorios/comissoes/fechamentos/" + ID, AUDITORIA_FINANCEIRA),
            rota("POST", "/api/relatorios/comissoes/fechamentos/" + ID + "/pagar", AUDITORIA_FINANCEIRA),
            rota("POST", "/api/relatorios/comissoes/fechamentos/" + ID + "/cancelar", AUDITORIA_FINANCEIRA),
            rota("GET", "/api/relatorios/comissoes/configuracao", AUDITORIA_FINANCEIRA),
            rotaSoDono("PUT", "/api/relatorios/comissoes/configuracao", AUDITORIA_FINANCEIRA),
            rotaSoDono("PUT", "/api/relatorios/comissoes/dentistas/" + ID, AUDITORIA_FINANCEIRA),
            rotaSoDono("PUT", "/api/relatorios/comissoes/dentistas/" + ID + "/remuneracao", AUDITORIA_FINANCEIRA),
            rota("GET", "/api/relatorios/comissoes/catalogo-procedimentos", AUDITORIA_FINANCEIRA),
            rota("GET", "/api/relatorios/comissoes/dentistas/" + ID + "/regras", AUDITORIA_FINANCEIRA),
            rotaSoDono("PUT", "/api/relatorios/comissoes/dentistas/" + ID + "/regras", AUDITORIA_FINANCEIRA),
            rota("GET", "/api/relatorios/comissoes/diarias", AUDITORIA_FINANCEIRA),
            rota("GET", "/api/relatorios/comissoes/diarias/sugestoes", AUDITORIA_FINANCEIRA),
            rota("POST", "/api/relatorios/comissoes/diarias", AUDITORIA_FINANCEIRA),
            rota("POST", "/api/relatorios/comissoes/diarias/lote", AUDITORIA_FINANCEIRA),
            rota("PUT", "/api/relatorios/comissoes/diarias/" + ID, AUDITORIA_FINANCEIRA),
            rota("DELETE", "/api/relatorios/comissoes/diarias/" + ID, AUDITORIA_FINANCEIRA),
            rota("GET", "/api/relatorios/comissoes/procedimentos/" + ID, AUDITORIA_FINANCEIRA),
            rotaSoDono("PUT", "/api/relatorios/comissoes/procedimentos/" + ID, AUDITORIA_FINANCEIRA),
            rota("GET", "/api/relatorios/dentistas/faturamento", AUDITORIA_FINANCEIRA),
            rota("GET", "/api/contas-receber", AUDITORIA_FINANCEIRA),
            rota("GET", "/api/contas-receber/paciente/" + ID, AUDITORIA_FINANCEIRA),
            rota("GET", "/api/contas-receber/status/PENDENTE", AUDITORIA_FINANCEIRA),
            rota("GET", "/api/contas-receber/" + ID, AUDITORIA_FINANCEIRA),
            rota("PUT", "/api/contas-receber/" + ID, AUDITORIA_FINANCEIRA),
            rota("PATCH", "/api/contas-receber/" + ID + "/pagamento?valor=1", AUDITORIA_FINANCEIRA),
            rota("DELETE", "/api/contas-receber/" + ID, AUDITORIA_FINANCEIRA),
            rota("POST", "/api/contas-pagar", AUDITORIA_FINANCEIRA, ESTOQUE),
            rota("GET", "/api/contas-pagar", AUDITORIA_FINANCEIRA),
            rota("GET", "/api/contas-pagar/status/PENDENTE", AUDITORIA_FINANCEIRA),
            rota("GET", "/api/contas-pagar/" + ID, AUDITORIA_FINANCEIRA),
            rota("PUT", "/api/contas-pagar/" + ID, AUDITORIA_FINANCEIRA),
            rota("DELETE", "/api/contas-pagar/" + ID, AUDITORIA_FINANCEIRA),
            rota("GET", "/api/estoque", ESTOQUE, AUDITORIA_FINANCEIRA),
            rota("GET", "/api/estoque/abaixo-minimo", ESTOQUE, AUDITORIA_FINANCEIRA),
            rota("GET", "/api/estoque/categoria/EPI", ESTOQUE, AUDITORIA_FINANCEIRA),
            rota("GET", "/api/estoque/" + ID, ESTOQUE, AUDITORIA_FINANCEIRA),
            rota("POST", "/api/estoque", ESTOQUE),
            rota("PUT", "/api/estoque/" + ID, ESTOQUE),
            rota("DELETE", "/api/estoque/" + ID, ESTOQUE),
            rota("GET", "/api/procedimentos", PROCEDIMENTOS, ODONTOGRAMA),
            rota("GET", "/api/procedimentos/paciente/" + ID, PROCEDIMENTOS, ODONTOGRAMA),
            rota("GET", "/api/procedimentos/paciente/" + ID + "/status/ORCADO", PROCEDIMENTOS, ODONTOGRAMA),
            rota("GET", "/api/procedimentos/" + ID, PROCEDIMENTOS, ODONTOGRAMA),
            rota("POST", "/api/procedimentos", PROCEDIMENTOS),
            rota("POST", "/api/procedimentos/" + ID + "/contas-receber", AUDITORIA_FINANCEIRA),
            rota("PUT", "/api/procedimentos/" + ID, PROCEDIMENTOS),
            rota("DELETE", "/api/procedimentos/" + ID, PROCEDIMENTOS),
            rotaComTodas("POST", "/api/procedimentos/" + ID + "/vincular-odontograma", PROCEDIMENTOS, ODONTOGRAMA),
            rota("POST", "/api/odontogramas", ODONTOGRAMA),
            rota("GET", "/api/odontogramas/paciente/" + ID, ODONTOGRAMA, PROCEDIMENTOS),
            rota("GET", "/api/odontogramas/paciente/" + ID + "/recente", ODONTOGRAMA, PROCEDIMENTOS),
            rota("GET", "/api/odontogramas/" + ID, ODONTOGRAMA, PROCEDIMENTOS),
            rota("GET", "/api/dentistas", DENTISTAS, AGENDAMENTOS),
            rota("GET", "/api/dentistas/" + ID, DENTISTAS),
            rota("POST", "/api/dentistas", DENTISTAS),
            rota("PUT", "/api/dentistas/" + ID, DENTISTAS),
            rotaSoDono("DELETE", "/api/dentistas/" + ID, DENTISTAS),
            rotaSoDono("PATCH", "/api/dentistas/" + ID + "/reativar", DENTISTAS),
            rota("GET", "/api/dentistas/" + ID + "/foto", DENTISTAS, AGENDAMENTOS),
            rota("PUT", "/api/dentistas/" + ID + "/foto", DENTISTAS),
            rota("DELETE", "/api/dentistas/" + ID + "/foto", DENTISTAS),
            rota("GET", "/api/funcionarios/" + ID + "/foto", FUNCIONARIOS),
            rota("PUT", "/api/funcionarios/" + ID + "/foto", FUNCIONARIOS),
            rota("DELETE", "/api/funcionarios/" + ID + "/foto", FUNCIONARIOS),
            rota("GET", "/api/funcionarios", FUNCIONARIOS),
            rota("GET", "/api/funcionarios/" + ID, FUNCIONARIOS),
            rota("POST", "/api/funcionarios", FUNCIONARIOS),
            rota("PUT", "/api/funcionarios/" + ID, FUNCIONARIOS),
            rotaSoDono("DELETE", "/api/funcionarios/" + ID, FUNCIONARIOS),
            rotaSoDono("PATCH", "/api/funcionarios/" + ID + "/reativar", FUNCIONARIOS),
            rota("GET", "/api/convenios", CONVENIOS, PACIENTES, TABELA_PRECOS),
            rota("GET", "/api/convenios/" + ID, CONVENIOS, PACIENTES, AGENDAMENTOS, TABELA_PRECOS),
            rota("POST", "/api/convenios", CONVENIOS),
            rota("PUT", "/api/convenios/" + ID, CONVENIOS),
            rota("DELETE", "/api/convenios/" + ID, CONVENIOS),
            rota("PATCH", "/api/convenios/" + ID + "/reativar", CONVENIOS),
            rota("PUT", "/api/convenios/" + ID + "/tabela-valores", TABELA_PRECOS),
            rota("POST", "/api/convenios/" + ID + "/tabela-valores/copiar", TABELA_PRECOS),
            rota("POST", "/api/convenios/" + ID + "/tabela-valores/reajuste", TABELA_PRECOS),
            rota("GET", "/api/convenios/" + ID + "/tabela-valores/historico", CONVENIOS, TABELA_PRECOS),
            rota("GET", "/api/convenios/" + ID + "/tabela-valores/historico/" + ID, CONVENIOS, TABELA_PRECOS),
            rota("GET", "/api/procedimentos/valor-sugerido", PROCEDIMENTOS, ODONTOGRAMA),
            rota("GET", "/api/contas-receber/convenios/resumo", AUDITORIA_FINANCEIRA),
            rota("GET", "/api/clinica/tabela-valores-particular", PROCEDIMENTOS, ODONTOGRAMA, TABELA_PRECOS),
            rota("PUT", "/api/clinica/tabela-valores-particular", TABELA_PRECOS),
            rota("POST", "/api/clinica/tabela-valores-particular/reajuste", TABELA_PRECOS),
            rota("GET", "/api/clinica/tabela-valores-particular/historico", PROCEDIMENTOS, ODONTOGRAMA, TABELA_PRECOS),
            rota("GET", "/api/clinica/tabela-valores-particular/historico/" + ID, PROCEDIMENTOS, ODONTOGRAMA, TABELA_PRECOS),
            rota("GET", "/api/orcamentos?pacienteId=" + ID, PROCEDIMENTOS),
            rota("GET", "/api/orcamentos/procedimentos-disponiveis?pacienteId=" + ID, PROCEDIMENTOS),
            rota("GET", "/api/agendamentos/procedimentos-aprovados?pacienteId=" + ID, AGENDAMENTOS),
            rota("GET", "/api/orcamentos/configuracao", PROCEDIMENTOS),
            rotaSoDono("PUT", "/api/orcamentos/configuracao", PROCEDIMENTOS),
            rota("GET", "/api/orcamentos/" + ID, PROCEDIMENTOS),
            rota("POST", "/api/orcamentos", PROCEDIMENTOS),
            rota("PUT", "/api/orcamentos/" + ID, PROCEDIMENTOS),
            rota("DELETE", "/api/orcamentos/" + ID, PROCEDIMENTOS),
            rota("POST", "/api/orcamentos/" + ID + "/aprovacao/previa", PROCEDIMENTOS),
            rota("POST", "/api/orcamentos/" + ID + "/aprovar", PROCEDIMENTOS),
            rotaComTodas("POST", "/api/orcamentos/" + ID + "/desfazer-aprovacao", PROCEDIMENTOS, AUDITORIA_FINANCEIRA),
            rota("POST", "/api/orcamentos/" + ID + "/enviar", PROCEDIMENTOS),
            rota("POST", "/api/orcamentos/" + ID + "/envios-whatsapp", PROCEDIMENTOS),
            rota("POST", "/api/orcamentos/" + ID + "/nova-versao", PROCEDIMENTOS),
            rota("POST", "/api/orcamentos/" + ID + "/duplicar", PROCEDIMENTOS),
            rota("POST", "/api/orcamentos/" + ID + "/recusar", PROCEDIMENTOS),
            rota("POST", "/api/orcamentos/" + ID + "/reabrir", PROCEDIMENTOS),
            rota("POST", "/api/contas-receber/convenios/" + ID + "/baixa-lote", AUDITORIA_FINANCEIRA));

    static boolean mongoLocalDisponivel() {
        try (java.net.Socket socket = new java.net.Socket()) {
            socket.connect(new java.net.InetSocketAddress("localhost", 27017), 500);
            return true;
        } catch (java.io.IOException e) {
            return false;
        }
    }

    @Autowired UserRepository userRepository;
    @Autowired TokenService tokenService;
    @Autowired MongoTemplate mongo;
    @Autowired @Qualifier("requestMappingHandlerMapping") RequestMappingHandlerMapping rotas;
    @Value("${local.server.port}") int porta;

    @BeforeEach
    void semearClinica() {
        mongo.save(Clinica.builder().id("clinica-a").codigo("clinica-a").nome("Clínica A").ativo(true).build());
    }

    @AfterAll
    static void derrubarBanco(@Autowired MongoTemplate mongo) {
        mongo.getDb().drop();
    }

    private String token(RoleEnum role, Set<PermissaoEnum> permissoes) {
        User user = userRepository.save(User.builder().name("U").email(UUID.randomUUID() + "@teste.com").password("x")
                .clinicaId("clinica-a").role(role).permissoes(permissoes).ativo(true).build());
        return tokenService.generateToken(user, "Clínica A");
    }

    private HttpResponse<String> chamar(String metodo, String url, String token) throws Exception {
        boolean comCorpo = metodo.equals("POST") || metodo.equals("PUT");
        HttpRequest req = HttpRequest.newBuilder(URI.create("http://localhost:" + porta + url))
                .header("Authorization", "Bearer " + token).header("Content-Type", "application/json")
                .method(metodo, comCorpo ? HttpRequest.BodyPublishers.ofString("{}") : HttpRequest.BodyPublishers.noBody())
                .build();
        return HTTP.send(req, HttpResponse.BodyHandlers.ofString());
    }

    private void conferir(String quem, String token, Set<PermissaoEnum> efetivas) throws Exception {
        boolean dono = RoleEnum.valueOf(tokenService.decode(token).getClaim("role").asString()).temAcessoTotal();
        for (Rota rota : ROTAS) {
            boolean temPermissao = rota.permite(efetivas);
            boolean permitido = temPermissao && (dono || !rota.soDono());
            HttpResponse<String> r = chamar(rota.metodo(), rota.url(), token);
            String caso = quem + " " + rota.metodo() + " " + rota.url() + " -> " + r.statusCode();
            assertEquals(!permitido, r.statusCode() == 403, caso);
            if (!permitido) {
                assertTrue(temPermissao ? r.body().matches("(?s).*Somente o proprietário ou (um )?sócio pode .*")
                        : r.body().contains("Sem permissão para acessar este recurso."), caso);
            } else {
                assertTrue(r.statusCode() < 500 && r.statusCode() != 401, caso);
            }
        }
    }

    @Test
    void cadaPermissaoIsoladaSoAbreOQueADela() throws Exception {
        for (PermissaoEnum permissao : PermissaoEnum.values()) {
            conferir(permissao.name(), token(RoleEnum.FINANCEIRO, EnumSet.of(permissao)), EnumSet.of(permissao));
        }
    }

    @Test
    void vincularOdontogramaExigeAsDuasPermissoes() throws Exception {
        Set<PermissaoEnum> ambas = EnumSet.of(PROCEDIMENTOS, ODONTOGRAMA);
        conferir("PROCEDIMENTOS+ODONTOGRAMA", token(RoleEnum.FINANCEIRO, ambas), ambas);
    }

    @Test
    void cadaCargoPadrao() throws Exception {
        for (RoleEnum role : RoleEnum.values()) {
            conferir(role.name(), token(role, null), role.permissoesPadrao());
        }
    }

    private static Map<String, Set<PermissaoEnum>> listasPersonalizadas() {
        Map<String, Set<PermissaoEnum>> listas = new LinkedHashMap<>();
        listas.put("ausente", null);
        listas.put("vazia", Set.of());
        listas.put("parcial", EnumSet.of(DASHBOARD));
        listas.put("so falta usuarios", EnumSet.complementOf(EnumSet.of(USUARIOS_E_PERMISSOES)));
        listas.put("so falta google", EnumSet.complementOf(EnumSet.of(INTEGRACAO_GOOGLE_CALENDAR)));
        listas.put("completa", EnumSet.allOf(PermissaoEnum.class));
        return listas;
    }

    @Test
    void proprietarioESocio_TemSempreAcessoTotalQualquerQueSejaALista() throws Exception {
        Set<PermissaoEnum> todas = EnumSet.allOf(PermissaoEnum.class);
        for (RoleEnum role : List.of(RoleEnum.PROPRIETARIO, RoleEnum.SOCIO)) {
            for (var lista : listasPersonalizadas().entrySet()) {
                String quem = role + " com lista " + lista.getKey();
                String token = token(role, lista.getValue());
                assertEquals(todas, tokenService.decode(token).getClaim("permissoes").asList(String.class).stream()
                        .map(PermissaoEnum::valueOf).collect(Collectors.toSet()), quem);
                conferir(quem, token, todas);

                assertEquals(200, chamar("GET", "/api/usuarios", token).statusCode(), quem);
                HttpResponse<String> google = chamar("GET", "/api/google-calendar/status", token);
                assertEquals(200, google.statusCode(), quem);
                assertFalse(google.body().contains("SEM_PERMISSAO"), quem + ": " + google.body());
                String me = chamar("GET", "/api/usuarios/me", token).body();
                todas.forEach(p -> assertTrue(me.contains("\"" + p + "\""), quem + " " + p + ": " + me));
            }
        }
    }

    @Test
    void demaisCargos_ContinuamSeguindoAListaPersonalizada() throws Exception {
        Set<PermissaoEnum> parcial = EnumSet.of(DASHBOARD);
        for (RoleEnum role : EnumSet.complementOf(EnumSet.of(RoleEnum.PROPRIETARIO, RoleEnum.SOCIO))) {
            String token = token(role, parcial);
            conferir(role + " com lista parcial", token, parcial);
            assertEquals(403, chamar("GET", "/api/usuarios", token).statusCode(), role.name());
            assertTrue(chamar("GET", "/api/google-calendar/status", token).body().contains("SEM_PERMISSAO"), role.name());
        }
    }

    @Test
    void agendaContinuaListandoDentistasParaQuemNaoTemDentistas() throws Exception {
        for (RoleEnum role : List.of(RoleEnum.RECEPCIONISTA, RoleEnum.AUXILIAR_CLINICO)) {
            String token = token(role, null);
            assertEquals(200, chamar("GET", "/api/dentistas", token).statusCode(), role.name());
            assertEquals(403, chamar("POST", "/api/dentistas", token).statusCode(), role.name());
        }
    }

    @Test
    void cadastroDePacienteContinuaListandoConveniosParaQuemNaoTemConvenios() throws Exception {
        for (RoleEnum role : List.of(RoleEnum.DENTISTA, RoleEnum.AUXILIAR_CLINICO)) {
            String token = token(role, null);
            assertEquals(200, chamar("GET", "/api/convenios", token).statusCode(), role.name());
            assertEquals(403, chamar("POST", "/api/convenios", token).statusCode(), role.name());
        }
    }

    @Test
    void tabelaDePrecos_PadraoPorCargo_RecepcionistaLeConveniosMasNaoAlteraTabela() throws Exception {
        EnumSet<RoleEnum> com = EnumSet.noneOf(RoleEnum.class);
        for (RoleEnum role : RoleEnum.values()) {
            if (role.permissoesPadrao().contains(TABELA_PRECOS)) com.add(role);
        }
        assertEquals(EnumSet.of(RoleEnum.PROPRIETARIO, RoleEnum.SOCIO, RoleEnum.ADMINISTRADOR, RoleEnum.FINANCEIRO), com);

        String recepcao = token(RoleEnum.RECEPCIONISTA, null);
        assertEquals(200, chamar("GET", "/api/convenios", recepcao).statusCode());
        assertEquals(403, chamar("PUT", "/api/convenios/" + ID + "/tabela-valores", recepcao).statusCode());
        assertEquals(403, chamar("PUT", "/api/clinica/tabela-valores-particular", recepcao).statusCode());

        // Financeiro (padrão, sem CONVENIOS nem PROCEDIMENTOS) vê o convênio e as tabelas e as altera
        String financeiro = token(RoleEnum.FINANCEIRO, null);
        assertEquals(200, chamar("GET", "/api/convenios", financeiro).statusCode());
        assertEquals(200, chamar("GET", "/api/clinica/tabela-valores-particular", financeiro).statusCode());
        assertNotEquals(403, chamar("PUT", "/api/clinica/tabela-valores-particular", financeiro).statusCode());
        assertNotEquals(403, chamar("POST", "/api/convenios/" + ID + "/tabela-valores/reajuste", financeiro).statusCode());

        // Lista personalizada sem TABELA_PRECOS (usuário antigo): não altera até o dono conceder
        String adminAntigo = token(RoleEnum.ADMINISTRADOR, EnumSet.of(DASHBOARD, CONVENIOS, PROCEDIMENTOS));
        assertEquals(403, chamar("PUT", "/api/convenios/" + ID + "/tabela-valores", adminAntigo).statusCode());
        assertEquals(200, chamar("GET", "/api/clinica/tabela-valores-particular", adminAntigo).statusCode());
    }

    /** Rota nova em /api sem regra no SecurityConfig ficaria aberta a qualquer usuário logado: este teste acusa. */
    @Test
    void todaRotaDaApiTemRegraDePermissaoOuExcecaoDeclarada() throws Exception {
        String token = token(RoleEnum.FINANCEIRO, EnumSet.of(DASHBOARD));
        int conferidas = 0;
        for (var mapeamento : rotas.getHandlerMethods().keySet()) {
            for (String padrao : mapeamento.getPatternValues()) {
                if (!padrao.startsWith("/api/") || SEM_REGRA_DE_MODULO.stream().anyMatch(padrao::startsWith)) {
                    continue;
                }
                for (var metodo : mapeamento.getMethodsCondition().getMethods()) {
                    String url = padrao.replace("{status}", "PENDENTE").replace("{categoria}", "EPI").replaceAll("\\{[^}]+}", ID);
                    HttpResponse<String> r = chamar(metodo.name(), url, token);
                    assertEquals(403, r.statusCode(), metodo + " " + padrao + " está aberta a quem só tem DASHBOARD");
                    assertTrue(r.body().contains("Sem permissão para acessar este recurso."), metodo + " " + padrao);
                    conferidas++;
                }
            }
        }
        assertEquals(ROTAS.size() + 9, conferidas, "toda rota precisa estar na matriz (as 9 da agenda têm teste próprio)");
    }
}
