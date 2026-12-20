package com.example.demo.controller;

import com.example.demo.asaasfinanceiro.BaixaContaReceberAsaas;
import com.example.demo.enums.CategoriaContaPagarEnum;
import com.example.demo.enums.CicloAssinaturaEnum;
import com.example.demo.enums.FormaPagamentoEnum;
import com.example.demo.enums.OrigemRecebimentoEnum;
import com.example.demo.enums.PermissaoEnum;
import com.example.demo.enums.PlanoEnum;
import com.example.demo.enums.RoleEnum;
import com.example.demo.enums.SexoEnum;
import com.example.demo.enums.StatusFinanceiroEnum;
import com.example.demo.enums.StatusProcedimentoEnum;
import com.example.demo.model.AjusteComissao;
import com.example.demo.model.Clinica;
import com.example.demo.model.ContaPagar;
import com.example.demo.model.ContaReceber;
import com.example.demo.model.Dentista;
import com.example.demo.model.FechamentoComissao;
import com.example.demo.model.Paciente;
import com.example.demo.model.Procedimento;
import com.example.demo.model.Recebimento;
import com.example.demo.model.User;
import com.example.demo.service.ComissaoService;
import com.example.demo.util.FusoBrasil;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIf;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.http.HttpMethod;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.util.ReflectionTestUtils;
import tools.jackson.databind.JsonNode;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.EnumSet;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Fase 3 dos relatórios (docs/contrato-modulo-relatorios.md, seções 14 a 23) com o banco de verdade. Hoje é 02/12/2026; o
 * período apurado é novembro de 2026.
 */
@SpringBootTest(properties = {"spring.mongodb.uri=mongodb://localhost:27017/tmp_teste_comissoes",
        "asaas.webhook-token=" + AssinaturaTestBase.TOKEN_WEBHOOK})
@AutoConfigureMockMvc
@EnabledIf("com.example.demo.controller.AssinaturaTestBase#mongoLocalDisponivel")
class ComissaoIntegracaoTest extends AssinaturaTestBase {

    private static final String NOV = "de=2026-11-01&ate=2026-11-30";
    private static final LocalDate DIA = LocalDate.of(2026, 11, 10);
    private static final String FORA = "Os relatórios avançados fazem parte do plano Pro. Mude de plano para usar este recurso.";
    private static final String SEM_PERMISSAO = "Sem permissão para acessar este recurso.";

    @Autowired ComissaoService comissaoService;
    @Autowired BaixaContaReceberAsaas baixa;
    @org.springframework.test.context.bean.override.mockito.MockitoSpyBean com.example.demo.service.ComissaoApuracao apuracao;

    private Clinica pro;
    private User dono;
    private Dentista ana;
    private Dentista bruno;
    private Paciente maria;

    @BeforeEach
    void preparar() {
        ReflectionTestUtils.setField(comissaoService, "relogio",
                Clock.fixed(HOJE.atTime(12, 0).atZone(FusoBrasil.ZONA).toInstant(), FusoBrasil.ZONA));
        pro = clinica();
        ativa(pro, PlanoEnum.PRO, CicloAssinaturaEnum.MENSAL, "sub_" + pro.getId(), HOJE.plusDays(10));
        dono = usuario(pro, RoleEnum.PROPRIETARIO);
        ana = dentista(pro, "Ana Lima", 40.0);
        bruno = dentista(pro, "Bruno Alves", null);
        maria = paciente(pro, "Maria Souza");
    }

    @AfterEach
    void restaurar() {
        ReflectionTestUtils.setField(comissaoService, "relogio", Clock.systemUTC());
    }

    // ───────────── montagem ─────────────

    private Dentista dentista(Clinica c, String nome, Double percentual) {
        Dentista d = new Dentista();
        d.setClinicaId(c.getId());
        d.setNomeCompleto(nome);
        d.setCro("CRO-" + UUID.randomUUID().toString().substring(0, 6));
        d.setSexo(SexoEnum.FEMININO);
        d.setAtivo(true);
        d.setPercentualComissaoPadrao(percentual);
        return mongoTemplate.save(d);
    }

    private Paciente paciente(Clinica c, String nome) {
        return mongoTemplate.save(Paciente.builder().clinicaId(c.getId()).nomeCompleto(nome).ativo(true).build());
    }

    private static Recebimento rec(String valor, String liquido, LocalDate dia, String paymentId) {
        return Recebimento.builder().id(UUID.randomUUID().toString()).valor(Double.valueOf(valor))
                .valorLiquido(liquido == null ? null : Double.valueOf(liquido)).data(dia).forma(FormaPagamentoEnum.PIX)
                .origem(paymentId == null ? OrigemRecebimentoEnum.MANUAL : OrigemRecebimentoEnum.ASAAS).asaasPaymentId(paymentId).build();
    }

    /** Conta paga com estes recebimentos; o dentista e o percentual como a conta guardaria. */
    private ContaReceber conta(Clinica c, Dentista d, Double percentual, String procedimentoId, Recebimento... recs) {
        double pago = Arrays.stream(recs).mapToDouble(Recebimento::getValor).sum();
        return mongoTemplate.save(ContaReceber.builder().clinicaId(c.getId()).pacienteId(maria.getId()).descricao("Tratamento")
                .valorTotal(pago).valorPago(pago).formaPagamento(FormaPagamentoEnum.PIX).status(StatusFinanceiroEnum.PAGO)
                .dataVencimento(DIA).dataPagamento(DIA).dentistaId(d == null ? null : d.getId()).percentualComissaoAplicado(percentual)
                .procedimentoId(procedimentoId).recebimentos(new ArrayList<>(List.of(recs))).build());
    }

    /** Conta paga antes de existir o histórico de recebimentos. */
    private ContaReceber legado(Clinica c, Dentista d, Double percentual, String valor, LocalDate dia) {
        return mongoTemplate.save(ContaReceber.builder().clinicaId(c.getId()).pacienteId(maria.getId()).descricao("Antiga")
                .valorTotal(Double.valueOf(valor)).valorPago(Double.valueOf(valor)).formaPagamento(FormaPagamentoEnum.DINHEIRO)
                .status(StatusFinanceiroEnum.PAGO).dataVencimento(dia).dataPagamento(dia).dentistaId(d == null ? null : d.getId())
                .percentualComissaoAplicado(percentual).build());
    }

    private Procedimento concluido(Clinica c, Dentista d, Double percentual, String valor, LocalDate dia) {
        return mongoTemplate.save(Procedimento.builder().clinicaId(c.getId()).pacienteId(maria.getId())
                .status(StatusProcedimentoEnum.CONCLUIDO).valor(Double.valueOf(valor)).dataRealizacao(dia)
                .dentistaId(d == null ? null : d.getId()).percentualComissaoAplicado(percentual).build());
    }

    private User com(Clinica c, RoleEnum role, PermissaoEnum... permissoes) {
        User u = usuario(c, role);
        u.setPermissoes(EnumSet.copyOf(Arrays.asList(permissoes)));
        return userRepository.save(u);
    }

    private JsonNode ok(MockHttpServletResponse r) throws Exception {
        assertTrue(r.getStatus() == 200 || r.getStatus() == 201, r.getStatus() + " " + r.getContentAsString());
        return json(r);
    }

    private JsonNode comissoes(String extra) throws Exception {
        return ok(get("/api/relatorios/comissoes?" + NOV + extra, dono));
    }

    private MockHttpServletResponse fechar(Dentista d, String de, String ate) throws Exception {
        return chamar(HttpMethod.POST, "/api/relatorios/comissoes/fechamentos", dono,
                "{\"dentistaId\":\"" + d.getId() + "\",\"de\":\"" + de + "\",\"ate\":\"" + ate + "\"}");
    }

