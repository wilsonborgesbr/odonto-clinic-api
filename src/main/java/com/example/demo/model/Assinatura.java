package com.example.demo.model;

import com.example.demo.enums.CicloAssinaturaEnum;
import com.example.demo.enums.PlanoEnum;
import com.example.demo.enums.StatusAssinaturaEnum;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;
import org.springframework.data.annotation.Id;
import org.springframework.data.annotation.Version;
import org.springframework.data.mongodb.core.index.Indexed;
import org.springframework.data.mongodb.core.mapping.Document;

import java.time.LocalDate;
import java.time.LocalDateTime;

/** Assinatura do Bokka de uma clínica (uma por clínica). O bloqueio sai sempre de {@link #statusEfetivo}. */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@Document(collection = "assinaturas")
public class Assinatura {

    public static final int DIAS_TRIAL = 7;
    public static final int DIAS_CARENCIA = 5;

    @Id
    private String id;

    @Version
    private Long version;

    @Indexed(unique = true)
    private String clinicaId;

    private StatusAssinaturaEnum status;
    private PlanoEnum plano;
    private CicloAssinaturaEnum ciclo;

    private LocalDate trialInicio;
    private LocalDate trialFim;
    private LocalDate acessoPagoAte;
    private LocalDate atrasadoDesde;
    private LocalDateTime cancelamentoAgendadoEm;

    @Indexed
    private String asaasCustomerId;
    @Indexed
    private String asaasSubscriptionId;
    private String ultimoAsaasPaymentId;
    private String ultimaInvoiceUrl;
    private LocalDate proximoVencimento;
    private String billingTypeAtual;

    private DadosFaturamento dadosFaturamento;

    private CheckoutPendente assinaturaPendenteTroca;

    private LocalDateTime createdAt;
    private LocalDateTime updatedAt;

    public StatusAssinaturaEnum statusEfetivo(LocalDate hoje) {
        if (status == null) {
            return StatusAssinaturaEnum.CORTESIA;
        }
        return switch (status) {
            case TRIAL -> trialFim == null || hoje.isAfter(trialFim)
                    ? StatusAssinaturaEnum.TRIAL_EXPIRADO : StatusAssinaturaEnum.TRIAL;
            case INADIMPLENTE -> atrasadoDesde != null && hoje.isAfter(atrasadoDesde.plusDays(DIAS_CARENCIA))
                    ? StatusAssinaturaEnum.SUSPENSA : StatusAssinaturaEnum.INADIMPLENTE;
            case CANCELAMENTO_AGENDADO -> acessoPagoAte == null || hoje.isAfter(acessoPagoAte)
                    ? StatusAssinaturaEnum.CANCELADA : StatusAssinaturaEnum.CANCELAMENTO_AGENDADO;
            default -> status;
        };
    }

    public boolean bloqueiaAcesso(LocalDate hoje) {
        return statusEfetivo(hoje).bloqueiaAcesso();
    }

    public static Assinatura cortesia(String clinicaId) {
        return Assinatura.builder().clinicaId(clinicaId).status(StatusAssinaturaEnum.CORTESIA).build();
    }

    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    public static class DadosFaturamento {
        private String nome;
        private String cpfCnpj;
        private String email;
        private String telefone;
    }

    /** Checkout aberto e ainda não pago: só vira a assinatura oficial no webhook de confirmação. */
    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    public static class CheckoutPendente {
        @Indexed(sparse = true)
        private String asaasSubscriptionId;
        private PlanoEnum plano;
        private CicloAssinaturaEnum ciclo;
        private String asaasPaymentId;
        private String invoiceUrl;
        private java.math.BigDecimal valor;
        private LocalDate vencimento;
        private LocalDateTime criadaEm;
    }
}
