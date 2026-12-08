package com.example.demo.enums;

/**
 * CRIANDO e INCERTA são internos: a reserva da conta enquanto o Asaas cria a cobrança, e a criação que caiu sem
 * resposta (o Asaas pode ter criado; a próxima tentativa procura antes de criar outra).
 */
public enum StatusCobrancaAsaasEnum {
    CRIANDO,
    INCERTA,
    PENDENTE,
    VENCIDA,
    CONFIRMADA,
    RECEBIDA,
    ESTORNADA,
    REMOVIDA;

    /** Ocupa a conta a receber: enquanto houver uma assim, não nasce outra cobrança para a mesma conta. */
    public boolean aberta() {
        return this == CRIANDO || this == INCERTA || this == PENDENTE || this == VENCIDA;
    }

    public boolean paga() {
        return this == CONFIRMADA || this == RECEBIDA;
    }

    public boolean interna() {
        return this == CRIANDO || this == INCERTA;
    }
}
