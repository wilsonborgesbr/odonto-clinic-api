package com.example.demo.controller;

import com.auth0.jwt.JWT;
import com.example.demo.config.ContaIndices;
import com.example.demo.enums.CicloAssinaturaEnum;
import com.example.demo.enums.PlanoEnum;
import com.example.demo.enums.RoleEnum;
import com.example.demo.enums.StatusContaEnum;
import com.example.demo.enums.TipoTokenAuthEnum;
import com.example.demo.model.Clinica;
import com.example.demo.model.Conta;
import com.example.demo.model.LogoClinica;
import com.example.demo.model.User;
import com.example.demo.service.AuthTokenService;
import com.example.demo.service.RateLimitService;
import com.example.demo.util.FusoBrasil;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIf;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import tools.jackson.databind.JsonNode;

import java.time.Duration;
import java.time.LocalDateTime;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.timeout;
import static org.mockito.Mockito.verify;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.request;

/** Etapa 2 da conta única: login, escolha e troca de clínica, convites, senha, e-mail e foto da conta (docs/contrato-conta-unica.md). */
@SpringBootTest(properties = {"spring.mongodb.uri=mongodb://localhost:27017/tmp_teste_conta_unica_fluxos",
        "asaas.webhook-token=" + AssinaturaTestBase.TOKEN_WEBHOOK})
@AutoConfigureMockMvc
@EnabledIf("com.example.demo.controller.AssinaturaTestBase#mongoLocalDisponivel")
class ContaUnicaFluxosIntegracaoTest extends AssinaturaTestBase {

    private static final BCryptPasswordEncoder BCRYPT = new BCryptPasswordEncoder();
    private static final String SENHA = "SenhaDaConta#1";
    private static final String SEM_CLINICA = "Você não tem acesso ativo a nenhuma clínica.";
    private static final String CREDENCIAIS = "Credenciais inválidas.";
    private static final String CLINICA_NAO_ENCONTRADA = "Clínica não encontrada.";

    @Autowired AuthTokenService authTokenService;
    @org.springframework.test.context.bean.override.mockito.MockitoBean com.example.demo.email.EmailService emailService;
    @Autowired RateLimitService rateLimitService;

    private Clinica a;
    private Clinica b;
    private Clinica c;

    @BeforeEach
    void preparar() {
        new ContaIndices(mongoTemplate).criar();
        rateLimitService.esquecer("login:ip:127.0.0.1");
        a = clinicaAtiva();
        b = clinicaAtiva();
        c = clinicaAtiva();
    }

    private Clinica clinicaAtiva() {
        Clinica x = clinica();
        ativa(x, PlanoEnum.PRO, CicloAssinaturaEnum.MENSAL, "sub_" + x.getId(), FusoBrasil.hoje().plusDays(10));
        return x;
    }

    private static String email() {
        return "conta-" + UUID.randomUUID().toString().substring(0, 8) + "@teste.com";
    }

    private Conta conta(String email, String senha) {
        return mongoTemplate.save(Conta.builder().email(email).password(senha == null ? null : BCRYPT.encode(senha))
                .emailConfirmado(true).senhaBloqueada(senha == null).versaoSessao(0).build());
    }

    private Conta recarregar(Conta conta) {
        return mongoTemplate.findById(conta.getId(), Conta.class);
    }

    private User vinculo(Clinica clinica, Conta conta, RoleEnum role) {
        User u = usuario(clinica, role);
        u.setContaId(conta.getId());
        u.setEmail(conta.getEmail());
        u.setPassword(conta.getPassword());
        return userRepository.save(u);
    }

    private User pendente(Clinica clinica, String email) {
        User u = usuario(clinica, RoleEnum.RECEPCIONISTA);
        u.setEmail(email);
        u.setPassword(null);
        u.setStatusConta(StatusContaEnum.PENDENTE_ATIVACAO);
        return userRepository.save(u);
    }

    private String token(User u) {
        Clinica x = clinicaRepository.findById(u.getClinicaId()).orElseThrow();
        return tokenService.generateToken(userRepository.findById(u.getId()).orElseThrow(), x.getCodigo(), x.getNome());
    }

    private MockHttpServletResponse com(HttpMethod metodo, String url, String token, Object corpo) throws Exception {
        var req = request(metodo, url).contentType(MediaType.APPLICATION_JSON);
        if (corpo != null) {
            req.content(JSON.writeValueAsString(corpo));
        }
        if (token != null) {
            req.header("Authorization", "Bearer " + token);
        }
        MockHttpServletResponse r = mvc.perform(req).andReturn().getResponse();
        r.setCharacterEncoding("UTF-8");
        return r;
    }

