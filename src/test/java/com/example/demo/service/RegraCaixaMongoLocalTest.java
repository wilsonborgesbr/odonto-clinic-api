package com.example.demo.service;

import com.example.demo.asaasfinanceiro.AsaasClinicaClient;
import com.example.demo.asaasfinanceiro.BaixaContaReceberAsaas;
import com.example.demo.enums.FormaPagamentoEnum;
import com.example.demo.enums.OrigemRecebimentoEnum;
import com.example.demo.enums.StatusCobrancaAsaasEnum;
import com.example.demo.enums.StatusFinanceiroEnum;
import com.example.demo.enums.TipoCobrancaAsaasEnum;
import com.example.demo.model.AsaasCobrancaPaciente;
import com.example.demo.model.ContaReceber;
import com.example.demo.model.Recebimento;
import com.example.demo.service.AgregacaoDiariaService.ResumoPagamentos;
import com.example.demo.util.JanelaProdutividade.Granularidade;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIf;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.data.mongodb.core.MongoTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.io.InputStream;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TimeZone;
import java.util.TreeMap;

import static org.junit.jupiter.api.Assertions.*;

/**
 * A regra do caixa no backend é a mesma da tela (lib/caixa.ts e docs/contrato-caixa-financeiro.md), ao centavo, com a JVM
 * em UTC (a VPS) e no fuso do Brasil (o ambiente local). Baixas e estornos do Asaas passam pelo código de produção.
 */
@SpringBootTest(properties = "spring.mongodb.uri=mongodb://localhost:27017/tmp_teste_regra_caixa")
@EnabledIf("mongoLocalDisponivel")
class RegraCaixaMongoLocalTest {

    private static final String CLINICA = "clinica-a";
    private static final String OUTRA = "clinica-b";
    private static final LocalDate INICIO = LocalDate.of(2025, 1, 1);
    private static final LocalDate FIM = LocalDate.of(2027, 12, 31);
    private static final LocalDate OUT_31 = LocalDate.of(2026, 10, 31);
    private static final LocalDate NOV_01 = LocalDate.of(2026, 11, 1);
    private static final LocalDate NOV_15 = LocalDate.of(2026, 11, 15);

    static boolean mongoLocalDisponivel() {
        try (java.net.Socket socket = new java.net.Socket()) {
            socket.connect(new java.net.InetSocketAddress("localhost", 27017), 500);
            return true;
        } catch (java.io.IOException e) {
            return false;
        }
    }

    @Autowired MongoTemplate mongo;
    @Autowired AgregacaoDiariaService agregacao;
    @Autowired RecebimentosContaReceber recebimentos;
    @Autowired BaixaContaReceberAsaas asaas;

    private final TimeZone original = TimeZone.getDefault();

    @BeforeEach
    void limpar() {
        mongo.remove(new org.springframework.data.mongodb.core.query.Query(), ContaReceber.class);
    }

    @AfterEach
    void restaurarFuso() {
        TimeZone.setDefault(original);
    }

    @AfterAll
    static void derrubarBanco(@Autowired MongoTemplate mongo) {
        assertEquals("tmp_teste_regra_caixa", mongo.getDb().getName());
        mongo.getDb().drop();
    }

    // ───────────── apoio ─────────────

    private ContaReceber conta(String clinica, String paciente, double total) {
        return mongo.save(ContaReceber.builder().clinicaId(clinica).pacienteId(paciente).descricao("c").valorTotal(total)
                .formaPagamento(FormaPagamentoEnum.PIX).dataVencimento(OUT_31).build());
    }

    private ContaReceber ler(ContaReceber conta) {
        return mongo.findById(conta.getId(), ContaReceber.class);
    }

