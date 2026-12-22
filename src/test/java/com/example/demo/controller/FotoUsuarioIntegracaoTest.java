package com.example.demo.controller;

import com.example.demo.enums.CicloAssinaturaEnum;
import com.example.demo.enums.PermissaoEnum;
import com.example.demo.enums.PlanoEnum;
import com.example.demo.enums.RoleEnum;
import com.example.demo.model.Clinica;
import com.example.demo.model.User;
import com.example.demo.util.FusoBrasil;
import java.util.Arrays;
import java.util.EnumSet;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIf;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.HttpMethod;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.mock.web.MockMultipartFile;
import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;

/** Foto de perfil do usuário (docs/contrato-foto-perfil.md). */
@SpringBootTest(properties = {"spring.mongodb.uri=mongodb://localhost:27017/tmp_teste_foto_usuario",
        "asaas.webhook-token=" + AssinaturaTestBase.TOKEN_WEBHOOK})
@AutoConfigureMockMvc
@EnabledIf("com.example.demo.controller.AssinaturaTestBase#mongoLocalDisponivel")
class FotoUsuarioIntegracaoTest extends AssinaturaTestBase {

    private static final String MINHA = "/api/usuarios/me/foto";
    private static final byte[] PNG = {(byte) 0x89, 'P', 'N', 'G', '\r', '\n', 0x1A, '\n', 1, 2, 3};
    private static final byte[] JPEG = {(byte) 0xFF, (byte) 0xD8, (byte) 0xFF, (byte) 0xE0, 9, 9};
    private static final byte[] WEBP = {'R', 'I', 'F', 'F', 4, 0, 0, 0, 'W', 'E', 'B', 'P', 'V', 'P', '8', ' '};

    static final String IMUTAVEL = "max-age=31536000, private, immutable";

    /** WebP real de 320 x 320 px (VP8, gerado com libwebp), como o que o frontend envia. */
    static byte[] webp320() throws java.io.IOException {
        try (var in = FotoUsuarioIntegracaoTest.class.getResourceAsStream("/imagens/foto-320.webp")) {
            return in.readAllBytes();
        }
    }

    private Clinica pro;
    private User dono;
    private User recepcao;

    @BeforeEach
    void preparar() {
        pro = clinica();
        ativa(pro, PlanoEnum.PRO, CicloAssinaturaEnum.MENSAL, "sub_" + pro.getId(), FusoBrasil.hoje().plusDays(10));
        dono = usuario(pro, RoleEnum.PROPRIETARIO);
        recepcao = usuario(pro, RoleEnum.RECEPCIONISTA);
        recepcao.setPermissoes(EnumSet.of(PermissaoEnum.DASHBOARD));
        recepcao = userRepository.save(recepcao);
    }

    private MockHttpServletResponse enviar(String url, User ator, byte[] dados, String nome, String tipo) throws Exception {
        var req = multipart(HttpMethod.PUT, url);
        if (dados != null) {
            req.file(new MockMultipartFile("arquivo", nome, tipo, dados));
        }
        Clinica c = clinicaRepository.findById(ator.getClinicaId()).orElseThrow();
        req.header("Authorization", "Bearer " + tokenService.generateToken(ator, c.getCodigo(), c.getNome()));
        MockHttpServletResponse r = mvc.perform(req).andReturn().getResponse();
        r.setCharacterEncoding("UTF-8");
        return r;
    }

    private void erro(MockHttpServletResponse r, String mensagem) throws Exception {
        assertEquals(400, r.getStatus(), r.getContentAsString());
        assertEquals(mensagem, json(r).get("mensagem").get("arquivo").asString());
    }

    private static byte[] comTamanho(byte[] inicio, int tamanho) {
        return Arrays.copyOf(inicio, tamanho);
    }

