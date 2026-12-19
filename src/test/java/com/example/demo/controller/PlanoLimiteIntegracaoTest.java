package com.example.demo.controller;

import com.example.demo.enums.CicloAssinaturaEnum;
import com.example.demo.enums.PlanoEnum;
import com.example.demo.enums.RoleEnum;
import com.example.demo.enums.SexoEnum;
import com.example.demo.enums.StatusAssinaturaEnum;
import com.example.demo.model.Clinica;
import com.example.demo.model.Dentista;
import com.example.demo.model.User;
import com.example.demo.repository.DentistaRepository;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIf;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.HttpMethod;
import org.springframework.mock.web.MockHttpServletResponse;

import java.util.List;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

/** Etapa 2 (seção 8): capacidade e módulos por plano; teste grátis e cortesia sem trava. Banco temporário próprio. */
@SpringBootTest(properties = {"spring.mongodb.uri=mongodb://localhost:27017/tmp_teste_plano_limite",
        "asaas.webhook-token=" + AssinaturaTestBase.TOKEN_WEBHOOK})
@AutoConfigureMockMvc
@EnabledIf("com.example.demo.controller.AssinaturaTestBase#mongoLocalDisponivel")
class PlanoLimiteIntegracaoTest extends AssinaturaTestBase {

    private static final String ESTOQUE = "O controle de estoque faz parte do plano Pro. Mude de plano para usar este recurso.";
    private static final String GOOGLE = "A integração com o Google Agenda faz parte do plano Pro. Mude de plano para usar este recurso.";

    private static final String RELATORIOS = "Os relatórios avançados fazem parte do plano Pro. Mude de plano para usar este recurso.";

    @Autowired DentistaRepository dentistaRepository;

    private void foraDoPlano(MockHttpServletResponse r, String mensagem) throws Exception {
        erro(r, 403, mensagem);
        assertEquals("FORA_DO_PLANO", json(r).get("codigo").asString(), r.getContentAsString());
    }

    @Test
    void demaisErrosNaoTrazemCodigo() throws Exception {
        Clinica c = clinica();
        ativa(c, PlanoEnum.PRO, CicloAssinaturaEnum.MENSAL, "sub_" + c.getId(), HOJE.plusDays(10));
        User dono = usuario(c, RoleEnum.PROPRIETARIO);
        dentistasAtivos(c, 2);
        MockHttpServletResponse rebaixar = chamar(HttpMethod.POST, "/api/assinatura/assinar", dono,
                pedido(PlanoEnum.START, CicloAssinaturaEnum.MENSAL));
        assertEquals(400, rebaixar.getStatus());
        assertFalse(json(rebaixar).has("codigo"), rebaixar.getContentAsString());

        User semEstoque = userRepository.save(User.builder().name("R").email(UUID.randomUUID() + "@teste.com").password("x")
                .clinicaId(c.getId()).role(RoleEnum.RECEPCIONISTA).permissoes(java.util.EnumSet.of(com.example.demo.enums.PermissaoEnum.DASHBOARD))
                .ativo(true).build());
        MockHttpServletResponse semPermissao = get("/api/estoque", semEstoque);
        erro(semPermissao, 403, "Sem permissão para acessar este recurso.");
        assertFalse(json(semPermissao).has("codigo"));

        Clinica vencida = clinica();
        assinatura(vencida, b -> b.status(StatusAssinaturaEnum.TRIAL).trialFim(HOJE.minusDays(1)));
        MockHttpServletResponse bloqueada = get("/api/pacientes", usuario(vencida, RoleEnum.PROPRIETARIO));
        assertEquals(402, bloqueada.getStatus());
        assertFalse(json(bloqueada).has("codigo"));
    }

    private MockHttpServletResponse novoDentista(User dono) throws Exception {
        String cro = "CRO-SP " + ThreadLocalRandom.current().nextInt(10000, 99999);
        return chamar(HttpMethod.POST, "/api/dentistas", dono,
                "{\"nomeCompleto\":\"Dentista\",\"cro\":\"" + cro + "\",\"sexo\":\"FEMININO\"}");
    }

    private MockHttpServletResponse novoUsuario(User dono) throws Exception {
        return chamar(HttpMethod.POST, "/api/usuarios", dono,
                "{\"name\":\"Novo\",\"email\":\"" + UUID.randomUUID() + "@teste.com\",\"role\":\"RECEPCIONISTA\"}");
    }

    private Dentista dentistaInativo(Clinica c) {
        Dentista d = new Dentista();
        d.setClinicaId(c.getId());
        d.setNomeCompleto("Inativo");
        d.setCro("CRO-RJ " + ThreadLocalRandom.current().nextInt(10000, 99999));
        d.setSexo(SexoEnum.MASCULINO);
        d.setAtivo(false);
        return dentistaRepository.save(d);
    }

