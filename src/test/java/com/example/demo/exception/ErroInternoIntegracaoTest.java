package com.example.demo.exception;

import com.example.demo.email.EmailService;
import com.example.demo.enums.RoleEnum;
import com.example.demo.enums.TipoTokenAuthEnum;
import com.example.demo.googlecalendar.GoogleApiException;
import com.example.demo.model.Clinica;
import com.example.demo.model.User;
import com.example.demo.repository.ClinicaRepository;
import com.example.demo.repository.UserRepository;
import com.example.demo.service.AuthTokenService;
import com.example.demo.service.PacienteService;
import com.example.demo.service.TokenService;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIf;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.MockMvc;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.request;

/**
 * Erro inesperado vira 500 com mensagem genérica e o detalhe vai só para o log; erro de quem chamou continua 400,
 * também sem detalhe técnico. Banco temporário próprio (derrubado ao final); ignorado sem Mongo local.
 */
@SpringBootTest(properties = "spring.mongodb.uri=mongodb://localhost:27017/tmp_teste_erro_interno")
@AutoConfigureMockMvc
@EnabledIf("mongoLocalDisponivel")
@ExtendWith(OutputCaptureExtension.class)
class ErroInternoIntegracaoTest {

    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final String INTERNO = "Erro interno. Tente novamente.";
    private static final String DADOS = "Dados inválidos. Confira os campos e tente novamente.";
    private static final String SENHA_LONGA = "é".repeat(40);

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
    @Autowired TokenService tokenService;
    @Autowired AuthTokenService authTokenService;
    @MockitoSpyBean PacienteService pacienteService;
    @MockitoBean EmailService emailService;

    private User dono;
    private String token;

    @AfterAll
    static void derrubarBanco(@Autowired MongoTemplate mongo) {
        mongo.getDb().drop();
    }

    @BeforeEach
    void preparar() {
        String clinica = clinicaRepository.save(Clinica.builder().codigo("c-" + UUID.randomUUID()).nome("C").ativo(true).build()).getId();
        dono = userRepository.save(User.builder().name("Dono").email(UUID.randomUUID() + "@teste.com").password("x")
                .clinicaId(clinica).role(RoleEnum.PROPRIETARIO).ativo(true).build());
        token = tokenService.generateToken(dono, "c", "C");
    }

    private MockHttpServletResponse chamar(HttpMethod metodo, String url, String corpo, boolean autenticado) throws Exception {
        var req = request(metodo, url).contentType(MediaType.APPLICATION_JSON);
        if (corpo != null) {
            req.content(corpo);
        }
        if (autenticado) {
            req.header("Authorization", "Bearer " + token);
        }
        MockHttpServletResponse r = mvc.perform(req).andReturn().getResponse();
        r.setCharacterEncoding("UTF-8");
        return r;
    }

    private static JsonNode erro(int status, Object mensagem, MockHttpServletResponse r, String... proibidos) throws Exception {
        String corpo = r.getContentAsString();
        assertEquals(status, r.getStatus(), corpo);
        JsonNode json = JSON.readTree(corpo);
        if (mensagem instanceof String texto) {
            assertEquals(texto, json.get("mensagem").asString(), corpo);
        }
        for (String p : List.of("Exception", "java.", "tools.jackson", "com.example", "localhost:27017")) {
            assertFalse(corpo.contains(p), p + " em " + corpo);
        }
        for (String p : proibidos) {
            assertFalse(corpo.contains(p), p + " em " + corpo);
        }
        return json;
    }

    // ───────────── erro inesperado: 500 genérico, detalhe no log ─────────────

    @Test
    void erroInesperado_500GenericoEDetalheNoLog(CapturedOutput log) throws Exception {
        doThrow(new IllegalStateException("Timeout em cluster0.mongodb.net:27017 com senha=segredo"))
                .when(pacienteService).listar(any(), any(), any());

        JsonNode json = erro(500, INTERNO, chamar(HttpMethod.GET, "/api/pacientes", null, true), "cluster0", "segredo", "Timeout");

        assertEquals(500, json.get("status").asInt());
        assertEquals("/api/pacientes", json.get("path").asString());
        assertTrue(log.getOut().contains("Timeout em cluster0.mongodb.net:27017"), "o detalhe completo vai para o log");
        assertTrue(log.getOut().contains("GET /api/pacientes"));
    }

    @Test
    void falhaDoGoogleNumaRequisicao_TambemE500Generico() throws Exception {
        doThrow(new GoogleApiException(503, "backendError", "conexao 6b0f... token xyz"))
                .when(pacienteService).listar(any(), any(), any());
        erro(500, INTERNO, chamar(HttpMethod.GET, "/api/pacientes", null, true), "backendError", "xyz");
    }

    // ───────────── erro de quem chamou: continua 400, sem detalhe técnico ─────────────

