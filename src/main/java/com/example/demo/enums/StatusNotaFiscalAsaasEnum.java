package com.example.demo.enums;

/**
 * Situação de uma NFS-e emitida pelo Asaas da clínica. {@code CRIANDO} e {@code INCERTA} são internos: a reserva antes
 * do pedido ao Asaas e o pedido que ficou sem resposta (procurar no Asaas antes de repetir, para nunca emitir duas).
 */
public enum StatusNotaFiscalAsaasEnum {
    CRIANDO,
    INCERTA,
    AGENDADA,
    SINCRONIZADA,
    AUTORIZADA,
    CANCELANDO,
    CANCELADA,
    CANCELAMENTO_RECUSADO,
    ERRO;

    /** Ativa impede outra nota na mesma conta. Cancelada e com erro liberam uma nova emissão. */
    public boolean ativa() {
        return this != CANCELADA && this != ERRO;
    }

    public boolean interna() {
        return this == CRIANDO || this == INCERTA;
    }

    /**
     * Transições aceitas (o webhook pode chegar repetido ou fora de ordem): nunca volta atrás. Reserva interna aceita
     * qualquer situação real; cancelada é final; a nota com erro pode ser reemitida pela clínica no painel do Asaas.
     */
    public boolean podeMudarPara(StatusNotaFiscalAsaasEnum novo) {
        if (novo == null || novo == this || novo.interna()) {
            return false;
        }
        return switch (this) {
            case CRIANDO, INCERTA -> true;
            case AGENDADA -> novo != CANCELAMENTO_RECUSADO;
            case SINCRONIZADA -> novo != AGENDADA && novo != CANCELAMENTO_RECUSADO;
            case AUTORIZADA -> novo == CANCELANDO || novo == CANCELADA || novo == CANCELAMENTO_RECUSADO;
            case CANCELANDO -> novo == CANCELADA || novo == CANCELAMENTO_RECUSADO;
            case CANCELAMENTO_RECUSADO -> novo == CANCELANDO || novo == CANCELADA;
            case ERRO -> novo == SINCRONIZADA || novo == AUTORIZADA;
            case CANCELADA -> false;
        };
    }

    /** Status da nota no Asaas; nulo quando desconhecido (campo novo do Asaas não muda a nota). */
    public static StatusNotaFiscalAsaasEnum doAsaas(String status) {
        if (status == null) return null;
        return switch (status) {
            case "SCHEDULED" -> AGENDADA;
            case "SYNCHRONIZED" -> SINCRONIZADA;
            case "AUTHORIZED" -> AUTORIZADA;
            case "PROCESSING_CANCELLATION" -> CANCELANDO;
            case "CANCELED" -> CANCELADA;
            case "CANCELLATION_DENIED" -> CANCELAMENTO_RECUSADO;
            case "ERROR" -> ERRO;
            default -> null;
        };
    }
}
