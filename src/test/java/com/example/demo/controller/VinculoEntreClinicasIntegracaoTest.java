package com.example.demo.controller;

import com.example.demo.enums.FormaPagamentoEnum;
import com.example.demo.enums.NomeProcedimentoEnum;
import com.example.demo.enums.RoleEnum;
import com.example.demo.enums.SexoEnum;
import com.example.demo.enums.TipoDocumentoEnum;
import com.example.demo.model.Agendamento;
import com.example.demo.model.Anamnese;
import com.example.demo.model.Clinica;
import com.example.demo.model.ContaReceber;
import com.example.demo.model.Convenio;
import com.example.demo.model.Dentista;
import com.example.demo.model.Documento;
import com.example.demo.model.Odontograma;
import com.example.demo.model.Paciente;
import com.example.demo.model.Procedimento;
import com.example.demo.model.User;
import com.example.demo.repository.UserRepository;
import com.example.demo.service.TokenService;
import com.mongodb.client.MongoCollection;
import org.bson.Document;
import org.bson.types.ObjectId;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.DynamicTest;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestFactory;
import org.junit.jupiter.api.condition.EnabledIf;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping;
import tools.jackson.databind.json.JsonMapper;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.request;

/**
 * Id de vínculo (paciente, dentista, procedimento, convênio, odontograma) só pode apontar para registro da clínica de
 * quem está logado. Usa um banco temporário próprio (derrubado ao final); é ignorado sem Mongo local.
 */
@SpringBootTest(properties = "spring.mongodb.uri=mongodb://localhost:27017/tmp_teste_vinculo_clinicas")
@AutoConfigureMockMvc
@EnabledIf("mongoLocalDisponivel")
class VinculoEntreClinicasIntegracaoTest {

    private static final String A = "clinica-a";
    private static final String B = "clinica-b";
    private static final JsonMapper JSON = JsonMapper.builder().build();

    /** {@code put}: se a edição grava o campo. {@code fixo}: o PUT ignora o vínculo enviado. */
    private record Vinculo(Class<?> entidade, String campo, Class<?> alvo, String url, boolean put, boolean fixo) {
        String nome() {
            return entidade.getSimpleName() + "." + campo;
        }
    }

    private static final List<Vinculo> VINCULOS = List.of(
            new Vinculo(Agendamento.class, "pacienteId", Paciente.class, "/api/agendamentos", true, false),
            new Vinculo(Agendamento.class, "dentistaId", Dentista.class, "/api/agendamentos", true, false),
            new Vinculo(Agendamento.class, "procedimentoId", Procedimento.class, "/api/agendamentos", true, false),
            new Vinculo(Anamnese.class, "pacienteId", Paciente.class, "/api/anamneses", false, true),
            new Vinculo(Anamnese.class, "dentistaId", Dentista.class, "/api/anamneses", false, true),
            new Vinculo(Odontograma.class, "pacienteId", Paciente.class, "/api/odontogramas", false, false),
            new Vinculo(Odontograma.class, "dentistaId", Dentista.class, "/api/odontogramas", false, false),
            new Vinculo(Documento_.TIPO, "pacienteId", Paciente.class, "/api/documentos", false, false),
            new Vinculo(Procedimento.class, "pacienteId", Paciente.class, "/api/procedimentos", true, false),
            new Vinculo(Procedimento.class, "odontogramaId", Odontograma.class, "/api/procedimentos", true, false),
            new Vinculo(ContaReceber.class, "pacienteId", Paciente.class, "/api/contas-receber", true, false),
            new Vinculo(ContaReceber.class, "procedimentoId", Procedimento.class, "/api/contas-receber", true, false),
            new Vinculo(ContaReceber.class, "dentistaId", Dentista.class, "/api/contas-receber", true, false),
            new Vinculo(Procedimento.class, "dentistaId", Dentista.class, "/api/procedimentos", true, false),
            new Vinculo(Paciente.class, "convenioId", Convenio.class, "/api/pacientes", true, false),
            new Vinculo(Procedimento.class, "convenioId", Convenio.class, "/api/procedimentos", true, false),
            new Vinculo(ContaReceber.class, "convenioId", Convenio.class, "/api/contas-receber", true, false));

    /** Evita o choque de nome com org.bson.Document. */
    private static final class Documento_ {
        static final Class<?> TIPO = Documento.class;
    }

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
    private Map<Class<?>, String> deA;
    private Map<Class<?>, String> outroDeA;
    private Map<Class<?>, String> deB;
    private int sequencia;

    @AfterAll
    static void derrubarBanco(@Autowired MongoTemplate mongo) {
        mongo.getDb().drop();
    }