    private JsonNode fecharNovembro(Dentista d) throws Exception {
        MockHttpServletResponse r = fechar(d, "2026-11-01", "2026-11-30");
        assertEquals(201, r.getStatus(), r.getContentAsString());
        return json(r);
    }

    /** Erro de um campo: o corpo traz {@code {"mensagem": {"campo": "texto"}}}. */
    private void campo(MockHttpServletResponse r, String campo, String mensagem) throws Exception {
        assertEquals(400, r.getStatus(), r.getContentAsString());
        assertEquals(mensagem, json(r).get("mensagem").get(campo).asString(), r.getContentAsString());
    }

    private static JsonNode linha(JsonNode comissoes, Dentista d) {
        for (JsonNode l : comissoes.get("dentistas")) {
            if (d.getId().equals(l.get("dentistaId").asString())) {
                return l;
            }
        }
        return null;
    }

    private static void reais(String esperado, JsonNode valor) {
        assertEquals(0, new BigDecimal(esperado).compareTo(valor.decimalValue()), "esperado " + esperado + ", veio " + valor);
    }

    private List<AjusteComissao> ajustes() {
        return mongoTemplate.find(Query.query(Criteria.where("clinicaId").is(pro.getId())), AjusteComissao.class);
    }

    // ───────────── apuração ─────────────

    @Test
    void apuracao_PorDentista_LegadoSemDentistaSemPercentualETaxa() throws Exception {
        conta(pro, ana, 40.0, null, rec("300", "290", DIA, "pay_1"));
        legado(pro, ana, null, "100", DIA);
        conta(pro, bruno, null, null, rec("200", "200", DIA, null));
        conta(pro, null, null, null, rec("50", "50", DIA, null));
        conta(pro, ana, 40.0, null, rec("999", "999", LocalDate.of(2026, 10, 31), null));

        JsonNode r = comissoes("");
        assertEquals("RECEBIDO_LIQUIDO", r.get("base").asString());
        JsonNode a = linha(r, ana);
        reais("390", a.get("valorBase"));
        reais("156", a.get("comissaoGerada"));
        reais("156", a.get("aFechar"));
        reais("0", a.get("jaFechada"));
        assertEquals(2, a.get("itensAFechar").asLong());
        reais("40", a.get("percentualPadrao"));
        JsonNode b = linha(r, bruno);
        reais("200", b.get("valorBase"));
        reais("0", b.get("comissaoGerada"));
        assertEquals(1, b.get("semPercentual").asLong());
        reais("50", r.get("semDentista").get("valorBase"));
        assertEquals(1, r.get("semDentista").get("itens").asLong());
        reais("640", r.get("totais").get("valorBase"));
        assertEquals(ana.getId(), r.get("dentistas").get(0).get("dentistaId").asString(), "maior comissão primeiro");
        assertTrue(r.get("itens").isNull());

        JsonNode soAna = comissoes("&dentistaId=" + ana.getId());
        assertEquals(2, soAna.get("itens").size());
        JsonNode item = soAna.get("itens").get(0);
        assertEquals("Maria Souza", item.get("pacienteNome").asString());
        assertFalse(item.toString().contains("Tratamento"), "sem descrição da conta");

        // Bruto: o recebimento conta antes da taxa
        chamar(HttpMethod.PUT, "/api/relatorios/comissoes/configuracao", dono, "{\"baseComissao\":\"RECEBIDO_BRUTO\"}");
        reais("160", linha(comissoes(""), ana).get("comissaoGerada"));
    }

    @Test
    void percentualRetratadoValeSobreOPadrao_EPadraoValeSemRetrato() throws Exception {
        conta(pro, ana, 10.0, null, rec("100", "100", DIA, null));
        conta(pro, ana, null, null, rec("100", "100", DIA, null));
        reais("50", linha(comissoes(""), ana).get("comissaoGerada"));
    }

    @Test
    void arredondamentoItemAItem_MeioParaCima() throws Exception {
        conta(pro, ana, 33.33, null, rec("0.15", "0.15", DIA, null));
        conta(pro, ana, 33.33, null, rec("0.15", "0.15", DIA, null));
        conta(pro, ana, 50.0, null, rec("0.01", "0.01", DIA, null));
        // 0,15 × 33,33% = 0,049995 → 0,05 cada; 0,01 × 50% = 0,005 → 0,01
        reais("0.11", linha(comissoes(""), ana).get("comissaoGerada"));
    }

    // ───────────── fechamento ─────────────

    @Test
    void fechamento_CongelaItens_SegundoPedidoNadaAFechar() throws Exception {
        conta(pro, ana, 40.0, null, rec("300", "290", DIA, "pay_1"));
        legado(pro, ana, null, "100", DIA);
        JsonNode f = fecharNovembro(ana);
        assertEquals("FECHADO", f.get("status").asString());
        reais("390", f.get("valorBase"));
        reais("156", f.get("valorComissaoBruta"));
        reais("156", f.get("valorFinal"));
        assertEquals(2, f.get("quantidadeItens").asInt());
        assertEquals("Ana Lima", f.get("dentistaNome").asString());
        assertEquals("U PROPRIETARIO", f.get("fechadoPorNome").asString());
        assertEquals(0, f.get("versao").asLong());

        erro(fechar(ana, "2026-11-01", "2026-11-30"), 400, "Não há comissão a fechar para este dentista no período.");
        JsonNode a = linha(comissoes(""), ana);
        reais("156", a.get("jaFechada"));
        reais("156", a.get("comissaoGerada"));
        reais("0", a.get("aFechar"));

        // Mudar o percentual depois não mexe no que foi fechado
        chamar(HttpMethod.PUT, "/api/relatorios/comissoes/dentistas/" + ana.getId(), dono, "{\"percentualComissaoPadrao\":10}");
        reais("156", linha(comissoes(""), ana).get("jaFechada"));
        assertTrue(ajustes().isEmpty());
    }

    @Test
    void fechamento_Validacoes() throws Exception {
        conta(pro, ana, 40.0, null, rec("100", "100", DIA, null));
        campo(fechar(ana, "2026-11-01", "2026-12-03"), "ate", "A data final não pode ser posterior à data atual.");
        campo(fechar(ana, "2024-11-01", "2026-11-30"), "ate", "O período máximo é de 731 dias. Selecione um período menor.");
        campo(chamar(HttpMethod.POST, "/api/relatorios/comissoes/fechamentos", dono, "{\"dentistaId\":\"" + ana.getId() + "\"}"),
                "de", "Informe a data inicial e a data final.");
        campo(chamar(HttpMethod.POST, "/api/relatorios/comissoes/fechamentos", dono, "{\"de\":\"2026-11-01\",\"ate\":\"2026-11-30\"}"),
                "dentistaId", "Informe o dentista.");
        erro(fechar(bruno, "2026-11-01", "2026-11-30"), 400, "Não há comissão a fechar para este dentista no período.");
        Clinica outra = clinica();
        erro(fechar(dentista(outra, "De fora", 50.0), "2026-11-01", "2026-11-30"), 404, "Dentista não encontrado.");
    }

    @Test
    void fechamento_DoisPedidosAoMesmoTempo_UmFechaOOutroRecusa() throws Exception {
        for (int i = 0; i < 30; i++) {
            conta(pro, ana, 40.0, null, rec("100", "100", DIA.plusDays(i % 10), null));
        }
        List<MockHttpServletResponse> respostas = aoMesmoTempo(4, () -> fechar(ana, "2026-11-01", "2026-11-30"));
        long criados = respostas.stream().filter(r -> r.getStatus() == 201).count();
        assertEquals(1, criados, respostas.stream().map(r -> r.getStatus() + "").toList().toString());
        for (MockHttpServletResponse r : respostas) {
            assertTrue(List.of(201, 400, 409).contains(r.getStatus()), r.getContentAsString());
        }
        assertEquals(1, mongoTemplate.count(Query.query(Criteria.where("clinicaId").is(pro.getId())), FechamentoComissao.class));
        reais("1200", linha(comissoes(""), ana).get("jaFechada"));
    }

