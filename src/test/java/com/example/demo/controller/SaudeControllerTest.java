package com.example.demo.controller;

import org.bson.Document;
import org.junit.jupiter.api.Test;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.http.ResponseEntity;

import java.time.Duration;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

/** Regras do UP/DOWN sem banco: falha, travamento, validade do resultado e reaproveitamento do ping em andamento. */
class SaudeControllerTest {

    private static final Duration CURTO = Duration.ofMillis(200);

    @Test
    void mongoRespondendo_Up200() {
        MongoTemplate mongo = mock(MongoTemplate.class);
        ResponseEntity<SaudeController.Saude> r = new SaudeController(mongo, CURTO, Duration.ZERO).saude();
        assertEquals(200, r.getStatusCode().value());
        assertEquals("UP", r.getBody().status());
        verify(mongo).executeCommand(new Document("ping", 1));
    }

    @Test
    void mongoComErro_Down503_SemDetalhe() {
        MongoTemplate mongo = mock(MongoTemplate.class);
        when(mongo.executeCommand(any(Document.class))).thenThrow(new RuntimeException("mongodb://segredo@host recusou"));
        ResponseEntity<SaudeController.Saude> r = new SaudeController(mongo, CURTO, Duration.ZERO).saude();
        assertEquals(503, r.getStatusCode().value());
        assertEquals(new SaudeController.Saude("DOWN"), r.getBody());
    }

    @Test
    void mongoTravado_Down503NoTempoMaximo_EOPingTravadoEReaproveitado() throws Exception {
        MongoTemplate mongo = mock(MongoTemplate.class);
        CountDownLatch solta = new CountDownLatch(1);
        when(mongo.executeCommand(any(Document.class))).thenAnswer(i -> {
            solta.await(10, TimeUnit.SECONDS);
            return new Document("ok", 1);
        });
        SaudeController saude = new SaudeController(mongo, CURTO, Duration.ZERO);
        long inicio = System.nanoTime();
        assertEquals(503, saude.saude().getStatusCode().value());
        assertEquals(503, saude.saude().getStatusCode().value());
        assertTrue(Duration.ofNanos(System.nanoTime() - inicio).toMillis() < 2_000, "não espera o banco travado");
        verify(mongo, times(1)).executeCommand(any(Document.class));
        solta.countDown();
        Thread.sleep(300);
        verify(mongo, times(1)).executeCommand(any(Document.class));
    }

    @Test
    void resultadoValePelaValidade_DepoisConsultaDeNovo() throws Exception {
        MongoTemplate mongo = mock(MongoTemplate.class);
        SaudeController saude = new SaudeController(mongo, CURTO, Duration.ofMillis(300));
        assertTrue(saude.mongoResponde());
        when(mongo.executeCommand(any(Document.class))).thenThrow(new RuntimeException("caiu"));
        assertTrue(saude.mongoResponde(), "dentro da validade usa o último resultado");
        verify(mongo, times(1)).executeCommand(any(Document.class));
        Thread.sleep(400);
        assertFalse(saude.mongoResponde(), "vencida a validade, consulta de novo");
        verify(mongo, times(2)).executeCommand(any(Document.class));
    }

    @Test
    void pingLentoComChamadaSobreposta_NaoGravaUpDepoisDoPrazo() throws Exception {
        MongoTemplate mongo = mock(MongoTemplate.class);
        when(mongo.executeCommand(any(Document.class))).thenAnswer(i -> {
            Thread.sleep(400);
            return new Document("ok", 1);
        });
        SaudeController saude = new SaudeController(mongo, Duration.ofMillis(200), Duration.ofSeconds(30));
        var primeira = java.util.concurrent.CompletableFuture.supplyAsync(saude::mongoResponde);
        Thread.sleep(120);
        long inicio = System.nanoTime();
        boolean sobreposta = saude.mongoResponde();
        long esperou = Duration.ofNanos(System.nanoTime() - inicio).toMillis();
        assertFalse(sobreposta, "o ping passou do prazo");
        assertTrue(esperou < 200, "quem chega no meio espera só o que falta do prazo do ping, esperou " + esperou + " ms");
        assertFalse(primeira.get(2, TimeUnit.SECONDS));
        Thread.sleep(500);
        assertFalse(saude.mongoResponde(), "a resposta atrasada do ping não vira UP no cache");
        verify(mongo, times(1)).executeCommand(any(Document.class));
    }

    @Test
    void pingQueRespondeDepoisDoPrazo_ValeDown() throws Exception {
        MongoTemplate mongo = mock(MongoTemplate.class);
        when(mongo.executeCommand(any(Document.class))).thenAnswer(i -> {
            Thread.sleep(300);
            return new Document("ok", 1);
        });
        SaudeController saude = new SaudeController(mongo, Duration.ofMillis(200), Duration.ZERO);
        assertFalse(saude.mongoResponde());
        Thread.sleep(300);
        when(mongo.executeCommand(any(Document.class))).thenReturn(new Document("ok", 1));
        assertTrue(saude.mongoResponde(), "o ping seguinte, rápido, volta a UP");
    }

    @Test
    void encerrado_ParaOExecutor_ERespondeDownSemTravar() {
        MongoTemplate mongo = mock(MongoTemplate.class);
        SaudeController saude = new SaudeController(mongo, CURTO, Duration.ZERO);
        assertTrue(saude.mongoResponde());
        saude.encerrar();
        assertTrue(((java.util.concurrent.ExecutorService) org.springframework.test.util.ReflectionTestUtils
                .getField(saude, "executor")).isShutdown());
        assertEquals(503, saude.saude().getStatusCode().value());
        verify(mongo, times(1)).executeCommand(any(Document.class));
    }
}
