package com.example.demo.model;

import com.example.demo.enums.DenominacaoEnum;
import com.example.demo.enums.TipoPessoaEnum;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/** Regra única do termo (docs/contrato-perfil-clinica.md). */
class ClinicaDenominacaoTest {

    private static Clinica clinica(TipoPessoaEnum tipo, String cnpj, DenominacaoEnum gravada) {
        Clinica c = new Clinica();
        c.setTipoPessoa(tipo);
        c.setCnpj(cnpj);
        c.setDenominacao(gravada);
        return c;
    }

    @Test
    void pfEhSempreConsultorio() {
        assertEquals(DenominacaoEnum.CONSULTORIO, clinica(TipoPessoaEnum.PF, null, null).denominacaoEfetiva());
        assertEquals(DenominacaoEnum.CONSULTORIO, clinica(TipoPessoaEnum.PF, null, DenominacaoEnum.CLINICA).denominacaoEfetiva());
        assertEquals(DenominacaoEnum.CONSULTORIO, clinica(null, null, null).denominacaoEfetiva(), "conta antiga sem CNPJ vale PF");
    }

    @Test
    void pjUsaAEscolhaESemEscolhaEhClinica() {
        assertEquals(DenominacaoEnum.CLINICA, clinica(TipoPessoaEnum.PJ, null, null).denominacaoEfetiva());
        assertEquals(DenominacaoEnum.CONSULTORIO, clinica(TipoPessoaEnum.PJ, null, DenominacaoEnum.CONSULTORIO).denominacaoEfetiva());
        assertEquals(DenominacaoEnum.CLINICA, clinica(TipoPessoaEnum.PJ, null, DenominacaoEnum.CLINICA).denominacaoEfetiva());
        assertEquals(DenominacaoEnum.CLINICA, clinica(null, "11.222.333/0001-81", null).denominacaoEfetiva(),
                "conta antiga com CNPJ vale PJ e, sem migração, continua clínica");
    }

    @Test
    void frasesComArtigoEConcordancia() {
        DenominacaoEnum c = DenominacaoEnum.CLINICA;
        DenominacaoEnum o = DenominacaoEnum.CONSULTORIO;
        assertEquals("A clínica|da clínica|na clínica|à clínica|pela clínica|esta clínica|nesta clínica|desta clínica|uma clínica|criada|apta",
                String.join("|", c.aMaiusculo(), c.da(), c.na(), c.ao(), c.pela(), c.esta(), c.nesta(), c.desta(), c.uma(), c.criada(), c.apta()));
        assertEquals("O consultório|do consultório|no consultório|ao consultório|pelo consultório|este consultório|neste consultório|deste consultório|um consultório|criado|apto",
                String.join("|", o.aMaiusculo(), o.da(), o.na(), o.ao(), o.pela(), o.esta(), o.nesta(), o.desta(), o.uma(), o.criada(), o.apta()));
        assertEquals("a clínica", c.a());
        assertEquals("o consultório", o.a());
    }

    @Test
    void valorDoPedido() {
        assertNull(DenominacaoEnum.doPedido(null));
        assertNull(DenominacaoEnum.doPedido("  "));
        assertEquals(DenominacaoEnum.CONSULTORIO, DenominacaoEnum.doPedido(" CONSULTORIO "));
        assertThrows(IllegalArgumentException.class, () -> DenominacaoEnum.doPedido("consultorio"));
        assertThrows(IllegalArgumentException.class, () -> DenominacaoEnum.doPedido("LOJA"));
    }
}
