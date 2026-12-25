package com.example.demo.controller;

import com.example.demo.enums.CicloAssinaturaEnum;
import com.example.demo.enums.NomeProcedimentoEnum;
import com.example.demo.enums.OrigemPercentualEnum;
import com.example.demo.enums.PermissaoEnum;
import com.example.demo.enums.PlanoEnum;
import com.example.demo.enums.RoleEnum;
import com.example.demo.enums.StatusAgendamentoEnum;
import com.example.demo.enums.StatusCobrancaAsaasEnum;
import com.example.demo.enums.StatusFinanceiroEnum;
import com.example.demo.enums.StatusOrcamentoEnum;
import com.example.demo.enums.StatusProcedimentoEnum;
import com.example.demo.enums.TipoPagamentoProcedimentoEnum;
import com.example.demo.model.Agendamento;
import com.example.demo.model.AsaasCobrancaPaciente;
import com.example.demo.model.AsaasNotaFiscal;
import com.example.demo.model.Clinica;
import com.example.demo.model.ContaReceber;
import com.example.demo.model.Convenio;
import com.example.demo.model.Dentista;
import com.example.demo.model.Orcamento;
import com.example.demo.model.Paciente;
import com.example.demo.model.Procedimento;
import com.example.demo.model.Recebimento;
import com.example.demo.model.User;
import com.example.demo.util.FusoBrasil;
import org.bson.types.ObjectId;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIf;
import org.mockito.invocation.InvocationOnMock;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;
import org.springframework.data.mongodb.core.query.UpdateDefinition;
import org.springframework.http.HttpMethod;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ObjectNode;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;
import java.util.function.Predicate;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.reset;

/** Aprovar, retomar, desfazer e proteger procedimentos (docs/plano-orcamento-paciente.md, fatia 3). */
@SpringBootTest(properties = "asaas.webhook-token=" + AssinaturaTestBase.TOKEN_WEBHOOK)
@AutoConfigureMockMvc
@EnabledIf("com.example.demo.controller.AssinaturaTestBase#mongoLocalDisponivel")
class OrcamentoAprovacaoIntegracaoTest extends AssinaturaTestBase {

    private static final String BANCO = "tmp_teste_aprovacao_" + UUID.randomUUID().toString().substring(0, 8);
    private static final String BASE = "/api/orcamentos";

    @DynamicPropertySource
    static void banco(DynamicPropertyRegistry registro) {
        registro.add("spring.mongodb.uri", () -> "mongodb://localhost:27017/" + BANCO);
    }

    @MockitoSpyBean MongoTemplate espiao;

    private final LocalDate hoje = FusoBrasil.hoje();
    private Clinica clinica;
    private User dono;
    private Paciente paciente;
    private Dentista dentista;

    @BeforeEach
    void preparar() {
        clinica = clinica();
        ativa(clinica, PlanoEnum.PRO, CicloAssinaturaEnum.MENSAL, "sub_" + clinica.getId(), hoje.plusDays(10));
        dono = usuario(clinica, RoleEnum.PROPRIETARIO);
        paciente = paciente(Paciente.TipoPaciente.PARTICULAR);
        dentista = dentista(30.0);
    }

    @AfterEach
    void soltarEspiao() {
        reset(espiao);
    }

    // ───────────── apoio ─────────────

    private Paciente paciente(Paciente.TipoPaciente tipo) {
        Paciente p = new Paciente();
        p.setClinicaId(clinica.getId());
        p.setNomeCompleto("Mariana");
        p.setTipoPaciente(tipo);
        p.setAtivo(true);
        return mongoTemplate.save(p);
    }

    private Dentista dentista(Double percentual) {
        Dentista d = new Dentista();
        d.setClinicaId(clinica.getId());
        d.setNomeCompleto("Dra. Ana");
        d.setPercentualComissaoPadrao(percentual);
        d.setAtivo(true);
        return mongoTemplate.save(d);
    }

    private String item(long valor, Dentista d, String resto) {
        return "{\"nomeProcedimento\":\"RESTAURACAO_RESINA\",\"valorCentavos\":" + valor + ",\"dentistaId\":\"" + d.getId() + "\""
                + (resto.isEmpty() ? "" : "," + resto) + "}";
    }

    private String item(long valor) {
        return item(valor, dentista, "");
    }

    private String pagamento(long entrada, int parcelas) {
        return "{\"entradaCentavos\":" + entrada + ",\"vencimentoEntrada\":\"" + hoje + "\",\"numeroParcelas\":" + parcelas
                + ",\"primeiroVencimento\":\"" + hoje.plusDays(30) + "\",\"formaPagamento\":\"PIX\"}";
    }

    private Procedimento orcado() {
        return mongoTemplate.save(Procedimento.builder().clinicaId(clinica.getId()).pacienteId(paciente.getId())
                .nomeProcedimento(NomeProcedimentoEnum.PROFILAXIA).status(StatusProcedimentoEnum.ORCADO).valor(150.0)
                .dentistaId(dentista.getId()).percentualComissaoAplicado(45.0)
                .origemPercentualComissao(OrigemPercentualEnum.MANUAL).observacoesTecnicas("anotação clínica")
                .createdAt(LocalDateTime.now().withNano(0).minusDays(3))
                .updatedAt(LocalDateTime.now().withNano(0).minusDays(3)).build());
    }

    private JsonNode enviado(String itens, String extra) throws Exception {
        MockHttpServletResponse r = chamar(HttpMethod.POST, BASE, dono, "{\"pacienteId\":\"" + paciente.getId()
                + "\",\"itens\":[" + itens + "],\"pagamento\":" + pagamento(0, 2) + (extra.isEmpty() ? "" : "," + extra) + "}");
        assertEquals(201, r.getStatus(), r.getContentAsString());
        JsonNode o = json(r);
        return ok(enviar(id(o)));
    }

    /** Dois itens, o primeiro vindo de um "Orçado": passa por todos os passos. */
    private JsonNode comOrigem(Procedimento origem) throws Exception {
        return enviado(item(30000, dentista, "\"procedimentoOrigemId\":\"" + origem.getId() + "\"") + "," + item(20000), "");
    }

    private MockHttpServletResponse enviar(String id) throws Exception {
        return chamar(HttpMethod.POST, BASE + "/" + id + "/enviar", dono, "{\"revisao\":" + noBanco(id).getRevisao() + "}");
    }

    private String corpoAprovar(String id, List<Integer> itens, long total, String pagamento) {
        Orcamento o = noBanco(id);
        String escolhidos = String.join(",", itens.stream().map(i -> "\"" + o.getItens().get(i).getId() + "\"").toList());
        return "{\"revisao\":" + o.getRevisao() + ",\"itensAprovados\":[" + escolhidos + "],\"dataResposta\":\"" + hoje
                + "\",\"pagamento\":" + pagamento + ",\"totalEsperadoCentavos\":" + total + "}";
    }

    /** Todos os itens, entrada de R$ 100,00 e duas parcelas. */
    private String corpoAprovar(String id) {
        Orcamento o = noBanco(id);
        return corpoAprovar(id, java.util.stream.IntStream.range(0, o.getItens().size()).boxed().toList(),
                o.getTotalCentavos(), pagamento(10000, 2));
    }

    private MockHttpServletResponse aprovar(String id, String corpo) throws Exception {
        return chamar(HttpMethod.POST, BASE + "/" + id + "/aprovar", dono, corpo);
    }