    private List<MockHttpServletResponse> aoMesmoTempo(int vezes, Callable<MockHttpServletResponse> pedido) throws Exception {
        ExecutorService ex = Executors.newFixedThreadPool(vezes);
        CountDownLatch largada = new CountDownLatch(1);
        try {
            List<Future<MockHttpServletResponse>> futuros = new ArrayList<>();
            for (int i = 0; i < vezes; i++) {
                futuros.add(ex.submit(() -> {
                    largada.await();
                    return pedido.call();
                }));
            }
            largada.countDown();
            List<MockHttpServletResponse> respostas = new ArrayList<>();
            for (Future<MockHttpServletResponse> f : futuros) {
                respostas.add(f.get());
            }
            return respostas;
        } finally {
            ex.shutdownNow();
        }
    }

    @Test
    void pagar_LancaContaAPagarJaPaga_UmaVezSo() throws Exception {
        conta(pro, ana, 40.0, null, rec("250", "250", DIA, null));
        String id = fecharNovembro(ana).get("id").asString();
        List<MockHttpServletResponse> respostas = aoMesmoTempo(3, () -> chamar(HttpMethod.POST,
                "/api/relatorios/comissoes/fechamentos/" + id + "/pagar", dono, "{\"dataPagamento\":\"2026-12-01\"}"));
        assertEquals(1, respostas.stream().filter(r -> r.getStatus() == 200).count());
        for (MockHttpServletResponse r : respostas) {
            if (r.getStatus() != 200) {
                assertEquals(409, r.getStatus());
                String m = json(r).get("mensagem").asString();
                assertTrue(m.equals("O fechamento foi alterado simultaneamente. Atualize a página.") || m.equals("Este fechamento já foi pago."), m);
            }
        }
        List<ContaPagar> pagas = mongoTemplate.find(Query.query(Criteria.where("clinicaId").is(pro.getId())), ContaPagar.class);
        assertEquals(1, pagas.size());
        ContaPagar cp = pagas.get(0);
        assertEquals(CategoriaContaPagarEnum.COMISSAO, cp.getCategoria());
        assertEquals(StatusFinanceiroEnum.PAGO, cp.getStatus());
        assertEquals(100.0, cp.getValor());
        assertEquals(LocalDate.of(2026, 12, 1), cp.getDataPagamento());
        assertEquals("Ana Lima", cp.getFornecedor());
        assertEquals("Comissões de Ana Lima: 01/11/2026 a 30/11/2026", cp.getDescricao());

        JsonNode f = ok(get("/api/relatorios/comissoes/fechamentos/" + id, dono));
        assertEquals("PAGO", f.get("status").asString());
        assertEquals(cp.getId(), f.get("contaPagarId").asString());
        erro(chamar(HttpMethod.POST, "/api/relatorios/comissoes/fechamentos/" + id + "/pagar", dono, null), 409, "Este fechamento já foi pago.");
        erro(chamar(HttpMethod.POST, "/api/relatorios/comissoes/fechamentos/" + id + "/cancelar", dono, null), 409, "Este fechamento já foi pago.");

        // O repasse entra nas despesas do DRE
        JsonNode dre = ok(get("/api/relatorios/dre?de=2026-12-01&ate=2026-12-02", dono));
        boolean achou = false;
        for (JsonNode d : dre.get("atual").get("despesas")) {
            if ("COMISSAO".equals(d.get("categoria").asString())) {
                reais("100", d.get("valor"));
                achou = true;
            }
        }
        assertTrue(achou);
    }

    @Test
    void pagar_SemContaAPagar_EDataFutura() throws Exception {
        conta(pro, ana, 40.0, null, rec("250", "250", DIA, null));
        String id = fecharNovembro(ana).get("id").asString();
        campo(chamar(HttpMethod.POST, "/api/relatorios/comissoes/fechamentos/" + id + "/pagar", dono, "{\"dataPagamento\":\"2026-12-03\"}"),
                "dataPagamento", "A data do pagamento não pode ser depois de hoje.");
        JsonNode f = ok(chamar(HttpMethod.POST, "/api/relatorios/comissoes/fechamentos/" + id + "/pagar", dono,
                "{\"gerarContaPagar\":false}"));
        assertEquals("PAGO", f.get("status").asString());
        assertTrue(f.get("contaPagarId").isNull());
        assertEquals("2026-12-02", f.get("dataPagamento").asString());
        assertEquals(0, mongoTemplate.count(Query.query(Criteria.where("clinicaId").is(pro.getId())), ContaPagar.class));
    }

    // ───────────── estorno, chargeback e ajustes ─────────────

    @Test
    void estornoAntesDoFechamento_ItemSai_SemAjuste() throws Exception {
        ContaReceber c = conta(pro, ana, 40.0, null, rec("300", "300", DIA, "pay_e1"));
        conta(pro, ana, 40.0, null, rec("100", "100", DIA, null));
        baixa.estornar(pro.getId(), c.getId(), "pay_e1", new BigDecimal("300"));
        JsonNode f = fecharNovembro(ana);
        reais("40", f.get("valorFinal"));
        assertTrue(ajustes().isEmpty());
    }

    @Test
    void estornoDepoisDoFechamento_AjusteNegativoNoProximo_ChargebackGanhoCompensa() throws Exception {
        ContaReceber c = conta(pro, ana, 40.0, null, rec("300", "300", DIA, "pay_cb"));
        String primeiro = fecharNovembro(ana).get("id").asString();

        baixa.estornar(pro.getId(), c.getId(), "pay_cb", new BigDecimal("300"));
        List<AjusteComissao> lista = ajustes();
        assertEquals(1, lista.size());
        AjusteComissao a = lista.get(0);
        assertEquals("ESTORNO", a.getMotivo().name());
        assertEquals(-12000L, a.getValor());
        assertEquals(primeiro, a.getFechamentoOrigemId());
        assertNull(a.getFechamentoId());

        // O fechamento passado nunca muda
        JsonNode antigo = ok(get("/api/relatorios/comissoes/fechamentos/" + primeiro, dono));
        reais("120", antigo.get("valorFinal"));
        assertEquals(0, antigo.get("versao").asLong());

        // Repetir o aviso não duplica
        baixa.estornar(pro.getId(), c.getId(), "pay_cb", new BigDecimal("300"));
        assertEquals(1, ajustes().size());

        JsonNode visao = comissoes("&dentistaId=" + ana.getId());
        reais("-120", linha(visao, ana).get("ajustesPendentes"));
        assertEquals(1, visao.get("ajustes").size());
        assertEquals("Maria Souza", visao.get("ajustes").get(0).get("pacienteNome").asString());

        // Sem itens novos, o próximo fechamento ficaria negativo
        erro(fechar(ana, "2026-12-01", "2026-12-02"), 400,
                "O total do fechamento ficaria negativo. Os ajustes continuam pendentes para um próximo fechamento.");

        // Disputa ganha: o Asaas devolve o dinheiro como um recebimento novo
        baixa.baixar(pro.getId(), c.getId(), "pay_cb", new BigDecimal("300"), new BigDecimal("300"), LocalDate.of(2026, 12, 1),
                FormaPagamentoEnum.CARTAO_CREDITO, null, true);
        JsonNode dezembro = ok(get("/api/relatorios/comissoes?de=2026-12-01&ate=2026-12-02&dentistaId=" + ana.getId(), dono));
        assertEquals(1, dezembro.get("itens").size());
        assertTrue(dezembro.get("itens").get(0).get("disputaGanha").asBoolean());
        MockHttpServletResponse r = fechar(ana, "2026-12-01", "2026-12-02");
        assertEquals(201, r.getStatus(), r.getContentAsString());
        JsonNode f = json(r);
        reais("120", f.get("valorComissaoBruta"));
        reais("-120", f.get("valorAjustes"));
        reais("0", f.get("valorFinal"));
        assertEquals(1, f.get("quantidadeAjustes").asInt());
        assertEquals(f.get("id").asString(), ajustes().get(0).getFechamentoId());
        reais("0", linha(comissoes(""), ana).get("ajustesPendentes"));

        // Pagar com valor final zero não lança conta a pagar
        JsonNode pago = ok(chamar(HttpMethod.POST, "/api/relatorios/comissoes/fechamentos/" + f.get("id").asString() + "/pagar", dono, null));
        assertTrue(pago.get("contaPagarId").isNull());
    }

