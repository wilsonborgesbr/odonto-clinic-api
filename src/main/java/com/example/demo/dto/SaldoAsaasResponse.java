package com.example.demo.dto;

import java.math.BigDecimal;
import java.time.LocalDateTime;

/**
 * Saldo da conta Asaas da clínica. {@code disponivel: false} quando não deu para consultar agora; {@code motivo} diz
 * por quê: SEM_CONEXAO, CHAVE_RECUSADA ou ASAAS_INDISPONIVEL. {@code consultadoEm} é quando o Asaas respondeu (o valor
 * fica guardado por até 60 s).
 */
public record SaldoAsaasResponse(boolean disponivel, BigDecimal saldo, LocalDateTime consultadoEm, String motivo) {

    public static final String SEM_CONEXAO = "SEM_CONEXAO";
    public static final String CHAVE_RECUSADA = "CHAVE_RECUSADA";
    public static final String ASAAS_INDISPONIVEL = "ASAAS_INDISPONIVEL";

    public static SaldoAsaasResponse de(BigDecimal saldo, LocalDateTime consultadoEm) {
        return new SaldoAsaasResponse(true, saldo, consultadoEm, null);
    }

    public static SaldoAsaasResponse indisponivel(String motivo) {
        return new SaldoAsaasResponse(false, null, null, motivo);
    }
}
