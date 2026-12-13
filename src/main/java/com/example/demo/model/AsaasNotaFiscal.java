package com.example.demo.model;

import com.example.demo.enums.OrigemNotaFiscalAsaasEnum;
import com.example.demo.enums.StatusNotaFiscalAsaasEnum;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;
import lombok.ToString;
import org.springframework.data.annotation.Id;
import org.springframework.data.annotation.Version;
import org.springframework.data.mongodb.core.index.CompoundIndex;
import org.springframework.data.mongodb.core.mapping.Document;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;

/**
 * NFS-e emitida pelo Asaas da clínica para uma conta a receber. O índice único parcial (clinicaId, contaReceberId,
 * ativa) impede duas notas valendo para a mesma conta (clique duplo, duas abas); cancelada e com erro liberam outra.
 * Nunca guarda dado clínico: a descrição é o texto administrativo enviado ao Asaas.
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@Document(collection = "asaas_notas_fiscais")
@CompoundIndex(name = "clinica_invoice_unique", def = "{'clinicaId': 1, 'asaasInvoiceId': 1}", unique = true,
        partialFilter = "{'asaasInvoiceId': {$type: 'string'}}")
@CompoundIndex(name = "clinica_conta_ativa_unique", def = "{'clinicaId': 1, 'contaReceberId': 1}", unique = true,
        partialFilter = "{'ativa': true}")
@CompoundIndex(name = "clinica_conta_recentes", def = "{'clinicaId': 1, 'contaReceberId': 1, 'createdAt': -1}")
@CompoundIndex(name = "clinica_paciente_recentes", def = "{'clinicaId': 1, 'pacienteId': 1, 'createdAt': -1}")
@CompoundIndex(name = "clinica_recentes", def = "{'clinicaId': 1, 'createdAt': -1}")
public class AsaasNotaFiscal {

    /** Alerta de pagamento desfeito depois da nota autorizada: a clínica decide se cancela (nunca automático). */
    public enum Alerta { ESTORNO, CHARGEBACK }

    @Id
    private String id;

    @Version
    private Long versao;

    private String clinicaId;
    private String contaReceberId;
    private String pacienteId;

    private OrigemNotaFiscalAsaasEnum origem;
    private StatusNotaFiscalAsaasEnum status;
    /** Espelho de status.ativa(), para o índice único parcial. */
    private Boolean ativa;

    private String asaasInvoiceId;
    /** Só na nota vinculada à cobrança. */
    private String asaasPaymentId;
    private String asaasCustomerId;

    private BigDecimal valor;
    private LocalDate dataCompetencia;
    private String descricao;

    private String numero;
    private String codigoVerificacao;
    private String rpsSerie;
    private String rpsNumero;
    private String pdfUrl;
    private String xmlUrl;

    /** Mensagem da prefeitura (statusDescription) sem números de documento. Nunca vai para o log. */
    @ToString.Exclude
    private String mensagemPrefeitura;
    private String ultimoEventoAsaas;

    private Alerta alerta;
    private LocalDateTime alertaEm;

    private String emitidaPorUserId;
    private String emitidaPorNome;
    private LocalDateTime emitidaEm;
    private String canceladaPorUserId;
    private String canceladaPorNome;
    private LocalDateTime canceladaEm;

    private LocalDateTime createdAt;
    private LocalDateTime updatedAt;

    public void mudarStatus(StatusNotaFiscalAsaasEnum novo) {
        this.status = novo;
        this.ativa = novo.ativa();
    }
}
