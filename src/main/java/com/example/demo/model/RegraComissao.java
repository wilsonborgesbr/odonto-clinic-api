package com.example.demo.model;

import com.example.demo.enums.EscopoRegraComissaoEnum;
import com.example.demo.enums.EspecialidadeEnum;
import com.example.demo.enums.NomeProcedimentoEnum;
import com.example.demo.enums.TipoCalculoRegraEnum;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/** Regra de comissão de um dentista, por especialidade ou por procedimento. Guardada dentro do dentista. */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class RegraComissao {
    private EscopoRegraComissaoEnum escopo;
    private EspecialidadeEnum especialidade;
    private NomeProcedimentoEnum nomeProcedimento;
    private TipoCalculoRegraEnum tipoCalculo;
    private Double percentual;
    /** Em centavos, só no tipo VALOR_FIXO. */
    private Long valorFixoCentavos;
}