    @Test
    void itemQueJaEstaEmFechamentoAtivo_IndiceUnicoRecusaCom409() throws Exception {
        conta(pro, ana, 40.0, null, rec("100", "100", DIA, null));
        fecharNovembro(ana);
        // Simula a corrida: o segundo pedido apurou antes de o primeiro gravar e não viu o item fechado
        org.mockito.Mockito.doReturn(java.util.Map.of()).when(apuracao)
                .fechadosPorChave(org.mockito.ArgumentMatchers.anyString(), org.mockito.ArgumentMatchers.any());
        try {
            erro(fechar(ana, "2026-11-01", "2026-11-30"), 409,
                    "Outro fechamento foi registrado simultaneamente. Atualize a página e confira os valores antes de fechar novamente.");
        } finally {
            org.mockito.Mockito.reset(apuracao);
        }
        assertEquals(1, mongoTemplate.count(Query.query(Criteria.where("clinicaId").is(pro.getId())), FechamentoComissao.class));
    }

    @Test
    void baseBruta_TaxaQueChegaDepoisNaoMudaAComissao() throws Exception {
        chamar(HttpMethod.PUT, "/api/relatorios/comissoes/configuracao", dono, "{\"baseComissao\":\"RECEBIDO_BRUTO\"}");
        ContaReceber c = conta(pro, ana, 40.0, null, rec("300", null, DIA, "pay_b"));
        reais("120", fecharNovembro(ana).get("valorFinal"));
        ReflectionTestUtils.invokeMethod(baixa, "completarTaxa", pro.getId(), c.getId(), "pay_b", new BigDecimal("300"), new BigDecimal("290"));
        assertTrue(ajustes().isEmpty(), "na base bruta a taxa não muda a base do item");
        baixa.estornar(pro.getId(), c.getId(), "pay_b", new BigDecimal("300"));
        assertEquals(-12000L, ajustes().get(0).getValor());
    }

    @Test
    void ajusteDeFechamentoCancelado_NaoFicaPendente() throws Exception {
        conta(pro, ana, 40.0, null, rec("100", "100", DIA, null));
        String id = fecharNovembro(ana).get("id").asString();
        ok(chamar(HttpMethod.POST, "/api/relatorios/comissoes/fechamentos/" + id + "/cancelar", dono, null));
        // Ajuste que nasceu no instante do cancelamento: o item voltou a ficar aberto, não há o que ajustar
        mongoTemplate.insert(AjusteComissao.builder().clinicaId(pro.getId()).dentistaId(ana.getId()).chave("r:x:y#1").itemChave("r:x:y")
                .fechamentoOrigemId(id).motivo(com.example.demo.enums.MotivoAjusteComissaoEnum.ESTORNO).valor(-4000L)
                .criadoEm(LocalDate.of(2026, 12, 1).atStartOfDay()).build());
        JsonNode a = linha(comissoes(""), ana);
        reais("0", a.get("ajustesPendentes"));
        reais("40", a.get("totalAFechar"));
        reais("40", fecharNovembro(ana).get("valorFinal"));
    }

    /** Na VPS a JVM roda em UTC: os carimbos são gravados como o instante certo e voltam no horário de Brasília. */
    @Test
    void carimbosNoHorarioDeBrasilia_ComJvmEmUtc() throws Exception {
        java.util.TimeZone fusoOriginal = java.util.TimeZone.getDefault();
        java.util.TimeZone.setDefault(java.util.TimeZone.getTimeZone("UTC"));
        java.time.Instant virada = java.time.Instant.parse("2027-01-01T01:30:00Z");
        Clock relogio = Clock.fixed(virada, java.time.ZoneOffset.UTC);
        try {
            ReflectionTestUtils.setField(comissaoService, "relogio", relogio);
            ReflectionTestUtils.setField(apuracao, "relogio", relogio);
            ContaReceber c = conta(pro, ana, 40.0, null, rec("300", "300", DIA, "pay_v"));
            conta(pro, ana, 40.0, null, rec("500", "500", LocalDate.of(2026, 12, 10), null));
            JsonNode nov = fecharNovembro(ana);
            assertEquals("2026-12-31T22:30:00", nov.get("fechadoEm").asString());
            String novId = nov.get("id").asString();
            assertEquals(virada, mongoTemplate.getCollection("fechamentos_comissao")
                    .find(new org.bson.Document("_id", new org.bson.types.ObjectId(novId))).first().getDate("fechadoEm").toInstant());

            baixa.estornar(pro.getId(), c.getId(), "pay_v", new BigDecimal("300"));
            assertEquals(virada, mongoTemplate.getCollection("ajustes_comissao").find(new org.bson.Document("clinicaId", pro.getId())).first().getDate("criadoEm").toInstant());
            JsonNode dez = json(fechar(ana, "2026-12-01", "2026-12-31"));
            assertEquals("2026-12-31T22:30:00", dez.get("ajustes").get(0).get("criadoEm").asString(), dez.toString());

            JsonNode pago = ok(chamar(HttpMethod.POST, "/api/relatorios/comissoes/fechamentos/" + novId + "/pagar", dono,
                    "{\"dataPagamento\":\"2026-12-31\",\"gerarContaPagar\":false}"));
            assertEquals("2026-12-31T22:30:00", pago.get("pagoEm").asString());
            JsonNode cancelado = ok(chamar(HttpMethod.POST, "/api/relatorios/comissoes/fechamentos/" + dez.get("id").asString() + "/cancelar",
                    dono, null));
            assertEquals("2026-12-31T22:30:00", cancelado.get("canceladoEm").asString());
            assertEquals("2026-12-31T22:30:00", ok(get("/api/relatorios/comissoes/fechamentos/" + novId, dono)).get("fechadoEm").asString());
        } finally {
            java.util.TimeZone.setDefault(fusoOriginal);
            ReflectionTestUtils.setField(apuracao, "relogio", Clock.systemUTC());
        }
    }

    @Test
    void conferenciasSimultaneas_UmAjusteSo() throws Exception {
        ContaReceber c = conta(pro, ana, 40.0, null, rec("300", "300", DIA, "pay_s"));
        fecharNovembro(ana);
        mongoTemplate.updateFirst(Query.query(Criteria.where("id").is(c.getId())),
                new org.springframework.data.mongodb.core.query.Update().set("recebimentos.0.estornadoEm", LocalDate.of(2026, 12, 1).atStartOfDay()),
                ContaReceber.class);
        aoMesmoTempo(6, () -> {
            apuracao.conciliarContaSemFalhar(pro.getId(), c.getId());
            return null;
        });
        assertEquals(1, ajustes().size());
        assertEquals(-12000L, ajustes().get(0).getValor());
    }

