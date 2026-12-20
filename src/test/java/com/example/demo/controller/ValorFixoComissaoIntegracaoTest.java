package com.example.demo.controller;

import com.example.demo.enums.CicloAssinaturaEnum;
import com.example.demo.enums.FormaPagamentoEnum;
import com.example.demo.enums.MotivoAjusteComissaoEnum;
import com.example.demo.enums.OrigemPercentualEnum;
import com.example.demo.enums.OrigemRecebimentoEnum;
import com.example.demo.enums.PermissaoEnum;
import com.example.demo.enums.PlanoEnum;
import com.example.demo.enums.RoleEnum;
import com.example.demo.enums.SexoEnum;
import com.example.demo.enums.StatusFinanceiroEnum;
import com.example.demo.enums.StatusProcedimentoEnum;
import com.example.demo.model.AjusteComissao;
import com.example.demo.model.Clinica;
import com.example.demo.model.ContaReceber;
import com.example.demo.model.Dentista;
import com.example.demo.model.Paciente;
import com.example.demo.model.Procedimento;
import com.example.demo.model.Recebimento;
import com.example.demo.model.User;
import com.example.demo.service.ComissaoApuracao;
import com.example.demo.service.ComissaoService;
import com.example.demo.util.FusoBrasil;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.EnumSet;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIf;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;
import org.springframework.http.HttpMethod;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.util.ReflectionTestUtils;
import static org.junit.jupiter.api.Assertions.*;
import tools.jackson.databind.JsonNode;

/** Remuneração de dentistas, etapa 3 (contrato, seções 34 a 38): valor fixo em reais por procedimento. */
@SpringBootTest(properties = {"spring.mongodb.uri=mongodb://localhost:27017/tmp_teste_valor_fixo_comissao",
        "asaas.webhook-token=" + AssinaturaTestBase.TOKEN_WEBHOOK})
@AutoConfigureMockMvc
@EnabledIf("com.example.demo.controller.AssinaturaTestBase#mongoLocalDisponivel")
class ValorFixoComissaoIntegracaoTest extends AssinaturaTestBase {

    private static final LocalDate HOJE = LocalDate.of(2026, 12, 2);
    private static final String COMISSOES = "/api/relatorios/comissoes";
    private static final String NOVEMBRO = "de=2026-11-01&ate=2026-11-30";
    private static final String MSG_FIXO = "Informe um valor fixo maior que zero e de até R$ 100.000,00.";
    private static final String MSG_SO_UM = "Informe apenas o percentual ou o valor fixo.";

    @Autowired ComissaoService comissaoService;
    @Autowired ComissaoApuracao apuracao;

    private Clinica pro;
    private User dono;
    private User financeiro;
    private Dentista ana;
    private Dentista bruno;
    private Paciente maria;

    @BeforeEach
    void preparar() {
        Clock relogio = Clock.fixed(HOJE.atTime(12, 0).atZone(FusoBrasil.ZONA).toInstant(), FusoBrasil.ZONA);
        ReflectionTestUtils.setField(comissaoService, "relogio", relogio);
        pro = clinica();
        ativa(pro, PlanoEnum.PRO, CicloAssinaturaEnum.MENSAL, "sub_" + pro.getId(), HOJE.plusDays(10));
        dono = usuario(pro, RoleEnum.PROPRIETARIO);
        financeiro = usuario(pro, RoleEnum.RECEPCIONISTA);
        financeiro.setPermissoes(EnumSet.copyOf(Arrays.asList(PermissaoEnum.AUDITORIA_FINANCEIRA)));
        financeiro = userRepository.save(financeiro);
        ana = dentista("Ana Lima");
        bruno = dentista("Bruno Alves");
        maria = mongoTemplate.save(Paciente.builder().clinicaId(pro.getId()).nomeCompleto("Maria Souza").ativo(true).build());
    }

    @AfterEach
    void restaurar() {
        ReflectionTestUtils.setField(comissaoService, "relogio", Clock.systemUTC());
    }

    private Dentista dentista(String nome) {
        Dentista d = new Dentista();
        d.setClinicaId(pro.getId());
        d.setNomeCompleto(nome);
        d.setCro("CRO-" + UUID.randomUUID().toString().substring(0, 6));
        d.setSexo(SexoEnum.FEMININO);
        d.setAtivo(true);
        return mongoTemplate.save(d);
    }

    private MockHttpServletResponse remuneracao(Dentista d, User quem, String corpo) throws Exception {
        return chamar(HttpMethod.PUT, COMISSOES + "/dentistas/" + d.getId() + "/remuneracao", quem, corpo);
    }

    private MockHttpServletResponse regras(Dentista d, String regras) throws Exception {
        return chamar(HttpMethod.PUT, COMISSOES + "/dentistas/" + d.getId() + "/regras", dono, "{\"regras\":[" + regras + "]}");
    }

