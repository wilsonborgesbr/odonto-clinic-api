package com.example.demo.controller;

import com.example.demo.config.ContaIndices;
import com.example.demo.email.EmailService;
import com.example.demo.enums.CicloAssinaturaEnum;
import com.example.demo.enums.PlanoEnum;
import com.example.demo.enums.RoleEnum;
import com.example.demo.model.Clinica;
import com.example.demo.model.Conta;
import com.example.demo.model.FotoConta;
import com.example.demo.model.FotoUsuario;
import com.example.demo.model.User;
import com.example.demo.service.ContaInativaService;
import com.example.demo.service.RateLimitService;
import com.example.demo.util.FusoBrasil;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIf;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.HttpMethod;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

import java.time.LocalDateTime;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

/** Rotina de contas sem vínculo ativo: aviso aos 12 meses, exclusão 30 dias depois e link para manter (docs/contrato-conta-unica.md). */
@SpringBootTest(properties = {"spring.mongodb.uri=mongodb://localhost:27017/tmp_teste_conta_inativa",
        "asaas.webhook-token=" + AssinaturaTestBase.TOKEN_WEBHOOK})
@AutoConfigureMockMvc
@EnabledIf("com.example.demo.controller.AssinaturaTestBase#mongoLocalDisponivel")
class ContaInativaIntegracaoTest extends AssinaturaTestBase {

    private static final BCryptPasswordEncoder BCRYPT = new BCryptPasswordEncoder();
    private static final String SENHA = "SenhaDaConta#1";
    private static final Pattern TOKEN = Pattern.compile("/manter-conta\\?token=([A-Za-z0-9_-]+)");

    @MockitoBean EmailService emailService;
    @MockitoBean com.example.demo.googlecalendar.ConexaoGoogleService conexaoGoogleService;
    @Autowired ContaInativaService rotina;
    @Autowired RateLimitService rateLimitService;

    private Clinica a;
    private LocalDateTime agora;

    @BeforeEach
    void preparar() {
        mongoTemplate.remove(new org.springframework.data.mongodb.core.query.Query(), Conta.class);
        new ContaIndices(mongoTemplate).criar();
        rateLimitService.esquecer("login:ip:127.0.0.1");
        a = clinica();
        ativa(a, PlanoEnum.PRO, CicloAssinaturaEnum.MENSAL, "sub_" + a.getId(), FusoBrasil.hoje().plusDays(10));
        agora = LocalDateTime.now();
        when(emailService.enviarConfirmando(anyString(), anyString(), anyString(), anyString(), anyString())).thenReturn(true);
    }

    /** Conta com um vínculo (desativado ou não) na clínica A e a data em que ficou sem vínculo ativo. */
    private Conta conta(boolean vinculoAtivo, LocalDateTime semVinculoDesde, LocalDateTime avisoEm) {
        String email = "inativa-" + UUID.randomUUID().toString().substring(0, 8) + "@teste.com";
        Conta conta = mongoTemplate.save(Conta.builder().email(email).password(BCRYPT.encode(SENHA)).emailConfirmado(true)
                .versaoSessao(0).semVinculoAtivoDesde(semVinculoDesde).avisoInatividadeEnviadoEm(avisoEm)
                .fotoAtualizadaEm(agora).build());
        User u = usuario(a, RoleEnum.RECEPCIONISTA);
        u.setName("Pessoa Inativa");
        u.setContaId(conta.getId());
        u.setEmail(email);
        u.setPassword(conta.getPassword());
        u.setAtivo(vinculoAtivo);
        u.setFotoAtualizadaEm(agora);
        userRepository.save(u);
        mongoTemplate.save(FotoConta.builder().contaId(conta.getId()).tipo("image/webp").dados(new byte[] {1}).atualizadoEm(agora).build());
        mongoTemplate.save(FotoUsuario.builder().userId(u.getId()).clinicaId(a.getId()).tipo("image/webp").dados(new byte[] {2})
                .atualizadoEm(agora).build());
        return conta;
    }

    private Conta recarregar(Conta conta) {
        return mongoTemplate.findById(conta.getId(), Conta.class);
    }

    private User vinculo(Conta conta) {
        return userRepository.findByEmail(conta.getEmail()).get(0);
    }

