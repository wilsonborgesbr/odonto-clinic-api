package com.example.demo.model;

import com.example.demo.enums.MotivoAjusteComissaoEnum;
import com.example.demo.enums.TipoItemComissaoEnum;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;
import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.mapping.Document;

import java.time.LocalDateTime;

/**
 * Diferença na comissão de um item que já estava num fechamento FECHADO ou PAGO (estorno, chargeback, devolução, taxa
 * que chegou depois, exclusão). O fechamento passado nunca muda: o ajuste entra no próximo fechamento do dentista. O
 * total já lançado de um item é o valor dele no fechamento mais a soma dos seus ajustes. Valores em centavos.
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@Document(collection = "ajustes_comissao")
public class AjusteComissao {
    @Id
    private String id;
    private String clinicaId;
    /** O dentista do fechamento em que o item entrou. */
    private String dentistaId;
    /** {@code itemChave#n}, único na clínica: dois avisos do mesmo estorno ao mesmo tempo geram um ajuste só. */
    private String chave;
    private String itemChave;
    private String fechamentoOrigemId;
    /** Fechamento que incluiu o ajuste; nulo enquanto pendente. */
    private String fechamentoId;
    private MotivoAjusteComissaoEnum motivo;
    private TipoItemComissaoEnum tipo;
    private String contaReceberId;
    private String recebimentoId;
    private String procedimentoId;
    private String diariaId;
    private String pacienteId;
    private Long valorBaseAnterior;
    private Long valorBaseAtual;
    private Double percentual;
    private Long valorFixoCentavos;
    private Long valor;
    private LocalDateTime criadoEm;
}
