package com.example.demo.model;

import com.example.demo.enums.FormaPagamentoEnum;
import com.example.demo.enums.OrigemRecebimentoEnum;
import com.fasterxml.jackson.annotation.JsonProperty;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.LocalDate;
import java.time.LocalDateTime;

/** Um valor recebido numa conta a receber. A conta guarda o histórico; {@code valorPago} continua sendo o acumulado. */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class Recebimento {

    private String id;
    /** O que entrou na conta, já sem o que foi devolvido em estorno parcial. */
    private Double valor;
    /** Quanto deste recebimento foi devolvido em estorno parcial no Asaas. Nulo se nada foi. */
    private Double valorDevolvido;
    /** Taxa do Asaas sobre o pagamento inteiro. Nula nos recebimentos fora do Asaas e enquanto o Asaas não informar. */
    private Double taxaAsaas;
    /**
     * O que de fato fica para a clínica: o valor, menos a taxa do Asaas (inteira, mesmo se parte do pagamento passou do
     * saldo e vai ser devolvida), nunca abaixo de zero. Fora do Asaas, igual ao valor. Nulo só num pagamento do Asaas
     * cuja taxa ainda não chegou.
     */
    private Double valorLiquido;
    /** Forma usada de fato. Nula só no contrato antigo da baixa (?valor=), que não informa a forma. */
    private FormaPagamentoEnum forma;
    /** A forma de pagamento da conta no momento do recebimento, para a comparação não mudar se a conta for editada depois. */
    private FormaPagamentoEnum formaPrevista;
    private LocalDate data;
    /** Pago no Asaas, mas o dinheiro ainda não caiu: dia previsto do crédito. Nulo quando já caiu ou não se aplica. */
    private LocalDate creditoPrevistoEm;
    private OrigemRecebimentoEnum origem;
    private String registradoPorUserId;
    private String registradoPorNome;
    /** Só nos recebimentos do Asaas. */
    private String asaasPaymentId;
    /** Baixa em lote do convênio que gravou este recebimento; nulo nas baixas comuns. */
    private String loteId;
    private LocalDateTime registradoEm;
    /**
     * Pagamento do Asaas estornado ou contestado no cartão: o valor saiu do {@code valorPago}, o registro fica no
     * histórico. Disputa ganha entra de novo, como outro recebimento.
     */
    private LocalDateTime estornadoEm;

    /** true se a forma usada é a prevista; null quando uma das duas não é conhecida. */
    @JsonProperty("formaConfere")
    public Boolean formaConfere() {
        return forma == null || formaPrevista == null ? null : forma == formaPrevista;
    }
}