    @Test
    void devolucaoParcialETaxaDepoisDoFechamento_ValorAlterado() throws Exception {
        ContaReceber c = conta(pro, ana, 40.0, null, rec("300", null, DIA, "pay_t"));
        fecharNovembro(ana);
        // A taxa chega depois: o líquido cai para 290
        ReflectionTestUtils.invokeMethod(baixa, "completarTaxa", pro.getId(), c.getId(), "pay_t", new BigDecimal("300"), new BigDecimal("290"));
        List<AjusteComissao> lista = ajustes();
        assertEquals(1, lista.size());
        assertEquals("VALOR_ALTERADO", lista.get(0).getMotivo().name());
        assertEquals(-400L, lista.get(0).getValor());
        assertEquals(30000L, lista.get(0).getValorBaseAnterior());
        assertEquals(29000L, lista.get(0).getValorBaseAtual());
    }

    @Test
    void excluirContaDepoisDoFechamento_AjusteExcluido_EFechamentoConfereDeNovo() throws Exception {
        ContaReceber c = conta(pro, ana, 40.0, null, rec("200", "200", DIA, null));
        conta(pro, ana, 40.0, null, rec("300", "300", LocalDate.of(2026, 12, 1), null));
        fecharNovembro(ana);
        // Excluída por fora do serviço (sem o aviso imediato): o próximo fechamento confere e ajusta
        mongoTemplate.remove(c);
        MockHttpServletResponse r = fechar(ana, "2026-12-01", "2026-12-02");
        JsonNode f = json(r);
        assertEquals(201, r.getStatus(), r.getContentAsString());
        reais("120", f.get("valorComissaoBruta"));
        reais("-80", f.get("valorAjustes"));
        reais("40", f.get("valorFinal"));
        assertEquals("EXCLUIDO", f.get("ajustes").get(0).get("motivo").asString());
        // A conferência de novo não cria outro ajuste
        erro(fechar(ana, "2026-12-01", "2026-12-02"), 400, "Não há comissão a fechar para este dentista no período.");
        assertEquals(1, ajustes().size());
    }

    @Test
    void excluirContaPeloServico_AjusteNaHora() throws Exception {
        ContaReceber c = conta(pro, ana, 40.0, null, rec("200", "200", DIA, null));
        fecharNovembro(ana);
        assertEquals(204, chamar(HttpMethod.DELETE, "/api/contas-receber/" + c.getId(), dono, null).getStatus());
        assertEquals(1, ajustes().size());
        assertEquals(-8000L, ajustes().get(0).getValor());
    }

    // ───────────── cancelamento ─────────────

    @Test
    void cancelar_SoOUltimo_SemAjustes_ItensVoltamAFicarAbertos() throws Exception {
        conta(pro, ana, 40.0, null, rec("100", "100", DIA, null));
        String primeiro = fecharNovembro(ana).get("id").asString();
        conta(pro, ana, 40.0, null, rec("50", "50", LocalDate.of(2026, 12, 1), null));
        MockHttpServletResponse r = fechar(ana, "2026-12-01", "2026-12-02");
        String segundo = json(r).get("id").asString();

        erro(chamar(HttpMethod.POST, "/api/relatorios/comissoes/fechamentos/" + primeiro + "/cancelar", dono, null), 409,
                "Apenas o fechamento mais recente do dentista pode ser cancelado.");
        JsonNode cancelado = ok(chamar(HttpMethod.POST, "/api/relatorios/comissoes/fechamentos/" + segundo + "/cancelar", dono, null));
        assertEquals("CANCELADO", cancelado.get("status").asString());
        erro(chamar(HttpMethod.POST, "/api/relatorios/comissoes/fechamentos/" + segundo + "/cancelar", dono, null), 409,
                "Este fechamento já foi cancelado.");
        erro(chamar(HttpMethod.POST, "/api/relatorios/comissoes/fechamentos/" + segundo + "/pagar", dono, null), 409,
                "Este fechamento foi cancelado.");
        JsonNode dezembro = ok(get("/api/relatorios/comissoes?de=2026-12-01&ate=2026-12-02", dono));
        reais("20", linha(dezembro, ana).get("aFechar"));
        assertEquals(201, fechar(ana, "2026-12-01", "2026-12-02").getStatus(), "os itens voltaram a ficar a fechar");

        JsonNode lista = ok(get("/api/relatorios/comissoes/fechamentos?status=CANCELADO", dono));
        assertEquals(1, lista.get("total").asLong());
        assertTrue(lista.get("itens").get(0).get("itens").isNull());
        assertEquals(3, ok(get("/api/relatorios/comissoes/fechamentos?dentistaId=" + ana.getId(), dono)).get("total").asLong());
    }

    @Test
    void cancelar_ComAjusteLigado_Recusa_ECanceladoDevolveAjustesPendentes() throws Exception {
        ContaReceber c = conta(pro, ana, 40.0, null, rec("100", "100", DIA, "pay_x"));
        String primeiro = fecharNovembro(ana).get("id").asString();
        baixa.estornar(pro.getId(), c.getId(), "pay_x", new BigDecimal("100"));
        erro(chamar(HttpMethod.POST, "/api/relatorios/comissoes/fechamentos/" + primeiro + "/cancelar", dono, null), 409,
                "Fechamento com ajustes vinculados aos seus itens. Cancelamento não permitido.");

        conta(pro, ana, 40.0, null, rec("500", "500", LocalDate.of(2026, 12, 1), null));
        String segundo = json(fechar(ana, "2026-12-01", "2026-12-02")).get("id").asString();
        assertEquals(segundo, ajustes().get(0).getFechamentoId());
        ok(chamar(HttpMethod.POST, "/api/relatorios/comissoes/fechamentos/" + segundo + "/cancelar", dono, null));
        assertNull(ajustes().get(0).getFechamentoId());
        reais("-40", linha(comissoes(""), ana).get("ajustesPendentes"));
    }

    @Test
    void ajusteGravadoSemAMarca_NaoVoltaAFicarPendente() throws Exception {
        ContaReceber c = conta(pro, ana, 40.0, null, rec("100", "100", DIA, "pay_m"));
        fecharNovembro(ana);
        baixa.estornar(pro.getId(), c.getId(), "pay_m", new BigDecimal("100"));
        conta(pro, ana, 40.0, null, rec("500", "500", LocalDate.of(2026, 12, 1), null));
        String segundo = json(fechar(ana, "2026-12-01", "2026-12-02")).get("id").asString();
        // Queda entre gravar o fechamento e marcar o ajuste
        mongoTemplate.updateMulti(Query.query(Criteria.where("clinicaId").is(pro.getId())),
                new org.springframework.data.mongodb.core.query.Update().unset("fechamentoId"), AjusteComissao.class);
        reais("0", linha(comissoes(""), ana).get("ajustesPendentes"));
        assertEquals(segundo, ajustes().get(0).getFechamentoId(), "a marca é refeita");
    }

    // ───────────── base PRODUZIDO e troca de base ─────────────

    @Test
    void produzido_ProcedimentoConcluido_EAlteracaoDepoisDoFechamento() throws Exception {
        chamar(HttpMethod.PUT, "/api/relatorios/comissoes/configuracao", dono, "{\"baseComissao\":\"PRODUZIDO\"}");
        Procedimento p = concluido(pro, ana, 50.0, "800", DIA);
        concluido(pro, ana, 50.0, "100", LocalDate.of(2026, 10, 1));
        JsonNode r = comissoes("");
        assertEquals("PRODUZIDO", r.get("base").asString());
        reais("400", linha(r, ana).get("comissaoGerada"));
        JsonNode f = fecharNovembro(ana);
        assertEquals("PROCEDIMENTO", f.get("itens").get(0).get("tipo").asString());

        MockHttpServletResponse put = chamar(HttpMethod.PUT, "/api/procedimentos/" + p.getId(), dono,
                "{\"status\":\"CANCELADO\",\"valor\":800,\"dataRealizacao\":\"2026-11-10\",\"pacienteId\":\"" + maria.getId() + "\"}");
        assertEquals(200, put.getStatus(), put.getContentAsString());
        assertEquals(1, ajustes().size());
        assertEquals("PROCEDIMENTO_ALTERADO", ajustes().get(0).getMotivo().name());
        assertEquals(-40000L, ajustes().get(0).getValor());
    }

