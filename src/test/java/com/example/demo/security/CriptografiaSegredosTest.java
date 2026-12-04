package com.example.demo.security;

import org.junit.jupiter.api.Test;

import javax.crypto.Cipher;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.util.Base64;

import static org.junit.jupiter.api.Assertions.*;

/** AES-256-GCM genérico: formato "v1.", contexto autenticado e chave obrigatória de 32 bytes. */
class CriptografiaSegredosTest {

    private static byte[] chave(int semente) {
        byte[] k = new byte[32];
        for (int i = 0; i < k.length; i++) {
            k[i] = (byte) (i * 7 + semente);
        }
        return k;
    }

    @Test
    void cifraEDecifraComOMesmoContexto_EOTextoCifradoNaoContemOSegredo() {
        CriptografiaSegredos c = new CriptografiaSegredos(chave(1));
        String cifrado = c.cifrar("$aact_segredo_da_clinica", "clinica1|apiKey");

        assertTrue(cifrado.startsWith("v1."));
        assertFalse(cifrado.contains("segredo"));
        assertEquals("$aact_segredo_da_clinica", c.decifrar(cifrado, "clinica1|apiKey"));
        assertNotEquals(cifrado, c.cifrar("$aact_segredo_da_clinica", "clinica1|apiKey"), "IV novo a cada cifra");
    }

    @Test
    void outroContextoOutraChaveOuTextoAdulterado_NaoDecifram() {
        CriptografiaSegredos c = new CriptografiaSegredos(chave(1));
        String cifrado = c.cifrar("segredo", "clinica1|apiKey");
        char penultimo = cifrado.charAt(cifrado.length() - 2);
        String adulterado = cifrado.substring(0, cifrado.length() - 2) + (penultimo == 'A' ? 'B' : 'A')
                + cifrado.charAt(cifrado.length() - 1);

        assertThrows(IllegalStateException.class, () -> c.decifrar(cifrado, "clinica2|apiKey"));
        assertThrows(IllegalStateException.class, () -> c.decifrar(cifrado, "clinica1|webhookToken"));
        assertThrows(IllegalStateException.class, () -> new CriptografiaSegredos(chave(2)).decifrar(cifrado, "clinica1|apiKey"));
        assertThrows(IllegalStateException.class, () -> c.decifrar(adulterado, "clinica1|apiKey"));
        assertThrows(IllegalStateException.class, () -> c.decifrar("sem-prefixo", "ctx"));
        assertThrows(IllegalStateException.class, () -> c.decifrar("v1.AAAA", "ctx"));
    }

    @Test
    void nuloContinuaNulo() {
        CriptografiaSegredos c = new CriptografiaSegredos(chave(1));
        assertNull(c.cifrar(null, "ctx"));
        assertNull(c.decifrar(null, "ctx"));
    }

    /** O formato é o mesmo de antes da extração: tokens do Google já gravados continuam decifrando. */
    @Test
    void decifraOFormatoV1GravadoAntesDaExtracao() throws Exception {
        byte[] iv = new byte[12];
        for (int i = 0; i < iv.length; i++) {
            iv[i] = (byte) (100 + i);
        }
        Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(Cipher.ENCRYPT_MODE, new SecretKeySpec(chave(1), "AES"), new GCMParameterSpec(128, iv));
        cipher.updateAAD("c1|u1|access_token".getBytes(StandardCharsets.UTF_8));
        byte[] cifra = cipher.doFinal("token-google".getBytes(StandardCharsets.UTF_8));
        byte[] saida = new byte[12 + cifra.length];
        System.arraycopy(iv, 0, saida, 0, 12);
        System.arraycopy(cifra, 0, saida, 12, cifra.length);
        String gravado = "v1." + Base64.getUrlEncoder().withoutPadding().encodeToString(saida);

        assertEquals("token-google", new CriptografiaSegredos(chave(1)).decifrar(gravado, "c1|u1|access_token"));
    }

    @Test
    void chaveTemQueTer32BytesEmBase64_EOErroNaoMostraOValor() {
        String valida = Base64.getEncoder().encodeToString(chave(3));
        CriptografiaSegredos c = CriptografiaSegredos.deBase64(valida, "MINHA_CHAVE");
        assertEquals("x", c.decifrar(c.cifrar("x", "ctx"), "ctx"));

        String curta = Base64.getEncoder().encodeToString(new byte[16]);
        IllegalStateException e1 = assertThrows(IllegalStateException.class, () -> CriptografiaSegredos.deBase64(curta, "MINHA_CHAVE"));
        IllegalStateException e2 = assertThrows(IllegalStateException.class,
                () -> CriptografiaSegredos.deBase64("isto não é base64!!", "MINHA_CHAVE"));
        assertTrue(e1.getMessage().contains("MINHA_CHAVE") && !e1.getMessage().contains(curta));
        assertTrue(e2.getMessage().contains("MINHA_CHAVE") && !e2.getMessage().contains("isto não"));
        assertThrows(IllegalStateException.class, () -> new CriptografiaSegredos(new byte[31]));
        assertThrows(IllegalStateException.class, () -> new CriptografiaSegredos(null));
    }
}
