package com.example.demo.googlecalendar;

import com.example.demo.security.CriptografiaSegredos;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;

/**
 * Tokens do Google guardados no banco, cifrados com {@link CriptografiaSegredos}. A chave vem do ambiente
 * ({@code GOOGLE_CALENDAR_ENCRYPTION_KEY}, 32 bytes em Base64); nunca é gravada no banco.
 *
 * <p>Sem a variável, a chave é derivada do segredo do JWT por HMAC com um rótulo próprio (conveniência de
 * desenvolvimento, com aviso no log). Trocar o segredo do JWT invalida os tokens guardados — em produção,
 * definir a chave dedicada.
 *
 * <p>Os dados autenticados amarram o valor à clínica, ao usuário e ao campo.
 */
@Component
public class CriptografiaTokens {

    private static final Logger log = LoggerFactory.getLogger(CriptografiaTokens.class);
    private static final String ROTULO_DERIVACAO = "bokka-google-calendar-token-encryption-v1";

    private final CriptografiaSegredos cripto;

    @Autowired
    public CriptografiaTokens(GoogleCalendarProperties props,
                              @Value("${api.security.token.secret}") String segredoJwt) {
        this.cripto = props.chaveCriptografia().isEmpty()
                ? new CriptografiaSegredos(derivar(segredoJwt))
                : CriptografiaSegredos.deBase64(props.chaveCriptografia(), "google.calendar.encryption-key");
    }

    CriptografiaTokens(byte[] chave32) {
        this.cripto = new CriptografiaSegredos(chave32);
    }

    private static byte[] derivar(String segredoJwt) {
        log.warn("GOOGLE_CALENDAR_ENCRYPTION_KEY ausente: chave dos tokens do Google derivada do segredo do JWT. "
                + "Defina a chave dedicada em produção.");
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(segredoJwt.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
            return mac.doFinal(ROTULO_DERIVACAO.getBytes(StandardCharsets.UTF_8));
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("Não foi possível derivar a chave de criptografia.", e);
        }
    }

    public String cifrar(String texto, String contexto) {
        return cripto.cifrar(texto, contexto);
    }

    /** Lança {@link IllegalStateException} se o valor foi adulterado, veio de outro contexto ou de outra chave. */
    public String decifrar(String cifrado, String contexto) {
        return cripto.decifrar(cifrado, contexto);
    }

    /** Contexto autenticado: clínica, usuário e campo. */
    public static String contexto(String clinicaId, String userId, String campo) {
        return clinicaId + "|" + userId + "|" + campo;
    }
}
