package com.example.demo.service;

import com.example.demo.enums.EscopoRegraComissaoEnum;
import com.example.demo.enums.NomeProcedimentoEnum;
import com.example.demo.enums.OrigemPercentualEnum;
import com.example.demo.enums.TipoCalculoRegraEnum;
import com.example.demo.model.Dentista;
import com.example.demo.model.RegraComissao;

/** Resolve a comissão (percentual ou valor fixo) de um dentista num procedimento: regra do procedimento, da especialidade, padrão. */
public final class RegraComissaoResolver {

    /** Só um de {@code percentual} e {@code valorFixo} (centavos) vem preenchido. */
    public record Resolvido(Double percentual, Long valorFixo, OrigemPercentualEnum origem) {}

    private RegraComissaoResolver() {
    }

    public static Resolvido resolver(Dentista d, NomeProcedimentoEnum nome) {
        if (d.getRegrasComissao() != null && nome != null) {
            RegraComissao daEspecialidade = null;
            for (RegraComissao r : d.getRegrasComissao()) {
                if (r.getEscopo() == EscopoRegraComissaoEnum.PROCEDIMENTO && r.getNomeProcedimento() == nome) {
                    return daRegra(r, OrigemPercentualEnum.PROCEDIMENTO);
                }
                if (r.getEscopo() == EscopoRegraComissaoEnum.ESPECIALIDADE && r.getEspecialidade() == nome.getEspecialidade()) {
                    daEspecialidade = r;
                }
            }
            if (daEspecialidade != null) {
                return daRegra(daEspecialidade, OrigemPercentualEnum.ESPECIALIDADE);
            }
        }
        return d.getValorFixoPadraoCentavos() != null
                ? new Resolvido(null, d.getValorFixoPadraoCentavos(), OrigemPercentualEnum.PADRAO)
                : new Resolvido(d.getPercentualComissaoPadrao(), null, OrigemPercentualEnum.PADRAO);
    }

    private static Resolvido daRegra(RegraComissao r, OrigemPercentualEnum origem) {
        return r.getTipoCalculo() == TipoCalculoRegraEnum.VALOR_FIXO
                ? new Resolvido(null, r.getValorFixoCentavos(), origem)
                : new Resolvido(r.getPercentual(), null, origem);
    }

    public static boolean temRegras(Dentista d) {
        return d.getRegrasComissao() != null && !d.getRegrasComissao().isEmpty();
    }
}
