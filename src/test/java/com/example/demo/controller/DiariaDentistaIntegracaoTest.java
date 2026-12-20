package com.example.demo.controller;

import com.example.demo.enums.CategoriaContaPagarEnum;
import com.example.demo.enums.CicloAssinaturaEnum;
import com.example.demo.enums.FormaPagamentoEnum;
import com.example.demo.enums.OrigemRecebimentoEnum;
import com.example.demo.enums.PermissaoEnum;
import com.example.demo.enums.PlanoEnum;
import com.example.demo.enums.RoleEnum;
import com.example.demo.enums.SexoEnum;
import com.example.demo.enums.StatusAgendamentoEnum;
import com.example.demo.enums.StatusFinanceiroEnum;
import com.example.demo.model.AjusteComissao;
import com.example.demo.model.Agendamento;
import com.example.demo.model.Clinica;
import com.example.demo.model.ContaPagar;
import com.example.demo.model.ContaReceber;
import com.example.demo.model.Dentista;
import com.example.demo.model.DiariaDentista;
import com.example.demo.model.Paciente;
import com.example.demo.model.Recebimento;
import com.example.demo.model.User;
import com.example.demo.service.ComissaoService;
import com.example.demo.service.DiariaDentistaService;
import com.example.demo.util.FusoBrasil;
import org.bson.Document;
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
import tools.jackson.databind.JsonNode;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.EnumSet;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import static org.junit.jupiter.api.Assertions.*;

/** Remuneração de dentistas, etapa 1 (contrato, seções 25 a 29): modelos prontos e diárias de atendimento. Hoje é 02/12/2026. */
@SpringBootTest(properties = {"spring.mongodb.uri=mongodb://localhost:27017/tmp_teste_diarias",
        "asaas.webhook-token=" + AssinaturaTestBase.TOKEN_WEBHOOK})
@AutoConfigureMockMvc
@EnabledIf("com.example.demo.controller.AssinaturaTestBase#mongoLocalDisponivel")
class DiariaDentistaIntegracaoTest extends AssinaturaTestBase {

    private static final LocalDate HOJE = LocalDate.of(2026, 12, 2);
    private static final String DIARIAS = "/api/relatorios/comissoes/diarias";
    private static final String NOV = "de=2026-11-01&ate=2026-11-30";