    private MockHttpServletResponse login(String email, String senha) throws Exception {
        return com(HttpMethod.POST, "/auth/login", null, Map.of("email", email, "password", senha));
    }

    private JsonNode ok(MockHttpServletResponse r) throws Exception {
        assertEquals(200, r.getStatus(), r.getContentAsString());
        return json(r);
    }

    private String clinicaDoToken(String token) {
        return JWT.decode(token).getClaim("clinicaId").asString();
    }

    private void logotipo(Clinica clinica) {
        mongoTemplate.save(LogoClinica.builder().clinicaId(clinica.getId()).tipo("image/png").dados(new byte[] {1, 2, 3})
                .atualizadoEm(LocalDateTime.now()).build());
    }

    // ───────────── login ─────────────

    @Test
    void login_UmaClinicaEntraDiretoDuasEscolhemESemVinculoAtivoRecebeMensagemClara() throws Exception {
        Conta p = conta(email(), SENHA);
        User naA = vinculo(a, p, RoleEnum.RECEPCIONISTA);

        String direto = ok(login(p.getEmail(), SENHA)).get("token").asString();
        assertEquals(a.getId(), clinicaDoToken(direto));
        assertEquals(p.getId(), JWT.decode(direto).getClaim("contaId").asString());

        User naB = vinculo(b, p, RoleEnum.SOCIO);
        logotipo(b);
        JsonNode selecao = ok(login(p.getEmail(), SENHA));
        assertEquals("SELECAO_CLINICA", selecao.get("status").asString());
        assertEquals(2, selecao.get("clinicas").size());
        for (JsonNode opcao : selecao.get("clinicas")) {
            boolean ehB = opcao.get("id").asString().equals(b.getId());
            assertEquals(ehB, opcao.hasNonNull("logotipoAtualizadoEm"), "versão do logotipo só onde há logotipo: " + opcao);
        }
        String ticket = selecao.get("ticket").asString();

        MockHttpServletResponse logo = mvc.perform(request(HttpMethod.GET, "/auth/clinicas/" + b.getId() + "/logotipo")
                .header("X-Ticket-Selecao", ticket)).andReturn().getResponse();
        assertEquals(200, logo.getStatus());
        assertArrayEquals(new byte[] {1, 2, 3}, logo.getContentAsByteArray());
        logotipo(c);
        assertEquals(404, mvc.perform(request(HttpMethod.GET, "/auth/clinicas/" + c.getId() + "/logotipo")
                .header("X-Ticket-Selecao", ticket)).andReturn().getResponse().getStatus(), "clínica fora do ticket");
        assertEquals(404, com(HttpMethod.GET, "/auth/clinicas/" + b.getId() + "/logotipo", null, null).getStatus(), "sem ticket nem token");

        String escolhido = ok(com(HttpMethod.POST, "/auth/login/selecionar-clinica", null,
                Map.of("ticket", ticket, "clinicaId", b.getId()))).get("token").asString();
        assertEquals(b.getId(), clinicaDoToken(escolhido));

        naA.setAtivo(false);
        naB.setAtivo(false);
        userRepository.save(naA);
        userRepository.save(naB);
        erro(login(p.getEmail(), SENHA), 403, SEM_CLINICA);
        erro(login(p.getEmail(), "SenhaErrada#1"), 401, CREDENCIAIS);

        naB.setAtivo(true);
        userRepository.save(naB);
        assertEquals(b.getId(), clinicaDoToken(ok(login(p.getEmail(), SENHA)).get("token").asString()), "reativar devolve o acesso com a mesma senha");

        Conta bloqueada = recarregar(p);
        bloqueada.setSenhaBloqueada(true);
        mongoTemplate.save(bloqueada);
        erro(login(p.getEmail(), SENHA), 401, CREDENCIAIS);
    }

    // ───────────── minhas clínicas e troca ─────────────

