package com.example.demo.model;

import com.example.demo.enums.CicloAssinaturaEnum;
import com.example.demo.enums.PlanoEnum;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;
import org.springframework.data.annotation.Id;
import org.springframework.data.annotation.Version;
import org.springframework.data.mongodb.core.index.Indexed;
import org.springframework.data.mongodb.core.mapping.Document;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.Set;

/** Cópia local de uma cobrança do Asaas: histórico de faturas e guarda contra webhook fora de ordem. */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@Document(collection = "asaas_cobrancas")
public class AsaasCobranca {

    public static final String PENDING = "PENDING";
    public static final String CONFIRMED = "CONFIRMED";
    public static final String RECEIVED = "RECEIVED";
    public static final String OVERDUE = "OVERDUE";
    public static final String REFUNDED = "REFUNDED";
    public static final String CHARGEBACK_REQUESTED = "CHARGEBACK_REQUESTED";
    public static final String DELETED = "DELETED";

    private static final Set<String> PAGAS = Set.of(CONFIRMED, RECEIVED);
    private static final Set<String> REVERTIDAS = Set.of(REFUNDED, CHARGEBACK_REQUESTED);

    @Id
    private String id;

    @Version
    private Long version;

    @Indexed
    private String clinicaId;

    @Indexed(unique = true)
    private String asaasPaymentId;

    @Indexed
    private String asaasSubscriptionId;

    private PlanoEnum plano;
    private CicloAssinaturaEnum ciclo;
    private BigDecimal valor;
    private String status;
    private String billingType;
    private LocalDate dueDate;
    private LocalDateTime paidAt;
    private String invoiceUrl;
    private String bankSlipUrl;

    private LocalDateTime createdAt;
    private LocalDateTime updatedAt;

    public boolean paga() {
        return status != null && PAGAS.contains(status);
    }

    public boolean revertida() {
        return status != null && REVERTIDAS.contains(status);
    }

    /** Ainda pode ser paga: sem status conhecido, aguardando ou vencida. */
    public boolean emAberto() {
        return status == null || PENDING.equals(status) || OVERDUE.equals(status);
    }
}
