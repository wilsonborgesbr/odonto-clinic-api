package com.example.demo.controller;

import com.example.demo.email.EmailService;
import com.example.demo.enums.CargoFuncionarioEnum;
import com.example.demo.enums.CicloAssinaturaEnum;
import com.example.demo.enums.PlanoEnum;
import com.example.demo.enums.RoleEnum;
import com.example.demo.model.Clinica;
import com.example.demo.model.Conta;
import com.example.demo.model.Dentista;
import com.example.demo.model.FotoConta;
import com.example.demo.model.FotoUsuario;
import com.example.demo.model.Funcionario;
import com.example.demo.model.User;
import com.example.demo.service.ContaInativaService;
import com.example.demo.service.RateLimitService;
import com.example.demo.util.FusoBrasil;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIf;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.UpdateDefinition;
import org.springframework.http.HttpMethod;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import tools.jackson.databind.JsonNode;

import java.time.LocalDateTime;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

/** Eliminação das fotos de usuários removidos (docs/plano-eliminacao-fotos-usuarios.md). */
@SpringBootTest(properties = "asaas.webhook-token=" + AssinaturaTestBase.TOKEN_WEBHOOK)
@AutoConfigureMockMvc
@ExtendWith(OutputCaptureExtension.class)
@EnabledIf("com.example.demo.controller.AssinaturaTestBase#mongoLocalDisponivel")
class FotoEliminacaoIntegracaoTest extends AssinaturaTestBase {

    private static final String BANCO = "tmp_teste_foto_eliminacao_" + UUID.randomUUID().toString().substring(0, 8);
    private static final String MINHA = "/api/usuarios/me/foto";
    private static final String SENHA = "SenhaDaConta#1";
    private static final BCryptPasswordEncoder BCRYPT = new BCryptPasswordEncoder();

    @DynamicPropertySource
    static void banco(DynamicPropertyRegistry registro) {
        registro.add("spring.mongodb.uri", () -> "mongodb://localhost:27017/" + BANCO);
    }

    @MockitoBean EmailService emailService;
    @MockitoBean com.example.demo.googlecalendar.ConexaoGoogleService conexaoGoogleService;
    @MockitoSpyBean MongoTemplate espiao;
    @Autowired ContaInativaService rotina;
    @Autowired com.example.demo.service.ContaService contaService;
    @Autowired RateLimitService rateLimitService;

    private Clinica a;
    private Clinica b;
    private User donoA;
    private User donoB;

    @BeforeEach
    void preparar() {
        for (Class<?> tipo : new Class<?>[] {Conta.class, FotoConta.class, FotoUsuario.class}) {
            mongoTemplate.remove(new Query(), tipo);
        }
        rateLimitService.esquecer("login:ip:127.0.0.1");
        a = clinicaPro();
        b = clinicaPro();
        donoA = usuario(a, RoleEnum.PROPRIETARIO);
        donoB = usuario(b, RoleEnum.PROPRIETARIO);
    }

    private Clinica clinicaPro() {
        Clinica c = clinica();
        ativa(c, PlanoEnum.PRO, CicloAssinaturaEnum.MENSAL, "sub_" + c.getId(), FusoBrasil.hoje().plusDays(10));
        return c;
    }

    // ───────────── apoio ─────────────

    private Conta novaConta() {
        String email = "pessoa-" + UUID.randomUUID().toString().substring(0, 8) + "@teste.com";
        return mongoTemplate.save(Conta.builder().email(email).password(BCRYPT.encode(SENHA)).emailConfirmado(true)
                .versaoSessao(0).build());
    }

    private User vinculo(Conta conta, Clinica clinica) {
        User u = usuario(clinica, RoleEnum.RECEPCIONISTA);
        u.setName("Fulana Sigilosa");
        u.setContaId(conta.getId());
        u.setEmail(conta.getEmail());
        u.setPassword(conta.getPassword());
        return userRepository.save(u);
    }

    private void enviarFoto(User ator) throws Exception {
        var req = org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart(HttpMethod.PUT, MINHA)
                .file(new org.springframework.mock.web.MockMultipartFile("arquivo", "foto.webp", "image/webp",
                        FotoUsuarioIntegracaoTest.webp320()));
        Clinica c = clinicaRepository.findById(ator.getClinicaId()).orElseThrow();
        req.header("Authorization", "Bearer " + tokenService.generateToken(recarregar(ator), c.getNome()));
        assertEquals(200, mvc.perform(req).andReturn().getResponse().getStatus());
    }

