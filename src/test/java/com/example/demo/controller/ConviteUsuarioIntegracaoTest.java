package com.example.demo.controller;

import com.example.demo.email.EmailService;
import com.example.demo.enums.PermissaoEnum;
import com.example.demo.enums.RoleEnum;
import com.example.demo.enums.StatusContaEnum;
import com.example.demo.enums.TipoTokenAuthEnum;
import com.example.demo.model.Clinica;
import com.example.demo.model.Dentista;
import com.example.demo.model.Funcionario;
import com.example.demo.model.User;
import com.example.demo.repository.AuthTokenRepository;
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
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.time.Duration;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.request;

/**
 * Convite e ativação de novos membros, pela API, com Mongo real e e-mail simulado.
 * Usa um banco temporário próprio (derrubado ao final); é ignorado sem Mongo local.
 */
@SpringBootTest(properties = {"spring.mongodb.uri=mongodb://localhost:27017/tmp_teste_convite",
        "app.frontend-url=https://app.teste.local"})
@AutoConfigureMockMvc
@EnabledIf("mongoLocalDisponivel")
class ConviteUsuarioIntegracaoTest {

    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final String LINK = "https://app.teste.local/ativar-conta?token=";

    static boolean mongoLocalDisponivel() {
        try (java.net.Socket socket = new java.net.Socket()) {
            socket.connect(new java.net.InetSocketAddress("localhost", 27017), 500);
            return true;
        } catch (java.io.IOException e) {
            return false;
        }
    }

    @Autowired MockMvc mvc;
    @Autowired UserRepository userRepository;
    @Autowired ClinicaRepository clinicaRepository;
    @Autowired FuncionarioRepository funcionarioRepository;
    @Autowired DentistaRepository dentistaRepository;
    @Autowired AuthTokenRepository authTokenRepository;
    @Autowired AuthTokenService authTokenService;
    @Autowired TokenService tokenService;
    @Autowired RateLimitService rateLimitService;
    @MockitoBean EmailService emailService;

    private String clinicaId;
    private String codigo;
    private User dono;

    @AfterAll
    static void derrubarBanco(@Autowired MongoTemplate mongo) {
        mongo.getDb().drop();
    }

    @BeforeEach
    void preparar() {
        for (String fluxo : List.of("login:ip:", "validar-codigo:ip:", "recuperar:ip:")) {
            rateLimitService.esquecer(fluxo + "127.0.0.1");
        }
        codigo = "cod-" + UUID.randomUUID().toString().substring(0, 8);
        clinicaId = clinicaRepository.save(Clinica.builder().codigo(codigo).nome("Clínica Sorriso").ativo(true).build()).getId();
        dono = usuario(RoleEnum.PROPRIETARIO, null);
    }

    private User usuario(RoleEnum role, EnumSet<PermissaoEnum> permissoes) {
        return userRepository.save(User.builder().name("Dra. " + role).email(email()).password("x").clinicaId(clinicaId)
                .role(role).permissoes(permissoes).ativo(true).build());
    }

    private static String email() {
        return UUID.randomUUID() + "@teste.com";
    }

    private String funcionario(String clinica, String nome, Boolean ativo) {
        Funcionario f = new Funcionario();
        f.setClinicaId(clinica);
        f.setNomeCompleto(nome);
        f.setCpf(UUID.randomUUID().toString());
        f.setAtivo(ativo);
        return funcionarioRepository.save(f).getId();
    }

    private String dentista(String clinica, String nome, Boolean ativo) {
        Dentista d = new Dentista();
        d.setClinicaId(clinica);
        d.setNomeCompleto(nome);
        d.setCro(UUID.randomUUID().toString());
        d.setAtivo(ativo);
        return dentistaRepository.save(d).getId();
    }