    @Test
    void trocarClinica_SoParaVinculoAtivoDaMesmaConta() throws Exception {
        Conta p = conta(email(), SENHA);
        User naA = vinculo(a, p, RoleEnum.RECEPCIONISTA);
        User naB = vinculo(b, p, RoleEnum.SOCIO);
        vinculo(c, conta(email(), SENHA), RoleEnum.PROPRIETARIO);
        logotipo(b);
        logotipo(c);
        String tokenA = token(naA);

        JsonNode minhas = ok(com(HttpMethod.GET, "/auth/minhas-clinicas", tokenA, null));
        assertEquals(2, minhas.size());
        for (JsonNode m : minhas) {
            assertEquals(m.get("id").asString().equals(a.getId()), m.get("atual").asBoolean());
        }

        String tokenB = ok(com(HttpMethod.POST, "/auth/trocar-clinica", tokenA, Map.of("clinicaId", b.getId()))).get("token").asString();
        assertEquals(b.getId(), clinicaDoToken(tokenB));
        assertEquals(naB.getId(), ok(com(HttpMethod.GET, "/api/usuarios/me", tokenB, null)).get("id").asString());
        assertEquals(200, com(HttpMethod.GET, "/api/usuarios/me", tokenA, null).getStatus(), "trocar não encerra a sessão anterior");

        assertEquals(200, com(HttpMethod.GET, "/auth/clinicas/" + b.getId() + "/logotipo", tokenA, null).getStatus());
        assertEquals(404, com(HttpMethod.GET, "/auth/clinicas/" + c.getId() + "/logotipo", tokenA, null).getStatus());

        erro(com(HttpMethod.POST, "/auth/trocar-clinica", tokenA, Map.of("clinicaId", c.getId())), 404, CLINICA_NAO_ENCONTRADA);
        erro(com(HttpMethod.POST, "/auth/trocar-clinica", tokenA, Map.of("clinicaId", "inexistente")), 404, CLINICA_NAO_ENCONTRADA);
        erro(com(HttpMethod.POST, "/auth/trocar-clinica", tokenA, null), 404, CLINICA_NAO_ENCONTRADA);
        naB.setAtivo(false);
        userRepository.save(naB);
        erro(com(HttpMethod.POST, "/auth/trocar-clinica", tokenA, Map.of("clinicaId", b.getId())), 404, CLINICA_NAO_ENCONTRADA);
        assertEquals(1, ok(com(HttpMethod.GET, "/auth/minhas-clinicas", tokenA, null)).size());

        User legado = usuario(a, RoleEnum.RECEPCIONISTA);
        usuario(b, RoleEnum.RECEPCIONISTA);
        erro(com(HttpMethod.POST, "/auth/trocar-clinica", token(legado), Map.of("clinicaId", b.getId())), 404, CLINICA_NAO_ENCONTRADA);
        assertEquals(1, ok(com(HttpMethod.GET, "/auth/minhas-clinicas", token(legado), null)).size());
        int semLogin = com(HttpMethod.GET, "/auth/minhas-clinicas", null, null).getStatus();
        assertTrue(semLogin == 401 || semLogin == 403, "exige login: " + semLogin);
    }

    // ───────────── convites ─────────────

    private String convite(User pendente) {
        return authTokenService.emitir(pendente.getId(), pendente.getClinicaId(), TipoTokenAuthEnum.ATIVACAO_CONTA,
                Duration.ofHours(1), "ip").token();
    }

    private Boolean contaExistente(String token) throws Exception {
        JsonNode r = ok(com(HttpMethod.POST, "/auth/validar-token", null, Map.of("token", token, "tipo", "ATIVACAO_CONTA")));
        return r.get("contaExistente").asBoolean();
    }

    private MockHttpServletResponse ativar(String token, String campo, String valor) throws Exception {
        return com(HttpMethod.POST, "/auth/ativar-conta", null, Map.of("token", token, campo, valor));
    }

    private void erroNoCampo(MockHttpServletResponse r, String campo, String mensagem) throws Exception {
        assertEquals(400, r.getStatus(), r.getContentAsString());
        assertEquals(mensagem, json(r).get("mensagem").get(campo).asString());
    }

    @Test
    void convite_ContaComSenhaConfirmaASenhaAtualEPassaAVerAsDuasClinicas() throws Exception {
        Conta p = conta(email(), SENHA);
        vinculo(a, p, RoleEnum.RECEPCIONISTA);
        User convidado = pendente(b, p.getEmail());
        String token = convite(convidado);

        assertTrue(contaExistente(token), "a tela pede a senha atual");
        erroNoCampo(ativar(token, "novaSenha", "OutraSenha#2"), "senha", "Informe a senha da sua conta.");
        erroNoCampo(ativar(token, "senha", "SenhaErrada#1"), "senha", "Senha incorreta.");
        assertEquals(200, ativar(token, "senha", SENHA).getStatus());

        User aceito = userRepository.findById(convidado.getId()).orElseThrow();
        assertEquals(p.getId(), aceito.getContaId());
        assertFalse(aceito.pendenteAtivacao());
        assertEquals("SELECAO_CLINICA", ok(login(p.getEmail(), SENHA)).get("status").asString());
        assertTrue(BCRYPT.matches(SENHA, recarregar(p).getPassword()), "a senha da conta não muda no aceite");
    }

