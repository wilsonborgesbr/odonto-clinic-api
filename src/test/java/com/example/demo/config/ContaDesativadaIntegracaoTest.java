package com.example.demo.config;

import com.example.demo.enums.RoleEnum;
import com.example.demo.enums.StatusContaEnum;
import com.example.demo.model.Clinica;
import com.example.demo.model.User;
import com.example.demo.repository.ClinicaRepository;
import com.example.demo.repository.UserRepository;
import com.example.demo.service.TokenService;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIf;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.data.mongodb.core.MongoTemplate;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Conta desativada, bloqueada ou removida, ou clínica inativa: o acesso acaba na requisição seguinte, mesmo com token
 * válido. Servidor HTTP real.
 * Usa um banco temporário próprio (derrubado ao final); é ignorado quando não há Mongo local.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = "spring.mongodb.uri=mongodb://localhost:27017/tmp_teste_conta_desativada")
@EnabledIf("mongoLocalDisponivel")
class ContaDesativadaIntegracaoTest {

    private static final HttpClient HTTP = HttpClient.newHttpClient();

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
    @Autowired TokenService tokenService;
    @Value("${local.server.port}") int porta;

    private User user;
    private String token;

    @AfterAll
    static void derrubarBanco(@Autowired MongoTemplate mongo) {
        mongo.getDb().drop();
    }

    @BeforeEach
    void preparar() throws Exception {
        userRepository.deleteAll();
        clinicaRepository.deleteAll();
        salvarClinica("c1", true);
        user = userRepository.save(User.builder().name("U").email("u@teste.com").password("x").clinicaId("c1")
                .role(RoleEnum.PROPRIETARIO).ativo(true).build());
        token = tokenService.generateToken(user, "c1", "Clínica");
        assertEquals(200, me().statusCode());
    }

    private Clinica salvarClinica(String id, Boolean ativo) {
        return clinicaRepository.save(Clinica.builder().id(id).codigo("codigo-" + id).nome(id).ativo(ativo).build());
    }

    private User funcionario(RoleEnum role) {
        return userRepository.save(User.builder().name("F").email("f@teste.com").password("x").clinicaId("c1")
                .role(role).ativo(true).build());
    }

    private HttpResponse<String> chamar(String metodo, String url, String tokenUsado, String corpo) throws Exception {
        HttpRequest.Builder req = HttpRequest.newBuilder(URI.create("http://localhost:" + porta + url))
                .header("Authorization", "Bearer " + tokenUsado).header("Content-Type", "application/json")
                .method(metodo, corpo == null ? HttpRequest.BodyPublishers.noBody() : HttpRequest.BodyPublishers.ofString(corpo));
        return HTTP.send(req.build(), HttpResponse.BodyHandlers.ofString());
    }

    private HttpResponse<String> me() throws Exception {
        return enviar(HttpRequest.newBuilder(URI.create("http://localhost:" + porta + "/api/usuarios/me")).GET());
    }

    private HttpResponse<String> enviar(HttpRequest.Builder req) throws Exception {
        return HTTP.send(req.header("Authorization", "Bearer " + token).build(), HttpResponse.BodyHandlers.ofString());
    }

    private void negadoComoSessaoInvalida() throws Exception {
        negadoComoSessaoInvalida(me());
    }

    private void negadoComoSessaoInvalida(HttpResponse<String> r) {
        assertEquals(403, r.statusCode());
        assertFalse(r.body().contains("mensagem"), "sem 'mensagem' o frontend encerra a sessão: " + r.body());
    }

    @Test
    void desativada_PerdeOAcessoNaHoraEVoltaAoReativar() throws Exception {
        user.setAtivo(false);
        userRepository.save(user);
        negadoComoSessaoInvalida();

        user.setAtivo(true);
        userRepository.save(user);
        assertEquals(200, me().statusCode());
    }

    @Test
    void bloqueada_PerdeOAcessoNaHora() throws Exception {
        user.setStatusConta(StatusContaEnum.BLOQUEADO);
        userRepository.save(user);
        negadoComoSessaoInvalida();
    }

    @Test
    void semStatusConta_ContinuaValendoComoAtiva() throws Exception {
        user.setStatusConta(null);
        userRepository.save(user);
        assertEquals(200, me().statusCode());
    }

