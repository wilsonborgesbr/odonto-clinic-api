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

/** Logotipo da clínica (docs/contrato-logo-clinica.md). */
@SpringBootTest(properties = {"spring.mongodb.uri=mongodb://localhost:27017/tmp_teste_logo_clinica",
        "asaas.webhook-token=" + AssinaturaTestBase.TOKEN_WEBHOOK})
@AutoConfigureMockMvc
@EnabledIf("com.example.demo.controller.AssinaturaTestBase#mongoLocalDisponivel")
class LogoClinicaIntegracaoTest extends AssinaturaTestBase {

    private static final String LOGO = "/api/clinica/logo";
    private static final byte[] PNG = {(byte) 0x89, 'P', 'N', 'G', '\r', '\n', 0x1A, '\n', 1, 2, 3};
    private static final byte[] JPEG = {(byte) 0xFF, (byte) 0xD8, (byte) 0xFF, (byte) 0xE0, 9, 9};

    private Clinica pro;
    private User dono;
    private User socio;
    private User recepcao;

    @BeforeEach
    void preparar() {
        pro = clinica();
        ativa(pro, PlanoEnum.PRO, CicloAssinaturaEnum.MENSAL, "sub_" + pro.getId(), FusoBrasil.hoje().plusDays(10));
        dono = usuario(pro, RoleEnum.PROPRIETARIO);
        socio = usuario(pro, RoleEnum.SOCIO);
        recepcao = usuario(pro, RoleEnum.RECEPCIONISTA);
        recepcao.setPermissoes(EnumSet.of(PermissaoEnum.DASHBOARD));
        recepcao = userRepository.save(recepcao);
    }

    private MockHttpServletResponse enviar(User ator, byte[] dados, String nome, String tipo) throws Exception {
        var req = multipart(HttpMethod.PUT, LOGO);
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

    @Test
    void logo_EnvioPorConteudoLimiteEPermissoes() throws Exception {
        MockHttpServletResponse vazio = chamar(HttpMethod.GET, LOGO, recepcao, null);
        assertEquals(404, vazio.getStatus());
        assertEquals("Logotipo não cadastrado.", json(vazio).get("mensagem").asString());

        erro(enviar(dono, null, null, null), "Selecione o arquivo do logotipo.");
        erro(enviar(dono, new byte[0], "logo.png", "image/png"), "Selecione o arquivo do logotipo.");
        erro(enviar(dono, "<svg xmlns=\"http://www.w3.org/2000/svg\"/>".getBytes(), "logo.png", "image/png"),
                "Formato não aceito. Envie uma imagem PNG ou JPEG.");
        erro(enviar(dono, "GIF89a....".getBytes(), "logo.jpg", "image/jpeg"), "Formato não aceito. Envie uma imagem PNG ou JPEG.");
        byte[] grande = Arrays.copyOf(PNG, 500 * 1024 + 1);
        erro(enviar(dono, grande, "logo.png", "image/png"), "O logotipo deve ter no máximo 500 KB.");
        erro(enviar(dono, Arrays.copyOf(PNG, 2 * 1024 * 1024), "logo.png", "image/png"), "O logotipo deve ter no máximo 500 KB.");

        MockHttpServletResponse negado = enviar(recepcao, PNG, "logo.png", "image/png");
        assertEquals(403, negado.getStatus());
        assertEquals("Somente o proprietário ou sócio pode alterar o logotipo da clínica.", json(negado).get("mensagem").asString());

        // Tipo pelo conteúdo: JPEG com nome e tipo de PNG vira image/jpeg; o limite exato passa
        var ok = json(enviar(dono, Arrays.copyOf(PNG, 500 * 1024), "logo.png", "image/png"));
        assertEquals("image/png", ok.get("tipo").asString());
        assertEquals(500 * 1024, ok.get("tamanhoBytes").asLong());
        MockHttpServletResponse jpeg = enviar(socio, JPEG, "logo.png", "image/png");
        assertEquals(200, jpeg.getStatus(), jpeg.getContentAsString());
        assertEquals("image/jpeg", json(jpeg).get("tipo").asString());

        MockHttpServletResponse lido = chamar(HttpMethod.GET, LOGO, recepcao, null);
        assertEquals(200, lido.getStatus());
        assertTrue(lido.getContentType().startsWith("image/jpeg"), lido.getContentType());
        assertArrayEquals(JPEG, lido.getContentAsByteArray());
        assertEquals("no-cache, private", lido.getHeader("Cache-Control"));

        // Outra clínica não vê este logotipo
        Clinica outra = clinica();
        ativa(outra, PlanoEnum.PRO, CicloAssinaturaEnum.MENSAL, "sub_" + outra.getId(), FusoBrasil.hoje().plusDays(10));
        assertEquals(404, chamar(HttpMethod.GET, LOGO, usuario(outra, RoleEnum.PROPRIETARIO), null).getStatus());

        assertEquals(403, chamar(HttpMethod.DELETE, LOGO, recepcao, null).getStatus());
        assertEquals(200, chamar(HttpMethod.GET, LOGO, recepcao, null).getStatus());
        assertEquals(204, chamar(HttpMethod.DELETE, LOGO, dono, null).getStatus());
        assertEquals(404, chamar(HttpMethod.GET, LOGO, recepcao, null).getStatus());
        assertEquals(204, chamar(HttpMethod.DELETE, LOGO, dono, null).getStatus(), "remover sem logotipo também é 204");
    }
}