    private void preparar() {
        mongo.getDb().drop();
        for (String id : List.of(A, B)) {
            mongo.save(Clinica.builder().id(id).codigo(id).nome(id).ativo(true).build());
        }
        User user = userRepository.save(User.builder().name("U").email(UUID.randomUUID() + "@teste.com").password("x")
                .clinicaId(A).role(RoleEnum.PROPRIETARIO).ativo(true).build());
        token = tokenService.generateToken(user, "Clínica A");
        deA = registros(A, null);
        outroDeA = registros(A, deA.get(Paciente.class));
        deB = registros(B, null);
    }

    private Map<Class<?>, String> registros(String clinica, String pacienteDosVinculos) {
        Map<Class<?>, String> ids = new LinkedHashMap<>();
        ids.put(Paciente.class, inserir(Paciente.class, clinica, null));
        ids.put(Dentista.class, inserir(Dentista.class, clinica, null));
        ids.put(Convenio.class, inserir(Convenio.class, clinica, null));
        String paciente = pacienteDosVinculos != null ? pacienteDosVinculos : ids.get(Paciente.class);
        ids.put(Procedimento.class, inserir(Procedimento.class, clinica, paciente));
        ids.put(Odontograma.class, inserir(Odontograma.class, clinica, paciente));
        return ids;
    }

    private MongoCollection<Document> colecao(Class<?> tipo) {
        return mongo.getCollection(mongo.getCollectionName(tipo));
    }

    private String inserir(Class<?> tipo, String clinica, String pacienteId) {
        Document doc = new Document("clinicaId", clinica).append("nomeCompleto", "SEGREDO " + clinica)
                .append("nome", "SEGREDO " + clinica).append("ativo", true);
        if (pacienteId != null) {
            doc.append("pacienteId", pacienteId);
        }
        colecao(tipo).insertOne(doc);
        return doc.getObjectId("_id").toHexString();
    }

    private Document buscar(Class<?> tipo, String id) {
        return colecao(tipo).find(new Document("_id", new ObjectId(id))).first();
    }

    private String cpf() {
        String base = String.format("%09d", 100000000 + ++sequencia);
        for (int n = 0; n < 2; n++) {
            int soma = 0;
            for (int i = 0; i < base.length(); i++) {
                soma += (base.charAt(i) - '0') * (base.length() + 1 - i);
            }
            int resto = soma * 10 % 11;
            base += resto == 10 ? 0 : resto;
        }
        return base;
    }

    private Map<String, Object> corpo(Class<?> entidade) {
        Map<String, Object> c = new LinkedHashMap<>();
        if (entidade != Paciente.class) {
            c.put("pacienteId", deA.get(Paciente.class));
        }
        if (entidade == Agendamento.class) {
            String dia = "2030-03-" + String.format("%02d", 1 + sequencia++ % 28);
            c.put("dentistaId", deA.get(Dentista.class));
            c.put("dataHoraInicio", dia + "T10:00:00");
            c.put("dataHoraFim", dia + "T10:30:00");
            c.put("status", "AGENDADO");
        } else if (entidade == Documento.class) {
            c.put("tipo", TipoDocumentoEnum.values()[0]);
            c.put("urlArquivo", "https://x.com/a.pdf");
        } else if (entidade == Procedimento.class) {
            c.put("nomeProcedimento", NomeProcedimentoEnum.PROFILAXIA);
        } else if (entidade == ContaReceber.class) {
            c.put("descricao", "Limpeza");
            c.put("valorTotal", 100);
            c.put("formaPagamento", FormaPagamentoEnum.PIX);
            c.put("dataVencimento", "2030-01-10");
            c.put("status", "PENDENTE");
        } else if (entidade == Paciente.class) {
            c.put("nomeCompleto", "Maria Souza");
            c.put("cpf", cpf());
            c.put("sexo", SexoEnum.values()[0]);
            c.put("tipoPaciente", "CONVENIO");
        }
        return c;
    }

    private MockHttpServletResponse enviar(HttpMethod metodo, String url, Map<String, Object> corpo) throws Exception {
        var req = request(metodo, url).header("Authorization", "Bearer " + token);
        if (corpo != null) {
            req.contentType(MediaType.APPLICATION_JSON).content(JSON.writeValueAsString(corpo));
        }
        return mvc.perform(req).andReturn().getResponse();
    }

    private Map<String, Object> corpoCom(Vinculo v, Object id) {
        Map<String, Object> c = corpo(v.entidade());
        c.put(v.campo(), id);
        return c;
    }

