package com.example.demo.config;

import com.example.demo.config.RelatorioIndices.Indice;
import com.example.demo.model.ContaReceber;
import com.example.demo.service.AgregacaoDiariaService;
import com.example.demo.util.JanelaProdutividade.Granularidade;
import com.mongodb.client.MongoCollection;
import org.bson.Document;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIf;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.data.mongodb.core.MongoTemplate;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

import static org.junit.jupiter.api.Assertions.*;

@SpringBootTest(properties = "spring.mongodb.uri=mongodb://localhost:27017/tmp_teste_relatorio_indices")
@EnabledIf("mongoLocalDisponivel")
@ExtendWith(OutputCaptureExtension.class)
class RelatorioIndicesMongoLocalTest {

    static boolean mongoLocalDisponivel() {
        try (java.net.Socket socket = new java.net.Socket()) {
            socket.connect(new java.net.InetSocketAddress("localhost", 27017), 500);
            return true;
        } catch (java.io.IOException e) {
            return false;
        }
    }

    @Autowired MongoTemplate mongo;
    @Autowired RelatorioIndices indices;
    @Autowired AgregacaoDiariaService agregacao;

    @AfterAll
    static void derrubarBanco(@Autowired MongoTemplate mongo) {
        assertEquals("tmp_teste_relatorio_indices", mongo.getDb().getName());
        mongo.getDb().drop();
    }

    private MongoCollection<Document> colecao(Class<?> tipo) {
        return mongo.getCollection(mongo.getCollectionName(tipo));
    }

    /** nome -> campos da chave, de todas as coleções dos relatórios (sem o _id). */
    private Map<String, List<String>> existentes() {
        Map<String, List<String>> nomes = new TreeMap<>();
        RelatorioIndices.INDICES.stream().map(Indice::colecao).distinct().forEach(tipo -> {
            for (Document i : colecao(tipo).listIndexes()) {
                if (!"_id_".equals(i.getString("name")) && !ContaReceberIndices.PARCELA_GERADA_UNIQUE.equals(i.getString("name"))
                        && !ContaReceberIndices.DO_ORCAMENTO.equals(i.getString("name"))) {
                    nomes.put(i.getString("name"), new ArrayList<>(i.get("key", Document.class).keySet()));
                }
            }
        });
        return nomes;
    }

    private static Map<String, List<String>> previstos() {
        Map<String, List<String>> nomes = new TreeMap<>();
        RelatorioIndices.INDICES.forEach(i -> nomes.put(i.nome(), i.campos()));
        return nomes;
    }

    @Test
    void criadosNaSubida_ERodarDeNovoNaoMuda() {
        assertEquals(14, previstos().size(), "7 da Fase 1, 3 da Fase 2, 2 de estorno e crédito no cartão e 2 da Fase 3");
        assertEquals(previstos(), existentes());
        indices.criar();
        assertEquals(previstos(), existentes());
    }

    @Test
    void indiceEquivalenteComOutroNome_NaoEDuplicado() {
        Document chave = new Document("clinicaId", 1).append("status", 1).append("dataPagamento", 1);
        MongoCollection<Document> pagar = colecao(com.example.demo.model.ContaPagar.class);
        pagar.dropIndex("contas_pagar_clinica_status_pagamento");
        pagar.createIndex(new Document(chave).append("valor", 1), new com.mongodb.client.model.IndexOptions().name("feito_a_mao"));
        try {
            indices.criar();
            assertTrue(existentes().containsKey("feito_a_mao"));
            assertFalse(existentes().containsKey("contas_pagar_clinica_status_pagamento"), "já há um que começa pela mesma chave");
        } finally {
            pagar.dropIndex("feito_a_mao");
            indices.criar();
        }
        assertEquals(previstos(), existentes());
    }