    private String aprovado() throws Exception {
        String id = id(enviado(item(30000) + "," + item(20000), ""));
        ok(aprovar(id, corpoAprovar(id)));
        return id;
    }

    private MockHttpServletResponse desfazer(String id) throws Exception {
        return chamar(HttpMethod.POST, BASE + "/" + id + "/desfazer-aprovacao", dono, null);
    }

    private JsonNode ok(MockHttpServletResponse r) throws Exception {
        assertTrue(r.getStatus() == 200 || r.getStatus() == 201, r.getStatus() + " " + r.getContentAsString());
        return json(r);
    }

    private void conflito(MockHttpServletResponse r, String trecho) throws Exception {
        assertEquals(409, r.getStatus(), r.getContentAsString());
        assertTrue(json(r).get("mensagem").asString().contains(trecho), r.getContentAsString());
    }

    private static String id(JsonNode o) {
        return o.get("id").asString();
    }

    private static List<String> textos(JsonNode lista) {
        List<String> textos = new ArrayList<>();
        lista.forEach(a -> textos.add(a.asString()));
        return textos;
    }

    private JsonNode consultar(String id) throws Exception {
        return ok(get(BASE + "/" + id, dono));
    }

    private Orcamento noBanco(String id) {
        return mongoTemplate.findById(id, Orcamento.class);
    }

    private Procedimento procedimento(String id) {
        return mongoTemplate.findById(id, Procedimento.class);
    }

    private Query daClinica() {
        return Query.query(Criteria.where("clinicaId").is(clinica.getId()));
    }

    private List<ContaReceber> contas(String orcamentoId) {
        return mongoTemplate.find(daClinica().addCriteria(Criteria.where("orcamentoId").is(orcamentoId)), ContaReceber.class);
    }

    private List<Procedimento> procedimentos(String orcamentoId) {
        return mongoTemplate.find(daClinica().addCriteria(Criteria.where("orcamentoId").is(orcamentoId)), Procedimento.class);
    }

    private void expirarTrava(String id) {
        mongoTemplate.updateFirst(Query.query(Criteria.where("id").is(id)),
                new Update().set("aprovacao.travaEm", LocalDateTime.now().minusMinutes(5)), Orcamento.class);
    }

    private void assertAprovado(String id) {
        Orcamento o = noBanco(id);
        assertEquals(StatusOrcamentoEnum.APROVADO, o.getStatus());
        assertEquals(o.getAprovacao().getContas().size(), contas(id).size());
        assertEquals(o.getAprovacao().getItens().size(), procedimentos(id).size());
        assertEquals(o.getTotalCentavos(), contas(id).stream().mapToLong(c -> Math.round(c.getValorTotal() * 100)).sum());
        assertTrue(o.getItens().stream().allMatch(i -> Boolean.TRUE.equals(i.getAprovado()) && i.getProcedimentoId() != null));
    }

    private void assertDesfeito(String id, Procedimento origem) {
        Orcamento o = noBanco(id);
        assertEquals(StatusOrcamentoEnum.ENVIADO, o.getStatus());
        assertNull(o.getAprovacao());
        assertNull(o.getResposta());
        assertTrue(contas(id).isEmpty());
        assertTrue(procedimentos(id).isEmpty());
        assertTrue(o.getItens().stream().allMatch(i -> i.getAprovado() == null && i.getProcedimentoId() == null));
        assertEquals(1, mongoTemplate.count(daClinica(), Procedimento.class), "só a origem");
        assertEquals(0, mongoTemplate.count(daClinica(), ContaReceber.class));
        if (origem != null) {
            assertEquals(origem, procedimento(origem.getId()), "o Orçado volta exatamente ao que era");
        }
    }

    // ───────────── queda e sabotagem ─────────────

    /** Um pedido feito no meio de outro roda em outra linha de execução, para não limpar a sessão do primeiro. */
    private static void noMeio(Callable<?> pedido) {
        java.util.concurrent.CompletableFuture.runAsync(() -> {
            try {
                pedido.call();
            } catch (Exception e) {
                throw new AssertionError(e);
            }
        }).join();
    }

    private static final class Queda extends RuntimeException {
    }

    private static boolean doDiario(InvocationOnMock chamada) {
        Object alvo = chamada.getMethod().getName().equals("insert") ? chamada.getArgument(0).getClass()
                : chamada.getArgument(chamada.getArguments().length - 1);
        return alvo == Orcamento.class || alvo == Procedimento.class || alvo == ContaReceber.class
                || chamada.getArgument(0) instanceof Procedimento || chamada.getArgument(0) instanceof ContaReceber;
    }

    /** Antes de cada gravação de orçamento, procedimento ou conta feita pelo pedido. */
    private void aoGravar(Consumer<InvocationOnMock> antes) {
        AtomicBoolean dentro = new AtomicBoolean();
        org.mockito.stubbing.Answer<Object> resposta = chamada -> {
            if (doDiario(chamada) && dentro.compareAndSet(false, true)) {
                try {
                    antes.accept(chamada);
                } finally {
                    dentro.set(false);
                }
            }
            return chamada.callRealMethod();
        };
        doAnswer(resposta).when(espiao).updateFirst(any(Query.class), any(UpdateDefinition.class), any(Class.class));
        doAnswer(resposta).when(espiao).insert(any(Object.class));
        doAnswer(resposta).when(espiao).remove(any(Query.class), any(Class.class));
    }

    /** Derruba o pedido antes da n-ésima gravação. False se ele terminou antes disso. */
    private boolean quedaNa(int n, Consumer<InvocationOnMock> sabotagem, Callable<MockHttpServletResponse> pedido)
            throws Exception {
        return queda(new Predicate<>() {
            private final AtomicInteger contagem = new AtomicInteger();

            @Override
            public boolean test(InvocationOnMock chamada) {
                return contagem.incrementAndGet() == n;
            }
        }, sabotagem, pedido);
    }

    private boolean queda(Predicate<InvocationOnMock> onde, Consumer<InvocationOnMock> sabotagem,
                          Callable<MockHttpServletResponse> pedido) throws Exception {
        AtomicBoolean caiu = new AtomicBoolean();
        aoGravar(chamada -> {
            if (onde.test(chamada)) {
                caiu.set(true);
                throw new Queda();
            }
            sabotagem.accept(chamada);
        });
        try {
            pedido.call();
        } catch (Exception e) {
            assertTrue(caiu.get(), e.toString());
        } finally {
            reset(espiao);
        }
        return caiu.get();
    }

    private static final Consumer<InvocationOnMock> SEM_SABOTAGEM = chamada -> {
    };

    private static boolean insereConta(InvocationOnMock chamada) {
        return chamada.getArgument(0) instanceof ContaReceber;
    }

    /** Antes de gravar a última conta, ocupa a parcela dela com outra: a aprovação precisa ser devolvida. */
    private Consumer<InvocationOnMock> contaNoCaminho(int ultima) {
        AtomicInteger contas = new AtomicInteger();
        return chamada -> {
            if (insereConta(chamada) && contas.incrementAndGet() == ultima) {
                ContaReceber c = chamada.getArgument(0);
                ContaReceber outra = ContaReceber.builder().id(new ObjectId().toHexString()).clinicaId(c.getClinicaId())
                        .pacienteId(c.getPacienteId()).geradaDoProcedimentoId(c.getGeradaDoProcedimentoId())
                        .parcelaAtual(c.getParcelaAtual()).descricao("outra").valorTotal(1.0).build();
                mongoTemplate.insert(outra, "contas_receber");
            }
        };
    }

    // ───────────── aprovar ─────────────

