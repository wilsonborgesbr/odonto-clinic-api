package com.example.demo.model;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;
import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.index.CompoundIndex;
import org.springframework.data.mongodb.core.mapping.Document;

import java.time.LocalDateTime;

/** Um registro por evento do Asaas de cada clínica: o índice único (clinicaId, eventId) barra a reentrega. */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@Document(collection = "asaas_financeiro_webhook_eventos")
@CompoundIndex(name = "clinica_evento_unique", def = "{'clinicaId': 1, 'eventId': 1}", unique = true)
public class AsaasFinanceiroWebhookEvento {

    public static final String PROCESSANDO = "PROCESSANDO";
    public static final String PROCESSADO = "PROCESSADO";
    public static final String IGNORADO_EVENTO_NAO_TRATADO = "IGNORADO_EVENTO_NAO_TRATADO";
    public static final String IGNORADO_COBRANCA_DESCONHECIDA = "IGNORADO_COBRANCA_DESCONHECIDA";
    public static final String IGNORADO_NOTA_DESCONHECIDA = "IGNORADO_NOTA_DESCONHECIDA";
    public static final String IGNORADO_FORA_DE_ORDEM = "IGNORADO_FORA_DE_ORDEM";
    public static final String ERRO = "ERRO";

    @Id
    private String id;

    private String clinicaId;
    private String eventId;
    private String eventType;
    private String asaasPaymentId;
    /** Só nos eventos de nota fiscal (INVOICE_*). */
    private String asaasInvoiceId;
    private String resultado;
    private String erroDetalhe;
    private LocalDateTime recebidoEm;
}
