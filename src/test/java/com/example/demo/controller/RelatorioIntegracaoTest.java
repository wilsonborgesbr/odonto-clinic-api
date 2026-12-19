package com.example.demo.controller;

import com.example.demo.enums.CategoriaContaPagarEnum;
import com.example.demo.enums.CicloAssinaturaEnum;
import com.example.demo.enums.FormaPagamentoEnum;
import com.example.demo.enums.OrigemRecebimentoEnum;
import com.example.demo.enums.PermissaoEnum;
import com.example.demo.enums.PlanoEnum;
import com.example.demo.enums.RoleEnum;
import com.example.demo.enums.StatusAgendamentoEnum;
import com.example.demo.enums.StatusAssinaturaEnum;
import com.example.demo.enums.StatusFinanceiroEnum;
import com.example.demo.model.Agendamento;
import com.example.demo.model.Clinica;
import com.example.demo.model.ContaPagar;
import com.example.demo.model.ContaReceber;
import com.example.demo.model.Dentista;
import com.example.demo.model.Paciente;
import com.example.demo.model.Recebimento;
import com.example.demo.model.User;
import com.example.demo.service.RelatorioService;
import com.example.demo.util.FusoBrasil;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIf;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.util.ReflectionTestUtils;
import tools.jackson.databind.JsonNode;

import java.io.InputStream;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.EnumSet;
import java.util.List;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import java.util.Map;
import java.util.Set;
import java.util.TimeZone;
import java.util.TreeMap;
import java.util.TreeSet;

import static org.junit.jupiter.api.Assertions.*;

/**
 * As 5 rotas de docs/contrato-modulo-relatorios.md com o banco de verdade: regra do caixa igual à do lib/caixa.ts, totais
 * iguais entre relatórios, virada de mês com a JVM em UTC (a VPS) e em São Paulo, clínica, permissão e plano.
 * Hoje é 02/12/2026, ao meio-dia de São Paulo.
 */
@SpringBootTest(properties = {"spring.mongodb.uri=mongodb://localhost:27017/tmp_teste_relatorios",
        "asaas.webhook-token=" + AssinaturaTestBase.TOKEN_WEBHOOK})
@AutoConfigureMockMvc
@EnabledIf("com.example.demo.controller.AssinaturaTestBase#mongoLocalDisponivel")
class RelatorioIntegracaoTest extends AssinaturaTestBase {

    private static final String FORA = "Os relatórios avançados fazem parte do plano Pro. Mude de plano para usar este recurso.";
    private static final String SEM_PERMISSAO = "Sem permissão para acessar este recurso.";
    private static final LocalDate NOV_30 = LocalDate.of(2026, 11, 30);
    private static final LocalDate DEZ_01 = LocalDate.of(2026, 12, 1);

    @Autowired RelatorioService relatorioService;

    private final TimeZone fusoOriginal = TimeZone.getDefault();
    private Clinica pro;
    private User dono;
    private int sequencia;

    @BeforeEach
    void preparar() {
        ReflectionTestUtils.setField(relatorioService, "relogio",
                Clock.fixed(HOJE.atTime(12, 0).atZone(FusoBrasil.ZONA).toInstant(), FusoBrasil.ZONA));
        pro = clinica();
        ativa(pro, PlanoEnum.PRO, CicloAssinaturaEnum.MENSAL, "sub_" + pro.getId(), HOJE.plusDays(10));
        dono = usuario(pro, RoleEnum.PROPRIETARIO);
    }

    @AfterEach
    void restaurar() {
        ReflectionTestUtils.setField(relatorioService, "relogio", Clock.systemUTC());
        TimeZone.setDefault(fusoOriginal);
    }

    // ───────────── apoio ─────────────

    private Recebimento rec(String valor, String liquido, LocalDate dia, FormaPagamentoEnum forma, OrigemRecebimentoEnum origem) {
        return Recebimento.builder().id("r" + (++sequencia)).valor(Double.valueOf(valor))
                .valorLiquido(liquido == null ? null : Double.valueOf(liquido)).data(dia).forma(forma).origem(origem).build();
    }

    private ContaReceber receber(Clinica c, String paciente, double total, StatusFinanceiroEnum status, LocalDate vencimento,
                                 Recebimento... recebimentos) {
        double pago = Arrays.stream(recebimentos).filter(r -> r.getEstornadoEm() == null).mapToDouble(Recebimento::getValor).sum();
        return mongoTemplate.save(ContaReceber.builder().clinicaId(c.getId()).pacienteId(paciente).descricao("Procedimento Canal")
                .valorTotal(total).valorPago(pago).formaPagamento(FormaPagamentoEnum.PIX).status(status).dataVencimento(vencimento)
                .recebimentos(recebimentos.length == 0 ? null : new ArrayList<>(List.of(recebimentos))).build());
    }

    private ContaReceber aberta(Clinica c, String paciente, double total, double pago, LocalDate vencimento) {
        return mongoTemplate.save(ContaReceber.builder().clinicaId(c.getId()).pacienteId(paciente).descricao("Procedimento Canal")
                .valorTotal(total).valorPago(pago).formaPagamento(FormaPagamentoEnum.PIX).status(StatusFinanceiroEnum.PENDENTE)
                .dataVencimento(vencimento).parcelaAtual(2).numeroParcelas(5).build());
    }

    private ContaPagar pagar(Clinica c, CategoriaContaPagarEnum categoria, double valor, StatusFinanceiroEnum status,
                             LocalDate vencimento, LocalDate pagoEm) {
        return mongoTemplate.save(ContaPagar.builder().clinicaId(c.getId()).descricao("d").categoria(categoria).valor(valor)
                .status(status).dataVencimento(vencimento).dataPagamento(pagoEm).build());
    }

    private Dentista dentista(Clinica c, String nome, boolean ativo) {
        Dentista d = new Dentista();
        d.setClinicaId(c.getId());
        d.setNomeCompleto(nome);
        d.setCro("CRO-" + (++sequencia));
        d.setCpf("000000000" + sequencia);
        d.setAtivo(ativo);
        return mongoTemplate.save(d);
    }

    private void agenda(Clinica c, Dentista d, String paciente, LocalDateTime inicio, StatusAgendamentoEnum status) {
        Agendamento a = new Agendamento();
        a.setClinicaId(c.getId());
        a.setDentistaId(d.getId());
        a.setPacienteId(paciente);
        a.setDataHoraInicio(inicio);
        a.setDataHoraFim(inicio.plusMinutes(30));
        a.setStatus(status);
        mongoTemplate.save(a);
    }

    private Paciente paciente(Clinica c, String nome) {
        return mongoTemplate.save(Paciente.builder().clinicaId(c.getId()).nomeCompleto(nome).cpf("1234567890" + (++sequencia)).ativo(true).build());
    }

    private JsonNode ok(String url, User ator) throws Exception {
        MockHttpServletResponse r = get(url, ator);
        assertEquals(200, r.getStatus(), url + " -> " + r.getContentAsString());
        return json(r);
    }

    private void campo(MockHttpServletResponse r, String campo, String mensagem) throws Exception {
        assertEquals(400, r.getStatus(), r.getContentAsString());
        assertEquals(mensagem, json(r).get("mensagem").get(campo).asString(), r.getContentAsString());
    }

    private void foraDoPlano(MockHttpServletResponse r) throws Exception {
        assertEquals(403, r.getStatus(), r.getContentAsString());
        assertEquals("FORA_DO_PLANO", json(r).get("codigo").asString());
        assertEquals(FORA, json(r).get("mensagem").asString());
    }

    private static void valor(String esperado, JsonNode no) {
        assertNotNull(no);
        assertFalse(no.isNull(), "esperado " + esperado + ", veio null");
        assertEquals(0, new BigDecimal(esperado).compareTo(no.decimalValue()), "esperado " + esperado + ", veio " + no);
    }

    private static void nulo(JsonNode no) {
        assertTrue(no != null && no.isNull(), "esperado null, veio " + no);
    }

    private static Set<String> nomesDeCampo(JsonNode no) {
        Set<String> nomes = new TreeSet<>();
        coletar(no, nomes);
        return nomes;
    }

    private static void coletar(JsonNode no, Set<String> nomes) {
        if (no.isObject()) {
            no.properties().forEach(e -> {
                nomes.add(e.getKey());
                coletar(e.getValue(), nomes);
            });
        } else if (no.isArray()) {
            no.forEach(x -> coletar(x, nomes));
        }
    }

