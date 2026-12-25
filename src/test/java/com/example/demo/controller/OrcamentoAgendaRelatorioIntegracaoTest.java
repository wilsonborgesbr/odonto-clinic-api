package com.example.demo.controller;

import com.example.demo.enums.CicloAssinaturaEnum;
import com.example.demo.enums.NomeProcedimentoEnum;
import com.example.demo.enums.PermissaoEnum;
import com.example.demo.enums.PlanoEnum;
import com.example.demo.enums.RoleEnum;
import com.example.demo.enums.StatusOrcamentoEnum;
import com.example.demo.enums.StatusProcedimentoEnum;
import com.example.demo.model.Agendamento;
import com.example.demo.model.Clinica;
import com.example.demo.model.ContaReceber;
import com.example.demo.model.Dentista;
import com.example.demo.model.Orcamento;
import com.example.demo.model.Paciente;
import com.example.demo.model.Procedimento;
import com.example.demo.model.User;
import com.example.demo.enums.StatusAgendamentoEnum;
import com.example.demo.repository.AgendamentoRepository;
import com.example.demo.util.FusoBrasil;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIf;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.UpdateDefinition;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;
import org.springframework.http.HttpMethod;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ObjectNode;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.EnumSet;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.reset;

/** Agenda e conversão com o orçamento (docs/plano-orcamento-paciente.md, fatia 4). */
@SpringBootTest(properties = "asaas.webhook-token=" + AssinaturaTestBase.TOKEN_WEBHOOK)
@AutoConfigureMockMvc
@EnabledIf("com.example.demo.controller.AssinaturaTestBase#mongoLocalDisponivel")
class OrcamentoAgendaRelatorioIntegracaoTest extends AssinaturaTestBase {

    @MockitoSpyBean AgendamentoRepository consultasEspiao;
    @MockitoSpyBean MongoTemplate espiao;

    private static final String BANCO = "tmp_teste_agenda_orc_" + UUID.randomUUID().toString().substring(0, 8);
    private static final String BASE = "/api/orcamentos";
    private static final String APROVADOS = "/api/agendamentos/procedimentos-aprovados?pacienteId=";

    @DynamicPropertySource
    static void banco(DynamicPropertyRegistry registro) {
        registro.add("spring.mongodb.uri", () -> "mongodb://localhost:27017/" + BANCO);
    }

    private final LocalDate hoje = FusoBrasil.hoje();
    private Clinica clinica;
    private User dono;
    private Paciente paciente;
    private Dentista dentista;
    private int consultas;

    @AfterEach
    void soltarEspioes() {
        reset(consultasEspiao, espiao);
    }

    @BeforeEach
    void preparar() {
        clinica = clinica();
        ativa(clinica, PlanoEnum.PRO, CicloAssinaturaEnum.MENSAL, "sub_" + clinica.getId(), hoje.plusDays(10));
        dono = usuario(clinica, RoleEnum.PROPRIETARIO);
        paciente = paciente(clinica);
        dentista = dentista(clinica);
    }

    // ───────────── apoio ─────────────

    private Paciente paciente(Clinica c) {
        Paciente p = new Paciente();
        p.setClinicaId(c.getId());
        p.setNomeCompleto("Mariana");
        p.setTipoPaciente(Paciente.TipoPaciente.PARTICULAR);
        p.setAtivo(true);
        return mongoTemplate.save(p);
    }

    private Dentista dentista(Clinica c) {
        Dentista d = new Dentista();
        d.setClinicaId(c.getId());
        d.setNomeCompleto("Dra. Ana");
        d.setAtivo(true);
        return mongoTemplate.save(d);
    }

    private String item(String nome, long valor) {
        return "{\"nomeProcedimento\":\"" + nome + "\",\"dente\":\"36\",\"valorCentavos\":" + valor + ",\"dentistaId\":\""
                + dentista.getId() + "\"}";
    }

    private JsonNode ok(MockHttpServletResponse r) throws Exception {
        assertTrue(r.getStatus() == 200 || r.getStatus() == 201, r.getStatus() + " " + r.getContentAsString());
        return json(r);
    }

    private static String id(JsonNode o) {
        return o.get("id").asString();
    }