    @Test
    void aprovaOExemploDaSecao41_EmOitoContasEmSequencia() throws Exception {
        String id = id(enviado(item(80000) + "," + item(140000) + "," + item(30000) + "," + item(20000),
                "\"desconto\":{\"tipo\":\"PERCENTUAL\",\"valor\":500}"));
        String corpo = corpoAprovar(id, List.of(0, 1, 2, 3), 256500, pagamento(56500, 4));

        JsonNode previa = ok(chamar(HttpMethod.POST, BASE + "/" + id + "/aprovacao/previa", dono, corpo));
        assertEquals(8, previa.get("quantidadeContas").asInt());
        assertEquals(0, contas(id).size(), "a prévia não grava");
        JsonNode o = ok(aprovar(id, corpo));

        assertEquals("APROVADO", o.get("status").asString());
        assertEquals(8, o.get("contasGeradas").get("quantidade").asInt());
        assertEquals(256500, o.get("contasGeradas").get("totalCentavos").asLong());
        assertEquals(previa.get("vencimentos"), o.get("vencimentos"));
        assertEquals(56500, o.get("pagamentoAprovado").get("entradaCentavos").asLong());
        assertEquals(0, o.get("pagamento").get("entradaCentavos").asLong(), "o enviado continua");
        assertEquals(List.of("DESFAZER", "DUPLICAR"), textos(o.get("acoes")));
        assertAprovado(id);

        List<ContaReceber> contas = contas(id);
        ContaReceber entrada = contas.stream().filter(c -> c.getParcelaOrcamento() == 0).findFirst().orElseThrow();
        assertEquals(565.0, entrada.getValorTotal());
        assertEquals("Orçamento " + o.get("numero").asInt() + " · entrada · Restauração em Resina", entrada.getDescricao());
        assertEquals(30.0, entrada.getPercentualComissaoAplicado());
        assertNotNull(entrada.getGeradaDoProcedimentoId());
        Procedimento primeiro = procedimento(o.get("itens").get(0).get("procedimentoId").asString());
        assertEquals(760.0, primeiro.getValor());
        assertEquals(2, primeiro.getNumeroParcelas());
        assertEquals(noBanco(id).getEnviadoEm(), primeiro.getCreatedAt(), "a conversão conta no mês do envio");
        assertEquals(StatusProcedimentoEnum.ORCADO, primeiro.getStatus());
        conflito(aprovar(id, corpo), "já foi aprovado");
    }

    @Test
    void parcial_ReaproveitaOOrcadoEMantemAComissaoManual() throws Exception {
        Procedimento origem = orcado();
        Dentista fixo = dentista(null);
        fixo.setValorFixoPadraoCentavos(5000L);
        mongoTemplate.save(fixo);
        String id = id(enviado(item(30000, dentista, "\"procedimentoOrigemId\":\"" + origem.getId() + "\"") + ","
                + item(90000, fixo, "") + "," + item(15000), ""));

        JsonNode o = ok(aprovar(id, corpoAprovar(id, List.of(0, 1), 120000, pagamento(0, 2))));

        assertEquals("APROVADO_PARCIAL", o.get("status").asString());
        assertFalse(o.get("itens").get(2).get("aprovado").asBoolean());
        assertTrue(o.get("itens").get(2).get("procedimentoId").isNull());
        Procedimento assumido = procedimento(origem.getId());
        assertEquals(300.0, assumido.getValor());
        assertEquals(45.0, assumido.getPercentualComissaoAplicado(), "mesmo dentista preserva o retrato manual");
        assertEquals("anotação clínica", assumido.getObservacoesTecnicas());
        assertEquals(id, assumido.getOrcamentoId());
        Procedimento novo = procedimento(o.get("itens").get(1).get("procedimentoId").asString());
        assertEquals(5000L, novo.getValorFixoComissaoCentavos());
        assertNull(novo.getPercentualComissaoAplicado());
        assertTrue(contas(id).stream().filter(c -> c.getProcedimentoId().equals(novo.getId()))
                .allMatch(c -> c.getValorFixoComissaoCentavos() == 5000L));
        assertEquals(2, procedimentos(id).size());
    }

    @Test
    void itemDeConvenioNaoGeraConta_ETotalZeroDispensaPagamento() throws Exception {
        paciente = paciente(Paciente.TipoPaciente.CONVENIO);
        Convenio convenio = new Convenio();
        convenio.setClinicaId(clinica.getId());
        convenio.setNome("Plano Bom");
        convenio.setAtivo(true);
        convenio = mongoTemplate.save(convenio);
        String id = id(enviado(item(30000, dentista, "\"convenioId\":\"" + convenio.getId() + "\""), ""));

        JsonNode o = ok(aprovar(id, corpoAprovar(id, List.of(0), 0, "null")));

        assertEquals(0, o.get("contasGeradas").get("quantidade").asInt());
        assertTrue(contas(id).isEmpty());
        assertEquals(convenio.getId(), procedimentos(id).get(0).getConvenioId());
    }

    @Test
    void validacoesDaAprovacao() throws Exception {
        String id = id(enviado(item(30000) + "," + item(20000), ""));
        String certo = corpoAprovar(id);
        Orcamento o = noBanco(id);

        conflito(aprovar(id, certo.replace("\"totalEsperadoCentavos\":50000", "\"totalEsperadoCentavos\":1")), "O total mudou");
        conflito(aprovar(id, certo.replace("\"revisao\":" + o.getRevisao(), "\"revisao\":0")), "alterado por outra pessoa");
        String[][] campos = {
                {certo.replace("\"dataResposta\":\"" + hoje, "\"dataResposta\":\"" + hoje.plusDays(1)), "dataResposta"},
                {certo.replace("\"dataResposta\":\"" + hoje, "\"dataResposta\":\"" + hoje.minusDays(1)), "dataResposta"},
                {certo.replace(o.getItens().get(1).getId(), o.getItens().get(0).getId()), "itensAprovados"},
                {certo.replace(o.getItens().get(1).getId(), "outro"), "itensAprovados"},
                {certo.replace("\"vencimentoEntrada\":\"" + hoje, "\"vencimentoEntrada\":\"" + hoje.minusDays(1)),
                        "pagamento.vencimentoEntrada"},
                {certo.replace("\"formaPagamento\":\"PIX\"", "\"formaPagamento\":null"), "pagamento.formaPagamento"},
                {certo.replace(",\"totalEsperadoCentavos\":50000", ""), "totalEsperadoCentavos"}};
        for (String[] caso : campos) {
            MockHttpServletResponse r = aprovar(id, caso[0]);
            assertEquals(400, r.getStatus(), r.getContentAsString());
            assertTrue(json(r).get("mensagem").has(caso[1]), caso[1] + " " + r.getContentAsString());
        }
        assertEquals(400, aprovar(id, null).getStatus());

        paciente.setAtivo(false);
        mongoTemplate.save(paciente);
        assertEquals(404, aprovar(id, certo).getStatus());
        assertEquals(List.of(), textos(consultar(id).get("acoes")));
        assertEquals(0, mongoTemplate.count(daClinica(), ContaReceber.class));
    }

