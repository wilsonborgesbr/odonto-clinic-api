package com.example.demo.config;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.mock.web.MockHttpServletRequest;

import static org.junit.jupiter.api.Assertions.assertEquals;

/** O filtro enxerga o mesmo caminho que o Spring usa nas rotas, sem depender de o firewall barrar a URL antes. */
class AssinaturaFilterCaminhoTest {

    @ParameterizedTest
    @CsvSource({
            "/api/estoque, /api/estoque",
            "/api/%65stoque, /api/estoque",
            "/%61pi/%65%73toque/abaixo-minimo, /api/estoque/abaixo-minimo",
            "/api/estoque;x=1, /api/estoque",
            "/api;a=b/%65stoque;x=1/abaixo-minimo, /api/estoque/abaixo-minimo",
            // Uma decodificação só, como na rota: estes não chegam ao controller de estoque
            "/api/%2565stoque, /api/%65stoque",
            "/api//estoque, /api//estoque",
            "/api/estoque/, /api/estoque/"})
    void caminhoComoNaRota(String url, String esperado) {
        assertEquals(esperado, AssinaturaFilter.caminhoRoteado(new MockHttpServletRequest("GET", url)));
    }

    @ParameterizedTest
    @CsvSource({"/app/api/estoque", "/app/api/%65stoque"})
    void semOContextoDaAplicacao(String url) {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", url);
        request.setContextPath("/app");
        assertEquals("/api/estoque", AssinaturaFilter.caminhoRoteado(request));
    }
}