    private static Map<String, BigDecimal> porChave(JsonNode serie, String campo) {
        Map<String, BigDecimal> mapa = new TreeMap<>();
        serie.forEach(p -> {
            if (p.get(campo).decimalValue().signum() != 0) {
                mapa.put(p.get("chave").asString(), p.get(campo).decimalValue().setScale(2));
            }
        });
        return mapa;
    }

    // ───────────── regra do caixa: igual ao lib/caixa.ts e igual entre os relatórios ─────────────

    @ParameterizedTest
    @ValueSource(strings = {"UTC", "America/Sao_Paulo"})
    void caixaTs_EOsTresRelatoriosFinanceiros_BatemAoCentavo(String fuso) throws Exception {
        TimeZone.setDefault(TimeZone.getTimeZone(fuso));
        JsonNode massa;
        try (InputStream in = getClass().getResourceAsStream("/caixa/paridade.json")) {
            massa = JSON.readTree(in);
        }
        massa.get("contas").forEach(c -> mongoTemplate.save(daMassa(c, pro.getId())));
        Clinica outra = clinica();
        receber(outra, "p1", 9000, StatusFinanceiroEnum.PAGO, DEZ_01, rec("9000", "9000", DEZ_01, FormaPagamentoEnum.PIX, OrigemRecebimentoEnum.MANUAL));
        pagar(pro, CategoriaContaPagarEnum.ALUGUEL, 1234.56, StatusFinanceiroEnum.PAGO, DEZ_01, DEZ_01);
        pagar(pro, CategoriaContaPagarEnum.SALARIO, 0.1 + 0.2, StatusFinanceiroEnum.PAGO, DEZ_01, LocalDate.of(2025, 1, 1));
        pagar(pro, CategoriaContaPagarEnum.LUZ, 999, StatusFinanceiroEnum.PENDENTE, DEZ_01, null);

        Map<String, BigDecimal> esperado = new TreeMap<>();
        massa.get("centavosPorMes").properties().forEach(e -> esperado.put(e.getKey(), BigDecimal.valueOf(e.getValue().asLong(), 2)));
        BigDecimal total = esperado.values().stream().reduce(BigDecimal.ZERO, BigDecimal::add);
        String periodo = "?de=2025-01-01&ate=2027-12-31";

        JsonNode faturamento = ok("/api/relatorios/faturamento" + periodo, dono);
        JsonNode fluxo = ok("/api/relatorios/fluxo-caixa" + periodo, dono);
        JsonNode dre = ok("/api/relatorios/dre" + periodo, dono);
        assertEquals(36, faturamento.get("serie").size());
        assertEquals(esperado, porChave(faturamento.get("serie"), "receitaLiquida"), "faturamento = caixa.ts, mês a mês");
        assertEquals(esperado, porChave(fluxo.get("serie"), "entradas"), "fluxo = caixa.ts");
        assertEquals(esperado, porChave(dre.get("meses"), "receitaLiquida"), "DRE = caixa.ts");
        faturamento.get("serie").forEach(p -> assertEquals(0, p.get("receitaBruta").decimalValue().subtract(p.get("taxas").decimalValue())
                .compareTo(p.get("receitaLiquida").decimalValue()), "bruto - taxas = líquido em " + p));

        valor(total.toPlainString(), faturamento.get("totais").get("receitaLiquida"));
        valor(total.toPlainString(), fluxo.get("totais").get("entradas"));
        valor(total.toPlainString(), dre.get("atual").get("receitaLiquida"));
        valor(faturamento.get("totais").get("receitaBruta").asString(), dre.get("atual").get("receitaBruta"));
        valor(faturamento.get("totais").get("taxas").asString(), dre.get("atual").get("taxasRecebimento"));
        valor("1234.86", dre.get("atual").get("totalDespesas"));
        valor("1234.86", fluxo.get("totais").get("saidas"));
        valor(fluxo.get("totais").get("resultado").asString(), dre.get("atual").get("resultado"));

        JsonNode diario = ok("/api/relatorios/faturamento?de=2026-01-01&ate=2026-12-31&granularidade=DIA", dono);
        assertEquals(365, diario.get("serie").size());
        Map<String, BigDecimal> somadoPorMes = new TreeMap<>();
        porChave(diario.get("serie"), "receitaLiquida").forEach((dia, v) -> somadoPorMes.merge(dia.substring(0, 7), v, BigDecimal::add));
        Map<String, BigDecimal> de2026 = new TreeMap<>(esperado);
        de2026.keySet().removeIf(mes -> !mes.startsWith("2026"));
        assertEquals(de2026, somadoPorMes, "os dias somam o mês");
    }

    private static ContaReceber daMassa(JsonNode c, String clinicaId) {
        List<Recebimento> historico = null;
        if (!c.get("recebimentos").isNull()) {
            historico = new ArrayList<>();
            for (JsonNode r : c.get("recebimentos")) {
                historico.add(Recebimento.builder().valor(numero(r, "valor")).valorLiquido(numero(r, "valorLiquido"))
                        .valorDevolvido(numero(r, "valorDevolvido")).data(dia(r, "data"))
                        .estornadoEm(r.hasNonNull("estornadoEm") ? LocalDateTime.parse(r.get("estornadoEm").asString()) : null).build());
            }
        }
        return ContaReceber.builder().clinicaId(clinicaId).pacienteId(c.get("pacienteId").asString()).descricao("c")
                .status(StatusFinanceiroEnum.valueOf(c.get("status").asString())).valorTotal(numero(c, "valorTotal"))
                .valorPago(numero(c, "valorPago")).dataPagamento(dia(c, "dataPagamento")).dataVencimento(LocalDate.of(2030, 1, 1))
                .recebimentos(historico).build();
    }

    private static Double numero(JsonNode no, String campo) {
        return no.hasNonNull(campo) ? no.get(campo).asDouble() : null;
    }

    private static LocalDate dia(JsonNode no, String campo) {
        return no.hasNonNull(campo) ? LocalDate.parse(no.get(campo).asString()) : null;
    }

    // ───────────── virada de mês ─────────────

