package com.example.demo.enums;

public enum StatusAssinaturaEnum {
    CORTESIA,
    TRIAL,
    TRIAL_EXPIRADO,
    ATIVA,
    INADIMPLENTE,
    SUSPENSA,
    CANCELAMENTO_AGENDADO,
    CANCELADA;

    public boolean bloqueiaAcesso() {
        return this == TRIAL_EXPIRADO || this == SUSPENSA || this == CANCELADA;
    }

    /** Teste grátis e cortesia não têm trava de capacidade nem de módulo. */
    public boolean semLimites() {
        return this == CORTESIA || this == TRIAL;
    }
}