    private Orcamento noBanco(String id) {
        return mongoTemplate.findById(id, Orcamento.class);
    }

    private String enviar(String id) throws Exception {
        ok(chamar(HttpMethod.POST, BASE + "/" + id + "/enviar", dono, "{\"revisao\":" + noBanco(id).getRevisao() + "}"));
        return id;
    }

    private String enviado(String itens) throws Exception {
        return enviar(id(ok(chamar(HttpMethod.POST, BASE, dono, "{\"pacienteId\":\"" + paciente.getId() + "\",\"itens\":["
                + itens + "],\"pagamento\":{\"numeroParcelas\":1,\"formaPagamento\":\"PIX\",\"primeiroVencimento\":\""
                + hoje.plusDays(5) + "\"}}"))));
    }

    /** Aprova os itens das posições informadas. */
    private void aprovar(String id, int... posicoes) throws Exception {
        Orcamento o = noBanco(id);
        List<Orcamento.Item> itens = java.util.Arrays.stream(posicoes).mapToObj(o.getItens()::get).toList();
        String ids = String.join(",", itens.stream().map(i -> "\"" + i.getId() + "\"").toList());
        ok(chamar(HttpMethod.POST, BASE + "/" + id + "/aprovar", dono, "{\"revisao\":" + o.getRevisao() + ",\"itensAprovados\":["
                + ids + "],\"dataResposta\":\"" + hoje + "\",\"pagamento\":{\"numeroParcelas\":1,\"formaPagamento\":\"PIX\","
                + "\"primeiroVencimento\":\"" + hoje.plusDays(5) + "\"},\"totalEsperadoCentavos\":"
                + itens.stream().mapToLong(Orcamento.Item::getLiquidoCentavos).sum() + "}"));
    }

    private Procedimento procedimentoDe(String orcamentoId) {
        return mongoTemplate.findOne(Query.query(Criteria.where("orcamentoId").is(orcamentoId)), Procedimento.class);
    }

    private long procedimentos() {
        return mongoTemplate.count(Query.query(Criteria.where("clinicaId").is(clinica.getId())), Procedimento.class);
    }

    private String consulta(Paciente p, String extra) {
        LocalDateTime inicio = hoje.plusDays(2).atTime(8, 0).plusMinutes(30L * consultas++);
        return "{\"pacienteId\":\"" + p.getId() + "\",\"dentistaId\":\"" + dentista.getId() + "\",\"status\":\"AGENDADO\","
                + "\"tipoAgendamento\":\"PROCEDIMENTO\",\"nomeProcedimento\":\"RESTAURACAO_RESINA\",\"dataHoraInicio\":\"" + inicio
                + ":00\",\"dataHoraFim\":\"" + inicio.plusMinutes(30) + ":00\"" + (extra.isEmpty() ? "" : "," + extra) + "}";
    }

    private static String procedimentoId(String id) {
        return "\"procedimentoId\":\"" + id + "\"";
    }

    private JsonNode totais() throws Exception {
        return ok(get("/api/relatorios/procedimentos?de=" + hoje.withDayOfMonth(1) + "&ate=" + hoje, dono)).get("totais");
    }

    private void conversao(long orcamentos, double valorOrcado, long convertidos, double valorConvertido) throws Exception {
        JsonNode t = totais();
        assertEquals(orcamentos, t.get("orcamentos").asLong(), t.toString());
        assertEquals(valorOrcado, t.get("valorOrcado").asDouble(), 0.001, t.toString());
        assertEquals(convertidos, t.get("convertidos").asLong(), t.toString());
        assertEquals(valorConvertido, t.get("valorConvertido").asDouble(), 0.001, t.toString());
    }

    // ───────────── agenda ─────────────

    @Test
    void agendarAprovadoNaoCriaOutroProcedimento_EPassaAAgendado() throws Exception {
        String id = enviado(item("RESTAURACAO_RESINA", 30000));
        aprovar(id, 0);
        Procedimento aprovado = procedimentoDe(id);

        ok(chamar(HttpMethod.POST, "/api/agendamentos", dono, consulta(paciente, procedimentoId(aprovado.getId()))));

        assertEquals(1, procedimentos());
        assertEquals(StatusProcedimentoEnum.AGENDADO, procedimentoDe(id).getStatus());
        assertEquals(1, mongoTemplate.count(Query.query(Criteria.where("orcamentoId").is(id)), ContaReceber.class));
        // Segunda sessão: continua na lista e não muda de situação
        assertEquals(1, ok(get(APROVADOS + paciente.getId(), dono)).size());
        ok(chamar(HttpMethod.POST, "/api/agendamentos", dono, consulta(paciente, procedimentoId(aprovado.getId()))));
        assertEquals(1, procedimentos());
    }

