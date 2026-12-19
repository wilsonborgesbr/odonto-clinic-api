package com.example.demo.util;

import com.example.demo.util.JanelaProdutividade.Granularidade;
import com.example.demo.util.PeriodoRelatorio.Ponto;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import java.time.LocalDate;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;

class PeriodoRelatorioTest {

    private static PeriodoRelatorio p(String de, String ate) {
        return new PeriodoRelatorio(LocalDate.parse(de), LocalDate.parse(ate));
    }

    @ParameterizedTest
    @CsvSource({
            // Começando no dia 1: volta os meses que o período toca
            "2026-12-01, 2026-12-17, 2026-11-01, 2026-11-17",
            "2026-12-01, 2026-12-31, 2026-11-01, 2026-11-30",
            "2026-10-01, 2026-12-31, 2026-07-01, 2026-09-30",
            "2026-03-01, 2026-03-31, 2026-02-01, 2026-02-28",
            "2026-03-01, 2026-03-30, 2026-02-01, 2026-02-28",
            "2026-01-01, 2026-12-17, 2025-01-01, 2025-12-17",
            "2026-12-01, 2027-01-15, 2026-10-01, 2026-11-15",
            "2024-03-01, 2024-03-31, 2024-02-01, 2024-02-29",
            "2026-02-01, 2026-02-28, 2026-01-01, 2026-01-31",
            "2026-11-01, 2026-11-30, 2026-10-01, 2026-10-31",
            // Fora do dia 1: os mesmos dias, imediatamente antes
            "2026-12-10, 2026-12-16, 2026-12-03, 2026-12-09",
            "2026-12-02, 2026-12-02, 2026-12-01, 2026-12-01",
            "2026-11-15, 2026-12-14, 2026-10-16, 2026-11-14"})
    void anterior(String de, String ate, String antesDe, String antesAte) {
        assertEquals(p(antesDe, antesAte), p(de, ate).anterior());
    }

    @Test
    void pontos_MesesCortadosPeloPeriodo() {
        assertEquals(List.of(new Ponto("2026-11", LocalDate.of(2026, 11, 15), LocalDate.of(2026, 11, 30)),
                new Ponto("2026-12", LocalDate.of(2026, 12, 1), LocalDate.of(2026, 12, 31)),
                new Ponto("2027-01", LocalDate.of(2027, 1, 1), LocalDate.of(2027, 1, 10))),
                p("2026-11-15", "2027-01-10").pontos(Granularidade.MES));
        List<Ponto> dias = p("2026-12-30", "2027-01-02").pontos(Granularidade.DIA);
        assertEquals(List.of("2026-12-30", "2026-12-31", "2027-01-01", "2027-01-02"), dias.stream().map(Ponto::chave).toList());
        assertEquals(LocalDate.of(2027, 1, 1), dias.get(2).inicio());
        assertEquals(LocalDate.of(2027, 1, 1), dias.get(2).fim());
    }

    @Test
    void tamanho() {
        assertEquals(731, p("2025-01-01", "2027-01-01").dias());
        assertEquals(1, p("2026-12-02", "2026-12-02").dias());
        assertEquals(60, p("2022-01-31", "2026-12-01").meses());
        assertEquals(61, p("2022-01-31", "2027-01-01").meses());
        assertEquals(2, p("2026-11-30", "2026-12-01").meses());
        assertEquals(PeriodoRelatorio.mesDe(LocalDate.of(2026, 2, 10)), p("2026-02-01", "2026-02-28"));
    }
}
