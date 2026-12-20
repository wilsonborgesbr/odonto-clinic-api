package com.example.demo.controller;

import com.example.demo.enums.CicloAssinaturaEnum;
import com.example.demo.enums.FormaPagamentoEnum;
import com.example.demo.enums.PlanoEnum;
import com.example.demo.enums.RoleEnum;
import com.example.demo.enums.SexoEnum;
import com.example.demo.enums.StatusFinanceiroEnum;
import com.example.demo.model.Clinica;
import com.example.demo.model.ContaReceber;
import com.example.demo.model.Convenio;
import com.example.demo.model.Dentista;
import com.example.demo.model.Paciente;
import com.example.demo.model.User;
import com.example.demo.util.FusoBrasil;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIf;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.http.HttpMethod;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.data.mongodb.core.query.Update;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import com.example.demo.service.RecebimentosContaReceber;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.Mockito.doAnswer;
import static org.junit.jupiter.api.Assertions.*;
import tools.jackson.databind.JsonNode;

/** A receber por convênio, fatia 2 (docs/contrato-tabela-convenio.md, seção 7). */
@SpringBootTest(properties = {"spring.mongodb.uri=mongodb://localhost:27017/tmp_teste_conta_receber_convenio",
        "asaas.webhook-token=" + AssinaturaTestBase.TOKEN_WEBHOOK})
@AutoConfigureMockMvc
@EnabledIf("com.example.demo.controller.AssinaturaTestBase#mongoLocalDisponivel")
class ContaReceberConvenioIntegracaoTest extends AssinaturaTestBase {

    private static final String CONTAS = "/api/contas-receber";

    private final LocalDate hoje = FusoBrasil.hoje();

    @MockitoSpyBean RecebimentosContaReceber recebimentosSpy;
    private Clinica pro;
    private User dono;
    private String sul;
    private String norte;
    private Paciente maria;

    @BeforeEach
    void preparar() throws Exception {
        pro = clinica();
        ativa(pro, PlanoEnum.PRO, CicloAssinaturaEnum.MENSAL, "sub_" + pro.getId(), hoje.plusDays(10));
        dono = usuario(pro, RoleEnum.PROPRIETARIO);
        sul = convenio("Odonto Sul", ",\"prazoRecebimentoDias\":45");
        norte = convenio("Odonto Norte", "");
        maria = mongoTemplate.save(Paciente.builder().clinicaId(pro.getId()).nomeCompleto("Maria Souza").ativo(true)
                .tipoPaciente(Paciente.TipoPaciente.CONVENIO).convenioId(sul).build());
    }

    private String convenio(String nome, String extra) throws Exception {
        MockHttpServletResponse r = chamar(HttpMethod.POST, "/api/convenios", dono, "{\"nome\":\"" + nome + "\"" + extra + "}");
        assertEquals(201, r.getStatus(), r.getContentAsString());
        return json(r).get("id").asString();
    }

    private JsonNode ok(MockHttpServletResponse r) throws Exception {
        assertEquals(200, r.getStatus(), r.getContentAsString());
        return json(r);
    }

    private void campo(MockHttpServletResponse r, String campo, String mensagem) throws Exception {
        assertEquals(400, r.getStatus(), r.getContentAsString());
        assertEquals(mensagem, json(r).get("mensagem").get(campo).asString(), r.getContentAsString());
    }

    private static void valor(String esperado, JsonNode no) {
        assertEquals(0, new BigDecimal(esperado).compareTo(no.decimalValue()), "esperado " + esperado + ", veio " + no);
    }

    private JsonNode procedimento(Paciente p, String extra) throws Exception {
        MockHttpServletResponse r = chamar(HttpMethod.POST, "/api/procedimentos", dono, "{\"pacienteId\":\"" + p.getId()
                + "\",\"nomeProcedimento\":\"PROFILAXIA\"" + extra + "}");
        assertEquals(201, r.getStatus(), r.getContentAsString());
        return json(r);
    }

    private List<ContaReceber> contasDo(String procId) {
        return mongoTemplate.find(Query.query(Criteria.where("procedimentoId").is(procId)), ContaReceber.class);
    }

