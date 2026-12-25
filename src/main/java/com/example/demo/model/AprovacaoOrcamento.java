package com.example.demo.model;

import com.example.demo.enums.FaseAprovacaoEnum;
import com.example.demo.enums.StatusOrcamentoEnum;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;

/**
 * Diário da aprovação (docs/plano-orcamento-paciente.md, seção 5.1): o plano completo, gravado antes de mexer no
 * financeiro. A retomada usa só o que está aqui. Fora da API.
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class AprovacaoOrcamento {

    /** Uma aprovação refeita depois de desfeita tem outro. */
    private String id;
    private Orcamento.Autor por;
    private LocalDate dataResposta;
    private Orcamento.Pagamento pagamento;
    private long totalCentavos;
    @Builder.Default
    private List<Item> itens = new ArrayList<>();
    @Builder.Default
    private List<Conta> contas = new ArrayList<>();

    private FaseAprovacaoEnum fase;
    /** Código de quem está executando e a hora. */
    private String trava;
    private LocalDateTime travaEm;
    /** Por que está sendo devolvida. */
    private String motivo;
    private Correcao correcao;

    @Data
    @NoArgsConstructor
    @AllArgsConstructor
    public static class Item {
        private String itemId;
        /** O procedimento como fica depois de aprovado, já com o id. */
        private Procedimento planejado;
        /** Só quando o item veio de um "Orçado": como ele estava antes. */
        private Procedimento anterior;
    }

    @Data
    @NoArgsConstructor
    @AllArgsConstructor
    public static class Conta {
        private String itemId;
        private ContaReceber planejada;
    }

    /** Desfazer: as contas e os procedimentos como estavam quando a correção começou. */
    @Data
    @NoArgsConstructor
    @AllArgsConstructor
    public static class Correcao {
        private Orcamento.Autor por;
        private StatusOrcamentoEnum statusAnterior;
        private List<ContaReceber> contas;
        private List<Procedimento> procedimentos;
    }
}
