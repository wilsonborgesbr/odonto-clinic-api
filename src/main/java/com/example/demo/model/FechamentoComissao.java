package com.example.demo.model;

import com.example.demo.enums.OrigemPercentualEnum;
import com.example.demo.enums.TipoCalculoRegraEnum;
import com.example.demo.enums.TipoDiariaEnum;
import com.example.demo.enums.BaseComissaoEnum;
import com.example.demo.enums.StatusFechamentoComissaoEnum;
import com.example.demo.enums.TipoItemComissaoEnum;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;
import org.springframework.data.annotation.Id;
import org.springframework.data.annotation.Version;
import org.springframework.data.mongodb.core.mapping.Document;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;

/**
 * Comissão fechada de um dentista num período: itens e ajustes congelados, nunca alterados depois. Valores em centavos.
 * {@code travaItens} e {@code travaAjustes} ficam {@code true} enquanto o fechamento está ativo (FECHADO ou PAGO) e tem
 * itens ou ajustes: são o filtro dos índices únicos que impedem o mesmo item ou ajuste em dois fechamentos ativos.
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@Document(collection = "fechamentos_comissao")
public class FechamentoComissao {
    @Id
    private String id;
    private String clinicaId;
    private String dentistaId;
    private String dentistaNome;
    private LocalDate periodoInicio;
    private LocalDate periodoFim;
    private BaseComissaoEnum base;
    private Long valorBase;
    private Long valorComissaoBruta;
    private Long valorAjustes;
    private Long valorFinal;
    /** Soma das diárias de atendimento do fechamento; nulo nos fechamentos anteriores às diárias. */
    private Long valorDiarias;
    private Integer quantidadeDiarias;
    private Integer quantidadeItens;
    private Integer quantidadeAjustes;
    private StatusFechamentoComissaoEnum status;
    private Boolean travaItens;
    private Boolean travaAjustes;
    private LocalDateTime fechadoEm;
    private String fechadoPorUserId;
    private String fechadoPorNome;
    private LocalDateTime pagoEm;
    private String pagoPorUserId;
    private String pagoPorNome;
    private LocalDate dataPagamento;
    private String contaPagarId;
    private LocalDateTime canceladoEm;
    private String canceladoPorUserId;
    private String canceladoPorNome;
    @Version
    private Long versao;
    private List<Item> itens;
    private List<AjusteComissao> ajustes;

    /** Um recebimento, o resíduo de uma conta paga antes do histórico ou um procedimento, com base e percentual congelados. */
    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    public static class Item {
        private String chave;
        private TipoItemComissaoEnum tipo;
        private String contaReceberId;
        private String recebimentoId;
        private String procedimentoId;
        private String pacienteId;
        private LocalDate data;
        private Long valorBase;
        private Double percentual;
        private Long valorComissao;
        private BaseComissaoEnum baseCalculo;
        private Boolean disputaGanha;
        private String diariaId;
        private TipoDiariaEnum tipoDiaria;
        private OrigemPercentualEnum origemPercentual;
        private TipoCalculoRegraEnum tipoCalculo;
        /** A parte do valor fixo da parcela (ou o valor do procedimento), em centavos. */
        private Long valorFixoCentavos;
        /** O valor da parcela quando o item foi fechado, em centavos: o divisor do valor fixo proporcional. */
        private Long valorParcelaCentavos;
    }
}