    @ParameterizedTest
    @ValueSource(strings = {"UTC", "America/Sao_Paulo"})
    void viradaDeMes_CadaCoisaNoSeuMes(String fuso) throws Exception {
        TimeZone.setDefault(TimeZone.getTimeZone(fuso));
        receber(pro, "p1", 100, StatusFinanceiroEnum.PAGO, NOV_30, rec("100", "100", NOV_30, FormaPagamentoEnum.PIX, OrigemRecebimentoEnum.MANUAL));
        receber(pro, "p2", 200, StatusFinanceiroEnum.PAGO, DEZ_01, rec("200", "200", DEZ_01, FormaPagamentoEnum.PIX, OrigemRecebimentoEnum.MANUAL));
        Recebimento estornado = rec("50", "50", NOV_30, FormaPagamentoEnum.PIX, OrigemRecebimentoEnum.ASAAS);
        // Estornado à 00h30 de 01/12 em São Paulo: um instante real, gravado no fuso da JVM
        estornado.setEstornadoEm(LocalDateTime.ofInstant(DEZ_01.atTime(0, 30).atZone(FusoBrasil.ZONA).toInstant(), ZoneId.systemDefault()));
        receber(pro, "p3", 50, StatusFinanceiroEnum.PENDENTE, LocalDate.of(2027, 6, 1), estornado);
        Recebimento estornadoNaNoite = rec("60", "60", NOV_30, FormaPagamentoEnum.PIX, OrigemRecebimentoEnum.ASAAS);
        // 23h30 de 30/11 em São Paulo já é 01/12 em UTC: continua sendo novembro
        estornadoNaNoite.setEstornadoEm(LocalDateTime.ofInstant(NOV_30.atTime(23, 30).atZone(FusoBrasil.ZONA).toInstant(), ZoneId.systemDefault()));
        receber(pro, "p3", 60, StatusFinanceiroEnum.PENDENTE, LocalDate.of(2027, 6, 1), estornadoNaNoite);
        pagar(pro, CategoriaContaPagarEnum.LUZ, 10, StatusFinanceiroEnum.PAGO, NOV_30, NOV_30);
        pagar(pro, CategoriaContaPagarEnum.AGUA, 20, StatusFinanceiroEnum.PAGO, DEZ_01, DEZ_01);
        pagar(pro, CategoriaContaPagarEnum.OUTRO, 5, StatusFinanceiroEnum.PENDENTE, NOV_30, null);
        pagar(pro, CategoriaContaPagarEnum.OUTRO, 7, StatusFinanceiroEnum.PENDENTE, DEZ_01, null);
        aberta(pro, "p4", 30, 0, NOV_30);
        aberta(pro, "p4", 40, 0, DEZ_01);
        Dentista d = dentista(pro, "Ana", true);
        agenda(pro, d, "p1", NOV_30.atTime(23, 30), StatusAgendamentoEnum.REALIZADO);
        agenda(pro, d, "p2", DEZ_01.atTime(0, 0), StatusAgendamentoEnum.REALIZADO);

        JsonNode fat = ok("/api/relatorios/faturamento?de=2026-11-01&ate=2026-12-31", dono);
        valor("100", fat.get("serie").get(0).get("receitaLiquida"));
        valor("200", fat.get("serie").get(1).get("receitaLiquida"));
        assertEquals(1, ok("/api/relatorios/faturamento?de=2026-12-01&ate=2026-12-31", dono).get("estornos").get("totais").asLong());
        JsonNode estornosNov = ok("/api/relatorios/faturamento?de=2026-11-01&ate=2026-11-30", dono).get("estornos");
        assertEquals(1, estornosNov.get("totais").asLong());
        valor("60", estornosNov.get("valorTotais"));

        JsonNode fluxo = ok("/api/relatorios/fluxo-caixa?de=2026-11-01&ate=2026-12-31", dono).get("serie");
        valor("10", fluxo.get(0).get("saidas"));
        valor("20", fluxo.get(1).get("saidas"));
        valor("30", fluxo.get(0).get("previstoReceber"));
        valor("40", fluxo.get(1).get("previstoReceber"));
        valor("5", fluxo.get(0).get("previstoPagar"));
        valor("7", fluxo.get(1).get("previstoPagar"));

        JsonNode dre = ok("/api/relatorios/dre?de=2026-12-01&ate=2026-12-31", dono).get("atual");
        valor("200", dre.get("receitaLiquida"));
        valor("20", dre.get("totalDespesas"));

        JsonNode diario = ok("/api/relatorios/faturamento?de=2026-11-30&ate=2026-12-01&granularidade=DIA", dono).get("serie");
        assertEquals("2026-11-30", diario.get(0).get("chave").asString());
        valor("100", diario.get(0).get("receitaLiquida"));
        valor("200", diario.get(1).get("receitaLiquida"));

        assertEquals(1, ok("/api/relatorios/produtividade/dentistas?de=2026-12-01&ate=2026-12-31", dono)
                .get("totais").get("realizadas").asLong(), "23h30 de 30/11 fica em novembro");
        assertEquals(1, ok("/api/relatorios/produtividade/dentistas?de=2026-11-30&ate=2026-11-30", dono)
                .get("totais").get("realizadas").asLong());
    }

    // ───────────── clínica ─────────────

    @Test
    void outraClinica_NuncaAparece_EDentistaDelaDa404() throws Exception {
        Clinica outra = clinica();
        ativa(outra, PlanoEnum.PRO, CicloAssinaturaEnum.MENSAL, "sub_" + outra.getId(), HOJE.plusDays(10));
        Dentista alheio = dentista(outra, "Beto", true);
        Paciente pacienteAlheio = paciente(outra, "Paciente de Outra Clínica");
        agenda(outra, alheio, pacienteAlheio.getId(), DEZ_01.atTime(9, 0), StatusAgendamentoEnum.REALIZADO);
        receber(outra, pacienteAlheio.getId(), 500, StatusFinanceiroEnum.PAGO, DEZ_01,
                rec("500", "490", DEZ_01, FormaPagamentoEnum.PIX, OrigemRecebimentoEnum.ASAAS));
        aberta(outra, pacienteAlheio.getId(), 300, 0, HOJE.minusDays(10));
        pagar(outra, CategoriaContaPagarEnum.SALARIO, 700, StatusFinanceiroEnum.PAGO, DEZ_01, DEZ_01);
        // Conta da clínica apontando para o paciente da outra: o nome não vaza
        aberta(pro, pacienteAlheio.getId(), 80, 0, HOJE.minusDays(3));

        valor("0", ok("/api/relatorios/faturamento", dono).get("totais").get("receitaLiquida"));
        valor("0", ok("/api/relatorios/dre", dono).get("atual").get("totalDespesas"));
        valor("0", ok("/api/relatorios/fluxo-caixa", dono).get("totais").get("entradas"));
        JsonNode inad = ok("/api/relatorios/inadimplencia", dono);
        valor("80", inad.get("totais").get("valorEmAtraso"));
        nulo(inad.get("titulos").get("itens").get(0).get("pacienteNome"));
        JsonNode prod = ok("/api/relatorios/produtividade/dentistas", dono);
        assertEquals(0, prod.get("totais").get("agendamentos").asLong());
        assertEquals(0, prod.get("dentistas").size());

        erro(get("/api/relatorios/produtividade/dentistas?dentistaId=" + alheio.getId(), dono), 404, "Dentista não encontrado.");
        erro(get("/api/relatorios/produtividade/dentistas?dentistaId=665f00000000000000000000", dono), 404, "Dentista não encontrado.");
        User donoOutra = usuario(outra, RoleEnum.PROPRIETARIO);
        assertEquals(1, ok("/api/relatorios/produtividade/dentistas?dentistaId=" + alheio.getId(), donoOutra)
                .get("totais").get("realizadas").asLong());
    }

    // ───────────── permissão ─────────────

    private User com(Clinica c, RoleEnum role, PermissaoEnum... permissoes) {
        User u = usuario(c, role);
        u.setPermissoes(EnumSet.copyOf(Arrays.asList(permissoes)));
        return userRepository.save(u);
    }

    @Test
    void permissao_AgendaVeSoProdutividade_SemNenhumValorEmDinheiro() throws Exception {
        List<String> financeiros = List.of("/api/relatorios/faturamento", "/api/relatorios/fluxo-caixa", "/api/relatorios/dre",
                "/api/relatorios/inadimplencia");
        String produtividade = "/api/relatorios/produtividade/dentistas?comparar=ANTERIOR";
        Dentista d = dentista(pro, "Ana", true);
        agenda(pro, d, "p1", DEZ_01.atTime(9, 0), StatusAgendamentoEnum.REALIZADO);
        receber(pro, "p1", 300, StatusFinanceiroEnum.PAGO, DEZ_01, rec("300", "300", DEZ_01, FormaPagamentoEnum.PIX, OrigemRecebimentoEnum.MANUAL));

        User agenda = com(pro, RoleEnum.DENTISTA, PermissaoEnum.AGENDAMENTOS, PermissaoEnum.PACIENTES);
        for (String rota : financeiros) {
            erro(get(rota, agenda), 403, SEM_PERMISSAO);
        }
        JsonNode prod = ok(produtividade, agenda);
        assertEquals(1, prod.get("totais").get("realizadas").asLong());
        for (String nome : nomesDeCampo(prod)) {
            String n = nome.toLowerCase();
            assertFalse(n.contains("receita") || n.contains("valor") || n.contains("ticket") || n.contains("saldo")
                    || n.contains("taxa") || n.contains("fatura") || n.contains("cpf"), "campo com dinheiro ou dado pessoal: " + nome);
        }

        User financeiro = com(pro, RoleEnum.FINANCEIRO, PermissaoEnum.AUDITORIA_FINANCEIRA);
        erro(get(produtividade, financeiro), 403, SEM_PERMISSAO);
        for (String rota : financeiros) {
            ok(rota, financeiro);
        }

        User nenhuma = com(pro, RoleEnum.RECEPCIONISTA, PermissaoEnum.DASHBOARD);
        for (String rota : List.of(produtividade, financeiros.get(0), financeiros.get(3), "/api/relatorios/rota-nova")) {
            erro(get(rota, nenhuma), 403, SEM_PERMISSAO);
        }
    }

    // ───────────── plano ─────────────

