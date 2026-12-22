package com.example.demo.controller;

import com.example.demo.config.ContaIndices;
import com.example.demo.enums.CicloAssinaturaEnum;
import com.example.demo.enums.PlanoEnum;
import com.example.demo.enums.RoleEnum;
import com.example.demo.model.Clinica;
import com.example.demo.model.Conta;
import com.example.demo.model.Dentista;
import com.example.demo.model.User;
import com.example.demo.util.FusoBrasil;
import com.auth0.jwt.JWT;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIf;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.HttpMethod;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;

import static org.junit.jupiter.api.Assertions.*;

/** Etapa 1 da conta única: índices, claims do token e sessão validada na Conta (docs/contrato-conta-unica.md). */
@SpringBootTest(properties = {"spring.mongodb.uri=mongodb://localhost:27017/tmp_teste_conta_unica_sessao",
        "asaas.webhook-token=" + AssinaturaTestBase.TOKEN_WEBHOOK})
@AutoConfigureMockMvc
@EnabledIf("com.example.demo.controller.AssinaturaTestBase#mongoLocalDisponivel")
class ContaUnicaSessaoIntegracaoTest extends AssinaturaTestBase {

    private Clinica a;
    private Clinica b;

    @BeforeEach
    void preparar() {
        new ContaIndices(mongoTemplate).criar();
        a = clinica();
        ativa(a, PlanoEnum.PRO, CicloAssinaturaEnum.MENSAL, "sub_" + a.getId(), FusoBrasil.hoje().plusDays(10));
        b = clinica();
        ativa(b, PlanoEnum.PRO, CicloAssinaturaEnum.MENSAL, "sub_" + b.getId(), FusoBrasil.hoje().plusDays(10));
    }

    private Conta conta(String email) {
        return mongoTemplate.save(Conta.builder().email(email).password("hash").versaoSessao(3).build());
    }

    private User vincular(User user, Conta conta) {
        user.setContaId(conta.getId());
        user.setEmail(conta.getEmail());
        return userRepository.save(user);
    }

    private String token(User user, Clinica clinica) {
        return tokenService.generateToken(user, clinica.getCodigo(), clinica.getNome());
    }

    private MockHttpServletResponse me(String token) throws Exception {
        MockHttpServletResponse r = mvc.perform(MockMvcRequestBuilders.get("/api/usuarios/me")
                .header("Authorization", "Bearer " + token)).andReturn().getResponse();
        r.setCharacterEncoding("UTF-8");
        return r;
    }

    @Test
    void indices_EmailUnicoEntreContasEUmVinculoPorContaEmCadaClinica() {
        Conta conta = conta("pessoa@teste.com");
        assertThrows(DuplicateKeyException.class, () -> conta("pessoa@teste.com"));

        vincular(usuario(a, RoleEnum.PROPRIETARIO), conta);
        vincular(usuario(b, RoleEnum.DENTISTA), conta);
        User segundoNaMesma = usuario(a, RoleEnum.RECEPCIONISTA);
        segundoNaMesma.setContaId(conta.getId());
        assertThrows(DuplicateKeyException.class, () -> userRepository.save(segundoNaMesma));

        usuario(a, RoleEnum.RECEPCIONISTA);
        usuario(a, RoleEnum.RECEPCIONISTA);
        assertEquals(4, userRepository.findByClinicaId(a.getId()).size(), "vínculos sem conta não entram no índice");
    }

    @Test
    void token_TrazContaIdEAVersaoDaConta() {
        Conta conta = conta("versao@teste.com");
        User vinculado = vincular(usuario(a, RoleEnum.PROPRIETARIO), conta);
        var decodificado = JWT.decode(token(vinculado, a));
        assertEquals(conta.getId(), decodificado.getClaim("contaId").asString());
        assertEquals(3, decodificado.getClaim("versaoSessao").asInt(), "versão da Conta, não do vínculo");
        assertEquals(vinculado.getId(), decodificado.getClaim("userId").asString());

        User legado = usuario(b, RoleEnum.PROPRIETARIO);
        var semConta = JWT.decode(token(legado, b));
        assertTrue(semConta.getClaim("contaId").isNull());
        assertEquals(0, semConta.getClaim("versaoSessao").asInt());
    }

    @Test
    void sessao_TrocarASenhaDaContaEncerraTodasAsClinicas() throws Exception {
        Conta conta = conta("duas@teste.com");
        User emA = vincular(usuario(a, RoleEnum.PROPRIETARIO), conta);
        User emB = vincular(usuario(b, RoleEnum.DENTISTA), conta);
        String tokenA = token(emA, a);
        String tokenB = token(emB, b);
        assertEquals(200, me(tokenA).getStatus());
        assertEquals(200, me(tokenB).getStatus());

        Conta.incrementarVersaoSessao(mongoTemplate, conta.getId());

        for (String antigo : new String[] {tokenA, tokenB}) {
            MockHttpServletResponse r = me(antigo);
            assertEquals(401, r.getStatus());
            assertEquals("Sessão encerrada. Entre novamente.", json(r).get("mensagem").asString());
        }
        assertEquals(200, me(token(emA, a)).getStatus(), "novo login vale");
    }

