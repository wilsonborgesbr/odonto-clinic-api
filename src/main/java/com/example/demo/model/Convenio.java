package com.example.demo.model;

import com.fasterxml.jackson.annotation.JsonProperty;
import java.time.LocalDate;
import java.util.ArrayList;

import com.example.demo.enums.NomeProcedimentoEnum;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;
import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.index.CompoundIndex;
import org.springframework.data.mongodb.core.index.Indexed;
import org.springframework.data.mongodb.core.mapping.Document;

import java.time.LocalDateTime;
import java.util.List;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@Document(collection = "convenios")
@CompoundIndex(
        name = "clinica_cnpj_unique",
        def = "{'clinicaId': 1, 'cnpj': 1}",
        unique = true,
        partialFilter = "{'cnpj': {$type: 'string', $gt: ''}}"
)
public class Convenio {

    @Id
    private String id;

    @Indexed
    private String clinicaId;

    private String nome;

    private String cnpj;

    private String registroANS;
    private String telefone;
    private String email;
    private String website;
    private String nomeContato;
    private Endereco endereco;
    private String tabelaDePrecos;

    /** Tabela de preços por procedimento; muda só por /tabela-valores (fora do POST e do PUT do convênio). */
    @JsonProperty(access = JsonProperty.Access.READ_ONLY)
    private List<ItemTabelaConvenio> tabelaValores;

    @JsonProperty(access = JsonProperty.Access.READ_ONLY)
    private LocalDate tabelaVigenteDesde;

    /** Quem gravou a tabela atual (nome) e quando; nulos nas tabelas anteriores ao histórico. */
    @JsonProperty(access = JsonProperty.Access.READ_ONLY)
    private String tabelaAlteradaPor;

    @JsonProperty(access = JsonProperty.Access.READ_ONLY)
    private java.time.LocalDateTime tabelaAlteradaEm;

    public List<ItemTabelaConvenio> getTabelaValores() {
        return tabelaValores == null ? new ArrayList<>() : tabelaValores;
    }
    private List<NomeProcedimentoEnum> coberturas;
    private Double percentualCobertura;
    private Integer carenciaDias;

    /** Dias entre a realização do procedimento e o vencimento da conta do convênio; nulo vale 30. */
    @jakarta.validation.constraints.Min(value = 0, message = "O prazo de recebimento deve ser de 0 a 365 dias.")
    @jakarta.validation.constraints.Max(value = 365, message = "O prazo de recebimento deve ser de 0 a 365 dias.")
    private Integer prazoRecebimentoDias;

    public static final int PRAZO_PADRAO_DIAS = 30;

    public int prazoEmDias() {
        return prazoRecebimentoDias == null ? PRAZO_PADRAO_DIAS : prazoRecebimentoDias;
    }
    private String dataInicioContrato;
    private String dataFimContrato;
    private Integer limiteConsultasMes;
    private String observacoes;

    @Builder.Default
    private Boolean ativo = true;

    private LocalDateTime createdAt;
    private LocalDateTime updatedAt;
}