    @Test
    void start_FaturamentoEInadimplenciaResumidos_ORestoForaDoPlano() throws Exception {
        Clinica start = clinica();
        ativa(start, PlanoEnum.START, CicloAssinaturaEnum.MENSAL, "sub_" + start.getId(), HOJE.plusDays(10));
        User donoStart = usuario(start, RoleEnum.PROPRIETARIO);
        receber(start, "p1", 200, StatusFinanceiroEnum.PAGO, DEZ_01, rec("200", "195", DEZ_01, FormaPagamentoEnum.PIX, OrigemRecebimentoEnum.ASAAS));
        aberta(start, "p2", 90, 0, HOJE.minusDays(40));

        for (String rota : List.of("/api/relatorios/dre", "/api/relatorios/fluxo-caixa", "/api/relatorios/produtividade/dentistas")) {
            foraDoPlano(get(rota, donoStart));
        }
        JsonNode fat = ok("/api/relatorios/faturamento", donoStart);
        assertEquals("RESUMIDO", fat.get("modo").asString());
        valor("195", fat.get("totais").get("receitaLiquida"));
        nulo(fat.get("totais").get("receitaBruta"));
        nulo(fat.get("totais").get("taxas"));
        nulo(fat.get("serie").get(0).get("receitaBruta"));
        nulo(fat.get("serie").get(0).get("taxas"));
        nulo(fat.get("porForma"));
        nulo(fat.get("porOrigem"));
        nulo(fat.get("estornos"));
        JsonNode comparado = ok("/api/relatorios/faturamento?comparar=ANTERIOR&granularidade=MES", donoStart);
        nulo(comparado.get("anterior").get("receitaBruta"));
        nulo(comparado.get("variacao").get("receitaBruta"));
        for (String parametro : List.of("comparar=CUSTOM&compDe=2026-10-01&compAte=2026-10-31", "granularidade=DIA",
                "formaPagamento=PIX", "origem=ASAAS", "comparar=custom")) {
            foraDoPlano(get("/api/relatorios/faturamento?" + parametro, donoStart));
        }

        JsonNode inad = ok("/api/relatorios/inadimplencia?faixa=TODAS&ate=2026-11-30", donoStart);
        assertEquals("RESUMIDO", inad.get("modo").asString());
        valor("90", inad.get("totais").get("valorEmAtraso"));
        nulo(inad.get("taxa"));
        nulo(inad.get("faixas"));
        nulo(inad.get("titulos").get("itens").get(0).get("faixa"));
        foraDoPlano(get("/api/relatorios/inadimplencia?faixa=31_60", donoStart));

        Clinica trial = clinica();
        assinatura(trial, b -> b.status(StatusAssinaturaEnum.TRIAL).trialInicio(HOJE).trialFim(HOJE.plusDays(7)));
        User donoTrial = usuario(trial, RoleEnum.PROPRIETARIO);
        for (User u : List.of(dono, donoTrial)) {
            assertEquals("COMPLETO", ok("/api/relatorios/faturamento?granularidade=DIA&formaPagamento=PIX", u).get("modo").asString());
            assertEquals("COMPLETO", ok("/api/relatorios/inadimplencia?faixa=MAIS_90", u).get("modo").asString());
            ok("/api/relatorios/dre", u);
        }
    }

    @Test
    void planosExpoemRelatoriosAvancados() throws Exception {
        JsonNode planos = ok("/api/assinatura/planos", dono);
        Map<String, Boolean> porPlano = new TreeMap<>();
        planos.forEach(p -> porPlano.put(p.get("plano").asString(), p.get("relatoriosAvancados").asBoolean()));
        assertEquals(Map.of("START", false, "PRO", true, "MASTER", true), porPlano);
    }

    // ───────────── DRE ─────────────

    @Test
    void dre_ContasDeCaixa_MargemECategorias() throws Exception {
        receber(pro, "p1", 1000, StatusFinanceiroEnum.PAGO, DEZ_01, rec("1000", "987.5", DEZ_01, FormaPagamentoEnum.CARTAO_CREDITO, OrigemRecebimentoEnum.ASAAS));
        receber(pro, "p2", 300, StatusFinanceiroEnum.PENDENTE, DEZ_01, rec("200", "200", HOJE, FormaPagamentoEnum.DINHEIRO, OrigemRecebimentoEnum.MANUAL));
        mongoTemplate.save(ContaReceber.builder().clinicaId(pro.getId()).pacienteId("p3").descricao("c").valorTotal(100.0).valorPago(100.0)
                .status(StatusFinanceiroEnum.PAGO).dataPagamento(DEZ_01).dataVencimento(DEZ_01).build());
        pagar(pro, CategoriaContaPagarEnum.MATERIAL_ODONTOLOGICO, 100, StatusFinanceiroEnum.PAGO, DEZ_01, DEZ_01);
        pagar(pro, CategoriaContaPagarEnum.SALARIO, 300, StatusFinanceiroEnum.PAGO, DEZ_01, HOJE);
        pagar(pro, CategoriaContaPagarEnum.ALUGUEL, 500, StatusFinanceiroEnum.PENDENTE, DEZ_01, null);
        pagar(pro, CategoriaContaPagarEnum.LUZ, 50, StatusFinanceiroEnum.PAGO, NOV_30, NOV_30);
        pagar(pro, CategoriaContaPagarEnum.IMPOSTO, 70, StatusFinanceiroEnum.CANCELADO, DEZ_01, DEZ_01);
        pagar(pro, null, 10, StatusFinanceiroEnum.PAGO, DEZ_01, DEZ_01);

        JsonNode dre = ok("/api/relatorios/dre?de=2026-12-01&ate=2026-12-31&comparar=ANTERIOR", dono);
        assertEquals("CAIXA", dre.get("regime").asString());
        assertEquals("2026-11-01", dre.get("periodoAnterior").get("de").asString());
        assertEquals("2026-11-30", dre.get("periodoAnterior").get("ate").asString());
        JsonNode atual = dre.get("atual");
        valor("1300", atual.get("receitaBruta"));
        valor("12.5", atual.get("taxasRecebimento"));
        valor("1287.5", atual.get("receitaLiquida"));
        valor("410", atual.get("totalDespesas"));
        valor("877.5", atual.get("resultado"));
        valor("68.16", atual.get("margem"));
        List<String> categorias = new ArrayList<>();
        atual.get("despesas").forEach(d -> categorias.add(d.get("categoria").asString()));
        assertEquals(List.of("MATERIAL_ODONTOLOGICO", "EQUIPAMENTO", "SALARIO", "COMISSAO", "ALUGUEL", "AGUA", "LUZ", "INTERNET", "MANUTENCAO",
                "IMPOSTO", "OUTRO"), categorias);
        valor("100", atual.get("despesas").get(0).get("valor"));
        valor("7.77", atual.get("despesas").get(0).get("percentualReceita"));
        valor("300", atual.get("despesas").get(2).get("valor"));
        valor("0", atual.get("despesas").get(3).get("valor"));
        valor("0", atual.get("despesas").get(4).get("valor"));
        valor("0", atual.get("despesas").get(9).get("valor"));
        valor("10", atual.get("despesas").get(10).get("valor"));

        JsonNode anterior = dre.get("anterior");
        valor("0", anterior.get("receitaLiquida"));
        valor("-50", anterior.get("resultado"));
        nulo(anterior.get("margem"));
        nulo(anterior.get("despesas").get(6).get("percentualReceita"));
        nulo(dre.get("variacao").get("receitaLiquida"));
        nulo(dre.get("variacao").get("resultado"));
        nulo(dre.get("variacao").get("margem"));
        valor("720", dre.get("variacao").get("totalDespesas"));

        JsonNode meses = ok("/api/relatorios/dre?de=2026-11-15&ate=2026-12-10", dono).get("meses");
        assertEquals(2, meses.size());
        assertEquals("2026-11-15", meses.get(0).get("inicio").asString());
        assertEquals("2026-12-10", meses.get(1).get("fim").asString());
        valor("-50", meses.get(0).get("resultado"));
        nulo(meses.get(0).get("margem"));
        valor("877.5", meses.get(1).get("resultado"));
    }

    // ───────────── faturamento ─────────────