    @Test
    void clinicaDesativada_DerrubaTodosOsUsuariosDelaNaHoraEVoltaAoReativar() throws Exception {
        User outro = funcionario(RoleEnum.RECEPCIONISTA);
        String tokenDoOutro = tokenService.generateToken(outro, "c1", "Clínica");
        salvarClinica("c2", true);
        User deOutraClinica = userRepository.save(User.builder().name("X").email("u@teste.com").password("x").clinicaId("c2")
                .role(RoleEnum.PROPRIETARIO).ativo(true).build());
        String tokenDeOutraClinica = tokenService.generateToken(deOutraClinica, "c2", "Outra");

        salvarClinica("c1", false);
        negadoComoSessaoInvalida();
        negadoComoSessaoInvalida(chamar("GET", "/api/agendamentos", tokenDoOutro, null));
        assertEquals(200, chamar("GET", "/api/usuarios/me", tokenDeOutraClinica, null).statusCode(), "a outra clínica não é afetada");

        salvarClinica("c1", true);
        assertEquals(200, me().statusCode());
    }

    @Test
    void clinicaSemOCampoAtivoOuInexistente_NaoEntra() throws Exception {
        salvarClinica("c1", null);
        negadoComoSessaoInvalida();
        clinicaRepository.deleteAll();
        negadoComoSessaoInvalida();
    }

    @Test
    void removidoPelaTelaDeUsuarios_PerdeOAcessoNaRequisicaoSeguinte() throws Exception {
        User f = funcionario(RoleEnum.RECEPCIONISTA);
        String tokenDoFuncionario = tokenService.generateToken(f, "c1", "Clínica");
        assertEquals(200, chamar("GET", "/api/agendamentos", tokenDoFuncionario, null).statusCode());

        assertEquals(204, chamar("DELETE", "/api/usuarios/" + f.getId(), token, null).statusCode());
        negadoComoSessaoInvalida(chamar("GET", "/api/agendamentos", tokenDoFuncionario, null));
        negadoComoSessaoInvalida(chamar("GET", "/api/usuarios/me", tokenDoFuncionario, null));
    }

    @Test
    void cargoTrocadoPelaTelaDeUsuarios_ValeNaRequisicaoSeguinte() throws Exception {
        User f = funcionario(RoleEnum.RECEPCIONISTA);
        String tokenDoFuncionario = tokenService.generateToken(f, "c1", "Clínica");
        assertEquals(200, chamar("GET", "/api/agendamentos", tokenDoFuncionario, null).statusCode());

        HttpResponse<String> r = chamar("PUT", "/api/usuarios/" + f.getId(), token,
                "{\"name\":\"F\",\"email\":\"f@teste.com\",\"role\":\"ESTOQUISTA\"}");
        assertEquals(200, r.statusCode(), r.body());

        HttpResponse<String> agenda = chamar("GET", "/api/agendamentos", tokenDoFuncionario, null);
        assertEquals(403, agenda.statusCode());
        assertTrue(agenda.body().contains("Sem permissão para acessar este recurso."), "perde o módulo, não a sessão");
        assertEquals(200, chamar("GET", "/api/estoque", tokenDoFuncionario, null).statusCode());
    }

    @Test
    void excluidoDoBanco_PerdeOAcesso() throws Exception {
        userRepository.deleteAll();
        negadoComoSessaoInvalida();
    }

    @Test
    void emailReaproveitadoPorOutraConta_TokenAntigoNaoViraAcessoDela() throws Exception {
        userRepository.deleteAll();
        userRepository.save(User.builder().name("Nova dona").email("u@teste.com").password("x").clinicaId("c1")
                .role(RoleEnum.PROPRIETARIO).ativo(true).build());
        negadoComoSessaoInvalida();
    }

    @Test
    void rotaPublicaContinuaAbertaMesmoComTokenDeContaDesativada() throws Exception {
        user.setAtivo(false);
        userRepository.save(user);
        HttpResponse<String> r = enviar(HttpRequest.newBuilder(URI.create("http://localhost:" + porta + "/auth/login"))
                .header("Content-Type", "application/json").POST(HttpRequest.BodyPublishers.ofString("{}")));
        assertEquals(400, r.statusCode());
    }
}
