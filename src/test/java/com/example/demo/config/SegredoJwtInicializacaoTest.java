package com.example.demo.config;

import com.example.demo.DemoApplication;
import com.mongodb.client.MongoClients;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIf;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.context.ConfigurableApplicationContext;

import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

/**
 * Sobe a aplicação de verdade, com o application.properties real e sem o segredo fixo dos testes
 * (src/test/resources/config), como a produção sobe: sem perfil e com o segredo vindo da linha de comando.
 */
@EnabledIf("mongoLocalDisponivel")
class SegredoJwtInicializacaoTest {

    private static final String BANCO = "tmp_teste_inicializacao_jwt";
    private static final String SEGREDO_FORTE = "0123456789abcdef".repeat(4);

    static boolean mongoLocalDisponivel() {
        try (java.net.Socket socket = new java.net.Socket()) {
            socket.connect(new java.net.InetSocketAddress("localhost", 27017), 500);
            return true;
        } catch (java.io.IOException e) {
            return false;
        }
    }

    @AfterAll
    static void derrubarBanco() {
        try (var cliente = MongoClients.create("mongodb://localhost:27017")) {
            cliente.getDatabase(BANCO).drop();
        }
    }

    private static ConfigurableApplicationContext subir(String... argsExtras) {
        String[] base = {
                "--spring.config.location=classpath:/",
                "--spring.mongodb.uri=mongodb://localhost:27017/" + BANCO,
                "--server.port=0"};
        return new SpringApplicationBuilder(DemoApplication.class)
                .run(Stream.concat(Stream.of(base), Stream.of(argsExtras)).toArray(String[]::new));
    }

    private static String mensagens(Throwable erro) {
        StringBuilder sb = new StringBuilder();
        for (Throwable t = erro; t != null; t = t.getCause()) sb.append(t.getMessage()).append('\n');
        return sb.toString();
    }

    @Test
    void semJwtSecret_NaoSobe_EmVezDeUsarUmValorPadrao() {
        assumeTrue(System.getenv("JWT_SECRET") == null && System.getProperty("JWT_SECRET") == null,
                "JWT_SECRET definido nesta máquina; o cenário sem segredo não se aplica");
        Throwable erro = assertThrows(Throwable.class, () -> subir().close());
        assertTrue(mensagens(erro).contains("JWT_SECRET"), mensagens(erro));
    }

    @Test
    void jwtSecretCurto_NaoSobe_ESemExporOValor() {
        String curto = "fallback-local-apenas";
        Throwable erro = assertThrows(Throwable.class, () -> subir("--JWT_SECRET=" + curto).close());
        String texto = mensagens(erro);
        assertTrue(texto.contains("JWT_SECRET ausente ou fraco"), texto);
        assertFalse(texto.contains(curto), "a mensagem não pode trazer o segredo");
    }

    @Test
    void jwtSecretPelaLinhaDeComando_ComoNaProducao_Sobe() {
        try (var ctx = subir("--api.security.token.secret=" + SEGREDO_FORTE)) {
            assertTrue(ctx.isActive());
        }
    }

    @Test
    void perfilLocal_SobeSemJwtSecret_ComOValorFixoDeDesenvolvimento() {
        try (var ctx = subir("--spring.profiles.active=local")) {
            assertTrue(ctx.isActive());
        }
    }
}
