package com.example.demo.controller;

import com.example.demo.enums.CargoFuncionarioEnum;
import com.example.demo.enums.CategoriaContaPagarEnum;
import com.example.demo.enums.CategoriaEstoqueEnum;
import com.example.demo.enums.FormaPagamentoEnum;
import com.example.demo.enums.NomeProcedimentoEnum;
import com.example.demo.enums.RoleEnum;
import com.example.demo.enums.SexoEnum;
import com.example.demo.enums.TipoDocumentoEnum;
import com.example.demo.model.Agendamento;
import com.example.demo.model.Anamnese;
import com.example.demo.model.ContaPagar;
import com.example.demo.model.ContaReceber;
import com.example.demo.model.Convenio;
import com.example.demo.model.Dentista;
import com.example.demo.model.Documento;
import com.example.demo.model.Estoque;
import com.example.demo.model.Funcionario;
import com.example.demo.model.Odontograma;
import com.example.demo.model.Paciente;
import com.example.demo.model.Procedimento;
import com.example.demo.model.User;
import com.example.demo.repository.UserRepository;
import com.example.demo.service.TokenService;
import com.mongodb.client.MongoCollection;
import org.bson.types.ObjectId;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIf;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.mapping.Document;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMethod;
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping;
import tools.jackson.databind.json.JsonMapper;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

/**
 * POST de criação ignora o id (e a clínica) enviados pelo cliente: nunca grava por cima de um registro existente, da
 * própria clínica ou de outra. Usa um banco temporário próprio (derrubado ao final); é ignorado sem Mongo local.
 */
@SpringBootTest(properties = "spring.mongodb.uri=mongodb://localhost:27017/tmp_teste_criacao_ignora_id")
@AutoConfigureMockMvc
@EnabledIf("mongoLocalDisponivel")
class CriacaoIgnoraIdIntegracaoTest {

    private static final String CLINICA = "clinica-a";
    private static final String OUTRA = "clinica-b";
    private static final JsonMapper JSON = JsonMapper.builder().build();

    private static final Set<Class<?>> MODULOS_COBERTOS = Set.of(Agendamento.class, Anamnese.class, ContaPagar.class,
            ContaReceber.class, Convenio.class, Dentista.class, Documento.class, Estoque.class, Funcionario.class,
            Odontograma.class, Paciente.class, Procedimento.class);

    static boolean mongoLocalDisponivel() {
        try (java.net.Socket socket = new java.net.Socket()) {
            socket.connect(new java.net.InetSocketAddress("localhost", 27017), 500);
            return true;
        } catch (java.io.IOException e) {
            return false;
        }
    }

    @Autowired MongoTemplate mongo;
    @Autowired MockMvc mvc;
    @Autowired TokenService tokenService;
    @Autowired UserRepository userRepository;
    @Autowired @Qualifier("requestMappingHandlerMapping") RequestMappingHandlerMapping rotas;

