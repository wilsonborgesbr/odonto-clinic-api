package com.example.demo.controller;

import com.example.demo.enums.BaseComissaoEnum;
import com.example.demo.enums.CicloAssinaturaEnum;
import com.example.demo.enums.PlanoEnum;
import com.example.demo.enums.RoleEnum;
import com.example.demo.model.Clinica;
import com.example.demo.model.User;
import com.example.demo.util.FusoBrasil;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIf;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.HttpMethod;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import static org.junit.jupiter.api.Assertions.*;
import tools.jackson.databind.JsonNode;

/** Dados da clínica e alteração de senha do logado (docs/contrato-perfil-clinica.md). */
@SpringBootTest(properties = {"spring.mongodb.uri=mongodb://localhost:27017/tmp_teste_perfil_clinica",
        "asaas.webhook-token=" + AssinaturaTestBase.TOKEN_WEBHOOK})
@AutoConfigureMockMvc
@EnabledIf("com.example.demo.controller.AssinaturaTestBase#mongoLocalDisponivel")
class PerfilClinicaIntegracaoTest extends AssinaturaTestBase {

    private static final String DADOS = "/api/clinica/dados";
    private static final String SENHA = "/api/usuarios/me/senha";
    private final BCryptPasswordEncoder encoder = new BCryptPasswordEncoder();

    @org.springframework.beans.factory.annotation.Autowired
    private com.example.demo.service.AuthTokenService authTokenService;

    private Clinica pro;
    private User dono;
    private User socio;
    private User recepcao;

    @BeforeEach
    void preparar() {
        pro = clinica();
        ativa(pro, PlanoEnum.PRO, CicloAssinaturaEnum.MENSAL, "sub_" + pro.getId(), FusoBrasil.hoje().plusDays(10));
        dono = comSenha(usuario(pro, RoleEnum.PROPRIETARIO));
        socio = comSenha(usuario(pro, RoleEnum.SOCIO));
        recepcao = usuario(pro, RoleEnum.RECEPCIONISTA);
    }

    private User comSenha(User u) {
        u.setPassword(encoder.encode("senhaAntiga1"));
        return userRepository.save(u);
    }

    @org.springframework.beans.factory.annotation.Value("${api.security.token.secret}")
    private String segredo;

