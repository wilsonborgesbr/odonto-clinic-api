package com.example.demo.dto;

import com.example.demo.enums.StatusCobrancaAsaasEnum;
import com.example.demo.enums.TipoCobrancaAsaasEnum;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;

public final class CobrancaAsaasDTOs {

    private CobrancaAsaasDTOs() {
    }

    /** Vencimento opcional: sem ele vale o da conta (ou hoje, se já passou). */
    public record GerarCobrancaRequest(
            @NotBlank(message = "Informe a conta a receber.") String contaReceberId,
            @NotNull(message = "Escolha Pix ou boleto.") TipoCobrancaAsaasEnum tipo,
            LocalDate vencimento) {}

    public record Pix(String copiaECola, String qrCodeBase64, LocalDateTime expiraEm) {}

    public record Boleto(String linhaDigitavel, String codigoBarras) {}

    /**
     * {@code pix}/{@code boleto} só vêm com a cobrança em aberto e o Asaas respondendo; senão ficam nulos e a tela usa
     * {@code linkPagamento} (página do Asaas com Pix e boleto).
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
            LocalDateTime criadaEm) {}
}