    private MockHttpServletResponse ajuste(String procId, String corpo) throws Exception {
        return chamar(HttpMethod.PUT, COMISSOES + "/procedimentos/" + procId, dono, corpo);
    }

    private void ok(MockHttpServletResponse r) throws Exception {
        assertEquals(200, r.getStatus(), r.getContentAsString());
    }

    private void campo(MockHttpServletResponse r, String campo, String mensagem) throws Exception {
        assertEquals(400, r.getStatus(), r.getContentAsString());
        assertEquals(mensagem, json(r).get("mensagem").get(campo).asString(), r.getContentAsString());
    }

    private static void reais(String esperado, JsonNode valor) {
        assertEquals(0, new BigDecimal(esperado).compareTo(valor.decimalValue()), "esperado " + esperado + ", veio " + valor);
    }

    private String novoProcedimento(Dentista d, String nome) throws Exception {
        MockHttpServletResponse r = chamar(HttpMethod.POST, "/api/procedimentos", dono, "{\"pacienteId\":\"" + maria.getId()
                + "\",\"nomeProcedimento\":\"" + nome + "\",\"valor\":600,\"dataPrimeiroPagamento\":\"2026-12-10\","
                + "\"tipoPagamento\":\"PARCELADO\",\"numeroParcelas\":2,\"dentistaId\":\"" + d.getId() + "\"}");
        assertEquals(201, r.getStatus(), r.getContentAsString());
        return json(r).get("id").asString();
    }

    private List<ContaReceber> contas(String procId) {
        List<ContaReceber> contas = new ArrayList<>(mongoTemplate.find(Query.query(Criteria.where("procedimentoId").is(procId)), ContaReceber.class));
        contas.sort(Comparator.comparing(ContaReceber::getParcelaAtual));
        return contas;
    }

    /** O retrato no procedimento e em todas as contas dele. */
    private void retrato(String procId, Double percentual, Long fixo, OrigemPercentualEnum origem) {
        Procedimento p = mongoTemplate.findById(procId, Procedimento.class);
        assertEquals(percentual, p.getPercentualComissaoAplicado(), "percentual do procedimento");
        assertEquals(fixo, p.getValorFixoComissaoCentavos(), "valor fixo do procedimento");
        assertEquals(origem, p.getOrigemPercentualComissao(), "origem do procedimento");
        List<ContaReceber> contas = contas(procId);
        assertFalse(contas.isEmpty());
        contas.forEach(c -> {
            assertEquals(percentual, c.getPercentualComissaoAplicado(), "percentual da conta");
            assertEquals(fixo, c.getValorFixoComissaoCentavos(), "valor fixo da conta");
            assertEquals(origem, c.getOrigemPercentualComissao(), "origem da conta");
        });
    }

    private static Recebimento rec(String valor, String liquido) {
        return Recebimento.builder().id(UUID.randomUUID().toString()).valor(Double.valueOf(valor)).valorLiquido(Double.valueOf(liquido))
                .data(LocalDate.of(2026, 11, 5)).forma(FormaPagamentoEnum.PIX).origem(OrigemRecebimentoEnum.MANUAL).build();
    }

    /** Conta com recebimentos em novembro; {@code fixo} e {@code percentual} são o retrato. */
    private ContaReceber conta(Dentista d, String valorTotal, Long fixo, Double percentual, Integer parcelas, Integer parcela,
                               Recebimento... recebimentos) {
        LocalDate data = LocalDate.of(2026, 11, 5);
        double pago = Arrays.stream(recebimentos).mapToDouble(Recebimento::getValor).sum();
        return mongoTemplate.save(ContaReceber.builder().clinicaId(pro.getId()).pacienteId(maria.getId()).descricao("Tratamento")
                .valorTotal(Double.valueOf(valorTotal)).valorPago(pago).formaPagamento(FormaPagamentoEnum.PIX)
                .status(pago >= Double.parseDouble(valorTotal) ? StatusFinanceiroEnum.PAGO : StatusFinanceiroEnum.PENDENTE)
                .dataVencimento(data).dentistaId(d.getId()).numeroParcelas(parcelas).parcelaAtual(parcela)
                .valorFixoComissaoCentavos(fixo).percentualComissaoAplicado(percentual)
                .origemPercentualComissao(fixo == null && percentual == null ? null : OrigemPercentualEnum.MANUAL)
                .recebimentos(new ArrayList<>(List.of(recebimentos))).build());
    }

    private JsonNode fechar(Dentista d) throws Exception {
        MockHttpServletResponse r = chamar(HttpMethod.POST, COMISSOES + "/fechamentos", dono,
                "{\"dentistaId\":\"" + d.getId() + "\",\"de\":\"2026-11-01\",\"ate\":\"2026-11-30\"}");
        assertEquals(201, r.getStatus(), r.getContentAsString());
        return json(r);
    }