    private void inativar(User dono, User alvo) throws Exception {
        assertEquals(204, chamar(HttpMethod.DELETE, "/api/usuarios/" + alvo.getId(), dono, null).getStatus());
    }

    private void reativar(User dono, User alvo) throws Exception {
        assertEquals(200, chamar(HttpMethod.PATCH, "/api/usuarios/" + alvo.getId() + "/reativar", dono, null).getStatus());
    }

    private MockHttpServletResponse foto(User ator, User alvo) throws Exception {
        return chamar(HttpMethod.GET, "/api/usuarios/" + alvo.getId() + "/foto", ator, null);
    }

    /** fotoAtualizadaEm que a tela de Usuários recebe para o vínculo; null quando não vem. */
    private String versaoNaLista(User ator, User alvo) throws Exception {
        MockHttpServletResponse r = chamar(HttpMethod.GET, "/api/usuarios", ator, null);
        assertEquals(200, r.getStatus(), r.getContentAsString());
        for (JsonNode item : json(r)) {
            if (alvo.getId().equals(item.get("id").asString())) {
                JsonNode v = item.get("fotoAtualizadaEm");
                return v == null || v.isNull() ? null : v.asString();
            }
        }
        return fail("vínculo fora da lista");
    }

    private Conta recarregar(Conta conta) {
        return mongoTemplate.findById(conta.getId(), Conta.class);
    }

    private User recarregar(User user) {
        return userRepository.findById(user.getId()).orElseThrow();
    }

    private boolean temFotoDaConta(Conta conta) {
        return mongoTemplate.findById(conta.getId(), FotoConta.class) != null;
    }

    private boolean temCopia(User user) {
        return mongoTemplate.findById(user.getId(), FotoUsuario.class) != null;
    }

    /** Cópia antiga em usuario_fotos, como a que a migração deixa. */
    private void copiaAntiga(User user) {
        mongoTemplate.save(FotoUsuario.builder().userId(user.getId()).clinicaId(user.getClinicaId()).tipo("image/webp")
                .dados(new byte[] {2}).atualizadoEm(LocalDateTime.now()).build());
    }

    /** Pessoa só na clínica A, com foto nas duas coleções, já inativada. */
    private User semClinica(Conta conta) throws Exception {
        User naA = vinculo(conta, a);
        enviarFoto(naA);
        inativar(donoA, naA);
        copiaAntiga(naA);
        return naA;
    }

    // ───────────── testes ─────────────

    /** 1. Teste principal. */
    @Test
    void inativadoEmAEAtivoEmB_AFotoContinuaEmBESomeEmA() throws Exception {
        Conta conta = novaConta();
        User naA = vinculo(conta, a);
        User naB = vinculo(conta, b);
        enviarFoto(naB);
        assertEquals(200, foto(donoA, naA).getStatus(), "antes de sair, A vê");
        copiaAntiga(naA);

        inativar(donoA, naA);

        MockHttpServletResponse emA = foto(donoA, naA);
        assertEquals(404, emA.getStatus(), "A não vê mais");
        assertEquals("Foto não cadastrada.", json(emA).get("mensagem").asString());
        assertNull(versaoNaLista(donoA, naA));
        assertFalse(temCopia(naA), "a cópia daquele vínculo sai na hora");
        assertEquals(200, foto(donoB, naB).getStatus(), "B continua vendo");
        assertNotNull(versaoNaLista(donoB, naB));
        assertNull(recarregar(conta).getSemVinculoAtivoDesde());

        assertEquals(0, rotina.apagarFotosSemClinica(LocalDateTime.now().plusDays(400)));
        assertTrue(temFotoDaConta(conta), "quem continua ativo em outra clínica nunca perde a foto");
        assertEquals(200, foto(donoB, naB).getStatus());
    }

    /** 2. */
    @Test
    void fotoTrocadaEmBDepoisDaSaidaDeA_ANaoRecebe() throws Exception {
        Conta conta = novaConta();
        User naA = vinculo(conta, a);
        User naB = vinculo(conta, b);
        enviarFoto(naB);
        inativar(donoA, naA);

        enviarFoto(naB);

        assertEquals(404, foto(donoA, naA).getStatus());
        assertNull(versaoNaLista(donoA, naA));
        assertEquals(200, foto(donoB, naB).getStatus());
    }

