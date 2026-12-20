package com.example.demo.controller;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIf;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.data.mongodb.core.MongoTemplate;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.NetworkInterface;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.Collections;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

/**
 * IP do cliente pelo Tomcat de verdade (RemoteIpValve), não pelo MockMvc. Só o loopback (o Nginx da própria VPS) pode
 * informar o IP pelo X-Forwarded-For; de qualquer outro endereço, mesmo de rede privada, o cabeçalho forjado é ignorado e o
 * limite por IP conta o endereço da conexão. Banco temporário próprio; ignorado sem Mongo local.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = "spring.mongodb.uri=mongodb://localhost:27017/tmp_teste_proxy_confiavel")
@EnabledIf("mongoLocalDisponivel")
class ProxyConfiavelIntegracaoTest {

    static boolean mongoLocalDisponivel() {
        try (Socket socket = new Socket()) {
            socket.connect(new InetSocketAddress("localhost", 27017), 500);
            return true;
        } catch (IOException e) {
            return false;
        }
    }

    @LocalServerPort int porta;

    @AfterAll
    static void derrubarBanco(@Autowired MongoTemplate mongo) {
        mongo.getDb().drop();
    }

    /** Um endereço IPv4 desta máquina que não é loopback: faz o papel de "quem vem de fora" sem sair da máquina. */
    private static InetAddress enderecoDeRede() throws IOException {
        for (NetworkInterface placa : Collections.list(NetworkInterface.getNetworkInterfaces())) {
            if (!placa.isUp() || placa.isLoopback()) {
                continue;
            }
            for (InetAddress endereco : Collections.list(placa.getInetAddresses())) {
                if (endereco instanceof Inet4Address && !endereco.isLoopbackAddress() && !endereco.isLinkLocalAddress()) {
                    return endereco;
                }
            }
        }
        return null;
    }

    private int confirmarEmail(InetAddress origem, String xForwardedFor) throws IOException {
        byte[] corpo = ("{\"token\":\"inexistente-" + UUID.randomUUID() + "\"}").getBytes(StandardCharsets.UTF_8);
        try (Socket socket = new Socket()) {
            socket.bind(new InetSocketAddress(origem, 0));
            socket.connect(new InetSocketAddress(origem, porta), 2000);
            socket.setSoTimeout(10_000);
            String cabecalho = "POST /auth/confirmar-email HTTP/1.1\r\nHost: localhost\r\nContent-Type: application/json\r\n"
                    + "Content-Length: " + corpo.length + "\r\n"
                    + (xForwardedFor == null ? "" : "X-Forwarded-For: " + xForwardedFor + "\r\n")
                    + "Connection: close\r\n\r\n";
            OutputStream saida = socket.getOutputStream();
            saida.write(cabecalho.getBytes(StandardCharsets.US_ASCII));
            saida.write(corpo);
            saida.flush();
            InputStream entrada = socket.getInputStream();
            StringBuilder linha = new StringBuilder();
            for (int b = entrada.read(); b != -1 && b != '\n'; b = entrada.read()) {
                linha.append((char) b);
            }
            return Integer.parseInt(linha.toString().split(" ")[1]);
        }
    }

    private static String ipQualquer() {
        return "203.0.113." + (1 + (int) (Math.random() * 250));
    }

    @Test
    void deForaDoLoopback_XForwardedForForjadoNaoMudaOIpDoLimite() throws Exception {
        InetAddress deFora = enderecoDeRede();
        assumeTrue(deFora != null, "máquina sem endereço de rede além do loopback");
        for (int i = 0; i < AuthController.MAX_USOS_DE_TOKEN_POR_IP; i++) {
            assertEquals(400, confirmarEmail(deFora, ipQualquer() + ", " + ipQualquer()), "tentativa " + (i + 1));
        }
        assertEquals(429, confirmarEmail(deFora, ipQualquer()), "todas contaram no IP da conexão, não no cabeçalho");
    }

    @Test
    void doLoopback_ONginxInformaOIpDoCliente() throws Exception {
        InetAddress nginx = InetAddress.getByName("127.0.0.1");
        for (int i = 0; i <= AuthController.MAX_USOS_DE_TOKEN_POR_IP; i++) {
            assertEquals(400, confirmarEmail(nginx, "198.51.100." + (i + 1)), "cada cliente conta à parte: " + (i + 1));
        }
        String cliente = "198.51.100.250";
        for (int i = 0; i < AuthController.MAX_USOS_DE_TOKEN_POR_IP; i++) {
            assertEquals(400, confirmarEmail(nginx, cliente));
        }
        assertEquals(429, confirmarEmail(nginx, cliente), "o mesmo cliente atrás do Nginx bate no limite");
    }
}