    /** Baixa pelo contrato antigo (?valor=): forma nula, vale a forma prevista; nada muda quando a forma foi informada. */
    @Test
    void faturamento_FormaNula_UsaAFormaPrevista() throws Exception {
        Recebimento antigo = rec("100", "100", DEZ_01, null, OrigemRecebimentoEnum.MANUAL);
        antigo.setFormaPrevista(FormaPagamentoEnum.DINHEIRO);
        Recebimento informada = rec("50", "50", DEZ_01, FormaPagamentoEnum.PIX, OrigemRecebimentoEnum.MANUAL);
        informada.setFormaPrevista(FormaPagamentoEnum.BOLETO);
        Recebimento semNenhuma = rec("30", "30", DEZ_01, null, OrigemRecebimentoEnum.MANUAL);
        receber(pro, "p1", 180, StatusFinanceiroEnum.PAGO, DEZ_01, antigo, informada, semNenhuma);
        Recebimento estornado = rec("40", "40", DEZ_01, null, OrigemRecebimentoEnum.ASAAS);
        estornado.setFormaPrevista(FormaPagamentoEnum.DINHEIRO);
        estornado.setEstornadoEm(LocalDateTime.ofInstant(HOJE.atTime(9, 0).atZone(FusoBrasil.ZONA).toInstant(), ZoneId.systemDefault()));
        receber(pro, "p2", 40, StatusFinanceiroEnum.PENDENTE, DEZ_01, estornado);

        String periodo = "/api/relatorios/faturamento?de=2026-12-01&ate=2026-12-02";
        JsonNode f = ok(periodo, dono);
        Map<String, String> porForma = new TreeMap<>();
        f.get("porForma").forEach(p -> porForma.put(p.get("forma").isNull() ? "null" : p.get("forma").asString(),
                p.get("receitaLiquida").decimalValue().stripTrailingZeros().toPlainString() + "/" + p.get("recebimentos").asLong()));
        assertEquals(Map.of("DINHEIRO", "100/1", "PIX", "50/1", "null", "30/1"), porForma);
        valor("180", f.get("totais").get("receitaLiquida"));

        JsonNode dinheiro = ok(periodo + "&formaPagamento=DINHEIRO", dono);
        valor("100", dinheiro.get("totais").get("receitaLiquida"));
        assertEquals(1, dinheiro.get("estornos").get("totais").asLong(), "o estorno sem forma também segue a forma prevista");
        valor("40", dinheiro.get("estornos").get("valorTotais"));
        valor("0", ok(periodo + "&formaPagamento=BOLETO", dono).get("totais").get("receitaLiquida"));
        valor("50", ok(periodo + "&formaPagamento=PIX", dono).get("totais").get("receitaLiquida"));
        ContaReceber gravada = mongoTemplate.findOne(new Query(Criteria.where("clinicaId").is(pro.getId()).and("pacienteId").is("p1")),
                ContaReceber.class);
        assertNull(gravada.getRecebimentos().get(0).getForma(), "o relatório não regrava o recebimento");
    }

    @Test
    void faturamento_QuebraPorFormaEOrigem_EstornosEFiltros() throws Exception {
        receber(pro, "p1", 200, StatusFinanceiroEnum.PAGO, DEZ_01, rec("200", "198.01", DEZ_01, FormaPagamentoEnum.PIX, OrigemRecebimentoEnum.ASAAS));
        receber(pro, "p2", 150, StatusFinanceiroEnum.PAGO, DEZ_01, rec("100", "100", DEZ_01, FormaPagamentoEnum.DINHEIRO, OrigemRecebimentoEnum.MANUAL),
                rec("50", "50", HOJE, FormaPagamentoEnum.CARTAO_CREDITO, OrigemRecebimentoEnum.EDICAO));
        Recebimento estornado = rec("300", "295", DEZ_01, FormaPagamentoEnum.PIX, OrigemRecebimentoEnum.ASAAS);
        estornado.setEstornadoEm(LocalDateTime.ofInstant(HOJE.atTime(9, 0).atZone(FusoBrasil.ZONA).toInstant(), ZoneId.systemDefault()));
        receber(pro, "p1", 300, StatusFinanceiroEnum.PENDENTE, DEZ_01, estornado);
        Recebimento parcial = rec("150", "148", DEZ_01, FormaPagamentoEnum.BOLETO, OrigemRecebimentoEnum.ASAAS);
        parcial.setValorDevolvido(50.0);
        receber(pro, "p3", 200, StatusFinanceiroEnum.PENDENTE, DEZ_01, parcial);
        ContaReceber antiga = ContaReceber.builder().clinicaId(pro.getId()).pacienteId("p4").descricao("c").valorTotal(80.0).valorPago(80.0)
                .formaPagamento(FormaPagamentoEnum.TRANSFERENCIA).status(StatusFinanceiroEnum.PAGO).dataPagamento(HOJE).dataVencimento(HOJE).build();
        mongoTemplate.save(antiga);
        receber(pro, "p2", 20, StatusFinanceiroEnum.PAGO, DEZ_01, rec("20", null, DEZ_01, null, OrigemRecebimentoEnum.MANUAL));
        receber(pro, "p5", 100, StatusFinanceiroEnum.PAGO, LocalDate.of(2026, 11, 1),
                rec("100", "100", LocalDate.of(2026, 11, 1), FormaPagamentoEnum.PIX, OrigemRecebimentoEnum.MANUAL));

        JsonNode f = ok("/api/relatorios/faturamento?de=2026-12-01&ate=2026-12-02&comparar=ANTERIOR", dono);
        assertEquals("COMPLETO", f.get("modo").asString());
        assertEquals("2026-11-01", f.get("periodoAnterior").get("de").asString());
        assertEquals("2026-11-02", f.get("periodoAnterior").get("ate").asString());
        JsonNode t = f.get("totais");
        valor("600", t.get("receitaBruta"));
        valor("3.99", t.get("taxas"));
        valor("596.01", t.get("receitaLiquida"));
        assertEquals(6, t.get("recebimentos").asLong());
        assertEquals(4, t.get("pacientesPagantes").asLong());
        valor("149.00", t.get("ticketMedio"));
        valor("496.0", f.get("variacao").get("receitaLiquida"));
        valor("300.0", f.get("variacao").get("pacientesPagantes"));

        List<String> formas = new ArrayList<>();
        f.get("porForma").forEach(p -> formas.add(p.get("forma").isNull() ? "null" : p.get("forma").asString()));
        assertEquals(List.of("PIX", "BOLETO", "DINHEIRO", "TRANSFERENCIA", "CARTAO_CREDITO", "null"), formas);
        valor("33.22", f.get("porForma").get(0).get("participacao"));
        valor("1.99", f.get("porForma").get(0).get("taxas"));
        JsonNode origens = f.get("porOrigem");
        assertEquals("ASAAS", origens.get(0).get("origem").asString());
        valor("350", origens.get(0).get("receitaBruta"));
        valor("346.01", origens.get(0).get("receitaLiquida"));
        assertEquals("MANUAL", origens.get(1).get("origem").asString());
        valor("250", origens.get(1).get("receitaLiquida"));
        assertEquals(4, origens.get(1).get("recebimentos").asLong(), "edição para paga e conta antiga contam como manual");
        assertEquals(2, origens.size());

        JsonNode e = f.get("estornos");
        assertEquals(1, e.get("totais").asLong());
        valor("300", e.get("valorTotais"));
        assertEquals(1, e.get("parciais").asLong());
        valor("50", e.get("valorParciais"));

        String periodo = "/api/relatorios/faturamento?de=2026-12-01&ate=2026-12-02";
        JsonNode pix = ok(periodo + "&formaPagamento=pix", dono);
        valor("198.01", pix.get("totais").get("receitaLiquida"));
        assertEquals("PIX", pix.get("formaPagamento").asString());
        assertEquals(1, pix.get("estornos").get("totais").asLong());
        assertEquals(0, pix.get("estornos").get("parciais").asLong());
        JsonNode manual = ok(periodo + "&origem=MANUAL", dono);
        valor("250", manual.get("totais").get("receitaLiquida"));
        assertEquals(0, manual.get("estornos").get("totais").asLong());
        valor("148", ok(periodo + "&origem=ASAAS&formaPagamento=BOLETO", dono).get("totais").get("receitaLiquida"));
        valor("0", ok(periodo + "&origem=ASAAS&comparar=ANTERIOR", dono).get("anterior").get("receitaLiquida"));
        valor("100", ok(periodo + "&origem=MANUAL&comparar=ANTERIOR", dono).get("anterior").get("receitaLiquida"));

        JsonNode diario = ok(periodo + "&granularidade=DIA", dono).get("serie");
        assertEquals(2, diario.size());
        valor("466.01", diario.get(0).get("receitaLiquida"));
        valor("130", diario.get(1).get("receitaLiquida"));
    }

    // ───────────── fluxo de caixa ─────────────

