package com.example.demo.controller;

import com.example.demo.enums.CicloAssinaturaEnum;
import com.example.demo.enums.PlanoEnum;
import com.example.demo.enums.RoleEnum;
import com.example.demo.model.Clinica;
import com.example.demo.model.Dentista;
import com.example.demo.model.Funcionario;
import com.example.demo.model.Paciente;
import com.example.demo.model.User;
import com.example.demo.util.FusoBrasil;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIf;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.HttpMethod;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.mock.web.MockMultipartFile;
import tools.jackson.databind.JsonNode;
import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;

/** Fotos de dentistas, funcionários e pacientes (docs/contrato-fotos-cadastros.md). */
@SpringBootTest(properties = {"spring.mongodb.uri=mongodb://localhost:27017/tmp_teste_foto_cadastro",
        "bokka.arquivos.pasta=${java.io.tmpdir}/bokka-teste-fotos-cadastros",
        "asaas.webhook-token=" + AssinaturaTestBase.TOKEN_WEBHOOK})
@AutoConfigureMockMvc
@EnabledIf("com.example.demo.controller.AssinaturaTestBase#mongoLocalDisponivel")
class FotoCadastroIntegracaoTest extends AssinaturaTestBase {

    private static final byte[] JPEG = {(byte) 0xFF, (byte) 0xD8, (byte) 0xFF, (byte) 0xE0, 9, 9};
    private static final byte[] WEBP = {'R', 'I', 'F', 'F', 4, 0, 0, 0, 'W', 'E', 'B', 'P', 'V', 'P', '8', ' '};

    @Value("${bokka.arquivos.pasta}")
    String pasta;

    private Clinica pro;
    private User dono;
    private User alheio;

    @BeforeEach
    void preparar() {
        pro = clinica();
        ativa(pro, PlanoEnum.PRO, CicloAssinaturaEnum.MENSAL, "sub_" + pro.getId(), FusoBrasil.hoje().plusDays(10));
        dono = usuario(pro, RoleEnum.PROPRIETARIO);
        Clinica outra = clinica();
        ativa(outra, PlanoEnum.PRO, CicloAssinaturaEnum.MENSAL, "sub_" + outra.getId(), FusoBrasil.hoje().plusDays(10));
        alheio = usuario(outra, RoleEnum.PROPRIETARIO);
    }

    private MockHttpServletResponse enviar(String url, User ator, byte[] dados) throws Exception {
        var req = multipart(HttpMethod.PUT, url);
        if (dados != null) {
            req.file(new MockMultipartFile("arquivo", "foto.png", "image/png", dados));
        }
        Clinica c = clinicaRepository.findById(ator.getClinicaId()).orElseThrow();
        req.header("Authorization", "Bearer " + tokenService.generateToken(ator, c.getCodigo(), c.getNome()));
        MockHttpServletResponse r = mvc.perform(req).andReturn().getResponse();
        r.setCharacterEncoding("UTF-8");
        return r;
    }

    private String mensagem(MockHttpServletResponse r) throws Exception {
        return json(r).get("mensagem").asString();
    }

    private JsonNode primeiraLinha(String url) throws Exception {
        MockHttpServletResponse r = chamar(HttpMethod.GET, url, dono, null);
        assertEquals(200, r.getStatus(), r.getContentAsString());
        return json(r).get("content").get(0);
    }