    @Test
    void vencidoAindaAceitaRespostaDadaDentroDaValidade() throws Exception {
        String id = id(enviado(item(30000), ""));
        mongoTemplate.updateFirst(Query.query(Criteria.where("id").is(id)), new Update()
                .set("validade", hoje.minusDays(1)).set("enviadoEm", LocalDateTime.now().minusDays(5)), Orcamento.class);
        assertTrue(textos(consultar(id).get("acoes")).contains("APROVAR"));
        String corpo = corpoAprovar(id, List.of(0), 30000, pagamento(0, 2));

        assertEquals(400, aprovar(id, corpo).getStatus(), "resposta de hoje está fora da validade");
        ok(aprovar(id, corpo.replace("\"dataResposta\":\"" + hoje, "\"dataResposta\":\"" + hoje.minusDays(1))));
    }

    @Test
    void origemIndisponivelNaoAprova() throws Exception {
        Procedimento origem = orcado();
        String id = id(comOrigem(origem));
        mongoTemplate.save(ContaReceber.builder().clinicaId(clinica.getId()).procedimentoId(origem.getId()).build());

        conflito(aprovar(id, corpoAprovar(id)), "foi alterado ou já tem conta a receber");
        assertEquals(StatusOrcamentoEnum.ENVIADO, noBanco(id).getStatus());
    }

    @Test
    void doisPedidosSimultaneos_GeramUmaVez() throws Exception {
        for (int volta = 0; volta < 10; volta++) {
            String id = id(enviado(item(30000) + "," + item(20000), ""));
            String corpo = corpoAprovar(id);
            var executor = Executors.newFixedThreadPool(2);
            try {
                var largada = new CountDownLatch(1);
                Callable<Integer> pedido = () -> {
                    largada.await();
                    return aprovar(id, corpo).getStatus();
                };
                var um = executor.submit(pedido);
                var outro = executor.submit(pedido);
                largada.countDown();
                assertEquals(List.of(200, 409), java.util.stream.Stream.of(um.get(), outro.get()).sorted().toList());
            } finally {
                executor.shutdownNow();
            }
            assertAprovado(id);
        }
    }

    // ───────────── queda e retomada ─────────────

    @Test
    void quedaAntesDeCadaGravacaoDaAprovacao_ERetomada() throws Exception {
        int quedas = 0;
        for (int n = 1; ; n++) {
            preparar();
            String id = id(comOrigem(orcado()));
            String corpo = corpoAprovar(id);
            if (!quedaNa(n, SEM_SABOTAGEM, () -> aprovar(id, corpo))) {
                assertAprovado(id);
                break;
            }
            quedas++;
            if (noBanco(id).getStatus() == StatusOrcamentoEnum.ENVIADO) {
                ok(aprovar(id, corpo));
            } else {
                assertEquals(List.of("CONCLUIR_APROVACAO"), textos(consultar(id).get("acoes")));
                conflito(aprovar(id, null), "Aguarde um minuto");
                expirarTrava(id);
                // Não depende do paciente ativo, e o corpo é ignorado
                paciente.setAtivo(false);
                mongoTemplate.save(paciente);
                ok(aprovar(id, "{\"revisao\":999}"));
            }
            assertAprovado(id);
            assertEquals(2, mongoTemplate.count(daClinica(), Procedimento.class), "queda " + n);
        }
        assertTrue(quedas >= 10, "quedas: " + quedas);
    }

    @Test
    void contaJaPagaNaoESobrescritaNaRetomada() throws Exception {
        String id = id(enviado(item(30000) + "," + item(20000), ""));
        String corpo = corpoAprovar(id);
        assertTrue(queda(c -> c.getArgument(c.getArguments().length - 1) == Orcamento.class
                && c.getArgument(1).toString().contains("APROVADO"), SEM_SABOTAGEM, () -> aprovar(id, corpo)));
        ContaReceber paga = contas(id).get(0);
        paga.setValorPago(paga.getValorTotal());
        paga.setStatus(StatusFinanceiroEnum.PAGO);
        mongoTemplate.save(paga);
        expirarTrava(id);

        ok(aprovar(id, null));

        assertEquals(StatusFinanceiroEnum.PAGO, mongoTemplate.findById(paga.getId(), ContaReceber.class).getStatus());
        assertAprovado(id);
    }

    @Test
    void conflitoNoMeio_DevolveTudo_InclusiveComQuedaEmCadaPassoDaDevolucao() throws Exception {
        int quedas = 0;
        for (int n = 1; ; n++) {
            preparar();
            Procedimento origem = orcado();
            String id = id(comOrigem(origem));
            Procedimento antes = procedimento(origem.getId());
            String corpo = corpoAprovar(id);
            int ultima = ok(chamar(HttpMethod.POST, BASE + "/" + id + "/aprovacao/previa", dono, corpo))
                    .get("quantidadeContas").asInt();
            AtomicInteger resultado = new AtomicInteger();

            boolean caiu = quedaNa(n, contaNoCaminho(ultima), () -> {
                MockHttpServletResponse r = aprovar(id, corpo);
                resultado.set(r.getStatus());
                return r;
            });

            if (caiu) {
                quedas++;
                if (noBanco(id).getStatus() == StatusOrcamentoEnum.APROVANDO) {
                    expirarTrava(id);
                    int status = aprovar(id, null).getStatus();
                    assertTrue(status == 409 || status == 200, "queda " + n + ": " + status);
                    // Caiu antes do conflito: a retomada simplesmente conclui
                    if (status == 200) {
                        assertAprovado(id);
                        continue;
                    }
                }
            } else {
                assertEquals(409, resultado.get());
            }
            if (noBanco(id).getStatus() == StatusOrcamentoEnum.ENVIADO && noBanco(id).getAprovacao() == null) {
                assertTrue(contas(id).isEmpty(), "queda " + n);
                assertTrue(procedimentos(id).isEmpty(), "queda " + n);
                assertEquals(antes, procedimento(origem.getId()), "queda " + n);
                assertEquals(1, mongoTemplate.count(daClinica(), Procedimento.class), "queda " + n);
            }
            if (!caiu) {
                break;
            }
        }
        assertTrue(quedas >= 12, "quedas: " + quedas);
    }

    @Test
    void devolucaoParaNaContaComMovimento_EConcluiDepois() throws Exception {
        String id = id(enviado(item(30000) + "," + item(20000), ""));
        String corpo = corpoAprovar(id);
        AtomicInteger inseridas = new AtomicInteger();
        List<String> primeira = new ArrayList<>();
        Consumer<InvocationOnMock> pagaAPrimeira = chamada -> {
            if (insereConta(chamada)) {
                if (inseridas.incrementAndGet() == 1) {
                    primeira.add(((ContaReceber) chamada.getArgument(0)).getId());
                } else if (inseridas.get() == 2) {
                    mongoTemplate.updateFirst(Query.query(Criteria.where("id").is(primeira.get(0))),
                            new Update().set("valorPago", 1.0), ContaReceber.class);
                }
            }
        };
        Consumer<InvocationOnMock> conflito = contaNoCaminho(3);
        aoGravar(pagaAPrimeira.andThen(conflito));

        conflito(aprovar(id, corpo), "há conta com pagamento ou cobrança");

        reset(espiao);
        assertEquals(StatusOrcamentoEnum.APROVANDO, noBanco(id).getStatus());
        assertNotNull(mongoTemplate.findById(primeira.get(0), ContaReceber.class), "nada com movimento é apagado");
        mongoTemplate.updateFirst(Query.query(Criteria.where("id").is(primeira.get(0))), new Update().set("valorPago", 0.0),
                ContaReceber.class);
        assertEquals(409, aprovar(id, null).getStatus());
        assertEquals(StatusOrcamentoEnum.ENVIADO, noBanco(id).getStatus(), "quem devolve não volta a avançar");
        assertTrue(contas(id).isEmpty());
    }

