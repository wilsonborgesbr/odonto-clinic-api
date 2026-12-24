package com.example.demo.controller;

import com.example.demo.email.EmailService;
import com.example.demo.enums.TipoTokenAuthEnum;
import com.example.demo.model.Clinica;
import com.example.demo.model.Convenio;
import com.example.demo.model.Dentista;
import com.example.demo.model.Funcionario;
import com.example.demo.model.Paciente;
import com.example.demo.model.User;
import com.example.demo.repository.UserRepository;
import com.example.demo.service.AuthTokenService;
import com.example.demo.service.RateLimitService;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIf;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.data.domain.Sort;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.index.Index;
import org.springframework.data.mongodb.core.index.IndexInfo;
import org.springframework.data.mongodb.core.index.MongoPersistentEntityIndexResolver;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.request;

/**
 * Quem saiu de uma clínica abre a própria, com o mesmo e-mail, CPF e CRO: as clínicas são isoladas. Tudo pela API, com
 * os índices únicos declarados no código criados de verdade (o projeto não os cria sozinho).
 * Usa um banco temporário próprio (derrubado ao final); é ignorado sem Mongo local.
 */
@SpringBootTest(properties = "spring.mongodb.uri=mongodb://localhost:27017/tmp_teste_outra_clinica")
@AutoConfigureMockMvc
@EnabledIf("mongoLocalDisponivel")
class MesmaPessoaEmOutraClinicaIntegracaoTest {

    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final String EMAIL = "dra.ana@teste.com";
    private static final String CPF = "529.982.247-25";
    private static final String CRO = "CRO-SP 12345";

    static boolean mongoLocalDisponivel() {
        try (java.net.Socket socket = new java.net.Socket()) {
            socket.connect(new java.net.InetSocketAddress("localhost", 27017), 500);
            return true;
        } catch (java.io.IOException e) {
            return false;
        }
    }

    @Autowired MockMvc mvc;
    @Autowired MongoTemplate mongo;
    @Autowired UserRepository userRepository;
    @Autowired AuthTokenService authTokenService;
    @Autowired RateLimitService rateLimitService;
    @MockitoBean EmailService emailService;

    private String donoA;
    private String dentistaA;
    private User usuariaA;

    @AfterAll
    static void derrubarBanco(@Autowired MongoTemplate mongo) {
        mongo.getDb().drop();
    }

