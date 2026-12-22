package com.example.demo.controller;

import com.example.demo.enums.PermissaoEnum;
import com.example.demo.enums.RoleEnum;
import com.example.demo.model.Clinica;
import com.example.demo.model.User;
import com.example.demo.repository.ClinicaRepository;
import com.example.demo.repository.UserRepository;
import com.example.demo.service.TokenService;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIf;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.web.servlet.MockMvc;

import java.util.EnumSet;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.request;

/**
 * Só proprietário ou sócio dá o cargo de sócio, na criação e na edição, mesmo para quem já tem a permissão do Google,
 * e só eles editam, rebaixam, inativam ou reativam quem é sócio.
 * Usa um banco temporário próprio (derrubado ao final); é ignorado sem Mongo local.
 */
@SpringBootTest(properties = "spring.mongodb.uri=mongodb://localhost:27017/tmp_teste_promocao_socio")
@AutoConfigureMockMvc
@EnabledIf("mongoLocalDisponivel")
class PromocaoASocioIntegracaoTest {

    private static final Set<PermissaoEnum> COM_GOOGLE = EnumSet.of(PermissaoEnum.DASHBOARD, PermissaoEnum.INTEGRACAO_GOOGLE_CALENDAR);
    private static final Set<PermissaoEnum> TODAS = EnumSet.allOf(PermissaoEnum.class);
    private static final String MENSAGEM = "Somente o proprietário ou sócio pode atribuir o cargo de sócio.";
    private static final String MENSAGEM_ALTERAR = "Somente o proprietário ou sócio pode alterar um sócio.";

    static boolean mongoLocalDisponivel() {
        try (java.net.Socket socket = new java.net.Socket()) {
            socket.connect(new java.net.InetSocketAddress("localhost", 27017), 500);
            return true;
        } catch (java.io.IOException e) {
            return false;
        }
    }

    @Autowired MockMvc mvc;
    @Autowired UserRepository userRepository;
    @Autowired ClinicaRepository clinicaRepository;
    @Autowired TokenService tokenService;

    @AfterAll
    static void derrubarBanco(@Autowired MongoTemplate mongo) {
        mongo.getDb().drop();
    }

    @BeforeEach
    void preparar() {
        userRepository.deleteAll();
        clinicaRepository.save(Clinica.builder().id("c1").codigo("codigo-c1").nome("c1").ativo(true).build());
    }

    private User usuario(RoleEnum role, Set<PermissaoEnum> permissoes) {
        return userRepository.save(User.builder().name("U").email(UUID.randomUUID() + "@teste.com").password("x")
                .clinicaId("c1").role(role).permissoes(permissoes).ativo(true).build());
    }

    private MockHttpServletResponse chamar(HttpMethod metodo, String url, User ator, String corpo) throws Exception {
        return mvc.perform(request(metodo, url).contentType(MediaType.APPLICATION_JSON).content(corpo)
                        .header("Authorization", "Bearer " + tokenService.generateToken(ator, "codigo-c1", "c1")))
                .andReturn().getResponse();
    }

    private static String corpo(String nome, String email, RoleEnum role, Set<PermissaoEnum> permissoes) {
        return "{\"name\":\"" + nome + "\",\"email\":\"" + email + "\",\"password\":\"senha123\",\"role\":\"" + role + "\""
                + (permissoes == null ? "" : permissoes.stream().map(p -> "\"" + p + "\"")
                .collect(Collectors.joining(",", ",\"permissoes\":[", "]"))) + "}";
    }

    private MockHttpServletResponse editar(User ator, User alvo, RoleEnum role, Set<PermissaoEnum> permissoes) throws Exception {
        return chamar(HttpMethod.PUT, "/api/usuarios/" + alvo.getId(), ator, corpo("Editado", alvo.getEmail(), role, permissoes));
    }

    private MockHttpServletResponse criar(User ator, RoleEnum role, Set<PermissaoEnum> permissoes) throws Exception {
        return chamar(HttpMethod.POST, "/api/usuarios", ator, corpo("Novo", UUID.randomUUID() + "@teste.com", role, permissoes));
    }