    /**
     * Um índice feito à mão com o nome de um dos nossos, mas outra chave (ou a mesma chave com outras opções), faz o Mongo
     * recusar a criação. O log diz qual índice e o código do erro, sem dados de negócio, e os demais seguem sendo criados.
     */
    @Test
    void conflitoDeNomeOuDeOpcoes_RegistraOCodigoESegueComOsOutros(CapturedOutput saida) {
        MongoCollection<Document> pagar = colecao(com.example.demo.model.ContaPagar.class);
        MongoCollection<Document> receber = colecao(ContaReceber.class);
        MongoCollection<Document> agenda = colecao(com.example.demo.model.Agendamento.class);
        pagar.dropIndex("contas_pagar_clinica_status_pagamento");
        pagar.createIndex(new Document("clinicaId", 1).append("valor", 1),
                new com.mongodb.client.model.IndexOptions().name("contas_pagar_clinica_status_pagamento"));
        receber.dropIndex("contas_receber_clinica_recebimentos_data");
        receber.createIndex(new Document("clinicaId", 1).append("recebimentos.data", 1),
                new com.mongodb.client.model.IndexOptions().name("contas_receber_clinica_recebimentos_data").sparse(true));
        agenda.dropIndex("agendamentos_clinica_data_status");
        mongo.save(ContaReceber.builder().clinicaId("c-secreta").pacienteId("paciente-secreto").descricao("Canal no dente 16")
                .valorTotal(4321.0).build());
        try {
            indices.criar();
            String log = saida.getAll();
            assertTrue(log.contains("Não foi possível criar o índice contas_pagar_clinica_status_pagamento: erro 86 IndexKeySpecsConflict do MongoDB"), log);
            assertTrue(log.contains("Não foi possível criar o índice contas_receber_clinica_recebimentos_data: erro 8"), log);
            assertTrue(log.matches("(?s).*contas_receber_clinica_recebimentos_data: erro 8[56] Index(Options|KeySpecs)Conflict do MongoDB.*"), log);
            for (String dado : List.of("c-secreta", "paciente-secreto", "dente 16", "4321", "valor")) {
                assertFalse(log.contains(dado), "dado de negócio no log: " + dado);
            }
            assertTrue(existentes().containsKey("agendamentos_clinica_data_status"), "os demais índices continuam sendo criados");
            assertTrue(existentes().containsKey("contas_pagar_clinica_status_vencimento"));
        } finally {
            pagar.dropIndex("contas_pagar_clinica_status_pagamento");
            receber.dropIndex("contas_receber_clinica_recebimentos_data");
            mongo.remove(new org.springframework.data.mongodb.core.query.Query(), ContaReceber.class);
            indices.criar();
        }
        assertEquals(previstos(), existentes());
    }

    @Test
    void recebimentosDoPeriodo_UsamOIndice() {
        for (int i = 0; i < 50; i++) {
            mongo.save(ContaReceber.builder().clinicaId("c" + i % 5).pacienteId("p").descricao("c").valorTotal(10.0).recebimentos(List.of(
                    com.example.demo.model.Recebimento.builder().valor(10.0).data(LocalDate.of(2026, 1 + i % 12, 1)).build())).build());
        }
        mongo.getDb().runCommand(new Document("profile", 2));
        try {
            agregacao.resumirPagamentos("c1", LocalDate.of(2026, 1, 1), LocalDate.of(2026, 3, 31), Granularidade.MES);
        } finally {
            mongo.getDb().runCommand(new Document("profile", 0));
        }
        List<String> planos = new ArrayList<>();
        mongo.getCollection("system.profile").find(new Document("command.aggregate", "contas_receber"))
                .sort(new Document("ts", 1)).forEach(d -> planos.add(d.getString("planSummary")));
        assertEquals(2, planos.size(), planos.toString());
        assertTrue(planos.get(0).contains("recebimentos.data"), planos.toString());
        assertTrue(planos.get(1).contains("dataPagamento"), planos.toString());
    }
}
