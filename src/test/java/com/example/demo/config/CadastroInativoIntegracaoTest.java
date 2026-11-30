package com.example.demo.config;

import com.example.demo.email.EmailService;
import com.example.demo.enums.RoleEnum;
import com.example.demo.enums.TipoTokenAuthEnum;
import com.example.demo.model.Clinica;
import com.example.demo.model.Dentista;
import com.example.demo.model.Funcionario;
import com.example.demo.model.User;
import com.example.demo.repository.ClinicaRepository;
import com.example.demo.repository.DentistaRepository;
import com.example.demo.repository.FuncionarioRepository;
import com.example.demo.repository.UserRepository;
import com.example.demo.service.AuthTokenService;
import com.example.demo.service.RateLimitService;
import com.example.demo.service.TokenService;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIf;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Inativar o cadastro de funcionário ou dentista vinculado a um usuário tira o acesso dele: na requisição seguinte, no
 * login e na recuperação de senha. Servidor HTTP real, inativando pela própria API.
 * Usa um banco temporário próprio (derrubado ao final); é ignorado quando não há Mongo local.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = "spring.mongodb.uri=mongodb://localhost:27017/tmp_teste_cadastro_inativo")
@EnabledIf("mongoLocalDisponivel")
class CadastroInativoIntegracaoTest {

    private static final HttpClient HTTP = HttpClient.newHttpClient();
    private static final String SENHA = "segredo123";
    private static final String HASH = new BCryptPasswordEncoder(4).encode(SENHA);
    private static final String EMAIL = "pessoa@teste.com";

    enum Cadastro { FUNCIONARIO, DENTISTA }

    static boolean mongoLocalDisponivel() {
        try (java.net.Socket socket = new java.net.Socket()) {
            socket.connect(new java.net.InetSocketAddress("localhost", 27017), 500);
            return true;
        } catch (java.io.IOException e) {
            return false;
        }
    }

    @Autowired UserRepository userRepository;
    @Autowired ClinicaRepository clinicaRepository;
    @Autowired FuncionarioRepository funcionarioRepository;
    @Autowired DentistaRepository dentistaRepository;
    @Autowired TokenService tokenService;
    @Autowired AuthTokenService authTokenService;
    @Autowired RateLimitService rateLimitService;
    @MockitoBean EmailService emailService;
    @Value("${local.server.port}") int porta;

    private String tokenDoDono;
    private int sequencia;

    @AfterAll
    static void derrubarBanco(@Autowired MongoTemplate mongo) {
        mongo.getDb().drop();
    }

    @BeforeEach
    void preparar() {
        userRepository.deleteAll();
        clinicaRepository.deleteAll();
        funcionarioRepository.deleteAll();
        dentistaRepository.deleteAll();
        for (String id : List.of("c1", "c2")) {
            clinicaRepository.save(Clinica.builder().id(id).codigo("codigo-" + id).nome(id).ativo(true).build());
        }
        User dono = userRepository.save(User.builder().name("Dono").email("dono@teste.com").password(HASH).clinicaId("c1")
                .role(RoleEnum.PROPRIETARIO).ativo(true).build());
        tokenDoDono = tokenService.generateToken(dono, "codigo-c1", "c1");
        for (String fluxo : List.of("login", "validar-codigo", "selecao")) {
            rateLimitService.esquecer(fluxo + ":email:" + EMAIL);
            rateLimitService.esquecer(fluxo + ":ip:127.0.0.1");
        }
    }

    private String cadastro(Cadastro tipo, String clinicaId, Boolean ativo) {
        String documento = "doc-" + (++sequencia);
        if (tipo == Cadastro.FUNCIONARIO) {
            Funcionario f = new Funcionario();
            f.setClinicaId(clinicaId);
            f.setNomeCompleto("Pessoa");
            f.setCpf(documento);
            f.setAtivo(ativo);
            return funcionarioRepository.save(f).getId();
        }
        Dentista d = new Dentista();
        d.setClinicaId(clinicaId);
        d.setNomeCompleto("Pessoa");
        d.setCro(documento);
        d.setAtivo(ativo);
        return dentistaRepository.save(d).getId();
    }