    /** 3. */
    @Test
    void semClinica_29DiasMantemE30ApagaAsDuasColecoesSemMexerNaConta() throws Exception {
        Conta conta = novaConta();
        User naA = semClinica(conta);
        LocalDateTime desde = recarregar(conta).getSemVinculoAtivoDesde();

        assertEquals(0, rotina.apagarFotosSemClinica(desde.plusDays(29)));
        assertTrue(temFotoDaConta(conta));
        assertTrue(temCopia(naA));

        assertEquals(1, rotina.apagarFotosSemClinica(desde.plusDays(30)));
        assertFalse(temFotoDaConta(conta));
        assertFalse(temCopia(naA));
        Conta depois = recarregar(conta);
        assertNull(depois.getFotoAtualizadaEm());
        assertNull(recarregar(naA).getFotoAtualizadaEm());
        assertEquals(conta.getEmail(), depois.getEmail());
        assertEquals(conta.getPassword(), depois.getPassword());
        assertEquals(conta.getId(), recarregar(naA).getContaId());
        assertEquals(403, chamar(HttpMethod.POST, "/auth/login", null,
                "{\"email\":\"" + conta.getEmail() + "\",\"password\":\"" + SENHA + "\"}").getStatus(),
                "a senha continua valendo; só não há clínica");
    }

    /** 4. */
    @Test
    void dataVencidaComVinculoAtivoDeNovo_NaoApagaELimpaAData() throws Exception {
        Conta conta = novaConta();
        User naB = vinculo(conta, b);
        enviarFoto(naB);
        Conta comData = recarregar(conta);
        comData.setSemVinculoAtivoDesde(LocalDateTime.now().minusDays(90));
        mongoTemplate.save(comData);

        assertEquals(0, rotina.apagarFotosSemClinica(LocalDateTime.now()));

        assertTrue(temFotoDaConta(conta));
        assertNull(recarregar(conta).getSemVinculoAtivoDesde());
        assertEquals(200, foto(donoB, naB).getStatus());
    }

    /** 5. */
    @Test
    void reativadoAntesDe30DiasVoltaComFoto_DepoisVoltaSemFotoESemErro() throws Exception {
        Conta conta = novaConta();
        User naA = vinculo(conta, a);
        enviarFoto(naA);
        inativar(donoA, naA);
        assertEquals(0, rotina.apagarFotosSemClinica(LocalDateTime.now().plusDays(29)));
        reativar(donoA, naA);
        assertEquals(200, foto(donoA, naA).getStatus());
        assertNotNull(versaoNaLista(donoA, naA));

        inativar(donoA, naA);
        assertEquals(1, rotina.apagarFotosSemClinica(LocalDateTime.now().plusDays(31)));
        reativar(donoA, naA);

        assertNull(versaoNaLista(donoA, naA), "a tela mostra as iniciais");
        assertEquals(404, foto(donoA, naA).getStatus());
    }

    /** 6. */
    @Test
    void emailDeAvisoFalhando_AFotoEApagadaMesmoAssim() throws Exception {
        Conta conta = novaConta();
        semClinica(conta);
        Conta velha = recarregar(conta);
        velha.setSemVinculoAtivoDesde(LocalDateTime.now().minusMonths(13));
        mongoTemplate.save(velha);
        when(emailService.enviarConfirmando(anyString(), anyString(), anyString(), anyString(), anyString())).thenReturn(false);

        rotina.executar();

        verify(emailService).enviarConfirmando(eq(conta.getEmail()), anyString(), anyString(), anyString(), anyString());
        assertNull(recarregar(conta).getAvisoInatividadeEnviadoEm());
        assertFalse(temFotoDaConta(conta));
    }

    /** 7. */
    @Test
    void rotinaDuasVezes_ASegundaApagaZero() throws Exception {
        semClinica(novaConta());
        semClinica(novaConta());
        LocalDateTime depois = LocalDateTime.now().plusDays(31);

        assertEquals(2, rotina.apagarFotosSemClinica(depois));
        assertEquals(0, rotina.apagarFotosSemClinica(depois));
    }

