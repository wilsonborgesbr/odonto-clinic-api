package com.example.demo.enums;

/** De onde veio um recebimento da conta a receber. */
public enum OrigemRecebimentoEnum {
    /** Botão "Receber" (baixa manual), com a forma informada por quem registrou. */
    MANUAL,
    /** Conta marcada como paga na edição: o saldo é recebido com a forma de pagamento da própria conta. */
    EDICAO,
    /** Pagamento de uma cobrança Asaas (Pix ou boleto), registrado pelo webhook. */
    ASAAS
}
