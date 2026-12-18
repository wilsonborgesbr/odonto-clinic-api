package com.example.demo.service;

import com.example.demo.model.ContaReceber;
import org.bson.Document;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIf;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.data.mongodb.core.MongoTemplate;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Random;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Faixa de anos com entrada no caixa: a busca pelas pontas do índice tem de dar o mesmo que agregar a clínica inteira
 * pela regra do caixa. Banco temporário próprio; ignorado sem Mongo local.
 */
@SpringBootTest(properties = "spring.mongodb.uri=mongodb://localhost:27017/tmp_teste_faixa_anos_pagamentos")
@EnabledIf("mongoLocalDisponivel")
class FaixaDeAnosPagamentosMongoLocalTest {

    static boolean mongoLocalDisponivel() {
        try (java.net.Socket socket = new java.net.Socket()) {
            socket.connect(new java.net.InetSocketAddress("localhost", 27017), 500);
            return true;
        } catch (java.io.IOException e) {
            return false;
        }
    }

    @Autowired AgregacaoDiariaService agregacao;
    @Autowired MongoTemplate mongo;

    @AfterAll
    static void derrubarBanco(@Autowired MongoTemplate mongo) {
        mongo.getDb().drop();
    }

    private static String clinica() {
        return "faixa-" + UUID.randomUUID();
    }

    private static Document recebimento(LocalDateTime data, double valor, boolean estornado) {
        Document r = new Document("data", AgregacaoDiariaService.paraData(data)).append("valor", valor).append("forma", "PIX");
        r.append("estornadoEm", estornado ? AgregacaoDiariaService.paraData(data.plusDays(1)) : null);
        return r;
    }

    private static Document ativo(int ano, int mes, int dia) {
        return recebimento(LocalDateTime.of(ano, mes, dia, 10, 0), 100, false);
    }

    private static Document estornado(int ano, int mes, int dia) {
        return recebimento(LocalDateTime.of(ano, mes, dia, 10, 0), 100, true);
    }

    private void conta(String clinicaId, Document... recebimentos) {
        mongo.getCollection(mongo.getCollectionName(ContaReceber.class)).insertOne(new Document("clinicaId", clinicaId)
                .append("status", "PAGO").append("valorTotal", 1000.0).append("recebimentos", List.of(recebimentos)));
    }

    private void legado(String clinicaId, LocalDate pagoEm, double valorPago) {
        mongo.getCollection(mongo.getCollectionName(ContaReceber.class)).insertOne(new Document("clinicaId", clinicaId)
                .append("status", "PAGO").append("valorTotal", valorPago).append("valorPago", valorPago)
                .append("dataPagamento", AgregacaoDiariaService.paraData(pagoEm)).append("recebimentos", List.of()));
    }

    @Test
    void clinicaSemEntrada_Nula() {
        String c = clinica();
        conta(c, estornado(2024, 5, 1));
        assertNull(agregacao.faixaDeAnosPagamentos(clinica()));
        assertNull(agregacao.faixaDeAnosPagamentos(c), "só estornado não é entrada");
    }

    @Test
    void umRecebimento_UmAno_EOutraClinicaNaoInterfere() {
        String c = clinica();
        conta(c, ativo(2024, 6, 10));
        conta(clinica(), ativo(2015, 1, 1), ativo(2035, 1, 1));
        assertArrayEquals(new int[]{2024, 2024}, agregacao.faixaDeAnosPagamentos(c));
    }

    @Test
    void anosDasPontasSoComEstornoOuValorZero_SaoPulados() {
        String c = clinica();
        conta(c, estornado(2019, 3, 1), ativo(2021, 8, 1));
        conta(c, ativo(2023, 2, 1));
        conta(c, recebimento(LocalDateTime.of(2026, 4, 1, 9, 0), 0, false));
        conta(c, estornado(2027, 1, 5));
        conta(c, estornado(2020, 7, 7));
        assertArrayEquals(new int[]{2021, 2023}, agregacao.faixaDeAnosPagamentos(c));
    }

