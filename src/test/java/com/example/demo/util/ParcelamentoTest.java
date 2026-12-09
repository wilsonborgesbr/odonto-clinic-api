package com.example.demo.util;

import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.Arrays;

import static org.junit.jupiter.api.Assertions.*;

class ParcelamentoTest {

    @Test
    void cemEmTres_FaltaUmCentavo_UltimaFicaComEle() {
        assertArrayEquals(new double[]{33.33, 33.33, 33.34}, Parcelamento.dividir(100.0, 3));
    }

    @Test
    void duzentosEmTres_SobraUmCentavo_UltimaFicaSemEle() {
        assertArrayEquals(new double[]{66.67, 66.67, 66.66}, Parcelamento.dividir(200.0, 3));
    }

    @Test
    void divisaoExata_TodasIguais() {
        assertArrayEquals(new double[]{100.0, 100.0, 100.0}, Parcelamento.dividir(300.0, 3));
        assertArrayEquals(new double[]{25.0, 25.0, 25.0, 25.0}, Parcelamento.dividir(100.0, 4));
    }

    @Test
    void umaParcela_EhOTotal() {
        assertArrayEquals(new double[]{99.99}, Parcelamento.dividir(99.99, 1));
    }

    @Test
    void variosCentavosDeDiferenca_TodosVaoNaUltima() {
        assertArrayEquals(new double[]{14.29, 14.29, 14.29, 14.29, 14.29, 14.29, 14.26}, Parcelamento.dividir(100.0, 7));
        assertArrayEquals(new double[]{8.33, 8.33, 8.33, 8.33, 8.33, 8.33, 8.33, 8.33, 8.33, 8.33, 8.33, 8.37},
                Parcelamento.dividir(100.0, 12));
    }

    @Test
    void totalMenorQueAsParcelas_UltimaNuncaFicaNegativa() {
        double[] valores = Parcelamento.dividir(0.05, 10);
        assertEquals(10, valores.length);
        assertTrue(Arrays.stream(valores).allMatch(v -> v >= 0), Arrays.toString(valores));
        assertEquals(new BigDecimal("0.05"), soma(valores));
        assertArrayEquals(new double[]{0.0, 0.0, 0.01}, Parcelamento.dividir(0.01, 3));
    }

    @Test
    void totalComMaisDeDuasCasas_ArredondaOTotalAntes() {
        double[] valores = Parcelamento.dividir(100.005, 3);
        assertEquals(new BigDecimal("100.01"), soma(valores));
        assertArrayEquals(new double[]{33.34, 33.34, 33.33}, valores);
    }

    @Test
    void aSomaBateSempreComOTotal_EsoAUltimaDifere() {
        for (int centavos = 1; centavos <= 200_000; centavos += 37) {
            double total = centavos / 100.0;
            for (int n = 1; n <= 24; n++) {
                double[] valores = Parcelamento.dividir(total, n);
                assertEquals(n, valores.length);
                assertEquals(BigDecimal.valueOf(centavos, 2), soma(valores), total + " em " + n);
                for (int i = 0; i < n; i++) {
                    assertTrue(BigDecimal.valueOf(valores[i]).stripTrailingZeros().scale() <= 2,
                            "centavos inteiros: " + total + " em " + n);
                    assertTrue(valores[i] >= 0, total + " em " + n);
                    if (i < n - 1) assertEquals(valores[0], valores[i], total + " em " + n);
                }
            }
        }
    }

    @Test
    void parcelasInvalidas() {
        assertThrows(IllegalArgumentException.class, () -> Parcelamento.dividir(100.0, 0));
    }

    private static BigDecimal soma(double[] valores) {
        return Arrays.stream(valores).mapToObj(BigDecimal::valueOf).reduce(BigDecimal.ZERO, BigDecimal::add).setScale(2);
    }
}
