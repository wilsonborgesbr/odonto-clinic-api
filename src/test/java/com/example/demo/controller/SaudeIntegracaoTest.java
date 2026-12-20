package com.example.demo.controller;

import com.example.demo.email.EmailService;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIf;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

/** Saúde pública para o monitoramento, pelo filtro de segurança real. Banco temporário próprio; ignorado sem Mongo local. */
@SpringBootTest(properties = {"spring.mongodb.uri=mongodb://localhost:27017/tmp_teste_saude",
        "app.frontend-url=https://bokka.com.br"})
@AutoConfigureMockMvc
@EnabledIf("mongoLocalDisponivel")
class SaudeIntegracaoTest {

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

    @Test
    void semLogin_RespondeUp_SoComOCampoStatus_ESemCache() throws Exception {
        MockHttpServletResponse r = mvc.perform(get(SaudeController.CAMINHO)).andReturn().getResponse();
        assertEquals(200, r.getStatus());
        assertEquals("{\"status\":\"UP\"}", r.getContentAsString());
        assertTrue(r.getHeader("Cache-Control").contains("no-store"));
    }

    @Test
    void tokenInvalido_NaoAtrapalha() throws Exception {
        MockHttpServletResponse r = mvc.perform(get(SaudeController.CAMINHO).header("Authorization", "Bearer lixo"))
                .andReturn().getResponse();
        assertTrue(r.getStatus() == 200 || r.getStatus() == 401, "veio " + r.getStatus());
        assertFalse(r.getContentAsString().contains("mongo"), r.getContentAsString());
    }

    @Test
    void soGet_EOActuatorNaoExiste() throws Exception {
        assertNotEquals(200, mvc.perform(post(SaudeController.CAMINHO)).andReturn().getResponse().getStatus());
        for (String caminho : new String[]{"/actuator", "/actuator/health", "/api/public/saude/detalhes"}) {
            assertNotEquals(200, mvc.perform(get(caminho)).andReturn().getResponse().getStatus(), caminho);
        }
    }
}
