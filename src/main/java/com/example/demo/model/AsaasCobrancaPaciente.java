package com.example.demo.model;

import com.example.demo.enums.StatusCobrancaAsaasEnum;
import com.example.demo.enums.TipoCobrancaAsaasEnum;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;
import org.springframework.data.annotation.Id;
import org.springframework.data.annotation.Version;
import org.springframework.data.mongodb.core.index.CompoundIndex;
import org.springframework.data.mongodb.core.mapping.Document;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;

/** Cobrança de paciente criada pelo Bokka na conta Asaas da clínica, sempre a partir de uma conta a receber. */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@Document(collection = "asaas_cobrancas_pacientes")
@CompoundIndex(name = "clinica_pagamento_unique", def = "{'clinicaId': 1, 'asaasPaymentId': 1}", unique = true,
        partialFilter = "{'asaasPaymentId': {$type: 'string'}}")
@CompoundIndex(name = "clinica_conta_aberta_unique", def = "{'clinicaId': 1, 'contaReceberId': 1}", unique = true,
        partialFilter = "{'aberta': true}")
@CompoundIndex(name = "clinica_conta_recentes", def = "{'clinicaId': 1, 'contaReceberId': 1, 'createdAt': -1}")
public class AsaasCobrancaPaciente {

    @Id
    private String id;

    @Version
    private Long versao;

    private String clinicaId;
    private String contaReceberId;
    private String pacienteId;
    private String asaasCustomerId;
    private String asaasPaymentId;
    private TipoCobrancaAsaasEnum tipo;
    private StatusCobrancaAsaasEnum status;
    /** Espelho de status.aberta(), para o índice único parcial. */
    private Boolean aberta;
    private BigDecimal valor;
    private BigDecimal valorLiquido;
    private BigDecimal taxaAsaas;
    private LocalDate vencimento;
    private LocalDate pagoEm;
    /** Dia em que o Asaas prevê liberar o dinheiro (cartão: cerca de 32 dias). Só enquanto CONFIRMADA; recebeu, fica nulo. */
    private LocalDate creditoPrevistoEm;
    private String invoiceUrl;
    private String bankSlipUrl;
    /** Quanto este pagamento somou na conta a receber (para desfazer no estorno). */
    private BigDecimal valorBaixado;
    /**
     * Pago no Asaas com a conta já quitada por outro meio, ou pago a mais que o saldo da conta: a tela avisa. Nada além do
     * saldo é somado; o que sobrou fica em {@code valorExcedente}.
     */
    private Boolean pagamentoEmDuplicidade;
    /** Parte do pagamento que não coube no saldo da conta (a devolver ao paciente). */
    private BigDecimal valorExcedente;
    /** Total já devolvido ao paciente em estornos parciais. */
    private BigDecimal valorDevolvido;
    /** Cancelada no Asaas pelo Bokka porque a conta foi recebida ou cancelada por fora do Asaas. */
    private Boolean canceladaPeloBokka;
    private String criadaPorUserId;
    private LocalDateTime createdAt;
    private LocalDateTime updatedAt;

    public void mudarStatus(StatusCobrancaAsaasEnum novo) {
        this.status = novo;
        this.aberta = novo.aberta();
    }
}