    /** Conta de convênio pronta para a baixa, gravada direto. */
    private ContaReceber conta(String convenioId, double total, LocalDate vencimento) {
        return mongoTemplate.save(ContaReceber.builder().clinicaId(pro.getId()).pacienteId(maria.getId()).descricao("Consulta")
                .valorTotal(total).valorPago(0.0).formaPagamento(FormaPagamentoEnum.CONVENIO).dataVencimento(vencimento)
                .status(StatusFinanceiroEnum.PENDENTE).convenioId(convenioId).build());
    }

    private MockHttpServletResponse lote(String convenioId, String corpo) throws Exception {
        return chamar(HttpMethod.POST, CONTAS + "/convenios/" + convenioId + "/baixa-lote", dono, corpo);
    }

    private static String item(ContaReceber c, String valor, boolean glosar) {
        return "{\"contaReceberId\":\"" + c.getId() + "\",\"valor\":" + valor + (glosar ? ",\"glosarDiferenca\":true" : "") + "}";
    }

    // ───────────── geração ─────────────

    @Test
    void geracao_ContaDoConvenioAoConcluir_PrazoDoConvenio_UmaVez() throws Exception {
        campo(chamar(HttpMethod.PUT, "/api/convenios/" + norte, dono, "{\"nome\":\"Odonto Norte\",\"prazoRecebimentoDias\":366}"),
                "prazoRecebimentoDias", "O prazo de recebimento deve ser de 0 a 365 dias.");

        LocalDate realizado = hoje.minusDays(2);
        String concluido = procedimento(maria, ",\"valor\":120,\"status\":\"CONCLUIDO\",\"dataRealizacao\":\"" + realizado + "\"")
                .get("id").asString();
        List<ContaReceber> geradas = contasDo(concluido);
        assertEquals(1, geradas.size());
        ContaReceber c = geradas.get(0);
        assertEquals(sul, c.getConvenioId());
        assertEquals(FormaPagamentoEnum.CONVENIO, c.getFormaPagamento());
        assertEquals(120.0, c.getValorTotal());
        assertEquals(realizado.plusDays(45), c.getDataVencimento());
        assertEquals("Procedimento Profilaxia · Odonto Sul", c.getDescricao());

        // Orçado não gera; ao concluir pela edição, gera uma vez só; sem valor nunca gera
        String orcado = procedimento(maria, ",\"valor\":90,\"convenioId\":\"" + norte + "\"").get("id").asString();
        assertEquals(0, contasDo(orcado).size());
        String corpo = "{\"pacienteId\":\"" + maria.getId() + "\",\"nomeProcedimento\":\"PROFILAXIA\",\"valor\":90,\"status\":\"CONCLUIDO\","
                + "\"dataRealizacao\":\"" + realizado + "\"}";
        ok(chamar(HttpMethod.PUT, "/api/procedimentos/" + orcado, dono, corpo));
        ok(chamar(HttpMethod.PUT, "/api/procedimentos/" + orcado, dono, corpo));
        assertEquals(1, contasDo(orcado).size());
        assertEquals(realizado.plusDays(30), contasDo(orcado).get(0).getDataVencimento(), "prazo nulo vale 30 dias");
        String semValor = procedimento(maria, ",\"valor\":0,\"status\":\"CONCLUIDO\"").get("id").asString();
        // Procedimento que já tem conta (lançada à parte) não ganha outra ao concluir
        String comConta = procedimento(maria, ",\"valor\":50").get("id").asString();
        assertEquals(201, chamar(HttpMethod.POST, CONTAS, dono, "{\"pacienteId\":\"" + maria.getId() + "\",\"procedimentoId\":\"" + comConta
                + "\",\"descricao\":\"Lançada à parte\",\"valorTotal\":50,\"formaPagamento\":\"CONVENIO\",\"dataVencimento\":\"" + hoje
                + "\",\"status\":\"PENDENTE\"}").getStatus());
        ok(chamar(HttpMethod.PUT, "/api/procedimentos/" + comConta, dono, corpo.replace("\"valor\":90", "\"valor\":50")));
        assertEquals(1, contasDo(comConta).size());
        assertEquals(0, contasDo(semValor).size());

        // Geração manual de procedimento de convênio ainda orçado: data informada; a segunda é recusada
        String manual = procedimento(maria, ",\"valor\":70").get("id").asString();
        MockHttpServletResponse gerar = chamar(HttpMethod.POST, "/api/procedimentos/" + manual + "/contas-receber", dono,
                "{\"dataPrimeiroVencimento\":\"" + hoje.plusDays(10) + "\"}");
        assertTrue(gerar.getStatus() == 200 || gerar.getStatus() == 201, gerar.getContentAsString());
        assertEquals(sul, contasDo(manual).get(0).getConvenioId());
        assertEquals(hoje.plusDays(10), contasDo(manual).get(0).getDataVencimento());
        assertEquals(409, chamar(HttpMethod.POST, "/api/procedimentos/" + manual + "/contas-receber", dono, "{}").getStatus());
        String semData = procedimento(maria, ",\"valor\":60").get("id").asString();
        chamar(HttpMethod.POST, "/api/procedimentos/" + semData + "/contas-receber", dono, "{}");
        assertEquals(hoje.plusDays(45), contasDo(semData).get(0).getDataVencimento(), "sem data: hoje mais o prazo");
    }