    @Test
    void trocarDeBase_NaoPagaOMesmoAtendimentoDuasVezes() throws Exception {
        Procedimento p = concluido(pro, ana, 40.0, "300", DIA);
        conta(pro, ana, 40.0, p.getId(), rec("300", "300", DIA, null));
        fecharNovembro(ana);
        chamar(HttpMethod.PUT, "/api/relatorios/comissoes/configuracao", dono, "{\"baseComissao\":\"PRODUZIDO\"}");
        erro(fechar(ana, "2026-11-01", "2026-11-30"), 400, "Não há comissão a fechar para este dentista no período.");

        // E o contrário: procedimento fechado pela produção tira da base de recebido os recebimentos dele
        Procedimento q = concluido(pro, bruno, 30.0, "1000", DIA);
        assertEquals(201, fechar(bruno, "2026-11-01", "2026-11-30").getStatus());
        chamar(HttpMethod.PUT, "/api/relatorios/comissoes/configuracao", dono, "{\"baseComissao\":\"RECEBIDO_LIQUIDO\"}");
        conta(pro, bruno, 30.0, q.getId(), rec("1000", "1000", DIA, null));
        erro(fechar(bruno, "2026-11-01", "2026-11-30"), 400, "Não há comissão a fechar para este dentista no período.");
    }

    // ───────────── faturamento por dentista ─────────────

    @Test
    void faturamentoPorDentista_BateComOFaturamentoAoCentavo() throws Exception {
        conta(pro, ana, 40.0, null, rec("300.10", "290.07", DIA, "pay_f1"), rec("0.33", "0.33", DIA.plusDays(1), null));
        legado(pro, ana, null, "100.01", DIA);
        conta(pro, bruno, null, null, rec("200", "195.5", DIA, "pay_f2"));
        conta(pro, null, null, null, rec("50.49", "50.49", DIA, null));
        ContaReceber estornada = conta(pro, ana, 40.0, null, rec("80", "80", DIA, "pay_f3"));
        baixa.estornar(pro.getId(), estornada.getId(), "pay_f3", new BigDecimal("80"));
        concluido(pro, ana, null, "700", DIA);
        concluido(pro, null, null, "90", DIA);

        JsonNode fat = ok(get("/api/relatorios/faturamento?" + NOV, dono));
        JsonNode porDentista = ok(get("/api/relatorios/dentistas/faturamento?" + NOV, dono));
        JsonNode t = porDentista.get("totais");
        reais(fat.get("totais").get("receitaLiquida").decimalValue().toPlainString(), t.get("receitaLiquida"));
        reais(fat.get("totais").get("receitaBruta").decimalValue().toPlainString(), t.get("receitaBruta"));
        assertEquals(fat.get("totais").get("recebimentos").asLong(), t.get("recebimentos").asLong());

        JsonNode a = porDentista.get("dentistas").get(0);
        assertEquals(ana.getId(), a.get("dentistaId").asString());
        reais("390.41", a.get("receitaLiquida"));
        reais("10.03", a.get("taxas"));
        assertEquals(1, a.get("procedimentosConcluidos").asLong());
        reais("700", a.get("valorProduzido"));
        reais("156.16", a.get("comissao"));
        reais("234.25", a.get("margemAposComissao"));
        reais("50.49", porDentista.get("semDentista").get("receitaLiquida"));
        assertEquals(1, porDentista.get("semDentista").get("procedimentosConcluidos").asLong());
        assertEquals(1, t.get("pacientesPagantes").asLong(), "o mesmo paciente conta uma vez nos totais");
    }

    // ───────────── configuração e cadastros ─────────────

    @Test
    void configuracao_SoDonoOuSocioAltera_ValidaPercentualEBase() throws Exception {
        User financeiro = com(pro, RoleEnum.RECEPCIONISTA, PermissaoEnum.AUDITORIA_FINANCEIRA);
        JsonNode cfg = ok(get("/api/relatorios/comissoes/configuracao", financeiro));
        assertFalse(cfg.get("podeEditar").asBoolean());
        assertEquals("RECEBIDO_LIQUIDO", cfg.get("baseComissao").asString());
        assertEquals(2, cfg.get("dentistas").size());
        String soDono = "Somente o proprietário ou um sócio pode alterar as comissões.";
        erro(chamar(HttpMethod.PUT, "/api/relatorios/comissoes/configuracao", financeiro, "{\"baseComissao\":\"PRODUZIDO\"}"), 403, soDono);
        erro(chamar(HttpMethod.PUT, "/api/relatorios/comissoes/dentistas/" + ana.getId(), financeiro, "{\"percentualComissaoPadrao\":5}"), 403, soDono);
        Procedimento p = concluido(pro, ana, null, "100", DIA);
        erro(chamar(HttpMethod.PUT, "/api/relatorios/comissoes/procedimentos/" + p.getId(), financeiro, "{\"percentualComissaoAplicado\":5}"), 403, soDono);

        User socio = usuario(pro, RoleEnum.SOCIO);
        assertTrue(ok(get("/api/relatorios/comissoes/configuracao", socio)).get("podeEditar").asBoolean());
        campo(chamar(HttpMethod.PUT, "/api/relatorios/comissoes/configuracao", socio, "{\"baseComissao\":\"OUTRA\"}"), "baseComissao",
                "Valor inválido. Use um de: RECEBIDO_LIQUIDO, RECEBIDO_BRUTO, PRODUZIDO.");
        campo(chamar(HttpMethod.PUT, "/api/relatorios/comissoes/configuracao", socio, "{}"), "baseComissao",
                "Valor inválido. Use um de: RECEBIDO_LIQUIDO, RECEBIDO_BRUTO, PRODUZIDO.");
        assertEquals("PRODUZIDO", ok(chamar(HttpMethod.PUT, "/api/relatorios/comissoes/configuracao", socio,
                "{\"baseComissao\":\"produzido\"}")).get("baseComissao").asString());

        String msg = "Informe um percentual de 0 a 100, com até 2 casas decimais.";
        for (String invalido : List.of("100.01", "-1", "12.345")) {
            campo(chamar(HttpMethod.PUT, "/api/relatorios/comissoes/dentistas/" + bruno.getId(), socio,
                    "{\"percentualComissaoPadrao\":" + invalido + "}"), "percentualComissaoPadrao", msg);
        }
        reais("12.5", ok(chamar(HttpMethod.PUT, "/api/relatorios/comissoes/dentistas/" + bruno.getId(), socio,
                "{\"percentualComissaoPadrao\":12.50}")).get("percentualComissaoPadrao"));
        assertTrue(ok(chamar(HttpMethod.PUT, "/api/relatorios/comissoes/dentistas/" + bruno.getId(), socio,
                "{\"percentualComissaoPadrao\":null}")).get("percentualComissaoPadrao").isNull());

        Procedimento semDentista = concluido(pro, null, null, "100", DIA);
        campo(chamar(HttpMethod.PUT, "/api/relatorios/comissoes/procedimentos/" + semDentista.getId(), socio,
                "{\"percentualComissaoAplicado\":5}"), "percentualComissaoAplicado", "Vincule um dentista ao procedimento antes de definir a comissão.");
        ContaReceber daP = conta(pro, ana, null, p.getId(), rec("10", "10", DIA, null));
        JsonNode cp = ok(chamar(HttpMethod.PUT, "/api/relatorios/comissoes/procedimentos/" + p.getId(), socio,
                "{\"percentualComissaoAplicado\":35}"));
        reais("35", cp.get("percentualComissaoAplicado"));
        reais("40", cp.get("percentualPadraoDoDentista"));
        assertEquals("Ana Lima", cp.get("dentistaNome").asString());
        assertEquals(35.0, mongoTemplate.findById(daP.getId(), ContaReceber.class).getPercentualComissaoAplicado());
    }

