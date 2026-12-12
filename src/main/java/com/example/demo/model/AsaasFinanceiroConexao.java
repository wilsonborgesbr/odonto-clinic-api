package com.example.demo.model;

import com.example.demo.enums.AmbienteAsaasEnum;
import com.example.demo.enums.SyncStatusAsaasEnum;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;
import lombok.ToString;
import org.springframework.data.annotation.Id;
import org.springframework.data.annotation.Version;
import org.springframework.data.mongodb.core.index.Indexed;
import org.springframework.data.mongodb.core.mapping.Document;

import java.time.LocalDateTime;
import java.util.List;

/**
 * Conta Asaas da própria clínica (cobrança dos pacientes). Nada a ver com a assinatura do Bokka.
 * Chave de API e token do webhook ficam cifrados (AES-256-GCM, chave só no ambiente); nunca saem do backend.
 * Ao desconectar, os segredos são apagados e o documento fica como histórico.
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@Document(collection = "asaas_financeiro_conexoes")
public class AsaasFinanceiroConexao {

    @Id
    private String id;

    @Indexed(name = "clinica_unique", unique = true)
    private String clinicaId;

    @Version
    private Long versao;

    private AmbienteAsaasEnum ambiente;

    @ToString.Exclude
    private String apiKeyEncrypted;

    private String apiKeyUltimos4;

    private String webhookIdAsaas;

    /** Eventos que o webhook desta clínica assina no Asaas; nulo nas conexões de antes deste campo. */
    private List<String> webhookEventos;

    @ToString.Exclude
    private String webhookTokenEncrypted;

    private String contaNome;

    /** Situação cadastral geral da conta no Asaas (PENDING, AWAITING_APPROVAL, APPROVED, REJECTED). */
    private String contaStatusKyc;

    /** Município da conta atendido para NFS-e pelo Asaas; nulo quando não deu para saber. */
    private Boolean municipioIntegrado;

    private SyncStatusAsaasEnum syncStatus;

    private String conectadoPorUserId;

    private LocalDateTime conectadoEm;

    private String desconectadoPorUserId;

    private LocalDateTime desconectadoEm;

    private LocalDateTime createdAt;

    private LocalDateTime updatedAt;

    public boolean conectada() {
        return syncStatus != null && syncStatus != SyncStatusAsaasEnum.DESCONECTADO && apiKeyEncrypted != null;
    }
}