    private List<AjusteComissao> ajustes() {
        List<AjusteComissao> todos = new ArrayList<>(mongoTemplate.find(Query.query(Criteria.where("clinicaId").is(pro.getId())), AjusteComissao.class));
        todos.sort(Comparator.comparing(AjusteComissao::getChave));
        return todos;
    }

    private static JsonNode item(JsonNode itens, String contaId, String recebimentoId) {
        for (JsonNode i : itens) {
            if (contaId.equals(i.get("contaReceberId").asString())
                    && (recebimentoId == null || recebimentoId.equals(i.get("recebimentoId").asString()))) {
                return i;
            }
        }
        throw new AssertionError("item ausente: " + contaId);
    }

    // ───────────── modelo ─────────────

    @Test
    void remuneracao_ModeloValorFixoEMisto_ValidacaoEConfiguracao() throws Exception {
        assertEquals(403, remuneracao(ana, financeiro, "{\"modeloRemuneracao\":\"VALOR_FIXO\",\"valorFixoPadraoCentavos\":15000}").getStatus());
        JsonNode fixo = json(remuneracao(ana, dono,
                "{\"modeloRemuneracao\":\"VALOR_FIXO\",\"valorFixoPadraoCentavos\":15000,\"percentualComissaoPadrao\":30,\"valorDiaria\":200}"));
        assertEquals("VALOR_FIXO", fixo.get("modeloRemuneracao").asString());
        assertEquals(15000, fixo.get("valorFixoPadraoCentavos").asLong());
        assertTrue(fixo.get("percentualComissaoPadrao").isNull() && fixo.get("valorDiaria").isNull(), "o fixo apaga percentual e diária");
        Dentista gravado = mongoTemplate.findById(ana.getId(), Dentista.class);
        assertEquals(15000L, gravado.getValorFixoPadraoCentavos());
        assertNull(gravado.getPercentualComissaoPadrao());

        for (String invalido : new String[]{"null", "0", "-1", "150.5", "10000001"}) {
            campo(remuneracao(ana, dono, "{\"modeloRemuneracao\":\"VALOR_FIXO\",\"valorFixoPadraoCentavos\":" + invalido + "}"),
                    "valorFixoPadraoCentavos", MSG_FIXO);
        }
        ok(remuneracao(bruno, dono, "{\"modeloRemuneracao\":\"VALOR_FIXO\",\"valorFixoPadraoCentavos\":10000000}"));

        campo(remuneracao(ana, dono, "{\"modeloRemuneracao\":\"MISTO\",\"valorDiaria\":200,\"percentualComissaoPadrao\":30,"
                + "\"valorFixoPadraoCentavos\":5000}"), "valorFixoPadraoCentavos", MSG_SO_UM);
        JsonNode misto = json(remuneracao(ana, dono, "{\"modeloRemuneracao\":\"MISTO\",\"valorDiaria\":200,\"valorFixoPadraoCentavos\":5000}"));
        assertEquals(5000, misto.get("valorFixoPadraoCentavos").asLong());
        reais("200", misto.get("valorDiaria"));
        assertTrue(misto.get("percentualComissaoPadrao").isNull());

        JsonNode config = json(get(COMISSOES + "/configuracao", financeiro));
        for (JsonNode d : config.get("dentistas")) {
            assertEquals(d.get("dentistaId").asString().equals(ana.getId()) ? 5000 : 10000000, d.get("valorFixoPadraoCentavos").asLong());
        }
        assertEquals(5000, json(get(COMISSOES + "/dentistas/" + ana.getId() + "/regras", financeiro)).get("valorFixoPadraoCentavos").asLong());

        for (String outro : new String[]{"{\"modeloRemuneracao\":\"PERCENTUAL\",\"percentualComissaoPadrao\":30,\"valorFixoPadraoCentavos\":5000}",
                "{\"modeloRemuneracao\":\"DIARIA\",\"valorDiaria\":200,\"valorFixoPadraoCentavos\":5000}",
                "{\"modeloRemuneracao\":\"NENHUM\",\"valorFixoPadraoCentavos\":5000}"}) {
            assertTrue(json(remuneracao(ana, dono, outro)).get("valorFixoPadraoCentavos").isNull(), outro);
            assertNull(mongoTemplate.findById(ana.getId(), Dentista.class).getValorFixoPadraoCentavos(), outro);
        }
        // O cadastro do dentista não mexe no valor fixo
        ok(chamar(HttpMethod.PUT, "/api/dentistas/" + bruno.getId(), dono, "{\"nomeCompleto\":\"Bruno Alves\",\"cro\":\"CRO-SP 99999\","
                + "\"sexo\":\"FEMININO\",\"valorFixoPadraoCentavos\":1}"));
        assertEquals(10000000L, mongoTemplate.findById(bruno.getId(), Dentista.class).getValorFixoPadraoCentavos());
        // A rota antiga, só do percentual, remove o valor fixo padrão ao gravar o percentual; nula, mantém
        ok(chamar(HttpMethod.PUT, COMISSOES + "/dentistas/" + bruno.getId(), dono, "{\"percentualComissaoPadrao\":null}"));
        assertEquals(10000000L, mongoTemplate.findById(bruno.getId(), Dentista.class).getValorFixoPadraoCentavos());
        ok(chamar(HttpMethod.PUT, COMISSOES + "/dentistas/" + bruno.getId(), dono, "{\"percentualComissaoPadrao\":30}"));
        Dentista legado = mongoTemplate.findById(bruno.getId(), Dentista.class);
        assertNull(legado.getValorFixoPadraoCentavos());
        assertEquals(30.0, legado.getPercentualComissaoPadrao());
    }