    private String avisoEnviadoPara(Conta conta) {
        ArgumentCaptor<String> texto = ArgumentCaptor.forClass(String.class);
        verify(emailService).enviarConfirmando(eq(conta.getEmail()), eq("Aviso de exclusão da sua conta no Bokka"), anyString(),
                texto.capture(), eq("conta-inativa"));
        assertTrue(texto.getValue().contains("Olá, Pessoa Inativa!"));
        assertTrue(texto.getValue().contains("excluiremos o e-mail e a senha da sua conta"));
        assertFalse(texto.getValue().contains("foto"), "a foto já terá sido apagada");
        assertFalse(texto.getValue().contains("${"));
        Matcher m = TOKEN.matcher(texto.getValue());
        assertTrue(m.find(), texto.getValue());
        return m.group(1);
    }

    private MockHttpServletResponse manter(String token) throws Exception {
        return chamar(HttpMethod.POST, "/auth/manter-conta", null, "{\"token\":\"" + token + "\"}");
    }

    @Test
    void aviso_SoAos12MesesSemVinculoAtivoEUmaVezSo() throws Exception {
        Conta velha = conta(false, agora.minusMonths(12).minusDays(1), null);
        Conta recente = conta(false, agora.minusMonths(11), null);
        Conta voltouAoAtivo = conta(true, agora.minusMonths(13), null);

        assertEquals(1, rotina.avisar(agora));
        avisoEnviadoPara(velha);
        assertNotNull(recarregar(velha).getAvisoInatividadeEnviadoEm());
        assertNull(recarregar(recente).getAvisoInatividadeEnviadoEm());
        assertNull(recarregar(voltouAoAtivo).getSemVinculoAtivoDesde(), "com vínculo ativo o prazo é limpo, sem e-mail");
        verify(emailService, never()).enviarConfirmando(eq(recente.getEmail()), any(), any(), any(), any());
        verify(emailService, never()).enviarConfirmando(eq(voltouAoAtivo.getEmail()), any(), any(), any(), any());

        assertEquals(0, rotina.avisar(agora.plusDays(1)), "não repete o aviso");
        verify(emailService, times(1)).enviarConfirmando(any(), any(), any(), any(), any());
    }

    @Test
    void aviso_QueNaoSaiuNaoContaENaoLevaAExclusao() {
        Conta conta = conta(false, agora.minusMonths(13), null);
        when(emailService.enviarConfirmando(anyString(), anyString(), anyString(), anyString(), anyString())).thenReturn(false);

        assertEquals(0, rotina.avisar(agora));
        assertNull(recarregar(conta).getAvisoInatividadeEnviadoEm());
        assertEquals(0, mongoTemplate.count(org.springframework.data.mongodb.core.query.Query.query(
                org.springframework.data.mongodb.core.query.Criteria.where("userId").is("conta:" + conta.getId())),
                com.example.demo.model.AuthToken.class), "o link do aviso que não saiu não fica valendo");
        assertEquals(0, rotina.excluirVencidas(agora.plusDays(40)));
        assertNotNull(recarregar(conta));
    }

    @Test
    void exclusao_30DiasDepoisDoAvisoApagaEmailSenhaEFotoEMantemOVinculoNaClinica() throws Exception {
        Conta vencida = conta(false, agora.minusMonths(14), agora.minusDays(30).minusMinutes(1));
        Conta noPrazo = conta(false, agora.minusMonths(13), agora.minusDays(29));
        Conta reativada = conta(true, agora.minusMonths(14), agora.minusDays(31));
        User daVencida = vinculo(vencida);

        assertEquals(1, rotina.excluirVencidas(agora));

        assertNull(recarregar(vencida), "e-mail, senha e dados da conta excluídos");
        assertNull(mongoTemplate.findById(vencida.getId(), FotoConta.class));
        assertNull(mongoTemplate.findById(daVencida.getId(), FotoUsuario.class));
        User depois = userRepository.findById(daVencida.getId()).orElseThrow();
        assertNull(depois.getContaId());
        assertNull(depois.getPassword(), "sem cópia da senha no vínculo");
        assertEquals("excluido-" + depois.getId() + "@conta-excluida.invalid", depois.getEmail(), "o e-mail sai também do vínculo");
        verify(conexaoGoogleService).desconectarDoUsuario(daVencida.getClinicaId(), daVencida.getId());
        assertNull(depois.getFotoAtualizadaEm());
        assertEquals(a.getId(), depois.getClinicaId(), "o vínculo e os registros ficam com a clínica");
        assertEquals(401, chamar(HttpMethod.POST, "/auth/login", null,
                "{\"email\":\"" + vencida.getEmail() + "\",\"password\":\"" + SENHA + "\"}").getStatus());

        assertNotNull(recarregar(noPrazo));
        Conta aindaComVinculo = recarregar(reativada);
        assertNotNull(aindaComVinculo);
        assertNull(aindaComVinculo.getAvisoInatividadeEnviadoEm());
        assertNull(aindaComVinculo.getSemVinculoAtivoDesde());
    }

