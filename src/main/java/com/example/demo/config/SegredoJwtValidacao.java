package com.example.demo.config;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.env.Environment;
import org.springframework.core.env.Profiles;
import org.springframework.stereotype.Component;

/**
 * Impede o servidor de subir com segredo do JWT fraco. Sem segredo nenhum ele já não sobe (a propriedade não tem
 * valor padrão); aqui se barra o segredo curto. O perfil local usa um valor fixo de desenvolvimento e fica de fora.
 * A mensagem nunca traz o valor do segredo.
 */
@Component
public class SegredoJwtValidacao {

    static final int TAMANHO_MINIMO = 32;

    public SegredoJwtValidacao(@Value("${api.security.token.secret}") String segredo, Environment ambiente) {
        if (ambiente.acceptsProfiles(Profiles.of("local"))) return;
        if (segredo == null || segredo.strip().length() < TAMANHO_MINIMO) {
            throw new IllegalStateException("JWT_SECRET ausente ou fraco: defina api.security.token.secret com pelo menos "
                    + TAMANHO_MINIMO + " caracteres aleatórios (ex.: openssl rand -base64 48).");
        }
    }
}