    /** 8. */
    @Test
    void vinculoSemContaInativado_ApagaSoACopiaDaquelaClinica() throws Exception {
        User naA = usuario(a, RoleEnum.RECEPCIONISTA);
        User naB = usuario(b, RoleEnum.RECEPCIONISTA);
        enviarFoto(naA);
        enviarFoto(naB);
        assertTrue(temCopia(naA));

        inativar(donoA, naA);

        assertFalse(temCopia(naA));
        assertTrue(temCopia(naB));
        assertNull(versaoNaLista(donoA, naA));
        assertEquals(200, foto(donoB, naB).getStatus());

        assertNull(recarregar(naA).getFotoAtualizadaEm(), "a versão sai junto com a imagem");
        reativar(donoA, naA);
        assertNull(versaoNaLista(donoA, naA), "reativado, não pede uma foto que não existe");
    }

    /** 9. */
    @Test
    void acessoPerdidoPeloCadastroInativo_SegueOPrazoDe30Dias() throws Exception {
        Funcionario funcionario = new Funcionario();
        funcionario.setClinicaId(a.getId());
        funcionario.setNomeCompleto("F Teste");
        funcionario.setCpf("529.982.247-25");
        funcionario.setCargo(CargoFuncionarioEnum.values()[0]);
        funcionario.setAtivo(true);
        funcionario = mongoTemplate.save(funcionario);
        Dentista dentista = new Dentista();
        dentista.setClinicaId(a.getId());
        dentista.setNomeCompleto("D Teste");
        dentista.setAtivo(true);
        dentista = mongoTemplate.save(dentista);
        Conta doFuncionario = novaConta();
        User f = vinculo(doFuncionario, a);
        f.setFuncionarioId(funcionario.getId());
        f = userRepository.save(f);
        Conta doDentista = novaConta();
        User d = vinculo(doDentista, a);
        d.setDentistaId(dentista.getId());
        d = userRepository.save(d);
        enviarFoto(f);
        enviarFoto(d);

        assertEquals(204, chamar(HttpMethod.DELETE, "/api/funcionarios/" + funcionario.getId(), donoA, null).getStatus());
        assertEquals(204, chamar(HttpMethod.DELETE, "/api/dentistas/" + dentista.getId(), donoA, null).getStatus());
        assertNotNull(recarregar(doFuncionario).getSemVinculoAtivoDesde());
        assertNotNull(recarregar(doDentista).getSemVinculoAtivoDesde());

        assertEquals(0, rotina.apagarFotosSemClinica(LocalDateTime.now().plusDays(29)));
        assertTrue(temFotoDaConta(doFuncionario));
        assertTrue(temFotoDaConta(doDentista));
        assertEquals(2, rotina.apagarFotosSemClinica(LocalDateTime.now().plusDays(31)));
        assertFalse(temFotoDaConta(doFuncionario));
        assertFalse(temFotoDaConta(doDentista));
    }

    /** 10. */
    @Test
    void exclusaoAPedidoInterrompidaDepoisDasFotos_AExecucaoSeguinteConclui() throws Exception {
        Conta conta = novaConta();
        User naA = vinculo(conta, a);
        enviarFoto(naA);
        copiaAntiga(naA);
        doThrow(new IllegalStateException("queda simulada")).when(espiao)
                .updateFirst(any(Query.class), any(UpdateDefinition.class), eq(User.class));

        assertEquals(500, chamar(HttpMethod.POST, "/auth/excluir-conta", naA, "{\"senhaAtual\":\"" + SENHA + "\"}").getStatus());

        assertFalse(temFotoDaConta(conta), "as fotos saem antes de o contaId sair dos vínculos");
        assertFalse(temCopia(naA));
        assertNotNull(recarregar(conta), "a exclusão ficou pela metade");
        assertEquals(conta.getId(), recarregar(naA).getContaId());

        reset(espiao);
        assertEquals(1, rotina.excluirVencidas(LocalDateTime.now().plusDays(1)));
        assertNull(recarregar(conta));
        User depois = recarregar(naA);
        assertNull(depois.getContaId());
        assertNull(depois.getPassword());
        assertTrue(depois.getEmail().endsWith("@conta-excluida.invalid"));
    }

