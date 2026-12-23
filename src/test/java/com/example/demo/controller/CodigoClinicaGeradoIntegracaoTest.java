package com.example.demo.controller;

import com.example.demo.email.EmailService;
import com.example.demo.model.Clinica;
import com.example.demo.model.Conta;
import com.example.demo.model.User;
import com.example.demo.repository.ClinicaRepository;
import com.example.demo.service.RateLimitService;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIf;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.index.MongoPersistentEntityIndexResolver;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.MockMvc;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.reset;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

/**
 * Cadastro sem o campo de código: o sistema gera a partir do nome, sem repetir, inclusive na corrida (índice único).
 * Código informado (clientes antigos) segue como antes. Banco temporário próprio; ignorado sem Mongo local.
 */
@SpringBootTest(properties = "spring.mongodb.uri=mongodb://localhost:27017/tmp_teste_codigo_gerado")
@AutoConfigureMockMvc
@EnabledIf("mongoLocalDisponivel")
class CodigoClinicaGeradoIntegracaoTest {

    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final String SENHA = "Cadastro#2026";
    /** Mensagem neutra: o código da clínica não aparece para o usuário. */
    private static final String EM_USO = "Não foi possível concluir o cadastro com estes dados. Atualize a página e tente novamente.";

    static boolean mongoLocalDisponivel() {
        return MesmaPessoaEmOutraClinicaIntegracaoTest.mongoLocalDisponivel();
    }

    @Autowired MockMvc mvc;
    @Autowired MongoTemplate mongo;
    @Autowired RateLimitService rateLimitService;
    @MockitoSpyBean ClinicaRepository clinicaRepository;
    @MockitoBean EmailService emailService;

    @AfterAll
    static void derrubarBanco(@Autowired MongoTemplate mongo) {
        mongo.getDb().drop();
    }

    @BeforeEach
    void limpar() {
        reset(clinicaRepository);
        for (Class<?> tipo : new Class<?>[]{Clinica.class, User.class, Conta.class}) {
            mongo.remove(new Query(), tipo);
        }
        var resolver = new MongoPersistentEntityIndexResolver(mongo.getConverter().getMappingContext());
        resolver.resolveIndexFor(Clinica.class).forEach(i -> mongo.indexOps(Clinica.class).createIndex(i));
    }

    private MockHttpServletResponse registrar(String nome, String codigo) throws Exception {
        rateLimitService.esquecer("cadastro:ip:127.0.0.1");
        String email = "dono-" + UUID.randomUUID().toString().substring(0, 8) + "@teste.com";
        Map<String, Object> corpo = new HashMap<>(Map.of("clinicaNome", nome, "adminNome", "Dra. Ana",
                "adminEmail", email, "adminPassword", SENHA));
        if (codigo != null) {
            corpo.put("clinicaCodigo", codigo);
        }
        MockHttpServletResponse r = mvc.perform(post("/auth/register-clinica").contentType(MediaType.APPLICATION_JSON)
                .content(JSON.writeValueAsString(corpo))).andReturn().getResponse();
        r.setCharacterEncoding("UTF-8");
        return r;
    }

    private String codigoCriado(MockHttpServletResponse r) throws Exception {
        assertEquals(201, r.getStatus(), r.getContentAsString());
        String token = JSON.readTree(r.getContentAsString()).get("token").asString();
        var jwt = com.auth0.jwt.JWT.decode(token);
        assertTrue(jwt.getClaim("clinicaCodigo").isMissing(), "o código fica só no backend");
        assertFalse(r.getContentAsString().contains("clinicaCodigo"));
        return mongo.findById(jwt.getClaim("clinicaId").asString(), Clinica.class).getCodigo();
    }

    private JsonNode erro(MockHttpServletResponse r) throws Exception {
        assertEquals(400, r.getStatus(), r.getContentAsString());
        return JSON.readTree(r.getContentAsString()).get("mensagem");
    }

    @Test
    void semCodigo_GeraPeloNomeComAcentoESimbolos() throws Exception {
        assertEquals("clinica-sorriso-cia", codigoCriado(registrar("Clínica Sorriso & Cia.", null)));
        assertEquals("consultorio-dr-joao", codigoCriado(registrar("Consultório Dr. João", "")), "campo vazio conta como ausente");
        assertEquals("consultorio-dr-joao-2", codigoCriado(registrar("Consultório Dr. João 2", "   ")));
    }

    @Test
    void semCodigo_NomeCurtoChegaAoMinimo() throws Exception {
        assertTrue(codigoCriado(registrar("Oi", null)).matches("oi-[a-z0-9]{4}"));
    }

    @Test
    void semCodigo_ColisaoGanhaSufixoCurto() throws Exception {
        String primeiro = codigoCriado(registrar("Sorriso", null));
        String segundo = codigoCriado(registrar("Sorriso", null));
        String terceiro = codigoCriado(registrar("SORRISO!", null));
        assertEquals("sorriso", primeiro);
        assertTrue(segundo.matches("sorriso-[a-z0-9]{4}"), segundo);
        assertTrue(terceiro.matches("sorriso-[a-z0-9]{4}"), terceiro);
        assertNotEquals(segundo, terceiro);
    }

    @Test
    void semCodigo_CorridaPeloIndiceUnicoTentaDeNovo() throws Exception {
        codigoCriado(registrar("Bem Estar", null));
        // Simula a corrida: a checagem prévia não vê o código, só o índice único recusa
        doReturn(false).when(clinicaRepository).existsByCodigo(anyString());
        String segundo = codigoCriado(registrar("Bem Estar", null));
        assertTrue(segundo.matches("bem-estar-[a-z0-9]{4}"), segundo);
        assertEquals(2, mongo.count(new Query(), Clinica.class));
        assertEquals(2, mongo.count(new Query(), Conta.class), "nenhuma conta sobrando nem faltando");
    }

    @Test
    void codigoInformado_MantemOComportamentoDeAntes() throws Exception {
        assertEquals("meu-consultorio", codigoCriado(registrar("Outro Nome Qualquer", "meu-consultorio")));
        assertEquals(EM_USO, erro(registrar("Outro", "meu-consultorio")).get("clinicaCodigo").asString());
        assertTrue(erro(registrar("Outro", "AB")).has("clinicaCodigo"));
        assertTrue(erro(registrar("Outro", "Com Espaço")).has("clinicaCodigo"));
        assertEquals(1, mongo.count(new Query(), Clinica.class));
    }

    @Test
    void codigoInformadoNaCorrida_Recusa400SemContaSobrando() throws Exception {
        codigoCriado(registrar("Primeira", "codigo-disputado"));
        doReturn(false).when(clinicaRepository).existsByCodigo(anyString());
        assertEquals(EM_USO, erro(registrar("Segunda", "codigo-disputado")).get("clinicaCodigo").asString());
        assertEquals(1, mongo.count(new Query(), Conta.class));
    }
}