    private User pessoa(RoleEnum role, String funcionarioId, String dentistaId) {
        return userRepository.save(User.builder().name("Pessoa").email(EMAIL).password(HASH).clinicaId("c1").role(role)
                .funcionarioId(funcionarioId).dentistaId(dentistaId).ativo(true).build());
    }

    private User pessoa(RoleEnum role, Cadastro tipo, String id) {
        return pessoa(role, tipo == Cadastro.FUNCIONARIO ? id : null, tipo == Cadastro.DENTISTA ? id : null);
    }

    private String token(User user) {
        return tokenService.generateToken(user, "codigo-c1", "c1");
    }

    private HttpResponse<String> chamar(String metodo, String url, String token, String corpo) throws Exception {
        HttpRequest.Builder req = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + porta + url))
                .header("Content-Type", "application/json")
                .method(metodo, corpo == null ? HttpRequest.BodyPublishers.noBody() : HttpRequest.BodyPublishers.ofString(corpo));
        if (token != null) {
            req.header("Authorization", "Bearer " + token);
        }
        return HTTP.send(req.build(), HttpResponse.BodyHandlers.ofString());
    }

    private static String url(Cadastro tipo, String id) {
        return (tipo == Cadastro.FUNCIONARIO ? "/api/funcionarios/" : "/api/dentistas/") + id;
    }

    private void inativar(Cadastro tipo, String id) throws Exception {
        assertEquals(204, chamar("DELETE", url(tipo, id), tokenDoDono, null).statusCode());
    }

    private void reativar(Cadastro tipo, String id) throws Exception {
        assertEquals(200, chamar("PATCH", url(tipo, id) + "/reativar", tokenDoDono, null).statusCode());
    }

    private void entra(String token) throws Exception {
        assertEquals(200, chamar("GET", "/api/usuarios/me", token, null).statusCode());
        assertEquals(200, chamar("GET", "/api/agendamentos", token, null).statusCode());
    }

    private void negadoComoSessaoInvalida(String token) throws Exception {
        for (String url : List.of("/api/usuarios/me", "/api/agendamentos")) {
            HttpResponse<String> r = chamar("GET", url, token, null);
            assertEquals(403, r.statusCode(), url);
            assertFalse(r.body().contains("mensagem"), "sem 'mensagem' o frontend encerra a sessão: " + r.body());
        }
    }

    private HttpResponse<String> login(String codigo) throws Exception {
        return chamar("POST", "/auth/login", null, "{\"email\":\"" + EMAIL + "\",\"password\":\"" + SENHA + "\""
                + (codigo == null ? "" : ",\"clinicaCodigo\":\"" + codigo + "\"") + "}");
    }

    @ParameterizedTest
    @EnumSource(Cadastro.class)
    void inativado_PerdeOAcessoNaRequisicaoSeguinteEVoltaAoReativar(Cadastro tipo) throws Exception {
        String id = cadastro(tipo, "c1", true);
        String token = token(pessoa(RoleEnum.RECEPCIONISTA, tipo, id));
        entra(token);

        inativar(tipo, id);
        negadoComoSessaoInvalida(token);

        reativar(tipo, id);
        entra(token);
    }

    @ParameterizedTest
    @EnumSource(value = RoleEnum.class, mode = EnumSource.Mode.EXCLUDE, names = {"PROPRIETARIO", "SOCIO"})
    void quemNaoEhDonoNaoInativaNemReativa_MesmoComTodasAsPermissoes(RoleEnum role) throws Exception {
        User ator = userRepository.save(User.builder().name("Ator").email("ator@teste.com").password(HASH).clinicaId("c1")
                .role(role).permissoes(java.util.EnumSet.allOf(com.example.demo.enums.PermissaoEnum.class)).ativo(true).build());
        for (Cadastro tipo : Cadastro.values()) {
            String id = cadastro(tipo, "c1", true);
            HttpResponse<String> r = chamar("DELETE", url(tipo, id), token(ator), null);
            assertEquals(403, r.statusCode(), r.body());
            assertTrue(r.body().contains("Somente o proprietário ou sócio pode inativar um "
                    + (tipo == Cadastro.FUNCIONARIO ? "funcionário." : "dentista.")), r.body());
            assertEquals(true, tipo == Cadastro.FUNCIONARIO ? funcionarioRepository.findById(id).orElseThrow().getAtivo()
                    : dentistaRepository.findById(id).orElseThrow().getAtivo());
            assertEquals(200, chamar("GET", url(tipo, id), token(ator), null).statusCode(), "a leitura continua");

            String inativo = cadastro(tipo, "c1", false);
            HttpResponse<String> volta = chamar("PATCH", url(tipo, inativo) + "/reativar", token(ator), null);
            assertEquals(403, volta.statusCode(), volta.body());
            assertTrue(volta.body().contains("Somente o proprietário ou sócio pode reativar um "
                    + (tipo == Cadastro.FUNCIONARIO ? "funcionário." : "dentista.")), volta.body());
            assertEquals(false, tipo == Cadastro.FUNCIONARIO ? funcionarioRepository.findById(inativo).orElseThrow().getAtivo()
                    : dentistaRepository.findById(inativo).orElseThrow().getAtivo());
        }
    }

    @ParameterizedTest
    @EnumSource(Cadastro.class)
    void socioTambemInativaEReativa(Cadastro tipo) throws Exception {
        User socio = userRepository.save(User.builder().name("S").email("s@teste.com").password(HASH).clinicaId("c1")
                .role(RoleEnum.SOCIO).ativo(true).build());
        String id = cadastro(tipo, "c1", true);
        assertEquals(204, chamar("DELETE", url(tipo, id), token(socio), null).statusCode());
        assertEquals(200, chamar("PATCH", url(tipo, id) + "/reativar", token(socio), null).statusCode());
        assertEquals(404, chamar("PATCH", url(tipo, cadastro(tipo, "c2", false)) + "/reativar", token(socio), null).statusCode(), "de outra clínica");
        assertEquals(404, chamar("DELETE", url(tipo, cadastro(tipo, "c2", true)), token(socio), null).statusCode(), "de outra clínica");
    }

    private static String lista(Cadastro tipo, String situacao) {
        String base = tipo == Cadastro.FUNCIONARIO ? "/api/funcionarios" : "/api/dentistas";
        return base + "?tamanho=50" + (situacao == null ? "" : "&situacao=" + situacao);
    }

    private List<String> ids(Cadastro tipo, String situacao, String token) throws Exception {
        HttpResponse<String> r = chamar("GET", lista(tipo, situacao), token, null);
        assertEquals(200, r.statusCode(), r.body());
        var json = tools.jackson.databind.json.JsonMapper.builder().build().readTree(r.body());
        List<String> ids = new java.util.ArrayList<>();
        json.get("content").forEach(n -> ids.add(n.get("id").asString()));
        assertEquals(ids.size(), (json.has("totalElements") ? json : json.get("page")).get("totalElements").asInt());
        return ids;
    }

    @ParameterizedTest
    @EnumSource(Cadastro.class)
    void listaDeInativos_SoOsDaClinica_ReativarOsDevolveParaAListaPadrao(Cadastro tipo) throws Exception {
        String ativo = cadastro(tipo, "c1", true);
        String semCampo = cadastro(tipo, "c1", null);
        cadastro(tipo, "c2", false);
        String id = cadastro(tipo, "c1", true);
        assertEquals(List.of(semCampo), ids(tipo, "INATIVOS", tokenDoDono));

        inativar(tipo, id);
        assertEquals(java.util.Set.of(semCampo, id), java.util.Set.copyOf(ids(tipo, "INATIVOS", tokenDoDono)));
        for (String padrao : new String[]{null, "", "ATIVOS"}) {
            assertEquals(List.of(ativo), ids(tipo, padrao, tokenDoDono), "situacao=" + padrao);
        }
        HttpResponse<String> r = chamar("GET", lista(tipo, "INATIVOS"), tokenDoDono, null);
        assertTrue(r.body().contains("\"ativo\":false"), "a tela usa o campo para oferecer Reativar: " + r.body());

        for (String volta : List.of(id, semCampo)) {
            reativar(tipo, volta);
        }
        assertEquals(List.of(), ids(tipo, "INATIVOS", tokenDoDono));
        assertEquals(java.util.Set.of(ativo, id, semCampo), java.util.Set.copyOf(ids(tipo, null, tokenDoDono)));
    }

    @ParameterizedTest
    @EnumSource(Cadastro.class)
    void listaDeInativos_PaginaEOrdenaComoAPadrao(Cadastro tipo) throws Exception {
        for (String nome : List.of("Zeca", "Ágata", "Bia")) {
            String id = cadastro(tipo, "c1", false);
            if (tipo == Cadastro.FUNCIONARIO) {
                Funcionario f = funcionarioRepository.findById(id).orElseThrow();
                f.setNomeCompleto(nome);
                funcionarioRepository.save(f);
            } else {
                Dentista d = dentistaRepository.findById(id).orElseThrow();
                d.setNomeCompleto(nome);
                dentistaRepository.save(d);
            }
        }
        String corpo = chamar("GET", lista(tipo, "INATIVOS"), tokenDoDono, null).body();
        assertTrue(corpo.indexOf("Ágata") < corpo.indexOf("Bia") && corpo.indexOf("Bia") < corpo.indexOf("Zeca"), corpo);
        String pagina = chamar("GET", lista(tipo, "INATIVOS").replace("tamanho=50", "tamanho=2&pagina=1"), tokenDoDono, null).body();
        assertTrue(pagina.contains("Zeca") && !pagina.contains("Bia"), pagina);
    }

    @ParameterizedTest
    @EnumSource(value = RoleEnum.class, mode = EnumSource.Mode.EXCLUDE, names = {"PROPRIETARIO", "SOCIO"})
    void listaDeInativos_QuemNaoEhDonoNaoVe_MasAListaPadraoNaoMuda(RoleEnum role) throws Exception {
        User ator = userRepository.save(User.builder().name("Ator").email("ator@teste.com").password(HASH).clinicaId("c1")
                .role(role).permissoes(java.util.EnumSet.allOf(com.example.demo.enums.PermissaoEnum.class)).ativo(true).build());
        for (Cadastro tipo : Cadastro.values()) {
            String ativo = cadastro(tipo, "c1", true);
            cadastro(tipo, "c1", false);
            HttpResponse<String> r = chamar("GET", lista(tipo, "INATIVOS"), token(ator), null);
            assertEquals(403, r.statusCode(), r.body());
            assertTrue(r.body().contains("Somente o proprietário ou sócio pode visualizar cadastros inativos."), r.body());
            assertEquals(List.of(ativo), ids(tipo, null, token(ator)));
        }
    }

    @Test
    void listaDeInativos_SocioVe_AgendaContinuaLendoDentistas_EValorInvalidoDa400() throws Exception {
        String inativo = cadastro(Cadastro.DENTISTA, "c1", false);
        String ativo = cadastro(Cadastro.DENTISTA, "c1", true);
        String socio = token(userRepository.save(User.builder().name("S").email("s@teste.com").password(HASH).clinicaId("c1")
                .role(RoleEnum.SOCIO).ativo(true).build()));
        assertEquals(List.of(inativo), ids(Cadastro.DENTISTA, "INATIVOS", socio));
        String recepcao = token(userRepository.save(User.builder().name("R").email("r@teste.com").password(HASH).clinicaId("c1")
                .role(RoleEnum.RECEPCIONISTA).ativo(true).build()));
        assertEquals(List.of(ativo), ids(Cadastro.DENTISTA, null, recepcao));
        assertEquals(403, chamar("GET", lista(Cadastro.DENTISTA, "INATIVOS"), recepcao, null).statusCode());
        for (Cadastro tipo : Cadastro.values()) {
            assertEquals(400, chamar("GET", lista(tipo, "TODOS"), tokenDoDono, null).statusCode());
        }
    }

    @ParameterizedTest
    @EnumSource(Cadastro.class)
    void comOsDoisVinculos_BastaUmInativo(Cadastro inativo) throws Exception {
        String funcionario = cadastro(Cadastro.FUNCIONARIO, "c1", true);
        String dentista = cadastro(Cadastro.DENTISTA, "c1", true);
        String token = token(pessoa(RoleEnum.DENTISTA, funcionario, dentista));
        entra(token);

        inativar(inativo, inativo == Cadastro.FUNCIONARIO ? funcionario : dentista);
        negadoComoSessaoInvalida(token);
    }

    @ParameterizedTest
    @EnumSource(value = RoleEnum.class, names = {"SOCIO", "ADMINISTRADOR", "DENTISTA", "AUXILIAR_CLINICO"})
    void valeParaOsDemaisCargos(RoleEnum role) throws Exception {
        String id = cadastro(Cadastro.DENTISTA, "c1", true);
        String token = token(pessoa(role, Cadastro.DENTISTA, id));
        entra(token);
        inativar(Cadastro.DENTISTA, id);
        negadoComoSessaoInvalida(token);
    }

    @ParameterizedTest
    @EnumSource(Cadastro.class)
    void proprietario_NaoFicaTrancadoForaDaPropriaClinica(Cadastro tipo) throws Exception {
        String id = cadastro(tipo, "c1", true);
        String token = token(pessoa(RoleEnum.PROPRIETARIO, tipo, id));
        inativar(tipo, id);
        entra(token);
        assertEquals(200, login("codigo-c1").statusCode());
    }

    @ParameterizedTest
    @EnumSource(Cadastro.class)
    void outraPessoaOuUsuarioSemVinculo_NaoSaoAfetados(Cadastro tipo) throws Exception {
        String proprio = cadastro(tipo, "c1", true);
        User user = pessoa(RoleEnum.RECEPCIONISTA, tipo, proprio);
        inativar(tipo, cadastro(tipo, "c1", true));
        entra(token(user));

        user.setFuncionarioId("");
        user.setDentistaId(" ");
        userRepository.save(user);
        inativar(tipo, proprio);
        entra(token(user));
    }

    @ParameterizedTest
    @EnumSource(Cadastro.class)
    void cadastroInativoDeOutraClinicaInexistenteOuSemOCampo_NaoBarra(Cadastro tipo) throws Exception {
        User user = pessoa(RoleEnum.RECEPCIONISTA, tipo, cadastro(tipo, "c2", false));
        entra(token(user));
        for (String id : List.of("000000000000000000000000", cadastro(tipo, "c1", null))) {
            user.setFuncionarioId(tipo == Cadastro.FUNCIONARIO ? id : null);
            user.setDentistaId(tipo == Cadastro.DENTISTA ? id : null);
            userRepository.save(user);
            entra(token(user));
        }
    }

    @ParameterizedTest
    @EnumSource(Cadastro.class)
    void reativarOCadastro_NaoDevolveAcessoAContaDesativada(Cadastro tipo) throws Exception {
        String id = cadastro(tipo, "c1", true);
        User user = pessoa(RoleEnum.RECEPCIONISTA, tipo, id);
        inativar(tipo, id);
        assertEquals(204, chamar("DELETE", "/api/usuarios/" + user.getId(), tokenDoDono, null).statusCode());
        reativar(tipo, id);
        negadoComoSessaoInvalida(token(user));
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void login_RecusaComAMesmaRespostaDeSenhaErradaEVoltaAoReativar(boolean comCodigo) throws Exception {
        String codigo = comCodigo ? "codigo-c1" : null;
        String id = cadastro(Cadastro.FUNCIONARIO, "c1", true);
        pessoa(RoleEnum.RECEPCIONISTA, Cadastro.FUNCIONARIO, id);
        assertEquals(200, login(codigo).statusCode());

        inativar(Cadastro.FUNCIONARIO, id);
        HttpResponse<String> r = login(codigo);
        assertEquals(401, r.statusCode(), r.body());
        assertTrue(r.body().contains("Credenciais inválidas."), r.body());

        reativar(Cadastro.FUNCIONARIO, id);
        assertEquals(200, login(codigo).statusCode());
    }

    @Test
    void selecaoDeClinica_TicketEmitidoAntesNaoEntra() throws Exception {
        String id = cadastro(Cadastro.DENTISTA, "c1", true);
        User user = pessoa(RoleEnum.DENTISTA, Cadastro.DENTISTA, id);
        String corpo = "{\"ticket\":\"" + tokenService.generateTicketSelecaoClinica(List.of(user.getId())) + "\",\"clinicaId\":\"c1\"}";
        assertEquals(200, chamar("POST", "/auth/login/selecionar-clinica", null, corpo).statusCode());

        inativar(Cadastro.DENTISTA, id);
        assertEquals(401, chamar("POST", "/auth/login/selecionar-clinica", null, corpo).statusCode());
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void recuperacaoDeSenha_CodigoNaoEhAceito(boolean comCodigoDaClinica) throws Exception {
        String id = cadastro(Cadastro.DENTISTA, "c1", true);
        User user = pessoa(RoleEnum.DENTISTA, Cadastro.DENTISTA, id);
        inativar(Cadastro.DENTISTA, id);
        assertEquals(400, validarCodigo(user, comCodigoDaClinica).statusCode());

        reativar(Cadastro.DENTISTA, id);
        HttpResponse<String> r = validarCodigo(user, comCodigoDaClinica);
        assertEquals(200, r.statusCode(), r.body());
    }

    private HttpResponse<String> validarCodigo(User user, boolean comCodigoDaClinica) throws Exception {
        String codigo = authTokenService.emitirComCodigo(user.getId(), "c1", TipoTokenAuthEnum.RESET_SENHA,
                Duration.ofMinutes(5), Duration.ofMinutes(5), "ip").codigo();
        return chamar("POST", "/auth/validar-codigo-recuperacao", null, "{\"email\":\"" + EMAIL + "\",\"codigo\":\"" + codigo + "\""
                + (comCodigoDaClinica ? ",\"clinicaCodigo\":\"codigo-c1\"" : "") + "}");
    }

    @Test
    void recuperacaoDeSenha_LinkEmitidoAntesNaoTrocaASenha() throws Exception {
        String id = cadastro(Cadastro.DENTISTA, "c1", true);
        User user = pessoa(RoleEnum.DENTISTA, Cadastro.DENTISTA, id);
        inativar(Cadastro.DENTISTA, id);
        assertEquals(400, redefinir(user).statusCode());
        assertEquals(HASH, userRepository.findById(user.getId()).orElseThrow().getPassword());

        reativar(Cadastro.DENTISTA, id);
        HttpResponse<String> r = redefinir(user);
        assertEquals(200, r.statusCode(), r.body());
    }

    @Test
    void recuperacaoDeSenha_LinkEmitidoAntesNaoConfirmaNomeNemClinica() throws Exception {
        String id = cadastro(Cadastro.DENTISTA, "c1", true);
        User user = pessoa(RoleEnum.DENTISTA, Cadastro.DENTISTA, id);
        String token = link(user);
        assertEquals(200, validarLink(token).statusCode());

        inativar(Cadastro.DENTISTA, id);
        linkRecusado(token);
        reativar(Cadastro.DENTISTA, id);
        assertEquals(200, validarLink(token).statusCode(), "conferir não consome o link");

        user.setAtivo(false);
        userRepository.save(user);
        linkRecusado(token);
    }

    @Test
    void recuperacaoDeSenha_ClinicaInativaNaoConfirmaNemTrocaASenha() throws Exception {
        User user = pessoa(RoleEnum.DENTISTA, "", "");
        String token = link(user);
        for (Boolean ativa : java.util.Arrays.asList(false, null)) {
            clinicaRepository.save(Clinica.builder().id("c1").codigo("codigo-c1").nome("c1").ativo(ativa).build());
            linkRecusado(token);
            assertEquals(400, redefinir(user).statusCode());
        }
        assertEquals(HASH, userRepository.findById(user.getId()).orElseThrow().getPassword());
    }

    private HttpResponse<String> validarLink(String token) throws Exception {
        return chamar("POST", "/auth/validar-token", null, "{\"token\":\"" + token + "\",\"tipo\":\"RESET_SENHA\"}");
    }

    private void linkRecusado(String token) throws Exception {
        HttpResponse<String> r = validarLink(token);
        assertEquals(400, r.statusCode(), r.body());
        assertFalse(r.body().contains("Pessoa") || r.body().contains("codigo-c1"), r.body());
    }

    private String link(User user) {
        return authTokenService.emitir(user.getId(), "c1", TipoTokenAuthEnum.RESET_SENHA, Duration.ofMinutes(5), "ip").token();
    }

    private HttpResponse<String> redefinir(User user) throws Exception {
        String link = link(user);
        return chamar("POST", "/auth/redefinir-senha", null, "{\"token\":\"" + link + "\",\"novaSenha\":\"outraSenha123\"}");
    }
}
