package com.example.demo.util;

import java.math.BigDecimal;
import java.math.RoundingMode;

public final class Parcelamento {

    private Parcelamento() {}

    /**
     * Divide o total em parcelas de centavos inteiros cuja soma é exatamente o total.
     * As primeiras recebem total/N arredondado a 2 casas; a última absorve a diferença.
     */
    public static double[] dividir(double total, int parcelas) {
        if (parcelas < 1) {
            throw new IllegalArgumentException("parcelas deve ser >= 1");
        }
        BigDecimal valorTotal = BigDecimal.valueOf(total).setScale(2, RoundingMode.HALF_UP);
        BigDecimal n = BigDecimal.valueOf(parcelas);
        BigDecimal anteriores = BigDecimal.valueOf(parcelas - 1L);

        BigDecimal base = valorTotal.divide(n, 2, RoundingMode.HALF_UP);
        if (valorTotal.signum() > 0 && base.multiply(anteriores).compareTo(valorTotal) > 0) {
            // Total muito pequeno para N parcelas: arredonda para baixo e a última nunca fica negativa
            base = valorTotal.divide(n, 2, RoundingMode.DOWN);
        }
        BigDecimal ultima = valorTotal.subtract(base.multiply(anteriores));

        double[] valores = new double[parcelas];
        for (int i = 0; i < parcelas - 1; i++) {
            valores[i] = base.doubleValue();
        }
        valores[parcelas - 1] = ultima.doubleValue();
        return valores;
    }

    /** A parte da parcela {@code parcela} de {@code parcelas} num total em centavos; fora do intervalo, o total inteiro. */
    public static long parteEmCentavos(long totalCentavos, Integer parcelas, Integer parcela) {
        if (parcelas == null || parcela == null || parcelas < 2 || parcela < 1 || parcela > parcelas) {
            return totalCentavos;
        }
        return Math.round(dividir(totalCentavos / 100.0, parcelas)[parcela - 1] * 100);
    }
}