    @Test
    void semProcedimentoAprovado_AAgendaContinuaComoAntes() throws Exception {
        ok(chamar(HttpMethod.POST, "/api/agendamentos", dono, consulta(paciente, "")));
        assertEquals(1, procedimentos(), "cria o procedimento automático");

        Procedimento manual = mongoTemplate.save(Procedimento.builder().clinicaId(clinica.getId()).pacienteId(paciente.getId())
                .nomeProcedimento(NomeProcedimentoEnum.PROFILAXIA).status(StatusProcedimentoEnum.ORCADO).build());
        ok(chamar(HttpMethod.POST, "/api/agendamentos", dono, consulta(paciente, procedimentoId(manual.getId()))));

        assertEquals(StatusProcedimentoEnum.ORCADO, mongoTemplate.findById(manual.getId(), Procedimento.class).getStatus());
        assertEquals(2, procedimentos());
    }

    @Test
    void procedimentoDeOutroPacienteOuClinicaERecusado_AoCriarEAoEditar() throws Exception {
        String id = enviado(item("RESTAURACAO_RESINA", 30000));
        aprovar(id, 0);
        String aprovado = procedimentoDe(id).getId();
        Paciente outro = paciente(clinica);
        Clinica outraClinica = clinica();
        String deFora = mongoTemplate.save(Procedimento.builder().clinicaId(outraClinica.getId()).pacienteId(paciente.getId())
                .status(StatusProcedimentoEnum.ORCADO).build()).getId();

        erro(chamar(HttpMethod.POST, "/api/agendamentos", dono, consulta(outro, procedimentoId(aprovado))), 400,
                "Este procedimento não é deste paciente.");
        assertTrue(chamar(HttpMethod.POST, "/api/agendamentos", dono, consulta(paciente, procedimentoId(deFora))).getStatus() >= 400);
        assertEquals(0, mongoTemplate.count(Query.query(Criteria.where("clinicaId").is(clinica.getId())), Agendamento.class));
        assertEquals(StatusProcedimentoEnum.ORCADO, procedimentoDe(id).getStatus());

        String consultaId = id(ok(chamar(HttpMethod.POST, "/api/agendamentos", dono, consulta(outro, ""))));
        erro(chamar(HttpMethod.PUT, "/api/agendamentos/" + consultaId, dono, consulta(outro, procedimentoId(aprovado))), 400,
                "Este procedimento não é deste paciente.");
        ok(chamar(HttpMethod.PUT, "/api/agendamentos/" + consultaId, dono, consulta(paciente, procedimentoId(aprovado))));
        assertEquals(StatusProcedimentoEnum.AGENDADO, procedimentoDe(id).getStatus());
        // Paciente de outra clínica: 404
        ativa(outraClinica, PlanoEnum.PRO, CicloAssinaturaEnum.MENSAL, "sub_" + outraClinica.getId(), hoje.plusDays(10));
        erro(get(APROVADOS + paciente.getId(), usuario(outraClinica, RoleEnum.PROPRIETARIO)), 404, "Paciente não encontrado.");
    }

    @Test
    void aRecepcaoVeSoNomeDenteEDentista() throws Exception {
        String id = enviado(item("RESTAURACAO_RESINA", 30000) + "," + item("PROFILAXIA", 15000));
        aprovar(id, 0);
        User recepcao = usuario(clinica, RoleEnum.RECEPCIONISTA);
        recepcao.setPermissoes(EnumSet.of(PermissaoEnum.AGENDAMENTOS));
        recepcao = userRepository.save(recepcao);

        JsonNode lista = ok(get(APROVADOS + paciente.getId(), recepcao));

        assertEquals(1, lista.size(), "o item não aprovado não aparece");
        assertEquals(java.util.Set.of("id", "nomeProcedimento", "dente", "dentistaId", "dentistaNome"),
                new java.util.HashSet<>(lista.get(0).propertyNames()));
        assertEquals("Dra. Ana", lista.get(0).get("dentistaNome").asString());
        assertEquals(403, get(BASE + "/" + id, recepcao).getStatus());
    }