    @Test
    void sessao_ContaETokenPrecisamConcordar() throws Exception {
        User user = usuario(a, RoleEnum.PROPRIETARIO);
        String antesDeVincular = token(user, a);
        assertEquals(200, me(antesDeVincular).getStatus(), "modelo anterior segue funcionando");

        Conta conta = conta(user.getEmail());
        conta.setVersaoSessao(0);
        mongoTemplate.save(conta);
        User vinculado = vincular(user, conta);
        MockHttpServletResponse semConta = me(token(usuario(b, RoleEnum.PROPRIETARIO), b));
        assertEquals(200, semConta.getStatus());
        MockHttpServletResponse r = me(antesDeVincular);
        assertEquals(401, r.getStatus(), "token sem contaId não vale para vínculo com conta, mesmo com versão igual");
        assertEquals("Sessão encerrada. Entre novamente.", json(r).get("mensagem").asString());
        String comConta = token(vinculado, a);
        assertEquals(200, me(comConta).getStatus());

        mongoTemplate.remove(conta);
        assertEquals(401, me(comConta).getStatus(), "conta apagada derruba a sessão");
    }

    @Test
    void sessao_DesativarOVinculoNaoAfetaOutraClinicaDaConta() throws Exception {
        Conta conta = conta("vinculos@teste.com");
        User emA = vincular(usuario(a, RoleEnum.RECEPCIONISTA), conta);
        User emB = vincular(usuario(b, RoleEnum.DENTISTA), conta);
        String tokenA = token(emA, a);
        String tokenB = token(emB, b);

        emA.setAtivo(false);
        userRepository.save(emA);
        assertEquals(403, me(tokenA).getStatus(), "vínculo inativo perde o acesso àquela clínica (como hoje)");
        assertEquals(200, me(tokenB).getStatus(), "a conta e o outro vínculo continuam");
        assertTrue(mongoTemplate.findById(conta.getId(), Conta.class) != null);

        emA.setAtivo(true);
        userRepository.save(emA);
        assertEquals(200, me(tokenA).getStatus(), "reativar devolve o acesso");
    }

    @Test
    void semVinculoAtivoDesde_MarcaQuandoOUltimoVinculoCaiELimpaAoReativar() throws Exception {
        User donoA = usuario(a, RoleEnum.PROPRIETARIO);
        User donoB = usuario(b, RoleEnum.PROPRIETARIO);
        Dentista dentista = new Dentista();
        dentista.setClinicaId(b.getId());
        dentista.setNomeCompleto("Dra. Conta");
        dentista.setAtivo(true);
        dentista = mongoTemplate.save(dentista);
        Conta conta = conta("inativa@teste.com");
        User emA = vincular(usuario(a, RoleEnum.RECEPCIONISTA), conta);
        User emB = usuario(b, RoleEnum.DENTISTA);
        emB.setDentistaId(dentista.getId());
        emB = vincular(emB, conta);

        assertEquals(204, chamar(HttpMethod.DELETE, "/api/usuarios/" + emA.getId(), donoA, null).getStatus());
        assertNull(desde(conta), "ainda tem o vínculo ativo na clínica B");

        assertEquals(204, chamar(HttpMethod.DELETE, "/api/dentistas/" + dentista.getId(), donoB, null).getStatus());
        var marcada = desde(conta);
        assertNotNull(marcada, "cadastro inativo tira o último acesso");
        assertNotNull(mongoTemplate.findById(conta.getId(), Conta.class), "a conta continua existindo");

        contaService.atualizarSemVinculoAtivo(conta.getId());
        assertEquals(marcada, desde(conta), "a data do início não muda enquanto continuar sem vínculo");

        assertEquals(200, chamar(HttpMethod.PATCH, "/api/usuarios/" + emA.getId() + "/reativar", donoA, null).getStatus());
        assertNull(desde(conta), "reativar o vínculo limpa a data");

        assertEquals(204, chamar(HttpMethod.DELETE, "/api/usuarios/" + emA.getId(), donoA, null).getStatus());
        assertNotNull(desde(conta));
        assertEquals(200, chamar(HttpMethod.PATCH, "/api/dentistas/" + dentista.getId() + "/reativar", donoB, null).getStatus());
        assertNull(desde(conta), "reativar o cadastro também devolve o acesso");
    }

    @org.springframework.beans.factory.annotation.Autowired
    com.example.demo.service.ContaService contaService;

    private java.time.LocalDateTime desde(Conta conta) {
        return mongoTemplate.findById(conta.getId(), Conta.class).getSemVinculoAtivoDesde();
    }
}