    private MockHttpServletResponse chamar(HttpMethod metodo, String url, User ator, Object corpo) throws Exception {
        var req = request(metodo, url).contentType(MediaType.APPLICATION_JSON);
        if (corpo != null) {
            req.content(JSON.writeValueAsString(corpo));
        }
        if (ator != null) {
            req.header("Authorization", "Bearer " + tokenService.generateToken(ator, "Clínica Sorriso"));
        }
        if (url.startsWith("/auth/")) {
            // IP próprio por chamada: as rotas públicas de token têm limite por IP, e aqui o assunto é o convite
            String ip = "10.88." + java.util.UUID.randomUUID();
            req.with(r -> { r.setRemoteAddr(ip); return r; });
        }
        MockHttpServletResponse r = mvc.perform(req).andReturn().getResponse();
        r.setCharacterEncoding("UTF-8");
        return r;
    }

    private static Map<String, Object> dados(String email, RoleEnum role, Object... extras) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("name", "Maria");
        m.put("email", email);
        m.put("role", role.name());
        for (int i = 0; i < extras.length; i += 2) {
            m.put((String) extras[i], extras[i + 1]);
        }
        return m;
    }

    private User convidar(String email, Object... extras) throws Exception {
        MockHttpServletResponse r = chamar(HttpMethod.POST, "/api/usuarios", dono, dados(email, RoleEnum.RECEPCIONISTA, extras));
        assertEquals(201, r.getStatus(), r.getContentAsString());
        return recarregar(JSON.readTree(r.getContentAsString()).get("id").asString());
    }

    private User recarregar(String id) {
        return userRepository.findById(id).orElseThrow();
    }

    /** Token do n-ésimo convite (1 = primeiro) enviado ao endereço. */
    private String tokenDoConvite(String email, int n) {
        ArgumentCaptor<String> texto = ArgumentCaptor.forClass(String.class);
        verify(emailService, timeout(5000).times(n)).enviar(eq(email), any(), any(), texto.capture(), eq("convite-ativacao"));
        String t = texto.getAllValues().get(n - 1);
        int i = t.indexOf(LINK) + LINK.length();
        String token = t.substring(i).split("\\s", 2)[0];
        assertFalse(token.contains("&c="), "link novo não leva o código da clínica");
        return token;
    }

    private MockHttpServletResponse validar(String token) throws Exception {
        return chamar(HttpMethod.POST, "/auth/validar-token", null, Map.of("token", token, "tipo", "ATIVACAO_CONTA"));
    }

    private MockHttpServletResponse ativar(String token, String senha) throws Exception {
        return chamar(HttpMethod.POST, "/auth/ativar-conta", null, Map.of("token", token, "novaSenha", senha));
    }

    private MockHttpServletResponse login(String email, String senha, boolean comCodigo) throws Exception {
        Map<String, Object> m = new LinkedHashMap<>(Map.of("email", email, "password", senha));
        if (comCodigo) {
            m.put("clinicaCodigo", codigo);
        }
        return chamar(HttpMethod.POST, "/auth/login", null, m);
    }

    private static void status(int esperado, MockHttpServletResponse r) throws Exception {
        assertEquals(esperado, r.getStatus(), r.getContentAsString());
    }

    private static void erro(int esperado, String mensagem, MockHttpServletResponse r) throws Exception {
        status(esperado, r);
        assertEquals(mensagem, JSON.readTree(r.getContentAsString()).get("mensagem").asString());
    }

    private void conviteRecusado(String token) throws Exception {
        erro(400, "Link inválido ou expirado. Solicite um novo.", validar(token));
        erro(400, "Link inválido ou expirado. Solicite um novo.", ativar(token, "senhaNova1"));
    }

    // ───────────── fluxo feliz ─────────────

    @Test
    void conviteCompleto_DoCadastroAoLogin() throws Exception {
        String email = email();
        MockHttpServletResponse criado = chamar(HttpMethod.POST, "/api/usuarios", dono,
                dados(email, RoleEnum.RECEPCIONISTA, "password", "senhaDoDono1"));
        status(201, criado);
        JsonNode dto = JSON.readTree(criado.getContentAsString());
        assertEquals("PENDENTE_ATIVACAO", dto.get("statusConta").asString());
        assertFalse(dto.get("emailConfirmado").asBoolean());
        User pendente = recarregar(dto.get("id").asString());
        assertNull(pendente.getPassword(), "a senha enviada pelo dono é ignorada");

        String token = tokenDoConvite(email, 1);
        assertTrue(authTokenRepository.findAll().stream().noneMatch(t -> token.equals(t.getTokenHash())), "só o hash fica no banco");

        for (int i = 0; i < 2; i++) {
            MockHttpServletResponse v = validar(token);
            status(200, v);
            JsonNode j = JSON.readTree(v.getContentAsString());
            assertTrue(j.get("valido").asBoolean());
            assertEquals("Maria", j.get("nomeUsuario").asString());
            assertEquals("Clínica Sorriso", j.get("clinicaNome").asString());
            assertFalse(j.has("clinicaCodigo"));
            assertEquals(dono.getName(), j.get("nomeConvidante").asString());
        }

        MockHttpServletResponse a = ativar(token, "minhaSenha1");
        status(200, a);
        JsonNode auth = JSON.readTree(a.getContentAsString());
        assertTrue(auth.get("emailConfirmado").asBoolean());
        String jwt = auth.get("token").asString();
        assertEquals(200, mvc.perform(request(HttpMethod.GET, "/api/usuarios/me").header("Authorization", "Bearer " + jwt))
                .andReturn().getResponse().getStatus());

        User ativo = recarregar(pendente.getId());
        assertEquals(StatusContaEnum.ATIVO, ativo.getStatusConta());
        assertEquals(true, ativo.getEmailConfirmado());
        assertNotNull(ativo.getEmailConfirmadoEm());
        assertTrue(new BCryptPasswordEncoder().matches("minhaSenha1", ativo.getPassword()));
        assertTrue(authTokenRepository.findAll().stream().filter(t -> ativo.getId().equals(t.getUserId()))
                .allMatch(t -> t.getUsadoEm() != null), "o token fica marcado como usado");
        status(200, login(email, "minhaSenha1", true));
        status(200, login(email, "minhaSenha1", false));
        status(401, login(email, "senhaDoDono1", true));
        conviteRecusado(token);
        assertTrue(new BCryptPasswordEncoder().matches("minhaSenha1", recarregar(ativo.getId()).getPassword()), "o link usado não troca a senha");
    }

    @Test
    void emailDoConvite_AssuntoConteudoEValidadeDe72Horas() throws Exception {
        String email = email();
        User u = convidar(email);
        ArgumentCaptor<String> assunto = ArgumentCaptor.forClass(String.class);
        ArgumentCaptor<String> html = ArgumentCaptor.forClass(String.class);
        ArgumentCaptor<String> texto = ArgumentCaptor.forClass(String.class);
        verify(emailService, timeout(5000)).enviar(eq(email), assunto.capture(), html.capture(), texto.capture(), eq("convite-ativacao"));
        assertEquals("Convite para acessar Clínica Sorriso no Bokka", assunto.getValue());
        assertTrue(texto.getValue().contains("acessar o sistema do consultório Clínica Sorriso."), "clínica sem CNPJ é PF: consultório");
        assertTrue(texto.getValue().contains("peça um novo convite ao consultório."));
        for (String corpo : List.of(html.getValue(), texto.getValue())) {
            assertFalse(corpo.contains(codigo), "o e-mail não mostra o código da clínica");
            for (String esperado : List.of("Maria", dono.getName(), "Clínica Sorriso", "72 horas")) {
                assertTrue(corpo.contains(esperado), esperado);
            }
        }
        var token = authTokenRepository.findAll().stream().filter(t -> u.getId().equals(t.getUserId())).findFirst().orElseThrow();
        assertEquals(TipoTokenAuthEnum.ATIVACAO_CONTA, token.getTipo());
        assertEquals(Duration.ofHours(72), Duration.between(token.getCriadoEm(), token.getExpiraEm()));
    }

    // ───────────── ativação: recusas ─────────────

    @Test
    void ativar_ValidaSenhaSemQueimarOLink() throws Exception {
        String email = email();
        User u = convidar(email);
        String token = tokenDoConvite(email, 1);
        for (String ruim : List.of("12345", "a".repeat(73), "é".repeat(60))) {
            MockHttpServletResponse r = ativar(token, ruim);
            status(400, r);
            assertTrue(JSON.readTree(r.getContentAsString()).get("mensagem").has("novaSenha"), r.getContentAsString());
        }
        status(400, chamar(HttpMethod.POST, "/auth/ativar-conta", null, Map.of("token", token)));
        assertEquals(StatusContaEnum.PENDENTE_ATIVACAO, recarregar(u.getId()).getStatusConta());
        status(200, ativar(token, "123456"));
    }

    @Test
    void tokenVencidoInventadoOuDeOutroTipo_Recusado() throws Exception {
        User u = convidar(email());
        conviteRecusado("inventado");
        conviteRecusado(authTokenService.emitir(u.getId(), clinicaId, TipoTokenAuthEnum.RESET_SENHA, Duration.ofHours(1), "ip").token());
        conviteRecusado(authTokenService.emitir(u.getId(), clinicaId, TipoTokenAuthEnum.ATIVACAO_CONTA, Duration.ofSeconds(-1), "ip").token());
    }

    @Test
    void contaAtivaComTokenDeAtivacao_NaoTrocaASenha() throws Exception {
        User ativa = usuario(RoleEnum.DENTISTA, null);
        conviteRecusado(authTokenService.emitir(ativa.getId(), clinicaId, TipoTokenAuthEnum.ATIVACAO_CONTA, Duration.ofHours(1), "ip").token());
        assertEquals("x", recarregar(ativa.getId()).getPassword());
    }

    @ParameterizedTest
    @ValueSource(strings = {"conta", "bloqueada", "cadastro", "clinica"})
    void inativadoAntesDeAtivar_LinkNaoVale(String caso) throws Exception {
        String email = email();
        String f = funcionario(clinicaId, "F", true);
        User u = convidar(email, "funcionarioId", f);
        String token = tokenDoConvite(email, 1);
        status(200, validar(token));
        switch (caso) {
            case "conta" -> {
                status(204, chamar(HttpMethod.DELETE, "/api/usuarios/" + u.getId(), dono, null));
                conviteRecusado(token);
                status(200, chamar(HttpMethod.PATCH, "/api/usuarios/" + u.getId() + "/reativar", dono, null));
            }
            case "bloqueada" -> {
                u.setStatusConta(StatusContaEnum.BLOQUEADO);
                userRepository.save(u);
            }
            case "cadastro" -> status(204, chamar(HttpMethod.DELETE, "/api/funcionarios/" + f, dono, null));
            default -> clinicaRepository.save(Clinica.builder().id(clinicaId).codigo(codigo).nome("C").ativo(false).build());
        }
        conviteRecusado(token);
        assertNull(recarregar(u.getId()).getPassword());
    }

    @Test
    void contaDesativadaDiretoNoBanco_LinkAindaPendenteNaoVale() throws Exception {
        String email = email();
        User u = convidar(email);
        String token = tokenDoConvite(email, 1);
        u.setAtivo(false);
        userRepository.save(u);
        conviteRecusado(token);
        u.setAtivo(true);
        userRepository.save(u);
        status(200, ativar(token, "senhaNova1"));
    }

    @Test
    void duasAtivacoesSimultaneas_SoUmaPassa() throws Exception {
        String email = email();
        convidar(email);
        String token = tokenDoConvite(email, 1);
        CountDownLatch largada = new CountDownLatch(1);
        var pool = Executors.newFixedThreadPool(6);
        try {
            List<Future<Integer>> chamadas = new ArrayList<>();
            for (int i = 0; i < 6; i++) {
                String senha = "senhaNova" + i;
                Callable<Integer> tarefa = () -> {
                    largada.await();
                    return ativar(token, senha).getStatus();
                };
                chamadas.add(pool.submit(tarefa));
            }
            largada.countDown();
            int ok = 0;
            for (Future<Integer> c : chamadas) {
                ok += c.get() == 200 ? 1 : 0;
            }
            assertEquals(1, ok);
        } finally {
            pool.shutdownNow();
        }
    }

    // ───────────── conta pendente não entra ─────────────

    @Test
    void login_PendenteSemContaRecebeAMensagemGenericaComOuSemCodigo() throws Exception {
        String email = email();
        convidar(email);
        erro(401, "Credenciais inválidas.", login(email, "qualquer1", true));
        erro(401, "Credenciais inválidas.", login(email, "qualquer1", false));
        erro(401, "Credenciais inválidas.", login(email(), "qualquer1", true));
    }

    @Test
    void login_PendenteDesativadoRecebeAMensagemGenerica() throws Exception {
        String email = email();
        User u = convidar(email);
        u.setAtivo(false);
        userRepository.save(u);
        erro(401, "Credenciais inválidas.", login(email, "qualquer1", true));
    }

    @Test
    void login_TentativasNaContaPendenteContamNoLimite() throws Exception {
        String email = email();
        convidar(email);
        for (int i = 0; i < 10; i++) {
            status(401, login(email, "qualquer1", true));
        }
        status(429, login(email, "qualquer1", true));
    }

    @Test
    void pendente_NaoUsaRecuperacaoDeSenhaNemTokenDeAcesso() throws Exception {
        String email = email();
        User u = convidar(email);
        status(200, chamar(HttpMethod.POST, "/auth/recuperar-senha", null, Map.of("email", email, "clinicaCodigo", codigo)));
        verify(emailService, after(500).never()).enviar(eq(email), any(), any(), any(), eq("reset-senha"));
        String reset = authTokenService.emitir(u.getId(), clinicaId, TipoTokenAuthEnum.RESET_SENHA, Duration.ofHours(1), "ip").token();
        status(400, chamar(HttpMethod.POST, "/auth/redefinir-senha", null, Map.of("token", reset, "novaSenha", "senhaNova1")));
        assertNull(recarregar(u.getId()).getPassword());
        status(403, chamar(HttpMethod.GET, "/api/usuarios/me", u, null));
    }

    @Test
    void usuariosExistentes_SemStatusContaOuAtivoSeguemEntrando() throws Exception {
        for (StatusContaEnum s : new StatusContaEnum[]{null, StatusContaEnum.ATIVO}) {
            String email = email();
            User u = userRepository.save(User.builder().name("Antiga").email(email).password(new BCryptPasswordEncoder().encode("senhaAntiga1"))
                    .clinicaId(clinicaId).role(RoleEnum.RECEPCIONISTA).statusConta(s).ativo(true).build());
            status(200, login(email, "senhaAntiga1", true));
            status(200, chamar(HttpMethod.GET, "/api/usuarios/me", u, null));
            JsonNode lista = JSON.readTree(chamar(HttpMethod.GET, "/api/usuarios", dono, null).getContentAsString());
            for (JsonNode n : lista) {
                assertEquals("ATIVO", n.get("statusConta").asString());
            }
        }
    }

    // ───────────── reenvio ─────────────

    private MockHttpServletResponse reenviar(User ator, String id) throws Exception {
        return chamar(HttpMethod.POST, "/api/usuarios/" + id + "/reenviar-convite", ator, null);
    }

    @Test
    void reenviar_InvalidaOLinkAnteriorELimita() throws Exception {
        String email = email();
        User u = convidar(email);
        String primeiro = tokenDoConvite(email, 1);
        User socio = usuario(RoleEnum.SOCIO, null);
        status(200, reenviar(socio, u.getId()));
        String segundo = tokenDoConvite(email, 2);
        conviteRecusado(primeiro);
        assertEquals(socio.getName(), JSON.readTree(validar(segundo).getContentAsString()).get("nomeConvidante").asString());

        status(200, reenviar(dono, u.getId()));
        status(200, reenviar(dono, u.getId()));
        erro(429, "Muitos convites enviados. Aguarde alguns minutos e tente novamente.", reenviar(dono, u.getId()));
    }

    @Test
    void reenviar_SoPendenteAtivoDaPropriaClinicaEComPermissao() throws Exception {
        User u = convidar(email());
        status(403, reenviar(usuario(RoleEnum.RECEPCIONISTA, null), u.getId()));
        status(403, reenviar(null, u.getId()));
        erro(400, "Este usuário já ativou a conta.", reenviar(dono, usuario(RoleEnum.DENTISTA, null).getId()));

        User inativo = convidar(email());
        inativo.setAtivo(false);
        userRepository.save(inativo);
        status(400, reenviar(dono, inativo.getId()));

        String outra = clinicaRepository.save(Clinica.builder().codigo("o-" + UUID.randomUUID()).nome("Outra").ativo(true).build()).getId();
        User deOutra = userRepository.save(User.builder().name("O").email(email()).clinicaId(outra).role(RoleEnum.DENTISTA)
                .statusConta(StatusContaEnum.PENDENTE_ATIVACAO).ativo(true).build());
        status(404, reenviar(dono, deOutra.getId()));
        User admin = usuario(RoleEnum.ADMINISTRADOR, null);
        status(200, reenviar(admin, u.getId()));
        User socioPendente = userRepository.save(User.builder().name("S").email(email()).clinicaId(clinicaId).role(RoleEnum.SOCIO)
                .statusConta(StatusContaEnum.PENDENTE_ATIVACAO).ativo(true).build());
        status(403, reenviar(admin, socioPendente.getId()));
        status(200, reenviar(dono, socioPendente.getId()));
    }

    @Test
    void criacao_LimiteDeConvitesPorClinicaNaoGravaUsuario() throws Exception {
        for (int i = 0; i < 30; i++) {
            convidar(email());
        }
        String email = email();
        status(429, chamar(HttpMethod.POST, "/api/usuarios", dono, dados(email, RoleEnum.RECEPCIONISTA)));
        assertTrue(userRepository.findByEmailAndClinicaId(email, clinicaId).isEmpty());
    }

    @Test
    void falhaNoEnvio_NaoImpedeOCadastroEPermiteReenviar() throws Exception {
        doThrow(new RuntimeException("resend fora")).doNothing().when(emailService).enviar(any(), any(), any(), any(), eq("convite-ativacao"));
        String email = email();
        User u = convidar(email);
        verify(emailService, timeout(5000)).enviar(eq(email), any(), any(), any(), any());
        status(200, reenviar(dono, u.getId()));
        status(200, ativar(tokenDoConvite(email, 2), "senhaNova1"));
    }

    // ───────────── edição ─────────────

    private MockHttpServletResponse editar(User ator, User alvo, Object... extras) throws Exception {
        return chamar(HttpMethod.PUT, "/api/usuarios/" + alvo.getId(), ator, dados(alvo.getEmail(), alvo.getRole(), extras));
    }

    @Test
    void editarPendente_RecusaSenhaEMantemOConvite() throws Exception {
        String email = email();
        User u = convidar(email);
        String token = tokenDoConvite(email, 1);
        MockHttpServletResponse recusada = editar(dono, u, "novaSenha", "senhaDoDono1");
        status(400, recusada);
        assertEquals("A senha só pode ser alterada pelo próprio usuário, em Meu perfil ou em Esqueci minha senha.",
                JSON.readTree(recusada.getContentAsString()).get("mensagem").get("novaSenha").asString());
        assertNull(recarregar(u.getId()).getPassword());
        status(200, editar(dono, u));
        status(200, ativar(token, "senhaNova1"));
        status(400, editar(dono, recarregar(u.getId()), "novaSenha", "redefinida1"));
        status(200, login(u.getEmail(), "senhaNova1", true));
    }

    @Test
    void editarEmailDePendente_MataOLinkAntigoEConvidaONovoEndereco() throws Exception {
        String antigo = email();
        User u = convidar(antigo);
        String tokenAntigo = tokenDoConvite(antigo, 1);
        String novo = email();
        status(200, chamar(HttpMethod.PUT, "/api/usuarios/" + u.getId(), dono, dados(novo, RoleEnum.RECEPCIONISTA)));
        conviteRecusado(tokenAntigo);
        status(200, ativar(tokenDoConvite(novo, 1), "senhaNova1"));
        status(200, login(novo, "senhaNova1", true));
    }

    @Test
    void editarEmailDeContaAtiva_RecusadoSemAlterarNemEnviarConvite() throws Exception {
        User ativa = usuario(RoleEnum.RECEPCIONISTA, null);
        String novo = email();
        MockHttpServletResponse r = chamar(HttpMethod.PUT, "/api/usuarios/" + ativa.getId(), dono, dados(novo, RoleEnum.RECEPCIONISTA));
        status(400, r);
        assertEquals("O e-mail só pode ser alterado pelo próprio usuário, em Meu perfil.",
                JSON.readTree(r.getContentAsString()).get("mensagem").get("email").asString());
        assertEquals(ativa.getEmail(), recarregar(ativa.getId()).getEmail());
        verify(emailService, after(300).never()).enviar(eq(novo), any(), any(), any(), any());
    }

    // ───────────── vínculo ─────────────

    private List<String> vinculos(User ator) throws Exception {
        MockHttpServletResponse r = chamar(HttpMethod.GET, "/api/usuarios/vinculos", ator, null);
        status(200, r);
        List<String> lista = new ArrayList<>();
        for (JsonNode n : JSON.readTree(r.getContentAsString())) {
            assertEquals(3, n.size(), "só id, nome e tipo: " + n);
            lista.add(n.get("tipo").asString() + ":" + n.get("nome").asString() + ":" + n.get("id").asString());
        }
        return lista;
    }

    @Test
    void vinculos_SoAtivosDaClinicaSemUsuario() throws Exception {
        String f = funcionario(clinicaId, "Zeca", true);
        String ocupado = funcionario(clinicaId, "Ocupado", true);
        String ocupadoPorInativo = dentista(clinicaId, "Ocupada", true);
        String d = dentista(clinicaId, "Ágata", true);
        funcionario(clinicaId, "Inativo", false);
        dentista(clinicaId, "Sem campo", null);
        funcionario("outra-clinica", "De fora", true);
        convidar(email(), "funcionarioId", ocupado);
        User inativo = convidar(email(), "dentistaId", ocupadoPorInativo);
        inativo.setAtivo(false);
        userRepository.save(inativo);

        assertEquals(List.of("DENTISTA:Ágata:" + d, "FUNCIONARIO:Zeca:" + f), vinculos(dono));
        User soUsuarios = usuario(RoleEnum.RECEPCIONISTA, EnumSet.of(PermissaoEnum.USUARIOS_E_PERMISSOES));
        assertEquals(2, vinculos(soUsuarios).size(), "não exige FUNCIONARIOS nem DENTISTAS");
        User semUsuarios = usuario(RoleEnum.ADMINISTRADOR, EnumSet.of(PermissaoEnum.FUNCIONARIOS, PermissaoEnum.DENTISTAS));
        status(403, chamar(HttpMethod.GET, "/api/usuarios/vinculos", semUsuarios, null));
    }

    @ParameterizedTest
    @ValueSource(strings = {"funcionarioId", "dentistaId"})
    void criarComVinculo_GravaExpoeERecusaInvalido(String campo) throws Exception {
        boolean func = campo.equals("funcionarioId");
        String bom = func ? funcionario(clinicaId, "A", true) : dentista(clinicaId, "A", true);
        List<String> ruins = List.of("000000000000000000000000", "lixo",
                func ? funcionario(clinicaId, "B", false) : dentista(clinicaId, "B", false),
                func ? funcionario("outra-clinica", "C", true) : dentista("outra-clinica", "C", true));
        User antes = usuario(RoleEnum.RECEPCIONISTA, null);
        for (String ruim : ruins) {
            status(400, chamar(HttpMethod.POST, "/api/usuarios", dono, dados(email(), RoleEnum.RECEPCIONISTA, campo, ruim)));
            status(400, editar(dono, antes, campo, ruim));
        }
        User u = convidar(email(), campo, bom);
        assertEquals(bom, func ? u.getFuncionarioId() : u.getDentistaId());
        JsonNode dto = JSON.readTree(editar(dono, u).getContentAsString());
        assertEquals(bom, dto.get(campo).asString(), "edição sem o campo preserva");

        status(400, chamar(HttpMethod.POST, "/api/usuarios", dono, dados(email(), RoleEnum.RECEPCIONISTA, campo, bom)));
        status(400, editar(dono, antes, campo, bom));
        status(200, editar(dono, u, campo, bom));
        User vazio = convidar(email(), campo, " ");
        assertNull(func ? vazio.getFuncionarioId() : vazio.getDentistaId());

        status(200, editar(dono, u, campo, ""));
        User sem = recarregar(u.getId());
        assertNull(func ? sem.getFuncionarioId() : sem.getDentistaId());
        status(200, editar(dono, antes, campo, bom));
    }

    @Test
    void contaNascidaVinculada_PerdeOAcessoQuandoOCadastroEInativado() throws Exception {
        String email = email();
        String f = funcionario(clinicaId, "F", true);
        User u = convidar(email, "funcionarioId", f);
        status(200, ativar(tokenDoConvite(email, 1), "senhaNova1"));
        u = recarregar(u.getId());
        assertNotNull(u.getContaId(), "o aceite cria a conta e vincula");
        status(200, chamar(HttpMethod.GET, "/api/usuarios/me", u, null));
        status(204, chamar(HttpMethod.DELETE, "/api/funcionarios/" + f, dono, null));
        status(403, chamar(HttpMethod.GET, "/api/usuarios/me", u, null));
        erro(403, "Você não tem acesso ativo a nenhuma clínica.", login(email, "senhaNova1", true));
        status(200, chamar(HttpMethod.PATCH, "/api/funcionarios/" + f + "/reativar", dono, null));
        status(200, login(email, "senhaNova1", true));
    }

    @Test
    void vinculo_AdministradorNaoMudaOProprioNemODentistaDeQuemUsaGoogle() throws Exception {
        User admin = usuario(RoleEnum.ADMINISTRADOR, null);
        String f = funcionario(clinicaId, "F", true);
        String d = dentista(clinicaId, "D", true);
        status(403, editar(admin, admin, "funcionarioId", f));
        EnumSet<PermissaoEnum> google = EnumSet.of(PermissaoEnum.DASHBOARD, PermissaoEnum.INTEGRACAO_GOOGLE_CALENDAR);
        User comGoogle = usuario(RoleEnum.DENTISTA, google);
        List<String> lista = google.stream().map(Enum::name).toList();
        status(403, editar(admin, comGoogle, "dentistaId", d, "permissoes", lista));
        status(403, editar(admin, comGoogle, "dentistaId", d), "retirar a permissão na mesma edição não contorna");
        assertNull(recarregar(comGoogle.getId()).getDentistaId());
        status(200, editar(admin, comGoogle, "funcionarioId", f, "permissoes", lista));
        User comum = usuario(RoleEnum.DENTISTA, null);
        status(200, editar(admin, comum, "dentistaId", d));
        status(200, editar(dono, comum, "dentistaId", ""));
        status(200, editar(dono, comGoogle, "dentistaId", d, "permissoes", lista));
    }

    private static void status(int esperado, MockHttpServletResponse r, String motivo) throws Exception {
        assertEquals(esperado, r.getStatus(), motivo + ": " + r.getContentAsString());
    }

    @Test
    void criacao_RegrasDeCargoContinuamValendo() throws Exception {
        User admin = usuario(RoleEnum.ADMINISTRADOR, null);
        status(403, chamar(HttpMethod.POST, "/api/usuarios", admin, dados(email(), RoleEnum.SOCIO)));
        status(400, chamar(HttpMethod.POST, "/api/usuarios", dono, dados(email(), RoleEnum.PROPRIETARIO)));
        status(403, chamar(HttpMethod.POST, "/api/usuarios", usuario(RoleEnum.RECEPCIONISTA, null), dados(email(), RoleEnum.DENTISTA)));
        status(201, chamar(HttpMethod.POST, "/api/usuarios", admin, dados(email(), RoleEnum.DENTISTA)));
    }
}
