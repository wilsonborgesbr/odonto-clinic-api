package com.example.demo.util;

import com.example.demo.service.AgregacaoDiariaService;
import com.example.demo.util.JanelaProdutividade.Granularidade;

import java.time.LocalDate;
import java.time.YearMonth;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;

/** Período de um relatório, com os dois dias inclusos (docs/contrato-modulo-relatorios.md, seção 1). Cálculo puro. */
public record PeriodoRelatorio(LocalDate de, LocalDate ate) {

    public static final int MAX_DIAS = 731;
    public static final int MAX_MESES = 60;

    /** Um ponto da série: a chave do bucket e os dias dele que estão dentro do período. */
    public record Ponto(String chave, LocalDate inicio, LocalDate fim) {}

    public static PeriodoRelatorio mesDe(LocalDate dia) {
        YearMonth mes = YearMonth.from(dia);
        return new PeriodoRelatorio(mes.atDay(1), mes.atEndOfMonth());
    }

    public long dias() {
        return ChronoUnit.DAYS.between(de, ate) + 1;
    }

    /** Meses de calendário que o período toca, contando o de {@code de} e o de {@code ate}. */
    public long meses() {
        return ChronoUnit.MONTHS.between(YearMonth.from(de), YearMonth.from(ate)) + 1;
    }

    /**
     * Período anterior: começando no dia 1, volta os meses que o período toca (mantendo o fim de mês, se for o caso);
     * nos demais casos, a mesma quantidade de dias imediatamente antes.
     */
    public PeriodoRelatorio anterior() {
        if (de.getDayOfMonth() == 1) {
            long n = meses();
            boolean fimDeMes = ate.equals(YearMonth.from(ate).atEndOfMonth());
            LocalDate novoAte = fimDeMes ? YearMonth.from(ate).minusMonths(n).atEndOfMonth() : ate.minusMonths(n);
            return new PeriodoRelatorio(de.minusMonths(n), novoAte);
        }
        long dias = dias();
        return new PeriodoRelatorio(de.minusDays(dias), de.minusDays(1));
    }

    /** Um ponto por dia ou por mês, em ordem e sem buraco; o primeiro e o último mês podem vir cortados pelo período. */
    public List<Ponto> pontos(Granularidade granularidade) {
        List<Ponto> pontos = new ArrayList<>();
        LocalDate inicio = de;
        while (!inicio.isAfter(ate)) {
            LocalDate fim = granularidade == Granularidade.DIA ? inicio : YearMonth.from(inicio).atEndOfMonth();
            if (fim.isAfter(ate)) {
                fim = ate;
            }
            pontos.add(new Ponto(AgregacaoDiariaService.chaveDoBucket(granularidade, inicio), inicio, fim));
            inicio = fim.plusDays(1);
        }
        return pontos;
    }
}