    private String token;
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
        User user = userRepository.save(User.builder().name("U").email(UUID.randomUUID() + "@teste.com").password("x")
                .clinicaId(CLINICA).role(RoleEnum.PROPRIETARIO).ativo(true).build());
        token = tokenService.generateToken(user, CLINICA, "Clínica A");
        pacienteId = inserir(Paciente.class, CLINICA, "Paciente");
        dentistaId = inserir(Dentista.class, CLINICA, "Dentista");
    }

    private MongoCollection<org.bson.Document> colecao(Class<?> tipo) {
        return mongo.getCollection(mongo.getCollectionName(tipo));
    }

    private String inserir(Class<?> tipo, String clinica, String marca) {
        org.bson.Document doc = new org.bson.Document("clinicaId", clinica).append("nomeCompleto", marca)
                .append("marca", marca).append("ativo", true);
        colecao(tipo).insertOne(doc);
        return doc.getObjectId("_id").toHexString();
    }

    private org.bson.Document buscar(Class<?> tipo, String id) {
        return colecao(tipo).find(new org.bson.Document("_id", ObjectId.isValid(id) ? new ObjectId(id) : id)).first();
    }

    private static Map<String, Object> corpo(Object... pares) {
        Map<String, Object> corpo = new LinkedHashMap<>();
        for (int i = 0; i < pares.length; i += 2) {
            corpo.put((String) pares[i], pares[i + 1]);
        }
        return corpo;
    }

    /** Tenta criar com o id de um registro de outra clínica, da mesma clínica e com um id inventado. */
    private void criarIgnoraId(Class<?> tipo, String url, Map<String, Object> corpoBase) throws Exception {
        String deOutraClinica = inserir(tipo, OUTRA, "ORIGINAL");
        String daMesmaClinica = inserir(tipo, CLINICA, "ORIGINAL");
        for (String idEnviado : new String[]{deOutraClinica, daMesmaClinica, "id-inventado", new ObjectId().toHexString()}) {
            org.bson.Document antes = buscar(tipo, idEnviado);
            long total = colecao(tipo).countDocuments();
            Map<String, Object> corpo = new LinkedHashMap<>(corpoBase);
            corpo.put("id", idEnviado);
            corpo.put("_id", idEnviado);
            corpo.put("clinicaId", OUTRA);

            MockHttpServletResponse r = mvc.perform(post(url).header("Authorization", "Bearer " + token)
                    .contentType(MediaType.APPLICATION_JSON).content(JSON.writeValueAsString(corpo))).andReturn().getResponse();

            assertEquals(201, r.getStatus(), r.getContentAsString());
            String idCriado = JSON.readTree(r.getContentAsString()).get("id").asString();
            assertNotEquals(idEnviado, idCriado, "o id enviado não pode ser usado");
            assertEquals(antes, buscar(tipo, idEnviado), "o registro existente não pode mudar, nem um id inventado passar a existir");
            assertTrue(colecao(tipo).countDocuments() > total, "sempre cria um registro novo");
            assertEquals(CLINICA, buscar(tipo, idCriado).getString("clinicaId"), "criado na clínica de quem está logado");

            colecao(tipo).deleteMany(new org.bson.Document("clinicaId", CLINICA).append("marca", new org.bson.Document("$exists", false)));
        }
    }

    @Test
    void todoPostQueRecebeEntidadeEstaCoberto() {
        Set<Class<?>> recebidas = rotas.getHandlerMethods().entrySet().stream()
                .filter(e -> e.getKey().getMethodsCondition().getMethods().contains(RequestMethod.POST))
                .flatMap(e -> Stream.of(e.getValue().getMethodParameters()))
                .filter(p -> p.hasParameterAnnotation(RequestBody.class))
                .<Class<?>>map(p -> p.getParameterType())
                .filter(c -> c.isAnnotationPresent(Document.class))
                .collect(Collectors.toSet());
        assertEquals(MODULOS_COBERTOS, recebidas, "novo POST recebendo entidade: zere o id no criar() e adicione um teste aqui");
    }

    @Test
    void paciente() throws Exception {
        criarIgnoraId(Paciente.class, "/api/pacientes", corpo("nomeCompleto", "Maria Souza", "cpf", "52998224725",
                "sexo", SexoEnum.values()[0], "tipoPaciente", "PARTICULAR"));
    }

    @Test
    void anamnese() throws Exception {
        criarIgnoraId(Anamnese.class, "/api/anamneses", corpo("pacienteId", pacienteId, "queixaPrincipal", "Dor"));
    }

    @Test
    void documento() throws Exception {
        criarIgnoraId(Documento.class, "/api/documentos", corpo("pacienteId", pacienteId,
                "tipo", TipoDocumentoEnum.values()[0], "urlArquivo", "https://x.com/a.pdf", "descricao", "Raio X"));
    }

    @Test
    void contaPagar() throws Exception {
        criarIgnoraId(ContaPagar.class, "/api/contas-pagar", corpo("descricao", "Luz",
                "categoria", CategoriaContaPagarEnum.values()[0], "valor", 100, "dataVencimento", "2030-01-10", "status", "PENDENTE"));
    }

    @Test
    void contaPagarParcelada() throws Exception {
        criarIgnoraId(ContaPagar.class, "/api/contas-pagar", corpo("descricao", "Luz",
                "categoria", CategoriaContaPagarEnum.values()[0], "valor", 100, "dataVencimento", "2030-01-10", "status", "PENDENTE",
                "tipoPagamento", "PARCELADO", "numeroParcelas", 3));
    }

    @Test
    void contaReceber() throws Exception {
        criarIgnoraId(ContaReceber.class, "/api/contas-receber", corpo("pacienteId", pacienteId, "descricao", "Limpeza",
                "valorTotal", 100, "formaPagamento", FormaPagamentoEnum.PIX, "dataVencimento", "2030-01-10", "status", "PENDENTE"));
    }

    @Test
    void contaReceberParcelada() throws Exception {
        criarIgnoraId(ContaReceber.class, "/api/contas-receber", corpo("pacienteId", pacienteId, "descricao", "Limpeza",
                "valorTotal", 100, "formaPagamento", FormaPagamentoEnum.PIX, "dataVencimento", "2030-01-10", "status", "PENDENTE",
                "tipoPagamento", "PARCELADO", "numeroParcelas", 3));
    }

    @Test
    void estoque() throws Exception {
        criarIgnoraId(Estoque.class, "/api/estoque", corpo("nomeMaterial", "Luva", "categoria", CategoriaEstoqueEnum.EPI,
                "quantidadeAtual", 1, "quantidadeMinima", 1, "unidadeMedida", "UN"));
    }

    @Test
    void procedimento() throws Exception {
        criarIgnoraId(Procedimento.class, "/api/procedimentos", corpo("pacienteId", pacienteId,
                "nomeProcedimento", NomeProcedimentoEnum.PROFILAXIA));
    }

    @Test
    void odontograma() throws Exception {
        criarIgnoraId(Odontograma.class, "/api/odontogramas", corpo("pacienteId", pacienteId, "observacoes", "x"));
    }

    @Test
    void agendamento() throws Exception {
        criarIgnoraId(Agendamento.class, "/api/agendamentos", corpo("pacienteId", pacienteId, "dentistaId", dentistaId,
                "dataHoraInicio", "2030-03-12T10:00:00", "dataHoraFim", "2030-03-12T10:30:00", "status", "AGENDADO"));
    }

    @Test
    void agendamentoQueGeraProcedimento() throws Exception {
        criarIgnoraId(Agendamento.class, "/api/agendamentos", corpo("pacienteId", pacienteId, "dentistaId", dentistaId,
                "dataHoraInicio", "2030-03-12T10:00:00", "dataHoraFim", "2030-03-12T10:30:00", "status", "AGENDADO",
                "tipoAgendamento", "PROCEDIMENTO", "nomeProcedimento", NomeProcedimentoEnum.PROFILAXIA));
    }

    @Test
    void dentista() throws Exception {
        criarIgnoraId(Dentista.class, "/api/dentistas", corpo("nomeCompleto", "Ana Lima", "cro", "CRO-SP 12345",
                "sexo", SexoEnum.values()[0]));
    }

    @Test
    void convenio() throws Exception {
        criarIgnoraId(Convenio.class, "/api/convenios", corpo("nome", "Plano", "cnpj", "11222333000181"));
    }

    @Test
    void funcionario() throws Exception {
        criarIgnoraId(Funcionario.class, "/api/funcionarios", corpo("nomeCompleto", "Ana Lima", "cpf", "52998224725",
                "cargo", CargoFuncionarioEnum.values()[0], "sexo", SexoEnum.values()[0]));
    }
}
