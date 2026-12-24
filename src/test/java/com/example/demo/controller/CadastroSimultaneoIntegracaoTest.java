package com.example.demo.controller;

import com.example.demo.email.EmailService;
import com.example.demo.enums.RoleEnum;
import com.example.demo.model.Clinica;
import com.example.demo.model.Convenio;
import com.example.demo.model.User;
import com.example.demo.repository.ClinicaRepository;
import com.example.demo.repository.UserRepository;
import com.example.demo.service.TokenService;
import com.example.demo.service.UserLookupService;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIf;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.index.MongoPersistentEntityIndexResolver;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.MockMvc;
import tools.jackson.databind.json.JsonMapper;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.request;

/**
 * Cadastros simultâneos que passam pela checagem prévia e batem no índice único: a resposta é a mesma da checagem, sem
 * nada do banco. Índices únicos criados de verdade; banco temporário próprio (derrubado ao final); ignorado sem Mongo.
 */
@SpringBootTest(properties = "spring.mongodb.uri=mongodb://localhost:27017/tmp_teste_cadastro_simultaneo")
@AutoConfigureMockMvc
@EnabledIf("mongoLocalDisponivel")
class CadastroSimultaneoIntegracaoTest {

    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final String EM_USO = "E-mail já cadastrado neste consultório.";

    static boolean mongoLocalDisponivel() {
        try (java.net.Socket socket = new java.net.Socket()) {
            socket.connect(new java.net.InetSocketAddress("localhost", 27017), 500);
            return true;
        } catch (java.io.IOException e) {
            return false;
        }
    }

    @Autowired MockMvc mvc;
    @Autowired MongoTemplate mongo;
    @Autowired UserRepository userRepository;
    @Autowired TokenService tokenService;
    @MockitoSpyBean UserLookupService userLookupService;
    @MockitoSpyBean ClinicaRepository clinicaRepository;
    @MockitoBean EmailService emailService;

    private String clinicaId;
    private User dono;
    private String ocupado;

    @AfterAll
    static void derrubarBanco(@Autowired MongoTemplate mongo) {
        mongo.getDb().drop();
    }

    @BeforeEach
    void preparar() {
        var resolver = new MongoPersistentEntityIndexResolver(mongo.getConverter().getMappingContext());
        for (Class<?> tipo : List.of(User.class, Clinica.class, Convenio.class)) {
            resolver.resolveIndexFor(tipo).forEach(i -> mongo.indexOps(tipo).createIndex(i));
        }
        String codigo = "cod-" + UUID.randomUUID().toString().substring(0, 8);
        clinicaId = clinicaRepository.save(Clinica.builder().codigo(codigo).nome("C").ativo(true).build()).getId();
        dono = usuario(RoleEnum.PROPRIETARIO);
        ocupado = usuario(RoleEnum.DENTISTA).getEmail();
    }

    private User usuario(RoleEnum role) {
        return userRepository.save(User.builder().name("U").email(UUID.randomUUID() + "@teste.com").password("x")
                .clinicaId(clinicaId).role(role).ativo(true).build());
    }

    /** Simula a corrida: a checagem prévia ainda não enxerga o outro cadastro. */
    private void checagemPreviaNaoEnxerga() {
        doReturn(false).when(userLookupService).emailEmUso(anyString(), anyString());
    }

    private MockHttpServletResponse chamar(HttpMethod metodo, String url, User ator, Object corpo) throws Exception {
        var req = request(metodo, url).contentType(MediaType.APPLICATION_JSON).content(JSON.writeValueAsString(corpo));
        if (ator != null) {
            req.header("Authorization", "Bearer " + tokenService.generateToken(ator, "C"));
        }
        MockHttpServletResponse r = mvc.perform(req).andReturn().getResponse();
        r.setCharacterEncoding("UTF-8");
        return r;
    }

    private static Map<String, Object> dados(String email, RoleEnum role) {
        return new LinkedHashMap<>(Map.of("name", "Novo", "email", email, "role", role.name()));
    }

    private void limpo(String mensagem, MockHttpServletResponse r, String... dadosInternos) throws Exception {
        assertEquals(mensagem, JSON.readTree(r.getContentAsString()).get("mensagem").asString());
        semDadosInternos(r, dadosInternos);
    }

    private void limpoNoCampo(String campo, String mensagem, MockHttpServletResponse r, String... dadosInternos) throws Exception {
        assertEquals(mensagem, JSON.readTree(r.getContentAsString()).get("mensagem").get(campo).asString());
        semDadosInternos(r, dadosInternos);
    }

    private void semDadosInternos(MockHttpServletResponse r, String... dadosInternos) throws Exception {
        String corpo = r.getContentAsString();
        assertEquals(400, r.getStatus(), corpo);
        List<String> proibidos = new ArrayList<>(List.of("E11000", "dup key", "tmp_teste", "Exception", "unique", clinicaId));
        proibidos.addAll(List.of(dadosInternos));
        proibidos.forEach(p -> assertFalse(corpo.contains(p), p + " em " + corpo));
    }

