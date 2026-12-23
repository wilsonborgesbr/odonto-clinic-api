package com.example.demo.util;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import static org.junit.jupiter.api.Assertions.*;

class CodigoClinicaTest {

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
            "Clínica Sorriso & Cia.|clinica-sorriso-cia",
            "  Consultório Dr. João Ávila  |consultorio-dr-joao-avila",
            "Odonto São Conceição 24h|odonto-sao-conceicao-24h",
            "ORTO--MAIS!!!|orto-mais",
            "Ação|acao"})
    void base_MinusculasSemAcentoComHifens(String nome, String esperado) {
        assertEquals(esperado, CodigoClinica.base(nome));
        assertTrue(CodigoClinica.valido(esperado));
    }

    @Test
    void base_NomeCurtoGanhaSufixoAteOMinimo() {
        String codigo = CodigoClinica.base("Oi");
        assertTrue(codigo.matches("oi-[a-z0-9]{4}"), codigo);
        assertTrue(CodigoClinica.valido(codigo));
        assertTrue(CodigoClinica.valido(CodigoClinica.base("Z")));
    }

    @Test
    void base_NomeSemLetrasNemNumerosUsaOPadrao() {
        assertEquals("clinica", CodigoClinica.base("&&& ---"));
        assertEquals("clinica", CodigoClinica.base(null));
    }

    @Test
    void base_NomeLongoCortaEmQuarentaSemHifenNoFim() {
        String codigo = CodigoClinica.base("Clinica Odontologica Integrada de Especialidades do Vale do Paraiba");
        assertTrue(codigo.length() <= CodigoClinica.MAX, codigo);
        assertFalse(codigo.endsWith("-"));
        assertTrue(CodigoClinica.valido(codigo));
    }

    @Test
    void comSufixo_CabeNoMaximoEVariaACadaChamada() {
        String base = "clinica-odontologica-integrada-de-espec";
        String a = CodigoClinica.comSufixo(base);
        String b = CodigoClinica.comSufixo(base);
        assertTrue(a.length() <= CodigoClinica.MAX, a);
        assertTrue(CodigoClinica.valido(a), a);
        assertTrue(a.matches(".+-[a-z0-9]{4}"), a);
        assertNotEquals(a, b);
        assertTrue(CodigoClinica.comSufixo("sorriso").matches("sorriso-[a-z0-9]{4}"));
    }
}
