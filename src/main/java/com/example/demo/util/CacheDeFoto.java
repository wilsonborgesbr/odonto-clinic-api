package com.example.demo.util;

import org.springframework.http.CacheControl;

import java.util.concurrent.TimeUnit;

/**
 * Cache das fotos de usuários e cadastros. Com ?v= (o fotoAtualizadaEm), o endereço muda a cada envio,
 * então o navegador guarda a imagem por um ano; sem versão, revalida sempre.
 */
public final class CacheDeFoto {

    private CacheDeFoto() {}

    public static CacheControl para(String versao) {
        if (versao == null || versao.isBlank()) {
            return CacheControl.noCache().cachePrivate();
        }
        return CacheControl.maxAge(365, TimeUnit.DAYS).cachePrivate().immutable();
    }
}