    @Test
    void cadastros_DentistaNoProcedimentoENaConta_RetratoEPropagacao_PercentualFechadoForaDasRotasDeCadastro() throws Exception {
        String proc = "{\"pacienteId\":\"" + maria.getId() + "\",\"nomeProcedimento\":\"RESTAURACAO_RESINA\",\"valor\":600,"
                + "\"dataPrimeiroPagamento\":\"2026-12-10\",\"tipoPagamento\":\"PARCELADO\",\"numeroParcelas\":2,"
                + "\"dentistaId\":\"" + ana.getId() + "\",\"percentualComissaoAplicado\":99}";
        MockHttpServletResponse criado = chamar(HttpMethod.POST, "/api/procedimentos", dono, proc);
        assertEquals(201, criado.getStatus(), criado.getContentAsString());
        JsonNode p = json(criado);
        assertEquals(ana.getId(), p.get("dentistaId").asString());
        assertFalse(p.has("percentualComissaoAplicado"), "o percentual não sai em /api/procedimentos");
        String procId = p.get("id").asString();
        assertEquals(40.0, mongoTemplate.findById(procId, Procedimento.class).getPercentualComissaoAplicado(), "retrato, não o corpo");
        List<ContaReceber> parcelas = mongoTemplate.find(Query.query(Criteria.where("procedimentoId").is(procId)), ContaReceber.class);
        assertEquals(2, parcelas.size());
        parcelas.forEach(c -> {
            assertEquals(ana.getId(), c.getDentistaId());
            assertEquals(40.0, c.getPercentualComissaoAplicado());
        });
        JsonNode contaJson = ok(get("/api/contas-receber/" + parcelas.get(0).getId(), dono));
        reais("40", contaJson.get("percentualComissaoAplicado"));

        // Mudar o padrão depois não reescreve o retrato
        chamar(HttpMethod.PUT, "/api/relatorios/comissoes/dentistas/" + ana.getId(), dono, "{\"percentualComissaoPadrao\":20}");
        assertEquals(40.0, mongoTemplate.findById(procId, Procedimento.class).getPercentualComissaoAplicado());

        // Trocar o dentista do procedimento leva a troca para as contas dele
        String editar = "{\"pacienteId\":\"" + maria.getId() + "\",\"nomeProcedimento\":\"RESTAURACAO_RESINA\",\"valor\":600,"
                + "\"dentistaId\":\"" + bruno.getId() + "\"}";
        assertEquals(200, chamar(HttpMethod.PUT, "/api/procedimentos/" + procId, dono, editar).getStatus());
        mongoTemplate.find(Query.query(Criteria.where("procedimentoId").is(procId)), ContaReceber.class).forEach(c -> {
            assertEquals(bruno.getId(), c.getDentistaId());
            assertNull(c.getPercentualComissaoAplicado());
        });
        // Ausente mantém; vazio desvincula
        assertEquals(200, chamar(HttpMethod.PUT, "/api/procedimentos/" + procId, dono,
                "{\"pacienteId\":\"" + maria.getId() + "\",\"nomeProcedimento\":\"RESTAURACAO_RESINA\",\"valor\":600}").getStatus());
        assertEquals(bruno.getId(), mongoTemplate.findById(procId, Procedimento.class).getDentistaId());
        assertEquals(200, chamar(HttpMethod.PUT, "/api/procedimentos/" + procId, dono,
                "{\"pacienteId\":\"" + maria.getId() + "\",\"nomeProcedimento\":\"RESTAURACAO_RESINA\",\"valor\":600,\"dentistaId\":\"\"}").getStatus());
        assertNull(mongoTemplate.findById(procId, Procedimento.class).getDentistaId());
        mongoTemplate.find(Query.query(Criteria.where("procedimentoId").is(procId)), ContaReceber.class)
                .forEach(c -> assertNull(c.getDentistaId()));

        // Dentista de outra clínica
        Dentista deFora = dentista(clinica(), "De fora", 10.0);
        erro(chamar(HttpMethod.PUT, "/api/procedimentos/" + procId, dono,
                "{\"pacienteId\":\"" + maria.getId() + "\",\"valor\":600,\"dentistaId\":\"" + deFora.getId() + "\"}"), 400,
                "Dentista não encontrado.");

        // Conta manual: com dentista retrata o padrão; sem dentista herda do procedimento; edição troca e desvincula
        String manual = "{\"pacienteId\":\"" + maria.getId() + "\",\"descricao\":\"Avulsa\",\"valorTotal\":100,\"formaPagamento\":\"PIX\","
                + "\"dataVencimento\":\"2026-12-20\",\"status\":\"PENDENTE\",\"dentistaId\":\"" + ana.getId() + "\",\"percentualComissaoAplicado\":99}";
        JsonNode avulsa = ok(chamar(HttpMethod.POST, "/api/contas-receber", dono, manual));
        reais("20", avulsa.get("percentualComissaoAplicado"));
        Procedimento comDentista = concluido(pro, bruno, 15.0, "100", DIA);
        JsonNode herdada = ok(chamar(HttpMethod.POST, "/api/contas-receber", dono, "{\"pacienteId\":\"" + maria.getId()
                + "\",\"descricao\":\"Herdada\",\"valorTotal\":100,\"formaPagamento\":\"PIX\",\"dataVencimento\":\"2026-12-20\",\"status\":\"PENDENTE\","
                + "\"procedimentoId\":\"" + comDentista.getId() + "\"}"));
        assertEquals(bruno.getId(), herdada.get("dentistaId").asString());
        reais("15", herdada.get("percentualComissaoAplicado"));
        String id = avulsa.get("id").asString();
        String base = "{\"pacienteId\":\"" + maria.getId() + "\",\"descricao\":\"Avulsa\",\"valorTotal\":100,\"formaPagamento\":\"PIX\","
                + "\"dataVencimento\":\"2026-12-20\",\"status\":\"PENDENTE\"";
        JsonNode mantida = ok(chamar(HttpMethod.PUT, "/api/contas-receber/" + id, dono, base + "}"));
        assertEquals(ana.getId(), mantida.get("dentistaId").asString());
        JsonNode trocada = ok(chamar(HttpMethod.PUT, "/api/contas-receber/" + id, dono, base + ",\"dentistaId\":\"" + bruno.getId() + "\"}"));
        assertEquals(bruno.getId(), trocada.get("dentistaId").asString());
        assertTrue(trocada.get("percentualComissaoAplicado").isNull());
        JsonNode solta = ok(chamar(HttpMethod.PUT, "/api/contas-receber/" + id, dono, base + ",\"dentistaId\":\"\"}"));
        assertTrue(solta.get("dentistaId").isNull());

        // Cadastro de dentista não mostra nem grava comissão
        JsonNode d = ok(get("/api/dentistas/" + ana.getId(), dono));
        assertFalse(d.has("percentualComissaoPadrao"));
    }

    @Test
    void agendamentoDeProcedimento_NasceComODentista() throws Exception {
        String corpo = "{\"pacienteId\":\"" + maria.getId() + "\",\"dentistaId\":\"" + ana.getId() + "\","
                + "\"dataHoraInicio\":\"2027-01-20T10:00:00\",\"dataHoraFim\":\"2027-01-20T11:00:00\","
                + "\"status\":\"AGENDADO\",\"tipoAgendamento\":\"PROCEDIMENTO\",\"nomeProcedimento\":\"RESTAURACAO_RESINA\"}";
        MockHttpServletResponse r = chamar(HttpMethod.POST, "/api/agendamentos", dono, corpo);
        assertEquals(201, r.getStatus(), r.getContentAsString());
        Procedimento p = mongoTemplate.findById(json(r).get("procedimentoId").asString(), Procedimento.class);
        assertEquals(ana.getId(), p.getDentistaId());
        assertEquals(40.0, p.getPercentualComissaoAplicado());
    }

