package com.example.demo.enums;

/**
 * CRIANDO e INCERTA são internos: a reserva da conta enquanto o Asaas cria a cobrança, e a criação que caiu sem
 * resposta (o Asaas pode ter criado; a próxima tentativa procura antes de criar outra).
 *
 * <p>CONTESTADA é o chargeback do cartão em andamento: a baixa foi desfeita, mas, ao contrário de ESTORNADA, não é o fim.
 * Se a clínica ganhar a disputa, a cobrança volta a CONFIRMADA ou RECEBIDA e a baixa é refeita.
 */
public enum StatusCobrancaAsaasEnum {
    CRIANDO,
    INCERTA,
    PENDENTE,
    VENCIDA,
    CONFIRMADA,
    RECEBIDA,
    CONTESTADA,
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
