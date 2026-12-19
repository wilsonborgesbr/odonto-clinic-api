package com.example.demo.service;

import com.example.demo.enums.EscopoRegraComissaoEnum;
import com.example.demo.enums.NomeProcedimentoEnum;
import com.example.demo.enums.OrigemPercentualEnum;
import com.example.demo.model.Dentista;
import com.example.demo.model.RegraComissao;

/** Resolve o percentual que um dentista recebe num procedimento: regra do procedimento, da especialidade, padrão. */
public final class RegraComissaoResolver {

    public record Resolvido(Double percentual, OrigemPercentualEnum origem) {}

    private RegraComissaoResolver() {
    }

    public static Resolvido resolver(Dentista d, NomeProcedimentoEnum nome) {
        if (d.getRegrasComissao() != null && nome != null) {
            RegraComissao daEspecialidade = null;
            for (RegraComissao r : d.getRegrasComissao()) {
                if (r.getEscopo() == EscopoRegraComissaoEnum.PROCEDIMENTO && r.getNomeProcedimento() == nome) {
                    return new Resolvido(r.getPercentual(), OrigemPercentualEnum.PROCEDIMENTO);
                }
                if (r.getEscopo() == EscopoRegraComissaoEnum.ESPECIALIDADE && r.getEspecialidade() == nome.getEspecialidade()) {
                    daEspecialidade = r;
                }
            }
            if (daEspecialidade != null) {
                return new Resolvido(daEspecialidade.getPercentual(), OrigemPercentualEnum.ESPECIALIDADE);
            }
        }
        return new Resolvido(d.getPercentualComissaoPadrao(), OrigemPercentualEnum.PADRAO);
    }

    public static boolean temRegras(Dentista d) {
        return d.getRegrasComissao() != null && !d.getRegrasComissao().isEmpty();
    }
}
