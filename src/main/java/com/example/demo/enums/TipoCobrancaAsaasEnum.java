package com.example.demo.enums;

/**
 * Forma de pagamento da cobrança no Asaas (o nome é o billingType da API). No cartão, o paciente digita os dados só na
 * página do Asaas: nada do cartão passa pelo Bokka.
 */
public enum TipoCobrancaAsaasEnum {
    PIX,
    BOLETO,
    CREDIT_CARD
}
