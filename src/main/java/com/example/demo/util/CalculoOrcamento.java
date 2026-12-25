package com.example.demo.util;

import com.example.demo.enums.TipoDescontoEnum;
import com.example.demo.exception.CampoInvalidoException;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.stream.IntStream;

/** Regras de dinheiro do orçamento do paciente, em centavos (seção 4 de docs/plano-orcamento-paciente.md). */
public final class CalculoOrcamento {

    public static final int MAXIMO_DE_ITENS = 50;
    public static final long VALOR_MAXIMO_DO_ITEM = 10_000_000L;
    public static final int MAXIMO_DE_PARCELAS = 60;
    /** Percentual em centésimos de ponto: 5% = 500. */
    public static final long CEM_POR_CENTO = 10_000L;

    private CalculoOrcamento() {}

    public record Desconto(TipoDescontoEnum tipo, long valor) {}

    public record Item(String id, Long valorCentavos, boolean convenio) {}

    public record ItemCalculado(String id, long valorCentavos, long descontoCentavos, long liquidoCentavos, boolean convenio) {}

    /** Subtotal, desconto e total consideram só os itens particulares; os de convênio são somados à parte. */
    public record Valores(List<ItemCalculado> itens, long subtotalCentavos, long descontoCentavos, long totalCentavos,
                          long totalConvenioCentavos) {}

    public record Pagamento(long entradaCentavos, LocalDate vencimentoEntrada, int numeroParcelas, LocalDate primeiroVencimento) {}

    /**
     * A parte de um item num vencimento, ou seja, uma conta a receber. {@code parcelaDoItem} e {@code parcelasDoItem}
     * contam dentro do procedimento, a partir de 1.
     */
    public record Divisao(String itemId, long valorCentavos, int parcelaDoItem, int parcelasDoItem) {}

    /** {@code parcela} 0 é a entrada; {@code parcelas} é o número de parcelas do orçamento, sem contar a entrada. */
    public record Vencimento(int parcela, int parcelas, LocalDate vencimento, long valorCentavos, List<Divisao> divisao) {}

    /** @param desconto nulo quando não há desconto */
    public static Valores calcularValores(List<Item> itens, Desconto desconto) {
        conferirItens(itens);
        long subtotal = 0;
        long totalConvenio = 0;
        for (Item item : itens) {
            if (item.convenio()) {
                totalConvenio += item.valorCentavos();
            } else {
                subtotal += item.valorCentavos();
            }
        }
        long valorDoDesconto = valorDoDesconto(desconto, subtotal);
        long[] rateio = ratear(itens, valorDoDesconto, subtotal);

        List<ItemCalculado> calculados = new ArrayList<>(itens.size());
        for (int i = 0; i < itens.size(); i++) {
            Item item = itens.get(i);
            calculados.add(new ItemCalculado(item.id(), item.valorCentavos(), rateio[i], item.valorCentavos() - rateio[i],
                    item.convenio()));
        }
        return new Valores(List.copyOf(calculados), subtotal, valorDoDesconto, subtotal - valorDoDesconto, totalConvenio);
    }

    /**
     * Vencimentos e a divisão de cada um entre os procedimentos, em sequência: a entrada e as parcelas pagam o primeiro
     * item, depois o segundo, e assim por diante. Na aprovação parcial, recebe só os itens aprovados, com o desconto que
     * já tinham. Total do paciente zero não gera vencimento, e o pagamento é dispensado.
     */
    public static List<Vencimento> planejar(List<ItemCalculado> itens, Pagamento pagamento) {
        conferirCalculados(itens);
        List<ItemCalculado> aPagar = itens.stream().filter(i -> !i.convenio() && i.liquidoCentavos() > 0).toList();
        long total = aPagar.stream().mapToLong(ItemCalculado::liquidoCentavos).sum();
        if (total == 0) {
            return List.of();
        }
        conferirPagamento(pagamento, total);

        List<Prestacao> prestacoes = prestacoes(total, pagamento);
        List<List<Fatia>> fatias = distribuir(aPagar, prestacoes);
        int[] contasDoItem = new int[aPagar.size()];
        fatias.forEach(f -> f.forEach(fatia -> contasDoItem[fatia.item()]++));

        int[] numeroNoItem = new int[aPagar.size()];
        List<Vencimento> vencimentos = new ArrayList<>(prestacoes.size());
        for (int v = 0; v < prestacoes.size(); v++) {
            Prestacao prestacao = prestacoes.get(v);
            List<Divisao> divisao = new ArrayList<>();
            for (Fatia fatia : fatias.get(v)) {
                int item = fatia.item();
                divisao.add(new Divisao(aPagar.get(item).id(), fatia.valorCentavos(), ++numeroNoItem[item], contasDoItem[item]));
            }
            vencimentos.add(new Vencimento(prestacao.parcela(), pagamento.numeroParcelas(), prestacao.vencimento(),
                    prestacao.valorCentavos(), List.copyOf(divisao)));
        }
        return List.copyOf(vencimentos);
    }

