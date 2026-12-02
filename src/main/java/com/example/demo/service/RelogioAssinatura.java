package com.example.demo.service;

import com.example.demo.util.FusoBrasil;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;

/** Data de referência da cobrança (fuso de São Paulo). Os testes trocam o relógio para simular o passar dos dias. */
@Component
public class RelogioAssinatura {

    private volatile Clock relogio = Clock.systemUTC();

    public LocalDate hoje() {
        return FusoBrasil.hoje(relogio);
    }

    public LocalDateTime agora() {
        return LocalDateTime.now(relogio.withZone(ZoneId.systemDefault()));
    }

    public void usar(Clock relogio) {
        this.relogio = relogio;
    }
}