    // ───────────── paciente: sem cobrança e fora da inadimplência ─────────────

    @Test
    void paciente_SemCobrancaAsaas_ForaDaFichaEDaInadimplencia() throws Exception {
        ContaReceber doConvenio = conta(sul, 100, hoje.minusDays(10));
        mongoTemplate.save(ContaReceber.builder().clinicaId(pro.getId()).pacienteId(maria.getId()).descricao("Particular")
                .valorTotal(40.0).valorPago(0.0).formaPagamento(FormaPagamentoEnum.PIX).dataVencimento(hoje.minusDays(10))
                .status(StatusFinanceiroEnum.PENDENTE).build());

        MockHttpServletResponse cobrar = chamar(HttpMethod.POST, "/api/financeiro/asaas/cobrancas", dono,
                "{\"contaReceberId\":\"" + doConvenio.getId() + "\",\"tipo\":\"PIX\"}");
        assertEquals(400, cobrar.getStatus(), cobrar.getContentAsString());
        assertEquals("Conta a receber de convênio: o pagamento é pelo convênio, sem cobrança ao paciente.", json(cobrar).get("mensagem").asString());

        JsonNode ficha = ok(chamar(HttpMethod.GET, "/api/financeiro/asaas/cobrancas/paciente/" + maria.getId(), dono, null));
        assertEquals(1, ficha.size());
        assertEquals("Particular", ficha.get(0).get("descricao").asString());

        JsonNode inad = ok(chamar(HttpMethod.GET, "/api/relatorios/inadimplencia", dono, null));
        valor("40", inad.get("totais").get("valorEmAtraso"));
        assertEquals(1, inad.get("titulos").get("itens").size());
        valor("40", inad.get("taxa").get("valorVencido"));
    }

    // ───────────── conta: vínculo, filtro e resumo ─────────────