    private record Prestacao(int parcela, LocalDate vencimento, long valorCentavos) {}

    /** O quanto de um vencimento vai para o item de índice {@code item}. */
    private record Fatia(int item, long valorCentavos) {}

    private static List<Prestacao> prestacoes(long total, Pagamento pagamento) {
        List<Prestacao> prestacoes = new ArrayList<>();
        if (pagamento.entradaCentavos() > 0) {
            prestacoes.add(new Prestacao(0, pagamento.vencimentoEntrada(), pagamento.entradaCentavos()));
        }
        long[] parcelas = dividirSaldo(total - pagamento.entradaCentavos(), pagamento.numeroParcelas());
        for (int i = 0; i < parcelas.length; i++) {
            prestacoes.add(new Prestacao(i + 1, pagamento.primeiroVencimento().plusMonths(i), parcelas[i]));
        }
        return prestacoes;
    }

    private static List<List<Fatia>> distribuir(List<ItemCalculado> itens, List<Prestacao> prestacoes) {
        List<List<Fatia>> fatias = new ArrayList<>(prestacoes.size());
        int item = 0;
        long faltaNoItem = itens.get(0).liquidoCentavos();
        for (Prestacao prestacao : prestacoes) {
            List<Fatia> doVencimento = new ArrayList<>();
            long resta = prestacao.valorCentavos();
            while (resta > 0) {
                if (faltaNoItem == 0) {
                    faltaNoItem = itens.get(++item).liquidoCentavos();
                }
                long parte = Math.min(resta, faltaNoItem);
                doVencimento.add(new Fatia(item, parte));
                resta -= parte;
                faltaNoItem -= parte;
            }
            fatias.add(doVencimento);
        }
        return fatias;
    }

    /** Usa a regra já aprovada de {@link Parcelamento#dividir}: a última parcela absorve a diferença. */
    private static long[] dividirSaldo(long saldo, int parcelas) {
        long[] centavos = new long[parcelas];
        double[] reais = Parcelamento.dividir(saldo / 100.0, parcelas);
        for (int i = 0; i < parcelas; i++) {
            centavos[i] = Math.round(reais[i] * 100);
            if (centavos[i] < 1) {
                throw invalido("pagamento.numeroParcelas",
                        "O saldo é pequeno para este número de parcelas. Reduza as parcelas.");
            }
        }
        return centavos;
    }

    private static long valorDoDesconto(Desconto desconto, long subtotal) {
        if (desconto == null) {
            return 0;
        }
        if (desconto.tipo() == null) {
            throw invalido("desconto.tipo", "Informe o tipo do desconto.");
        }
        if (desconto.valor() < 0) {
            throw invalido("desconto.valor", "O desconto não pode ser negativo.");
        }
        if (desconto.tipo() == TipoDescontoEnum.PERCENTUAL) {
            if (desconto.valor() > CEM_POR_CENTO) {
                throw invalido("desconto.valor", "O desconto não pode ser maior que o subtotal.");
            }
            // Meio centavo para cima
            return (subtotal * desconto.valor() + CEM_POR_CENTO / 2) / CEM_POR_CENTO;
        }
        if (desconto.valor() > subtotal) {
            throw invalido("desconto.valor", "O desconto não pode ser maior que o subtotal.");
        }
        return desconto.valor();
    }

