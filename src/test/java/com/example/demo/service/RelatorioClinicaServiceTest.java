package com.example.demo.service;

import com.example.demo.dto.RelatorioDTOs.ItemEstoque;
import com.example.demo.model.Estoque;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/** Regras puras do relatório de estoque: valor imobilizado em centavos exatos e ordem da lista abaixo do mínimo. */
class RelatorioClinicaServiceTest {

    private static BigDecimal valor(Double valorCompra, Integer quantidade) {
        return RelatorioClinicaService.valorImobilizado(Estoque.builder().valorCompra(valorCompra).quantidadeAtual(quantidade).build());
    }

    @Test
    void valorImobilizado_ArredondaOValorUnitarioPelaFormaDecimal_MeioParaCima() {
        assertEquals(new BigDecimal("1.01"), valor(1.005, 1), "1,005 em double é 1,00499...; pela forma decimal vira 1,01");
        assertEquals(new BigDecimal("3.03"), valor(1.005, 3), "arredonda o unitário antes de multiplicar");
        assertEquals(new BigDecimal("0.29"), valor(0.29, 1));
        assertEquals(new BigDecimal("2.68"), valor(2.675, 1));
        assertEquals(new BigDecimal("1.00"), valor(1.004, 1));
        assertEquals(new BigDecimal("12.50"), valor(1.25, 10));
    }

    @Test
    void valorImobilizado_SemEstouroComValoresGrandes() {
        assertEquals(new BigDecimal("2147483647000000000.00"), valor(1e9, Integer.MAX_VALUE));
    }

    @Test
    void valorImobilizado_NulosNegativosENaoFinitosSaoZero_SempreComDuasCasas() {
        for (BigDecimal v : List.of(valor(null, 5), valor(10.0, null), valor(10.0, -3), valor(-2.5, 4), valor(Double.NaN, 1),
                valor(Double.POSITIVE_INFINITY, 1), valor(0.0, 9))) {
            assertEquals(new BigDecimal("0.00"), v);
        }
        assertEquals(2, valor(7.0, 1).scale());
    }

    private static ItemEstoque item(String id, String nome, Integer atual, Integer minimo) {
        return new ItemEstoque(id, nome, null, atual, minimo, null, null, null, null);
    }

    @Test
    void abaixoDoMinimo_MenorProporcaoPrimeiro_SemMinimoContaZero_EmpatePeloNomeEmPortugues() {
        List<ItemEstoque> itens = new ArrayList<>(List.of(
                item("1b", "Luva M", 5, 10),
                item("1", "Luva M", 5, 10),
                item("2", "seringa", 0, 0),
                item("3", "Álcool 70%", 0, 50),
                item("4", "agulha", 0, null),
                item("5", "Broca", -2, 10),
                item("6", "Gaze", 3, 4),
                item("7", null, 0, 20),
                item("0", "Algodão", 0, 30),
                item("9", "algodão", 0, 30)));
        itens.sort(Comparator.comparing(RelatorioClinicaService::proporcao).thenComparing(RelatorioClinicaService.peloNome()));
        assertEquals(List.of("5", "4", "3", "0", "9", "2", "7", "1", "1b", "6"), itens.stream().map(ItemEstoque::id).toList());
    }
}
