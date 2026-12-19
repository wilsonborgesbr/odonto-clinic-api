package com.example.demo.dto;

import com.example.demo.enums.CicloAssinaturaEnum;
import com.example.demo.enums.PlanoEnum;
import com.example.demo.enums.StatusAssinaturaEnum;
import com.example.demo.model.AsaasCobranca;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;

public final class AssinaturaDTOs {

    private AssinaturaDTOs() {}

    /** Preço nunca vem do cliente: só plano e ciclo; o valor sai do {@link PlanoEnum}. */
    public record AssinarRequest(
            @NotNull(message = "Escolha um plano.") PlanoEnum plano,
            @NotNull(message = "Escolha o ciclo de cobrança.") CicloAssinaturaEnum ciclo,
            @NotBlank(message = "Informe o nome ou a razão social para a cobrança.")
            @Size(max = 120, message = "Nome muito longo. Use até 120 caracteres.") String nome,
            @NotBlank(message = "Informe o CPF ou CNPJ para a cobrança.") String cpfCnpj,
            @NotBlank(message = "Informe o e-mail para a cobrança.")
            @Email(message = "E-mail inválido.")
            @Size(max = 120, message = "E-mail muito longo. Use até 120 caracteres.") String email,
            String telefone) {}

    public record CheckoutResponse(String subscriptionId, String paymentId, String invoiceUrl, BigDecimal valor,
                                   LocalDate vencimento, PlanoEnum plano, CicloAssinaturaEnum ciclo) {}

    public record ResumoResponse(
            StatusAssinaturaEnum status,
            boolean bloqueada,
            PlanoEnum plano,
            CicloAssinaturaEnum ciclo,
            LocalDate trialFim,
            Long diasRestantesTrial,
            LocalDate acessoPagoAte,
            LocalDate atrasadoDesde,
            Long diasRestantesCarencia,
            LocalDate proximoVencimento,
            String ultimaInvoiceUrl,
            boolean podeGerenciar) {}

    public record PlanoResponse(PlanoEnum plano, String nome, BigDecimal valorMensal, BigDecimal valorAnual,
                                BigDecimal equivalenteMensalAnual, BigDecimal economiaAnual, Integer limiteDentistas,
                                Integer limiteUsuarios, boolean estoque, boolean googleAgenda,
                                boolean asaasFinanceiro, boolean relatoriosAvancados) {
        public static PlanoResponse de(PlanoEnum p) {
            return new PlanoResponse(p, p.nome(), p.valorMensal(), p.valorAnual(), p.equivalenteMensalNoAnual(),
                    p.economiaAnual(), p.limiteDentistas(), p.limiteUsuarios(), p.estoque(), p.googleAgenda(),
                    p.asaasFinanceiro(), p.relatoriosAvancados());
        }
    }

    public record FaturaResponse(String id, PlanoEnum plano, CicloAssinaturaEnum ciclo, BigDecimal valor, String status,
                                 String billingType, LocalDate dueDate, LocalDateTime paidAt, String invoiceUrl) {
        public static FaturaResponse de(AsaasCobranca c) {
            return new FaturaResponse(c.getAsaasPaymentId(), c.getPlano(), c.getCiclo(), c.getValor(), c.getStatus(),
                    c.getBillingType(), c.getDueDate(), c.getPaidAt(), c.getInvoiceUrl());
        }
    }

    /**
     * Como pagar uma fatura em aberto sem sair do Bokka. {@code pix} e {@code boleto} vêm nulos quando o Asaas não
     * oferece aquela forma para a cobrança; cartão (e qualquer outra forma) segue pelo {@code invoiceUrl}.
     */
    public record DadosPagamentoResponse(String id, BigDecimal valor, String status, LocalDate dueDate, String invoiceUrl,
                                         Pix pix, Boleto boleto) {}

    public record Pix(String encodedImage, String payload, LocalDateTime expirationDate) {}

    public record Boleto(String identificationField, String barCode, String nossoNumero, String bankSlipUrl) {}
}