    /** 11. */
    @Test
    void logDaRotina_SoQuantidadesEIdDaConta(CapturedOutput saida) throws Exception {
        Conta falha = novaConta();
        semClinica(falha);
        Conta certa = novaConta();
        semClinica(certa);
        for (Conta c : new Conta[] {falha, certa}) {
            Conta atual = recarregar(c);
            atual.setSemVinculoAtivoDesde(LocalDateTime.now().minusDays(31));
            mongoTemplate.save(atual);
        }
        doThrow(new IllegalStateException("Fulana Sigilosa " + falha.getEmail())).when(espiao)
                .remove(eq(Query.query(Criteria.where("contaId").is(falha.getId()))), eq(FotoConta.class));

        rotina.executar();

        assertTrue(saida.getOut().contains("Fotos de contas sem clínica: 1 apagadas."));
        assertTrue(saida.getOut().contains("Falha ao apagar a foto da conta " + falha.getId() + ": IllegalStateException"));
        String daRotina = saida.getOut().lines().filter(l -> l.contains("ContaInativaService"))
                .collect(java.util.stream.Collectors.joining("\n"));
        assertFalse(daRotina.isBlank());
        for (String proibido : new String[] {"Fulana", "Sigilosa", falha.getEmail(), certa.getEmail()}) {
            assertFalse(daRotina.contains(proibido), proibido);
        }
        assertFalse(temFotoDaConta(certa), "a falha em uma conta não interrompe as demais");
    }

    // ───────────── acesso perdido pelo cadastro e exclusão a pedido interrompida ─────────────

    private Dentista dentistaDe(Clinica clinica) {
        Dentista dentista = new Dentista();
        dentista.setClinicaId(clinica.getId());
        dentista.setNomeCompleto("D Teste");
        dentista.setAtivo(true);
        return mongoTemplate.save(dentista);
    }

    private Funcionario funcionarioDe(Clinica clinica) {
        Funcionario funcionario = new Funcionario();
        funcionario.setClinicaId(clinica.getId());
        funcionario.setNomeCompleto("F Teste");
        funcionario.setCpf("529.982.247-25");
        funcionario.setCargo(CargoFuncionarioEnum.values()[0]);
        funcionario.setAtivo(true);
        return mongoTemplate.save(funcionario);
    }

    private static void semVersao(MockHttpServletResponse r) throws Exception {
        assertEquals(200, r.getStatus(), r.getContentAsString());
        JsonNode v = JSON.readTree(r.getContentAsString()).get("fotoAtualizadaEm");
        assertTrue(v == null || v.isNull(), r.getContentAsString());
    }

    @Test
    void cadastroInativoEmA_ASomeAFotoNaHoraEBEAProprioPessoaContinuamVendo() throws Exception {
        for (boolean comoDentista : new boolean[] {true, false}) {
            Conta conta = novaConta();
            User naA = vinculo(conta, a);
            String rota;
            if (comoDentista) {
                Dentista dentista = dentistaDe(a);
                naA.setDentistaId(dentista.getId());
                rota = "/api/dentistas/" + dentista.getId();
            } else {
                Funcionario funcionario = funcionarioDe(a);
                naA.setFuncionarioId(funcionario.getId());
                rota = "/api/funcionarios/" + funcionario.getId();
            }
            naA = userRepository.save(naA);
            User naB = vinculo(conta, b);
            enviarFoto(naB);
            assertEquals(200, foto(donoA, naA).getStatus());

            assertEquals(204, chamar(HttpMethod.DELETE, rota, donoA, null).getStatus());
            enviarFoto(naB);

            assertTrue(recarregar(naA).getAtivo(), "o usuário continua ativo: só o cadastro foi inativado");
            assertEquals(404, foto(donoA, naA).getStatus());
            assertNull(versaoNaLista(donoA, naA));
            semVersao(chamar(HttpMethod.PATCH, "/api/usuarios/" + naA.getId() + "/reativar", donoA, null));
            semVersao(chamar(HttpMethod.PUT, "/api/usuarios/" + naA.getId(), donoA,
                    "{\"name\":\"Fulana Sigilosa\",\"email\":\"" + conta.getEmail() + "\",\"role\":\"RECEPCIONISTA\"}"));
            assertEquals(200, foto(donoB, naB).getStatus());
            assertNotNull(versaoNaLista(donoB, naB));
            assertEquals(200, chamar(HttpMethod.GET, MINHA, naB, null).getStatus(), "a própria foto");
            JsonNode eu = json(chamar(HttpMethod.GET, "/api/usuarios/me", naB, null));
            assertFalse(eu.get("fotoAtualizadaEm").isNull());
        }
    }