    private String criar(Vinculo v, Object id) throws Exception {
        MockHttpServletResponse r = enviar(HttpMethod.POST, v.url(), corpoCom(v, id));
        assertEquals(201, r.getStatus(), r.getContentAsString());
        return JSON.readTree(r.getContentAsString()).get("id").asString();
    }

    private void recusado(MockHttpServletResponse r) throws Exception {
        assertTrue(r.getStatus() == 400 || r.getStatus() == 404, "esperado 400/404, veio " + r.getStatus() + " " + r.getContentAsString());
        assertFalse(r.getContentAsString().contains("SEGREDO"), "não pode revelar dado da outra clínica");
    }

    private void criacaoRecusada(Vinculo v, String id) throws Exception {
        List<Document> antes = colecao(v.entidade()).find().into(new ArrayList<>());
        recusado(enviar(HttpMethod.POST, v.url(), corpoCom(v, id)));
        assertEquals(antes, colecao(v.entidade()).find().into(new ArrayList<>()), "nada pode ser gravado");
    }

    private void edicaoRecusada(Vinculo v, String id) throws Exception {
        String registro = criar(v, deA.get(v.alvo()));
        Document antes = buscar(v.entidade(), registro);
        recusado(enviar(HttpMethod.PUT, v.url() + "/" + registro, corpoCom(v, id)));
        assertEquals(antes, buscar(v.entidade(), registro), "nada pode ser gravado");
    }

    @FunctionalInterface
    private interface Passo {
        void executar() throws Exception;
    }

    private DynamicTest caso(String nome, Passo passo) {
        return DynamicTest.dynamicTest(nome, () -> {
            preparar();
            passo.executar();
        });
    }

    @TestFactory
    Stream<DynamicTest> criacao() {
        return VINCULOS.stream().flatMap(v -> Stream.of(
                caso("POST " + v.nome() + " de outra clínica é recusado", () -> criacaoRecusada(v, deB.get(v.alvo()))),
                caso("POST " + v.nome() + " inexistente é recusado", () -> criacaoRecusada(v, new ObjectId().toHexString())),
                caso("POST " + v.nome() + " da própria clínica é aceito", () ->
                        assertEquals(deA.get(v.alvo()), buscar(v.entidade(), criar(v, deA.get(v.alvo()))).getString(v.campo())))));
    }

    @TestFactory
    Stream<DynamicTest> edicao() {
        return VINCULOS.stream().filter(Vinculo::put).flatMap(v -> Stream.of(
                caso("PUT " + v.nome() + " de outra clínica é recusado", () -> edicaoRecusada(v, deB.get(v.alvo()))),
                caso("PUT " + v.nome() + " inexistente é recusado", () -> edicaoRecusada(v, new ObjectId().toHexString())),
                caso("PUT " + v.nome() + " troca para outro da própria clínica", () -> {
                    String registro = criar(v, deA.get(v.alvo()));
                    MockHttpServletResponse r = enviar(HttpMethod.PUT, v.url() + "/" + registro, corpoCom(v, outroDeA.get(v.alvo())));
                    assertEquals(200, r.getStatus(), r.getContentAsString());
                    assertEquals(outroDeA.get(v.alvo()), buscar(v.entidade(), registro).getString(v.campo()));
                })));
    }

    /** Histórico: editar um registro cujo vínculo foi inativado não pode passar a falhar. */
    @TestFactory
    Stream<DynamicTest> edicaoSemTrocarVinculoInativado() {
        return VINCULOS.stream().filter(Vinculo::put).map(v -> caso("PUT " + v.nome() + " sem troca, com o vínculo inativado", () -> {
            String registro = criar(v, deA.get(v.alvo()));
            colecao(v.alvo()).updateOne(new Document("_id", new ObjectId(deA.get(v.alvo()))),
                    new Document("$set", new Document("ativo", false)));
            MockHttpServletResponse r = enviar(HttpMethod.PUT, v.url() + "/" + registro, corpoCom(v, deA.get(v.alvo())));
            assertEquals(200, r.getStatus(), r.getContentAsString());
        }));
    }

    /** Idem quando o registro vinculado foi excluído (procedimento é excluído de verdade). */
    @TestFactory
    Stream<DynamicTest> edicaoSemTrocarProcedimentoExcluido() {
        return VINCULOS.stream().filter(v -> v.put() && v.alvo() == Procedimento.class)
                .map(v -> caso("PUT " + v.nome() + " sem troca, com o vínculo excluído", () -> {
                    String registro = criar(v, deA.get(v.alvo()));
                    colecao(v.alvo()).deleteOne(new Document("_id", new ObjectId(deA.get(v.alvo()))));
                    MockHttpServletResponse r = enviar(HttpMethod.PUT, v.url() + "/" + registro, corpoCom(v, deA.get(v.alvo())));
                    assertEquals(200, r.getStatus(), r.getContentAsString());
                }));
    }