    @Test
    void conta_VinculoFiltroEResumoPorConvenio() throws Exception {
        String corpo = "{\"pacienteId\":\"" + maria.getId() + "\",\"descricao\":\"Avulsa\",\"valorTotal\":50,\"formaPagamento\":\"CONVENIO\","
                + "\"dataVencimento\":\"" + hoje.plusDays(5) + "\",\"status\":\"PENDENTE\"";
        MockHttpServletResponse criada = chamar(HttpMethod.POST, CONTAS, dono, corpo + ",\"convenioId\":\"" + norte + "\",\"valorGlosado\":9}");
        assertEquals(201, criada.getStatus(), criada.getContentAsString());
        String avulsa = json(criada).get("id").asString();
        assertTrue(json(criada).get("valorGlosado").isNull(), "glosa só pela baixa em lote");
        assertEquals(norte, ok(chamar(HttpMethod.PUT, CONTAS + "/" + avulsa, dono, corpo + "}")).get("convenioId").asString(), "ausente mantém");
        assertTrue(ok(chamar(HttpMethod.PUT, CONTAS + "/" + avulsa, dono, corpo + ",\"convenioId\":\"\"}")).get("convenioId").isNull());
        assertEquals(sul, ok(chamar(HttpMethod.PUT, CONTAS + "/" + avulsa, dono, corpo + ",\"convenioId\":\"" + sul + "\"}")).get("convenioId").asString());
        ok(chamar(HttpMethod.PUT, CONTAS + "/" + avulsa, dono, corpo + ",\"convenioId\":\"\"}"));
        assertEquals(204, chamar(HttpMethod.DELETE, "/api/convenios/" + norte, dono, null).getStatus());
        MockHttpServletResponse inativo = chamar(HttpMethod.PUT, CONTAS + "/" + avulsa, dono, corpo + ",\"convenioId\":\"" + norte + "\"}");
        assertEquals(400, inativo.getStatus());
        assertEquals("Convênio inativo. Selecione um convênio ativo ou reative o cadastro do convênio.", json(inativo).get("mensagem").asString());

        ContaReceber vencida = conta(sul, 100, hoje.minusDays(3));
        ContaReceber aVencer = conta(sul, 200, hoje.plusDays(20));
        ContaReceber recebida = conta(sul, 80, hoje.minusDays(40));
        ContaReceber deNorte = conta(norte, 30, hoje.plusDays(1));
        ok(lote(sul, "{\"formaPagamento\":\"TRANSFERENCIA\",\"valorTotal\":70,\"itens\":[" + item(recebida, "70", true) + "]}"));

        JsonNode filtradas = ok(chamar(HttpMethod.GET, CONTAS + "?convenioId=" + sul, dono, null));
        assertEquals(3, filtradas.size());
        assertEquals(5, ok(chamar(HttpMethod.GET, CONTAS, dono, null)).size(), "sem filtro, todas");

        JsonNode resumo = ok(chamar(HttpMethod.GET, CONTAS + "/convenios/resumo", dono, null));
        assertEquals(hoje.withDayOfMonth(1).toString(), resumo.get("de").asString());
        JsonNode s = resumo.get("convenios").get(0);
        assertEquals("Odonto Sul", s.get("convenioNome").asString());
        valor("300", s.get("emAberto"));
        valor("100", s.get("vencido"));
        assertEquals(2, s.get("contasEmAberto").asLong());
        valor("70", s.get("recebidoNoPeriodo"));
        valor("10", s.get("glosadoNoPeriodo"));
        JsonNode n = resumo.get("convenios").get(1);
        assertFalse(n.get("ativo").asBoolean());
        valor("30", n.get("emAberto"));
        valor("330", resumo.get("totais").get("emAberto"));
        assertEquals(3, resumo.get("totais").get("contasEmAberto").asLong());

        JsonNode passado = ok(chamar(HttpMethod.GET, CONTAS + "/convenios/resumo?de=2020-01-01&ate=2020-01-31", dono, null));
        valor("0", passado.get("totais").get("recebidoNoPeriodo"));
        valor("330", passado.get("totais").get("emAberto"));
        campo(chamar(HttpMethod.GET, CONTAS + "/convenios/resumo?de=2026-13-01", dono, null), "de", "Data inválida. Use o formato AAAA-MM-DD.");
        campo(chamar(HttpMethod.GET, CONTAS + "/convenios/resumo?de=2026-02-01&ate=2026-01-01", dono, null), "ate",
                "A data final não pode ser anterior à inicial.");
        assertNotNull(vencida.getId());
        assertNotNull(aVencer.getId());
        assertNotNull(deNorte.getId());
    }

    // ───────────── baixa em lote ─────────────

