package com.example.demo.model;

import com.example.demo.enums.OrigemPercentualEnum;
import com.example.demo.util.Parcelamento;
import com.fasterxml.jackson.annotation.JsonIgnore;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.example.demo.enums.FormaPagamentoEnum;
import com.example.demo.enums.StatusFinanceiroEnum;
import com.example.demo.enums.TipoPagamentoProcedimentoEnum;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;
import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.index.Indexed;
import org.springframework.data.mongodb.core.mapping.Document;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@Document(collection = "contas_receber")
public class ContaReceber {

    @Id
    private String id;

    @Indexed
    private String clinicaId;

    @NotBlank(message = "ID do paciente é obrigatório")
    @Indexed
    private String pacienteId;

    private String procedimentoId; // Opcional

    @NotBlank(message = "Descrição é obrigatória")
    private String descricao;

    @NotNull(message = "Valor total é obrigatório")
    private Double valorTotal;

    @Builder.Default
    private Double valorPago = 0.0;

    @NotNull(message = "Forma de pagamento é obrigatória")
    private FormaPagamentoEnum formaPagamento;

    private TipoPagamentoProcedimentoEnum tipoPagamento;

    // Ordem da parcela dentro do plano (1..N), apenas informativo
    private Integer parcelaAtual;

    @Builder.Default
    private Integer numeroParcelas = 1;

    @NotNull(message = "Data de vencimento é obrigatória")
    private LocalDate dataVencimento;

    private LocalDate dataPagamento; // Preenchido automaticamente ao quitar

    @NotNull(message = "Status é obrigatório")
    @Builder.Default
    private StatusFinanceiroEnum status = StatusFinanceiroEnum.PENDENTE;

    private String observacoes;
    /** Dentista a quem a receita é atribuída. Contas antigas podem não ter: ficam em "Sem dentista vinculado". */
    private String dentistaId;
    /** Conta paga pela operadora do convênio, não pelo paciente: sem cobrança Asaas e fora da inadimplência do paciente. */
    private String convenioId;
    /** O que a operadora deixou de pagar e foi baixado como glosa na baixa em lote. */
    @JsonProperty(access = JsonProperty.Access.READ_ONLY)
    private Double valorGlosado;
    /** Retrato do percentual de comissão do dentista; muda pelo procedimento ou ao trocar o dentista, nunca pelo corpo. */
    @JsonProperty(access = JsonProperty.Access.READ_ONLY)
    private Double percentualComissaoAplicado;
    /** De onde veio o retrato do percentual; nulo nos retratos anteriores às regras. */
    @JsonProperty(access = JsonProperty.Access.READ_ONLY)
    private OrigemPercentualEnum origemPercentualComissao;
    /** Retrato do valor fixo de comissão do atendimento inteiro, em centavos; cada parcela rende a sua parte. */
    @JsonProperty(access = JsonProperty.Access.READ_ONLY)
    private Long valorFixoComissaoCentavos;

    /** A parte do valor fixo que cabe a esta parcela (Parcelamento.dividir), em centavos. */
    @JsonProperty(access = JsonProperty.Access.READ_ONLY)
    public Long getValorFixoDaParcelaCentavos() {
        return valorFixoComissaoCentavos == null ? null
                : Parcelamento.parteEmCentavos(valorFixoComissaoCentavos, numeroParcelas, parcelaAtual);
    }

    /**
     * Procedimento que gerou esta parcela pela geração automática; a edição manual não muda. É a chave do índice único
     * contra parcela gerada em dobro, sem atingir contas criadas à mão nem as antigas. Fora da API.
     */
    @JsonIgnore
    private String geradaDoProcedimentoId;

    /** Histórico dos valores recebidos (manual e Asaas). Só leitura na API: muda pela baixa, nunca pelo corpo da conta. */
    @JsonProperty(access = JsonProperty.Access.READ_ONLY)
    private List<Recebimento> recebimentos;

    /**
     * Marcas de idempotência da baixa e do estorno do Asaas (BaixaContaReceberAsaas). Mapeadas para sobreviver a um save()
     * da conta inteira; fora da API e ausentes nas contas que nunca tiveram pagamento pelo Asaas.
     */
    @JsonIgnore
    private List<String> asaasPagamentosBaixados;

    @JsonIgnore
    private List<String> asaasPagamentosEstornados;

    /** Do orçamento aprovado que gerou a conta. {@code parcelaOrcamento} 0 é a entrada. Só leitura. */
    @JsonProperty(access = JsonProperty.Access.READ_ONLY)
    private String orcamentoId;
    @JsonProperty(access = JsonProperty.Access.READ_ONLY)
    private Integer orcamentoNumero;
    @JsonProperty(access = JsonProperty.Access.READ_ONLY)
    private Integer parcelaOrcamento;
    @JsonProperty(access = JsonProperty.Access.READ_ONLY)
    private Integer parcelasOrcamento;

    private LocalDateTime createdAt;

    private LocalDateTime updatedAt;
}