    // ───────────── desfazer ─────────────

    @Test
    void desfazVoltaAEnviado_ComQuemAprovouNoHistorico() throws Exception {
        Procedimento origem = orcado();
        String id = id(comOrigem(origem));
        Procedimento antes = procedimento(origem.getId());
        ok(aprovar(id, corpoAprovar(id)));
        ContaReceber excluida = contas(id).get(0);
        mongoTemplate.remove(excluida);
        User socio = usuario(clinica, RoleEnum.SOCIO);
        paciente.setAtivo(false);
        mongoTemplate.save(paciente);
        assertEquals(List.of("DESFAZER"), textos(consultar(id).get("acoes")), "não depende do paciente ativo");

        JsonNode o = ok(chamar(HttpMethod.POST, BASE + "/" + id + "/desfazer-aprovacao", socio, null));

        assertEquals("ENVIADO", o.get("status").asString());
        assertTrue(o.get("pagamentoAprovado").isNull());
        JsonNode evento = o.get("historico").get(o.get("historico").size() - 1);
        assertEquals("APROVACAO_DESFEITA", evento.get("evento").asString());
        assertEquals(socio.getId(), evento.get("por").get("usuarioId").asString());
        assertEquals(dono.getId(), evento.get("aprovadoPor").get("usuarioId").asString());
        assertEquals(50000, evento.get("totalCentavos").asLong());
        assertDesfeito(id, antes);
        conflito(desfazer(id), "situação atual");
    }

    @Test
    void desfazerExigeAsDuasPermissoes() throws Exception {
        String id = aprovado();
        for (PermissaoEnum so : PermissaoEnum.values()) {
            if (so != PermissaoEnum.PROCEDIMENTOS && so != PermissaoEnum.AUDITORIA_FINANCEIRA) {
                continue;
            }
            User parcial = usuario(clinica, RoleEnum.RECEPCIONISTA);
            parcial.setPermissoes(EnumSet.of(so));
            parcial = userRepository.save(parcial);
            assertEquals(403, chamar(HttpMethod.POST, BASE + "/" + id + "/desfazer-aprovacao", parcial, null).getStatus());
            if (so == PermissaoEnum.PROCEDIMENTOS) {
                assertEquals(List.of("DUPLICAR"), textos(ok(get(BASE + "/" + id, parcial)).get("acoes")));
            }
        }
        assertAprovado(id);
    }

    private void bloqueado(String mensagem, Consumer<String> impedir) throws Exception {
        String id = aprovado();
        impedir.accept(id);
        conflito(desfazer(id), mensagem);
        assertEquals(StatusOrcamentoEnum.APROVADO, noBanco(id).getStatus(), mensagem);
        assertEquals(2, procedimentos(id).size(), mensagem);
    }

    private void alterarConta(String id, Update mudanca) {
        mongoTemplate.updateFirst(Query.query(Criteria.where("id").is(contas(id).get(0).getId())), mudanca, ContaReceber.class);
    }

    private AsaasCobrancaPaciente cobranca(String contaId, StatusCobrancaAsaasEnum status) {
        AsaasCobrancaPaciente c = AsaasCobrancaPaciente.builder().clinicaId(clinica.getId()).contaReceberId(contaId).build();
        c.mudarStatus(status);
        return c;
    }

    @Test
    void cadaBloqueioDoDesfazer() throws Exception {
        bloqueado("recebimento", id -> alterarConta(id, new Update().set("valorPago", 1.0)));
        bloqueado("recebimento", id -> alterarConta(id, new Update().set("status", StatusFinanceiroEnum.PAGO)));
        // Recebimento estornado: valor pago zerado, mas o registro fica
        bloqueado("recebimento", id -> alterarConta(id, new Update().push("recebimentos", new Recebimento())));
        bloqueado("nota fiscal", id -> mongoTemplate.save(AsaasNotaFiscal.builder().clinicaId(clinica.getId())
                .contaReceberId(contas(id).get(0).getId()).build()));
        for (StatusCobrancaAsaasEnum status : StatusCobrancaAsaasEnum.values()) {
            if (status != StatusCobrancaAsaasEnum.REMOVIDA) {
                bloqueado("cobrança no Asaas", id -> mongoTemplate.save(cobranca(contas(id).get(0).getId(), status)));
            }
        }
        bloqueado("consulta", id -> consulta(procedimentos(id).get(0).getId(), StatusAgendamentoEnum.AGENDADO));
        for (StatusProcedimentoEnum status : StatusProcedimentoEnum.values()) {
            if (status != StatusProcedimentoEnum.ORCADO) {
                bloqueado("já foi agendado", id -> mongoTemplate.updateFirst(
                        Query.query(Criteria.where("id").is(procedimentos(id).get(0).getId())),
                        new Update().set("status", status), Procedimento.class));
            }
        }
        bloqueado("conta criada à mão", id -> mongoTemplate.save(ContaReceber.builder().clinicaId(clinica.getId())
                .procedimentoId(procedimentos(id).get(0).getId()).build()));
        bloqueado("já foram enviados em outro", id -> mongoTemplate.updateFirst(Query.query(Criteria.where("id").is(id)),
                new Update().set("sucessorId", "outro"), Orcamento.class));

        String id = aprovado();
        mongoTemplate.save(cobranca(contas(id).get(0).getId(), StatusCobrancaAsaasEnum.REMOVIDA));
        consulta(procedimentos(id).get(0).getId(), StatusAgendamentoEnum.CANCELADO);
        alterarConta(id, new Update().set("status", StatusFinanceiroEnum.CANCELADO));
        ok(desfazer(id));
    }

    private void consulta(String procedimentoId, StatusAgendamentoEnum status) {
        Agendamento a = new Agendamento();
        a.setClinicaId(clinica.getId());
        a.setProcedimentoId(procedimentoId);
        a.setStatus(status);
        mongoTemplate.save(a);
    }

    @Test
    void quedaAntesDeCadaGravacaoDoDesfazer_ERetomada() throws Exception {
        int quedas = 0;
        for (int n = 1; ; n++) {
            preparar();
            Procedimento origem = orcado();
            String id = id(comOrigem(origem));
            Procedimento antes = procedimento(origem.getId());
            ok(aprovar(id, corpoAprovar(id)));
            if (!quedaNa(n, SEM_SABOTAGEM, () -> desfazer(id))) {
                assertDesfeito(id, antes);
                break;
            }
            quedas++;
            if (noBanco(id).getStatus() == StatusOrcamentoEnum.DESFAZENDO) {
                assertEquals(List.of("CONCLUIR_CORRECAO"), textos(consultar(id).get("acoes")));
                conflito(desfazer(id), "Aguarde um minuto");
                conflito(chamar(HttpMethod.POST, BASE + "/" + id + "/duplicar", dono, null), "situação atual");
                expirarTrava(id);
            }
            ok(desfazer(id));
            assertDesfeito(id, antes);
        }
        assertTrue(quedas >= 10, "quedas: " + quedas);
    }

    /** Na hora de remover a última conta, ela recebe um pagamento. */
    private Consumer<InvocationOnMock> pagamentoDuranteACorrecao(String id, AtomicBoolean pagou) {
        int total = contas(id).size();
        AtomicInteger removidas = new AtomicInteger();
        return chamada -> {
            if (chamada.getMethod().getName().equals("remove") && chamada.getArgument(1) == ContaReceber.class
                    && removidas.incrementAndGet() == total) {
                mongoTemplate.updateFirst(daClinica().addCriteria(Criteria.where("orcamentoId").is(id)),
                        new Update().set("valorPago", 1.0), "contas_receber");
                pagou.set(true);
            }
        };
    }