    private void recusado(MockHttpServletResponse r) throws Exception {
        recusado(r, MENSAGEM);
    }

    private void recusado(MockHttpServletResponse r, String mensagem) throws Exception {
        r.setCharacterEncoding("UTF-8");
        assertEquals(403, r.getStatus(), r.getContentAsString());
        assertTrue(r.getContentAsString().contains(mensagem), r.getContentAsString());
    }

    private RoleEnum cargo(User user) {
        return userRepository.findById(user.getId()).orElseThrow().getRole();
    }

    /** Todo cargo abaixo de sócio, com todas as permissões concedidas (inclusive usuários e Google). */
    @ParameterizedTest
    @EnumSource(value = RoleEnum.class, mode = EnumSource.Mode.EXCLUDE, names = {"PROPRIETARIO", "SOCIO"})
    void quemNaoEhDonoNaoPromoveNemCriaSocio(RoleEnum cargoDoAtor) throws Exception {
        User ator = usuario(cargoDoAtor, TODAS);
        for (Set<PermissaoEnum> doAlvo : java.util.Arrays.asList(null, COM_GOOGLE, TODAS)) {
            User alvo = usuario(RoleEnum.DENTISTA, doAlvo);
            recusado(editar(ator, alvo, RoleEnum.SOCIO, doAlvo));
            assertEquals(RoleEnum.DENTISTA, cargo(alvo));
        }
        long antes = userRepository.count();
        recusado(criar(ator, RoleEnum.SOCIO, null));
        recusado(criar(ator, RoleEnum.SOCIO, Set.of(PermissaoEnum.DASHBOARD)));
        assertEquals(antes, userRepository.count());
    }

    @Test
    void administradorNaoSePromove() throws Exception {
        User admin = usuario(RoleEnum.ADMINISTRADOR, TODAS);
        recusado(editar(admin, admin, RoleEnum.SOCIO, TODAS));
        assertEquals(RoleEnum.ADMINISTRADOR, cargo(admin));
    }

    @ParameterizedTest
    @EnumSource(value = RoleEnum.class, names = {"PROPRIETARIO", "SOCIO"})
    void donoOuSocioPromoveECria(RoleEnum cargoDoAtor) throws Exception {
        User ator = usuario(cargoDoAtor, Set.of(PermissaoEnum.DASHBOARD));
        User alvo = usuario(RoleEnum.DENTISTA, null);
        assertEquals(200, editar(ator, alvo, RoleEnum.SOCIO, null).getStatus());
        assertEquals(RoleEnum.SOCIO, cargo(alvo));
        assertEquals(201, criar(ator, RoleEnum.SOCIO, null).getStatus());
    }

    @Test
    void administradorContinuaNasDemaisOperacoes() throws Exception {
        User admin = usuario(RoleEnum.ADMINISTRADOR, TODAS);
        User dentista = usuario(RoleEnum.DENTISTA, null);
        assertEquals(200, editar(admin, dentista, RoleEnum.ADMINISTRADOR, null).getStatus());
        assertEquals(RoleEnum.ADMINISTRADOR, cargo(dentista));
        assertEquals(201, criar(admin, RoleEnum.RECEPCIONISTA, null).getStatus());

        String url = "/api/usuarios/" + dentista.getId();
        assertEquals(204, chamar(HttpMethod.DELETE, url, admin, "").getStatus());
        assertEquals(200, chamar(HttpMethod.PATCH, url + "/reativar", admin, "").getStatus());
    }

    private static String comSenha(String email, RoleEnum role, String novaSenha) {
        return corpo("Editado", email, role, null).replace("}", ",\"novaSenha\":\"" + novaSenha + "\"}");
    }