    @Test
    void aprovacaoOuCorrecaoEmAndamentoNaoAgenda() throws Exception {
        String id = enviado(item("RESTAURACAO_RESINA", 30000));
        aprovar(id, 0);
        String procedimento = procedimentoDe(id).getId();
        for (StatusOrcamentoEnum status : List.of(StatusOrcamentoEnum.APROVANDO, StatusOrcamentoEnum.DESFAZENDO)) {
            mongoTemplate.updateFirst(Query.query(Criteria.where("id").is(id)), new Update().set("status", status), Orcamento.class);

            assertEquals(0, ok(get(APROVADOS + paciente.getId(), dono)).size());
            assertEquals(409, chamar(HttpMethod.POST, "/api/agendamentos", dono, consulta(paciente, procedimentoId(procedimento)))
                    .getStatus());
        }
        assertEquals(StatusProcedimentoEnum.ORCADO, procedimentoDe(id).getStatus());
    }

    // ───────────── conversão ─────────────

    @Test
    void conversaoContaCadaItemUmaVezEntreVersoesECopias() throws Exception {
        String v1 = enviado(item("RESTAURACAO_RESINA", 30000) + "," + item("PROFILAXIA", 15000));
        conversao(2, 450.0, 0, 0);

        // Rascunho não conta; a versão enviada substitui a anterior
        String v2 = id(ok(chamar(HttpMethod.POST, BASE + "/" + v1 + "/nova-versao", dono, null)));
        conversao(2, 450.0, 0, 0);
        enviar(v2);
        conversao(2, 450.0, 0, 0);

        // Recusa seguida de cópia: conta uma vez, pela cópia
        ok(chamar(HttpMethod.POST, BASE + "/" + v2 + "/recusar", dono, "{\"dataResposta\":\"" + hoje + "\"}"));
        conversao(2, 450.0, 0, 0);
        String copia = id(ok(chamar(HttpMethod.POST, BASE + "/" + v2 + "/duplicar", dono, null)));
        enviar(copia);
        conversao(2, 450.0, 0, 0);

        // Aprovado em parte: o aprovado conta como procedimento convertido, o resto como orçado
        aprovar(copia, 0);
        conversao(2, 450.0, 1, 300.0);
        assertEquals(1, totais().get("aprovadosSemAgenda").asLong());

        // Cópia dos restantes: o item passa a contar por ela
        String resto = id(ok(chamar(HttpMethod.POST, BASE + "/" + copia + "/duplicar", dono,
                "{\"somenteNaoAprovados\":true}")));
        enviar(resto);
        conversao(2, 450.0, 1, 300.0);

        ok(chamar(HttpMethod.POST, "/api/agendamentos", dono, consulta(paciente, procedimentoId(procedimentoDe(copia).getId()))));
        conversao(2, 450.0, 1, 300.0);
        assertEquals(0, totais().get("aprovadosSemAgenda").asLong());
    }

    /** No meio da aprovação o procedimento já existe e o item ainda não está marcado como aprovado. */
    @Test
    void itemEmAprovacaoNaoContaDuasVezes() throws Exception {
        String id = enviado(item("RESTAURACAO_RESINA", 30000) + "," + item("PROFILAXIA", 15000));
        Orcamento o = noBanco(id);
        mongoTemplate.updateFirst(Query.query(Criteria.where("id").is(id)), new Update()
                .set("status", StatusOrcamentoEnum.APROVANDO)
                .set("aprovacao", new org.bson.Document("itens",
                        List.of(new org.bson.Document("itemId", o.getItens().get(0).getId())))), Orcamento.class);

        conversao(1, 150.0, 0, 0);
    }