    @Test
    void pagamentoDuranteACorrecao_RecriaTudo_InclusiveComQuedaEmCadaPassoDaDevolucao() throws Exception {
        int quedas = 0;
        for (int n = 1; ; n++) {
            preparar();
            String id = id(comOrigem(orcado()));
            ok(aprovar(id, corpoAprovar(id)));
            List<String> contasAntes = contas(id).stream().map(ContaReceber::getId).sorted().toList();
            AtomicBoolean pagou = new AtomicBoolean();
            AtomicInteger resultado = new AtomicInteger();

            boolean caiu = quedaNa(n, pagamentoDuranteACorrecao(id, pagou), () -> {
                MockHttpServletResponse r = desfazer(id);
                resultado.set(r.getStatus());
                return r;
            });

            if (caiu) {
                quedas++;
                // Sem o pagamento ainda, a retomada concluiria a correção
                if (!pagou.get()) {
                    continue;
                }
                if (noBanco(id).getStatus() == StatusOrcamentoEnum.DESFAZENDO) {
                    expirarTrava(id);
                    conflito(desfazer(id), "recebimento");
                }
            } else {
                assertEquals(409, resultado.get());
            }
            assertEquals(StatusOrcamentoEnum.APROVADO, noBanco(id).getStatus(), "queda " + n);
            assertEquals(contasAntes, contas(id).stream().map(ContaReceber::getId).sorted().toList(), "queda " + n);
            assertEquals(2, procedimentos(id).size(), "queda " + n);
            assertTrue(contas(id).stream().anyMatch(c -> c.getValorPago() == 1.0), "o pagamento fica");
            if (!caiu) {
                break;
            }
        }
        assertTrue(quedas >= 12, "quedas: " + quedas);
    }

    @Test
    void cobrancaCriadaDuranteACorrecao_Devolve() throws Exception {
        String id = aprovado();
        String conta = contas(id).get(0).getId();
        aoGravar(chamada -> {
            if (chamada.getMethod().getName().equals("remove")
                    && mongoTemplate.count(daClinica(), AsaasCobrancaPaciente.class) == 0) {
                mongoTemplate.save(cobranca(conta, StatusCobrancaAsaasEnum.CRIANDO));
            }
        });

        conflito(desfazer(id), "cobrança no Asaas");

        reset(espiao);
        assertAprovado(id);
    }

    // ───────────── cópias: as quatro ordens da seção 5.4 ─────────────

    private String parcial() throws Exception {
        String id = id(enviado(item(30000) + "," + item(20000), ""));
        ok(aprovar(id, corpoAprovar(id, List.of(0), 30000, pagamento(0, 2))));
        return id;
    }

    private String duplicar(String id, boolean restantes) throws Exception {
        return id(ok(chamar(HttpMethod.POST, BASE + "/" + id + "/duplicar", dono, "{\"somenteNaoAprovados\":" + restantes + "}")));
    }

    @Test
    void copiaDosRestantesHerdaAEscolhaDoDocumento() throws Exception {
        String id = parcial();
        mongoTemplate.updateFirst(Query.query(Criteria.where("id").is(id)),
                new Update().set("exibirDocumentoClinica", false), Orcamento.class);

        assertEquals(Boolean.FALSE, noBanco(duplicar(id, true)).getExibirDocumentoClinica());
    }

    @Test
    void copiaEnviadaBloqueiaODesfazer() throws Exception {
        String id = parcial();
        String copia = duplicar(id, true);
        assertEquals(noBanco(id).getAprovacao().getId(), noBanco(copia).getRestanteDaAprovacaoId());
        ok(enviar(copia));

        assertEquals(copia, noBanco(id).getSucessorId(), "o aprovado em parte também recebe o sucessor");
        assertFalse(textos(consultar(id).get("acoes")).contains("DESFAZER"), "com sucessor, a ação some");
        conflito(desfazer(id), "já foram enviados em outro orçamento");
        conflito(chamar(HttpMethod.POST, BASE + "/" + id + "/duplicar", dono, "{\"somenteNaoAprovados\":true}"),
                "Já existe um orçamento enviado");
        duplicar(id, false);
    }

    @Test
    void copiaDosRestantesSoValeParaAMesmaAprovacao() throws Exception {
        String id = parcial();
        String copia = duplicar(id, true);
        ok(desfazer(id));
        conflito(enviar(copia), "mudou depois desta cópia");

        ok(aprovar(id, corpoAprovar(id, List.of(0), 30000, pagamento(0, 2))));
        conflito(enviar(copia), "mudou depois desta cópia");
        assertNull(noBanco(id).getSucessorId());
        assertEquals(StatusOrcamentoEnum.RASCUNHO, noBanco(copia).getStatus());
        ok(enviar(duplicar(id, true)));
    }

    @Test
    void copiaCompletaEnviadaDuranteACorrecao_DeixaOOriginalSemPoderSerAprovado() throws Exception {
        String id = parcial();
        String copia = duplicar(id, false);
        AtomicBoolean feito = new AtomicBoolean();
        aoGravar(chamada -> {
            if (chamada.getMethod().getName().equals("remove") && feito.compareAndSet(false, true)) {
                noMeio(() -> ok(enviar(copia)));
            }
        });

        ok(desfazer(id));

        reset(espiao);
        assertEquals(StatusOrcamentoEnum.ENVIADO, noBanco(id).getStatus());
        assertEquals(copia, noBanco(id).getSucessorId());
        conflito(aprovar(id, corpoAprovar(id)), "Já existe um orçamento enviado");
    }

    @Test
    void aprovacaoSimultaneaAoEnvioDeVersaoEDeCopia() throws Exception {
        for (int volta = 0; volta < 20; volta++) {
            boolean versao = volta % 2 == 0;
            String id = id(enviado(item(30000), ""));
            String outro = id(ok(chamar(HttpMethod.POST, BASE + "/" + id + (versao ? "/nova-versao" : "/duplicar"), dono, null)));
            String corpo = corpoAprovar(id, List.of(0), 30000, pagamento(0, 2));
            String envio = "{\"revisao\":" + noBanco(outro).getRevisao() + "}";
            var executor = Executors.newFixedThreadPool(2);
            try {
                var largada = new CountDownLatch(1);
                var um = executor.submit(() -> {
                    largada.await();
                    return aprovar(id, corpo).getStatus();
                });
                var dois = executor.submit(() -> {
                    largada.await();
                    return chamar(HttpMethod.POST, BASE + "/" + outro + "/enviar", dono, envio).getStatus();
                });
                largada.countDown();
                assertTrue(um.get() < 500 && dois.get() < 500);
            } finally {
                executor.shutdownNow();
            }
            Orcamento original = noBanco(id);
            boolean outroEnviado = noBanco(outro).getStatus() == StatusOrcamentoEnum.ENVIADO;
            if (original.getStatus() == StatusOrcamentoEnum.APROVADO) {
                assertAprovado(id);
                assertFalse(versao && outroEnviado, "aprovado não é substituído por versão");
            } else {
                assertEquals(versao ? StatusOrcamentoEnum.SUBSTITUIDO : StatusOrcamentoEnum.ENVIADO, original.getStatus());
                assertTrue(outroEnviado);
                assertTrue(contas(id).isEmpty());
            }
            assertEquals(outroEnviado, outro.equals(original.getSucessorId()), "volta " + volta);
        }
    }