    @Test
    void convite_ContaComSenhaBloqueadaPedeSenhaNovaEDesbloqueia() throws Exception {
        Conta p = conta(email(), null);
        User convidado = pendente(b, p.getEmail());
        String token = convite(convidado);

        assertFalse(contaExistente(token), "senha bloqueada: a tela pede senha nova");
        assertEquals(200, ativar(token, "novaSenha", "NovaSenha#3").getStatus());

        Conta depois = recarregar(p);
        assertNotEquals(Boolean.TRUE, depois.getSenhaBloqueada());
        assertTrue(depois.aceitaLoginPorSenha());
        assertTrue(BCRYPT.matches("NovaSenha#3", depois.getPassword()));
        assertEquals(p.getId(), userRepository.findById(convidado.getId()).orElseThrow().getContaId());
        assertEquals(b.getId(), clinicaDoToken(ok(login(p.getEmail(), "NovaSenha#3")).get("token").asString()));
    }

    @Test
    void convite_EmailSemContaCriaAContaNoAceite() throws Exception {
        String endereco = email();
        User convidado = pendente(b, endereco);
        String token = convite(convidado);

        assertFalse(contaExistente(token));
        assertEquals(200, ativar(token, "novaSenha", "NovaSenha#4").getStatus());

        String contaId = userRepository.findById(convidado.getId()).orElseThrow().getContaId();
        assertNotNull(contaId);
        assertEquals(endereco, mongoTemplate.findById(contaId, Conta.class).getEmail());
        assertTrue(ok(login(endereco, "NovaSenha#4")).hasNonNull("token"));
    }

    @Test
    void convite_LimiteDeCincoErrosPorContaMesmoComTokensDiferentes() throws Exception {
        Conta p = conta(email(), SENHA);
        vinculo(a, p, RoleEnum.RECEPCIONISTA);
        String naB = convite(pendente(b, p.getEmail()));
        String naC = convite(pendente(c, p.getEmail()));
        for (int i = 0; i < 5; i++) {
            erroNoCampo(ativar(i % 2 == 0 ? naB : naC, "senha", "Errada#" + i), "senha", "Senha incorreta.");
        }
        assertEquals(429, ativar(naB, "senha", SENHA).getStatus(), "o limite é da conta, não do link");
        assertEquals(429, ativar(naC, "senha", SENHA).getStatus());
    }

    @Test
    void login_ConvitePendenteNaoMudaAResposta() throws Exception {
        Conta p = conta(email(), SENHA);
        User inativo = vinculo(a, p, RoleEnum.RECEPCIONISTA);
        inativo.setAtivo(false);
        userRepository.save(inativo);
        erro(login(p.getEmail(), SENHA), 403, SEM_CLINICA);
        convite(pendente(b, p.getEmail()));
        erro(login(p.getEmail(), SENHA), 403, SEM_CLINICA);
        erro(login(p.getEmail(), "SenhaErrada#1"), 401, CREDENCIAIS);
        erro(login(email(), "SenhaErrada#1"), 401, CREDENCIAIS);
    }

    @Test
    void logotipo_TemLimitePorIpEFotoSoDaClinicaDoToken() throws Exception {
        Conta p = conta(email(), SENHA);
        User naA = vinculo(a, p, RoleEnum.RECEPCIONISTA);
        User naB = vinculo(b, p, RoleEnum.SOCIO);
        logotipo(a);
        String tokenA = token(naA);
        rateLimitService.esquecer("logotipo:ip:127.0.0.1");
        for (int i = 0; i < 120; i++) {
            assertEquals(200, com(HttpMethod.GET, "/auth/clinicas/" + a.getId() + "/logotipo", tokenA, null).getStatus());
        }
        assertEquals(429, com(HttpMethod.GET, "/auth/clinicas/" + a.getId() + "/logotipo", tokenA, null).getStatus());
        rateLimitService.esquecer("logotipo:ip:127.0.0.1");

        var req = multipart(HttpMethod.PUT, "/api/usuarios/me/foto")
                .file(new MockMultipartFile("arquivo", "foto.webp", "image/webp", FotoUsuarioIntegracaoTest.webp320()));
        req.header("Authorization", "Bearer " + tokenA);
        assertEquals(200, mvc.perform(req).andReturn().getResponse().getStatus());
        assertEquals(200, com(HttpMethod.GET, "/api/usuarios/" + naA.getId() + "/foto", tokenA, null).getStatus());
        assertEquals(404, com(HttpMethod.GET, "/api/usuarios/" + naB.getId() + "/foto", tokenA, null).getStatus(),
                "vínculo de outra clínica, mesmo sendo da mesma conta");
    }

