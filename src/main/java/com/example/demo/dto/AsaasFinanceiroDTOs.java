package com.example.demo.dto;

import com.example.demo.enums.AmbienteAsaasEnum;
import com.example.demo.enums.SyncStatusAsaasEnum;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

import java.time.LocalDateTime;

/** Contratos da conexão da conta Asaas da clínica. A chave só entra; nunca sai (só os 4 últimos caracteres). */
public final class AsaasFinanceiroDTOs {

    private AsaasFinanceiroDTOs() {}

    /** O toString não mostra a chave, para ela não parar em log por engano. */
    public record ConectarRequest(
            @NotBlank(message = "Cole a chave de API do Asaas.")
            @Size(min = 20, max = 500, message = "Chave de API do Asaas com tamanho inválido.")
            String apiKey) {

        @Override
        public String toString() {
            return "ConectarRequest[apiKey=***]";
        }
    }

    /**
     * Situação da conexão. Campos da conta (nome, KYC, município) são os últimos conhecidos; {@code asaasRespondeu}
     * diz se acabaram de ser confirmados no Asaas. {@code aviso} traz o que o dono precisa fazer, quando há.
     */
    public record StatusResponse(
            boolean conectado,
            AmbienteAsaasEnum ambiente,
            String apiKeyUltimos4,
            String contaNome,
            String contaStatusKyc,
            Boolean municipioIntegrado,
            SyncStatusAsaasEnum syncStatus,
            LocalDateTime conectadoEm,
            LocalDateTime desconectadoEm,
            boolean asaasRespondeu,
            String aviso) {}
}