    @Test
    void lote_ValidaTudoAntesDeGravar_ParcialGlosaELote() throws Exception {
        ContaReceber a = conta(sul, 100, hoje.minusDays(5));
        ContaReceber b = conta(sul, 80, hoje.minusDays(5));
        ContaReceber c = conta(sul, 50, hoje.minusDays(5));
        ContaReceber deNorte = conta(norte, 10, hoje);
        ContaReceber paga = mongoTemplate.save(ContaReceber.builder().clinicaId(pro.getId()).pacienteId(maria.getId()).descricao("Paga")
                .valorTotal(10.0).valorPago(10.0).formaPagamento(FormaPagamentoEnum.CONVENIO).dataVencimento(hoje)
                .status(StatusFinanceiroEnum.PAGO).convenioId(sul).build());
        String base = "{\"formaPagamento\":\"TRANSFERENCIA\",\"valorTotal\":%s,\"itens\":[%s]}";

        campo(lote(sul, "{\"valorTotal\":1,\"itens\":[" + item(a, "1", false) + "]}"), "formaPagamento", "Informe a forma de pagamento usada.");
        campo(lote(sul, "{\"formaPagamento\":\"CHEQUE\",\"valorTotal\":1,\"itens\":[" + item(a, "1", false) + "]}"), "formaPagamento",
                "Forma de pagamento inválida.");
        campo(lote(sul, base.formatted("0", "")), "itens", "Selecione ao menos uma conta.");
        campo(lote(sul, "{\"formaPagamento\":\"PIX\",\"data\":\"" + hoje.plusDays(1) + "\",\"valorTotal\":1,\"itens\":[" + item(a, "1", false) + "]}"),
                "data", "A data do recebimento não pode ser posterior à data atual.");
        campo(lote(sul, base.formatted("10", item(deNorte, "10", false))), "itens[0].contaReceberId", "Conta a receber não encontrada neste convênio.");
        campo(lote(sul, base.formatted("2", item(a, "1", false) + "," + item(a, "1", false))), "itens[1].contaReceberId", "Conta repetida no lote.");
        campo(lote(sul, base.formatted("10", item(paga, "10", false))), "itens[0].contaReceberId", "Esta conta a receber já está paga.");
        campo(lote(sul, base.formatted("0", item(a, "0", false))), "itens[0].valor", "Informe um valor maior que zero ou marque a glosa da diferença.");
        campo(lote(sul, base.formatted("1", "{\"contaReceberId\":\"" + a.getId() + "\"}")), "itens[0].valor", "Informe o valor recebido.");
        campo(lote(sul, base.formatted("100.01", item(a, "100.01", false))), "itens[0].valor",
                "O valor recebido não pode passar o saldo em aberto (R$ 100,00).");
        campo(lote(sul, base.formatted("150", item(a, "100", false) + "," + item(b, "40", false))), "valorTotal",
                "O valor total do lote (R$ 150,00) não confere com a soma das contas (R$ 140,00).");
        campo(lote(sul, "{\"formaPagamento\":\"PIX\",\"itens\":[" + item(a, "1", false) + "]}"), "valorTotal", "Informe o valor total do lote.");
        assertEquals(0.0, mongoTemplate.findById(a.getId(), ContaReceber.class).getValorPago(), "com erro, nada é gravado");
        assertEquals(404, lote(new org.bson.types.ObjectId().toHexString(), base.formatted("1", item(a, "1", false))).getStatus());

        // a: quitada; b: parcial, resto em aberto; c: glosa total (valor zero)
        JsonNode r = ok(lote(sul, "{\"formaPagamento\":\"TRANSFERENCIA\",\"data\":\"" + hoje.minusDays(1) + "\",\"valorTotal\":160,\"itens\":["
                + item(a, "100", false) + "," + item(b, "60", false) + "," + item(c, "0", true) + "]}"));
        String loteId = r.get("loteId").asString();
        valor("160", r.get("valorTotal"));
        valor("50", r.get("valorGlosado"));
        assertEquals(3, r.get("contas").size());
        ContaReceber qa = mongoTemplate.findById(a.getId(), ContaReceber.class);
        ContaReceber qb = mongoTemplate.findById(b.getId(), ContaReceber.class);
        ContaReceber qc = mongoTemplate.findById(c.getId(), ContaReceber.class);
        assertEquals(StatusFinanceiroEnum.PAGO, qa.getStatus());
        assertEquals(hoje.minusDays(1), qa.getDataPagamento());
        assertEquals(loteId, qa.getRecebimentos().get(0).getLoteId());
        assertEquals(FormaPagamentoEnum.TRANSFERENCIA, qa.getRecebimentos().get(0).getForma());
        assertEquals(StatusFinanceiroEnum.PENDENTE, qb.getStatus());
        assertEquals(60.0, qb.getValorPago());
        assertNull(qb.getValorGlosado());
        assertEquals(StatusFinanceiroEnum.PAGO, qc.getStatus());
        assertEquals(50.0, qc.getValorGlosado());
        assertNull(qc.getRecebimentos(), "glosa não é recebimento");

        // Glosa parcial no restante de b
        ok(lote(sul, base.formatted("15", item(b, "15", true))));
        ContaReceber gb = mongoTemplate.findById(b.getId(), ContaReceber.class);
        assertEquals(StatusFinanceiroEnum.PAGO, gb.getStatus());
        assertEquals(75.0, gb.getValorPago());
        assertEquals(5.0, gb.getValorGlosado());

        // Reabrir a conta pela edição apaga a glosa
        JsonNode reaberta = ok(chamar(HttpMethod.PUT, CONTAS + "/" + c.getId(), dono, "{\"pacienteId\":\"" + maria.getId()
                + "\",\"descricao\":\"Consulta\",\"valorTotal\":50,\"formaPagamento\":\"CONVENIO\",\"dataVencimento\":\"" + hoje + "\",\"status\":\"PENDENTE\"}"));
        assertTrue(reaberta.get("valorGlosado").isNull());
    }