    /** Baixa manual pelo mesmo ponto que a produção usa. */
    private void baixar(ContaReceber conta, String valor, LocalDate dia) {
        BigDecimal v = new BigDecimal(valor);
        assertTrue(recebimentos.somar(ler(conta), v, Recebimento.builder().id("r" + System.nanoTime()).valor(v.doubleValue())
                .valorLiquido(v.doubleValue()).data(dia).origem(OrigemRecebimentoEnum.MANUAL).build(), dia, null, null));
    }

    private static AsaasCobrancaPaciente cobranca(ContaReceber conta, String valor) {
        AsaasCobrancaPaciente c = AsaasCobrancaPaciente.builder().clinicaId(conta.getClinicaId()).contaReceberId(conta.getId())
                .asaasPaymentId("pay_" + conta.getId()).tipo(TipoCobrancaAsaasEnum.PIX).valor(new BigDecimal(valor)).build();
        c.mudarStatus(StatusCobrancaAsaasEnum.PENDENTE);
        return c;
    }

    private static AsaasClinicaClient.Cobranca pagamento(AsaasCobrancaPaciente c, String valor, String liquido, String devolvido) {
        return new AsaasClinicaClient.Cobranca(c.getAsaasPaymentId(), "RECEIVED", "PIX", new BigDecimal(valor),
                liquido == null ? null : new BigDecimal(liquido), OUT_31, null, null, null, false, null, null,
                devolvido == null ? null : new BigDecimal(devolvido));
    }

    private AsaasCobrancaPaciente pagarPeloAsaas(ContaReceber conta, String valor, String liquido, LocalDate dia) {
        AsaasCobrancaPaciente c = cobranca(conta, valor);
        assertEquals(BaixaContaReceberAsaas.Resultado.BAIXADA, asaas.registrarPagamento(c, pagamento(c, valor, liquido, null), true, dia));
        return c;
    }

    private Map<String, ResumoPagamentos> porDia() {
        return agregacao.resumirPagamentos(CLINICA, INICIO, FIM, Granularidade.DIA);
    }

    private static ResumoPagamentos resumo(String valor, long recebimentos, long pacientes) {
        return new ResumoPagamentos(new BigDecimal(valor), recebimentos, pacientes);
    }

    // ───────────── paridade com o caixa.ts real ─────────────

    /** paridade.json traz o resultado do próprio lib/caixa.ts para 400 contas sorteadas (gerar-paridade.mjs). */
    @ParameterizedTest
    @ValueSource(strings = {"UTC", "America/Sao_Paulo"})
    void mesmoResultadoDoCaixaTs_AoCentavo(String fuso) throws Exception {
        TimeZone.setDefault(TimeZone.getTimeZone(fuso));
        JsonNode massa;
        try (InputStream in = getClass().getResourceAsStream("/caixa/paridade.json")) {
            massa = JsonMapper.builder().build().readTree(in);
        }
        List<ContaReceber> contas = new ArrayList<>();
        massa.get("contas").forEach(c -> contas.add(daMassa(c)));
        assertEquals(400, contas.size());
        mongo.insertAll(contas);
        ContaReceber alheia = conta(OUTRA, "p1", 5000);
        baixar(alheia, "5000.00", NOV_01);

        Map<String, BigDecimal> esperado = new TreeMap<>();
        massa.get("centavosPorMes").properties().forEach(e -> esperado.put(e.getKey(), BigDecimal.valueOf(e.getValue().asLong(), 2)));
        Map<String, BigDecimal> porMes = new TreeMap<>();
        agregacao.resumirPagamentos(CLINICA, INICIO, FIM, Granularidade.MES).forEach((mes, r) -> porMes.put(mes, r.valor()));
        assertEquals(esperado, porMes);

        Map<String, BigDecimal> diasSomados = new TreeMap<>();
        agregacao.somarReceitaPorDia(CLINICA, INICIO, FIM)
                .forEach((dia, valor) -> diasSomados.merge(dia.toString().substring(0, 7), valor, BigDecimal::add));
        assertEquals(esperado, diasSomados, "os dias somam o mês");

        BigDecimal total = esperado.values().stream().reduce(BigDecimal.ZERO, BigDecimal::add);
        assertEquals(total, agregacao.resumirPagamentos(CLINICA, INICIO, FIM, null).get("total").valor());
        assertEquals(total, agregacao.resumirPagamentos(CLINICA, INICIO, FIM, Granularidade.ANO).values().stream()
                .map(ResumoPagamentos::valor).reduce(BigDecimal.ZERO, BigDecimal::add));
        assertArrayEquals(new int[]{2025, 2027}, agregacao.faixaDeAnosPagamentos(CLINICA));
    }