    private void dentistasAtivos(Clinica c, int quantos) {
        for (int i = 0; i < quantos; i++) {
            Dentista d = dentistaInativo(c);
            d.setAtivo(true);
            dentistaRepository.save(d);
        }
    }

    private User inativo(Clinica c) {
        User u = usuario(c, RoleEnum.RECEPCIONISTA);
        u.setAtivo(false);
        return userRepository.save(u);
    }

    private void criados(int quantos, ThrowingSupplier criar) throws Exception {
        for (int i = 0; i < quantos; i++) {
            MockHttpServletResponse r = criar.get();
            assertEquals(201, r.getStatus(), "cadastro " + (i + 1) + ": " + r.getContentAsString());
        }
    }

    private interface ThrowingSupplier {
        MockHttpServletResponse get() throws Exception;
    }

    @Test
    void start_UmDentistaEDoisUsuarios() throws Exception {
        Clinica c = clinica();
        ativa(c, PlanoEnum.START, CicloAssinaturaEnum.MENSAL, "sub_" + c.getId(), HOJE.plusDays(10));
        User dono = usuario(c, RoleEnum.PROPRIETARIO);
        String limiteDentistas = "O plano Start permite até 1 dentista ativo. Para cadastrar mais, mude para o plano Pro.";
        String limiteUsuarios = "O plano Start permite até 2 usuários ativos. Para cadastrar mais, mude para o plano Pro.";

        criados(1, () -> novoDentista(dono));
        foraDoPlano(novoDentista(dono), limiteDentistas);
        Dentista parado = dentistaInativo(c);
        foraDoPlano(chamar(HttpMethod.PATCH, "/api/dentistas/" + parado.getId() + "/reativar", dono, null), limiteDentistas);
        assertFalse(dentistaRepository.findById(parado.getId()).orElseThrow().getAtivo());
        assertEquals(1, dentistaRepository.countByClinicaIdAndAtivoTrue(c.getId()));

        criados(1, () -> novoUsuario(dono));
        foraDoPlano(novoUsuario(dono), limiteUsuarios);
        User saiu = inativo(c);
        foraDoPlano(chamar(HttpMethod.PATCH, "/api/usuarios/" + saiu.getId() + "/reativar", dono, null), limiteUsuarios);
        assertFalse(userRepository.findById(saiu.getId()).orElseThrow().getAtivo());
        assertEquals(2, userRepository.countByClinicaIdAndAtivoTrue(c.getId()));

        // Reativar quem já está ativo não ocupa vaga nova
        User ativo = userRepository.findByClinicaId(c.getId()).stream()
                .filter(u -> u.getRole() == RoleEnum.RECEPCIONISTA && Boolean.TRUE.equals(u.getAtivo())).findFirst().orElseThrow();
        assertEquals(200, chamar(HttpMethod.PATCH, "/api/usuarios/" + ativo.getId() + "/reativar", dono, null).getStatus());

        // Com a vaga liberada, volta a cadastrar
        dentistaRepository.findByClinicaIdAndAtivoTrue(c.getId()).forEach(d -> {
            d.setAtivo(false);
            dentistaRepository.save(d);
        });
        assertEquals(200, chamar(HttpMethod.PATCH, "/api/dentistas/" + parado.getId() + "/reativar", dono, null).getStatus());
    }

    @Test
    void start_SemEstoqueNemGoogleAgenda() throws Exception {
        Clinica c = clinica();
        ativa(c, PlanoEnum.START, CicloAssinaturaEnum.ANUAL, "sub_" + c.getId(), HOJE.plusDays(100));
        User dono = usuario(c, RoleEnum.PROPRIETARIO);

        foraDoPlano(get("/api/estoque", dono), ESTOQUE);
        foraDoPlano(get("/api/estoque/abaixo-minimo", dono), ESTOQUE);
        foraDoPlano(chamar(HttpMethod.POST, "/api/estoque", dono, "{\"nomeMaterial\":\"Luva\"}"), ESTOQUE);
        foraDoPlano(get("/api/google-calendar/auth-url", dono), GOOGLE);
        foraDoPlano(chamar(HttpMethod.POST, "/api/google-calendar/sincronizar", dono, null), GOOGLE);

        // A tela de Configurações precisa ver a conexão para oferecer o Desconectar
        assertEquals(200, get("/api/google-calendar/status", dono).getStatus());
        assertEquals(200, get("/api/google-calendar/conexoes", dono).getStatus());
        MockHttpServletResponse desconectar = chamar(HttpMethod.POST, "/api/google-calendar/desconectar", dono, null);
        assertFalse(desconectar.getContentAsString().contains(GOOGLE), "desconectar continua liberado");
        assertEquals(200, get("/api/pacientes", dono).getStatus());
        assertEquals(200, get("/api/agendamentos", dono).getStatus());
    }

