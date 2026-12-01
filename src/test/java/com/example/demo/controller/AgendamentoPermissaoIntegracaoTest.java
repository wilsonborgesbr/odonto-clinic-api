package com.example.demo.controller;

import com.example.demo.enums.PermissaoEnum;
import com.example.demo.enums.RoleEnum;
import com.example.demo.enums.StatusAgendamentoEnum;
import com.example.demo.model.Agendamento;
import com.example.demo.model.Dentista;
import com.example.demo.model.User;
import com.example.demo.repository.UserRepository;
import com.example.demo.service.TokenService;
import org.bson.Document;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIf;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.data.mongodb.core.MongoTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.LocalDateTime;
import java.util.EnumSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Permissão AGENDAMENTOS em /api/agendamentos, com servidor HTTP real (o 403 de sessão inválida passa por /error).
 * Usa um banco temporário próprio (derrubado ao final); é ignorado quando não há Mongo local.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = "spring.mongodb.uri=mongodb://localhost:27017/tmp_teste_agendamento_permissao")
@EnabledIf("mongoLocalDisponivel")
class AgendamentoPermissaoIntegracaoTest {

    private static final String CLINICA = "clinica-a";
    private static final String ORIGEM = "https://app.bokka.com.br";
    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final HttpClient HTTP = HttpClient.newHttpClient();
    private static final Set<RoleEnum> COM_AGENDA = EnumSet.of(RoleEnum.PROPRIETARIO, RoleEnum.SOCIO, RoleEnum.ADMINISTRADOR,
            RoleEnum.DENTISTA, RoleEnum.RECEPCIONISTA, RoleEnum.AUXILIAR_CLINICO);
    private static final LocalDateTime INICIO = LocalDateTime.of(2030, 3, 12, 10, 0);

    static boolean mongoLocalDisponivel() {
        try (java.net.Socket socket = new java.net.Socket()) {
            socket.connect(new java.net.InetSocketAddress("localhost", 27017), 500);
            return true;
        } catch (java.io.IOException e) {
            return false;
        }
    }

    @Autowired MongoTemplate mongo;
    @Autowired TokenService tokenService;
    @Autowired UserRepository userRepository;
    @Value("${local.server.port}") int porta;

    private String pacienteId;
    private String dentistaId;

    @AfterAll
    static void derrubarBanco(@Autowired MongoTemplate mongo) {
        mongo.getDb().drop();
    }

    @BeforeEach
    void preparar() {
        mongo.getDb().drop();
        mongo.save(com.example.demo.model.Clinica.builder().id(CLINICA).codigo(CLINICA).nome("Clínica A").ativo(true).build());
        Document paciente = new Document("clinicaId", CLINICA).append("nomeCompleto", "P").append("ativo", true);
        mongo.getCollection("pacientes").insertOne(paciente);
        pacienteId = paciente.getObjectId("_id").toHexString();
        Dentista dentista = new Dentista();
        dentista.setClinicaId(CLINICA);
        dentista.setNomeCompleto("Dr. Um");
        dentista.setAtivo(true);
        dentistaId = mongo.save(dentista).getId();
    }

    private User usuario(RoleEnum role, Set<PermissaoEnum> permissoes) {
        return userRepository.save(User.builder().name("U").email(UUID.randomUUID() + "@teste.com").password("x")
                .clinicaId(CLINICA).role(role).permissoes(permissoes).ativo(true).build());
    }

    private String token(User user) {
        return tokenService.generateToken(user, "clinica-a", "Clínica A");
    }

    private String token(RoleEnum role) {
        return token(usuario(role, null));
    }

    private String agendar() {
        Agendamento a = new Agendamento();
        a.setClinicaId(CLINICA);
        a.setPacienteId(pacienteId);
        a.setDentistaId(dentistaId);
        a.setDataHoraInicio(INICIO);
        a.setDataHoraFim(INICIO.plusMinutes(30));
        a.setStatus(StatusAgendamentoEnum.AGENDADO);
        return mongo.save(a).getId();
    }

    private String corpo(LocalDateTime inicio, String status) {
        return "{\"pacienteId\":\"" + pacienteId + "\",\"dentistaId\":\"" + dentistaId + "\",\"dataHoraInicio\":\"" + inicio
                + "\",\"dataHoraFim\":\"" + inicio.plusMinutes(30) + "\",\"status\":\"" + status + "\"}";
    }

    private HttpResponse<String> chamar(String metodo, String url, String token, String corpo) throws Exception {
        HttpRequest.Builder req = HttpRequest.newBuilder(URI.create("http://localhost:" + porta + url))
                .header("Origin", ORIGEM)
                .method(metodo, corpo == null ? HttpRequest.BodyPublishers.noBody() : HttpRequest.BodyPublishers.ofString(corpo));
        if (token != null) {
            req.header("Authorization", "Bearer " + token);
        }
        if (corpo != null) {
            req.header("Content-Type", "application/json");
        }
        return HTTP.send(req.build(), HttpResponse.BodyHandlers.ofString());
    }

    private int ler(String url, String token) throws Exception {
        return chamar("GET", url, token, null).statusCode();
    }

    private List<String> leituras(String id) {
        return List.of("/api/agendamentos", "/api/agendamentos/" + id, "/api/agendamentos/paciente/" + pacienteId,
                "/api/agendamentos/dentista/" + dentistaId, "/api/agendamentos/status/EM_ATENDIMENTO");
    }