    // ───────────── regras e retrato ─────────────

    @Test
    void regras_ValorFixoNaPrioridade_RetratoERateioNasParcelas() throws Exception {
        ok(remuneracao(ana, dono, "{\"modeloRemuneracao\":\"VALOR_FIXO\",\"valorFixoPadraoCentavos\":10000}"));
        campo(regras(ana, "{\"escopo\":\"PROCEDIMENTO\",\"nomeProcedimento\":\"EXTRACAO_SIMPLES\",\"tipoCalculo\":\"VALOR_FIXO\",\"percentual\":30}"),
                "regras[0].valorFixoCentavos", MSG_FIXO);
        campo(regras(ana, "{\"escopo\":\"ESPECIALIDADE\",\"especialidade\":\"ESTETICA\",\"tipoCalculo\":\"VALOR_FIXO\",\"valorFixoCentavos\":0}"),
                "regras[0].valorFixoCentavos", MSG_FIXO);
        campo(regras(ana, "{\"escopo\":\"ESPECIALIDADE\",\"especialidade\":\"ESTETICA\",\"tipoCalculo\":\"VALOR_FIXO\",\"valorFixoCentavos\":99.5}"),
                "regras[0].valorFixoCentavos", MSG_FIXO);
        campo(regras(ana, "{\"escopo\":\"ESPECIALIDADE\",\"especialidade\":\"ESTETICA\",\"tipoCalculo\":\"PERCENTUAL\",\"valorFixoCentavos\":500}"),
                "regras[0].percentual", "Informe um percentual de 0 a 100, com até 2 casas decimais.");

        JsonNode gravadas = json(regras(ana, "{\"escopo\":\"PROCEDIMENTO\",\"nomeProcedimento\":\"EXTRACAO_SIMPLES\",\"tipoCalculo\":\"VALOR_FIXO\","
                + "\"valorFixoCentavos\":15001,\"percentual\":40},"
                + "{\"escopo\":\"PROCEDIMENTO\",\"nomeProcedimento\":\"EXTRACAO_DENTE_SISO\",\"tipoCalculo\":\"VALOR_FIXO\",\"valorFixoCentavos\":20000},"
                + "{\"escopo\":\"ESPECIALIDADE\",\"especialidade\":\"ENDODONTIA\",\"percentual\":30,\"valorFixoCentavos\":999}"));
        JsonNode esp = gravadas.get("regras").get(0);
        assertEquals("PERCENTUAL", esp.get("tipoCalculo").asString());
        reais("30", esp.get("percentual"));
        assertTrue(esp.get("valorFixoCentavos").isNull(), "o fixo não pertence à regra de percentual");
        JsonNode proc = gravadas.get("regras").get(1);
        assertEquals("VALOR_FIXO", proc.get("tipoCalculo").asString());
        assertEquals(15001, proc.get("valorFixoCentavos").asLong());
        assertTrue(proc.get("percentual").isNull(), "o percentual não pertence à regra de valor fixo");

        // Regra de valor fixo do procedimento; regra de percentual vence o padrão fixo; sem regra, o padrão fixo
        String extracao = novoProcedimento(ana, "EXTRACAO_SIMPLES");
        retrato(extracao, null, 15001L, OrigemPercentualEnum.PROCEDIMENTO);
        String canal = novoProcedimento(ana, "TRATAMENTO_CANAL_UNIRRADICULAR");
        retrato(canal, 30.0, null, OrigemPercentualEnum.ESPECIALIDADE);
        String profilaxia = novoProcedimento(ana, "PROFILAXIA");
        retrato(profilaxia, null, 10000L, OrigemPercentualEnum.PADRAO);

        // Parcelamento.dividir: 150,01 em 2 dá 75,01 e 75,00
        List<ContaReceber> parcelas = contas(extracao);
        assertEquals(7501, json(get("/api/contas-receber/" + parcelas.get(0).getId(), dono)).get("valorFixoDaParcelaCentavos").asLong());
        assertEquals(7500, json(get("/api/contas-receber/" + parcelas.get(1).getId(), dono)).get("valorFixoDaParcelaCentavos").asLong());
        assertEquals(15001, json(get("/api/contas-receber/" + parcelas.get(1).getId(), dono)).get("valorFixoComissaoCentavos").asLong());

        // Trocar o nome refaz o retrato pela regra nova, inclusive trocando o tipo
        ok(chamar(HttpMethod.PUT, "/api/procedimentos/" + canal, dono,
                "{\"pacienteId\":\"" + maria.getId() + "\",\"nomeProcedimento\":\"EXTRACAO_SIMPLES\",\"valor\":600}"));
        retrato(canal, null, 15001L, OrigemPercentualEnum.PROCEDIMENTO);
        ok(chamar(HttpMethod.PUT, "/api/procedimentos/" + canal, dono,
                "{\"pacienteId\":\"" + maria.getId() + "\",\"nomeProcedimento\":\"RETRATAMENTO_CANAL\",\"valor\":600}"));
        retrato(canal, 30.0, null, OrigemPercentualEnum.ESPECIALIDADE);
        // De um valor fixo para outro (o percentual continua nulo): as contas acompanham
        ok(chamar(HttpMethod.PUT, "/api/procedimentos/" + profilaxia, dono,
                "{\"pacienteId\":\"" + maria.getId() + "\",\"nomeProcedimento\":\"EXTRACAO_SIMPLES\",\"valor\":600}"));
        retrato(profilaxia, null, 15001L, OrigemPercentualEnum.PROCEDIMENTO);
        // Mesma origem e percentual nulo nos dois lados: só o valor fixo muda
        ok(chamar(HttpMethod.PUT, "/api/procedimentos/" + profilaxia, dono,
                "{\"pacienteId\":\"" + maria.getId() + "\",\"nomeProcedimento\":\"EXTRACAO_DENTE_SISO\",\"valor\":600}"));
        retrato(profilaxia, null, 20000L, OrigemPercentualEnum.PROCEDIMENTO);

        // O corpo da conta não escolhe o valor fixo
        ContaReceber c = parcelas.get(0);
        String corpo = "{\"pacienteId\":\"" + maria.getId() + "\",\"descricao\":\"Conta\",\"valorTotal\":300,\"formaPagamento\":\"PIX\","
                + "\"dataVencimento\":\"2026-12-10\",\"status\":\"PENDENTE\",\"procedimentoId\":\"" + extracao + "\"";
        ok(chamar(HttpMethod.PUT, "/api/contas-receber/" + c.getId(), dono, corpo + ",\"valorFixoComissaoCentavos\":1}"));
        assertEquals(15001L, mongoTemplate.findById(c.getId(), ContaReceber.class).getValorFixoComissaoCentavos());

        // Trocar o dentista da conta retrata pela regra do novo dentista: Bruno sem nada, sem retrato
        ok(chamar(HttpMethod.PUT, "/api/contas-receber/" + c.getId(), dono, corpo + ",\"dentistaId\":\"" + bruno.getId() + "\"}"));
        ContaReceber trocada = mongoTemplate.findById(c.getId(), ContaReceber.class);
        assertNull(trocada.getValorFixoComissaoCentavos());
        assertNull(trocada.getPercentualComissaoAplicado());
    }