    // ───────────── proteção dos procedimentos ─────────────

    private MockHttpServletResponse editar(String procedimentoId, Consumer<ObjectNode> mudanca) throws Exception {
        ObjectNode p = (ObjectNode) json(get("/api/procedimentos/" + procedimentoId, dono));
        mudanca.accept(p);
        return chamar(HttpMethod.PUT, "/api/procedimentos/" + procedimentoId, dono, JSON.writeValueAsString(p));
    }

    private void protegido(String procedimentoId) throws Exception {
        ok(editar(procedimentoId, p -> p.put("observacoesTecnicas", "livre")));
        ok(editar(procedimentoId, p -> p.put("orcamentoId", "forjado")));
        conflito(editar(procedimentoId, p -> p.put("valor", 1.0)), "faz parte do orçamento");
        conflito(editar(procedimentoId, p -> p.put("nomeProcedimento", "PROFILAXIA")), "faz parte do orçamento");
        conflito(editar(procedimentoId, p -> p.put("dataPrimeiroPagamento", hoje.plusYears(1).toString())),
                "faz parte do orçamento");
        String outro = paciente(Paciente.TipoPaciente.PARTICULAR).getId();
        Convenio convenio = new Convenio();
        convenio.setClinicaId(clinica.getId());
        convenio.setNome("Convênio " + UUID.randomUUID().toString().substring(0, 6));
        convenio.setAtivo(true);
        String convenioId = mongoTemplate.save(convenio).getId();
        conflito(editar(procedimentoId, p -> p.put("pacienteId", outro)), "faz parte do orçamento");
        conflito(editar(procedimentoId, p -> p.put("convenioId", convenioId)), "faz parte do orçamento");
        conflito(editar(procedimentoId, p -> p.put("tipoPagamento", "A_VISTA")), "faz parte do orçamento");
        conflito(editar(procedimentoId, p -> p.put("formaPagamento", "DINHEIRO")), "faz parte do orçamento");
        conflito(editar(procedimentoId, p -> p.put("numeroParcelas", 9)), "faz parte do orçamento");
        assertEquals(paciente.getId(), procedimento(procedimentoId).getPacienteId());
        conflito(chamar(HttpMethod.DELETE, "/api/procedimentos/" + procedimentoId, dono, null), "faz parte do orçamento");
        conflito(chamar(HttpMethod.POST, "/api/procedimentos/" + procedimentoId + "/contas-receber", dono, null),
                "faz parte do orçamento");
    }

    @Test
    void procedimentoAprovadoEProtegido_DuranteEDepoisDaAprovacaoEDaCorrecao() throws Exception {
        String id = id(enviado(item(30000) + "," + item(20000), ""));
        AtomicBoolean conferido = new AtomicBoolean();
        Consumer<InvocationOnMock> mexer = chamada -> {
            boolean noMeio = insereConta(chamada) || (chamada.getMethod().getName().equals("remove")
                    && chamada.getArgument(1) == ContaReceber.class);
            if (noMeio && conferido.compareAndSet(false, true)) {
                String procedimentoId = procedimentos(id).get(0).getId();
                noMeio(() -> {
                    protegido(procedimentoId);
                    return null;
                });
            }
        };
        String corpo = corpoAprovar(id);
        aoGravar(mexer);
        ok(aprovar(id, corpo));
        assertTrue(conferido.getAndSet(false));
        reset(espiao);
        protegido(procedimentos(id).get(0).getId());

        aoGravar(mexer);
        ok(desfazer(id));
        assertTrue(conferido.get());
        assertTrue(contas(id).isEmpty());
        assertTrue(procedimentos(id).isEmpty());
    }

    @Test
    void vinculoComOrcamentoNaoEntraPelaRequisicao() throws Exception {
        String forjado = "\"orcamentoId\":\"forjado\",\"orcamentoNumero\":9,\"parcelaOrcamento\":1";
        ok(chamar(HttpMethod.POST, "/api/procedimentos", dono, "{\"pacienteId\":\"" + paciente.getId()
                + "\",\"nomeProcedimento\":\"PROFILAXIA\"," + forjado + "}"));
        ok(chamar(HttpMethod.POST, "/api/contas-receber", dono, "{\"pacienteId\":\"" + paciente.getId()
                + "\",\"descricao\":\"x\",\"status\":\"PENDENTE\",\"valorTotal\":10,\"formaPagamento\":\"PIX\",\"dataVencimento\":\"" + hoje + "\","
                + forjado + "}"));

        Procedimento p = mongoTemplate.findOne(daClinica(), Procedimento.class);
        ContaReceber c = mongoTemplate.findOne(daClinica(), ContaReceber.class);
        assertNull(p.getOrcamentoId());
        assertNull(p.getOrcamentoNumero());
        assertNull(c.getOrcamentoId());
        assertNull(c.getParcelaOrcamento());
    }

    @Test
    void edicaoAbertaAntesDaAprovacaoNaoApagaOVinculo() throws Exception {
        Procedimento origem = orcado();
        AtomicBoolean feito = new AtomicBoolean();
        doAnswer(chamada -> {
            if (feito.compareAndSet(false, true)) {
                mongoTemplate.updateFirst(Query.query(Criteria.where("id").is(origem.getId())),
                        new Update().set("orcamentoId", "aprovado-agora"), Procedimento.class);
            }
            return chamada.callRealMethod();
        }).when(espiao).findAndReplace(any(Query.class), any(Procedimento.class));

        conflito(editar(origem.getId(), p -> p.put("observacoesTecnicas", "velho")), "alterado por outra pessoa");

        assertEquals("aprovado-agora", procedimento(origem.getId()).getOrcamentoId());
    }

    @Test
    void edicaoDoOrcadoDuranteAReserva_DevolveAAprovacao() throws Exception {
        Procedimento origem = orcado();
        String id = id(comOrigem(origem));
        AtomicBoolean feito = new AtomicBoolean();
        String corpo = corpoAprovar(id);
        aoGravar(chamada -> {
            if (chamada.getArgument(chamada.getArguments().length - 1) == Procedimento.class && feito.compareAndSet(false, true)) {
                mongoTemplate.updateFirst(Query.query(Criteria.where("id").is(origem.getId())),
                        new Update().set("updatedAt", LocalDateTime.now()), Procedimento.class);
            }
        });

        conflito(aprovar(id, corpo), "foi alterado ou já tem conta a receber");

        reset(espiao);
        assertEquals(StatusOrcamentoEnum.ENVIADO, noBanco(id).getStatus());
        assertNull(noBanco(id).getAprovacao());
        assertNull(procedimento(origem.getId()).getOrcamentoId());
    }

    // ───────────── revisão do Arquiteto ─────────────

    /** O corpo que PacienteProcedimentos.tsx monta ao salvar: o carregado, sem parcelas fora do parcelado. */
    private MockHttpServletResponse salvarPelaTela(String procedimentoId, Consumer<ObjectNode> mudanca) throws Exception {
        return editar(procedimentoId, p -> {
            if (!"PARCELADO".equals(p.path("tipoPagamento").asString(""))) {
                p.remove("numeroParcelas");
            }
            if (!p.path("convenioId").isString()) {
                p.remove("convenioId");
            }
            mudanca.accept(p);
        });
    }