    @Test
    void fluxo_RealizadoPrevistoEACreditarNoCartao() throws Exception {
        receber(pro, "p1", 500, StatusFinanceiroEnum.PAGO, DEZ_01, rec("500", "500", DEZ_01, FormaPagamentoEnum.PIX, OrigemRecebimentoEnum.MANUAL));
        Recebimento cartao = rec("100", "99", DEZ_01, FormaPagamentoEnum.CARTAO_CREDITO, OrigemRecebimentoEnum.ASAAS);
        cartao.setCreditoPrevistoEm(LocalDate.of(2026, 12, 10));
        Recebimento caiHoje = rec("50", "50", DEZ_01, FormaPagamentoEnum.CARTAO_CREDITO, OrigemRecebimentoEnum.ASAAS);
        caiHoje.setCreditoPrevistoEm(HOJE);
        Recebimento estornado = rec("70", "70", DEZ_01, FormaPagamentoEnum.CARTAO_CREDITO, OrigemRecebimentoEnum.ASAAS);
        estornado.setCreditoPrevistoEm(LocalDate.of(2026, 12, 20));
        estornado.setEstornadoEm(LocalDateTime.of(2026, 12, 2, 10, 0));
        receber(pro, "p2", 220, StatusFinanceiroEnum.PAGO, DEZ_01, cartao, caiHoje, estornado);
        pagar(pro, CategoriaContaPagarEnum.ALUGUEL, 200, StatusFinanceiroEnum.PAGO, DEZ_01, DEZ_01);
        aberta(pro, "p3", 300, 100, LocalDate.of(2026, 12, 20));
        aberta(pro, "p3", 300, 0, LocalDate.of(2027, 1, 10));
        aberta(pro, "p3", 999, 0, LocalDate.of(2026, 11, 20));
        mongoTemplate.save(ContaReceber.builder().clinicaId(pro.getId()).pacienteId("p3").descricao("c").valorTotal(888.0).valorPago(0.0)
                .status(StatusFinanceiroEnum.CANCELADO).dataVencimento(LocalDate.of(2026, 12, 15)).build());
        pagar(pro, CategoriaContaPagarEnum.LUZ, 150, StatusFinanceiroEnum.PENDENTE, LocalDate.of(2026, 12, 10), null);
        pagar(pro, CategoriaContaPagarEnum.AGUA, 50, StatusFinanceiroEnum.ATRASADO, LocalDate.of(2027, 1, 5), null);

        JsonNode fluxo = ok("/api/relatorios/fluxo-caixa?de=2026-12-01&ate=2027-01-31", dono);
        assertTrue(fluxo.get("incluirPrevisto").asBoolean());
        JsonNode dez = fluxo.get("serie").get(0);
        JsonNode jan = fluxo.get("serie").get(1);
        valor("649", dez.get("entradas"));
        valor("200", dez.get("saidas"));
        valor("449", dez.get("resultado"));
        valor("449", dez.get("saldoAcumulado"));
        valor("200", dez.get("previstoReceber"));
        valor("150", dez.get("previstoPagar"));
        valor("499", dez.get("saldoProjetado"));
        valor("0", jan.get("entradas"));
        valor("449", jan.get("saldoAcumulado"));
        valor("300", jan.get("previstoReceber"));
        valor("50", jan.get("previstoPagar"));
        valor("749", jan.get("saldoProjetado"));
        JsonNode t = fluxo.get("totais");
        valor("649", t.get("entradas"));
        valor("200", t.get("saidas"));
        valor("449", t.get("resultado"));
        valor("500", t.get("previstoReceber"));
        valor("200", t.get("previstoPagar"));
        valor("749", t.get("resultadoPrevisto"));
        valor("99", fluxo.get("aCreditarNoCartao").get("valor"));
        assertEquals(1, fluxo.get("aCreditarNoCartao").get("quantidade").asLong());

        JsonNode semPrevisto = ok("/api/relatorios/fluxo-caixa?de=2026-12-01&ate=2027-01-31&incluirPrevisto=false", dono);
        nulo(semPrevisto.get("totais").get("previstoReceber"));
        nulo(semPrevisto.get("totais").get("resultadoPrevisto"));
        nulo(semPrevisto.get("serie").get(0).get("previstoPagar"));
        nulo(semPrevisto.get("serie").get(0).get("saldoProjetado"));
        valor("449", semPrevisto.get("serie").get(1).get("saldoAcumulado"));
        campo(get("/api/relatorios/fluxo-caixa?incluirPrevisto=talvez", dono), "incluirPrevisto", "Valor inválido. Use true ou false.");
    }

    // ───────────── inadimplência ─────────────

    @Test
    void inadimplencia_FaixasTaxaListaEPaginas() throws Exception {
        Paciente carlos = paciente(pro, "Carlos Lima");
        Paciente dora = paciente(pro, "Dora Reis");
        aberta(pro, carlos.getId(), 10, 0, HOJE.minusDays(1));
        aberta(pro, carlos.getId(), 20, 0, HOJE.minusDays(30));
        aberta(pro, dora.getId(), 30, 0, HOJE.minusDays(31));
        aberta(pro, "p4", 40, 0, HOJE.minusDays(60));
        aberta(pro, "p5", 50, 0, HOJE.minusDays(61));
        aberta(pro, "p6", 60, 0, HOJE.minusDays(90));
        aberta(pro, "p7", 90, 20, HOJE.minusDays(91));
        aberta(pro, "p8", 1000, 0, HOJE);
        aberta(pro, "p8", 5, 5, HOJE.minusDays(3));
        receber(pro, "p9", 500, StatusFinanceiroEnum.PAGO, HOJE.minusDays(10), rec("500", "500", HOJE, FormaPagamentoEnum.PIX, OrigemRecebimentoEnum.MANUAL));
        mongoTemplate.save(ContaReceber.builder().clinicaId(pro.getId()).pacienteId("p9").descricao("c").valorTotal(800.0).valorPago(0.0)
                .status(StatusFinanceiroEnum.CANCELADO).dataVencimento(HOJE.minusDays(5)).build());

        JsonNode r = ok("/api/relatorios/inadimplencia", dono);
        assertEquals("COMPLETO", r.get("modo").asString());
        assertEquals("2026-12-02", r.get("hoje").asString());
        assertEquals("2026-12-02", r.get("ate").asString());
        valor("280", r.get("totais").get("valorEmAtraso"));
        assertEquals(7, r.get("totais").get("titulos").asLong());
        assertEquals(6, r.get("totais").get("pacientes").asLong());
        // Mesmo critério do valor em atraso: a conta que vence hoje (1000) fica fora do numerador e do denominador
        valor("805", r.get("taxa").get("valorVencido"));
        valor("34.78", r.get("taxa").get("percentual"));
        String[][] faixas = {{"ATE_30", "30", "2"}, {"31_60", "70", "2"}, {"61_90", "110", "2"}, {"MAIS_90", "70", "1"}};
        for (int i = 0; i < 4; i++) {
            JsonNode f = r.get("faixas").get(i);
            assertEquals(faixas[i][0], f.get("faixa").asString());
            valor(faixas[i][1], f.get("valor"));
            assertEquals(Long.parseLong(faixas[i][2]), f.get("titulos").asLong());
        }
        assertEquals("TODAS", r.get("faixa").asString());
        JsonNode primeiro = r.get("titulos").get("itens").get(0);
        assertEquals(91, primeiro.get("diasAtraso").asLong());
        assertEquals("MAIS_90", primeiro.get("faixa").asString());
        valor("90", primeiro.get("valorTotal"));
        valor("20", primeiro.get("valorPago"));
        valor("70", primeiro.get("saldo"));
        assertEquals(2, primeiro.get("parcelaAtual").asInt());
        assertEquals(Set.of("contaId", "pacienteId", "pacienteNome", "parcelaAtual", "numeroParcelas", "dataVencimento", "diasAtraso",
                "faixa", "valorTotal", "valorPago", "saldo"), nomesDeCampo(primeiro), "sem descrição, CPF ou dado clínico");
        assertFalse(r.toString().contains("Canal"), "a descrição traz o procedimento");
        JsonNode ultimo = r.get("titulos").get("itens").get(6);
        assertEquals("Carlos Lima", ultimo.get("pacienteNome").asString());
        assertEquals(1, ultimo.get("diasAtraso").asLong());
        assertEquals("ATE_30", ultimo.get("faixa").asString());
        assertEquals(1, r.get("titulos").get("totalPaginas").asLong());

        JsonNode pagina = ok("/api/relatorios/inadimplencia?tamanho=3&pagina=2", dono).get("titulos");
        assertEquals(1, pagina.get("itens").size());
        assertEquals(7, pagina.get("totalItens").asLong());
        assertEquals(3, pagina.get("totalPaginas").asLong());
        assertEquals(0, ok("/api/relatorios/inadimplencia?tamanho=3&pagina=5", dono).get("titulos").get("itens").size());

        JsonNode faixa = ok("/api/relatorios/inadimplencia?faixa=31_60", dono);
        assertEquals("31_60", faixa.get("faixa").asString());
        assertEquals(2, faixa.get("titulos").get("totalItens").asLong());
        List<Long> dias = new ArrayList<>();
        faixa.get("titulos").get("itens").forEach(i -> dias.add(i.get("diasAtraso").asLong()));
        assertEquals(List.of(60L, 31L), dias);
        valor("280", faixa.get("totais").get("valorEmAtraso"));
        for (String[] limite : new String[][]{{"ATE_30", "30,1"}, {"61_90", "90,61"}, {"MAIS_90", "91"}}) {
            List<String> d = new ArrayList<>();
            ok("/api/relatorios/inadimplencia?faixa=" + limite[0], dono).get("titulos").get("itens")
                    .forEach(i -> d.add(String.valueOf(i.get("diasAtraso").asLong())));
            assertEquals(limite[1], String.join(",", d), limite[0]);
        }

        JsonNode passado = ok("/api/relatorios/inadimplencia?ate=" + HOJE.minusDays(31), dono);
        valor("250", passado.get("totais").get("valorEmAtraso"));
        valor("270", passado.get("taxa").get("valorVencido"));
        valor("92.59", passado.get("taxa").get("percentual"));
        assertEquals(31, passado.get("titulos").get("itens").get(4).get("diasAtraso").asLong(), "dias contados até hoje");
        JsonNode antesDeTudo = ok("/api/relatorios/inadimplencia?ate=2020-01-01", dono);
        valor("0", antesDeTudo.get("totais").get("valorEmAtraso"));
        nulo(antesDeTudo.get("taxa").get("percentual"));

        campo(get("/api/relatorios/inadimplencia?ate=2026-12-03", dono), "ate", "A data de corte não pode ser depois de hoje.");
        campo(get("/api/relatorios/inadimplencia?pagina=10001", dono), "pagina", "A página vai de 0 a 10000.");
        campo(get("/api/relatorios/inadimplencia?pagina=-1", dono), "pagina", "A página vai de 0 a 10000.");
        campo(get("/api/relatorios/inadimplencia?tamanho=0", dono), "tamanho", "O tamanho da página vai de 1 a 100.");
        campo(get("/api/relatorios/inadimplencia?tamanho=101", dono), "tamanho", "O tamanho da página vai de 1 a 100.");
        campo(get("/api/relatorios/inadimplencia?faixa=90", dono), "faixa", "Valor inválido. Use um de: TODAS, ATE_30, 31_60, 61_90, MAIS_90.");
        erro(get("/api/relatorios/inadimplencia?pagina=abc", dono), 400, "Dados inválidos. Confira os campos e tente novamente.");
        ok("/api/relatorios/inadimplencia?pagina=10000&tamanho=100", dono);
    }