    @Test
    void itemQueVeioDeUmOrcadoContaSoUmaVez_EDesfazerNaoMudaOTotal() throws Exception {
        Procedimento origem = mongoTemplate.save(Procedimento.builder().clinicaId(clinica.getId()).pacienteId(paciente.getId())
                .nomeProcedimento(NomeProcedimentoEnum.PROFILAXIA).status(StatusProcedimentoEnum.ORCADO).valor(150.0)
                .createdAt(LocalDateTime.now()).updatedAt(LocalDateTime.now().withNano(0)).build());
        String id = enviado("{\"nomeProcedimento\":\"PROFILAXIA\",\"valorCentavos\":15000,\"dentistaId\":\"" + dentista.getId()
                + "\",\"procedimentoOrigemId\":\"" + origem.getId() + "\"}," + item("RESTAURACAO_RESINA", 30000));
        conversao(2, 450.0, 0, 0);

        aprovar(id, 0, 1);
        conversao(2, 450.0, 2, 450.0);

        ok(chamar(HttpMethod.POST, BASE + "/" + id + "/desfazer-aprovacao", dono, null));
        conversao(2, 450.0, 0, 0);
    }

    // ───────────── consulta do aprovado (seção 5.7) e troca de paciente ─────────────

    /** Aprova um item e devolve o orçamento; o procedimento sai de {@link #procedimentoDe}. */
    private String aprovadoUm() throws Exception {
        String id = enviado(item("RESTAURACAO_RESINA", 30000));
        aprovar(id, 0);
        return id;
    }

    private String marcar(String procedimentoId) throws Exception {
        return id(ok(chamar(HttpMethod.POST, "/api/agendamentos", dono, consulta(paciente, procedimentoId(procedimentoId)))));
    }

    /** O corpo que AgendamentoForm.tsx envia: a consulta carregada, com o procedimentoId, mais a mudança. */
    private MockHttpServletResponse salvarPelaTela(String consultaId, Consumer<ObjectNode> mudanca) throws Exception {
        ObjectNode a = (ObjectNode) json(get("/api/agendamentos/" + consultaId, dono));
        if ("PROCEDIMENTO".equals(a.path("tipoAgendamento").asString(""))) {
            a.put("tipoPagamento", "A_VISTA");
        }
        a.remove("numeroParcelas");
        mudanca.accept(a);
        return chamar(HttpMethod.PUT, "/api/agendamentos/" + consultaId, dono, JSON.writeValueAsString(a));
    }

    private StatusProcedimentoEnum situacao(String procedimentoId) {
        return mongoTemplate.findById(procedimentoId, Procedimento.class).getStatus();
    }

    private void excluir(String consultaId) throws Exception {
        assertEquals(204, chamar(HttpMethod.DELETE, "/api/agendamentos/" + consultaId, dono, null).getStatus());
    }

    @Test
    void naTelaDeHojeOPacienteDaConsultaComumECorrigido() throws Exception {
        String consultaId = id(ok(chamar(HttpMethod.POST, "/api/agendamentos", dono, consulta(paciente, ""))));
        Paciente certo = paciente(clinica);

        JsonNode salvo = ok(salvarPelaTela(consultaId, a -> a.put("pacienteId", certo.getId())));

        assertEquals(certo.getId(), salvo.get("pacienteId").asString());
        assertFalse(salvo.get("procedimentoId").isNull());

        String aprovada = marcar(procedimentoDe(aprovadoUm()).getId());
        erro(salvarPelaTela(aprovada, a -> a.put("pacienteId", certo.getId())), 400, "Este procedimento não é deste paciente.");
    }

    @Test
    void cancelarOuExcluirDevolveAOrcado_QuandoNaoRestaOutraConsulta() throws Exception {
        String id = aprovadoUm();
        String procedimento = procedimentoDe(id).getId();
        String primeira = marcar(procedimento);
        String segunda = marcar(procedimento);

        excluir(primeira);
        assertEquals(StatusProcedimentoEnum.AGENDADO, situacao(procedimento), "resta outra");
        ok(salvarPelaTela(segunda, a -> a.put("status", "CANCELADO")));
        assertEquals(StatusProcedimentoEnum.ORCADO, situacao(procedimento));
        assertEquals(1, totais().get("aprovadosSemAgenda").asLong());

        ok(salvarPelaTela(segunda, a -> a.put("status", "AGENDADO")));
        assertEquals(StatusProcedimentoEnum.AGENDADO, situacao(procedimento), "reativar marca de novo");
        excluir(segunda);
        assertEquals(StatusProcedimentoEnum.ORCADO, situacao(procedimento));
        ok(chamar(HttpMethod.POST, BASE + "/" + id + "/desfazer-aprovacao", dono, null));
    }