    @Test
    void listaDeUsuarios_ConsultaCadaCadastroUmaVezSo() throws Exception {
        for (int i = 0; i < 3; i++) {
            User d = usuario(a, RoleEnum.RECEPCIONISTA);
            d.setDentistaId(dentistaDe(a).getId());
            userRepository.save(d);
            User f = usuario(a, RoleEnum.RECEPCIONISTA);
            f.setFuncionarioId(funcionarioDe(a).getId());
            userRepository.save(f);
        }
        var db = mongoTemplate.getDb();
        db.runCommand(new org.bson.Document("profile", 2));
        try {
            assertEquals(200, chamar(HttpMethod.GET, "/api/usuarios", donoA, null).getStatus());
        } finally {
            db.runCommand(new org.bson.Document("profile", 0));
        }
        for (String colecao : new String[] {"dentistas", "funcionarios"}) {
            assertEquals(1, db.getCollection("system.profile")
                    .countDocuments(new org.bson.Document("ns", db.getName() + "." + colecao)), colecao);
        }
    }

    private void interromperAoDesativarOsVinculos(User naA) throws Exception {
        doThrow(new IllegalStateException("queda simulada")).when(espiao)
                .updateMulti(any(Query.class), any(UpdateDefinition.class), eq(User.class));
        assertEquals(500, chamar(HttpMethod.POST, "/auth/excluir-conta", naA, "{\"senhaAtual\":\"" + SENHA + "\"}").getStatus());
        reset(espiao);
        assertTrue(recarregar(naA).getAtivo(), "parou antes de desativar o vínculo");
    }

    @Test
    void exclusaoAPedidoConcluidaPelaRotina_DeixaORegistroNoLog(CapturedOutput saida) throws Exception {
        Conta conta = novaConta();
        User naA = vinculo(conta, a);
        doThrow(new IllegalStateException("queda simulada")).when(espiao)
                .updateFirst(any(Query.class), any(UpdateDefinition.class), eq(User.class));
        assertEquals(500, chamar(HttpMethod.POST, "/auth/excluir-conta", naA, "{\"senhaAtual\":\"" + SENHA + "\"}").getStatus());
        reset(espiao);
        String registro = "Conta " + conta.getId() + " excluída a pedido do titular.";
        assertFalse(saida.getOut().contains(registro));

        assertEquals(1, rotina.excluirVencidas(LocalDateTime.now().plusDays(1)));

        assertTrue(saida.getOut().contains(registro));
    }

    @Test
    void exclusaoAPedidoParadaAntesDeDesativarOsVinculos_NaoECancelada(CapturedOutput saida) throws Exception {
        Conta conta = novaConta();
        User naA = vinculo(conta, a);
        interromperAoDesativarOsVinculos(naA);

        // Um evento qualquer da clínica recalcula o vínculo antes de a rotina rodar
        contaService.atualizarSemVinculoAtivo(conta.getId());
        assertEquals(1, rotina.excluirVencidas(LocalDateTime.now().plusDays(1)));

        assertNull(recarregar(conta));
        assertFalse(recarregar(naA).getAtivo());
        assertNull(recarregar(naA).getContaId());
        assertTrue(saida.getOut().contains("Conta " + conta.getId() + " excluída a pedido do titular."));
    }

    @Test
    void exclusaoPendenteDeQuemPassouASerDono_NaoDeixaAClinicaSemDono() throws Exception {
        Conta conta = novaConta();
        User naA = vinculo(conta, a);
        interromperAoDesativarOsVinculos(naA);
        User dona = vinculo(conta, clinicaPro());
        dona.setRole(RoleEnum.PROPRIETARIO);
        userRepository.save(dona);

        assertEquals(0, rotina.excluirVencidas(LocalDateTime.now().plusDays(1)));

        assertEquals(Conta.EXCLUSAO_PEDIDA_PELO_TITULAR, recarregar(conta).getAvisoInatividadeEnviadoEm(), "o pedido fica pendente");
    }