    @Test
    void paciente_FotoNoArmazenamentoDeArquivosIsoladaEMantidaAoInativar() throws Exception {
        Paciente p = mongoTemplate.save(Paciente.builder().clinicaId(pro.getId()).nomeCompleto("Paciente Foto")
                .telefoneCelular("11987654321").ativo(true).build());
        String url = "/api/pacientes/" + p.getId() + "/foto";
        Path arquivo = Path.of(pasta, "clinicas", pro.getId(), "pacientes", p.getId(), "foto");

        MockHttpServletResponse sem = chamar(HttpMethod.GET, url, dono, null);
        assertEquals(404, sem.getStatus());
        assertEquals("Foto não cadastrada.", mensagem(sem));
        assertEquals(400, enviar(url, dono, "GIF89a".getBytes()).getStatus());
        assertEquals("A foto deve ter no máximo 500 KB.",
                json(enviar(url, dono, Arrays.copyOf(WEBP, 500 * 1024 + 1))).get("mensagem").get("arquivo").asString());
        assertFalse(Files.exists(arquivo), "nada gravado nos envios recusados");

        MockHttpServletResponse ok = enviar(url, dono, WEBP);
        assertEquals(200, ok.getStatus(), ok.getContentAsString());
        assertEquals("image/webp", json(ok).get("tipo").asString());
        assertArrayEquals(WEBP, Files.readAllBytes(arquivo), "chave com clinicaId e pacienteId");
        MockHttpServletResponse lida = chamar(HttpMethod.GET, url, dono, null);
        assertEquals(200, lida.getStatus());
        assertTrue(lida.getContentType().startsWith("image/webp"));
        assertEquals("no-cache, private", lida.getHeader("Cache-Control"));
        assertArrayEquals(WEBP, lida.getContentAsByteArray());
        String versao = json(ok).get("atualizadoEm").asString();
        assertEquals(FotoUsuarioIntegracaoTest.IMUTAVEL, chamar(HttpMethod.GET, url + "?v=" + versao, dono, null).getHeader("Cache-Control"));
        byte[] real = FotoUsuarioIntegracaoTest.webp320();
        MockHttpServletResponse webpReal = enviar(url, dono, real);
        assertEquals("image/webp", json(webpReal).get("tipo").asString());
        assertArrayEquals(real, chamar(HttpMethod.GET, url, dono, null).getContentAsByteArray());
        assertArrayEquals(real, Files.readAllBytes(arquivo));
        ok = enviar(url, dono, WEBP);
        versao = json(ok).get("atualizadoEm").asString();
        assertEquals(versao, json(chamar(HttpMethod.GET, "/api/pacientes/" + p.getId(), dono, null)).get("fotoAtualizadaEm").asString());
        assertEquals(versao, primeiraLinha("/api/pacientes").get("fotoAtualizadaEm").asString(), "na listagem, sem GET por linha");
        JsonNode resumo = json(chamar(HttpMethod.GET, "/api/pacientes/resumo?ids=" + p.getId(), dono, null)).get(0);
        assertEquals("11987654321", resumo.get("pacienteCelular").asString(), "resumo da agenda sem GET por paciente");
        assertEquals(versao, resumo.get("fotoAtualizadaEm").asString());
        assertTrue(json(chamar(HttpMethod.GET, "/api/pacientes/resumo?ids=" + p.getId(), alheio, null)).isEmpty(),
                "resumo isolado por clínica");

        // Outra clínica: 404 do paciente, sem ler nem apagar a foto
        assertEquals("Paciente não encontrado.", mensagem(chamar(HttpMethod.GET, url, alheio, null)));
        assertEquals("Paciente não encontrado.", mensagem(enviar(url, alheio, JPEG)));
        assertEquals(404, chamar(HttpMethod.DELETE, url, alheio, null).getStatus());
        assertArrayEquals(WEBP, Files.readAllBytes(arquivo));

        // Inativar não apaga; reativado volta com a foto; inativo não recebe foto nova
        assertEquals(204, chamar(HttpMethod.DELETE, "/api/pacientes/" + p.getId(), dono, null).getStatus());
        assertEquals(200, chamar(HttpMethod.GET, url, dono, null).getStatus());
        assertEquals(404, enviar(url, dono, JPEG).getStatus());
        assertEquals(200, chamar(HttpMethod.PATCH, "/api/pacientes/" + p.getId() + "/reativar", dono, null).getStatus());
        assertArrayEquals(WEBP, chamar(HttpMethod.GET, url, dono, null).getContentAsByteArray());

        // O campo é só leitura na edição do cadastro
        String corpo = "{\"nomeCompleto\":\"Paciente Foto\",\"cpf\":\"52998224725\",\"sexo\":\"FEMININO\","
                + "\"tipoPaciente\":\"PARTICULAR\",\"fotoAtualizadaEm\":null}";
        MockHttpServletResponse editado = chamar(HttpMethod.PUT, "/api/pacientes/" + p.getId(), dono, corpo);
        assertEquals(200, editado.getStatus(), editado.getContentAsString());
        assertEquals(versao, json(editado).get("fotoAtualizadaEm").asString());

        // Remover apaga o objeto e limpa a versão
        assertEquals(204, chamar(HttpMethod.DELETE, url, dono, null).getStatus());
        assertFalse(Files.exists(arquivo));
        assertEquals(404, chamar(HttpMethod.GET, url, dono, null).getStatus());
        assertTrue(json(chamar(HttpMethod.GET, "/api/pacientes/" + p.getId(), dono, null)).get("fotoAtualizadaEm").isNull());
        assertEquals(204, chamar(HttpMethod.DELETE, url, dono, null).getStatus());
        assertEquals(404, chamar(HttpMethod.GET, "/api/pacientes/inexistente/foto", dono, null).getStatus());
    }

