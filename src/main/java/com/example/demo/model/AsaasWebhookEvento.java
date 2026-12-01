package com.example.demo.model;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;
import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.index.Indexed;
import org.springframework.data.mongodb.core.mapping.Document;

import java.time.LocalDateTime;

/** Um registro por evento recebido do Asaas: o índice único em {@code eventId} barra a reentrega. */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@Document(collection = "asaas_webhook_eventos")
public class AsaasWebhookEvento {

    public static final String PROCESSANDO = "PROCESSANDO";
    public static final String PROCESSADO = "PROCESSADO";
    public static final String IGNORADO_EVENTO_NAO_TRATADO = "IGNORADO_EVENTO_NAO_TRATADO";
    public static final String IGNORADO_FORA_DE_ORDEM = "IGNORADO_FORA_DE_ORDEM";
    public static final String IGNORADO_ASSINATURA_DESCONHECIDA = "IGNORADO_ASSINATURA_DESCONHECIDA";
    public static final String ERRO = "ERRO";

    @Id
    private String id;

    @Indexed(unique = true)
    private String eventId;

    private String eventType;

    @Indexed
    private String asaasPaymentId;

    @Indexed
    private String asaasSubscriptionId;

    @Indexed
    private String clinicaId;

    private String resultado;
    private String erroDetalhe;
    private LocalDateTime recebidoEm;
}