    @TestFactory
    Stream<DynamicTest> edicaoQueIgnoraOVinculo() {
        return VINCULOS.stream().filter(Vinculo::fixo).map(v -> caso("PUT " + v.nome() + " não muda o vínculo", () -> {
            String registro = criar(v, deA.get(v.alvo()));
            enviar(HttpMethod.PUT, v.url() + "/" + registro, corpoCom(v, deB.get(v.alvo())));
            assertEquals(deA.get(v.alvo()), buscar(v.entidade(), registro).getString(v.campo()));
        }));
    }

    @TestFactory
    Stream<DynamicTest> vinculoOpcionalVazioOuAusenteContinuaAceito() {
        return VINCULOS.stream().filter(v -> !v.campo().equals("pacienteId") && !(v.entidade() == Agendamento.class && v.campo().equals("dentistaId")))
                .flatMap(v -> Stream.of(
                        caso("POST " + v.nome() + " ausente", () -> criar(v, null)),
                        caso("POST " + v.nome() + " vazio", () -> criar(v, ""))));
    }

    @TestFactory
    Stream<DynamicTest> contaParceladaTambemValida() {
        Vinculo v = VINCULOS.stream().filter(x -> x.nome().equals("ContaReceber.procedimentoId")).findFirst().orElseThrow();
        return Stream.of(caso("POST ContaReceber parcelada com procedimento de outra clínica é recusada", () -> {
            Map<String, Object> c = corpoCom(v, deB.get(Procedimento.class));
            c.put("tipoPagamento", "PARCELADO");
            c.put("numeroParcelas", 3);
            recusado(enviar(HttpMethod.POST, v.url(), c));
            assertEquals(0, colecao(ContaReceber.class).countDocuments());
        }));
    }

    @TestFactory
    Stream<DynamicTest> vincularOdontograma() {
        return Stream.of(
                caso("vincular-odontograma com odontograma de outra clínica é recusado", () -> {
                    Document antes = buscar(Odontograma.class, deB.get(Odontograma.class));
                    recusado(enviar(HttpMethod.POST, "/api/procedimentos/" + deA.get(Procedimento.class) + "/vincular-odontograma",
                            Map.of("odontogramaId", deB.get(Odontograma.class), "dente", "11")));
                    assertEquals(antes, buscar(Odontograma.class, deB.get(Odontograma.class)));
                }),
                caso("vincular-odontograma em procedimento de outra clínica é recusado", () -> {
                    Document antes = buscar(Procedimento.class, deB.get(Procedimento.class));
                    recusado(enviar(HttpMethod.POST, "/api/procedimentos/" + deB.get(Procedimento.class) + "/vincular-odontograma",
                            Map.of("dente", "11")));
                    assertEquals(antes, buscar(Procedimento.class, deB.get(Procedimento.class)));
                }));
    }

    private static boolean soLeitura(java.lang.reflect.Field campo) {
        var json = campo.getAnnotation(com.fasterxml.jackson.annotation.JsonProperty.class);
        return json != null && json.access() == com.fasterxml.jackson.annotation.JsonProperty.Access.READ_ONLY;
    }

    @Test
    void todoCampoDeVinculoDasEntidadesRecebidasEstaCoberto() {
        Set<String> encontrados = rotas.getHandlerMethods().values().stream()
                .flatMap(m -> Stream.of(m.getMethodParameters()))
                .filter(p -> p.hasParameterAnnotation(RequestBody.class))
                .<Class<?>>map(p -> p.getParameterType())
                .filter(c -> c.isAnnotationPresent(org.springframework.data.mongodb.core.mapping.Document.class))
                .distinct()
                .flatMap(c -> Arrays.stream(c.getDeclaredFields())
                        .filter(f -> f.getName().endsWith("Id") && !f.getName().equals("clinicaId"))
                        // @JsonIgnore: o cliente não consegue enviar, então não vira vínculo vindo da requisição
                        .filter(f -> !f.isAnnotationPresent(com.fasterxml.jackson.annotation.JsonIgnore.class))
                        // Só leitura no JSON: também não entra pela requisição
                        .filter(f -> !soLeitura(f))
                        .map(f -> c.getSimpleName() + "." + f.getName()))
                .collect(Collectors.toCollection(TreeSet::new));
        assertEquals(VINCULOS.stream().map(Vinculo::nome).collect(Collectors.toCollection(TreeSet::new)), encontrados,
                "novo campo de vínculo: valide a clínica ao gravar e inclua aqui");
    }
}