    @Test
    void entradaLongeDaPontaNoMesmoAno_ContaOAno() {
        String c = clinica();
        conta(c, estornado(2022, 1, 3), ativo(2022, 12, 20));
        conta(c, estornado(2025, 12, 28));
        conta(c, ativo(2025, 2, 1));
        assertArrayEquals(new int[]{2022, 2025}, agregacao.faixaDeAnosPagamentos(c));
    }

    @Test
    void valorLiquidoPositivoComValorZero_ContaComoEntrada() {
        String c = clinica();
        conta(c, recebimento(LocalDateTime.of(2024, 3, 3, 8, 0), 0, false).append("valorLiquido", 50.0));
        assertArrayEquals(new int[]{2024, 2024}, agregacao.faixaDeAnosPagamentos(c));
    }

    @Test
    void viradaDoAno_NoFusoDeGravacao() {
        String c = clinica();
        conta(c, recebimento(LocalDateTime.of(2025, 12, 31, 23, 30), 10, false));
        conta(c, recebimento(LocalDateTime.of(2027, 1, 1, 0, 0), 10, false));
        assertArrayEquals(new int[]{2025, 2027}, agregacao.faixaDeAnosPagamentos(c));
        String d = clinica();
        conta(d, recebimento(LocalDateTime.of(2027, 1, 1, 0, 0), 10, false), estornado(2027, 1, 2));
        conta(d, recebimento(LocalDateTime.of(2026, 12, 31, 23, 59), 10, true));
        assertArrayEquals(new int[]{2027, 2027}, agregacao.faixaDeAnosPagamentos(d));
    }

    @Test
    void recebimentoSemData_NaoEnganaAPonta() {
        String c = clinica();
        conta(c, new Document("valor", 80.0).append("estornadoEm", null), ativo(2024, 5, 5));
        conta(c, ativo(2020, 9, 9));
        assertArrayEquals(new int[]{2020, 2024}, agregacao.faixaDeAnosPagamentos(c));
    }

    @Test
    void contaPagaAntesDoHistorico_EntraNaFaixa() {
        String c = clinica();
        legado(c, LocalDate.of(2018, 5, 5), 200);
        assertArrayEquals(new int[]{2018, 2018}, agregacao.faixaDeAnosPagamentos(c));
        conta(c, ativo(2022, 1, 1));
        legado(c, LocalDate.of(2029, 1, 1), 50);
        assertArrayEquals(new int[]{2018, 2029}, agregacao.faixaDeAnosPagamentos(c));
    }

    @Test
    void aleatorio_IgualAoCalculoDireto() {
        Random sorteio = new Random(20261218L);
        for (int rodada = 0; rodada < 25; rodada++) {
            String c = clinica();
            List<Document> todos = new ArrayList<>();
            int contas = 1 + sorteio.nextInt(12);
            for (int i = 0; i < contas; i++) {
                int quantos = 1 + sorteio.nextInt(3);
                Document[] recebimentos = new Document[quantos];
                for (int j = 0; j < quantos; j++) {
                    LocalDateTime data = LocalDateTime.of(2018 + sorteio.nextInt(10), 1 + sorteio.nextInt(12), 1 + sorteio.nextInt(28),
                            sorteio.nextInt(24), sorteio.nextInt(60));
                    double valor = sorteio.nextInt(5) == 0 ? 0 : 1 + sorteio.nextInt(300);
                    recebimentos[j] = recebimento(data, valor, sorteio.nextInt(3) == 0);
                    todos.add(recebimentos[j]);
                }
                conta(c, recebimentos);
            }
            assertArrayEquals(esperado(todos), agregacao.faixaDeAnosPagamentos(c), "rodada " + rodada);
        }
    }

    private static int[] esperado(List<Document> recebimentos) {
        Integer menor = null;
        Integer maior = null;
        for (Document r : recebimentos) {
            if (r.get("estornadoEm") != null || r.getDouble("valor") <= 0) {
                continue;
            }
            int ano = ((Date) r.get("data")).toInstant().atZone(com.example.demo.util.FusoGravacao.zona()).getYear();
            menor = menor == null ? ano : Math.min(menor, ano);
            maior = maior == null ? ano : Math.max(maior, ano);
        }
        return menor == null ? null : new int[]{menor, maior};
    }
}
