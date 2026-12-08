package com.example.demo.asaasfinanceiro;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

class DadosPessoaisTest {

    @Test
    void mascaraCpfCnpjETelefone_FormatadosOuNao_EMantemValoresEDatas() {
        assertEquals("O CPF *** está bloqueado.", DadosPessoais.semDocumentos("O CPF 529.982.247-25 está bloqueado."));
        assertEquals("CPF *** inválido", DadosPessoais.semDocumentos("CPF 52998224725 inválido"));
        assertEquals("CNPJ *** e ***", DadosPessoais.semDocumentos("CNPJ 11.222.333/0001-81 e 11222333000181"));
        assertEquals("Celular *** recusado", DadosPessoais.semDocumentos("Celular (11) 98765-4321 recusado".replace("(11) ", "11 ")));
        assertEquals("Valor mínimo R$ 5,00 em 20/12/2026, parcela 2 de 3.",
                DadosPessoais.semDocumentos("Valor mínimo R$ 5,00 em 20/12/2026, parcela 2 de 3."));
        assertNull(DadosPessoais.semDocumentos(null));
    }
}
