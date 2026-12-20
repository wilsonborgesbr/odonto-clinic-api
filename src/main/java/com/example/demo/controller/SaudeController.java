package com.example.demo.controller;

import jakarta.annotation.PreDestroy;
import org.bson.Document;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

import java.time.Duration;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

/**
 * Saúde para o monitoramento: público e sem nenhum detalhe interno, só UP (200) ou DOWN (503). DOWN quando o MongoDB
 * não responde ao ping em até 2 segundos. Sem cache no cliente pelo cabeçalho padrão do Spring Security. O resultado
 * vale por 5 segundos, para chamadas repetidas não chegarem ao banco, e um ping travado é reaproveitado pelas chamadas
 * seguintes em vez de abrir outro.
 */
@RestController
public class SaudeController {

    public static final String CAMINHO = "/api/public/saude";

    public record Saude(String status) {}

    private final MongoTemplate mongoTemplate;
    private final long tempoMaximoNanos;
    private final long validadeNanos;
    private final ExecutorService executor = Executors.newSingleThreadExecutor(tarefa -> {
        Thread t = new Thread(tarefa, "saude-mongo");
        t.setDaemon(true);
        return t;
    });

    /** Um ping e quando ele começou: o prazo de 2 segundos conta do início dele, para todos que o aguardam. */
    private record Ping(CompletableFuture<Boolean> resultado, long iniciadoEm) {}

    private Ping emAndamento;
    private Boolean ultimo;
    private long verificadoEm;
    private long iniciadoDoUltimo = Long.MIN_VALUE;

    @Autowired
    public SaudeController(MongoTemplate mongoTemplate) {
        this(mongoTemplate, Duration.ofSeconds(2), Duration.ofSeconds(5));
    }

    SaudeController(MongoTemplate mongoTemplate, Duration tempoMaximo, Duration validade) {
        this.mongoTemplate = mongoTemplate;
        this.tempoMaximoNanos = tempoMaximo.toNanos();
        this.validadeNanos = validade.toNanos();
    }

    @PreDestroy
    void encerrar() {
        executor.shutdownNow();
    }

    @GetMapping(CAMINHO)
    public ResponseEntity<Saude> saude() {
        boolean ok = mongoResponde();
        return ResponseEntity.status(ok ? HttpStatus.OK : HttpStatus.SERVICE_UNAVAILABLE)
                .body(new Saude(ok ? "UP" : "DOWN"));
    }

    /**
     * UP só se o ping respondeu dentro do prazo contado do início dele. Quem chega com um ping já em andamento espera só
     * o que falta desse prazo, e ninguém espera além dele: um ping que responde depois do prazo vale DOWN para todos. O
     * resultado de um ping mais antigo nunca sobrescreve o de um mais novo.
     */
    boolean mongoResponde() {
        Ping ping;
        synchronized (this) {
            long agora = System.nanoTime();
            if (ultimo != null && agora - verificadoEm < validadeNanos) {
                return ultimo;
            }
            if (emAndamento == null || emAndamento.resultado().isDone()) {
                try {
                    emAndamento = new Ping(CompletableFuture.supplyAsync(this::ping, executor), agora);
                } catch (RejectedExecutionException e) {
                    return false;
                }
            }
            ping = emAndamento;
        }
        boolean ok;
        try {
            long restante = ping.iniciadoEm() + tempoMaximoNanos - System.nanoTime();
            ok = restante > 0 && ping.resultado().get(restante, TimeUnit.NANOSECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            ok = false;
        } catch (ExecutionException | TimeoutException e) {
            ok = false;
        }
        synchronized (this) {
            if (ping.iniciadoEm() >= iniciadoDoUltimo) {
                ultimo = ok;
                verificadoEm = System.nanoTime();
                iniciadoDoUltimo = ping.iniciadoEm();
            }
        }
        return ok;
    }

    private boolean ping() {
        try {
            mongoTemplate.executeCommand(new Document("ping", 1));
            return true;
        } catch (RuntimeException e) {
            return false;
        }
    }
}