    private MockHttpServletResponse chamar(HttpMethod metodo, String url, String token, Object corpo) throws Exception {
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

    private JsonNode ok(int status, MockHttpServletResponse r) throws Exception {
        assertEquals(status, r.getStatus(), r.getContentAsString());
        return r.getContentAsString().isEmpty() ? null : JSON.readTree(r.getContentAsString());
    }

    private MockHttpServletResponse registrar(String codigo, String email, String senha) throws Exception {
        return chamar(HttpMethod.POST, "/auth/register-clinica", null, Map.of("clinicaCodigo", codigo, "clinicaNome", "Clínica " + codigo,
                "emailContato", email, "adminNome", "Dra. Ana", "adminEmail", email, "adminPassword", senha));
    }

    private static Map<String, Object> dadosDentista() {
        return new LinkedHashMap<>(Map.of("nomeCompleto", "Ana Souza", "cro", CRO, "cpf", CPF, "email", EMAIL, "sexo", "FEMININO"));
    }

    private static Map<String, Object> dadosFuncionario() {
        return new LinkedHashMap<>(Map.of("nomeCompleto", "Ana Souza", "cpf", CPF, "email", EMAIL, "sexo", "FEMININO", "cargo", "OUTRO"));
    }

    private static Map<String, Object> dadosPaciente() {
        return Map.of("nomeCompleto", "Ana Souza", "cpf", CPF, "sexo", "FEMININO", "tipoPaciente", "PARTICULAR",
                "dataNascimento", "1990-01-01", "telefoneCelular", "(11) 99999-8888");
    }

    private MockHttpServletResponse login(String codigo, String senha) throws Exception {
        Map<String, Object> m = new LinkedHashMap<>(Map.of("email", EMAIL, "password", senha));
        if (codigo != null) {
            m.put("clinicaCodigo", codigo);
        }
        return chamar(HttpMethod.POST, "/auth/login", null, m);
    }

    /** Clínica A, com a dentista cadastrada, convidada e com a conta ativada, tudo pela API. */
    @BeforeEach
    void dentistaTrabalhaNaClinicaA() throws Exception {
        mongo.getDb().drop();
        var resolver = new MongoPersistentEntityIndexResolver(mongo.getConverter().getMappingContext());
        for (Class<?> tipo : List.of(User.class, Clinica.class, Dentista.class, Funcionario.class, Paciente.class, Convenio.class)) {
            resolver.resolveIndexFor(tipo).forEach(i -> mongo.indexOps(tipo).createIndex(i));
        }
        new com.example.demo.config.ContaIndices(mongo).criar();
        assertTrue(unicos(User.class).contains("email_clinica_unique"));
        assertTrue(unicos(Dentista.class).containsAll(List.of("clinica_cpf_unique", "clinica_cro_unique")));
        for (String chave : List.of("login:email:" + EMAIL, "login:ip:127.0.0.1", "validar-codigo:email:" + EMAIL, "validar-codigo:ip:127.0.0.1",
                "cadastro:ip:127.0.0.1", "cadastro:email:" + EMAIL, "cadastro:email:dono.a@teste.com")) {
            rateLimitService.esquecer(chave);
        }

        donoA = ok(201, registrar("clinica-a", "dono.a@teste.com", "senhaDoDono1")).get("token").asString();
        dentistaA = ok(201, chamar(HttpMethod.POST, "/api/dentistas", donoA, dadosDentista())).get("id").asString();
        ok(201, chamar(HttpMethod.POST, "/api/funcionarios", donoA, dadosFuncionario()));
        ok(201, chamar(HttpMethod.POST, "/api/pacientes", donoA, dadosPaciente()));
        String usuarioId = ok(201, chamar(HttpMethod.POST, "/api/usuarios", donoA,
                Map.of("name", "Dra. Ana", "email", EMAIL, "role", "DENTISTA", "dentistaId", dentistaA))).get("id").asString();
        usuariaA = userRepository.findById(usuarioId).orElseThrow();
        String convite = authTokenService.emitir(usuarioId, usuariaA.getClinicaId(), TipoTokenAuthEnum.ATIVACAO_CONTA,
                Duration.ofHours(1), "ip").token();
        ok(200, chamar(HttpMethod.POST, "/auth/ativar-conta", null, Map.of("token", convite, "novaSenha", "senhaNaA1")));
        ok(200, login("clinica-a", "senhaNaA1"));
    }

    private List<String> unicos(Class<?> tipo) {
        return mongo.indexOps(tipo).getIndexInfo().stream().filter(IndexInfo::isUnique).map(IndexInfo::getName).toList();
    }

    private com.example.demo.model.Conta conta() {
        return mongo.findOne(org.springframework.data.mongodb.core.query.Query.query(
                org.springframework.data.mongodb.core.query.Criteria.where("email").is(EMAIL)), com.example.demo.model.Conta.class);
    }

    /** Conta única (docs/contrato-conta-unica.md): a mesma pessoa abre a própria clínica com a conta que já tem. */
    @ParameterizedTest
    @ValueSource(strings = {"cadastro inativado", "usuário inativado", "ainda ativa na clínica A"})
    void abreAPropriaClinicaComAMesmaConta(String situacao) throws Exception {
        switch (situacao) {
            case "cadastro inativado" -> ok(204, chamar(HttpMethod.DELETE, "/api/dentistas/" + dentistaA, donoA, null));
            case "usuário inativado" -> ok(204, chamar(HttpMethod.DELETE, "/api/usuarios/" + usuariaA.getId(), donoA, null));
            default -> { }
        }
        boolean aindaNaA = situacao.startsWith("ainda");
        if (!aindaNaA) {
            MockHttpServletResponse semAcesso = login(null, "senhaNaA1");
            assertEquals(403, semAcesso.getStatus(), "senha certa, sem vínculo ativo");
            assertEquals("Você não tem acesso ativo a nenhuma clínica.", JSON.readTree(semAcesso.getContentAsString()).get("mensagem").asString());
            assertNotNull(conta().getSemVinculoAtivoDesde());
            assertEquals(401, login(null, "senhaErrada1").getStatus(), "senha errada continua genérica");
        }

        JsonNode registro = ok(201, registrar("clinica-b", EMAIL, "senhaNaA1"));
        String donaB = registro.get("token").asString();
        JsonNode eu = ok(200, chamar(HttpMethod.GET, "/api/usuarios/me", donaB, null));
        assertEquals("PROPRIETARIO", eu.get("role").asString());
        assertEquals(EMAIL, eu.get("email").asString());
        assertNotEquals(usuariaA.getId(), eu.get("id").asString());
        User donaBNoBanco = userRepository.findById(eu.get("id").asString()).orElseThrow();
        assertEquals(conta().getId(), donaBNoBanco.getContaId(), "a senha da conta prova a posse: já nasce vinculada");
        assertNull(conta().getSemVinculoAtivoDesde());

        // Cadastra a si mesma como dentista e funcionária, com o mesmo CPF, CRO e e-mail.
        ok(201, chamar(HttpMethod.POST, "/api/dentistas", donaB, dadosDentista()));
        ok(201, chamar(HttpMethod.POST, "/api/funcionarios", donaB, dadosFuncionario()));
        ok(201, chamar(HttpMethod.POST, "/api/pacientes", donaB, dadosPaciente()));

        // Uma senha só; o código da clínica é ignorado. Ativa nas duas: escolhe; só na B: entra direto.
        JsonNode semCodigo = ok(200, login(null, "senhaNaA1"));
        JsonNode comCodigoDaA = ok(200, login("clinica-a", "senhaNaA1"));
        if (aindaNaA) {
            assertEquals("SELECAO_CLINICA", semCodigo.get("status").asString());
            assertEquals(2, semCodigo.get("clinicas").size());
            assertEquals("SELECAO_CLINICA", comCodigoDaA.get("status").asString());
        } else {
            assertTrue(semCodigo.hasNonNull("token"), "entra direto na B: " + semCodigo);
            assertTrue(comCodigoDaA.hasNonNull("token"));
        }

        // Isolamento: B não enxerga A.
        assertEquals(404, chamar(HttpMethod.GET, "/api/dentistas/" + dentistaA, donaB, null).getStatus());
        assertEquals(1, ok(200, chamar(HttpMethod.GET, "/api/usuarios", donaB, null)).size());
        assertEquals(404, chamar(HttpMethod.PATCH, "/api/usuarios/" + usuariaA.getId() + "/reativar", donaB, null).getStatus());
    }

    /**
     * Senha diferente da conta: nada é criado (nem clínica, nem vínculo), a resposta não traz token e as tentativas contam
     * no limite do login. Com a senha da conta, a clínica nasce vinculada.
     */
    @Test
    void cadastroComEmailDeContaExistente_SoComASenhaDaConta() throws Exception {
        long clinicasAntes = mongo.count(new org.springframework.data.mongodb.core.query.Query(), Clinica.class);
        long vinculosAntes = userRepository.findByEmail(EMAIL).size();

        MockHttpServletResponse errada = registrar("clinica-b", EMAIL, "senhaNaB1");
        assertEquals(400, errada.getStatus(), errada.getContentAsString());
        assertEquals("Este e-mail já tem conta no Bokka. Informe a senha da sua conta ou use Esqueci minha senha.",
                JSON.readTree(errada.getContentAsString()).get("mensagem").get("adminPassword").asString());
        assertFalse(errada.getContentAsString().contains("token"));
        assertEquals(clinicasAntes, mongo.count(new org.springframework.data.mongodb.core.query.Query(), Clinica.class), "nenhuma clínica órfã");
        assertEquals(vinculosAntes, userRepository.findByEmail(EMAIL).size(), "nenhum vínculo órfão");

        // O limite do cadastro (3 por e-mail) é liberado a cada volta para provar que vale o do login (10 erros por e-mail)
        for (int i = 1; i < 10; i++) {
            rateLimitService.esquecer("cadastro:email:" + EMAIL);
            rateLimitService.esquecer("cadastro:ip:127.0.0.1");
            assertEquals(400, registrar("clinica-b", EMAIL, "chute" + i + "Errado").getStatus());
        }
        rateLimitService.esquecer("cadastro:email:" + EMAIL);
        rateLimitService.esquecer("cadastro:ip:127.0.0.1");
        assertEquals(429, registrar("clinica-b", EMAIL, "senhaNaA1").getStatus(), "mesmo limite de tentativas do login");
        assertEquals(429, login(null, "senhaNaA1").getStatus(), "o limite é o mesmo do login");

        for (String chave : List.of("login:email:" + EMAIL, "login:ip:127.0.0.1", "cadastro:ip:127.0.0.1", "cadastro:email:" + EMAIL)) {
            rateLimitService.esquecer(chave);
        }
        String sessaoB = ok(201, registrar("clinica-b", EMAIL, "senhaNaA1")).get("token").asString();
        assertEquals(conta().getId(), com.auth0.jwt.JWT.decode(sessaoB).getClaim("contaId").asString());
        assertEquals("SELECAO_CLINICA", ok(200, login(null, "senhaNaA1")).get("status").asString());
    }

    @Test
    void mesmaSenhaNasDuas_SemCodigoSoOfereceAClinicaOndeAindaEntra() throws Exception {
        ok(201, registrar("clinica-b", EMAIL, "senhaNaA1"));
        assertEquals("SELECAO_CLINICA", ok(200, login(null, "senhaNaA1")).get("status").asString(), "ativa nas duas: escolhe");

        ok(204, chamar(HttpMethod.DELETE, "/api/dentistas/" + dentistaA, donoA, null));
        assertTrue(ok(200, login(null, "senhaNaA1")).hasNonNull("token"), "só a B");
    }

    @Test
    void recuperacaoDeSenha_ValeParaTodasAsClinicasDaConta() throws Exception {
        ok(201, registrar("clinica-b", EMAIL, "senhaNaA1"));
        String sessaoA = ok(200, login(null, "senhaNaA1")).get("ticket").asString();
        assertNotNull(sessaoA);
        com.example.demo.model.Conta antes = conta();
        String codigo = authTokenService.emitirComCodigo("conta:" + antes.getId(), null, TipoTokenAuthEnum.RESET_SENHA,
                Duration.ofMinutes(5), Duration.ofMinutes(5), "ip").codigo();

        JsonNode v = ok(200, chamar(HttpMethod.POST, "/auth/validar-codigo-recuperacao", null, Map.of("email", EMAIL, "codigo", codigo)));
        String ticket = v.properties().stream().map(Map.Entry::getValue).filter(JsonNode::isString)
                .map(JsonNode::asString).filter(t -> t.length() > 40).findFirst().orElseThrow();
        ok(200, chamar(HttpMethod.POST, "/auth/redefinir-senha", null, Map.of("token", ticket, "novaSenha", "novaDaConta1")));

        assertEquals(antes.versaoSessaoEfetiva() + 1, conta().versaoSessaoEfetiva(), "encerra as sessões de todas as clínicas");
        assertEquals(401, login(null, "senhaNaA1").getStatus());
        assertEquals("SELECAO_CLINICA", ok(200, login(null, "novaDaConta1")).get("status").asString(), "a nova senha vale nas duas");
        assertEquals(401, chamar(HttpMethod.POST, "/auth/login/selecionar-clinica", null,
                Map.of("ticket", sessaoA, "clinicaId", usuariaA.getClinicaId())).getStatus(), "escolha anterior à troca não vale");
    }

    @Test
    void controle_NaMesmaClinicaOsDadosContinuamOcupadosMesmoInativos() throws Exception {
        ok(204, chamar(HttpMethod.DELETE, "/api/dentistas/" + dentistaA, donoA, null));
        Map<String, Object> outroCro = dadosDentista();
        outroCro.put("cro", "CRO-SP 99999");
        assertTrue(chamar(HttpMethod.POST, "/api/dentistas", donoA, outroCro).getContentAsString().contains("CPF já cadastrado neste consultório."));
        Map<String, Object> outroCpf = dadosDentista();
        outroCpf.put("cpf", "111.444.777-35");
        assertTrue(chamar(HttpMethod.POST, "/api/dentistas", donoA, outroCpf).getContentAsString().contains("CRO já cadastrado neste consultório."));
        assertEquals(400, chamar(HttpMethod.POST, "/api/usuarios", donoA, Map.of("name", "X", "email", EMAIL, "role", "DENTISTA")).getStatus());
    }

    /** Só o código da clínica é único em todo o sistema. */
    @Test
    void controle_CodigoDaClinicaEGlobal() throws Exception {
        var r = registrar("clinica-a", EMAIL + "." + UUID.randomUUID(), "senhaNaB1");
        assertEquals(400, r.getStatus());
        assertEquals("Não foi possível concluir o cadastro com estes dados. Atualize a página e tente novamente.", JSON.readTree(r.getContentAsString()).get("mensagem").get("clinicaCodigo").asString());
    }

    /** Diagnóstico: um índice único antigo, só por CPF, esquecido no banco, seria uma barreira entre clínicas. */
    @Test
    void controle_IndiceGlobalDeCpfSobrandoNoBancoBloquearia() throws Exception {
        ok(204, chamar(HttpMethod.DELETE, "/api/dentistas/" + dentistaA, donoA, null));
        mongo.indexOps(Dentista.class).createIndex(new Index().on("cpf", Sort.Direction.ASC).unique().named("cpf_1"));

        String donaB = ok(201, registrar("clinica-b", EMAIL, "senhaNaA1")).get("token").asString();

        MockHttpServletResponse r = chamar(HttpMethod.POST, "/api/dentistas", donaB, dadosDentista());
        assertEquals(400, r.getStatus(), r.getContentAsString());
        assertTrue(r.getContentAsString().contains("CPF já cadastrado neste consultório."), r.getContentAsString());
    }
}
