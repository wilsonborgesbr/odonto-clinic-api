package com.example.demo.controller;

import com.example.demo.email.EmailService;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIf;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import tools.jackson.databind.json.JsonMapper;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

/**
 * Rotas públicas que recebem um token de e-mail: limite por IP, 429 com a mesma mensagem das demais validações e
 * contagem separada por rota e por IP. Banco temporário próprio; ignorado sem Mongo local.
 */
@SpringBootTest(properties = {"spring.mongodb.uri=mongodb://localhost:27017/tmp_teste_limite_token",
        "app.frontend-url=https://bokka.com.br"})
@AutoConfigureMockMvc
@EnabledIf("mongoLocalDisponivel")
class LimiteTokenPublicoIntegracaoTest {

    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final String SENHA = "Senha#Forte2026";
    private static final Map<String, String> ROTAS = new LinkedHashMap<>();

    static {
        ROTAS.put("/auth/validar-token", "{\"token\":\"%s\",\"tipo\":\"RESET_SENHA\"}");
        ROTAS.put("/auth/redefinir-senha", "{\"token\":\"%s\",\"novaSenha\":\"" + SENHA + "\"}");
        ROTAS.put("/auth/ativar-conta", "{\"token\":\"%s\",\"novaSenha\":\"" + SENHA + "\"}");
        ROTAS.put("/auth/confirmar-email", "{\"token\":\"%s\"}");
    }

    static boolean mongoLocalDisponivel() {
        try (java.net.Socket socket = new java.net.Socket()) {
            socket.connect(new java.net.InetSocketAddress("localhost", 27017), 500);
            return true;
        } catch (java.io.IOException e) {
            return false;
        }
    }

    @Autowired MockMvc mvc;
    @MockitoBean EmailService emailService;

    @AfterAll
    static void derrubarBanco(@Autowired MongoTemplate mongo) {
        mongo.getDb().drop();
    }

    private static String ipNovo() {
        return "10.99." + UUID.randomUUID();
    }

    private MockHttpServletResponse chamar(String rota, String ip) throws Exception {
        String corpo = String.format(ROTAS.get(rota), "token-inexistente-" + UUID.randomUUID());
        return mvc.perform(post(rota).contentType(MediaType.APPLICATION_JSON).content(corpo)
                .with(r -> { r.setRemoteAddr(ip); return r; })).andReturn().getResponse();
    }

    @Test
    void cadaRota_AteOLimitePassa_DepoisResponde429_EOutroIpSegueLiberado() throws Exception {
        for (String rota : ROTAS.keySet()) {
            String ip = ipNovo();
            for (int i = 0; i < AuthController.MAX_USOS_DE_TOKEN_POR_IP; i++) {
                MockHttpServletResponse r = chamar(rota, ip);
                assertEquals(400, r.getStatus(), rota + " tentativa " + (i + 1) + ": " + r.getContentAsString());
            }
            MockHttpServletResponse barrada = chamar(rota, ip);
            assertEquals(429, barrada.getStatus(), rota + ": " + barrada.getContentAsString());
            assertEquals(AuthController.MSG_LIMITE_TOKEN,
                    JSON.readTree(barrada.getContentAsString(java.nio.charset.StandardCharsets.UTF_8)).get("mensagem").asString(), rota);
            assertEquals(400, chamar(rota, ipNovo()).getStatus(), rota + ": outro IP não é afetado");
        }
    }

    @Test
    void asRotasContamSeparadas_NoMesmoIp() throws Exception {
        String ip = ipNovo();
        for (int i = 0; i < AuthController.MAX_USOS_DE_TOKEN_POR_IP; i++) {
            chamar("/auth/validar-token", ip);
        }
        assertEquals(429, chamar("/auth/validar-token", ip).getStatus());
        for (String rota : ROTAS.keySet()) {
            if (!rota.equals("/auth/validar-token")) {
                assertEquals(400, chamar(rota, ip).getStatus(), rota + " não herda o limite de outra rota");
            }
        }
    }

    @Test
    void limiteNaoMudaAMensagemDoTokenInvalido_NemVazaSeOTokenExiste() throws Exception {
        MockHttpServletResponse r = chamar("/auth/confirmar-email", ipNovo());
        assertEquals(400, r.getStatus());
        assertFalse(r.getContentAsString().contains("token-inexistente"), "a resposta não ecoa o token");
    }
}