    // ───────────── produtividade por dentista ─────────────

    @Test
    void produtividade_PorDentista_ComComparacao() throws Exception {
        Dentista ana = dentista(pro, "Ana", true);
        Dentista bia = dentista(pro, "Bia", true);
        Dentista caio = dentista(pro, "Caio", false);
        dentista(pro, "Davi", false);
        agenda(pro, ana, "p1", DEZ_01.atTime(10, 0), StatusAgendamentoEnum.REALIZADO);
        agenda(pro, ana, "p1", DEZ_01.atTime(11, 0), StatusAgendamentoEnum.REALIZADO);
        agenda(pro, ana, "p2", DEZ_01.atTime(14, 0), StatusAgendamentoEnum.FALTOU);
        agenda(pro, ana, "p2", HOJE.atTime(9, 0), StatusAgendamentoEnum.CANCELADO);
        agenda(pro, ana, "p2", HOJE.atTime(15, 0), StatusAgendamentoEnum.CONFIRMADO);
        agenda(pro, ana, "p3", LocalDate.of(2026, 12, 15).atTime(10, 0), StatusAgendamentoEnum.REALIZADO);
        agenda(pro, caio, "p1", DEZ_01.atTime(16, 0), StatusAgendamentoEnum.REALIZADO);
        agenda(pro, ana, "p1", LocalDate.of(2026, 11, 10).atTime(10, 0), StatusAgendamentoEnum.REALIZADO);
        agenda(pro, ana, "p1", LocalDate.of(2026, 11, 11).atTime(10, 0), StatusAgendamentoEnum.FALTOU);

        JsonNode r = ok("/api/relatorios/produtividade/dentistas?de=2026-12-01&ate=2026-12-31&comparar=ANTERIOR", dono);
        assertEquals("2026-11-01", r.get("periodoAnterior").get("de").asString());
        JsonNode t = r.get("totais");
        assertEquals(7, t.get("agendamentos").asLong());
        assertEquals(4, t.get("realizadas").asLong());
        assertEquals(1, t.get("faltas").asLong());
        assertEquals(1, t.get("canceladas").asLong());
        assertEquals(1, t.get("emAberto").asLong());
        valor("75.00", t.get("comparecimento"));
        assertEquals(2, t.get("pacientesAtendidos").asLong(), "p1 passou por dois dentistas e conta uma vez");

        List<String> nomes = new ArrayList<>();
        r.get("dentistas").forEach(d -> nomes.add(d.get("nome").asString()));
        assertEquals(List.of("Ana", "Caio", "Bia"), nomes, "Davi está inativo e sem agenda");
        JsonNode a = r.get("dentistas").get(0);
        assertEquals(ana.getId(), a.get("dentistaId").asString());
        assertTrue(a.get("ativo").asBoolean());
        assertEquals(3, a.get("atual").get("realizadas").asLong());
        valor("66.67", a.get("atual").get("comparecimento"));
        assertEquals(2, a.get("atual").get("pacientesAtendidos").asLong());
        valor("50.00", a.get("anterior").get("comparecimento"));
        valor("200.0", a.get("variacao").get("realizadas"));
        valor("16.7", a.get("variacao").get("comparecimento"));
        assertFalse(r.get("dentistas").get(1).get("ativo").asBoolean());
        JsonNode b = r.get("dentistas").get(2);
        assertEquals(0, b.get("atual").get("agendamentos").asLong());
        nulo(b.get("atual").get("comparecimento"));
        nulo(b.get("variacao").get("realizadas"));
        valor("300.0", r.get("variacao").get("realizadas"));

        JsonNode so = ok("/api/relatorios/produtividade/dentistas?de=2026-12-01&ate=2026-12-31&dentistaId=" + caio.getId(), dono);
        assertEquals(1, so.get("dentistas").size());
        assertEquals(1, so.get("totais").get("agendamentos").asLong());
        nulo(so.get("variacao"));
        nulo(so.get("periodoAnterior"));
        nulo(so.get("dentistas").get(0).get("anterior"));
    }

    // ───────────── consultas ao banco ─────────────

    private interface Chamada {
        void executar() throws Exception;
    }

    /** Agregações nas coleções de contas durante a chamada, pelo profiler do Mongo (só o banco deste teste). */
    private Map<String, Long> agregacoes(Chamada chamada) throws Exception {
        var banco = mongoTemplate.getDb();
        banco.runCommand(new org.bson.Document("profile", 0));
        banco.getCollection("system.profile").drop();
        banco.runCommand(new org.bson.Document("profile", 2));
        try {
            chamada.executar();
        } finally {
            banco.runCommand(new org.bson.Document("profile", 0));
        }
        Map<String, Long> porColecao = new TreeMap<>();
        banco.getCollection("system.profile").find(new org.bson.Document("command.aggregate",
                        new org.bson.Document("$in", List.of("contas_receber", "contas_pagar"))))
                .forEach(d -> porColecao.merge(d.get("command", org.bson.Document.class).getString("aggregate"), 1L, Long::sum));
        return porColecao;
    }