    private static ContaReceber daMassa(JsonNode c) {
        List<Recebimento> historico = null;
        if (!c.get("recebimentos").isNull()) {
            historico = new ArrayList<>();
            for (JsonNode r : c.get("recebimentos")) {
                historico.add(Recebimento.builder().valor(numero(r, "valor")).valorLiquido(numero(r, "valorLiquido"))
                        .valorDevolvido(numero(r, "valorDevolvido")).data(dia(r, "data"))
                        .estornadoEm(r.hasNonNull("estornadoEm") ? LocalDateTime.parse(r.get("estornadoEm").asString()) : null).build());
            }
        }
        return ContaReceber.builder().clinicaId(CLINICA).pacienteId(c.get("pacienteId").asString()).descricao("c")
                .status(StatusFinanceiroEnum.valueOf(c.get("status").asString())).valorTotal(numero(c, "valorTotal"))
                .valorPago(numero(c, "valorPago")).dataPagamento(dia(c, "dataPagamento")).recebimentos(historico).build();
    }

    private static Double numero(JsonNode no, String campo) {
        return no.hasNonNull(campo) ? no.get(campo).asDouble() : null;
    }

    private static LocalDate dia(JsonNode no, String campo) {
        return no.hasNonNull(campo) ? LocalDate.parse(no.get(campo).asString()) : null;
    }

    // ───────────── cenários, com a conta feita à mão ─────────────

    @ParameterizedTest
    @ValueSource(strings = {"UTC", "America/Sao_Paulo"})
    void baixaParcial_ContaNoDiaEmQueAcontece_MesmoSemQuitar(String fuso) {
        TimeZone.setDefault(TimeZone.getTimeZone(fuso));
        ContaReceber c = conta(CLINICA, "p1", 300);
        baixar(c, "100.10", OUT_31);
        assertEquals(StatusFinanceiroEnum.PENDENTE, ler(c).getStatus());
        assertEquals(Map.of("2026-10-31", resumo("100.10", 1, 1)), porDia());

        baixar(c, "50.20", NOV_01);
        baixar(c, "149.70", NOV_15);
        assertEquals(StatusFinanceiroEnum.PAGO, ler(c).getStatus());
        assertEquals(Map.of("2026-10-31", resumo("100.10", 1, 1), "2026-11-01", resumo("50.20", 1, 1),
                "2026-11-15", resumo("149.70", 1, 1)), porDia(), "três baixas: cada uma no seu dia, o valorPago não se repete");
        assertEquals(Map.of("total", resumo("300.00", 3, 1)), agregacao.resumirPagamentos(CLINICA, INICIO, FIM, null));
        assertEquals(Map.of("total", resumo("199.90", 2, 1)), agregacao.resumirPagamentos(CLINICA, NOV_01, NOV_15, null));
    }

