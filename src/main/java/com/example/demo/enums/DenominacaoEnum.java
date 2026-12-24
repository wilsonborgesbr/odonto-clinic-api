package com.example.demo.enums;

/**
 * Como o estabelecimento é chamado nos textos. Cada frase já vem com artigo e concordância do termo, para nunca
 * sair "a consultório" ou "consultório criada" (docs/contrato-perfil-clinica.md).
 */
public enum DenominacaoEnum {
    CLINICA("clínica", true),
    CONSULTORIO("consultório", false);

    private final String termo;
    private final boolean feminino;

    DenominacaoEnum(String termo, boolean feminino) {
        this.termo = termo;
        this.feminino = feminino;
    }

    /** "clínica" / "consultório" */
    public String termo() {
        return termo;
    }

    /** "a clínica" / "o consultório" */
    public String a() {
        return (feminino ? "a " : "o ") + termo;
    }

    /** "A clínica" / "O consultório" */
    public String aMaiusculo() {
        return (feminino ? "A " : "O ") + termo;
    }

    /** "da clínica" / "do consultório" */
    public String da() {
        return (feminino ? "da " : "do ") + termo;
    }

    /** "na clínica" / "no consultório" */
    public String na() {
        return (feminino ? "na " : "no ") + termo;
    }

    /** "à clínica" / "ao consultório" */
    public String ao() {
        return (feminino ? "à " : "ao ") + termo;
    }

    /** "pela clínica" / "pelo consultório" */
    public String pela() {
        return (feminino ? "pela " : "pelo ") + termo;
    }

    /** "esta clínica" / "este consultório" */
    public String esta() {
        return (feminino ? "esta " : "este ") + termo;
    }

    /** "nesta clínica" / "neste consultório" */
    public String nesta() {
        return (feminino ? "nesta " : "neste ") + termo;
    }

    /** "desta clínica" / "deste consultório" */
    public String desta() {
        return (feminino ? "desta " : "deste ") + termo;
    }

    /** "uma clínica" / "um consultório" */
    public String uma() {
        return (feminino ? "uma " : "um ") + termo;
    }

    /** "criada" / "criado" */
    public String criada() {
        return feminino ? "criada" : "criado";
    }

    /** "apta" / "apto" */
    public String apta() {
        return feminino ? "apta" : "apto";
    }

    /** Valor do pedido: nulo ou vazio é ausente; texto fora dos dois valores lança IllegalArgumentException. */
    public static DenominacaoEnum doPedido(String valor) {
        if (valor == null || valor.isBlank()) {
            return null;
        }
        return valueOf(valor.trim());
    }
}