    /**
     * No Start, /api/relatorios inteiro é do Pro, menos faturamento e inadimplência (modo resumido): rota nova nasce
     * travada. O gráfico e as contas que alimentam o fluxo de 6 meses seguem em todos.
     */
    @Test
    void relatoriosAvancados_SoNoProENoMaster() throws Exception {
        List<String> avancados = List.of("/api/relatorios/dre", "/api/relatorios/fluxo-caixa", "/api/relatorios/produtividade/dentistas",
                "/api/relatorios/produtividade", "/api/relatorios", "/api/relatorios/rota-que-ainda-nao-existe",
                "/api/relatorios/faturamento/detalhe", "/api/relatorios/inadimplencia/titulos");
        List<String> deTodos = List.of("/api/contas-receber", "/api/contas-pagar",
                "/api/dashboard/produtividade?metrica=FATURAMENTO&periodo=MES");
        Clinica start = clinica();
        ativa(start, PlanoEnum.START, CicloAssinaturaEnum.MENSAL, "sub_" + start.getId(), HOJE.plusDays(10));
        User donoStart = usuario(start, RoleEnum.PROPRIETARIO);
        for (String rota : avancados) {
            foraDoPlano(get(rota, donoStart), RELATORIOS);
            foraDoPlano(get(rota + "?de=2026-11-01&ate=2026-11-30", donoStart), RELATORIOS);
        }
        for (String rota : List.of("/api/relatorios/faturamento", "/api/relatorios/inadimplencia")) {
            assertEquals(200, get(rota, donoStart).getStatus(), rota + " abre no Start");
        }
        for (String rota : deTodos) {
            assertEquals(200, get(rota, donoStart).getStatus(), rota);
        }

        Clinica pro = clinica();
        ativa(pro, PlanoEnum.PRO, CicloAssinaturaEnum.MENSAL, "sub_" + pro.getId(), HOJE.plusDays(10));
        Clinica master = clinica();
        ativa(master, PlanoEnum.MASTER, CicloAssinaturaEnum.MENSAL, "sub_" + master.getId(), HOJE.plusDays(10));
        Clinica trial = clinica();
        assinatura(trial, b -> b.status(StatusAssinaturaEnum.TRIAL).trialInicio(HOJE).trialFim(HOJE.plusDays(7)));
        Clinica cortesia = clinica();
        assinatura(cortesia, b -> b.status(StatusAssinaturaEnum.CORTESIA).plano(PlanoEnum.START));
        for (Clinica c : List.of(pro, master, trial, cortesia)) {
            User dono = usuario(c, RoleEnum.PROPRIETARIO);
            for (String rota : avancados) {
                assertFalse(get(rota, dono).getContentAsString().contains("FORA_DO_PLANO"), rota);
            }
        }
    }

    @Test
    void pro_TresDentistasCincoUsuariosEstoqueEGoogle() throws Exception {
        Clinica c = clinica();
        ativa(c, PlanoEnum.PRO, CicloAssinaturaEnum.MENSAL, "sub_" + c.getId(), HOJE.plusDays(10));
        User dono = usuario(c, RoleEnum.PROPRIETARIO);

        criados(3, () -> novoDentista(dono));
        foraDoPlano(novoDentista(dono), "O plano Pro permite até 3 dentistas ativos. Para cadastrar mais, mude para o plano Master.");
        criados(4, () -> novoUsuario(dono));
        foraDoPlano(novoUsuario(dono), "O plano Pro permite até 5 usuários ativos. Para cadastrar mais, mude para o plano Master.");
        assertEquals(200, get("/api/estoque", dono).getStatus());
        assertEquals(200, get("/api/google-calendar/status", dono).getStatus());
    }

    @Test
    void master_SemLimite() throws Exception {
        Clinica c = clinica();
        ativa(c, PlanoEnum.MASTER, CicloAssinaturaEnum.ANUAL, "sub_" + c.getId(), HOJE.plusDays(300));
        User dono = usuario(c, RoleEnum.PROPRIETARIO);
        dentistasAtivos(c, 10);
        criados(2, () -> novoDentista(dono));
        criados(6, () -> novoUsuario(dono));
        assertEquals(200, get("/api/estoque", dono).getStatus());
    }