    /** Antes de gravar a conta {@code alvo}, outra operação a altera no banco (o lote tem de falhar e desfazer tudo). */
    private void alterarAntesDeGravar(ContaReceber alvo, Update concorrente) {
        doAnswer(inv -> {
            mongoTemplate.updateFirst(Query.query(Criteria.where("id").is(alvo.getId())), concorrente, ContaReceber.class);
            return inv.callRealMethod();
        }).when(recebimentosSpy).somar(argThat(c -> c != null && alvo.getId().equals(c.getId())), any(), any(), any(), any(), any());
        doAnswer(inv -> {
            mongoTemplate.updateFirst(Query.query(Criteria.where("id").is(alvo.getId())), concorrente, ContaReceber.class);
            return inv.callRealMethod();
        }).when(recebimentosSpy).quitar(argThat(c -> c != null && alvo.getId().equals(c.getId())), any(), any());
    }

    private void intacta(ContaReceber antes) {
        ContaReceber c = mongoTemplate.findById(antes.getId(), ContaReceber.class);
        assertEquals(StatusFinanceiroEnum.PENDENTE, c.getStatus(), c.getDescricao());
        assertEquals(0.0, c.getValorPago());
        assertNull(c.getDataPagamento());
        assertNull(c.getValorGlosado());
        assertTrue(c.getRecebimentos() == null || c.getRecebimentos().isEmpty(), "recebimento do lote retirado");
    }