    @Autowired ComissaoService comissaoService;
    @Autowired DiariaDentistaService diariaService;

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
        ReflectionTestUtils.setField(diariaService, "relogio", relogio);
        pro = clinica();
        ativa(pro, PlanoEnum.PRO, CicloAssinaturaEnum.MENSAL, "sub_" + pro.getId(), HOJE.plusDays(10));
        dono = usuario(pro, RoleEnum.PROPRIETARIO);
        financeiro = com(pro, RoleEnum.RECEPCIONISTA, PermissaoEnum.AUDITORIA_FINANCEIRA);
        ana = dentista(pro, "Ana Lima", 40.0);
        bruno = dentista(pro, "Bruno Alves", null);
        maria = mongoTemplate.save(Paciente.builder().clinicaId(pro.getId()).nomeCompleto("Maria Souza").ativo(true).build());
    }

    @AfterEach
    void restaurar() {
        ReflectionTestUtils.setField(comissaoService, "relogio", Clock.systemUTC());
        ReflectionTestUtils.setField(diariaService, "relogio", Clock.systemUTC());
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

    private User com(Clinica c, RoleEnum role, PermissaoEnum... permissoes) {
        User u = usuario(c, role);
        u.setPermissoes(EnumSet.copyOf(Arrays.asList(permissoes)));
        return userRepository.save(u);
    }

    private MockHttpServletResponse remuneracao(Dentista d, User quem, String corpo) throws Exception {
        return chamar(HttpMethod.PUT, "/api/relatorios/comissoes/dentistas/" + d.getId() + "/remuneracao", quem, corpo);
    }

    private void diaria(Dentista d, String modelo, String percentual, String valor) throws Exception {
        assertEquals(200, remuneracao(d, dono, "{\"modeloRemuneracao\":\"" + modelo + "\",\"percentualComissaoPadrao\":" + percentual
                + ",\"valorDiaria\":" + valor + "}").getStatus());
    }

    private MockHttpServletResponse lancar(User quem, Dentista d, String data, String extra) throws Exception {
        return chamar(HttpMethod.POST, DIARIAS, quem, "{\"dentistaId\":\"" + d.getId() + "\",\"data\":\"" + data + "\""
                + (extra == null ? "" : "," + extra) + "}");
    }

    private JsonNode criada(MockHttpServletResponse r) throws Exception {
        assertEquals(201, r.getStatus(), r.getContentAsString());
        return json(r);
    }

    private ContaReceber conta(Dentista d, Double percentual, String valor, LocalDate dia) {
        Recebimento r = Recebimento.builder().id(UUID.randomUUID().toString()).valor(Double.valueOf(valor)).valorLiquido(Double.valueOf(valor))
                .data(dia).forma(FormaPagamentoEnum.PIX).origem(OrigemRecebimentoEnum.MANUAL).build();
        return mongoTemplate.save(ContaReceber.builder().clinicaId(pro.getId()).pacienteId(maria.getId()).descricao("Tratamento")
                .valorTotal(Double.valueOf(valor)).valorPago(Double.valueOf(valor)).formaPagamento(FormaPagamentoEnum.PIX)
                .status(StatusFinanceiroEnum.PAGO).dataVencimento(dia).dataPagamento(dia).dentistaId(d.getId())
                .percentualComissaoAplicado(percentual).recebimentos(new ArrayList<>(List.of(r))).build());
    }

    private void agendamento(Dentista d, LocalDate dia, int hora, StatusAgendamentoEnum status) {
        Agendamento a = new Agendamento();
        a.setClinicaId(pro.getId());
        a.setPacienteId(maria.getId());
        a.setDentistaId(d.getId());
        a.setDataHoraInicio(dia.atTime(hora, 0));
        a.setDataHoraFim(dia.atTime(hora, 45));
        a.setStatus(status);
        mongoTemplate.save(a);
    }

    private void campo(MockHttpServletResponse r, String campo, String mensagem) throws Exception {
        assertEquals(400, r.getStatus(), r.getContentAsString());
        assertEquals(mensagem, json(r).get("mensagem").get(campo).asString(), r.getContentAsString());
    }

    private static void reais(String esperado, JsonNode valor) {
        assertEquals(0, new BigDecimal(esperado).compareTo(valor.decimalValue()), "esperado " + esperado + ", veio " + valor);
    }

    private static JsonNode linha(JsonNode lista, Dentista d) {
        for (JsonNode l : lista) {
            if (d.getId().equals(l.get("dentistaId").asString())) {
                return l;
            }
        }
        return null;
    }

    private JsonNode fecharNovembro(Dentista d) throws Exception {
        MockHttpServletResponse r = chamar(HttpMethod.POST, "/api/relatorios/comissoes/fechamentos", dono,
                "{\"dentistaId\":\"" + d.getId() + "\",\"de\":\"2026-11-01\",\"ate\":\"2026-11-30\"}");
        assertEquals(201, r.getStatus(), r.getContentAsString());
        return json(r);
    }

    // ───────────── configuração ─────────────

    @Test
    void modelos_ConfiguracaoSoDoDono_ValidacaoELimpeza() throws Exception {
        JsonNode config = json(get("/api/relatorios/comissoes/configuracao", dono));
        assertEquals("PERCENTUAL", linha(config.get("dentistas"), ana).get("modeloRemuneracao").asString(), "antigo com percentual");
        assertEquals("NENHUM", linha(config.get("dentistas"), bruno).get("modeloRemuneracao").asString(), "antigo sem percentual");

        JsonNode misto = json(remuneracao(ana, dono, "{\"modeloRemuneracao\":\"MISTO\",\"percentualComissaoPadrao\":30,\"valorDiaria\":250.5}"));
        assertEquals("MISTO", misto.get("modeloRemuneracao").asString());
        reais("30", misto.get("percentualComissaoPadrao"));
        reais("250.50", misto.get("valorDiaria"));
        assertEquals(25050L, mongoTemplate.findById(ana.getId(), Dentista.class).getValorDiaria());

        JsonNode soDiaria = json(remuneracao(ana, dono, "{\"modeloRemuneracao\":\"DIARIA\",\"percentualComissaoPadrao\":30,\"valorDiaria\":300}"));
        assertTrue(soDiaria.get("percentualComissaoPadrao").isNull(), "DIARIA apaga o percentual");
        JsonNode soPercentual = json(remuneracao(ana, dono, "{\"modeloRemuneracao\":\"PERCENTUAL\",\"percentualComissaoPadrao\":35,\"valorDiaria\":300}"));
        assertTrue(soPercentual.get("valorDiaria").isNull(), "PERCENTUAL apaga a diária");
        JsonNode nenhum = json(remuneracao(ana, dono, "{\"modeloRemuneracao\":\"NENHUM\",\"percentualComissaoPadrao\":35,\"valorDiaria\":300}"));
        assertTrue(nenhum.get("percentualComissaoPadrao").isNull() && nenhum.get("valorDiaria").isNull());
        assertEquals(json(remuneracao(bruno, dono, "{\"modeloRemuneracao\":\"MISTO\",\"valorDiaria\":200}")).get("percentualComissaoPadrao").isNull(),
                true, "no misto o percentual é opcional");

        String modelo = "Modelo de comissão inválido. Informe Sem comissão, Percentual, Diária, Diária mais percentual ou Valor fixo.";
        campo(remuneracao(ana, dono, "{\"modeloRemuneracao\":\"VALOR_FIXO\"}"), "valorFixoPadraoCentavos",
                "Informe um valor fixo maior que zero e de até R$ 100.000,00.");
        campo(remuneracao(ana, dono, "{\"modeloRemuneracao\":\"OUTRO\"}"), "modeloRemuneracao", modelo);
        campo(remuneracao(ana, dono, "{}"), "modeloRemuneracao", modelo);
        campo(remuneracao(ana, dono, "{\"modeloRemuneracao\":\"PERCENTUAL\"}"), "percentualComissaoPadrao",
                "Informe um percentual de 0 a 100, com até 2 casas decimais.");
        String valor = "Informe o valor da diária, maior que zero e com até 2 casas decimais.";
        for (String invalido : new String[]{"null", "0", "-1", "10.001", "100000.01"}) {
            campo(remuneracao(ana, dono, "{\"modeloRemuneracao\":\"DIARIA\",\"valorDiaria\":" + invalido + "}"), "valorDiaria", valor);
        }
        assertEquals(200, remuneracao(ana, dono, "{\"modeloRemuneracao\":\"DIARIA\",\"valorDiaria\":100000.00}").getStatus());

        erro(remuneracao(ana, financeiro, "{\"modeloRemuneracao\":\"DIARIA\",\"valorDiaria\":300}"), 403,
                "Somente o proprietário ou um sócio pode alterar as comissões.");
        User socio = usuario(pro, RoleEnum.SOCIO);
        assertEquals(200, remuneracao(ana, socio, "{\"modeloRemuneracao\":\"DIARIA\",\"valorDiaria\":300}").getStatus());
        Dentista deOutra = dentista(clinica(), "Outra", null);
        assertEquals(404, remuneracao(deOutra, dono, "{\"modeloRemuneracao\":\"DIARIA\",\"valorDiaria\":300}").getStatus());

        // a rota antiga do percentual não mexe no modelo
        chamar(HttpMethod.PUT, "/api/relatorios/comissoes/dentistas/" + ana.getId(), dono, "{\"percentualComissaoPadrao\":10}");
        assertEquals(com.example.demo.enums.ModeloRemuneracaoEnum.DIARIA, mongoTemplate.findById(ana.getId(), Dentista.class).getModeloRemuneracao());
    }

    // ───────────── lançamento ─────────────

    @Test
    void lancamento_InteiraMeiaPadraoEForaDoPadrao() throws Exception {
        diaria(ana, "DIARIA", "null", "250.01");
        JsonNode inteira = criada(lancar(financeiro, ana, "2026-11-10", null));
        assertEquals("INTEIRA", inteira.get("tipo").asString());
        reais("250.01", inteira.get("valor"));
        assertTrue(inteira.get("valorPadrao").asBoolean());
        assertEquals("MANUAL", inteira.get("origem").asString());
        assertEquals("ABERTA", inteira.get("situacao").asString());
        assertEquals("2026-11-10", inteira.get("data").asString());

        JsonNode meia = criada(lancar(financeiro, ana, "2026-11-11", "\"tipo\":\"MEIA\",\"observacao\":\"  Só pela manhã  \""));
        reais("125.01", meia.get("valor"));
        assertEquals("Só pela manhã", meia.get("observacao").asString());

        erro(lancar(financeiro, ana, "2026-11-12", "\"valor\":400"), 403,
                "Somente o proprietário ou um sócio pode lançar diária com valor diferente do padrão.");
        assertEquals(201, lancar(financeiro, ana, "2026-11-12", "\"valor\":250.01").getStatus(), "o padrão informado é aceito");
        JsonNode avulsa = criada(lancar(dono, ana, "2026-11-13", "\"valor\":400"));
        assertFalse(avulsa.get("valorPadrao").asBoolean());

        erro(lancar(dono, ana, "2026-11-10", null), 409, "Data já possui diária lançada para este dentista.");
        campo(lancar(dono, ana, "2026-12-03", null), "data", "A data da diária não pode ser posterior à data atual.");
        campo(chamar(HttpMethod.POST, DIARIAS, dono, "{\"dentistaId\":\"" + ana.getId() + "\"}"), "data", "Informe a data.");
        campo(chamar(HttpMethod.POST, DIARIAS, dono, "{\"data\":\"2026-11-14\"}"), "dentistaId", "Informe o dentista.");
        campo(lancar(dono, bruno, "2026-11-14", null), "dentistaId",
                "Dentista sem modelo de diária. Altere o modelo de comissão para Diária ou Diária mais percentual.");
        campo(lancar(dono, ana, "2026-11-14", "\"tipo\":\"DUPLA\""), "tipo", "Tipo de diária inválido. Informe Diária inteira ou Meia diária.");
        campo(lancar(dono, ana, "2026-11-14", "\"observacao\":\"" + "x".repeat(201) + "\""), "observacao",
                "A observação deve ter no máximo 200 caracteres.");
        campo(lancar(dono, ana, "2026-11-14", "\"valor\":0"), "valor", "Informe o valor da diária, maior que zero e com até 2 casas decimais.");
        assertEquals(404, lancar(dono, dentista(clinica(), "Outra", null), "2026-11-14", null).getStatus());

        JsonNode lista = json(get(DIARIAS + "?" + NOV, financeiro));
        assertEquals(4, lista.get("quantidade").asInt());
        reais("1025.03", lista.get("total"));
        assertEquals("2026-11-10", lista.get("diarias").get(0).get("data").asString());

        JsonNode trocada = json(chamar(HttpMethod.PUT, DIARIAS + "/" + inteira.get("id").asString(), financeiro, "{\"tipo\":\"MEIA\"}"));
        reais("125.01", trocada.get("valor"));
        assertEquals(204, chamar(HttpMethod.DELETE, DIARIAS + "/" + meia.get("id").asString(), financeiro, null).getStatus());
        assertEquals(3, json(get(DIARIAS + "?" + NOV, financeiro)).get("quantidade").asInt());
    }

    @Test
    void lancamentoSimultaneo_UmaDiariaSo() throws Exception {
        diaria(ana, "DIARIA", "null", "300");
        ExecutorService ex = Executors.newFixedThreadPool(4);
        CountDownLatch largada = new CountDownLatch(1);
        try {
            List<Future<Integer>> futuros = new ArrayList<>();
            for (int i = 0; i < 4; i++) {
                futuros.add(ex.submit(() -> {
                    largada.await();
                    return lancar(financeiro, ana, "2026-11-10", null).getStatus();
                }));
            }
            largada.countDown();
            List<Integer> status = new ArrayList<>();
            for (Future<Integer> f : futuros) {
                status.add(f.get());
            }
            assertEquals(1, status.stream().filter(s -> s == 201).count(), status.toString());
            assertEquals(3, status.stream().filter(s -> s == 409).count(), status.toString());
        } finally {
            ex.shutdownNow();
        }
        assertEquals(1, mongoTemplate.count(Query.query(Criteria.where("clinicaId").is(pro.getId())), DiariaDentista.class));
    }

    // ───────────── sugestões da agenda ─────────────

    @Test
    void sugestoesDaAgenda_ELoteEmUmClique() throws Exception {
        diaria(ana, "MISTO", "30", "250");
        agendamento(ana, LocalDate.of(2026, 11, 10), 9, StatusAgendamentoEnum.REALIZADO);
        agendamento(ana, LocalDate.of(2026, 11, 10), 23, StatusAgendamentoEnum.REALIZADO);
        agendamento(ana, LocalDate.of(2026, 11, 11), 0, StatusAgendamentoEnum.REALIZADO);
        agendamento(ana, LocalDate.of(2026, 11, 12), 9, StatusAgendamentoEnum.FALTOU);
        agendamento(ana, LocalDate.of(2026, 11, 13), 9, StatusAgendamentoEnum.AGENDADO);
        agendamento(ana, LocalDate.of(2026, 11, 14), 9, StatusAgendamentoEnum.REALIZADO);
        agendamento(ana, LocalDate.of(2026, 12, 1), 9, StatusAgendamentoEnum.REALIZADO);
        agendamento(bruno, LocalDate.of(2026, 11, 10), 9, StatusAgendamentoEnum.REALIZADO);
        criada(lancar(dono, ana, "2026-11-14", null));

        JsonNode s = json(get(DIARIAS + "/sugestoes?" + NOV, financeiro)).get("sugestoes");
        assertEquals(2, s.size(), s.toString());
        assertEquals("2026-11-10", s.get(0).get("data").asString());
        assertEquals(2, s.get(0).get("atendimentos").asInt());
        reais("250", s.get(0).get("valor"));
        assertEquals("2026-11-11", s.get(1).get("data").asString());
        assertEquals(0, json(get(DIARIAS + "/sugestoes?" + NOV + "&dentistaId=" + bruno.getId(), financeiro)).get("sugestoes").size(),
                "quem não recebe por diária não tem sugestão");

        JsonNode lote = json(chamar(HttpMethod.POST, DIARIAS + "/lote", financeiro, "{\"dentistaId\":\"" + ana.getId()
                + "\",\"datas\":[\"2026-11-10\",\"2026-11-11\",\"2026-11-14\",\"2026-11-10\"]}"));
        assertEquals(2, lote.get("criadas").size());
        assertEquals("AGENDA", lote.get("criadas").get(0).get("origem").asString());
        assertEquals("[\"2026-11-14\"]", lote.get("ignoradas").toString());
        assertEquals(0, json(get(DIARIAS + "/sugestoes?" + NOV, financeiro)).get("sugestoes").size());

        agendamento(ana, LocalDate.of(2026, 12, 2), 9, StatusAgendamentoEnum.REALIZADO);
        agendamento(ana, LocalDate.of(2026, 12, 3), 9, StatusAgendamentoEnum.REALIZADO);
        JsonNode dezembro = json(get(DIARIAS + "/sugestoes?de=2026-12-01&ate=2026-12-31", financeiro)).get("sugestoes");
        assertEquals(2, dezembro.size(), "dia futuro não é sugerido: " + dezembro);
        assertEquals("2026-12-02", dezembro.get(1).get("data").asString());
        assertEquals(0, json(get(DIARIAS + "/sugestoes?de=2026-12-03&ate=2026-12-31", financeiro)).get("sugestoes").size());

        campo(chamar(HttpMethod.POST, DIARIAS + "/lote", dono, "{\"dentistaId\":\"" + ana.getId() + "\",\"datas\":[]}"), "datas",
                "Selecione ao menos uma data.");
        List<String> muitas = new ArrayList<>();
        for (int i = 0; i < 63; i++) {
            muitas.add("\"" + LocalDate.of(2026, 9, 1).plusDays(i) + "\"");
        }
        campo(chamar(HttpMethod.POST, DIARIAS + "/lote", dono, "{\"dentistaId\":\"" + ana.getId() + "\",\"datas\":" + muitas + "}"), "datas",
                "Selecione no máximo 62 datas por lançamento.");
        campo(chamar(HttpMethod.POST, DIARIAS + "/lote", dono, "{\"dentistaId\":\"" + ana.getId() + "\",\"datas\":[\"2026-12-05\"]}"), "datas",
                "A data da diária não pode ser posterior à data atual.");
    }

    @Test
    void loteManualComObservacao_ELoteSemOsCamposContinuaAgenda() throws Exception {
        diaria(ana, "DIARIA", "null", "300");
        String lote = DIARIAS + "/lote";
        JsonNode manual = json(chamar(HttpMethod.POST, lote, financeiro, "{\"dentistaId\":\"" + ana.getId()
                + "\",\"datas\":[\"2026-11-10\",\"2026-11-11\"],\"tipo\":\"MEIA\",\"origem\":\"MANUAL\",\"observacao\":\"  Mutirão  \"}"));
        assertEquals(2, manual.get("criadas").size());
        for (JsonNode d : manual.get("criadas")) {
            assertEquals("MANUAL", d.get("origem").asString());
            assertEquals("Mutirão", d.get("observacao").asString());
            reais("150", d.get("valor"));
        }
        JsonNode padrao = json(chamar(HttpMethod.POST, lote, financeiro, "{\"dentistaId\":\"" + ana.getId() + "\",\"datas\":[\"2026-11-12\"]}"));
        assertEquals("AGENDA", padrao.get("criadas").get(0).get("origem").asString());
        assertTrue(padrao.get("criadas").get(0).get("observacao").isNull());
        assertEquals(3, mongoTemplate.count(Query.query(Criteria.where("clinicaId").is(pro.getId())), DiariaDentista.class));

        campo(chamar(HttpMethod.POST, lote, financeiro, "{\"dentistaId\":\"" + ana.getId() + "\",\"datas\":[\"2026-11-13\"],\"origem\":\"OUTRA\"}"),
                "origem", "Origem inválida. Informe Sugestão da agenda ou Lançamento manual.");
        campo(chamar(HttpMethod.POST, lote, financeiro, "{\"dentistaId\":\"" + ana.getId() + "\",\"datas\":[\"2026-11-13\"],\"observacao\":\""
                + "x".repeat(201) + "\"}"), "observacao", "A observação deve ter no máximo 200 caracteres.");
        assertEquals(3, mongoTemplate.count(Query.query(Criteria.where("clinicaId").is(pro.getId())), DiariaDentista.class), "nada gravado");
    }

    // ───────────── fechamento, pagamento e cancelamento ─────────────

    @Test
    void misto_DiariaMaisPercentual_NoMesmoFechamentoENaMesmaConta() throws Exception {
        diaria(ana, "MISTO", "30", "250");
        conta(ana, 30.0, "1000", LocalDate.of(2026, 11, 10));
        String diariaId = criada(lancar(financeiro, ana, "2026-11-10", null)).get("id").asString();

        JsonNode l = linha(json(get("/api/relatorios/comissoes?" + NOV, dono)).get("dentistas"), ana);
        assertEquals("MISTO", l.get("modeloRemuneracao").asString());
        reais("300", l.get("aFechar"));
        reais("250", l.get("diarias"));
        reais("250", l.get("diariasAFechar"));
        assertEquals(1, l.get("quantidadeDiariasAFechar").asInt());
        reais("550", l.get("totalAFechar"));
        reais("1000", l.get("valorBase"));
        JsonNode itens = json(get("/api/relatorios/comissoes?" + NOV + "&dentistaId=" + ana.getId(), dono)).get("itens");
        JsonNode itemDiaria = null;
        for (JsonNode i : itens) {
            if ("DIARIA".equals(i.get("tipo").asString())) {
                itemDiaria = i;
            }
        }
        assertNotNull(itemDiaria);
        assertEquals(diariaId, itemDiaria.get("diariaId").asString());
        assertTrue(itemDiaria.get("valorBase").isNull() && itemDiaria.get("baseCalculo").isNull());
        reais("250", itemDiaria.get("valorComissao"));

        JsonNode f = fecharNovembro(ana);
        reais("300", f.get("valorComissaoBruta"));
        reais("250", f.get("valorDiarias"));
        assertEquals(1, f.get("quantidadeDiarias").asInt());
        assertEquals(2, f.get("quantidadeItens").asInt());
        reais("550", f.get("valorFinal"));
        reais("1000", f.get("valorBase"));

        JsonNode depois = linha(json(get("/api/relatorios/comissoes?" + NOV, dono)).get("dentistas"), ana);
        reais("250", depois.get("diariasJaFechadas"));
        reais("0", depois.get("diariasAFechar"));
        reais("0", depois.get("totalAFechar"));
        assertEquals("FECHADA", json(get(DIARIAS + "?" + NOV, dono)).get("diarias").get(0).get("situacao").asString());
        String fechada = "Diária incluída em fechamento. Para alterá-la, cancele o fechamento.";
        erro(chamar(HttpMethod.PUT, DIARIAS + "/" + diariaId, dono, "{\"tipo\":\"MEIA\"}"), 409, fechada);
        erro(chamar(HttpMethod.DELETE, DIARIAS + "/" + diariaId, dono, null), 409, fechada);

        JsonNode pago = json(chamar(HttpMethod.POST, "/api/relatorios/comissoes/fechamentos/" + f.get("id").asString() + "/pagar", dono,
                "{\"dataPagamento\":\"2026-12-01\"}"));
        ContaPagar cp = mongoTemplate.findById(pago.get("contaPagarId").asString(), ContaPagar.class);
        assertEquals(550.0, cp.getValor());
        assertEquals(CategoriaContaPagarEnum.COMISSAO, cp.getCategoria());
        assertEquals("Comissões de Ana Lima: 01/11/2026 a 30/11/2026", cp.getDescricao());
        assertEquals("PAGA", json(get(DIARIAS + "?" + NOV, dono)).get("diarias").get(0).get("situacao").asString());
        assertEquals(fechada, json(chamar(HttpMethod.DELETE, DIARIAS + "/" + diariaId, dono, null)).get("mensagem").asString());
    }

    @Test
    void soDiarias_FechaCancelaELiberaDeNovo() throws Exception {
        diaria(ana, "DIARIA", "null", "300");
        conta(ana, 40.0, "1000", LocalDate.of(2026, 11, 10));
        String id = criada(lancar(financeiro, ana, "2026-11-10", null)).get("id").asString();
        JsonNode l = linha(json(get("/api/relatorios/comissoes?" + NOV, dono)).get("dentistas"), ana);
        reais("0", l.get("comissaoGerada"));
        assertEquals(0, l.get("semPercentual").asInt(), "em DIARIA o percentual não é aviso");
        reais("300", l.get("totalAFechar"));

        JsonNode f = fecharNovembro(ana);
        reais("0", f.get("valorComissaoBruta"));
        reais("300", f.get("valorFinal"));
        assertEquals(1, f.get("quantidadeItens").asInt(), "o recebimento com retrato de 40% não entra");
        assertEquals(200, chamar(HttpMethod.POST, "/api/relatorios/comissoes/fechamentos/" + f.get("id").asString() + "/cancelar",
                dono, null).getStatus());
        assertEquals("ABERTA", json(get(DIARIAS + "?" + NOV, dono)).get("diarias").get(0).get("situacao").asString());
        assertEquals(204, chamar(HttpMethod.DELETE, DIARIAS + "/" + id, financeiro, null).getStatus());
        erro(chamar(HttpMethod.POST, "/api/relatorios/comissoes/fechamentos", dono,
                "{\"dentistaId\":\"" + ana.getId() + "\",\"de\":\"2026-11-01\",\"ate\":\"2026-11-30\"}"), 400,
                "Não há comissão a fechar para este dentista no período.");

        diaria(bruno, "NENHUM", "null", "null");
        conta(bruno, 40.0, "500", LocalDate.of(2026, 11, 10));
        JsonNode b = linha(json(get("/api/relatorios/comissoes?" + NOV, dono)).get("dentistas"), bruno);
        reais("0", b.get("comissaoGerada"));
        assertEquals(0, b.get("semPercentual").asInt());
    }

    @Test
    void diariaAlteradaOuExcluidaPorFora_ViraAjusteNoProximoFechamento() throws Exception {
        diaria(ana, "DIARIA", "null", "300");
        String alterada = criada(lancar(financeiro, ana, "2026-11-10", null)).get("id").asString();
        String excluida = criada(lancar(financeiro, ana, "2026-11-11", null)).get("id").asString();
        String fechamentoId = fecharNovembro(ana).get("id").asString();
        // corrida: a edição e a exclusão passaram pela checagem antes de o fechamento ser gravado
        mongoTemplate.updateFirst(Query.query(Criteria.where("id").is(alterada)), new Update().set("valor", 15000L), DiariaDentista.class);
        mongoTemplate.remove(Query.query(Criteria.where("id").is(excluida)), DiariaDentista.class);
        criada(lancar(financeiro, ana, "2026-12-01", null));
        criada(lancar(financeiro, ana, "2026-12-02", null));

        MockHttpServletResponse r = chamar(HttpMethod.POST, "/api/relatorios/comissoes/fechamentos", dono,
                "{\"dentistaId\":\"" + ana.getId() + "\",\"de\":\"2026-12-01\",\"ate\":\"2026-12-02\"}");
        assertEquals(201, r.getStatus(), r.getContentAsString());
        JsonNode f = json(r);
        reais("600", f.get("valorDiarias"));
        reais("-450", f.get("valorAjustes"));
        reais("150", f.get("valorFinal"));
        List<AjusteComissao> ajustes = mongoTemplate.find(Query.query(Criteria.where("clinicaId").is(pro.getId())), AjusteComissao.class);
        assertEquals(2, ajustes.size());
        for (AjusteComissao a : ajustes) {
            assertEquals(com.example.demo.enums.TipoItemComissaoEnum.DIARIA, a.getTipo());
            assertEquals(fechamentoId, a.getFechamentoOrigemId());
            if (alterada.equals(a.getDiariaId())) {
                assertEquals(-15000L, a.getValor());
                assertEquals(com.example.demo.enums.MotivoAjusteComissaoEnum.VALOR_ALTERADO, a.getMotivo());
            } else {
                assertEquals(excluida, a.getDiariaId());
                assertEquals(-30000L, a.getValor());
                assertEquals(com.example.demo.enums.MotivoAjusteComissaoEnum.EXCLUIDO, a.getMotivo());
            }
        }
    }

    // ───────────── compatibilidade, faturamento e acesso ─────────────

    @Test
    void fechamentoAntigo_CamposNovosVemZero() throws Exception {
        Document antigo = new Document("clinicaId", pro.getId()).append("dentistaId", ana.getId()).append("dentistaNome", "Ana Lima")
                .append("status", "FECHADO").append("valorBase", 10000L).append("valorComissaoBruta", 4000L).append("valorAjustes", 0L)
                .append("valorFinal", 4000L).append("quantidadeItens", 1).append("itens", List.of(new Document("chave", "l:x")
                        .append("tipo", "RECEBIMENTO_LEGADO").append("valorBase", 10000L).append("valorComissao", 4000L)));
        mongoTemplate.getCollection("fechamentos_comissao").insertOne(antigo);
        JsonNode f = json(get("/api/relatorios/comissoes/fechamentos/" + antigo.getObjectId("_id").toHexString(), dono));
        reais("0", f.get("valorDiarias"));
        assertEquals(0, f.get("quantidadeDiarias").asInt());
        reais("40", f.get("valorFinal"));
        assertTrue(f.get("itens").get(0).get("diariaId").isNull());
    }

    @Test
    void faturamentoPorDentista_SomaDiariasNaRemuneracao() throws Exception {
        diaria(ana, "MISTO", "30", "250");
        diaria(bruno, "DIARIA", "null", "200");
        conta(ana, 30.0, "1000", LocalDate.of(2026, 11, 10));
        criada(lancar(dono, ana, "2026-11-10", null));
        criada(lancar(dono, bruno, "2026-11-10", "\"tipo\":\"MEIA\""));
        JsonNode r = json(get("/api/relatorios/dentistas/faturamento?" + NOV, dono));
        JsonNode a = linha(r.get("dentistas"), ana);
        reais("300", a.get("comissao"));
        reais("250", a.get("diarias"));
        reais("550", a.get("remuneracaoTotal"));
        reais("450", a.get("margemAposComissao"));
        JsonNode b = linha(r.get("dentistas"), bruno);
        assertNotNull(b, "dentista só com diárias aparece");
        reais("100", b.get("diarias"));
        reais("-100", b.get("margemAposComissao"));
        reais("350", r.get("totais").get("diarias"));
        reais("650", r.get("totais").get("remuneracaoTotal"));
        reais("350", r.get("totais").get("margemAposComissao"));
    }

    @Test
    void isolamentoPermissoesEPlano() throws Exception {
        diaria(ana, "DIARIA", "null", "300");
        String id = criada(lancar(dono, ana, "2026-11-10", null)).get("id").asString();
        Clinica outra = clinica();
        ativa(outra, PlanoEnum.PRO, CicloAssinaturaEnum.MENSAL, "sub_" + outra.getId(), HOJE.plusDays(10));
        User intruso = usuario(outra, RoleEnum.PROPRIETARIO);
        assertEquals(0, json(get(DIARIAS + "?" + NOV, intruso)).get("quantidade").asInt());
        erro(chamar(HttpMethod.PUT, DIARIAS + "/" + id, intruso, "{}"), 404, "Diária não encontrada.");
        erro(chamar(HttpMethod.DELETE, DIARIAS + "/" + id, intruso, null), 404, "Diária não encontrada.");
        erro(get(DIARIAS + "?dentistaId=" + ana.getId(), intruso), 404, "Dentista não encontrado.");
        assertTrue(mongoTemplate.exists(Query.query(Criteria.where("id").is(id)), DiariaDentista.class));

        User semFinanceiro = com(pro, RoleEnum.RECEPCIONISTA, PermissaoEnum.AGENDAMENTOS);
        for (MockHttpServletResponse r : List.of(get(DIARIAS, semFinanceiro), get(DIARIAS + "/sugestoes", semFinanceiro),
                lancar(semFinanceiro, ana, "2026-11-11", null), chamar(HttpMethod.DELETE, DIARIAS + "/" + id, semFinanceiro, null))) {
            assertEquals(403, r.getStatus());
        }
        Clinica start = clinica();
        ativa(start, PlanoEnum.START, CicloAssinaturaEnum.MENSAL, "sub_" + start.getId(), HOJE.plusDays(10));
        erro(get(DIARIAS, usuario(start, RoleEnum.PROPRIETARIO)), 403,
                "Os relatórios avançados fazem parte do plano Pro. Mude de plano para usar este recurso.");
    }

    @Test
    void cadastroDoDentista_NaoMostraNemApagaORepasse() throws Exception {
        diaria(ana, "MISTO", "30", "250");
        String corpo = get("/api/dentistas/" + ana.getId(), dono).getContentAsString();
        assertFalse(corpo.contains("valorDiaria") || corpo.contains("modeloRemuneracao"), corpo);

        MockHttpServletResponse editado = chamar(HttpMethod.PUT, "/api/dentistas/" + ana.getId(), dono,
                "{\"nomeCompleto\":\"Ana Lima Souza\",\"cro\":\"CRO-SP 12345\",\"sexo\":\"FEMININO\","
                        + "\"modeloRemuneracao\":\"NENHUM\",\"valorDiaria\":1,\"percentualComissaoPadrao\":99}");
        assertEquals(200, editado.getStatus(), editado.getContentAsString());
        assertFalse(editado.getContentAsString().contains("valorDiaria"));
        Dentista gravado = mongoTemplate.findById(ana.getId(), Dentista.class);
        assertEquals("Ana Lima Souza", gravado.getNomeCompleto());
        assertEquals(com.example.demo.enums.ModeloRemuneracaoEnum.MISTO, gravado.getModeloRemuneracao(), "o JSON não muda o modelo");
        assertEquals(25000L, gravado.getValorDiaria(), "nem a diária");
        assertEquals(30.0, gravado.getPercentualComissaoPadrao(), "nem o percentual");
    }

    @Test
    void comissoesOrdenadasPeloRepasseTotal_EModeloNoProcedimento() throws Exception {
        diaria(bruno, "DIARIA", "null", "500");
        conta(ana, 40.0, "1000", LocalDate.of(2026, 11, 10));
        criada(lancar(dono, bruno, "2026-11-10", null));
        JsonNode dentistas = json(get("/api/relatorios/comissoes?" + NOV, dono)).get("dentistas");
        assertEquals(bruno.getId(), dentistas.get(0).get("dentistaId").asString(), "R$ 500 de diária antes de R$ 400 de percentual");
        assertEquals(ana.getId(), dentistas.get(1).get("dentistaId").asString());

        com.example.demo.model.Procedimento p = new com.example.demo.model.Procedimento();
        p.setClinicaId(pro.getId());
        p.setPacienteId(maria.getId());
        p.setDentistaId(bruno.getId());
        p.setPercentualComissaoAplicado(40.0);
        p = mongoTemplate.save(p);
        JsonNode proc = json(get("/api/relatorios/comissoes/procedimentos/" + p.getId(), dono));
        assertEquals("DIARIA", proc.get("modeloRemuneracao").asString());
        p.setDentistaId(ana.getId());
        mongoTemplate.save(p);
        assertEquals("PERCENTUAL", json(get("/api/relatorios/comissoes/procedimentos/" + p.getId(), dono)).get("modeloRemuneracao").asString());
        p.setDentistaId(null);
        mongoTemplate.save(p);
        assertTrue(json(get("/api/relatorios/comissoes/procedimentos/" + p.getId(), dono)).get("modeloRemuneracao").isNull());
    }
}
