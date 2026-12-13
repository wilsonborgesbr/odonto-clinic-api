package com.example.demo.config;

import com.example.demo.DemoApplication;
import com.mongodb.client.MongoClients;
import org.bson.Document;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.condition.EnabledIf;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.builder.SpringApplicationBuilder;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

/**
 * A antiga flag de migração (bokka.migration.drop-all-on-startup / BOKKA_DROP_ALL) apagava o banco inteiro ao subir.
 * Ela foi removida: mesmo chegando true por engano, nada é apagado, com ou sem o perfil local.
 */
@EnabledIf("mongoLocalDisponivel")
class BancoPreservadoNaInicializacaoTest {

    private static final String URI = "mongodb://localhost:27017";
    private static final String BANCO = "tmp_teste_banco_preservado";
    private static final List<String> COLECOES = List.of("users", "clinicas", "pacientes", "contas_receber");

    static boolean mongoLocalDisponivel() {
        try (java.net.Socket socket = new java.net.Socket()) {
            socket.connect(new java.net.InetSocketAddress("localhost", 27017), 500);
            return true;
        } catch (java.io.IOException e) {
            return false;
        }
    }

    @AfterEach
    void derrubarBanco() {
        try (var cliente = MongoClients.create(URI)) {
            cliente.getDatabase(BANCO).drop();
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"default", "local"})
    void flagDeApagarOBancoLigadaPorEngano_NaoApagaNada(String perfil) {
        try (var cliente = MongoClients.create(URI)) {
            var banco = cliente.getDatabase(BANCO);
            banco.drop();
            COLECOES.forEach(c -> banco.getCollection(c).insertOne(new Document("marcador", "nao-apagar")));

            var app = new SpringApplicationBuilder(DemoApplication.class);
            if (!perfil.equals("default")) app.profiles(perfil);
            try (var ctx = app.run(
                    "--spring.mongodb.uri=" + URI + "/" + BANCO,
                    "--server.port=0",
                    "--bokka.migration.drop-all-on-startup=true",
                    "--BOKKA_DROP_ALL=true")) {
                for (String colecao : COLECOES) {
                    assertEquals(1, banco.getCollection(colecao).countDocuments(new Document("marcador", "nao-apagar")),
                            "coleção apagada na inicialização: " + colecao);
                }
                assertFalse(ctx.containsBean("cleanDbOnStartup"));
            }
        }
    }
}
