package com.example.demo.controller;

import com.example.demo.dto.RegisterClinicaRequestDTO;
import com.example.demo.model.Clinica;
import com.example.demo.repository.ClinicaRepository;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIf;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

import java.time.LocalDateTime;
import java.util.UUID;

import static org.hamcrest.Matchers.aMapWithSize;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** Checagem pública do código no cadastro. Banco temporário próprio (derrubado ao final); ignorado sem Mongo. */
@SpringBootTest(properties = "spring.mongodb.uri=mongodb://localhost:27017/tmp_teste_clinica_disponivel")
@AutoConfigureMockMvc
@EnabledIf("mongoLocalDisponivel")
class ClinicaDisponivelIntegracaoTest {

    static boolean mongoLocalDisponivel() {
        try (java.net.Socket socket = new java.net.Socket()) {
            socket.connect(new java.net.InetSocketAddress("localhost", 27017), 500);
            return true;
        } catch (java.io.IOException e) {
            return false;
        }
    }

    @Autowired MockMvc mvc;
    @Autowired ClinicaRepository clinicaRepository;

    @AfterAll
    static void derrubarBanco(@Autowired MongoTemplate mongo) {
        mongo.getDb().drop();
    }

    private static String ipNovo() {
        return "ip-" + UUID.randomUUID();
    }

    private ResultActions consultar(String codigo, String ip) throws Exception {
        var req = get("/auth/clinica-disponivel");
        if (codigo != null) {
            req.param("codigo", codigo);
        }
        return mvc.perform(req.with(r -> { r.setRemoteAddr(ip); return r; }));
    }

    private String codigoNovo() {
        return "livre-" + UUID.randomUUID().toString().substring(0, 8);
    }

    @Test
    void codigoLivre_SemLogin_RespondeDisponivel_ESoEsseCampo() throws Exception {
        consultar(codigoNovo(), ipNovo())
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.disponivel").value(true))
                .andExpect(jsonPath("$", aMapWithSize(1)));
    }

    @Test
    void codigoEmUso_RespondeIndisponivel_SemVazarDadosDaClinica() throws Exception {
        String codigo = "em-uso-" + UUID.randomUUID().toString().substring(0, 8);
        clinicaRepository.save(Clinica.builder().codigo(codigo).nome("Clínica Sigilosa").ativo(true)
                .createdAt(LocalDateTime.now()).updatedAt(LocalDateTime.now()).build());

        consultar(codigo, ipNovo())
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.disponivel").value(false))
                .andExpect(jsonPath("$", aMapWithSize(1)));
    }

    @Test
    void codigoComHifens_ENosLimitesDeTamanho_EAceito() throws Exception {
        String ip = ipNovo();
        consultar("a-b-" + UUID.randomUUID().toString().substring(0, 4), ip).andExpect(status().isOk());
        consultar("ab1" + UUID.randomUUID().toString().replace("-", "").substring(0, 1), ip).andExpect(status().isOk());
        consultar("c" + "x".repeat(38) + "9", ip).andExpect(status().isOk());
    }

    @Test
    void formatoInvalido_Responde400NoCampoClinicaCodigo_ComAMensagemDoCadastro() throws Exception {
        String ip = ipNovo();
        String[] invalidos = {"abc", "-abcd", "abcd-", "Clinica", "com espaco", "com_sublinhado", "ç" + "abcd",
                "c" + "x".repeat(39) + "9", ""};
        for (String codigo : invalidos) {
            consultar(codigo, ip)
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.mensagem.clinicaCodigo").value(RegisterClinicaRequestDTO.MSG_CODIGO));
        }
        consultar(null, ip)
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.mensagem.clinicaCodigo").value(RegisterClinicaRequestDTO.MSG_CODIGO));
    }

    @Test
    void acimaDoLimitePorIp_Responde429_EOutroIpSegueLiberado() throws Exception {
        String ip = ipNovo();
        for (int i = 0; i < AuthController.MAX_CONSULTAS_CODIGO_POR_IP; i++) {
            consultar(codigoNovo(), ip).andExpect(status().isOk());
        }
        consultar(codigoNovo(), ip)
                .andExpect(status().isTooManyRequests())
                .andExpect(jsonPath("$.mensagem").value(AuthController.MSG_LIMITE_CONSULTA_CODIGO));
        consultar("abc", ip).andExpect(status().isTooManyRequests());

        consultar(codigoNovo(), ipNovo()).andExpect(status().isOk());
    }
}