    // ───────────── revisão do Arquiteto e do QA ─────────────

    private void interromperEConferirAMarca(User naA) throws Exception {
        interromperAoDesativarOsVinculos(naA);
        assertEquals(Conta.EXCLUSAO_PEDIDA_PELO_TITULAR,
                mongoTemplate.findById(recarregar(naA).getContaId(), Conta.class).getAvisoInatividadeEnviadoEm());
    }

    @Test
    void acessoDevolvidoPelaEdicaoDoUsuario_OPrazoRecomecaDoZero() throws Exception {
        Conta conta = novaConta();
        User naA = vinculo(conta, a);
        Dentista dentista = dentistaDe(a);
        naA.setDentistaId(dentista.getId());
        naA = userRepository.save(naA);
        enviarFoto(naA);
        assertEquals(204, chamar(HttpMethod.DELETE, "/api/dentistas/" + dentista.getId(), donoA, null).getStatus());
        Conta antiga = recarregar(conta);
        antiga.setSemVinculoAtivoDesde(LocalDateTime.now().minusDays(20));
        mongoTemplate.save(antiga);

        MockHttpServletResponse edicao = chamar(HttpMethod.PUT, "/api/usuarios/" + naA.getId(), donoA, "{\"name\":\"Fulana\","
                + "\"email\":\"" + conta.getEmail() + "\",\"role\":\"RECEPCIONISTA\",\"dentistaId\":\"\"}");
        assertEquals(200, edicao.getStatus(), edicao.getContentAsString());
        assertNull(recarregar(conta).getSemVinculoAtivoDesde(), "com o acesso de volta, a data antiga sai");

        inativar(donoA, naA);
        assertEquals(0, rotina.apagarFotosSemClinica(LocalDateTime.now().plusDays(29)));
        assertTrue(temFotoDaConta(conta));
    }

    @Test
    void trocarOuRemoverAPropriaFoto_ApagaAsCopiasDeTodosOsVinculos() throws Exception {
        Conta conta = novaConta();
        User naA = vinculo(conta, a);
        User naB = vinculo(conta, b);
        User outra = usuario(a, RoleEnum.RECEPCIONISTA);
        copiaAntiga(outra);
        copiaAntiga(naA);
        copiaAntiga(naB);

        enviarFoto(naA);
        assertFalse(temCopia(naA), "ao trocar");
        assertFalse(temCopia(naB), "ao trocar, também na outra clínica");

        copiaAntiga(naA);
        copiaAntiga(naB);
        assertEquals(204, chamar(HttpMethod.DELETE, MINHA, naB, null).getStatus());
        assertFalse(temCopia(naA), "ao remover");
        assertFalse(temCopia(naB));
        assertTrue(temCopia(outra), "só as da própria conta");
    }

    @Test
    void clinicaCadastradaDepoisDoPedido_RetiraAMarcaEAContaFica() throws Exception {
        Conta conta = novaConta();
        User naA = vinculo(conta, a);
        interromperEConferirAMarca(naA);

        MockHttpServletResponse cadastro = chamar(HttpMethod.POST, "/auth/register-clinica", null, "{\"clinicaNome\":\"Nova\","
                + "\"adminNome\":\"Fulana\",\"adminEmail\":\"" + conta.getEmail() + "\",\"adminPassword\":\"" + SENHA + "\"}");
        assertEquals(201, cadastro.getStatus(), cadastro.getContentAsString());

        assertNull(recarregar(conta).getAvisoInatividadeEnviadoEm(), "a marca sai");
        assertNull(recarregar(conta).getSemVinculoAtivoDesde());
        assertEquals(0, rotina.excluirVencidas(LocalDateTime.now().plusDays(400)));
        assertNotNull(recarregar(conta));
    }

    @Test
    void fotoQueChegaDepoisDaContaExcluida_NaoFicaOrfa() throws Exception {
        Conta conta = novaConta();
        User naA = vinculo(conta, a);
        doAnswer(chamada -> {
            mongoTemplate.remove(Query.query(Criteria.where("id").is(conta.getId())), Conta.class);
            return chamada.callRealMethod();
        }).when(espiao).save(any(FotoConta.class));

        enviarFoto(naA);

        assertFalse(temFotoDaConta(conta));
    }