    @Test
    void foto_CadaUmAlteraAPropriaELeituraIsoladaPorClinica() throws Exception {
        MockHttpServletResponse sem = chamar(HttpMethod.GET, MINHA, recepcao, null);
        assertEquals(404, sem.getStatus());
        assertEquals("Foto não cadastrada.", json(sem).get("mensagem").asString());

        erro(enviar(MINHA, recepcao, null, null, null), "Selecione o arquivo da foto.");
        erro(enviar(MINHA, recepcao, new byte[0], "a.png", "image/png"), "Selecione o arquivo da foto.");
        String formato = "Formato não aceito. Envie uma imagem PNG, JPEG ou WebP.";
        erro(enviar(MINHA, recepcao, "GIF89a....".getBytes(), "a.gif", "image/gif"), formato);
        erro(enviar(MINHA, recepcao, "<svg xmlns=\"http://www.w3.org/2000/svg\"/>".getBytes(), "a.svg", "image/svg+xml"), formato);
        erro(enviar(MINHA, recepcao, new byte[] {'R', 'I', 'F', 'F', 4, 0, 0, 0, 'W', 'A', 'V', 'E'}, "a.webp", "image/webp"), formato);
        erro(enviar(MINHA, recepcao, comTamanho(WEBP, 500 * 1024 + 1), "a.webp", "image/webp"), "A foto deve ter no máximo 500 KB.");
        erro(enviar(MINHA, recepcao, comTamanho(PNG, 2 * 1024 * 1024), "a.png", "image/png"), "A foto deve ter no máximo 500 KB.");

        // Sem nenhuma permissão de módulo, o usuário altera a própria foto; WebP no limite exato, detectado pelo conteúdo
        byte[] webp = comTamanho(WEBP, 500 * 1024);
        MockHttpServletResponse ok = enviar(MINHA, recepcao, webp, "foto.png", "image/png");
        assertEquals(200, ok.getStatus(), ok.getContentAsString());
        assertEquals("image/webp", json(ok).get("tipo").asString());
        assertEquals(500 * 1024, json(ok).get("tamanhoBytes").asLong());
        MockHttpServletResponse lida = chamar(HttpMethod.GET, MINHA, recepcao, null);
        assertEquals(200, lida.getStatus());
        assertTrue(lida.getContentType().startsWith("image/webp"));
        assertEquals("no-cache, private", lida.getHeader("Cache-Control"));
        assertArrayEquals(webp, lida.getContentAsByteArray());
        String versao = json(ok).get("atualizadoEm").asString();
        assertEquals(IMUTAVEL, chamar(HttpMethod.GET, MINHA + "?v=" + versao, recepcao, null).getHeader("Cache-Control"));
        assertEquals(IMUTAVEL, chamar(HttpMethod.GET, "/api/usuarios/" + recepcao.getId() + "/foto?v=" + versao, dono, null)
                .getHeader("Cache-Control"));
        assertEquals("no-cache, private", chamar(HttpMethod.GET, MINHA + "?v=", recepcao, null).getHeader("Cache-Control"));

        byte[] real = webp320();
        MockHttpServletResponse webpReal = enviar(MINHA, recepcao, real, "foto.webp", "image/webp");
        assertEquals(200, webpReal.getStatus(), webpReal.getContentAsString());
        assertEquals("image/webp", json(webpReal).get("tipo").asString());
        assertArrayEquals(real, chamar(HttpMethod.GET, MINHA, recepcao, null).getContentAsByteArray());
        assertEquals(200, enviar(MINHA, recepcao, webp, "foto.webp", "image/webp").getStatus());

        assertEquals(200, enviar(MINHA, dono, JPEG, "d.jpg", "image/jpeg").getStatus());
        assertEquals(200, chamar(HttpMethod.GET, "/api/usuarios/" + dono.getId() + "/foto", dono, null).getStatus(), "pelo id também");
        MockHttpServletResponse doDono = chamar(HttpMethod.GET, "/api/usuarios/" + dono.getId() + "/foto", recepcao, null);
        assertEquals(200, doDono.getStatus(), "colega da mesma clínica vê o avatar");
        assertArrayEquals(JPEG, doDono.getContentAsByteArray());
        assertArrayEquals(webp, chamar(HttpMethod.GET, MINHA, recepcao, null).getContentAsByteArray(), "cada um tem a sua");

        // Outra clínica: não vê as fotos desta, e a dela não se mistura
        Clinica outra = clinica();
        ativa(outra, PlanoEnum.PRO, CicloAssinaturaEnum.MENSAL, "sub_" + outra.getId(), FusoBrasil.hoje().plusDays(10));
        User alheio = usuario(outra, RoleEnum.PROPRIETARIO);
        assertEquals(404, chamar(HttpMethod.GET, "/api/usuarios/" + dono.getId() + "/foto", alheio, null).getStatus());
        assertEquals(404, chamar(HttpMethod.GET, "/api/usuarios/inexistente/foto", dono, null).getStatus());
        assertEquals(200, enviar(MINHA, alheio, PNG, "x.png", "image/png").getStatus());
        assertEquals(404, chamar(HttpMethod.GET, "/api/usuarios/" + alheio.getId() + "/foto", dono, null).getStatus());

        // Remover apaga só a própria
        assertEquals(204, chamar(HttpMethod.DELETE, MINHA, recepcao, null).getStatus());
        assertEquals(404, chamar(HttpMethod.GET, MINHA, recepcao, null).getStatus());
        assertEquals(204, chamar(HttpMethod.DELETE, MINHA, recepcao, null).getStatus());
        assertEquals(200, chamar(HttpMethod.GET, MINHA, dono, null).getStatus());

        // O logotipo continua aceitando só PNG ou JPEG
        erro(enviar("/api/clinica/logo", dono, WEBP, "l.webp", "image/webp"), "Formato não aceito. Envie uma imagem PNG ou JPEG.");
    }
}
