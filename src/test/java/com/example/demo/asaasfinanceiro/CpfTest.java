package com.example.demo.asaasfinanceiro;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class CpfTest {

    @Test
    void conferirDigitos() {
        assertTrue(Cpf.valido(Cpf.digitos("529.982.247-25")));
        assertTrue(Cpf.valido("11144477735"));
        assertFalse(Cpf.valido(Cpf.digitos("529.982.247-24")), "dígito errado");
        assertFalse(Cpf.valido("11111111111"), "todos iguais");
        assertFalse(Cpf.valido("1234567890"), "curto");
        assertFalse(Cpf.valido(Cpf.digitos("")));
        assertFalse(Cpf.valido(null));
        assertNull(Cpf.digitos(" - . "));
    }
}