    @Test
    void jsonQuebradoOuTipoErradoNoCorpo_400Generico() throws Exception {
        erro(400, DADOS, chamar(HttpMethod.POST, "/api/pacientes", "{\"nomeCompleto\": ", true));
        erro(400, DADOS, chamar(HttpMethod.POST, "/api/dentistas",
                "{\"nomeCompleto\":\"Ana\",\"cro\":\"CRO-SP 1\",\"sexo\":\"QUALQUER\"}", true), "QUALQUER", "SexoEnum");
        erro(400, DADOS, chamar(HttpMethod.POST, "/api/agendamentos",
                "{\"pacienteId\":\"x\",\"dentistaId\":\"y\",\"dataHoraInicio\":\"amanha\"}", true), "amanha");
    }

    @Test
    void parametroDeTipoErradoNaUrl_400Generico() throws Exception {
        erro(400, DADOS, chamar(HttpMethod.GET, "/api/dentistas?situacao=TODOS", null, true), "SituacaoCadastroEnum");
        erro(400, DADOS, chamar(HttpMethod.GET, "/api/funcionarios?situacao=x", null, true));
    }

    @Test
    void regrasDeNegocioEValidacao_NaoMudam() throws Exception {
        erro(404, "Dentista não encontrado.", chamar(HttpMethod.GET, "/api/dentistas/000000000000000000000000", null, true));
        JsonNode campos = erro(400, null, chamar(HttpMethod.POST, "/api/dentistas", "{}", true));
        assertTrue(campos.get("mensagem").has("nomeCompleto"));
        User recepcao = userRepository.save(User.builder().name("R").email(UUID.randomUUID() + "@teste.com").password("x")
                .clinicaId(dono.getClinicaId()).role(RoleEnum.RECEPCIONISTA).ativo(true).build());
        token = tokenService.generateToken(recepcao, "c", "C");
        erro(403, "Sem permissão para gerenciar usuários.", chamar(HttpMethod.GET, "/api/usuarios", null, true));
        erro(403, "Sem permissão para acessar este recurso.", chamar(HttpMethod.GET, "/api/estoque", null, true));
    }

    @Test
    void rotaInexistenteEMetodoErrado_NaoViram500() throws Exception {
        assertEquals(404, chamar(HttpMethod.GET, "/api/nao-existe", null, true).getStatus());
        assertEquals(405, chamar(HttpMethod.PATCH, "/api/pacientes", "{}", true).getStatus());
        assertEquals(415, mvc.perform(request(HttpMethod.POST, "/api/pacientes").contentType(MediaType.TEXT_PLAIN).content("x")
                .header("Authorization", "Bearer " + token)).andReturn().getResponse().getStatus());
    }

    // ───────────── senha que o BCrypt recusa (mais de 72 bytes): erro do campo, não 500 ─────────────

    @Test
    void senhaLongaDemaisEmBytes_ErroNoCampoEmTodosOsLugares() throws Exception {
        String esperado = "Senha muito longa. Use até 72 caracteres (acentos e símbolos ocupam mais espaço).";

        JsonNode r = erro(400, null, chamar(HttpMethod.POST, "/auth/register-clinica", JSON.writeValueAsString(Map.of(
                "clinicaCodigo", "nova-" + UUID.randomUUID().toString().substring(0, 6), "clinicaNome", "N",
                "adminNome", "N", "adminEmail", UUID.randomUUID() + "@teste.com", "adminPassword", SENHA_LONGA)), false));
        assertEquals(esperado, r.get("mensagem").get("adminPassword").asString());

        User alvo = userRepository.save(User.builder().name("A").email(UUID.randomUUID() + "@teste.com").password("x")
                .clinicaId(dono.getClinicaId()).role(RoleEnum.DENTISTA).ativo(true).build());
        r = erro(400, null, chamar(HttpMethod.PUT, "/api/usuarios/" + alvo.getId(), JSON.writeValueAsString(Map.of(
                "name", "A", "email", alvo.getEmail(), "role", "DENTISTA", "novaSenha", SENHA_LONGA)), true));
        assertEquals("A senha só pode ser alterada pelo próprio usuário, em Meu perfil ou em Esqueci minha senha.",
                r.get("mensagem").get("novaSenha").asString(), "o painel não troca mais a senha de ninguém");
        assertEquals("x", userRepository.findById(alvo.getId()).orElseThrow().getPassword());

        String link = authTokenService.emitir(alvo.getId(), dono.getClinicaId(), TipoTokenAuthEnum.RESET_SENHA, Duration.ofMinutes(5), "ip").token();
        r = erro(400, null, chamar(HttpMethod.POST, "/auth/redefinir-senha",
                JSON.writeValueAsString(Map.of("token", link, "novaSenha", SENHA_LONGA)), false));
        assertEquals(esperado, r.get("mensagem").get("novaSenha").asString());
        assertEquals(200, chamar(HttpMethod.POST, "/auth/redefinir-senha",
                JSON.writeValueAsString(Map.of("token", link, "novaSenha", "senhaBoa1")), false).getStatus(), "o link não foi queimado");
    }
}