    @Test
    void ajusteManual_PercentualOuValorFixo_AcimaDoValorSinalizado() throws Exception {
        ok(remuneracao(ana, dono, "{\"modeloRemuneracao\":\"PERCENTUAL\",\"percentualComissaoPadrao\":40}"));
        ok(regras(ana, "{\"escopo\":\"PROCEDIMENTO\",\"nomeProcedimento\":\"EXTRACAO_SIMPLES\",\"tipoCalculo\":\"VALOR_FIXO\",\"valorFixoCentavos\":12000}"));
        String procId = novoProcedimento(ana, "EXTRACAO_SIMPLES");

        JsonNode pelaRegra = json(get(COMISSOES + "/procedimentos/" + procId, financeiro));
        assertEquals("VALOR_FIXO", pelaRegra.get("tipoCalculo").asString());
        assertEquals(12000, pelaRegra.get("valorFixoComissaoCentavos").asLong());
        assertEquals(12000, pelaRegra.get("valorFixoPelaRegraCentavos").asLong());
        assertTrue(pelaRegra.get("percentualPelaRegra").isNull());
        assertTrue(pelaRegra.get("valorFixoPadraoDoDentistaCentavos").isNull());
        assertFalse(pelaRegra.get("valorFixoAcimaDoValor").asBoolean());

        campo(ajuste(procId, "{\"percentualComissaoAplicado\":20,\"valorFixoComissaoCentavos\":5000}"), "valorFixoComissaoCentavos", MSG_SO_UM);
        campo(ajuste(procId, "{\"valorFixoComissaoCentavos\":0}"), "valorFixoComissaoCentavos", MSG_FIXO);
        assertEquals(403, chamar(HttpMethod.PUT, COMISSOES + "/procedimentos/" + procId, financeiro, "{\"valorFixoComissaoCentavos\":5000}").getStatus());

        JsonNode acima = json(ajuste(procId, "{\"valorFixoComissaoCentavos\":70000}"));
        assertEquals("MANUAL", acima.get("origemPercentual").asString());
        assertTrue(acima.get("valorFixoAcimaDoValor").asBoolean(), "R$ 700,00 num procedimento de R$ 600,00");
        retrato(procId, null, 70000L, OrigemPercentualEnum.MANUAL);

        JsonNode pct = json(ajuste(procId, "{\"percentualComissaoAplicado\":20}"));
        assertEquals("PERCENTUAL", pct.get("tipoCalculo").asString());
        assertTrue(pct.get("valorFixoComissaoCentavos").isNull());
        retrato(procId, 20.0, null, OrigemPercentualEnum.MANUAL);

        ok(ajuste(procId, "{\"percentualComissaoAplicado\":null,\"valorFixoComissaoCentavos\":null}"));
        retrato(procId, null, 12000L, OrigemPercentualEnum.PROCEDIMENTO);

        Clinica outra = clinica();
        ativa(outra, PlanoEnum.PRO, CicloAssinaturaEnum.MENSAL, "sub_" + outra.getId(), HOJE.plusDays(10));
        assertEquals(404, chamar(HttpMethod.PUT, COMISSOES + "/procedimentos/" + procId, usuario(outra, RoleEnum.PROPRIETARIO),
                "{\"valorFixoComissaoCentavos\":5000}").getStatus());
        retrato(procId, null, 12000L, OrigemPercentualEnum.PROCEDIMENTO);
    }