    @Test
    void testeGratisCortesiaELegado_SemTrava() throws Exception {
        Clinica trial = clinica();
        assinatura(trial, b -> b.status(StatusAssinaturaEnum.TRIAL).trialInicio(HOJE).trialFim(HOJE.plusDays(7)));
        Clinica cortesia = clinica();
        assinatura(cortesia, b -> b.status(StatusAssinaturaEnum.CORTESIA));
        Clinica legada = clinica();
        for (Clinica c : List.of(trial, cortesia, legada)) {
            User dono = usuario(c, RoleEnum.PROPRIETARIO);
            dentistasAtivos(c, 4);
            criados(1, () -> novoDentista(dono));
            criados(6, () -> novoUsuario(dono));
            assertEquals(200, get("/api/estoque", dono).getStatus());
            assertEquals(200, get("/api/google-calendar/status", dono).getStatus());
        }
    }

    @Test
    void carenciaECancelamentoAgendado_ContinuamComAsTravasDoPlano() throws Exception {
        Clinica atrasada = clinica();
        assinatura(atrasada, b -> b.status(StatusAssinaturaEnum.INADIMPLENTE).plano(PlanoEnum.START).ciclo(CicloAssinaturaEnum.MENSAL)
                .asaasSubscriptionId("sub_" + atrasada.getId()).atrasadoDesde(HOJE.minusDays(1)).acessoPagoAte(HOJE.minusDays(1)));
        Clinica saindo = clinica();
        assinatura(saindo, b -> b.status(StatusAssinaturaEnum.CANCELAMENTO_AGENDADO).plano(PlanoEnum.START)
                .ciclo(CicloAssinaturaEnum.MENSAL).asaasSubscriptionId("sub_" + saindo.getId()).acessoPagoAte(HOJE.plusDays(5)));
        for (Clinica c : List.of(atrasada, saindo)) {
            User dono = usuario(c, RoleEnum.PROPRIETARIO);
            criados(1, () -> novoDentista(dono));
            foraDoPlano(novoDentista(dono), "O plano Start permite até 1 dentista ativo. Para cadastrar mais, mude para o plano Pro.");
            foraDoPlano(get("/api/estoque", dono), ESTOQUE);
        }
    }

    @Test
    void mudarParaPlanoMenor_ExigeCadastrosDentroDoLimite() throws Exception {
        Clinica c = clinica();
        ativa(c, PlanoEnum.PRO, CicloAssinaturaEnum.MENSAL, "sub_" + c.getId(), HOJE.plusDays(10));
        User dono = usuario(c, RoleEnum.PROPRIETARIO);
        dentistasAtivos(c, 2);

        erro(chamar(HttpMethod.POST, "/api/assinatura/assinar", dono, pedido(PlanoEnum.START, CicloAssinaturaEnum.MENSAL)), 400,
                "O plano Start permite até 1 dentista ativo e 2 usuários ativos. Inative os cadastros excedentes antes de mudar de plano.");
        verify(asaas, never()).criarAssinatura(any());

        dentistaRepository.findByClinicaIdAndAtivoTrue(c.getId()).stream().skip(1).forEach(d -> {
            d.setAtivo(false);
            dentistaRepository.save(d);
        });
        usuario(c, RoleEnum.RECEPCIONISTA);
        usuario(c, RoleEnum.DENTISTA);
        erro(chamar(HttpMethod.POST, "/api/assinatura/assinar", dono, pedido(PlanoEnum.START, CicloAssinaturaEnum.ANUAL)), 400,
                "O plano Start permite até 1 dentista ativo e 2 usuários ativos. Inative os cadastros excedentes antes de mudar de plano.");

        Clinica grande = clinica();
        ativa(grande, PlanoEnum.MASTER, CicloAssinaturaEnum.MENSAL, "sub_" + grande.getId(), HOJE.plusDays(10));
        User donoGrande = usuario(grande, RoleEnum.PROPRIETARIO);
        dentistasAtivos(grande, 4);
        erro(chamar(HttpMethod.POST, "/api/assinatura/assinar", donoGrande, pedido(PlanoEnum.PRO, CicloAssinaturaEnum.MENSAL)), 400,
                "O plano Pro permite até 3 dentistas ativos e 5 usuários ativos. Inative os cadastros excedentes antes de mudar de plano.");

        userRepository.findByClinicaId(c.getId()).stream().filter(u -> u.getRole() != RoleEnum.PROPRIETARIO).limit(1).forEach(u -> {
            u.setAtivo(false);
            userRepository.save(u);
        });
        assertEquals(201, chamar(HttpMethod.POST, "/api/assinatura/assinar", dono, pedido(PlanoEnum.START, CicloAssinaturaEnum.MENSAL)).getStatus());
    }
}