    @Test
    void perfisComAgendaPorPadrao() {
        for (RoleEnum role : RoleEnum.values()) {
            assertEquals(COM_AGENDA.contains(role), role.permissoesPadrao().contains(PermissaoEnum.AGENDAMENTOS), role.name());
        }
    }

    @Test
    void perfisComAgenda_LeemCriamEditamEExcluem() throws Exception {
        int dia = 0;
        for (RoleEnum role : COM_AGENDA) {
            String token = token(role);
            LocalDateTime inicio = INICIO.plusDays(dia++);
            HttpResponse<String> criado = chamar("POST", "/api/agendamentos", token, corpo(inicio, "AGENDADO"));
            assertEquals(201, criado.statusCode(), role + " " + criado.body());
            String id = JSON.readTree(criado.body()).get("id").asString();
            for (String url : leituras(id)) {
                assertEquals(200, ler(url, token), role + " " + url);
            }
            assertEquals(200, chamar("PUT", "/api/agendamentos/" + id, token, corpo(inicio, "EM_ATENDIMENTO")).statusCode(), role.name());
            assertEquals(204, chamar("DELETE", "/api/agendamentos/" + id, token, null).statusCode(), role.name());
        }
    }

    @Test
    void perfisSemAgenda_403EmTudoENadaMuda() throws Exception {
        String id = agendar();
        for (RoleEnum role : EnumSet.complementOf(EnumSet.copyOf(COM_AGENDA))) {
            String token = token(role);
            for (String url : leituras(id)) {
                assertEquals(403, ler(url, token), role + " " + url);
            }
            assertEquals(403, chamar("POST", "/api/agendamentos", token, corpo(INICIO.plusDays(1), "AGENDADO")).statusCode(), role.name());
            assertEquals(403, chamar("PUT", "/api/agendamentos/" + id, token, corpo(INICIO, "CANCELADO")).statusCode(), role.name());
            assertEquals(403, chamar("DELETE", "/api/agendamentos/" + id, token, null).statusCode(), role.name());
        }
        assertEquals(1, mongo.getCollection("agendamentos").countDocuments());
        assertEquals(StatusAgendamentoEnum.AGENDADO, mongo.findById(id, Agendamento.class).getStatus());
    }

    @Test
    void permissaoPersonalizadaPrevaleceSobreOCargo() throws Exception {
        assertEquals(403, ler("/api/agendamentos", token(usuario(RoleEnum.RECEPCIONISTA, EnumSet.of(PermissaoEnum.PACIENTES)))));
        assertEquals(200, ler("/api/agendamentos", token(usuario(RoleEnum.FINANCEIRO, EnumSet.of(PermissaoEnum.AGENDAMENTOS)))));
    }

    @Test
    void permissaoRetiradaValeNaHora_MesmoComTokenAntigo() throws Exception {
        User user = usuario(RoleEnum.RECEPCIONISTA, null);
        String token = token(user);
        assertEquals(200, ler("/api/agendamentos", token));

        user.setPermissoes(EnumSet.of(PermissaoEnum.PACIENTES));
        userRepository.save(user);

        assertEquals(403, ler("/api/agendamentos", token));
    }

    @Test
    void semPermissao_RespostaPadraoDaApiComCorsEAntesDeValidarOCorpo() throws Exception {
        HttpResponse<String> r = chamar("POST", "/api/agendamentos", token(RoleEnum.ESTOQUISTA), "{}");

        assertEquals(403, r.statusCode());
        assertEquals(ORIGEM, r.headers().firstValue("Access-Control-Allow-Origin").orElse(null));
        JsonNode erro = JSON.readTree(r.body());
        assertEquals(403, erro.get("status").asInt());
        assertEquals("Sem permissão para acessar este recurso.", erro.get("mensagem").asString());
        assertEquals("/api/agendamentos", erro.get("path").asString());
    }

    @Test
    void sessaoInvalida_403SemOCampoMensagem() throws Exception {
        for (String token : new String[]{null, "lixo"}) {
            HttpResponse<String> r = chamar("GET", "/api/agendamentos", token, null);
            assertEquals(403, r.statusCode());
            assertFalse(r.body().contains("mensagem"), r.body());
        }
    }

    @Test
    void preflightContinuaLiberado() throws Exception {
        HttpRequest req = HttpRequest.newBuilder(URI.create("http://localhost:" + porta + "/api/agendamentos"))
                .header("Origin", ORIGEM).header("Access-Control-Request-Method", "POST")
                .header("Access-Control-Request-Headers", "authorization,content-type")
                .method("OPTIONS", HttpRequest.BodyPublishers.noBody()).build();
        assertEquals(200, HTTP.send(req, HttpResponse.BodyHandlers.ofString()).statusCode());
    }

    @Test
    void demaisEndpointsNaoMudam() throws Exception {
        for (RoleEnum role : List.of(RoleEnum.FINANCEIRO, RoleEnum.ESTOQUISTA)) {
            String token = token(role);
            assertEquals(200, ler("/api/usuarios/me", token), role.name());
        }
        assertEquals(200, ler("/api/pacientes", token(RoleEnum.RECEPCIONISTA)));
    }
}
