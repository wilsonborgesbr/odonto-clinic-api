package com.example.demo.asaasfinanceiro;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** A descrição da nota vai ao Asaas, à prefeitura e ao paciente: só texto administrativo (LGPD, art. 11). */
class TextoFiscalTest {

    @ParameterizedTest
    @ValueSource(strings = {TextoFiscal.DESCRICAO_PADRAO, "Serviços odontológicos prestados em consultório",
            "Atendimento odontológico, parcela 2 de 3", "Consulta odontológica", "Serviços prestados na cidade de Santos"})
    void textoAdministrativoPassa(String texto) {
        assertFalse(TextoFiscal.temDadoClinico(texto), texto);
        assertFalse(TextoFiscal.temDocumento(texto), texto);
    }

    @ParameterizedTest
    @ValueSource(strings = {"Restauração em resina", "RESTAURACAO", "Tratamento de canal", "Extração do siso",
            "Dente 36", "face oclusal", "Implante unitário", "Clareamento", "Cárie profunda", "Profilaxia e raspagem",
            "Aparelho ortodôntico", "Diagnóstico: periodontite", "CID K02", "Coroa de porcelana", "Prótese total",
            "Endodontia", "Cirurgia gengival"})
    void dadoClinicoEBarrado(String texto) {
        assertTrue(TextoFiscal.temDadoClinico(texto), texto);
    }

    @ParameterizedTest
    @ValueSource(strings = {"Paciente 529.982.247-25", "CPF 52998224725", "CNPJ 11.222.333/0001-81"})
    void documentoEBarrado(String texto) {
        assertTrue(TextoFiscal.temDocumento(texto), texto);
    }
}