    @Test
    void faltouERealizadoContinuamContando_EOsDemaisEstadosNaoMudam() throws Exception {
        for (String situacaoDaConsulta : List.of("FALTOU", "REALIZADO")) {
            String id = aprovadoUm();
            String procedimento = procedimentoDe(id).getId();
            ok(salvarPelaTela(marcar(procedimento), a -> a.put("status", situacaoDaConsulta)));

            assertEquals(StatusProcedimentoEnum.AGENDADO, situacao(procedimento));
            assertEquals(409, chamar(HttpMethod.POST, BASE + "/" + id + "/desfazer-aprovacao", dono, null).getStatus());
        }
        for (StatusProcedimentoEnum status : List.of(StatusProcedimentoEnum.EM_ANDAMENTO, StatusProcedimentoEnum.CONCLUIDO,
                StatusProcedimentoEnum.CANCELADO)) {
            String procedimento = procedimentoDe(aprovadoUm()).getId();
            String consultaId = marcar(procedimento);
            mongoTemplate.updateFirst(Query.query(Criteria.where("id").is(procedimento)), new Update().set("status", status),
                    Procedimento.class);

            excluir(consultaId);

            assertEquals(status, situacao(procedimento));
        }
    }

    @Test
    void trocarOProcedimentoDevolveOAnteriorEMarcaONovo_EOComumNaoMuda() throws Exception {
        String primeiro = procedimentoDe(aprovadoUm()).getId();
        String segundo = procedimentoDe(aprovadoUm()).getId();
        String consultaId = marcar(primeiro);

        ok(salvarPelaTela(consultaId, a -> a.put("procedimentoId", segundo)));
        assertEquals(StatusProcedimentoEnum.ORCADO, situacao(primeiro));
        assertEquals(StatusProcedimentoEnum.AGENDADO, situacao(segundo));

        String comum = mongoTemplate.save(Procedimento.builder().clinicaId(clinica.getId()).pacienteId(paciente.getId())
                .nomeProcedimento(NomeProcedimentoEnum.PROFILAXIA).status(StatusProcedimentoEnum.AGENDADO).build()).getId();
        ok(salvarPelaTela(consultaId, a -> a.put("procedimentoId", comum)));
        assertEquals(StatusProcedimentoEnum.ORCADO, situacao(segundo));
        excluir(consultaId);
        assertEquals(StatusProcedimentoEnum.AGENDADO, situacao(comum));
    }

    @Test
    void trocarOProcedimentoAtualizaONomeEOTipo_SemTrocaNadaMuda() throws Exception {
        String consultaId = id(ok(chamar(HttpMethod.POST, "/api/agendamentos", dono, consulta(paciente, ""))));
        String profilaxia = mongoTemplate.save(Procedimento.builder().clinicaId(clinica.getId()).pacienteId(paciente.getId())
                .nomeProcedimento(NomeProcedimentoEnum.PROFILAXIA).status(StatusProcedimentoEnum.ORCADO).build()).getId();
        mongoTemplate.updateFirst(Query.query(Criteria.where("id").is(consultaId)),
                new Update().set("tipoAgendamento", "AVALIACAO"), Agendamento.class);

        JsonNode igual = ok(salvarPelaTela(consultaId, a -> a.put("observacoes", "sem troca")));
        assertEquals("RESTAURACAO_RESINA", igual.get("nomeProcedimento").asString());
        assertEquals("AVALIACAO", igual.get("tipoAgendamento").asString());

        JsonNode trocada = ok(salvarPelaTela(consultaId, a -> a.put("procedimentoId", profilaxia)));
        assertEquals("PROFILAXIA", trocada.get("nomeProcedimento").asString());
        assertEquals("PROCEDIMENTO", trocada.get("tipoAgendamento").asString());

        JsonNode sem = ok(salvarPelaTela(consultaId, a -> a.putNull("procedimentoId")));
        assertTrue(sem.get("nomeProcedimento").isNull());
        assertTrue(sem.get("procedimentoId").isNull());
    }