    @Test
    void criarUsuario_SemVazarNemConvidar() throws Exception {
        checagemPreviaNaoEnxerga();
        limpo(EM_USO, chamar(HttpMethod.POST, "/api/usuarios", dono, dados(ocupado, RoleEnum.RECEPCIONISTA)), ocupado);
        verify(emailService, after(400).never()).enviar(eq(ocupado), any(), any(), any(), any());
        assertEquals(1, userRepository.findByEmail(ocupado).size());
    }

    @Test
    void editarUsuario_SemVazarNemAlterar() throws Exception {
        checagemPreviaNaoEnxerga();
        User alvo = usuario(RoleEnum.RECEPCIONISTA);
        // Só o convite pendente ainda aceita troca de e-mail pelo dono (docs/contrato-conta-unica.md)
        alvo.setStatusConta(com.example.demo.enums.StatusContaEnum.PENDENTE_ATIVACAO);
        alvo.setPassword(null);
        alvo = userRepository.save(alvo);
        limpo(EM_USO, chamar(HttpMethod.PUT, "/api/usuarios/" + alvo.getId(), dono, dados(ocupado, RoleEnum.RECEPCIONISTA)), ocupado);
        assertEquals(alvo.getEmail(), userRepository.findById(alvo.getId()).orElseThrow().getEmail());
    }

    @Test
    void editarProprioPerfil_SemVazarNemAlterar() throws Exception {
        checagemPreviaNaoEnxerga();
        dono.setPassword(new org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder().encode("SenhaDoDono1"));
        dono = userRepository.save(dono);
        limpo(EM_USO, chamar(HttpMethod.PUT, "/auth/profile", dono,
                Map.of("name", "Dono", "email", ocupado, "senhaAtual", "SenhaDoDono1")), ocupado);
        assertEquals(dono.getEmail(), userRepository.findById(dono.getId()).orElseThrow().getEmail());
    }

    @Test
    void registrarClinica_CodigoRepetido_SemVazarNemCriarUsuario() throws Exception {
        doReturn(false).when(clinicaRepository).existsByCodigo(anyString());
        String codigo = clinicaRepository.findById(clinicaId).orElseThrow().getCodigo();
        String email = UUID.randomUUID() + "@teste.com";
        limpoNoCampo("clinicaCodigo", "Não foi possível concluir o cadastro com estes dados. Atualize a página e tente novamente.", chamar(HttpMethod.POST, "/auth/register-clinica", null, Map.of("clinicaCodigo", codigo,
                "clinicaNome", "X", "adminNome", "X", "adminEmail", email, "adminPassword", "senha123")), email, codigo);
        assertTrue(userRepository.findByEmail(email).isEmpty());
    }

    @Test
    void qualquerOutraChaveDuplicada_RespostaGenericaSemDadosDoBanco() throws Exception {
        doThrow(new DuplicateKeyException("E11000 duplicate key error collection: tmp_teste.users index: email_clinica_unique dup key: { clinicaId: \""
                + clinicaId + "\" }")).when(userLookupService).emailEmUso(anyString(), anyString());
        limpo("Já existe um cadastro com esses dados.",
                chamar(HttpMethod.POST, "/api/usuarios", dono, dados(UUID.randomUUID() + "@teste.com", RoleEnum.RECEPCIONISTA)));
    }

    @Test
    void criacoesSimultaneasDeVerdade_UmaPassaEAsOutrasRecebemAMensagemLimpa() throws Exception {
        checagemPreviaNaoEnxerga();
        String email = UUID.randomUUID() + "@teste.com";
        CountDownLatch largada = new CountDownLatch(1);
        var pool = Executors.newFixedThreadPool(6);
        try {
            List<Future<MockHttpServletResponse>> chamadas = new ArrayList<>();
            for (int i = 0; i < 6; i++) {
                chamadas.add(pool.submit(() -> {
                    largada.await();
                    return chamar(HttpMethod.POST, "/api/usuarios", dono, dados(email, RoleEnum.RECEPCIONISTA));
                }));
            }
            largada.countDown();
            int criados = 0;
            for (Future<MockHttpServletResponse> c : chamadas) {
                MockHttpServletResponse r = c.get();
                if (r.getStatus() == 201) {
                    criados++;
                } else {
                    limpo(EM_USO, r, email);
                }
            }
            assertEquals(1, criados);
            assertEquals(1, userRepository.findByEmail(email).size());
            verify(emailService, after(400).times(1)).enviar(eq(email), any(), any(), any(), any());
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    void mesmoEmailEmOutraClinica_ContinuaPermitido() throws Exception {
        checagemPreviaNaoEnxerga();
        String outra = clinicaRepository.save(Clinica.builder().codigo("o-" + UUID.randomUUID()).nome("O").ativo(true).build()).getId();
        User donoDaOutra = userRepository.save(User.builder().name("O").email(UUID.randomUUID() + "@teste.com").password("x")
                .clinicaId(outra).role(RoleEnum.PROPRIETARIO).ativo(true).build());
        assertEquals(201, chamar(HttpMethod.POST, "/api/usuarios", donoDaOutra, dados(ocupado, RoleEnum.DENTISTA)).getStatus());
    }
}