    // ───────────── isolamento, permissão e plano ─────────────

    @Test
    void isolamento_OutraClinicaNaoVeNemMexe() throws Exception {
        conta(pro, ana, 40.0, null, rec("100", "100", DIA, null));
        String id = fecharNovembro(ana).get("id").asString();
        Procedimento p = concluido(pro, ana, 40.0, "100", DIA);

        Clinica outra = clinica();
        ativa(outra, PlanoEnum.PRO, CicloAssinaturaEnum.MENSAL, "sub_" + outra.getId(), HOJE.plusDays(10));
        User intruso = usuario(outra, RoleEnum.PROPRIETARIO);
        JsonNode vazia = ok(get("/api/relatorios/comissoes?" + NOV, intruso));
        assertEquals(0, vazia.get("dentistas").size());
        reais("0", vazia.get("totais").get("valorBase"));
        assertEquals(0, ok(get("/api/relatorios/comissoes/fechamentos", intruso)).get("total").asLong());
        assertEquals(0, ok(get("/api/relatorios/dentistas/faturamento?" + NOV, intruso)).get("dentistas").size());
        assertEquals(0, ok(get("/api/relatorios/comissoes/configuracao", intruso)).get("dentistas").size());

        erro(get("/api/relatorios/comissoes?" + NOV + "&dentistaId=" + ana.getId(), intruso), 404, "Dentista não encontrado.");
        erro(get("/api/relatorios/comissoes/fechamentos/" + id, intruso), 404, "Fechamento não encontrado.");
        erro(chamar(HttpMethod.POST, "/api/relatorios/comissoes/fechamentos/" + id + "/pagar", intruso, null), 404, "Fechamento não encontrado.");
        erro(chamar(HttpMethod.POST, "/api/relatorios/comissoes/fechamentos/" + id + "/cancelar", intruso, null), 404, "Fechamento não encontrado.");
        erro(chamar(HttpMethod.PUT, "/api/relatorios/comissoes/dentistas/" + ana.getId(), intruso, "{\"percentualComissaoPadrao\":1}"),
                404, "Dentista não encontrado.");
        erro(get("/api/relatorios/comissoes/procedimentos/" + p.getId(), intruso), 404, "Procedimento não encontrado.");
        erro(chamar(HttpMethod.PUT, "/api/relatorios/comissoes/procedimentos/" + p.getId(), intruso, "{\"percentualComissaoAplicado\":1}"),
                404, "Procedimento não encontrado.");
        erro(get("/api/relatorios/comissoes/fechamentos/nao-e-id", dono), 404, "Fechamento não encontrado.");
        assertEquals(40.0, mongoTemplate.findById(ana.getId(), Dentista.class).getPercentualComissaoPadrao());
    }

    private static final List<String[]> ROTAS = List.of(
            new String[]{"GET", "/api/relatorios/comissoes"},
            new String[]{"POST", "/api/relatorios/comissoes/fechamentos"},
            new String[]{"GET", "/api/relatorios/comissoes/fechamentos"},
            new String[]{"GET", "/api/relatorios/comissoes/fechamentos/x"},
            new String[]{"POST", "/api/relatorios/comissoes/fechamentos/x/pagar"},
            new String[]{"POST", "/api/relatorios/comissoes/fechamentos/x/cancelar"},
            new String[]{"GET", "/api/relatorios/comissoes/configuracao"},
            new String[]{"PUT", "/api/relatorios/comissoes/configuracao"},
            new String[]{"PUT", "/api/relatorios/comissoes/dentistas/x"},
            new String[]{"GET", "/api/relatorios/comissoes/procedimentos/x"},
            new String[]{"PUT", "/api/relatorios/comissoes/procedimentos/x"},
            new String[]{"GET", "/api/relatorios/dentistas/faturamento"});

    @Test
    void semAuditoriaFinanceira_403_MesmoParaODonoDeOutrasPermissoes() throws Exception {
        User semFinanceiro = com(pro, RoleEnum.RECEPCIONISTA, PermissaoEnum.DENTISTAS, PermissaoEnum.PROCEDIMENTOS,
                PermissaoEnum.AGENDAMENTOS, PermissaoEnum.PACIENTES);
        for (String[] rota : ROTAS) {
            erro(chamar(HttpMethod.valueOf(rota[0]), rota[1], semFinanceiro, "{}"), 403, SEM_PERMISSAO);
        }
        int semLogin = chamar(HttpMethod.GET, "/api/relatorios/comissoes", null, null).getStatus();
        assertTrue(semLogin == 401 || semLogin == 403, "sem login: " + semLogin);
    }

    @Test
    void planoStart_403ForaDoPlano_EmTodasAsRotas() throws Exception {
        Clinica start = clinica();
        ativa(start, PlanoEnum.START, CicloAssinaturaEnum.MENSAL, "sub_" + start.getId(), HOJE.plusDays(10));
        User donoStart = usuario(start, RoleEnum.PROPRIETARIO);
        for (String[] rota : ROTAS) {
            MockHttpServletResponse r = chamar(HttpMethod.valueOf(rota[0]), rota[1], donoStart, "{}");
            erro(r, 403, FORA);
            assertEquals("FORA_DO_PLANO", json(r).get("codigo").asString());
        }
    }

    @Test
    void respostasSemCpfDoPaciente() throws Exception {
        maria.setCpf("12345678909");
        mongoTemplate.save(maria);
        conta(pro, ana, 40.0, null, rec("100", "100", DIA, null));
        String corpo = get("/api/relatorios/comissoes?" + NOV + "&dentistaId=" + ana.getId(), dono).getContentAsString();
        assertFalse(corpo.contains("12345678909"));
        String fechado = fechar(ana, "2026-11-01", "2026-11-30").getContentAsString();
        assertFalse(fechado.contains("12345678909"));
        assertTrue(fechado.contains("Maria Souza"));
    }

    @Test
    void registroAntigoSemCamposNovos_FicaSemDentista() throws Exception {
        mongoTemplate.getCollection("contas_receber").insertOne(new org.bson.Document("clinicaId", pro.getId())
                .append("pacienteId", maria.getId()).append("descricao", "Velha").append("valorTotal", 70.0).append("valorPago", 70.0)
                .append("status", "PAGO").append("formaPagamento", "DINHEIRO")
                .append("dataPagamento", java.util.Date.from(DIA.atStartOfDay(com.example.demo.util.FusoGravacao.zona()).toInstant()))
                .append("dataVencimento", java.util.Date.from(DIA.atStartOfDay(com.example.demo.util.FusoGravacao.zona()).toInstant())));
        JsonNode r = comissoes("");
        reais("70", r.get("semDentista").get("valorBase"));
        assertEquals(0, r.get("dentistas").size());
        reais("70", ok(get("/api/relatorios/dentistas/faturamento?" + NOV, dono)).get("semDentista").get("receitaLiquida"));
    }

    @Test
    void periodo_Teto731Dias_EPadraoMesAtual() throws Exception {
        campo(get("/api/relatorios/comissoes?de=2024-01-01&ate=2026-01-02", dono), "ate", "O período máximo é de 731 dias. Selecione um período menor.");
        campo(get("/api/relatorios/dentistas/faturamento?de=2024-01-01&ate=2026-01-02", dono), "ate",
                "O período máximo é de 731 dias. Selecione um período menor.");
        JsonNode r = ok(get("/api/relatorios/comissoes", dono));
        assertEquals("2026-12-01", r.get("periodo").get("de").asString());
        assertEquals("2026-12-31", r.get("periodo").get("ate").asString());
        campo(get("/api/relatorios/comissoes?de=2026-11-01", dono), "ate", "Informe a data inicial e a data final.");
    }

}