    @ParameterizedTest
    @ValueSource(strings = {"UTC", "America/Sao_Paulo"})
    void taxaDoAsaas_ContaOLiquido_EOValorEnquantoATaxaNaoChega(String fuso) {
        TimeZone.setDefault(TimeZone.getTimeZone(fuso));
        pagarPeloAsaas(conta(CLINICA, "p1", 200), "200.00", "198.01", OUT_31);
        assertEquals(Map.of("2026-10-31", resumo("198.01", 1, 1)), porDia());

        ContaReceber semTaxa = conta(CLINICA, "p2", 100);
        AsaasCobrancaPaciente c = pagarPeloAsaas(semTaxa, "100.00", null, NOV_01);
        assertEquals(resumo("100.00", 1, 1), porDia().get("2026-11-01"));
        asaas.completarTaxa(c, pagamento(c, "100.00", "96.52", null));
        assertEquals(resumo("96.52", 1, 1), porDia().get("2026-11-01"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"UTC", "America/Sao_Paulo"})
    void estornoParcial_SaiUmaVezSo(String fuso) {
        TimeZone.setDefault(TimeZone.getTimeZone(fuso));
        ContaReceber conta = conta(CLINICA, "p1", 200);
        AsaasCobrancaPaciente c = pagarPeloAsaas(conta, "200.00", "198.01", OUT_31);
        assertTrue(asaas.registrarDevolucao(c, pagamento(c, "200.00", "198.01", "50.00")));

        assertEquals(50.0, ler(conta).getRecebimentos().get(0).getValorDevolvido());
        assertEquals(Map.of("2026-10-31", resumo("148.01", 1, 1)), porDia(), "200 - 50 devolvidos - 1,99 de taxa");

        assertTrue(asaas.registrarDevolucao(c, pagamento(c, "200.00", "198.01", "200.00")));
        assertTrue(porDia().isEmpty(), "devolvido por inteiro em partes: não sobrou recebimento nem paciente pagante");
        assertNull(agregacao.faixaDeAnosPagamentos(CLINICA));
    }

    /** Estorno total e chargeback saem do caixa do mesmo jeito; a disputa ganha entra de novo, na data dela. */
    @ParameterizedTest
    @ValueSource(strings = {"UTC", "America/Sao_Paulo"})
    void estornoTotalChargebackEDisputaGanha(String fuso) {
        TimeZone.setDefault(TimeZone.getTimeZone(fuso));
        ContaReceber conta = conta(CLINICA, "p1", 200);
        baixar(conta, "30.00", OUT_31);
        AsaasCobrancaPaciente c = pagarPeloAsaas(conta, "170.00", "168.01", OUT_31);
        assertEquals(Map.of("2026-10-31", resumo("198.01", 2, 1)), porDia());

        asaas.estornar(CLINICA, conta.getId(), c.getAsaasPaymentId(), c.getValorBaixado());
        assertEquals(StatusFinanceiroEnum.PENDENTE, ler(conta).getStatus());
        assertNotNull(ler(conta).getRecebimentos().get(1).getEstornadoEm());
        assertEquals(Map.of("2026-10-31", resumo("30.00", 1, 1)), porDia(), "fica só a baixa manual");

        assertEquals(BaixaContaReceberAsaas.Resultado.BAIXADA,
                asaas.registrarPagamento(c, pagamento(c, "170.00", "168.01", null), true, NOV_15));
        assertEquals(3, ler(conta).getRecebimentos().size());
        assertEquals(Map.of("2026-10-31", resumo("30.00", 1, 1), "2026-11-15", resumo("168.01", 1, 1)), porDia());
    }

    @ParameterizedTest
    @ValueSource(strings = {"UTC", "America/Sao_Paulo"})
    void contaAntiga_OResiduoContaNaDataDePagamento_SemDobrar(String fuso) {
        TimeZone.setDefault(TimeZone.getTimeZone(fuso));
        ContaReceber semHistorico = conta(CLINICA, "p1", 80);
        semHistorico.setValorPago(80.0);
        semHistorico.setStatus(StatusFinanceiroEnum.PAGO);
        semHistorico.setDataPagamento(OUT_31);
        mongo.save(semHistorico);
        assertEquals(Map.of("2026-10-31", resumo("80.00", 1, 1)), porDia());

        // 60 recebidos antes do histórico; o resto já com ele, quitando em 01/11
        ContaReceber mista = conta(CLINICA, "p1", 150);
        mista.setValorPago(60.0);
        mongo.save(mista);
        assertEquals(resumo("80.00", 1, 1), porDia().get("2026-10-31"), "sem quitar não há data: os 60 ficam de fora");
        baixar(mista, "40.00", OUT_31);
        baixar(mista, "50.00", NOV_01);
        assertEquals(Map.of("2026-10-31", resumo("120.00", 2, 1), "2026-11-01", resumo("110.00", 2, 1)), porDia(),
                "31/10: 80 + 40; 01/11: 50 do histórico + 60 de antes dele. Mesmo paciente nas duas origens conta uma vez");
        assertEquals(Map.of("total", resumo("230.00", 4, 1)), agregacao.resumirPagamentos(CLINICA, INICIO, FIM, null));
    }

    @Test
    void contaPagaSemValorPago_ValeOTotal() {
        mongo.save(ContaReceber.builder().clinicaId(CLINICA).pacienteId("p1").descricao("c").valorTotal(40.0).valorPago(null)
                .status(StatusFinanceiroEnum.PAGO).dataPagamento(OUT_31).build());
        assertEquals(Map.of("2026-10-31", resumo("40.00", 1, 1)), porDia());
    }

    // ───────────── consumidores ─────────────

    @ParameterizedTest
    @ValueSource(strings = {"UTC", "America/Sao_Paulo"})
    void faixaDeAnos_JuntaHistoricoEContaAntiga_SoDaClinica(String fuso) {
        TimeZone.setDefault(TimeZone.getTimeZone(fuso));
        assertNull(agregacao.faixaDeAnosPagamentos(CLINICA));
        baixar(conta(OUTRA, "p9", 10), "10.00", LocalDate.of(2019, 1, 1));
        baixar(conta(CLINICA, "p1", 100), "10.00", LocalDate.of(2026, 12, 31));
        assertArrayEquals(new int[]{2026, 2026}, agregacao.faixaDeAnosPagamentos(CLINICA), "baixa parcial já conta");

        mongo.save(ContaReceber.builder().clinicaId(CLINICA).pacienteId("p1").descricao("c").valorTotal(5.0).valorPago(5.0)
                .status(StatusFinanceiroEnum.PAGO).dataPagamento(LocalDate.of(2023, 1, 1)).build());
        assertArrayEquals(new int[]{2023, 2026}, agregacao.faixaDeAnosPagamentos(CLINICA));
        assertArrayEquals(new int[]{2019, 2019}, agregacao.faixaDeAnosPagamentos(OUTRA));
    }

    @Test
    void isolamento_OutraClinicaNuncaEntra() {
        baixar(conta(CLINICA, "p1", 100), "25.00", NOV_01);
        baixar(conta(OUTRA, "p1", 100), "75.00", NOV_01);
        mongo.save(ContaReceber.builder().clinicaId(OUTRA).pacienteId("p1").descricao("c").valorTotal(500.0).valorPago(500.0)
                .status(StatusFinanceiroEnum.PAGO).dataPagamento(NOV_01).build());

        assertEquals(Map.of("2026-11-01", resumo("25.00", 1, 1)), porDia());
        assertEquals(Map.of("total", resumo("575.00", 2, 1)), agregacao.resumirPagamentos(OUTRA, INICIO, FIM, null));
        assertTrue(agregacao.resumirPagamentos("clinica-inexistente", INICIO, FIM, null).isEmpty());
    }

    @Test
    void baixaParcial_TiraODiaDoSemExpediente() {
        ContaReceber c = conta(CLINICA, "p1", 100);
        assertFalse(agregacao.diasComMovimento(CLINICA, NOV_01, NOV_15).contains(NOV_15));
        baixar(c, "10.00", NOV_15);
        assertEquals(Set.of(NOV_15), agregacao.diasComMovimento(CLINICA, NOV_01, NOV_15));
    }
}