    @Test
    void dentistaEFuncionario_FotoNoMongoIsoladaPorClinica() throws Exception {
        Dentista d = new Dentista();
        d.setClinicaId(pro.getId());
        d.setNomeCompleto("Dra. Foto");
        d.setAtivo(true);
        d = mongoTemplate.save(d);
        Funcionario f = new Funcionario();
        f.setClinicaId(pro.getId());
        f.setNomeCompleto("Func Foto");
        f.setAtivo(true);
        f = mongoTemplate.save(f);

        for (String base : new String[] {"/api/dentistas/" + d.getId(), "/api/funcionarios/" + f.getId()}) {
            String url = base + "/foto";
            assertEquals(404, chamar(HttpMethod.GET, url, dono, null).getStatus());
            MockHttpServletResponse ok = enviar(url, dono, JPEG);
            assertEquals(200, ok.getStatus(), ok.getContentAsString());
            assertArrayEquals(JPEG, chamar(HttpMethod.GET, url, dono, null).getContentAsByteArray());
            String versao = json(ok).get("atualizadoEm").asString();
            assertEquals(FotoUsuarioIntegracaoTest.IMUTAVEL, chamar(HttpMethod.GET, url + "?v=" + versao, dono, null).getHeader("Cache-Control"), base);
            assertEquals("no-cache, private", chamar(HttpMethod.GET, url, dono, null).getHeader("Cache-Control"), base);
            byte[] real = FotoUsuarioIntegracaoTest.webp320();
            assertEquals("image/webp", json(enviar(url, dono, real)).get("tipo").asString(), base);
            assertArrayEquals(real, chamar(HttpMethod.GET, url, dono, null).getContentAsByteArray(), base);
            versao = json(enviar(url, dono, JPEG)).get("atualizadoEm").asString();
            assertEquals(versao, json(chamar(HttpMethod.GET, base, dono, null)).get("fotoAtualizadaEm").asString(), base);
            assertEquals(versao, primeiraLinha(base.substring(0, base.lastIndexOf('/'))).get("fotoAtualizadaEm").asString(), base);

            assertEquals(404, chamar(HttpMethod.GET, url, alheio, null).getStatus(), base);
            assertEquals(404, enviar(url, alheio, JPEG).getStatus(), base);
            assertEquals(404, chamar(HttpMethod.DELETE, url, alheio, null).getStatus(), base);
            assertEquals(200, chamar(HttpMethod.GET, url, dono, null).getStatus(), "a outra clínica não apagou: " + base);
        }
        assertEquals(2, mongoTemplate.getCollection("cadastro_fotos").countDocuments());
        assertEquals(204, chamar(HttpMethod.DELETE, "/api/dentistas/" + d.getId() + "/foto", dono, null).getStatus());
        assertEquals(404, chamar(HttpMethod.GET, "/api/dentistas/" + d.getId() + "/foto", dono, null).getStatus());
        assertTrue(json(chamar(HttpMethod.GET, "/api/dentistas/" + d.getId(), dono, null)).get("fotoAtualizadaEm").isNull());
        assertEquals(200, chamar(HttpMethod.GET, "/api/funcionarios/" + f.getId() + "/foto", dono, null).getStatus(), "só a do dentista saiu");
    }

    @Test
    void usuario_FotoAtualizadaEmNoMe() throws Exception {
        assertTrue(json(chamar(HttpMethod.GET, "/api/usuarios/me", dono, null)).get("fotoAtualizadaEm").isNull());
        MockHttpServletResponse ok = enviar("/api/usuarios/me/foto", dono, JPEG);
        assertEquals(200, ok.getStatus());
        assertEquals(json(ok).get("atualizadoEm").asString(),
                json(chamar(HttpMethod.GET, "/api/usuarios/me", dono, null)).get("fotoAtualizadaEm").asString());
        assertEquals(204, chamar(HttpMethod.DELETE, "/api/usuarios/me/foto", dono, null).getStatus());
        assertTrue(json(chamar(HttpMethod.GET, "/api/usuarios/me", dono, null)).get("fotoAtualizadaEm").isNull());
    }
}
