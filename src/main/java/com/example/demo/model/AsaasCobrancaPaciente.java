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
    private String invoiceUrl;
    private String bankSlipUrl;
    /** Quanto este pagamento somou na conta a receber (para desfazer no estorno). */
    private BigDecimal valorBaixado;
    /** Pago no Asaas com a conta já quitada por outro meio: a tela avisa, nada é somado. */
    private Boolean pagamentoEmDuplicidade;
    private String criadaPorUserId;
    private LocalDateTime createdAt;
    private LocalDateTime updatedAt;

    public void mudarStatus(StatusCobrancaAsaasEnum novo) {
        this.status = novo;
        this.aberta = novo.aberta();
    }
}