    @ParameterizedTest
    @EnumSource(value = RoleEnum.class, mode = EnumSource.Mode.EXCLUDE, names = {"PROPRIETARIO", "SOCIO"})
    void quemNaoEhDonoNaoAlteraUmSocio(RoleEnum cargoDoAtor) throws Exception {
        User ator = usuario(cargoDoAtor, TODAS);
        User socio = usuario(RoleEnum.SOCIO, null);
        String url = "/api/usuarios/" + socio.getId();
        User antes = userRepository.findById(socio.getId()).orElseThrow();

        recusado(editar(ator, socio, RoleEnum.SOCIO, null), MENSAGEM_ALTERAR);
        recusado(editar(ator, socio, RoleEnum.SOCIO, TODAS), MENSAGEM_ALTERAR);
        recusado(chamar(HttpMethod.PUT, url, ator, comSenha(socio.getEmail(), RoleEnum.SOCIO, "senhaRoubada1")), MENSAGEM_ALTERAR);
        recusado(chamar(HttpMethod.PUT, url, ator, comSenha("tomado@teste.com", RoleEnum.SOCIO, "senhaRoubada1")), MENSAGEM_ALTERAR);
        for (RoleEnum rebaixado : EnumSet.complementOf(EnumSet.of(RoleEnum.PROPRIETARIO, RoleEnum.SOCIO))) {
            recusado(editar(ator, socio, rebaixado, null), MENSAGEM_ALTERAR);
        }
        recusado(chamar(HttpMethod.DELETE, url, ator, ""), MENSAGEM_ALTERAR);
        assertEquals(antes, userRepository.findById(socio.getId()).orElseThrow(), "nada pode ter mudado");

        socio.setAtivo(false);
        userRepository.save(socio);
        recusado(chamar(HttpMethod.PATCH, url + "/reativar", ator, ""), MENSAGEM_ALTERAR);
        assertEquals(false, userRepository.findById(socio.getId()).orElseThrow().getAtivo());
    }

    @ParameterizedTest
    @EnumSource(value = RoleEnum.class, names = {"PROPRIETARIO", "SOCIO"})
    void donoOuOutroSocioAlteraUmSocio(RoleEnum cargoDoAtor) throws Exception {
        User ator = usuario(cargoDoAtor, null);
        User socio = usuario(RoleEnum.SOCIO, null);
        String url = "/api/usuarios/" + socio.getId();

        // Credenciais só pelo titular (docs/contrato-conta-unica.md): nem o dono troca senha ou e-mail de outra pessoa
        String senhaAntes = userRepository.findById(socio.getId()).orElseThrow().getPassword();
        assertEquals(400, chamar(HttpMethod.PUT, url, ator, comSenha(socio.getEmail(), RoleEnum.SOCIO, "senhaNova123")).getStatus());
        assertEquals(400, chamar(HttpMethod.PUT, url, ator, corpo("Editado", "novo@teste.com", RoleEnum.SOCIO, null)).getStatus());
        User depois = userRepository.findById(socio.getId()).orElseThrow();
        assertEquals(socio.getEmail(), depois.getEmail());
        assertEquals(senhaAntes, depois.getPassword());
        assertEquals(0, depois.versaoSessaoEfetiva());

        // O dono continua gerindo o vínculo: desativa, reativa e muda o papel
        assertEquals(204, chamar(HttpMethod.DELETE, url, ator, "").getStatus());
        assertEquals(200, chamar(HttpMethod.PATCH, url + "/reativar", ator, "").getStatus());
        assertEquals(200, editar(ator, socio, RoleEnum.DENTISTA, null).getStatus());
        assertEquals(RoleEnum.DENTISTA, cargo(socio));

        // A própria senha também não muda por Usuários e permissões: é em Meu perfil
        assertEquals(400, chamar(HttpMethod.PUT, "/api/usuarios/" + ator.getId(), ator,
                comSenha(ator.getEmail(), cargoDoAtor, "minhaNova123")).getStatus());
        assertEquals(200, chamar(HttpMethod.GET, "/api/usuarios/me", ator, "").getStatus());
    }

    @Test
    void socioEditaOsPropriosDados() throws Exception {
        User socio = usuario(RoleEnum.SOCIO, null);
        assertEquals(200, editar(socio, socio, RoleEnum.SOCIO, null).getStatus());
    }
}
