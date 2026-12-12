package com.example.demo.dto;

import com.example.demo.enums.FormaPagamentoEnum;
import com.example.demo.enums.StatusCobrancaAsaasEnum;
import com.example.demo.enums.StatusFinanceiroEnum;
import com.example.demo.enums.TipoCobrancaAsaasEnum;
import com.example.demo.model.Recebimento;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;

public final class CobrancaAsaasDTOs {

    private CobrancaAsaasDTOs() {
    }

    /** Vencimento opcional: sem ele vale o da conta (ou hoje, se já passou). */
    public record GerarCobrancaRequest(
            @NotBlank(message = "Informe a conta a receber.") String contaReceberId,
            @NotNull(message = "Escolha Pix, boleto ou cartão de crédito.") TipoCobrancaAsaasEnum tipo,
            LocalDate vencimento) {}

    /** A cobrança mais recente de uma conta, sem os dados do Pix e do boleto (esses vêm no GET por conta). */
    public record ResumoCobranca(
            String id,
            TipoCobrancaAsaasEnum tipo,
            StatusCobrancaAsaasEnum status,
            BigDecimal valor,
            LocalDate vencimento,
            LocalDate pagoEm,
            String linkPagamento,
            boolean pagamentoEmDuplicidade,
            BigDecimal valorExcedente,
            boolean canceladaPeloBokka,
            LocalDate creditoPrevistoEm,
            BigDecimal valorDevolvido) {}

    /** Conta a receber do paciente com a cobrança Asaas mais recente ({@code cobranca} nula quando nunca houve). */
    public record ContaDoPaciente(
            String contaReceberId,
            String procedimentoId,
            String descricao,
            Double valorTotal,
            Double valorPago,
            Double saldo,
            LocalDate dataVencimento,
            LocalDate dataPagamento,
            StatusFinanceiroEnum status,
            Integer parcelaAtual,
            Integer numeroParcelas,
            ResumoCobranca cobranca,
            FormaPagamentoEnum formaPagamento,
            List<Recebimento> recebimentos) {}

    public record Pix(String copiaECola, String qrCodeBase64, LocalDateTime expiraEm) {}

    public record Boleto(String linhaDigitavel, String codigoBarras) {}

    /**
     * {@code pix}/{@code boleto} só vêm com a cobrança em aberto e o Asaas respondendo; senão ficam nulos e a tela usa
     * {@code linkPagamento} (página do Asaas). No cartão são sempre nulos: o paciente paga só pelo {@code linkPagamento}.
     */
    public record CobrancaResponse(
            String id,
            String contaReceberId,
            TipoCobrancaAsaasEnum tipo,
            StatusCobrancaAsaasEnum status,
            BigDecimal valor,
            BigDecimal valorLiquido,
            BigDecimal taxaAsaas,
            LocalDate vencimento,
            LocalDate pagoEm,
            String linkPagamento,
            String boletoUrl,
            Pix pix,
            Boleto boleto,
            boolean pagamentoEmDuplicidade,
            LocalDateTime criadaEm,
            BigDecimal valorExcedente,
            boolean canceladaPeloBokka,
            LocalDate creditoPrevistoEm,
            BigDecimal valorDevolvido) {}
}