    @Test
    void procedimentoAVistaEEditadoEConcluidoPelaTela() throws Exception {
        String id = id(enviado(item(30000), ""));
        ok(aprovar(id, corpoAprovar(id, List.of(0), 30000, pagamento(0, 1))));
        String procedimentoId = procedimentos(id).get(0).getId();
        assertEquals(1, procedimento(procedimentoId).getNumeroParcelas());
        assertNull(noBanco(id).getAprovacao().getPagamento().getVencimentoEntrada(), "sem entrada, sem vencimento dela");

        ok(salvarPelaTela(procedimentoId, p -> p.put("observacoesTecnicas", "pela tela")));
        ok(salvarPelaTela(procedimentoId, p -> {
            p.put("status", "CONCLUIDO");
            p.put("dataRealizacao", hoje.toString());
        }));

        Procedimento salvo = procedimento(procedimentoId);
        assertEquals(StatusProcedimentoEnum.CONCLUIDO, salvo.getStatus());
        assertEquals(1, salvo.getNumeroParcelas(), "o gravado continua");
        assertEquals(TipoPagamentoProcedimentoEnum.A_VISTA, salvo.getTipoPagamento());
        conflito(salvarPelaTela(procedimentoId, p -> {
            p.put("tipoPagamento", "PARCELADO");
            p.put("numeroParcelas", 3);
        }), "faz parte do orçamento");
    }

    private ContaReceber contaManual(ContaReceber modelo) {
        return ContaReceber.builder().clinicaId(clinica.getId()).pacienteId(paciente.getId())
                .procedimentoId(modelo.getProcedimentoId()).geradaDoProcedimentoId(modelo.getProcedimentoId())
                .parcelaAtual(modelo.getParcelaAtual()).descricao("manual").valorTotal(1.0).build();
    }

    private static boolean remove(InvocationOnMock chamada, Class<?> tipo) {
        return chamada.getMethod().getName().equals("remove") && chamada.getArgument(1) == tipo;
    }

    @Test
    void contaGeradaParaAOrigemDuranteODesfazer_NaoPrendeACorrecao() throws Exception {
        Procedimento origem = orcado();
        String id = id(comOrigem(origem));
        ok(aprovar(id, corpoAprovar(id)));
        ContaReceber daOrigem = contas(id).stream().filter(c -> c.getProcedimentoId().equals(origem.getId())).findFirst()
                .orElseThrow();
        AtomicBoolean feito = new AtomicBoolean();
        // O de origem já foi liberado quando o criado vai ser removido
        aoGravar(chamada -> {
            if (remove(chamada, Procedimento.class) && feito.compareAndSet(false, true)) {
                mongoTemplate.save(contaManual(daOrigem));
            }
        });

        ok(desfazer(id));

        reset(espiao);
        assertEquals(StatusOrcamentoEnum.ENVIADO, noBanco(id).getStatus());
        assertEquals("manual", mongoTemplate.findOne(daClinica(), ContaReceber.class).getDescricao());
    }

    @Test
    void refazerComContaNovaNaOrigem_Responde409ESoltaATrava() throws Exception {
        Procedimento origem = orcado();
        String id = id(comOrigem(origem));
        ok(aprovar(id, corpoAprovar(id)));
        ContaReceber daOrigem = contas(id).stream().filter(c -> c.getProcedimentoId().equals(origem.getId())).findFirst()
                .orElseThrow();
        String criado = procedimentos(id).stream().map(Procedimento::getId).filter(x -> !x.equals(origem.getId())).findFirst()
                .orElseThrow();
        AtomicBoolean feito = new AtomicBoolean();
        aoGravar(chamada -> {
            if (remove(chamada, Procedimento.class) && feito.compareAndSet(false, true)) {
                mongoTemplate.save(contaManual(daOrigem));
                consulta(criado, StatusAgendamentoEnum.AGENDADO);
            }
        });

        conflito(desfazer(id), "Há outra conta para um dos procedimentos");

        reset(espiao);
        assertEquals(StatusOrcamentoEnum.DESFAZENDO, noBanco(id).getStatus());
        assertNull(noBanco(id).getAprovacao().getTravaEm());
        mongoTemplate.remove(daClinica().addCriteria(Criteria.where("descricao").is("manual")), ContaReceber.class);
        assertEquals(409, desfazer(id).getStatus(), "conclui refazendo a aprovação");
        assertAprovado(id);
    }

    @Test
    void cobrancaCriadaDuranteADevolucao_ContaVoltaEADevolucaoPara() throws Exception {
        String id = id(enviado(item(30000) + "," + item(20000), ""));
        String corpo = corpoAprovar(id);
        Consumer<InvocationOnMock> caminho = contaNoCaminho(3);
        AtomicBoolean feito = new AtomicBoolean();
        aoGravar(chamada -> {
            caminho.accept(chamada);
            if (remove(chamada, ContaReceber.class) && feito.compareAndSet(false, true)) {
                String conta = noBanco(id).getAprovacao().getContas().get(0).getPlanejada().getId();
                mongoTemplate.save(cobranca(conta, StatusCobrancaAsaasEnum.CRIANDO));
            }
        });

        conflito(aprovar(id, corpo), "cobrança ou nota fiscal");

        reset(espiao);
        String cobrada = noBanco(id).getAprovacao().getContas().get(0).getPlanejada().getId();
        assertNotNull(mongoTemplate.findById(cobrada, ContaReceber.class), "volta com o mesmo id");
        assertEquals(2, procedimentos(id).size(), "os procedimentos ainda não foram tocados");
        assertEquals(StatusOrcamentoEnum.APROVANDO, noBanco(id).getStatus());
        mongoTemplate.remove(daClinica(), AsaasCobrancaPaciente.class);
        assertEquals(409, aprovar(id, corpo).getStatus(), "termina a devolução");
        assertEquals(StatusOrcamentoEnum.ENVIADO, noBanco(id).getStatus());
        assertTrue(procedimentos(id).isEmpty());
        assertTrue(contas(id).isEmpty());
    }

    @Test
    void contasSendoGeradasNoProcedimentoImpedemARemocao() throws Exception {
        String id = aprovado();
        mongoTemplate.updateFirst(Query.query(Criteria.where("id").is(procedimentos(id).get(1).getId())),
                new Update().set("geracaoContasReceberEm", LocalDateTime.now()), Procedimento.class);

        assertEquals(409, desfazer(id).getStatus());

        assertAprovado(id);
    }

    @Test
    void consultaMarcadaNoMeioDoDesfazerERecusada() throws Exception {
        String id = aprovado();
        String procedimentoId = procedimentos(id).get(0).getId();
        AtomicBoolean feito = new AtomicBoolean();
        java.util.concurrent.atomic.AtomicInteger resposta = new AtomicInteger();
        LocalDateTime inicio = hoje.plusDays(2).atTime(9, 0);
        String consulta = "{\"pacienteId\":\"" + paciente.getId() + "\",\"dentistaId\":\"" + dentista.getId()
                + "\",\"status\":\"AGENDADO\",\"procedimentoId\":\"" + procedimentoId + "\",\"dataHoraInicio\":\"" + inicio
                + ":00\",\"dataHoraFim\":\"" + inicio.plusMinutes(30) + ":00\"}";
        aoGravar(chamada -> {
            if (remove(chamada, Procedimento.class) && feito.compareAndSet(false, true)) {
                noMeio(() -> {
                    resposta.set(chamar(HttpMethod.POST, "/api/agendamentos", dono, consulta).getStatus());
                    return null;
                });
            }
        });

        ok(desfazer(id));

        reset(espiao);
        assertEquals(409, resposta.get());
        assertEquals(0, mongoTemplate.count(daClinica(), Agendamento.class));
    }
}
