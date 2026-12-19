package com.example.demo.enums;

import java.math.BigDecimal;
import java.math.RoundingMode;

/** Fonte única de preços e limites: o frontend envia só {plano, ciclo}, nunca o valor. Limite nulo = ilimitado. */
public enum PlanoEnum {

    START("Start", new BigDecimal("69.90"), new BigDecimal("718.80"), 1, 2, false, false, false, false),
    PRO("Pro", new BigDecimal("119.90"), new BigDecimal("1198.80"), 3, 5, true, true, true, true),
    MASTER("Master", new BigDecimal("199.90"), new BigDecimal("2038.80"), null, null, true, true, true, true);

    private final String nome;
    private final BigDecimal valorMensal;
    private final BigDecimal valorAnual;
    private final Integer limiteDentistas;
    private final Integer limiteUsuarios;
    private final boolean estoque;
    private final boolean googleAgenda;
    private final boolean asaasFinanceiro;
    private final boolean relatoriosAvancados;

    PlanoEnum(String nome, BigDecimal valorMensal, BigDecimal valorAnual, Integer limiteDentistas,
              Integer limiteUsuarios, boolean estoque, boolean googleAgenda, boolean asaasFinanceiro,
              boolean relatoriosAvancados) {
        this.nome = nome;
        this.valorMensal = valorMensal;
        this.valorAnual = valorAnual;
        this.limiteDentistas = limiteDentistas;
        this.limiteUsuarios = limiteUsuarios;
        this.estoque = estoque;
        this.googleAgenda = googleAgenda;
        this.asaasFinanceiro = asaasFinanceiro;
        this.relatoriosAvancados = relatoriosAvancados;
    }

    public String nome() { return nome; }
    public BigDecimal valorMensal() { return valorMensal; }
    public BigDecimal valorAnual() { return valorAnual; }
    public Integer limiteDentistas() { return limiteDentistas; }
    public Integer limiteUsuarios() { return limiteUsuarios; }
    public boolean estoque() { return estoque; }
    public boolean googleAgenda() { return googleAgenda; }
    /** Conectar a conta Asaas da própria clínica (cobrança de pacientes). */
    public boolean asaasFinanceiro() { return asaasFinanceiro; }
    /** Emitir NFS-e: depende da conta Asaas da clínica, então segue a mesma régua (Pro e Master). */
    public boolean notaFiscal() { return asaasFinanceiro; }
    /** Relatórios avançados: DRE, fluxo de caixa detalhado e comparativo por dentista. Os essenciais são de todos os planos. */
    public boolean relatoriosAvancados() { return relatoriosAvancados; }

    public BigDecimal valor(CicloAssinaturaEnum ciclo) {
        return ciclo == CicloAssinaturaEnum.ANUAL ? valorAnual : valorMensal;
    }

    public BigDecimal equivalenteMensalNoAnual() {
        return valorAnual.divide(BigDecimal.valueOf(12), 2, RoundingMode.HALF_UP);
    }

    public BigDecimal economiaAnual() {
        return valorMensal.multiply(BigDecimal.valueOf(12)).subtract(valorAnual);
    }

    /** Plano seguinte, para a mensagem de limite atingido (nulo no Master). */
    public PlanoEnum proximo() {
        return this == START ? PRO : this == PRO ? MASTER : null;
    }
}