    /** DRE: uma consulta de receita (duas agregações da regra do caixa) e uma de despesas por período, com os meses e o total. */
    @Test
    void dre_TotalSaiDosMeses_SemConsultarDuasVezes() throws Exception {
        receber(pro, "p1", 100, StatusFinanceiroEnum.PAGO, DEZ_01, rec("100", "98", DEZ_01, FormaPagamentoEnum.PIX, OrigemRecebimentoEnum.ASAAS));
        receber(pro, "p2", 50, StatusFinanceiroEnum.PAGO, NOV_30, rec("50", "50", NOV_30, FormaPagamentoEnum.PIX, OrigemRecebimentoEnum.MANUAL));
        pagar(pro, CategoriaContaPagarEnum.LUZ, 30, StatusFinanceiroEnum.PAGO, NOV_30, NOV_30);
        String url = "/api/relatorios/dre?de=2026-11-15&ate=2026-12-31";
        assertEquals(Map.of("contas_receber", 2L, "contas_pagar", 1L), agregacoes(() -> ok(url, dono)));
        assertEquals(Map.of("contas_receber", 4L, "contas_pagar", 2L), agregacoes(() -> ok(url + "&comparar=ANTERIOR", dono)));
        JsonNode dre = ok(url, dono);
        valor("150", dre.get("atual").get("receitaBruta"));
        valor("2", dre.get("atual").get("taxasRecebimento"));
        valor("148", dre.get("atual").get("receitaLiquida"));
        valor("30", dre.get("atual").get("despesas").get(6).get("valor"));
        valor("118", dre.get("atual").get("resultado"));
        BigDecimal somaDosMeses = BigDecimal.ZERO;
        for (JsonNode mes : dre.get("meses")) {
            somaDosMeses = somaDosMeses.add(mes.get("resultado").decimalValue());
        }
        valor(somaDosMeses.toPlainString(), dre.get("atual").get("resultado"));
    }

    /** Inadimplência: o modo resumido não consulta o valor vencido (faixas e taxa nem são montadas). */
    @Test
    void inadimplencia_ResumidoNaoConsultaABaseDaTaxa() throws Exception {
        aberta(pro, "p1", 50, 0, HOJE.minusDays(5));
        assertEquals(Map.of("contas_receber", 3L), agregacoes(() -> ok("/api/relatorios/inadimplencia", dono)));
        Clinica start = clinica();
        ativa(start, PlanoEnum.START, CicloAssinaturaEnum.MENSAL, "sub_" + start.getId(), HOJE.plusDays(10));
        User donoStart = usuario(start, RoleEnum.PROPRIETARIO);
        aberta(start, "p1", 50, 0, HOJE.minusDays(5));
        assertEquals(Map.of("contas_receber", 2L), agregacoes(() -> ok("/api/relatorios/inadimplencia", donoStart)));
    }

    // ───────────── clínica sem dados e validação ─────────────

    @Test
    void clinicaSemDados_TudoZeradoSemErro() throws Exception {
        JsonNode fat = ok("/api/relatorios/faturamento?comparar=ANTERIOR", dono);
        valor("0", fat.get("totais").get("receitaLiquida"));
        nulo(fat.get("totais").get("ticketMedio"));
        nulo(fat.get("variacao").get("receitaLiquida"));
        assertEquals(0, fat.get("porForma").size());
        assertEquals(1, fat.get("serie").size());
        assertEquals("2026-12", fat.get("serie").get(0).get("chave").asString());
        assertEquals("2026-12-01", fat.get("periodo").get("de").asString());
        assertEquals("2026-12-31", fat.get("periodo").get("ate").asString());
        JsonNode dre = ok("/api/relatorios/dre", dono).get("atual");
        nulo(dre.get("margem"));
        assertEquals(11, dre.get("despesas").size());
        JsonNode fluxo = ok("/api/relatorios/fluxo-caixa?granularidade=DIA", dono);
        assertEquals(31, fluxo.get("serie").size());
        valor("0", fluxo.get("aCreditarNoCartao").get("valor"));
        JsonNode inad = ok("/api/relatorios/inadimplencia", dono);
        assertEquals(0, inad.get("titulos").get("itens").size());
        assertEquals(0, inad.get("titulos").get("totalPaginas").asLong());
        nulo(inad.get("taxa").get("percentual"));
        assertEquals(4, inad.get("faixas").size());
        JsonNode prod = ok("/api/relatorios/produtividade/dentistas", dono);
        nulo(prod.get("totais").get("comparecimento"));
        assertEquals(0, prod.get("dentistas").size());
    }

    @Test
    void validacao_DatasTetosEOpcoes() throws Exception {
        String fat = "/api/relatorios/faturamento?";
        campo(get(fat + "de=2026-12-01", dono), "ate", "Informe a data inicial e a data final.");
        campo(get(fat + "ate=2026-12-01", dono), "de", "Informe a data inicial e a data final.");
        campo(get(fat + "de=2026-12-10&ate=2026-12-01", dono), "ate", "A data final não pode ser antes da inicial.");
        campo(get(fat + "de=01/12/2026&ate=2026-12-31", dono), "de", "Data inválida. Use o formato AAAA-MM-DD.");
        campo(get(fat + "de=2026-02-30&ate=2026-12-31", dono), "de", "Data inválida. Use o formato AAAA-MM-DD.");
        campo(get(fat + "de=2026-12-01&ate=9999-12-31", dono), "ate", "Data inválida. Use o formato AAAA-MM-DD.");
        ok(fat + "de=2025-01-01&ate=2027-01-01&granularidade=DIA", dono);
        campo(get(fat + "de=2025-01-01&ate=2027-01-02&granularidade=DIA", dono), "ate",
                "O período diário vai até 731 dias. Use um período menor ou a visão mensal.");
        ok(fat + "de=2022-01-01&ate=2026-12-31", dono);
        campo(get(fat + "de=2022-01-01&ate=2027-01-01", dono), "ate", "O período vai até 60 meses. Escolha um período menor.");
        campo(get("/api/relatorios/dre?de=2022-01-31&ate=2027-01-01", dono), "ate", "O período vai até 60 meses. Escolha um período menor.");
        campo(get(fat + "comparar=CUSTOM&compDe=2026-11-01", dono), "compAte", "Informe o período de comparação.");
        campo(get(fat + "comparar=CUSTOM&compDe=2026-11-10&compAte=2026-11-01", dono), "compAte", "A data final não pode ser antes da inicial.");
        campo(get(fat + "comparar=CUSTOM&compDe=2020-01-01&compAte=2026-11-01", dono), "compAte",
                "O período vai até 60 meses. Escolha um período menor.");
        ok(fat + "de=2026-12-01&ate=2026-12-31&granularidade=DIA&comparar=CUSTOM&compDe=2025-01-01&compAte=2027-01-01", dono);
        campo(get(fat + "de=2026-12-01&ate=2026-12-31&granularidade=DIA&comparar=CUSTOM&compDe=2025-01-01&compAte=2027-01-02", dono),
                "compAte", "O período diário vai até 731 dias. Use um período menor ou a visão mensal.");
        ok(fat + "de=2026-12-01&ate=2026-12-31&comparar=CUSTOM&compDe=2025-01-01&compAte=2027-01-02", dono);
        campo(get(fat + "comparar=talvez", dono), "comparar", "Valor inválido. Use um de: NENHUM, ANTERIOR, CUSTOM.");
        campo(get(fat + "granularidade=ANO", dono), "granularidade", "Valor inválido. Use um de: DIA, MES.");
        campo(get(fat + "origem=EDICAO", dono), "origem", "Valor inválido. Use um de: MANUAL, ASAAS.");
        campo(get(fat + "formaPagamento=CHEQUE", dono), "formaPagamento",
                "Valor inválido. Use um de: DINHEIRO, PIX, CARTAO_CREDITO, CARTAO_DEBITO, CONVENIO, BOLETO, TRANSFERENCIA.");

        JsonNode custom = ok(fat + "de=2026-12-01&ate=2026-12-31&comparar=CUSTOM&compDe=2025-12-01&compAte=2026-02-28", dono);
        assertEquals("2025-12-01", custom.get("periodoAnterior").get("de").asString());
        assertEquals("2026-02-28", custom.get("periodoAnterior").get("ate").asString());
        nulo(ok(fat + "compDe=2025-12-01&compAte=2026-02-28", dono).get("periodoAnterior"));
    }
}
