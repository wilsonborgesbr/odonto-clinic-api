package com.example.demo.security;

import javax.crypto.Cipher;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.SecureRandom;
import java.util.Base64;

/**
 * AES-256-GCM para segredos guardados no banco. Quem usa decide de onde vem a chave; esta classe nunca procura
 * outra chave nem cai num valor padrão.
 *
 * <p>O texto cifrado leva "v1." + Base64URL(IV de 12 bytes + cifra + tag de 128 bits). Os dados autenticados (AAD)
 * amarram o valor ao seu contexto (clínica, campo...), então um texto cifrado copiado para outro registro não decifra.
 */
public final class CriptografiaSegredos {

    private static final String PREFIXO = "v1.";
    private static final int IV_BYTES = 12;
    private static final int TAG_BITS = 128;
    private static final int CHAVE_BYTES = 32;

    private final SecretKeySpec chave;
    private final SecureRandom aleatorio = new SecureRandom();

    public CriptografiaSegredos(byte[] chave32) {
        if (chave32 == null || chave32.length != CHAVE_BYTES) {
            throw new IllegalStateException("A chave de criptografia deve ter 32 bytes (AES-256).");
        }
        this.chave = new SecretKeySpec(chave32, "AES");
    }

    /** Chave de 32 bytes em Base64. A mensagem de erro cita só o nome da configuração, nunca o valor. */
    public static CriptografiaSegredos deBase64(String base64, String nomeConfiguracao) {
        byte[] bytes;
        try {
            bytes = Base64.getDecoder().decode(base64.trim());
        } catch (IllegalArgumentException e) {
            throw new IllegalStateException(nomeConfiguracao + " não é Base64 válido.");
        }
        if (bytes.length != CHAVE_BYTES) {
            throw new IllegalStateException(nomeConfiguracao + " deve ter 32 bytes (AES-256) em Base64.");
        }
        return new CriptografiaSegredos(bytes);
    }

    public String cifrar(String texto, String contexto) {
        if (texto == null) {
            return null;
        }
        try {
            byte[] iv = new byte[IV_BYTES];
            aleatorio.nextBytes(iv);
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.ENCRYPT_MODE, chave, new GCMParameterSpec(TAG_BITS, iv));
            cipher.updateAAD(contexto.getBytes(StandardCharsets.UTF_8));
            byte[] cifra = cipher.doFinal(texto.getBytes(StandardCharsets.UTF_8));
            byte[] saida = new byte[IV_BYTES + cifra.length];
            System.arraycopy(iv, 0, saida, 0, IV_BYTES);
            System.arraycopy(cifra, 0, saida, IV_BYTES, cifra.length);
            return PREFIXO + Base64.getUrlEncoder().withoutPadding().encodeToString(saida);
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("Falha ao cifrar segredo.", e);
        }
    }

    /** Lança {@link IllegalStateException} se o valor foi adulterado, veio de outro contexto ou de outra chave. */
    public String decifrar(String cifrado, String contexto) {
        if (cifrado == null) {
            return null;
        }
        if (!cifrado.startsWith(PREFIXO)) {
            throw new IllegalStateException("Formato de segredo cifrado desconhecido.");
        }
        try {
            byte[] bytes = Base64.getUrlDecoder().decode(cifrado.substring(PREFIXO.length()));
            if (bytes.length <= IV_BYTES) {
                throw new IllegalStateException("Segredo cifrado inválido.");
            }
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.DECRYPT_MODE, chave, new GCMParameterSpec(TAG_BITS, bytes, 0, IV_BYTES));
            cipher.updateAAD(contexto.getBytes(StandardCharsets.UTF_8));
            return new String(cipher.doFinal(bytes, IV_BYTES, bytes.length - IV_BYTES), StandardCharsets.UTF_8);
        } catch (GeneralSecurityException | IllegalArgumentException e) {
            throw new IllegalStateException("Não foi possível decifrar o segredo.");
        }
    }
}
