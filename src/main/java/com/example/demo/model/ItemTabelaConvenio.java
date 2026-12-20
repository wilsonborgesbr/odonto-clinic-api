package com.example.demo.model;

import com.example.demo.enums.NomeProcedimentoEnum;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/** Um procedimento da tabela de preços de um convênio. Guardado dentro do convênio. */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class ItemTabelaConvenio {
    private NomeProcedimentoEnum nomeProcedimento;
    /** Em centavos, de 1 a 10.000.000. */
    private Long valorCentavos;
    /** Código TUSS informativo, até 20 caracteres. */
    private String codigoTuss;
}