    @Test
    void lote_FalhaNoMeio_DesfazAsJaGravadas_ConfereConvenioECasasDecimais() throws Exception {
        String base = "{\"formaPagamento\":\"TRANSFERENCIA\",\"valorTotal\":%s,\"itens\":[%s]}";
        ContaReceber a = conta(sul, 100, hoje);
        campo(lote(sul, base.formatted("10.005", item(a, "10.005", false))), "itens[0].valor", "Informe o valor com no máximo duas casas decimais.");
        campo(lote(sul, base.formatted("10.001", item(a, "10", false))), "valorTotal", "Informe o valor com no máximo duas casas decimais.");

        // 1) A terceira conta é cancelada no meio: a quitada, a parcial com glosa e a glosa total voltam ao que eram
        ContaReceber parcial = conta(sul, 80, hoje);
        ContaReceber zero = conta(sul, 40, hoje);
        ContaReceber cancelada = conta(sul, 50, hoje);
        alterarAntesDeGravar(cancelada, new Update().set("status", StatusFinanceiroEnum.CANCELADO));
        MockHttpServletResponse r = lote(sul, base.formatted("180", item(a, "100", false) + "," + item(parcial, "30", true) + ","
                + item(zero, "0", true) + "," + item(cancelada, "50", false)));
        assertEquals(409, r.getStatus(), r.getContentAsString());
        assertEquals("Uma das contas do lote foi alterada por outra operação. Atualize os dados e tente novamente.", json(r).get("mensagem").asString());
        intacta(a);
        intacta(parcial);
        intacta(zero);
        assertNull(mongoTemplate.findById(cancelada.getId(), ContaReceber.class).getRecebimentos());

        // 2) Conta que sai do convênio no meio (mesma situação e valores): recusada na gravação, e o lote desfeito
        ContaReceber trocada = conta(sul, 60, hoje);
        alterarAntesDeGravar(trocada, new Update().set("convenioId", norte));
        assertEquals(409, lote(sul, base.formatted("160", item(a, "100", false) + "," + item(trocada, "60", false))).getStatus());
        intacta(a);
        ContaReceber t = mongoTemplate.findById(trocada.getId(), ContaReceber.class);
        assertEquals(0.0, t.getValorPago());
        assertNull(t.getRecebimentos());

        // 3) O mesmo no ramo de glosa total (sem recebimento)
        ContaReceber glosaTrocada = conta(sul, 70, hoje);
        alterarAntesDeGravar(glosaTrocada, new Update().set("convenioId", norte));
        assertEquals(409, lote(sul, base.formatted("100", item(a, "100", false) + "," + item(glosaTrocada, "0", true))).getStatus());
        intacta(a);
        ContaReceber g = mongoTemplate.findById(glosaTrocada.getId(), ContaReceber.class);
        assertEquals(StatusFinanceiroEnum.PENDENTE, g.getStatus());
        assertNull(g.getValorGlosado());
    }

    // ───────────── reflexos ─────────────

    @Test
    void reflexos_CaixaDreFluxoEComissaoRecebidaPeloLote() throws Exception {
        ok(chamar(HttpMethod.PUT, "/api/relatorios/comissoes/configuracao", dono, "{\"baseComissao\":\"RECEBIDO_BRUTO\"}"));
        Dentista ana = new Dentista();
        ana.setClinicaId(pro.getId());
        ana.setNomeCompleto("Ana Lima");
        ana.setCro("CRO-" + UUID.randomUUID().toString().substring(0, 6));
        ana.setSexo(SexoEnum.FEMININO);
        ana.setAtivo(true);
        ana.setPercentualComissaoPadrao(40.0);
        ana = mongoTemplate.save(ana);
        String proc = procedimento(maria, ",\"valor\":200,\"status\":\"CONCLUIDO\",\"dentistaId\":\"" + ana.getId()
                + "\",\"dataRealizacao\":\"" + hoje.minusDays(3) + "\"").get("id").asString();
        ContaReceber c = contasDo(proc).get(0);
        assertEquals(ana.getId(), c.getDentistaId());
        assertEquals(40.0, c.getPercentualComissaoAplicado());

        ok(lote(sul, "{\"formaPagamento\":\"TRANSFERENCIA\",\"valorTotal\":150,\"itens\":[" + item(c, "150", true) + "]}"));

        String periodo = "?de=" + hoje.withDayOfMonth(1) + "&ate=" + hoje;
        valor("150", ok(chamar(HttpMethod.GET, "/api/relatorios/faturamento" + periodo, dono, null)).get("totais").get("receitaLiquida"));
        valor("150", ok(chamar(HttpMethod.GET, "/api/relatorios/dre" + periodo, dono, null)).get("atual").get("receitaLiquida"));
        valor("150", ok(chamar(HttpMethod.GET, "/api/relatorios/fluxo-caixa" + periodo, dono, null)).get("totais").get("entradas"));
        JsonNode linha = ok(chamar(HttpMethod.GET, "/api/relatorios/comissoes" + periodo, dono, null)).get("dentistas").get(0);
        valor("150", linha.get("valorBase"));
        valor("60", linha.get("comissaoGerada"));
    }
}