    /** Quem não é dono também reconfirma o e-mail ao trocá-lo: pode pedir outro link, com o limite somado nas clínicas. */
    @Test
    void reenviarConfirmacao_QualquerTitularComEmailPendente() throws Exception {
        Conta p = conta(email(), SENHA);
        User naA = vinculo(a, p, RoleEnum.RECEPCIONISTA);
        User naB = vinculo(b, p, RoleEnum.DENTISTA);
        assertEquals("Seu e-mail já está confirmado.",
                ok(com(HttpMethod.POST, "/auth/reenviar-confirmacao", token(naA), Map.of())).get("mensagem").asString());

        String novo = email();
        String sessaoA = ok(com(HttpMethod.PUT, "/auth/profile", token(naA), Map.of("name", "Pessoa", "email", novo, "senhaAtual", SENHA)))
                .get("token").asString();
        rateLimitService.esquecer("reenvio:ip:127.0.0.1");

        for (int i = 0; i < 2; i++) {
            assertEquals("Enviamos um novo link de confirmação para o seu e-mail.",
                    ok(com(HttpMethod.POST, "/auth/reenviar-confirmacao", sessaoA, Map.of())).get("mensagem").asString());
        }
        String sessaoB = ok(com(HttpMethod.POST, "/auth/trocar-clinica", sessaoA, Map.of("clinicaId", b.getId()))).get("token").asString();
        assertEquals(200, com(HttpMethod.POST, "/auth/reenviar-confirmacao", sessaoB, Map.of()).getStatus());
        assertEquals(429, com(HttpMethod.POST, "/auth/reenviar-confirmacao", sessaoB, Map.of()).getStatus(),
                "o limite é da conta, somado nas clínicas");
        // 1 na troca do e-mail + 3 reenvios, todos com o texto neutro (sem as boas-vindas de clínica nova)
        verify(emailService, timeout(3000).times(4)).enviar(eq(novo), eq("Confirme seu e-mail - Bokka"), anyString(),
                org.mockito.ArgumentMatchers.argThat(t -> t.contains("concluir a alteração") && !t.contains("já está criada")),
                eq("confirmar-email"));
        assertNotNull(naB);
    }

    // ───────────── senha, e-mail e foto da conta ─────────────

    @Test
    void senha_TrocarEmMeuPerfilValeParaTodasAsClinicasEEncerraAsOutrasSessoes() throws Exception {
        Conta p = conta(email(), SENHA);
        User naA = vinculo(a, p, RoleEnum.RECEPCIONISTA);
        User naB = vinculo(b, p, RoleEnum.SOCIO);
        String tokenA = token(naA);
        String tokenB = token(naB);

        JsonNode r = ok(com(HttpMethod.PUT, "/api/usuarios/me/senha", tokenA,
                Map.of("senhaAtual", SENHA, "novaSenha", "TrocadaNoPerfil#5", "confirmacao", "TrocadaNoPerfil#5")));
        String hashDaConta = recarregar(p).getPassword();
        assertEquals(hashDaConta, userRepository.findById(naA.getId()).orElseThrow().getPassword(), "senha espelhada: o plano de volta é só o JAR");
        assertEquals(hashDaConta, userRepository.findById(naB.getId()).orElseThrow().getPassword());

        assertEquals(401, com(HttpMethod.GET, "/api/usuarios/me", tokenB, null).getStatus(), "a outra clínica pede novo login");
        assertEquals(401, com(HttpMethod.GET, "/api/usuarios/me", tokenA, null).getStatus());
        String novo = r.get("token").asString();
        assertEquals(200, com(HttpMethod.GET, "/api/usuarios/me", novo, null).getStatus(), "quem trocou segue logado com o token novo");
        erro(login(p.getEmail(), SENHA), 401, CREDENCIAIS);
        assertEquals("SELECAO_CLINICA", ok(login(p.getEmail(), "TrocadaNoPerfil#5")).get("status").asString());
    }

