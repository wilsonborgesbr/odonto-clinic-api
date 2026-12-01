package com.example.demo.enums;

import java.time.LocalDate;

public enum CicloAssinaturaEnum {

    MENSAL("MONTHLY", "Mensal"),
    ANUAL("YEARLY", "Anual");

    private final String cicloAsaas;
    private final String rotulo;

    CicloAssinaturaEnum(String cicloAsaas, String rotulo) {
        this.cicloAsaas = cicloAsaas;
        this.rotulo = rotulo;
    }

    public String cicloAsaas() {
        return cicloAsaas;
    }

    public String rotulo() {
        return rotulo;
    }

    /** Último dia coberto por um pagamento cuja data-base é {@code base}. */
    public LocalDate fimDoCiclo(LocalDate base) {
        return this == MENSAL ? base.plusMonths(1) : base.plusYears(1);
    }
}