    @Test
    void linkDoAviso_MantemAContaERecomecaOPrazoUmaVezSo() throws Exception {
        Conta conta = conta(false, agora.minusMonths(13), null);
        rotina.avisar(agora);
        String token = avisoEnviadoPara(conta);

        MockHttpServletResponse r = manter(token);
        assertEquals(200, r.getStatus(), r.getContentAsString());
        assertEquals(ContaInativaService.MSG_MANTIDA, json(r).get("mensagem").asString());
        Conta mantida = recarregar(conta);
        assertNull(mantida.getAvisoInatividadeEnviadoEm());
        assertTrue(mantida.getSemVinculoAtivoDesde().isAfter(agora.minusMinutes(1)), "o prazo de 12 meses recomeça");

        assertEquals(0, rotina.excluirVencidas(agora.plusDays(31)));
        assertNotNull(recarregar(conta));
        assertEquals(400, manter(token).getStatus(), "o link vale uma vez");
        assertEquals(400, manter("inventado").getStatus());
    }

    @Test
    void exclusaoAPedido_ExigeASenhaERecusaProprietarioDeClinicaAtiva() throws Exception {
        Conta conta = conta(true, null, null);
        User recepcao = vinculo(conta);
        User dona = usuario(a, RoleEnum.PROPRIETARIO);
        dona.setContaId(conta.getId());
        dona.setEmail(conta.getEmail());
        Clinica outra = clinica();
        dona.setClinicaId(outra.getId());
        dona = userRepository.save(dona);

        MockHttpServletResponse semSenha = chamar(HttpMethod.POST, "/auth/excluir-conta", recepcao, "{}");
        assertEquals(400, semSenha.getStatus(), semSenha.getContentAsString());
        assertEquals(400, chamar(HttpMethod.POST, "/auth/excluir-conta", recepcao, "{\"senhaAtual\":\"Errada#1\"}").getStatus());
        erro(chamar(HttpMethod.POST, "/auth/excluir-conta", recepcao, "{\"senhaAtual\":\"" + SENHA + "\"}"), 409,
                ContaInativaService.MSG_PROPRIETARIO);
        assertNotNull(recarregar(conta));

        outra.setAtivo(false);
        clinicaRepository.save(outra);
        MockHttpServletResponse ok = chamar(HttpMethod.POST, "/auth/excluir-conta", recepcao, "{\"senhaAtual\":\"" + SENHA + "\"}");
        assertEquals(200, ok.getStatus(), ok.getContentAsString());
        assertEquals(ContaInativaService.MSG_EXCLUIDA, json(ok).get("mensagem").asString());
        assertNull(recarregar(conta));
        for (User u : java.util.List.of(recepcao, dona)) {
            User depois = userRepository.findById(u.getId()).orElseThrow();
            assertFalse(depois.getAtivo(), "o vínculo fica inativo na clínica");
            assertNull(depois.getPassword());
            assertNull(depois.getContaId());
            assertTrue(depois.getEmail().endsWith("@conta-excluida.invalid"));
            verify(conexaoGoogleService).desconectarDoUsuario(u.getClinicaId(), u.getId());
        }
        assertNull(mongoTemplate.findById(recepcao.getId(), FotoUsuario.class));
        assertEquals(401, chamar(HttpMethod.POST, "/auth/login", null,
                "{\"email\":\"" + conta.getEmail() + "\",\"password\":\"" + SENHA + "\"}").getStatus());
    }

    @Test
    void reativarOVinculo_LimpaOAvisoEOPrazo() throws Exception {
        Conta conta = conta(false, agora.minusMonths(13), agora.minusDays(10));
        User dono = usuario(a, RoleEnum.PROPRIETARIO);

        assertEquals(200, chamar(HttpMethod.PATCH, "/api/usuarios/" + vinculo(conta).getId() + "/reativar", dono, null).getStatus());

        Conta depois = recarregar(conta);
        assertNull(depois.getAvisoInatividadeEnviadoEm());
        assertNull(depois.getSemVinculoAtivoDesde());
        assertEquals(0, rotina.excluirVencidas(agora.plusDays(40)));
    }
}