    @Test
    void email_TrocarEmMeuPerfilValeParaTodosOsVinculosESoSeEstiverLivre() throws Exception {
        Conta p = conta(email(), SENHA);
        User naA = vinculo(a, p, RoleEnum.RECEPCIONISTA);
        User naB = vinculo(b, p, RoleEnum.SOCIO);
        Conta outra = conta(email(), SENHA);
        String tokenA = token(naA);
        String tokenB = token(naB);
        String novo = email();

        // Sem a senha atual (ou com a errada) não troca, e não diz se o endereço está livre
        MockHttpServletResponse semSenha = com(HttpMethod.PUT, "/auth/profile", tokenA, Map.of("name", "Pessoa", "email", outra.getEmail()));
        assertEquals(400, semSenha.getStatus());
        assertTrue(json(semSenha).get("mensagem").has("senhaAtual"), semSenha.getContentAsString());
        assertEquals(400, com(HttpMethod.PUT, "/auth/profile", tokenA,
                Map.of("name", "Pessoa", "email", novo, "senhaAtual", "SenhaErrada#1")).getStatus());
        assertEquals(p.getEmail(), recarregar(p).getEmail());

        erro(com(HttpMethod.PUT, "/auth/profile", tokenA, Map.of("name", "Pessoa", "email", outra.getEmail(), "senhaAtual", SENHA)), 400,
                "Este e-mail já está em uso. Informe outro endereço.");
        assertEquals(p.getEmail(), recarregar(p).getEmail());

        JsonNode trocado = ok(com(HttpMethod.PUT, "/auth/profile", tokenA, Map.of("name", "Pessoa", "email", novo, "senhaAtual", SENHA)));
        assertEquals(novo, recarregar(p).getEmail());
        assertFalse(trocado.get("emailConfirmado").asBoolean(), "o novo endereço precisa ser confirmado");
        assertFalse(recarregar(p).emailEstaConfirmado());
        assertEquals(401, com(HttpMethod.GET, "/api/usuarios/me", tokenB, null).getStatus(), "encerra as outras sessões");
        assertEquals(401, com(HttpMethod.GET, "/api/usuarios/me", tokenA, null).getStatus());
        assertEquals(200, com(HttpMethod.GET, "/api/usuarios/me", trocado.get("token").asString(), null).getStatus(), "token novo na resposta");
        verify(emailService, timeout(3000)).enviar(eq(p.getEmail()), eq("O e-mail da sua conta foi alterado - Bokka"), anyString(),
                org.mockito.ArgumentMatchers.argThat(t -> t.contains(novo.substring(0, 1) + "***@") && !t.contains(novo)), eq("email-alterado"));
        assertEquals(novo, userRepository.findById(naA.getId()).orElseThrow().getEmail());
        assertEquals(novo, userRepository.findById(naB.getId()).orElseThrow().getEmail());
        assertEquals("SELECAO_CLINICA", ok(login(novo, SENHA)).get("status").asString());
        erro(login(p.getEmail(), SENHA), 401, CREDENCIAIS);
    }

    @Test
    void foto_DaContaApareceEmTodasAsClinicas() throws Exception {
        Conta p = conta(email(), SENHA);
        User naA = vinculo(a, p, RoleEnum.RECEPCIONISTA);
        User naB = vinculo(b, p, RoleEnum.SOCIO);
        byte[] foto = FotoUsuarioIntegracaoTest.webp320();

        var req = multipart(HttpMethod.PUT, "/api/usuarios/me/foto")
                .file(new MockMultipartFile("arquivo", "foto.webp", "image/webp", foto));
        req.header("Authorization", "Bearer " + token(naA));
        assertEquals(200, mvc.perform(req).andReturn().getResponse().getStatus());

        MockHttpServletResponse naOutra = com(HttpMethod.GET, "/api/usuarios/me/foto", token(naB), null);
        assertEquals(200, naOutra.getStatus());
        assertTrue(naOutra.getContentAsByteArray().length > 0);
        assertNotNull(userRepository.findById(naB.getId()).orElseThrow().getFotoAtualizadaEm(), "a versão da foto vale nos dois vínculos");
        assertNotNull(recarregar(p).getFotoAtualizadaEm());

        assertEquals(204, com(HttpMethod.DELETE, "/api/usuarios/me/foto", token(naB), null).getStatus());
        assertEquals(404, com(HttpMethod.GET, "/api/usuarios/me/foto", token(naA), null).getStatus());
    }
}