    @Test
    void consultaNaoGravada_OProcedimentoVolta() throws Exception {
        String procedimento = procedimentoDe(aprovadoUm()).getId();
        doThrow(new IllegalStateException("falha simulada")).when(consultasEspiao).save(any(Agendamento.class));
        try {
            chamar(HttpMethod.POST, "/api/agendamentos", dono, consulta(paciente, procedimentoId(procedimento)));
        } catch (Exception e) {
            // o MockMvc repassa a falha
        }

        assertEquals(StatusProcedimentoEnum.ORCADO, situacao(procedimento));
    }

    @Test
    void outraConsultaCriadaDuranteADevolucao_MarcaDeNovo() throws Exception {
        String procedimento = procedimentoDe(aprovadoUm()).getId();
        String consultaId = marcar(procedimento);
        AtomicBoolean feito = new AtomicBoolean();
        doAnswer(chamada -> {
            if (chamada.getArgument(2) == Procedimento.class && feito.compareAndSet(false, true)) {
                Agendamento outra = new Agendamento();
                outra.setClinicaId(clinica.getId());
                outra.setProcedimentoId(procedimento);
                outra.setStatus(StatusAgendamentoEnum.AGENDADO);
                mongoTemplate.save(outra);
            }
            return chamada.callRealMethod();
        }).when(espiao).updateFirst(any(Query.class), any(UpdateDefinition.class), any(Class.class));

        excluir(consultaId);

        assertTrue(feito.get());
        assertEquals(StatusProcedimentoEnum.AGENDADO, situacao(procedimento));
    }

    @Test
    void devolvidoEntreAMarcacaoEAGravacao_AMarcacaoERepetida() throws Exception {
        String procedimento = procedimentoDe(aprovadoUm()).getId();
        doAnswer(chamada -> {
            mongoTemplate.updateFirst(Query.query(Criteria.where("id").is(procedimento)),
                    new Update().set("status", StatusProcedimentoEnum.ORCADO), Procedimento.class);
            return mongoTemplate.save((Agendamento) chamada.getArgument(0));
        }).when(consultasEspiao).save(any(Agendamento.class));

        marcar(procedimento);

        assertEquals(StatusProcedimentoEnum.AGENDADO, situacao(procedimento));
    }

    @Test
    void excluirAgendarEDesfazerAoMesmoTempo_NuncaDeixaConsultaSemProcedimento() throws Exception {
        for (int volta = 0; volta < 15; volta++) {
            String id = aprovadoUm();
            String procedimento = procedimentoDe(id).getId();
            String consultaId = marcar(procedimento);
            String nova = consulta(paciente, procedimentoId(procedimento));
            List<Callable<Integer>> pedidos = List.of(
                    () -> chamar(HttpMethod.DELETE, "/api/agendamentos/" + consultaId, dono, null).getStatus(),
                    () -> chamar(HttpMethod.POST, "/api/agendamentos", dono, nova).getStatus(),
                    () -> chamar(HttpMethod.POST, BASE + "/" + id + "/desfazer-aprovacao", dono, null).getStatus());
            ExecutorService linhas = Executors.newFixedThreadPool(3);
            try {
                for (var resultado : linhas.invokeAll(pedidos)) {
                    assertTrue(resultado.get() < 500, "resposta " + resultado.get());
                }
            } finally {
                linhas.shutdown();
            }

            boolean temConsulta = mongoTemplate.exists(Query.query(Criteria.where("procedimentoId").is(procedimento)
                    .and("status").ne(StatusAgendamentoEnum.CANCELADO)), Agendamento.class);
            Procedimento p = mongoTemplate.findById(procedimento, Procedimento.class);
            if (temConsulta) {
                assertNotNull(p, "volta " + volta + ": consulta sem procedimento");
                assertEquals(StatusProcedimentoEnum.AGENDADO, p.getStatus(), "volta " + volta);
            } else if (p != null) {
                assertEquals(StatusProcedimentoEnum.ORCADO, p.getStatus(), "volta " + volta);
            }
        }
    }
}