    // ───────────── cálculo ─────────────

    @Test
    void recebido_ProporcionalAoBruto_EstornoEDevolucaoGeramAjusteETaxaNao() throws Exception {
        ok(remuneracao(ana, dono, "{\"modeloRemuneracao\":\"VALOR_FIXO\",\"valorFixoPadraoCentavos\":5001}"));
        // R$ 100,00 fixos numa conta de R$ 300,00: R$ 100,00 recebidos com taxa e R$ 50,00 sem
        Recebimento comTaxa = rec("100", "97");
        Recebimento semTaxa = rec("50", "50");
        ContaReceber parcial = conta(ana, "300", 10000L, null, 1, 1, comTaxa, semTaxa);
        // Parcela 2 de 2 de um atendimento de R$ 150,01 fixos, quitada
        ContaReceber parcela = conta(ana, "300", 15001L, null, 2, 2, rec("300", "300"));
        // Sem retrato: o padrão fixo do dentista, na parte da parcela 1 de 2 (50,01 em 2 dá 25,01)
        ContaReceber semRetrato = conta(ana, "100", null, null, 2, 1, rec("100", "100"));

        JsonNode apurado = json(get(COMISSOES + "?" + NOVEMBRO + "&dentistaId=" + ana.getId(), dono));
        JsonNode linha = apurado.get("dentistas").get(0);
        assertEquals(5001, linha.get("valorFixoPadraoCentavos").asLong());
        reais("150.01", linha.get("comissaoGerada"));
        assertEquals(0, linha.get("semPercentual").asLong());
        JsonNode itens = apurado.get("itens");
        JsonNode i1 = item(itens, parcial.getId(), comTaxa.getId());
        reais("97", i1.get("valorBase"));
        reais("33.33", i1.get("valorComissao"));
        assertEquals("VALOR_FIXO", i1.get("tipoCalculo").asString());
        assertEquals(10000, i1.get("valorFixoCentavos").asLong());
        assertTrue(i1.get("percentual").isNull());
        reais("16.67", item(itens, parcial.getId(), semTaxa.getId()).get("valorComissao"));
        JsonNode i3 = item(itens, parcela.getId(), null);
        assertEquals(7500, i3.get("valorFixoCentavos").asLong());
        reais("75", i3.get("valorComissao"));
        JsonNode i4 = item(itens, semRetrato.getId(), null);
        assertEquals("PADRAO", i4.get("origemPercentual").asString());
        reais("25.01", i4.get("valorComissao"));

        JsonNode fechado = fechar(ana);
        reais("150.01", fechado.get("valorComissaoBruta"));
        JsonNode congelado = item(fechado.get("itens"), parcial.getId(), semTaxa.getId());
        assertEquals("VALOR_FIXO", congelado.get("tipoCalculo").asString());
        assertEquals(10000, congelado.get("valorFixoCentavos").asLong());
        assertTrue(congelado.get("percentual").isNull());

        // Taxa que chega depois não reduz o valor fixo
        mongoTemplate.updateFirst(Query.query(Criteria.where("id").is(parcial.getId())),
                new Update().set("recebimentos.0.valorLiquido", 90.0), ContaReceber.class);
        apuracao.conciliarContaSemFalhar(pro.getId(), parcial.getId());
        assertTrue(ajustes().isEmpty(), "taxa posterior não gera ajuste");

        // Estorno do recebimento de R$ 50,00: devolve a parte dele
        mongoTemplate.updateFirst(Query.query(Criteria.where("id").is(parcial.getId())),
                new Update().set("recebimentos.1.estornadoEm", LocalDate.of(2026, 12, 1).atStartOfDay()), ContaReceber.class);
        apuracao.conciliarContaSemFalhar(pro.getId(), parcial.getId());
        // Devolução parcial do de R$ 100,00 para R$ 40,00: 13,33 devidos, 33,33 lançados
        mongoTemplate.updateFirst(Query.query(Criteria.where("id").is(parcial.getId())),
                new Update().set("recebimentos.0.valor", 40.0).set("recebimentos.0.valorLiquido", 40.0), ContaReceber.class);
        apuracao.conciliarContaSemFalhar(pro.getId(), parcial.getId());
        apuracao.conciliarContaSemFalhar(pro.getId(), parcial.getId());
        List<AjusteComissao> ajustes = ajustes();
        assertEquals(2, ajustes.size(), "conferir de novo não duplica");
        AjusteComissao estorno = ajustes.stream().filter(a -> a.getMotivo() == MotivoAjusteComissaoEnum.ESTORNO).findFirst().orElseThrow();
        assertEquals(-1667L, estorno.getValor());
        assertEquals(10000L, estorno.getValorFixoCentavos());
        AjusteComissao devolucao = ajustes.stream().filter(a -> a.getMotivo() == MotivoAjusteComissaoEnum.VALOR_ALTERADO).findFirst().orElseThrow();
        assertEquals(-2000L, devolucao.getValor());

        JsonNode pendentes = json(get(COMISSOES + "?" + NOVEMBRO + "&dentistaId=" + ana.getId(), dono));
        assertEquals(0, pendentes.get("itens").size());
        reais("-36.67", pendentes.get("dentistas").get(0).get("ajustesPendentes"));
        assertEquals(10000, pendentes.get("ajustes").get(0).get("valorFixoCentavos").asLong());
    }