    /**
     * Proporcional ao valor, arredondado para baixo; os centavos restantes vão para os itens com maior fração, na ordem
     * da lista em caso de empate.
     */
    private static long[] ratear(List<Item> itens, long desconto, long subtotal) {
        long[] rateio = new long[itens.size()];
        if (desconto == 0) {
            return rateio;
        }
        long[] fracao = new long[itens.size()];
        long restante = desconto;
        for (int i = 0; i < itens.size(); i++) {
            if (itens.get(i).convenio()) {
                continue;
            }
            long produto = desconto * itens.get(i).valorCentavos();
            rateio[i] = produto / subtotal;
            fracao[i] = produto % subtotal;
            restante -= rateio[i];
        }
        IntStream.range(0, itens.size()).boxed()
                .sorted(Comparator.<Integer>comparingLong(i -> fracao[i]).reversed())
                .limit(restante)
                .forEach(i -> rateio[i]++);
        return rateio;
    }

    private static void conferirItens(List<Item> itens) {
        conferirLista(itens);
        Set<String> ids = new HashSet<>();
        for (int i = 0; i < itens.size(); i++) {
            Item item = itens.get(i);
            if (item == null) {
                throw invalido("itens[" + i + "]", "Item inválido.");
            }
            conferirId(item.id(), i, ids);
            if (item.valorCentavos() == null || !dentroDoTeto(item.valorCentavos())) {
                throw invalido("itens[" + i + "].valorCentavos", "O valor deve ficar entre R$ 0,00 e R$ 100.000,00.");
            }
        }
    }

    /** Na aprovação os itens vêm do banco: os mesmos tetos garantem a soma e a divisão exatas. */
    private static void conferirCalculados(List<ItemCalculado> itens) {
        conferirLista(itens);
        Set<String> ids = new HashSet<>();
        for (int i = 0; i < itens.size(); i++) {
            ItemCalculado item = itens.get(i);
            if (item == null) {
                throw invalido("itens[" + i + "]", "Item inválido.");
            }
            conferirId(item.id(), i, ids);
            if (!dentroDoTeto(item.liquidoCentavos())) {
                throw invalido("itens[" + i + "].liquidoCentavos", "O valor deve ficar entre R$ 0,00 e R$ 100.000,00.");
            }
        }
    }

    private static void conferirLista(List<?> itens) {
        if (itens == null || itens.isEmpty()) {
            throw invalido("itens", "Informe ao menos um item.");
        }
        if (itens.size() > MAXIMO_DE_ITENS) {
            throw invalido("itens", "O orçamento aceita no máximo " + MAXIMO_DE_ITENS + " itens.");
        }
    }

    private static void conferirId(String id, int posicao, Set<String> vistos) {
        if (id == null || id.isBlank() || !vistos.add(id)) {
            throw invalido("itens[" + posicao + "].id", "Item sem identificação ou repetido.");
        }
    }

    private static boolean dentroDoTeto(long centavos) {
        return centavos >= 0 && centavos <= VALOR_MAXIMO_DO_ITEM;
    }

    private static CampoInvalidoException invalido(String campo, String mensagem) {
        return new CampoInvalidoException(campo, mensagem);
    }

    private static void conferirPagamento(Pagamento pagamento, long total) {
        if (pagamento == null) {
            throw invalido("pagamento", "Informe as condições de pagamento.");
        }
        if (pagamento.entradaCentavos() < 0) {
            throw invalido("pagamento.entradaCentavos", "A entrada não pode ser negativa.");
        }
        if (pagamento.entradaCentavos() >= total) {
            throw invalido("pagamento.entradaCentavos",
                    "A entrada deve ser menor que o total. Para pagamento único, use uma parcela sem entrada.");
        }
        if (pagamento.entradaCentavos() > 0 && pagamento.vencimentoEntrada() == null) {
            throw invalido("pagamento.vencimentoEntrada", "Informe o vencimento da entrada.");
        }
        if (pagamento.numeroParcelas() < 1 || pagamento.numeroParcelas() > MAXIMO_DE_PARCELAS) {
            throw invalido("pagamento.numeroParcelas", "O número de parcelas deve ficar entre 1 e " + MAXIMO_DE_PARCELAS + ".");
        }
        if (pagamento.primeiroVencimento() == null) {
            throw invalido("pagamento.primeiroVencimento", "Informe o primeiro vencimento.");
        }
    }
}