    private int me(String jwt) throws Exception {
        return mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get("/api/usuarios/me")
                .header("Authorization", "Bearer " + jwt)).andReturn().getResponse().getStatus();
    }

    private int chamarSemAtor(User u) throws Exception {
        return me(tokenService.generateToken(u, pro.getCodigo(), pro.getNome()));
    }

    private JsonNode ok(MockHttpServletResponse r) throws Exception {
        assertEquals(200, r.getStatus(), r.getContentAsString());
        return json(r);
    }

    private void campo(MockHttpServletResponse r, String campo, String mensagem) throws Exception {
        assertEquals(400, r.getStatus(), r.getContentAsString());
        assertEquals(mensagem, json(r).get("mensagem").get(campo).asString(), r.getContentAsString());
    }

    @Test
    void dados_TodosLeemSoDonoOuSocioAlteram_ValidacaoPorCampo() throws Exception {
        pro.setBaseComissao(BaseComissaoEnum.PRODUZIDO);
        pro.setRazaoSocial("Antiga Ltda.");
        clinicaRepository.save(pro);
        JsonNode lido = ok(chamar(HttpMethod.GET, DADOS, recepcao, null));
        assertEquals(pro.getCodigo(), lido.get("codigo").asString());
        assertEquals(pro.getNome(), lido.get("nome").asString());
        assertEquals("PF", lido.get("tipoPessoa").asString(), "conta antiga sem CNPJ vale PF");

        String valido = "{\"tipoPessoa\":\"PJ\",\"cpf\":\"529.982.247-25\",\"nome\":\"  Odonto Sul  \",\"cnpj\":\"11222333000181\",\"telefone\":\"1140040019\",\"emailContato\":\"contato@odontosul.com.br\","
                + "\"endereco\":{\"cep\":\"01310-100\",\"logradouro\":\"Avenida Paulista\",\"numero\":\"1000\",\"bairro\":\"Bela Vista\","
                + "\"cidade\":\"São Paulo\",\"estado\":\"SP\"}}";
        MockHttpServletResponse negado = chamar(HttpMethod.PUT, DADOS, recepcao, valido);
        assertEquals(403, negado.getStatus());
        assertEquals("Somente o proprietário ou sócio pode alterar os dados da clínica.", json(negado).get("mensagem").asString());

        campo(chamar(HttpMethod.PUT, DADOS, dono, "{\"nome\":\"X\"}"), "tipoPessoa", "Selecione pessoa física ou pessoa jurídica.");
        campo(chamar(HttpMethod.PUT, DADOS, dono, "{\"tipoPessoa\":\"MEI\",\"nome\":\"X\"}"), "tipoPessoa", "Selecione pessoa física ou pessoa jurídica.");
        campo(chamar(HttpMethod.PUT, DADOS, dono, "{\"tipoPessoa\":\"PJ\",\"nome\":\" \"}"), "nome", "Informe o nome da clínica.");
        campo(chamar(HttpMethod.PUT, DADOS, dono, "{\"tipoPessoa\":\"PF\",\"nome\":\" \"}"), "nome", "Informe o nome do consultório.");
        campo(chamar(HttpMethod.PUT, DADOS, dono, "{\"tipoPessoa\":\"PJ\",\"nome\":\"" + "a".repeat(121) + "\"}"), "nome",
                "O nome da clínica deve ter no máximo 120 caracteres.");
        campo(chamar(HttpMethod.PUT, DADOS, dono, "{\"tipoPessoa\":\"PF\",\"nome\":\"" + "a".repeat(121) + "\"}"), "nome",
                "O nome do consultório deve ter no máximo 120 caracteres.");
        campo(chamar(HttpMethod.PUT, DADOS, dono, "{\"tipoPessoa\":\"PJ\",\"nome\":\"X\",\"razaoSocial\":\"" + "a".repeat(151) + "\"}"), "razaoSocial",
                "A razão social deve ter no máximo 150 caracteres.");
        campo(chamar(HttpMethod.PUT, DADOS, dono, "{\"tipoPessoa\":\"PJ\",\"nome\":\"X\",\"cnpj\":\"11222333000182\"}"), "cnpj",
                "CNPJ inválido. Verifique os números digitados.");
        campo(chamar(HttpMethod.PUT, DADOS, dono, "{\"tipoPessoa\":\"PF\",\"nome\":\"X\",\"cpf\":\"529.982.247-26\"}"), "cpf",
                "CPF inválido. Verifique os números digitados.");
        campo(chamar(HttpMethod.PUT, DADOS, dono, "{\"tipoPessoa\":\"PJ\",\"nome\":\"X\",\"emailContato\":\"sem-arroba\"}"), "emailContato",
                "E-mail de contato inválido.");
        MockHttpServletResponse telefone = chamar(HttpMethod.PUT, DADOS, dono, "{\"tipoPessoa\":\"PJ\",\"nome\":\"X\",\"telefone\":\"123\"}");
        assertEquals(400, telefone.getStatus());
        assertTrue(json(telefone).get("mensagem").get("telefone").asString().startsWith("Telefone inválido."), telefone.getContentAsString());
        MockHttpServletResponse cep = chamar(HttpMethod.PUT, DADOS, dono, valido.replace("01310-100", "123"));
        assertEquals(400, cep.getStatus());
        assertTrue(json(cep).get("mensagem").has("endereco.cep"), cep.getContentAsString());
        assertEquals(pro.getNome(), clinicaRepository.findById(pro.getId()).orElseThrow().getNome(), "com erro, nada muda");

        JsonNode salvo = ok(chamar(HttpMethod.PUT, DADOS, socio, valido));
        assertEquals("Odonto Sul", salvo.get("nome").asString());
        assertEquals("11.222.333/0001-81", salvo.get("cnpj").asString());
        assertEquals("PJ", salvo.get("tipoPessoa").asString());
        assertTrue(salvo.get("cpf").isNull(), "PJ limpa o CPF enviado");
        assertEquals(pro.getCodigo(), salvo.get("codigo").asString());
        assertTrue(salvo.get("razaoSocial").isNull(), "vazio remove");
        assertEquals("Avenida Paulista", salvo.get("endereco").get("logradouro").asString());
        Clinica gravada = clinicaRepository.findById(pro.getId()).orElseThrow();
        assertEquals(BaseComissaoEnum.PRODUZIDO, gravada.getBaseComissao(), "o resto da clínica fica intacto");
        assertEquals(pro.getCodigo(), gravada.getCodigo());
        assertNull(gravada.getCpf());

        // PF: grava CPF, limpa CNPJ e razão social (mesmo enviados); comuns ficam
        JsonNode pf = ok(chamar(HttpMethod.PUT, DADOS, dono, "{\"tipoPessoa\":\"PF\",\"nome\":\"Consultório Dra. Ana\",\"cpf\":\"52998224725\","
                + "\"cnpj\":\"11222333000181\",\"razaoSocial\":\"Ignorada Ltda.\",\"telefone\":\"1140040019\"}"));
        assertEquals("PF", pf.get("tipoPessoa").asString());
        assertEquals("529.982.247-25", pf.get("cpf").asString());
        assertTrue(pf.get("cnpj").isNull());
        assertTrue(pf.get("razaoSocial").isNull());
        assertFalse(pf.get("telefone").isNull());
        gravada = clinicaRepository.findById(pro.getId()).orElseThrow();
        assertNull(gravada.getCnpj());
        assertNull(gravada.getRazaoSocial());
        assertEquals(com.example.demo.enums.TipoPessoaEnum.PF, gravada.getTipoPessoa());

        // Conta antiga com CNPJ e sem tipo: vale PJ
        Clinica antiga = clinica();
        antiga.setCnpj("11.222.333/0001-81");
        antiga.setCpf("529.982.247-25");
        clinicaRepository.save(antiga);
        ativa(antiga, PlanoEnum.PRO, CicloAssinaturaEnum.MENSAL, "sub_" + antiga.getId(), FusoBrasil.hoje().plusDays(10));
        JsonNode lidaAntiga = ok(chamar(HttpMethod.GET, DADOS, usuario(antiga, RoleEnum.PROPRIETARIO), null));
        assertEquals("PJ", lidaAntiga.get("tipoPessoa").asString());
        assertTrue(lidaAntiga.get("cpf").isNull());

        Clinica outra = clinica();
        ativa(outra, PlanoEnum.PRO, CicloAssinaturaEnum.MENSAL, "sub_" + outra.getId(), FusoBrasil.hoje().plusDays(10));
        assertEquals(outra.getNome(), ok(chamar(HttpMethod.GET, DADOS, usuario(outra, RoleEnum.PROPRIETARIO), null)).get("nome").asString());
    }

    @Test
    void senha_ExigeAtualRegrasELimiteDeTentativas() throws Exception {
        String corpo = "{\"senhaAtual\":\"%s\",\"novaSenha\":\"%s\",\"confirmacao\":\"%s\"}";
        campo(chamar(HttpMethod.PUT, SENHA, dono, corpo.formatted("", "novaSenha1", "novaSenha1")), "senhaAtual", "Informe a senha atual.");
        campo(chamar(HttpMethod.PUT, SENHA, dono, corpo.formatted("errada", "novaSenha1", "novaSenha1")), "senhaAtual", "Senha atual incorreta.");
        campo(chamar(HttpMethod.PUT, SENHA, dono, corpo.formatted("senhaAntiga1", "12345", "12345")), "novaSenha",
                "A senha deve ter entre 6 e 72 caracteres.");
        campo(chamar(HttpMethod.PUT, SENHA, dono, corpo.formatted("senhaAntiga1", "senhaAntiga1", "senhaAntiga1")), "novaSenha",
                "A nova senha deve ser diferente da atual.");
        campo(chamar(HttpMethod.PUT, SENHA, dono, corpo.formatted("senhaAntiga1", "novaSenha1", "outra")), "confirmacao",
                "A confirmação não confere com a nova senha.");
        campo(chamar(HttpMethod.PUT, SENHA, dono, corpo.formatted("senhaAntiga1", "é".repeat(37), "é".repeat(37))), "novaSenha",
                com.example.demo.util.LimiteSenha.MENSAGEM);
        assertTrue(encoder.matches("senhaAntiga1", userRepository.findById(dono.getId()).orElseThrow().getPassword()), "com erro, nada muda");

        String sessaoAntiga = tokenService.generateToken(dono, pro.getCodigo(), pro.getNome());
        String semVersao = com.auth0.jwt.JWT.create().withIssuer("auth-api").withSubject(dono.getEmail())
                .withClaim("userId", dono.getId()).withClaim("clinicaId", pro.getId())
                .withExpiresAt(java.time.Instant.now().plusSeconds(600)).sign(com.auth0.jwt.algorithms.Algorithm.HMAC256(segredo));
        assertEquals(200, me(semVersao), "token antigo sem a claim vale versão 0");
        String reset = authTokenService.emitir(dono.getId(), pro.getId(), com.example.demo.enums.TipoTokenAuthEnum.RESET_SENHA,
                java.time.Duration.ofHours(1), "127.0.0.1").token();
        String nomeAntes = userRepository.findById(dono.getId()).orElseThrow().getName();
        MockHttpServletResponse ok = chamar(HttpMethod.PUT, SENHA, dono, corpo.formatted("senhaAntiga1", "novaSenha1", "novaSenha1"));
        assertEquals(200, ok.getStatus(), ok.getContentAsString());
        assertEquals("Senha alterada com sucesso.", json(ok).get("mensagem").asString());
        String novo = json(ok).get("token").asString();
        assertEquals(200, me(novo), "a sessão atual segue com o token novo");
        MockHttpServletResponse encerrada = mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get("/api/usuarios/me")
                .header("Authorization", "Bearer " + sessaoAntiga)).andReturn().getResponse();
        encerrada.setCharacterEncoding("UTF-8");
        assertEquals(401, encerrada.getStatus(), "outras sessões encerradas");
        assertEquals("Sessão encerrada. Entre novamente.", json(encerrada).get("mensagem").asString());
        assertEquals(401, me(semVersao));
        assertEquals(200, mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get("/auth/clinica-disponivel")
                .param("codigo", "qualquer-codigo").header("Authorization", "Bearer " + sessaoAntiga)).andReturn().getResponse().getStatus(),
                "rota pública continua aceitando o pedido com token velho");
        assertEquals(403, mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get("/api/usuarios/me"))
                .andReturn().getResponse().getStatus(), "sem token, o 403 de antes não muda");
        assertEquals(200, chamarSemAtor(socio), "sessão de outro usuário não é afetada");
        User depois = userRepository.findById(dono.getId()).orElseThrow();
        dono = depois;
        assertTrue(encoder.matches("novaSenha1", depois.getPassword()));
        assertEquals(nomeAntes, depois.getName());
        assertThrows(org.springframework.web.server.ResponseStatusException.class,
                () -> authTokenService.validar(reset, com.example.demo.enums.TipoTokenAuthEnum.RESET_SENHA), "link de redefinição pendente invalidado");

        // O acerto zera a contagem: 4 erros, acerto, mais 4 erros e ainda não bloqueia
        for (int i = 0; i < 4; i++) {
            campo(chamar(HttpMethod.PUT, SENHA, dono, corpo.formatted("errada" + i, "x", "x")), "senhaAtual", "Senha atual incorreta.");
        }
        assertEquals(200, chamar(HttpMethod.PUT, SENHA, dono, corpo.formatted("novaSenha1", "novaSenha3", "novaSenha3")).getStatus());
        dono = userRepository.findById(dono.getId()).orElseThrow();
        for (int i = 0; i < 4; i++) {
            campo(chamar(HttpMethod.PUT, SENHA, dono, corpo.formatted("errada" + i, "x", "x")), "senhaAtual", "Senha atual incorreta.");
        }
        assertEquals(200, chamar(HttpMethod.PUT, SENHA, dono, corpo.formatted("novaSenha3", "novaSenha1", "novaSenha1")).getStatus());
        dono = userRepository.findById(dono.getId()).orElseThrow();

        // 5 erros em 15 minutos bloqueiam, até com a senha certa; o limite é por usuário
        for (int i = 0; i < 5; i++) {
            campo(chamar(HttpMethod.PUT, SENHA, socio, corpo.formatted("errada" + i, "novaSenha1", "novaSenha1")), "senhaAtual", "Senha atual incorreta.");
        }
        MockHttpServletResponse bloqueado = chamar(HttpMethod.PUT, SENHA, socio, corpo.formatted("senhaAntiga1", "novaSenha1", "novaSenha1"));
        assertEquals(429, bloqueado.getStatus());
        assertEquals("Muitas tentativas. Aguarde alguns minutos e tente novamente.", json(bloqueado).get("mensagem").asString());
        assertTrue(encoder.matches("senhaAntiga1", userRepository.findById(socio.getId()).orElseThrow().getPassword()));
        assertEquals(200, chamar(HttpMethod.PUT, SENHA, dono, corpo.formatted("novaSenha1", "novaSenha2", "novaSenha2")).getStatus());
    }
}