    @Test
    void recebidoLiquido_LiquidoZeroComBrutoPago_RendeValorFixoEPercentualNao() throws Exception {
        ok(remuneracao(ana, dono, "{\"modeloRemuneracao\":\"PERCENTUAL\",\"percentualComissaoPadrao\":40}"));
        // A taxa consumiu o recebimento inteiro: líquido zero, bruto de R$ 100,00
        ContaReceber fixa = conta(ana, "100", 6000L, null, 1, 1, rec("100", "0"));
        ContaReceber percentual = conta(ana, "100", null, 40.0, 1, 1, rec("100", "0"));
        JsonNode apurado = json(get(COMISSOES + "?" + NOVEMBRO + "&dentistaId=" + ana.getId(), dono));
        JsonNode linha = apurado.get("dentistas").get(0);
        reais("60", linha.get("comissaoGerada"));
        reais("0", linha.get("valorBase"));
        assertEquals(1, linha.get("itensAFechar").asLong());
        assertEquals(0, linha.get("semPercentual").asLong());
        JsonNode item = item(apurado.get("itens"), fixa.getId(), null);
        reais("0", item.get("valorBase"));
        reais("60", item.get("valorComissao"));
        assertThrows(AssertionError.class, () -> item(apurado.get("itens"), percentual.getId(), null));
        reais("60", fechar(ana).get("valorComissaoBruta"));
    }

