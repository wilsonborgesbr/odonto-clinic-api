package com.example.demo.asaasfinanceiro;

import org.junit.jupiter.api.Test;

import java.util.Base64;

import static com.example.demo.asaasfinanceiro.CriptografiaAsaasFinanceiro.CAMPO_API_KEY;
import static com.example.demo.asaasfinanceiro.CriptografiaAsaasFinanceiro.CAMPO_WEBHOOK_TOKEN;
import static org.junit.jupiter.api.Assertions.*;

/** Chave dedicada e sem reserva: ausente desliga, inválida impede a subida, contexto amarra clínica e campo. */
class CriptografiaAsaasFinanceiroTest {

    private static String chave() {
        byte[] k = new byte[32];
        for (int i = 0; i < k.length; i++) {
            k[i] = (byte) (31 - i);
        }
        return Base64.getEncoder().encodeToString(k);
    }

    @Test
    void semChave_FicaIndisponivelENaoCifraNada() {
        for (String vazia : new String[]{null, "", "   "}) {
            CriptografiaAsaasFinanceiro c = new CriptografiaAsaasFinanceiro(vazia);
            assertFalse(c.disponivel());
            assertThrows(IllegalStateException.class, () -> c.cifrar("c1", CAMPO_API_KEY, "segredo"));
            assertThrows(IllegalStateException.class, () -> c.decifrar("c1", CAMPO_API_KEY, "v1.AAAA"));
        }
    }

    @Test
    void chaveInvalida_ImpedeASubida() {
        assertThrows(IllegalStateException.class, () -> new CriptografiaAsaasFinanceiro("não é base64"));
        assertThrows(IllegalStateException.class,
                () -> new CriptografiaAsaasFinanceiro(Base64.getEncoder().encodeToString(new byte[24])));
    }

    @Test
    void contextoAmarraClinicaECampo() {
        CriptografiaAsaasFinanceiro c = new CriptografiaAsaasFinanceiro(chave());
        String cifrado = c.cifrar("c1", CAMPO_API_KEY, "$aact_chave");

        assertTrue(c.disponivel());
        assertEquals("$aact_chave", c.decifrar("c1", CAMPO_API_KEY, cifrado));
        assertThrows(IllegalStateException.class, () -> c.decifrar("c2", CAMPO_API_KEY, cifrado));
        assertThrows(IllegalStateException.class, () -> c.decifrar("c1", CAMPO_WEBHOOK_TOKEN, cifrado));
        assertEquals("c1|apiKey", CriptografiaAsaasFinanceiro.contexto("c1", CAMPO_API_KEY));
    }
}