    @Test
    void fotoGravadaDuranteAExclusao_NaoFicaOrfa() throws Exception {
        Conta conta = novaConta();
        User naA = vinculo(conta, a);
        doAnswer(chamada -> {
            mongoTemplate.save(FotoConta.builder().contaId(conta.getId()).tipo("image/webp").dados(new byte[] {1}).build());
            return chamada.callRealMethod();
        }).when(espiao).remove(any(Query.class), eq(Conta.class));

        assertEquals(200, chamar(HttpMethod.POST, "/auth/excluir-conta", naA, "{\"senhaAtual\":\"" + SENHA + "\"}").getStatus());

        assertNull(recarregar(conta));
        assertFalse(temFotoDaConta(conta));
    }

    @Test
    void usuarioInexistenteComCopiaOrfa_Responde404() throws Exception {
        String orfao = new org.bson.types.ObjectId().toHexString();
        mongoTemplate.save(FotoUsuario.builder().userId(orfao).clinicaId(a.getId()).tipo("image/webp").dados(new byte[] {1})
                .build());

        assertEquals(404, chamar(HttpMethod.GET, "/api/usuarios/" + orfao + "/foto", donoA, null).getStatus());
    }

    @Test
    void outraClinicaEColegaSemGestaoDeUsuarios_NaoLeemAFoto() throws Exception {
        Conta conta = novaConta();
        User naA = vinculo(conta, a);
        User naB = vinculo(conta, b);
        enviarFoto(naB);
        User colega = usuario(a, RoleEnum.RECEPCIONISTA);
        colega.setPermissoes(java.util.EnumSet.of(com.example.demo.enums.PermissaoEnum.DASHBOARD));
        colega = userRepository.save(colega);
        assertEquals(200, foto(colega, naA).getStatus(), "antes da saída o colega vê");

        assertEquals(404, foto(donoA, naB).getStatus(), "o id do vínculo de B não serve em A");
        inativar(donoA, naA);
        assertEquals(404, foto(colega, naA).getStatus());
    }

    @Test
    void tokenEmitidoAntesDaSaida_NaoLeAPropriaFotoEmA() throws Exception {
        for (boolean peloCadastro : new boolean[] {false, true}) {
            Conta conta = novaConta();
            User naA = vinculo(conta, a);
            Dentista dentista = dentistaDe(a);
            naA.setDentistaId(dentista.getId());
            naA = userRepository.save(naA);
            enviarFoto(naA);
            String token = tokenService.generateToken(naA, a.getNome());
            assertEquals(200, comToken(token));

            if (peloCadastro) {
                assertEquals(204, chamar(HttpMethod.DELETE, "/api/dentistas/" + dentista.getId(), donoA, null).getStatus());
            } else {
                inativar(donoA, naA);
            }

            int depois = comToken(token);
            assertTrue(depois == 401 || depois == 403, "veio " + depois);
        }
    }

    private int comToken(String token) throws Exception {
        return mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get(MINHA)
                .header("Authorization", "Bearer " + token)).andReturn().getResponse().getStatus();
    }

    @Test
    void viraProprietarioDuranteAEtapaDoGoogle_NadaEApagadoNemDesativado() throws Exception {
        Conta conta = novaConta();
        User naA = vinculo(conta, a);
        enviarFoto(naA);
        Clinica nova = clinicaPro();
        doAnswer(chamada -> {
            if (userRepository.findAll().stream().noneMatch(u -> nova.getId().equals(u.getClinicaId()))) {
                User dona = vinculo(conta, nova);
                dona.setRole(RoleEnum.PROPRIETARIO);
                userRepository.save(dona);
            }
            return null;
        }).when(conexaoGoogleService).desconectarDoUsuario(anyString(), anyString());

        assertEquals(409, chamar(HttpMethod.POST, "/auth/excluir-conta", naA, "{\"senhaAtual\":\"" + SENHA + "\"}").getStatus());

        assertNotNull(recarregar(conta));
        assertTrue(temFotoDaConta(conta));
        User depois = recarregar(naA);
        assertTrue(depois.getAtivo(), "o vínculo anterior continua ativo");
        assertEquals(conta.getId(), depois.getContaId());
        assertEquals(conta.getEmail(), depois.getEmail());
    }
}
