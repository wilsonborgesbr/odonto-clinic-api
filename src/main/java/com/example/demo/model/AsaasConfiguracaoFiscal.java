package com.example.demo.model;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;
import org.springframework.data.annotation.Id;
import org.springframework.data.annotation.Version;
import org.springframework.data.mongodb.core.index.Indexed;
import org.springframework.data.mongodb.core.mapping.Document;

import java.math.BigDecimal;
import java.time.LocalDateTime;

/**
 * Padrões de emissão de NFS-e da clínica (um documento por clínica). Só parâmetros operacionais: certificado,
 * senha e token da prefeitura ficam no painel do Asaas e nunca passam pelo Bokka. Alíquotas em percentual.
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@Document(collection = "asaas_configuracao_fiscal")
public class AsaasConfiguracaoFiscal {

    @Id
    private String id;

    @Indexed(name = "clinica_unique", unique = true)
    private String clinicaId;

    @Version
    private Long versao;

    /** Id do serviço na lista da prefeitura (GET /fiscalInfo/services); nulo quando o código é informado à mão. */
    private String servicoMunicipalId;
    /** Código informado à mão (Portal Nacional ou município sem lista). */
    private String servicoMunicipalCodigo;
    private String servicoMunicipalNome;

    private BigDecimal iss;
    private BigDecimal pis;
    private BigDecimal cofins;
    private BigDecimal csll;
    private BigDecimal inss;
    private BigDecimal ir;
    private Boolean reterIss;

    /** Texto administrativo genérico: nunca procedimento, dente ou diagnóstico. */
    private String descricaoPadrao;

    /** Último valor lido do Asaas: a prefeitura aceita cancelar a nota pela API. */
    private Boolean suportaCancelamento;

    private String atualizadoPorUserId;
    private String atualizadoPorNome;
    private LocalDateTime createdAt;
    private LocalDateTime updatedAt;

    public boolean completa() {
        return servicoMunicipalNome != null && (servicoMunicipalId != null || servicoMunicipalCodigo != null)
                && iss != null && reterIss != null && descricaoPadrao != null;
    }
}
