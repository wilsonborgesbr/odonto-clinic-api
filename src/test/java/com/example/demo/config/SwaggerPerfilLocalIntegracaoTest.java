package com.example.demo.config;

import com.example.demo.email.EmailService;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIf;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;

/** O Swagger fica desligado por padrão (produção) e continua disponível no perfil local de desenvolvimento. */
@EnabledIf("mongoLocalDisponivel")
@ActiveProfiles("local")
@SpringBootTest(properties = {
        "spring.mongodb.uri=mongodb://localhost:27017/tmp_teste_swagger_local",
        "app.frontend-url=https://bokka.com.br"})
@AutoConfigureMockMvc
class SwaggerPerfilLocalIntegracaoTest {

    static boolean mongoLocalDisponivel() {
        try (java.net.Socket socket = new java.net.Socket()) {
            socket.connect(new java.net.InetSocketAddress("localhost", 27017), 500);
            return true;
        } catch (java.io.IOException e) {
            return false;
        }
    }

    @Autowired
    MockMvc mvc;

    @MockitoBean
    EmailService emailService;

    @AfterAll
    static void derrubarBanco(@Autowired MongoTemplate mongo) {
        mongo.getDb().drop();
    }

    @Test
    void swaggerAbreSemLoginNoPerfilLocal() throws Exception {
        var docs = mvc.perform(get("/v3/api-docs")).andReturn().getResponse();
        assertEquals(200, docs.getStatus());
        assertTrue(docs.getContentAsString().contains("/auth/register-clinica"));
        assertEquals(200, mvc.perform(get("/swagger-ui/index.html")).andReturn().getResponse().getStatus());
    }
}
