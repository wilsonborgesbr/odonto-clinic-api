package com.example.demo.asaasfinanceiro;

import com.example.demo.security.CriptografiaSegredos;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * Cifra a chave de API e o token do webhook da conta Asaas de cada clínica. A chave AES vem só de
 * {@code ASAAS_CLIENTES_ENCRYPTION_KEY}; não existe chave reserva.
 *
 * <ul>
 *   <li>Sem a variável: o servidor sobe, mas nada é cifrado nem decifrado ({@link #disponivel()} falso) e as
 *       rotas da integração respondem 503.</li>
 *   <li>Variável inválida (Base64 ou tamanho errado): o servidor não sobe.</li>
 * </ul>
 * O contexto autenticado (AAD) é clínica + campo: um segredo copiado para outra clínica ou outro campo não decifra.
 */
@Component
public class CriptografiaAsaasFinanceiro {

    private static final Logger log = LoggerFactory.getLogger(CriptografiaAsaasFinanceiro.class);
    static final String CONFIGURACAO = "ASAAS_CLIENTES_ENCRYPTION_KEY";

    public static final String CAMPO_API_KEY = "apiKey";
    public static final String CAMPO_WEBHOOK_TOKEN = "webhookToken";

    private final CriptografiaSegredos cripto;

    public CriptografiaAsaasFinanceiro(@Value("${asaas-financeiro.encryption-key:}") String chaveBase64) {
        if (chaveBase64 == null || chaveBase64.isBlank()) {
            log.warn(CONFIGURACAO + " ausente: a integração Asaas das clínicas fica desligada (503).");
            this.cripto = null;
        } else {
            this.cripto = CriptografiaSegredos.deBase64(chaveBase64, CONFIGURACAO);
        }
    }

    public boolean disponivel() {
        return cripto != null;
    }

    public String cifrar(String clinicaId, String campo, String texto) {
        return exigir().cifrar(texto, contexto(clinicaId, campo));
    }

    public String decifrar(String clinicaId, String campo, String cifrado) {
        return exigir().decifrar(cifrado, contexto(clinicaId, campo));
    }

    private CriptografiaSegredos exigir() {
        if (cripto == null) {
            throw new IllegalStateException(CONFIGURACAO + " ausente.");
        }
        return cripto;
    }

    static String contexto(String clinicaId, String campo) {
        return clinicaId + "|" + campo;
    }
}
