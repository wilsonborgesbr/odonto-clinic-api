package com.example.demo.util;

import com.example.demo.enums.TipoDescontoEnum;
import com.example.demo.exception.CampoInvalidoException;
import com.example.demo.util.CalculoOrcamento.Desconto;
import com.example.demo.util.CalculoOrcamento.Divisao;
import com.example.demo.util.CalculoOrcamento.Item;
import com.example.demo.util.CalculoOrcamento.ItemCalculado;
import com.example.demo.util.CalculoOrcamento.Pagamento;
import com.example.demo.util.CalculoOrcamento.Valores;
import com.example.demo.util.CalculoOrcamento.Vencimento;
import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.stream.IntStream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class CalculoOrcamentoTest {

    private static final LocalDate HOJE = LocalDate.of(2026, 12, 25);
    private static final LocalDate MES_QUE_VEM = LocalDate.of(2027, 1, 25);

    private static Item particular(String id, long valor) {
        return new Item(id, valor, false);
    }

    private static Item convenio(String id, long valor) {
        return new Item(id, valor, true);
    }

    private static Desconto emReais(long centavos) {
        return new Desconto(TipoDescontoEnum.VALOR, centavos);
    }

    private static Desconto percentual(long centesimos) {
        return new Desconto(TipoDescontoEnum.PERCENTUAL, centesimos);
    }

    private static Pagamento pagamento(long entrada, int parcelas) {
        return new Pagamento(entrada, HOJE, parcelas, MES_QUE_VEM);
    }

    private static List<Long> descontos(Valores v) {
        return v.itens().stream().map(ItemCalculado::descontoCentavos).toList();
    }

    private static List<Long> liquidos(Valores v) {
        return v.itens().stream().map(ItemCalculado::liquidoCentavos).toList();
    }

    private static List<Long> valores(List<Vencimento> vencimentos) {
        return vencimentos.stream().map(Vencimento::valorCentavos).toList();
    }

    private static List<Long> contasDe(List<Vencimento> vencimentos, String itemId) {
        return vencimentos.stream().flatMap(v -> v.divisao().stream()).filter(d -> d.itemId().equals(itemId))
                .map(Divisao::valorCentavos).toList();
    }

    private static int quantidadeDeContas(List<Vencimento> vencimentos) {
        return vencimentos.stream().mapToInt(v -> v.divisao().size()).sum();
    }

    private static String campoRecusado(Runnable acao) {
        return assertThrows(CampoInvalidoException.class, acao::run).getCampo();
    }

    // ───────────── exemplos do plano ─────────────

    @Test
    void exemploDaSecao4() {
        Valores v = CalculoOrcamento.calcularValores(
                List.of(particular("1", 30000), particular("2", 90000), particular("3", 15000)), emReais(10000));

        assertEquals(135000, v.subtotalCentavos());
        assertEquals(List.of(2222L, 6667L, 1111L), descontos(v));
        assertEquals(List.of(27778L, 83333L, 13889L), liquidos(v));
        assertEquals(125000, v.totalCentavos());

        List<Vencimento> plano = CalculoOrcamento.planejar(v.itens(), pagamento(25000, 3));

        assertEquals(List.of(25000L, 33333L, 33333L, 33334L), valores(plano));
        assertEquals(List.of(3, 3, 3, 3), plano.stream().map(Vencimento::parcelas).toList(), "a entrada não conta como parcela");
        assertEquals(List.of(25000L, 2778L), contasDe(plano, "1"));
        assertEquals(List.of(30555L, 33333L, 19445L), contasDe(plano, "2"));
        assertEquals(List.of(13889L), contasDe(plano, "3"));
        assertEquals(List.of(0, 1, 2, 3), plano.stream().map(Vencimento::parcela).toList());
        assertEquals(List.of(HOJE, MES_QUE_VEM, LocalDate.of(2027, 2, 25), LocalDate.of(2027, 3, 25)),
                plano.stream().map(Vencimento::vencimento).toList());
        assertEquals(new Divisao("2", 30555, 1, 3), plano.get(1).divisao().get(1));
        assertEquals(new Divisao("2", 19445, 3, 3), plano.get(3).divisao().get(0));
        assertEquals(new Divisao("3", 13889, 1, 1), plano.get(3).divisao().get(1));
    }

    /** O exemplo da tela (seção 4.1): 4 itens, entrada e 4 parcelas geram 8 contas. */
    @Test
    void exemploDaTela_OitoContasEAEntradaPagaSoOPrimeiroItem() {
        Valores v = CalculoOrcamento.calcularValores(List.of(particular("canal", 80000), particular("coroa", 140000),
                particular("resina", 30000), particular("limpeza", 20000)), percentual(500));
        assertEquals(256500, v.totalCentavos());

        List<Vencimento> plano = CalculoOrcamento.planejar(v.itens(), pagamento(56500, 4));

        assertEquals(List.of(56500L, 50000L, 50000L, 50000L, 50000L), valores(plano));
        assertEquals(8, quantidadeDeContas(plano));
        assertEquals(List.of(new Divisao("canal", 56500, 1, 2)), plano.get(0).divisao());
        assertEquals(List.of("canal", "coroa"), plano.get(1).divisao().stream().map(Divisao::itemId).toList());
        assertEquals(List.of(19500L, 30500L), plano.get(1).divisao().stream().map(Divisao::valorCentavos).toList());
    }

    // ───────────── desconto ─────────────

    @Test
    void descontoPercentualArredondaMeioCentavoParaCima() {
        // 10% de 1.005 centavos = 100,5 centavos
        assertEquals(101, CalculoOrcamento.calcularValores(List.of(particular("1", 1005)), percentual(1000)).descontoCentavos());
        assertEquals(100, CalculoOrcamento.calcularValores(List.of(particular("1", 1004)), percentual(1000)).descontoCentavos());
    }

    @Test
    void empateNaFracaoSegueAOrdemDaLista() {
        Valores v = CalculoOrcamento.calcularValores(
                List.of(particular("1", 100), particular("2", 100), particular("3", 100)), emReais(2));

        assertEquals(List.of(1L, 1L, 0L), descontos(v));
    }

    @Test
    void itemDeConvenioFicaForaDoDesconto_DoTotalEDasContas() {
        Valores v = CalculoOrcamento.calcularValores(
                List.of(particular("1", 10000), convenio("c", 50000), particular("2", 10000)), percentual(1000));

        assertEquals(20000, v.subtotalCentavos());
        assertEquals(2000, v.descontoCentavos());
        assertEquals(18000, v.totalCentavos());
        assertEquals(50000, v.totalConvenioCentavos());
        assertEquals(List.of(1000L, 0L, 1000L), descontos(v));
        assertEquals(50000, v.itens().get(1).liquidoCentavos());

        List<Vencimento> plano = CalculoOrcamento.planejar(v.itens(), pagamento(0, 2));
        assertEquals(List.of(9000L, 9000L), valores(plano));
        assertEquals(List.of(), contasDe(plano, "c"));
    }

    @Test
    void soConvenio_NaoGeraVencimentoNemExigePagamento() {
        Valores v = CalculoOrcamento.calcularValores(List.of(convenio("c", 50000)), null);

        assertEquals(0, v.totalCentavos());
        assertEquals(List.of(), CalculoOrcamento.planejar(v.itens(), null));
        assertEquals("desconto.valor", campoRecusado(() -> CalculoOrcamento.calcularValores(List.of(convenio("c", 50000)), emReais(1))));
    }

    // ───────────── limites ─────────────

    @Test
    void umItem() {
        Valores v = CalculoOrcamento.calcularValores(List.of(particular("1", 10000)), null);

        List<Vencimento> plano = CalculoOrcamento.planejar(v.itens(), pagamento(0, 3));

        assertEquals(List.of(3333L, 3333L, 3334L), valores(plano));
        assertEquals(List.of(3333L, 3333L, 3334L), contasDe(plano, "1"));
        assertEquals(1, plano.get(0).parcela(), "sem entrada não há parcela 0");
    }

    @Test
    void cinquentaItensDeValorMaximo() {
        List<Item> itens = IntStream.range(0, 50).mapToObj(i -> particular("i" + i, 10_000_000L)).toList();

        Valores v = CalculoOrcamento.calcularValores(itens, percentual(333));
        assertEquals(500_000_000L, v.subtotalCentavos());
        assertEquals(16_650_000L, v.descontoCentavos());
        assertEquals(v.descontoCentavos(), descontos(v).stream().mapToLong(Long::longValue).sum());

        List<Vencimento> plano = CalculoOrcamento.planejar(v.itens(), pagamento(1, 60));
        assertEquals(v.totalCentavos(), valores(plano).stream().mapToLong(Long::longValue).sum());
        assertTrue(quantidadeDeContas(plano) <= 50 + 61 - 1);
    }

    @Test
    void valorZeroEDescontoTotal_NaoGeramConta() {
        Valores zero = CalculoOrcamento.calcularValores(List.of(particular("1", 0)), percentual(500));
        assertEquals(0, zero.totalCentavos());
        assertEquals(List.of(), CalculoOrcamento.planejar(zero.itens(), null));

        for (Desconto tudo : List.of(percentual(10_000), emReais(30000))) {
            Valores v = CalculoOrcamento.calcularValores(List.of(particular("1", 10000), particular("2", 20000)), tudo);
            assertEquals(List.of(0L, 0L), liquidos(v));
            assertEquals(List.of(), CalculoOrcamento.planejar(v.itens(), pagamento(0, 4)));
        }

        Valores comZeroNoMeio = CalculoOrcamento.calcularValores(
                List.of(particular("1", 100), particular("z", 0), particular("2", 100)), null);
        List<Vencimento> plano = CalculoOrcamento.planejar(comZeroNoMeio.itens(), pagamento(0, 1));
        assertEquals(List.of("1", "2"), plano.get(0).divisao().stream().map(Divisao::itemId).toList());
    }

    @Test
    void sessentaParcelas() {
        Valores v = CalculoOrcamento.calcularValores(List.of(particular("1", 100000)), null);

        List<Vencimento> plano = CalculoOrcamento.planejar(v.itens(), pagamento(0, 60));

        assertEquals(60, plano.size());
        assertEquals(1667, plano.get(0).valorCentavos());
        assertEquals(1647, plano.get(59).valorCentavos());
        assertEquals(MES_QUE_VEM.plusMonths(59), plano.get(59).vencimento());
        assertEquals(new Divisao("1", 1647, 60, 60), plano.get(59).divisao().get(0));
    }

    @Test
    void primeiroVencimentoNoFimDoMesNaoAcumulaODiaCurto() {
        Valores v = CalculoOrcamento.calcularValores(List.of(particular("1", 300)), null);

        List<Vencimento> plano = CalculoOrcamento.planejar(v.itens(),
                new Pagamento(0, null, 3, LocalDate.of(2027, 1, 31)));

        assertEquals(List.of(LocalDate.of(2027, 1, 31), LocalDate.of(2027, 2, 28), LocalDate.of(2027, 3, 31)),
                plano.stream().map(Vencimento::vencimento).toList());
    }

    /** Na aprovação parcial cada item mantém o desconto que tinha, mesmo quando foi dado em reais. */
    @Test
    void aprovacaoParcial_MantemODescontoDeCadaItem() {
        Valores v = CalculoOrcamento.calcularValores(
                List.of(particular("1", 30000), particular("2", 90000), particular("3", 15000)), emReais(10000));

        List<Vencimento> plano = CalculoOrcamento.planejar(List.of(v.itens().get(0), v.itens().get(2)), pagamento(0, 1));

        assertEquals(List.of(41667L), valores(plano));
    }

    // ───────────── entradas inválidas ─────────────

    @Test
    void itensInvalidos() {
        assertEquals("itens", campoRecusado(() -> CalculoOrcamento.calcularValores(null, null)));
        assertEquals("itens", campoRecusado(() -> CalculoOrcamento.calcularValores(List.of(), null)));
        List<Item> demais = IntStream.range(0, 51).mapToObj(i -> particular("i" + i, 1)).toList();
        assertEquals("itens", campoRecusado(() -> CalculoOrcamento.calcularValores(demais, null)));
        List<Item> comNulo = new ArrayList<>();
        comNulo.add(null);
        assertEquals("itens[0]", campoRecusado(() -> CalculoOrcamento.calcularValores(comNulo, null)));
        assertEquals("itens[1].id", campoRecusado(() -> CalculoOrcamento.calcularValores(
                List.of(particular("1", 1), particular("1", 1)), null)));
        assertEquals("itens[0].id", campoRecusado(() -> CalculoOrcamento.calcularValores(List.of(particular(" ", 1)), null)));
        assertEquals("itens[0].id", campoRecusado(() -> CalculoOrcamento.calcularValores(List.of(particular(null, 1)), null)));
        for (Long valor : new Long[] {null, -1L, 10_000_001L}) {
            assertEquals("itens[0].valorCentavos", campoRecusado(() -> CalculoOrcamento.calcularValores(
                    List.of(new Item("1", valor, false)), null)));
        }
    }

    @Test
    void descontoInvalido() {
        List<Item> itens = List.of(particular("1", 100));
        assertEquals("desconto.tipo", campoRecusado(() -> CalculoOrcamento.calcularValores(itens, new Desconto(null, 1))));
        assertEquals("desconto.valor", campoRecusado(() -> CalculoOrcamento.calcularValores(itens, emReais(-1))));
        assertEquals("desconto.valor", campoRecusado(() -> CalculoOrcamento.calcularValores(itens, percentual(-1))));
        assertEquals("desconto.valor", campoRecusado(() -> CalculoOrcamento.calcularValores(itens, percentual(10_001))));
        assertEquals("desconto.valor", campoRecusado(() -> CalculoOrcamento.calcularValores(itens, emReais(101))));
    }

    @Test
    void pagamentoInvalido() {
        List<ItemCalculado> itens = CalculoOrcamento.calcularValores(List.of(particular("1", 100)), null).itens();

        assertEquals("pagamento", campoRecusado(() -> CalculoOrcamento.planejar(itens, null)));
        assertEquals("pagamento.entradaCentavos", campoRecusado(() -> CalculoOrcamento.planejar(itens, pagamento(-1, 1))));
        assertEquals("pagamento.entradaCentavos", campoRecusado(() -> CalculoOrcamento.planejar(itens, pagamento(100, 1))));
        assertEquals("pagamento.entradaCentavos", campoRecusado(() -> CalculoOrcamento.planejar(itens, pagamento(101, 1))));
        assertEquals("pagamento.vencimentoEntrada",
                campoRecusado(() -> CalculoOrcamento.planejar(itens, new Pagamento(10, null, 1, MES_QUE_VEM))));
        assertEquals("pagamento.numeroParcelas", campoRecusado(() -> CalculoOrcamento.planejar(itens, pagamento(0, 0))));
        assertEquals("pagamento.numeroParcelas", campoRecusado(() -> CalculoOrcamento.planejar(itens, pagamento(0, 61))));
        assertEquals("pagamento.primeiroVencimento",
                campoRecusado(() -> CalculoOrcamento.planejar(itens, new Pagamento(0, null, 1, null))));
    }

    @Test
    void itensInvalidosNoPlanejamento() {
        Pagamento p = pagamento(0, 1);
        ItemCalculado bom = new ItemCalculado("a", 100, 0, 100, false);
        assertEquals("itens", campoRecusado(() -> CalculoOrcamento.planejar(null, p)));
        assertEquals("itens", campoRecusado(() -> CalculoOrcamento.planejar(List.of(), p)));
        List<ItemCalculado> demais = IntStream.range(0, 51)
                .mapToObj(i -> new ItemCalculado("i" + i, 1, 0, 1, false)).toList();
        assertEquals("itens", campoRecusado(() -> CalculoOrcamento.planejar(demais, p)));
        List<ItemCalculado> comNulo = new ArrayList<>();
        comNulo.add(null);
        assertEquals("itens[0]", campoRecusado(() -> CalculoOrcamento.planejar(comNulo, p)));
        assertEquals("itens[1].id", campoRecusado(() -> CalculoOrcamento.planejar(List.of(bom, bom), p)));
        assertEquals("itens[0].id", campoRecusado(() -> CalculoOrcamento.planejar(
                List.of(new ItemCalculado(null, 1, 0, 1, false)), p)));
        for (long liquido : new long[] {-100, 10_000_001L, 1L << 62}) {
            assertEquals("itens[0].liquidoCentavos", campoRecusado(() -> CalculoOrcamento.planejar(
                    List.of(new ItemCalculado("a", 100, 0, liquido, false)), p)), "líquido " + liquido);
        }
    }

    @Test
    void parcelasDePoucosCentavosSaoAceitas() {
        List<ItemCalculado> itens = CalculoOrcamento.calcularValores(List.of(particular("1", 5)), null).itens();

        assertEquals(List.of(1L, 1L, 1L, 2L), valores(CalculoOrcamento.planejar(itens, pagamento(0, 4))));
    }

    /** Nenhuma parcela sai com menos de 1 centavo, inclusive quando a última zeraria pela regra de arredondamento. */
    @Test
    void parcelaMenorQueUmCentavoERecusada() {
        for (long[] caso : new long[][] {{6, 4}, {59, 60}, {118, 60}}) {
            List<ItemCalculado> itens = CalculoOrcamento.calcularValores(List.of(particular("1", caso[0])), null).itens();
            assertEquals("pagamento.numeroParcelas",
                    campoRecusado(() -> CalculoOrcamento.planejar(itens, pagamento(0, (int) caso[1]))), "saldo " + caso[0]);
        }
    }

    // ───────────── somas em casos aleatórios ─────────────

    @Test
    void casosAleatorios_AsSomasFecham() {
        Random r = new Random(20261225L);
        int comContas = 0;
        for (int caso = 0; caso < 20_000; caso++) {
            List<Item> itens = new ArrayList<>();
            int quantos = 1 + r.nextInt(caso % 10 == 0 ? 50 : 6);
            for (int i = 0; i < quantos; i++) {
                long valor = switch (r.nextInt(5)) {
                    case 0 -> r.nextInt(3);
                    case 1 -> 10_000_000L - r.nextInt(3);
                    default -> r.nextInt(500_000);
                };
                itens.add(new Item("i" + i, valor, r.nextInt(5) == 0));
            }
            long subtotal = itens.stream().filter(i -> !i.convenio()).mapToLong(Item::valorCentavos).sum();
            Desconto desconto = r.nextBoolean() ? percentual(r.nextInt(10_001)) : emReais(r.nextLong(subtotal + 1));
            String contexto = "caso " + caso;

            Valores v = CalculoOrcamento.calcularValores(itens, desconto);

            assertEquals(v.descontoCentavos(), descontos(v).stream().mapToLong(Long::longValue).sum(), contexto);
            assertEquals(v.totalCentavos(), v.itens().stream().filter(i -> !i.convenio())
                    .mapToLong(ItemCalculado::liquidoCentavos).sum(), contexto);
            assertEquals(subtotal - v.descontoCentavos(), v.totalCentavos(), contexto);
            v.itens().forEach(i -> assertTrue(i.liquidoCentavos() >= 0 && i.descontoCentavos() >= 0, contexto));

            long total = v.totalCentavos();
            if (total == 0) {
                assertEquals(List.of(), CalculoOrcamento.planejar(v.itens(), null), contexto);
                continue;
            }
            long entrada = r.nextBoolean() ? 0 : r.nextLong(total);
            int parcelas = 1 + r.nextInt(60);
            List<Vencimento> plano;
            try {
                plano = CalculoOrcamento.planejar(v.itens(), pagamento(entrada, parcelas));
            } catch (CampoInvalidoException e) {
                // Só o saldo pequeno demais para tantas parcelas é recusado
                assertEquals("pagamento.numeroParcelas", e.getCampo(), contexto);
                assertTrue(total - entrada < 100L * parcelas, contexto);
                continue;
            }
            comContas++;
            assertEquals(total, valores(plano).stream().mapToLong(Long::longValue).sum(), contexto);
            Map<String, Long> porItem = new HashMap<>();
            Map<String, Integer> ultimaDoItem = new HashMap<>();
            for (Vencimento venc : plano) {
                assertTrue(venc.valorCentavos() >= 1, contexto);
                assertEquals(venc.valorCentavos(), venc.divisao().stream().mapToLong(Divisao::valorCentavos).sum(), contexto);
                for (Divisao d : venc.divisao()) {
                    assertTrue(d.valorCentavos() >= 1, contexto);
                    assertEquals(ultimaDoItem.getOrDefault(d.itemId(), 0) + 1, d.parcelaDoItem(), contexto);
                    ultimaDoItem.put(d.itemId(), d.parcelaDoItem());
                    porItem.merge(d.itemId(), d.valorCentavos(), Long::sum);
                }
            }
            plano.forEach(venc -> venc.divisao()
                    .forEach(d -> assertEquals(ultimaDoItem.get(d.itemId()), d.parcelasDoItem(), contexto)));
            v.itens().stream().filter(i -> !i.convenio() && i.liquidoCentavos() > 0)
                    .forEach(i -> assertEquals(i.liquidoCentavos(), porItem.get(i.id()), contexto));
            assertTrue(quantidadeDeContas(plano) <= porItem.size() + plano.size() - 1, contexto);
        }
        assertTrue(comContas > 15_000, "casos com contas: " + comContas);
    }
}