    @Test
    void produzido_ConvenioDeValorZeroEValorFixoInteiro_ProcedimentoAlteradoGeraAjuste() throws Exception {
        ok(chamar(HttpMethod.PUT, COMISSOES + "/configuracao", dono, "{\"baseComissao\":\"PRODUZIDO\"}"));
        ok(remuneracao(ana, dono, "{\"modeloRemuneracao\":\"PERCENTUAL\",\"percentualComissaoPadrao\":40}"));
        LocalDate dia = LocalDate.of(2026, 11, 10);
        Procedimento convenio = mongoTemplate.save(Procedimento.builder().clinicaId(pro.getId()).pacienteId(maria.getId())
                .dentistaId(ana.getId()).status(StatusProcedimentoEnum.CONCLUIDO).dataRealizacao(dia).valor(0.0)
                .valorFixoComissaoCentavos(8000L).origemPercentualComissao(OrigemPercentualEnum.MANUAL).build());
        Procedimento caro = mongoTemplate.save(Procedimento.builder().clinicaId(pro.getId()).pacienteId(maria.getId())
                .dentistaId(ana.getId()).status(StatusProcedimentoEnum.CONCLUIDO).dataRealizacao(dia).valor(150.0)
                .valorFixoComissaoCentavos(20000L).origemPercentualComissao(OrigemPercentualEnum.MANUAL).build());
        // Valor zero no percentual e valor zero sem dentista continuam fora, como antes
        mongoTemplate.save(Procedimento.builder().clinicaId(pro.getId()).pacienteId(maria.getId()).dentistaId(ana.getId())
                .status(StatusProcedimentoEnum.CONCLUIDO).dataRealizacao(dia).valor(0.0).build());
        mongoTemplate.save(Procedimento.builder().clinicaId(pro.getId()).pacienteId(maria.getId())
                .status(StatusProcedimentoEnum.CONCLUIDO).dataRealizacao(dia).valor(0.0).build());

        JsonNode apurado = json(get(COMISSOES + "?" + NOVEMBRO + "&dentistaId=" + ana.getId(), dono));
        JsonNode linha = apurado.get("dentistas").get(0);
        reais("280", linha.get("comissaoGerada"));
        reais("150", linha.get("valorBase"));
        assertEquals(2, linha.get("itensAFechar").asLong());
        assertEquals(0, linha.get("semPercentual").asLong());
        assertEquals(0, apurado.get("semDentista").get("itens").asLong());
        JsonNode faturamento = json(get("/api/relatorios/dentistas/faturamento?" + NOVEMBRO, dono));
        reais("280", faturamento.get("totais").get("comissao"));

        JsonNode fechado = fechar(ana);
        reais("280", fechado.get("valorFinal"));
        for (JsonNode i : fechado.get("itens")) {
            assertEquals("VALOR_FIXO", i.get("tipoCalculo").asString());
        }

        // Mudar o valor do procedimento não mexe no fixo; deixar de estar concluído devolve o fixo inteiro
        mongoTemplate.updateFirst(Query.query(Criteria.where("id").is(caro.getId())), new Update().set("valor", 90.0), Procedimento.class);
        apuracao.conciliarProcedimentoSemFalhar(pro.getId(), caro.getId());
        assertTrue(ajustes().isEmpty());
        mongoTemplate.updateFirst(Query.query(Criteria.where("id").is(convenio.getId())),
                new Update().set("status", StatusProcedimentoEnum.EM_ANDAMENTO), Procedimento.class);
        apuracao.conciliarProcedimentoSemFalhar(pro.getId(), convenio.getId());
        mongoTemplate.remove(caro);
        apuracao.conciliarProcedimentoSemFalhar(pro.getId(), caro.getId());
        List<AjusteComissao> ajustes = ajustes();
        assertEquals(2, ajustes.size());
        assertEquals(-28000L, ajustes.stream().mapToLong(AjusteComissao::getValor).sum());
        assertTrue(ajustes.stream().anyMatch(a -> a.getMotivo() == MotivoAjusteComissaoEnum.PROCEDIMENTO_ALTERADO && a.getValor() == -8000L));
        assertTrue(ajustes.stream().anyMatch(a -> a.getMotivo() == MotivoAjusteComissaoEnum.EXCLUIDO && a.getValor() == -20000L));
    }

    @Test
    void misto_DiariaMaisValorFixo_ZeroManualContinuaAviso() throws Exception {
        ok(remuneracao(ana, dono, "{\"modeloRemuneracao\":\"MISTO\",\"valorDiaria\":250,\"valorFixoPadraoCentavos\":3000}"));
        conta(ana, "200", null, null, 1, 1, rec("200", "200"));
        assertEquals(201, chamar(HttpMethod.POST, COMISSOES + "/diarias", dono, "{\"dentistaId\":\"" + ana.getId() + "\",\"data\":\"2026-11-05\"}").getStatus());
        JsonNode linha = json(get(COMISSOES + "?" + NOVEMBRO, dono)).get("dentistas").get(0);
        reais("30", linha.get("comissaoGerada"));
        reais("250", linha.get("diarias"));
        reais("280", linha.get("totalAFechar"));
        reais("280", fechar(ana).get("valorFinal"));

        // Em VALOR_FIXO, percentual zero manual continua sendo aviso; em DIARIA o fixo não gera
        ok(remuneracao(bruno, dono, "{\"modeloRemuneracao\":\"VALOR_FIXO\",\"valorFixoPadraoCentavos\":3000}"));
        conta(bruno, "100", null, 0.0, 1, 1, rec("100", "100"));
        JsonNode doBruno = json(get(COMISSOES + "?" + NOVEMBRO + "&dentistaId=" + bruno.getId(), dono)).get("dentistas").get(0);
        assertEquals(1, doBruno.get("semPercentual").asLong());
        ok(remuneracao(bruno, dono, "{\"modeloRemuneracao\":\"DIARIA\",\"valorDiaria\":100}"));
        conta(bruno, "100", 5000L, null, 1, 1, rec("100", "100"));
        doBruno = json(get(COMISSOES + "?" + NOVEMBRO + "&dentistaId=" + bruno.getId(), dono)).get("dentistas").get(0);
        reais("0", doBruno.get("comissaoGerada"));
        assertEquals(0, doBruno.get("semPercentual").asLong());
    }
}
