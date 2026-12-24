package com.example.demo.controller;

import com.example.demo.asaas.AsaasApiException;
import com.example.demo.asaas.AsaasClient;
import com.example.demo.config.AssinaturaInicializacao;
import com.example.demo.enums.CicloAssinaturaEnum;
import com.example.demo.enums.PlanoEnum;
import com.example.demo.enums.RoleEnum;
import com.example.demo.enums.StatusAssinaturaEnum;
import com.example.demo.model.AsaasCobranca;
import com.example.demo.model.Assinatura;
import com.example.demo.model.Clinica;
import com.example.demo.model.User;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIf;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.HttpMethod;
import org.springframework.mock.web.MockHttpServletResponse;
import tools.jackson.databind.JsonNode;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

/**
 * Checklist da seção 10 (itens 1 a 4 e 7): teste grátis, autorização, preço e documento, chamadas ao Asaas (simulado),
 * cancelamento e clínicas anteriores à cobrança. Banco temporário próprio; ignorado sem Mongo local.
 */
@SpringBootTest(properties = {"spring.mongodb.uri=mongodb://localhost:27017/tmp_teste_assinatura_fluxo",
        "asaas.webhook-token=" + AssinaturaTestBase.TOKEN_WEBHOOK})
@AutoConfigureMockMvc
@EnabledIf("com.example.demo.controller.AssinaturaTestBase#mongoLocalDisponivel")
@org.junit.jupiter.api.extension.ExtendWith(org.springframework.boot.test.system.OutputCaptureExtension.class)
class AssinaturaFluxoIntegracaoTest extends AssinaturaTestBase {

    private static final String SO_GESTOR = "Somente o proprietário ou sócio pode gerenciar a assinatura.";
    private static final String TRIAL_EXPIRADO = "Seu período de teste terminou. Escolha um plano para continuar usando o Bokka.";
    private static final String CANCELADA = "A assinatura deste consultório está cancelada. Assine um plano para reativar o acesso.";
    private static final String INDISPONIVEL = "O serviço de pagamento está indisponível no momento. Tente novamente em alguns minutos.";

    @Autowired AssinaturaInicializacao inicializacao;
    @Autowired com.example.demo.asaas.AsaasProperties asaasProperties;

    @Test
    void semConfiguracaoUsaOSandboxEFicaDesligado() {
        assertEquals("https://api-sandbox.asaas.com/v3", asaasProperties.baseUrl());
        assertFalse(asaasProperties.habilitado());
        assertEquals("Bokka/1.0", asaasProperties.userAgent());
    }

    private Assinatura trial(Clinica c) {
        return assinatura(c, b -> b.status(StatusAssinaturaEnum.TRIAL).trialInicio(HOJE).trialFim(HOJE.plusDays(7)));
    }

    private List<AsaasClient.NovaAssinatura> assinaturasCriadas(Clinica c) {
        ArgumentCaptor<AsaasClient.NovaAssinatura> captor = ArgumentCaptor.forClass(AsaasClient.NovaAssinatura.class);
        verify(asaas, atLeast(0)).criarAssinatura(captor.capture());
        return captor.getAllValues().stream().filter(n -> n.externalReference().startsWith("clinica:" + c.getId() + ":")).toList();
    }

    // ───────────── 1. cadastro e teste grátis ─────────────

    @Test
    void cadastroCriaTesteGratisDe7DiasEBloqueiaSoDepoisDoFim() throws Exception {
        String codigo = "nova-" + UUID.randomUUID().toString().substring(0, 6);
        MockHttpServletResponse r = chamar(HttpMethod.POST, "/auth/register-clinica", null, JSON.writeValueAsString(Map.of(
                "clinicaCodigo", codigo, "clinicaNome", "Nova", "adminNome", "Dona",
                "adminEmail", UUID.randomUUID() + "@teste.com", "adminPassword", "senha123")));
        assertEquals(201, r.getStatus(), r.getContentAsString());

        Clinica clinica = clinicaRepository.findByCodigo(codigo).orElseThrow();
        Assinatura a = de(clinica);
        assertEquals(StatusAssinaturaEnum.TRIAL, a.getStatus());
        assertEquals(HOJE, a.getTrialInicio());
        assertEquals(HOJE.plusDays(7), a.getTrialFim());
        assertNull(a.getPlano());
        verifyNoInteractions(asaas);

        User dona = userRepository.findByClinicaId(clinica.getId()).get(0);
        assertEquals(7, json(get("/api/assinatura", dona)).get("diasRestantesTrial").asInt());
        for (int dia = 0; dia <= 7; dia++) {
            hoje(HOJE.plusDays(dia));
            assertEquals(200, get("/api/pacientes", dona).getStatus(), "dia " + dia);
        }

        hoje(HOJE.plusDays(8));
        erro(get("/api/pacientes", dona), 402, TRIAL_EXPIRADO);
        erro(chamar(HttpMethod.POST, "/api/pacientes", dona, "{}"), 402, TRIAL_EXPIRADO);
        erro(get("/api/dentistas", dona), 402, TRIAL_EXPIRADO);

        assertEquals(200, get("/api/usuarios/me", dona).getStatus());
        assertNotEquals(402, chamar(HttpMethod.PATCH, "/api/usuarios/me/preferences", dona, "{\"theme\":\"dark\"}").getStatus());
        assertEquals(200, chamar(HttpMethod.PUT, "/auth/profile", dona,
                "{\"name\":\"Dona\",\"email\":\"" + dona.getEmail() + "\"}").getStatus());
        JsonNode resumo = json(get("/api/assinatura", dona));
        assertEquals("TRIAL_EXPIRADO", resumo.get("status").asString());
        assertTrue(resumo.get("bloqueada").asBoolean());
        assertEquals(200, get("/api/assinatura/planos", dona).getStatus());
        assertEquals(201, chamar(HttpMethod.POST, "/api/assinatura/assinar", dona, pedido(PlanoEnum.START, CicloAssinaturaEnum.MENSAL)).getStatus());
    }

    @Test
    void semLoginNaoHa402_ContinuaSendo401Ou403DoSpring() throws Exception {
        Clinica c = clinica();
        assinatura(c, b -> b.status(StatusAssinaturaEnum.TRIAL).trialFim(HOJE.minusDays(1)));
        int status = get("/api/pacientes", null).getStatus();
        assertTrue(status == 401 || status == 403, "status " + status);
    }

    // ───────────── 2. autorização ─────────────

    @ParameterizedTest
    @EnumSource(value = RoleEnum.class, mode = EnumSource.Mode.EXCLUDE, names = {"PROPRIETARIO", "SOCIO"})
    void quemNaoEhDonoNemSocioSoLeOResumo(RoleEnum cargo) throws Exception {
        Clinica c = clinica();
        assinatura(c, b -> b.status(StatusAssinaturaEnum.ATIVA).plano(PlanoEnum.PRO).ciclo(CicloAssinaturaEnum.MENSAL)
                .asaasSubscriptionId("sub_" + c.getId()).acessoPagoAte(HOJE.plusDays(20))
                .ultimaInvoiceUrl("https://sandbox.asaas.com/i/secreta"));
        User u = usuario(c, cargo);

        erro(chamar(HttpMethod.POST, "/api/assinatura/assinar", u, pedido(PlanoEnum.MASTER, CicloAssinaturaEnum.ANUAL)), 403, SO_GESTOR);
        erro(chamar(HttpMethod.POST, "/api/assinatura/cancelar", u, null), 403, SO_GESTOR);
        erro(get("/api/assinatura/faturas", u), 403, SO_GESTOR);
        verify(asaas, never()).removerAssinatura(anyString());
        assertTrue(assinaturasCriadas(c).isEmpty());
        assertEquals(StatusAssinaturaEnum.ATIVA, de(c).getStatus());

        MockHttpServletResponse r = get("/api/assinatura", u);
        assertEquals(200, r.getStatus());
        JsonNode resumo = json(r);
        assertFalse(resumo.get("podeGerenciar").asBoolean());
        assertTrue(resumo.get("ultimaInvoiceUrl").isNull());
        assertEquals("ATIVA", resumo.get("status").asString());
        assertEquals("PRO", resumo.get("plano").asString());
        assertFalse(r.getContentAsString().contains("secreta"));
    }

    @ParameterizedTest
    @EnumSource(value = RoleEnum.class, names = {"PROPRIETARIO", "SOCIO"})
    void donoESocioGerenciam(RoleEnum cargo) throws Exception {
        Clinica c = clinica();
        assinatura(c, b -> b.status(StatusAssinaturaEnum.ATIVA).plano(PlanoEnum.PRO).ciclo(CicloAssinaturaEnum.MENSAL)
                .asaasSubscriptionId("sub_" + c.getId()).acessoPagoAte(HOJE.plusDays(20))
                .ultimaInvoiceUrl("https://sandbox.asaas.com/i/da-clinica"));
        User u = usuario(c, cargo);
        JsonNode resumo = json(get("/api/assinatura", u));
        assertTrue(resumo.get("podeGerenciar").asBoolean());
        assertEquals("https://sandbox.asaas.com/i/da-clinica", resumo.get("ultimaInvoiceUrl").asString());
        assertEquals(200, get("/api/assinatura/faturas", u).getStatus());
        assertEquals(201, chamar(HttpMethod.POST, "/api/assinatura/assinar", u, pedido(PlanoEnum.MASTER, CicloAssinaturaEnum.ANUAL)).getStatus());
        assertEquals(200, chamar(HttpMethod.POST, "/api/assinatura/cancelar", u, null).getStatus());
    }

    // ───────────── 3. preço, documento e isolamento ─────────────

    @Test
    void precoSaiDoPlanoNuncaDoPedido() throws Exception {
        Clinica c = clinica();
        trial(c);
        User dono = usuario(c, RoleEnum.PROPRIETARIO);
        String comPrecoForjado = pedido(PlanoEnum.PRO, CicloAssinaturaEnum.ANUAL)
                .replace("}", ",\"valor\":1,\"value\":1,\"preco\":0.01}");

        MockHttpServletResponse r = chamar(HttpMethod.POST, "/api/assinatura/assinar", dono, comPrecoForjado);
        assertEquals(201, r.getStatus(), r.getContentAsString());
        assertEquals(0, new BigDecimal("1198.80").compareTo(json(r).get("valor").decimalValue()));

        AsaasClient.NovaAssinatura nova = assinaturasCriadas(c).get(0);
        assertEquals(0, new BigDecimal("1198.80").compareTo(nova.valor()));
        assertEquals("YEARLY", nova.ciclo());
        assertEquals(HOJE, nova.vencimento());
        assertEquals("Bokka — Plano Pro (Anual)", nova.descricao());
        assertEquals("clinica:" + c.getId() + ":PRO:ANUAL", nova.externalReference());

        ArgumentCaptor<AsaasClient.Cliente> cliente = ArgumentCaptor.forClass(AsaasClient.Cliente.class);
        verify(asaas, atLeastOnce()).criarCliente(cliente.capture());
        AsaasClient.Cliente enviado = cliente.getAllValues().stream()
                .filter(x -> x.externalReference().equals(c.getId())).findFirst().orElseThrow();
        assertEquals("52998224725", enviado.cpfCnpj());
        assertEquals("financeiro@sorriso.com.br", enviado.email());
        assertEquals("11987654321", enviado.telefone());
        assertEquals("Clínica Sorriso Ltda", enviado.nome());
        assertEquals(nova.customer(), de(c).getAsaasCustomerId());
    }

    @Test
    void contratacaoCompletaOsDadosDaClinicaSoOndeEstaoVazios() throws Exception {
        Clinica vazia = clinica();
        trial(vazia);
        assertEquals(201, chamar(HttpMethod.POST, "/api/assinatura/assinar", usuario(vazia, RoleEnum.PROPRIETARIO),
                pedido(PlanoEnum.PRO, CicloAssinaturaEnum.MENSAL)).getStatus());
        Clinica pf = clinicaRepository.findById(vazia.getId()).orElseThrow();
        assertEquals("529.982.247-25", pf.getCpf());
        assertNull(pf.getCnpj());
        assertEquals(com.example.demo.enums.TipoPessoaEnum.PF, pf.getTipoPessoa());
        assertEquals("(11) 98765-4321", pf.getTelefone());
        assertEquals("financeiro@sorriso.com.br", pf.getEmailContato());

        Clinica cnpj = clinica();
        assertEquals(201, chamar(HttpMethod.POST, "/api/assinatura/assinar", usuario(cnpj, RoleEnum.PROPRIETARIO),
                pedido(PlanoEnum.PRO, CicloAssinaturaEnum.MENSAL).replace("529.982.247-25", "11222333000181")).getStatus());
        Clinica pj = clinicaRepository.findById(cnpj.getId()).orElseThrow();
        assertEquals("11.222.333/0001-81", pj.getCnpj());
        assertNull(pj.getCpf());
        assertEquals(com.example.demo.enums.TipoPessoaEnum.PJ, pj.getTipoPessoa());

        // Já preenchida: nada é sobrescrito, nem o tipo
        Clinica cheia = clinica();
        cheia.setCnpj("11.444.777/0001-61");
        cheia.setTipoPessoa(com.example.demo.enums.TipoPessoaEnum.PJ);
        cheia.setTelefone("(21) 3333-4444");
        cheia.setEmailContato("contato@cheia.com.br");
        clinicaRepository.save(cheia);
        assertEquals(201, chamar(HttpMethod.POST, "/api/assinatura/assinar", usuario(cheia, RoleEnum.PROPRIETARIO),
                pedido(PlanoEnum.PRO, CicloAssinaturaEnum.MENSAL)).getStatus());
        Clinica mantida = clinicaRepository.findById(cheia.getId()).orElseThrow();
        assertEquals("11.444.777/0001-61", mantida.getCnpj());
        assertNull(mantida.getCpf());
        assertEquals(com.example.demo.enums.TipoPessoaEnum.PJ, mantida.getTipoPessoa());
        assertEquals("(21) 3333-4444", mantida.getTelefone());
        assertEquals("contato@cheia.com.br", mantida.getEmailContato());

        // Com CPF já gravado, o CNPJ do pedido também não entra
        Clinica comCpf = clinica();
        comCpf.setCpf("529.982.247-25");
        clinicaRepository.save(comCpf);
        assertEquals(201, chamar(HttpMethod.POST, "/api/assinatura/assinar", usuario(comCpf, RoleEnum.PROPRIETARIO),
                pedido(PlanoEnum.PRO, CicloAssinaturaEnum.MENSAL).replace("529.982.247-25", "11222333000181")).getStatus());
        assertNull(clinicaRepository.findById(comCpf.getId()).orElseThrow().getCnpj());
    }

    @Test
    void cpfCnpjOuTelefoneInvalido_400SemChamarOAsaas() throws Exception {
        Clinica c = clinica();
        trial(c);
        User dono = usuario(c, RoleEnum.PROPRIETARIO);
        String base = pedido(PlanoEnum.PRO, CicloAssinaturaEnum.MENSAL);
        for (String documento : List.of("111.111.111-11", "529.982.247-26", "12.345.678/0001-00", "123", "abc")) {
            MockHttpServletResponse r = chamar(HttpMethod.POST, "/api/assinatura/assinar", dono,
                    base.replace("529.982.247-25", documento));
            assertEquals(400, r.getStatus(), documento);
            assertEquals("CPF ou CNPJ inválido. Verifique os números digitados.", json(r).get("mensagem").get("cpfCnpj").asString());
        }
        MockHttpServletResponse r = chamar(HttpMethod.POST, "/api/assinatura/assinar", dono, base.replace("(11) 98765-4321", "123"));
        assertEquals("Telefone inválido. Informe o DDD e o número.", json(r).get("mensagem").get("telefone").asString());
        r = chamar(HttpMethod.POST, "/api/assinatura/assinar", dono, base.replace("\"plano\":\"PRO\"", "\"plano\":\"PREMIUM\""));
        assertEquals(400, r.getStatus());
        assertTrue(assinaturasCriadas(c).isEmpty());
        assertNull(de(c).getAsaasCustomerId());

        r = chamar(HttpMethod.POST, "/api/assinatura/assinar", dono, base.replace("529.982.247-25", "11.222.333/0001-81"));
        assertEquals(201, r.getStatus(), r.getContentAsString());
        assertEquals("11222333000181", de(c).getDadosFaturamento().getCpfCnpj());
    }

    @Test
    void faturasSoDaPropriaClinicaDaMaisNovaParaAMaisAntiga() throws Exception {
        Clinica a = clinica();
        Clinica b = clinica();
        for (int i = 0; i < 3; i++) {
            cobrancaRepository.save(AsaasCobranca.builder().clinicaId(a.getId()).asaasPaymentId("pay_a" + i + a.getId())
                    .status("RECEIVED").dueDate(HOJE.minusMonths(i)).valor(new BigDecimal("69.90")).build());
        }
        cobrancaRepository.save(AsaasCobranca.builder().clinicaId(b.getId()).asaasPaymentId("pay_b" + b.getId())
                .status("PENDING").dueDate(HOJE.plusDays(1)).build());

        JsonNode pagina = json(get("/api/assinatura/faturas", usuario(a, RoleEnum.PROPRIETARIO)));
        assertEquals(3, pagina.get("content").size());
        assertEquals("pay_a0" + a.getId(), pagina.get("content").get(0).get("id").asString());
        assertEquals("pay_a2" + a.getId(), pagina.get("content").get(2).get("id").asString());
        assertFalse(pagina.toString().contains(b.getId()));
    }

    // ───────────── 4. chamadas ao Asaas ─────────────

    @Test
    void clienteCriadoUmaVezEReaproveitadoNaTroca() throws Exception {
        Clinica c = clinica();
        trial(c);
        User dono = usuario(c, RoleEnum.PROPRIETARIO);

        JsonNode primeiro = json(chamar(HttpMethod.POST, "/api/assinatura/assinar", dono, pedido(PlanoEnum.START, CicloAssinaturaEnum.MENSAL)));
        Assinatura depois = de(c);
        assertEquals(StatusAssinaturaEnum.TRIAL, depois.getStatus(), "só vira ATIVA com o pagamento confirmado");
        assertEquals(PlanoEnum.START, depois.getAssinaturaPendenteTroca().getPlano());
        assertEquals(primeiro.get("subscriptionId").asString(), depois.getAssinaturaPendenteTroca().getAsaasSubscriptionId());
        assertEquals(primeiro.get("invoiceUrl").asString(), depois.getAssinaturaPendenteTroca().getInvoiceUrl());
        AsaasCobranca cobranca = cobrancaRepository.findByAsaasPaymentId(primeiro.get("paymentId").asString()).orElseThrow();
        assertEquals(c.getId(), cobranca.getClinicaId());
        assertEquals("PENDING", cobranca.getStatus());

        MockHttpServletResponse r = chamar(HttpMethod.POST, "/api/assinatura/assinar", dono, pedido(PlanoEnum.PRO, CicloAssinaturaEnum.ANUAL));
        assertEquals(201, r.getStatus());
        verify(asaas, times(1)).criarCliente(argThat(x -> x.externalReference().equals(c.getId())));
        verify(asaas, never()).atualizarCliente(eq(depois.getAsaasCustomerId()), any());
        verify(asaas).removerAssinatura(primeiro.get("subscriptionId").asString());
        List<AsaasClient.NovaAssinatura> criadas = assinaturasCriadas(c);
        assertEquals(List.of("MONTHLY", "YEARLY"), criadas.stream().map(AsaasClient.NovaAssinatura::ciclo).toList());
        assertEquals(depois.getAsaasCustomerId(), criadas.get(1).customer());
        assertEquals(PlanoEnum.PRO, de(c).getAssinaturaPendenteTroca().getPlano());

        r = chamar(HttpMethod.POST, "/api/assinatura/assinar", dono,
                pedido(PlanoEnum.PRO, CicloAssinaturaEnum.ANUAL).replace("Financeiro@Sorriso", "contas@Sorriso"));
        assertEquals(201, r.getStatus());
        verify(asaas).atualizarCliente(eq(depois.getAsaasCustomerId()), argThat(x -> x.email().equals("contas@sorriso.com.br")));
        assertEquals("contas@sorriso.com.br", de(c).getDadosFaturamento().getEmail());
    }

    @Test
    void cliqueDuploDevolveAMesmaFatura_InclusiveAoMesmoTempo() throws Exception {
        Clinica c = clinica();
        trial(c);
        User dono = usuario(c, RoleEnum.PROPRIETARIO);
        String corpo = pedido(PlanoEnum.PRO, CicloAssinaturaEnum.MENSAL);

        ExecutorService pool = Executors.newFixedThreadPool(5);
        List<MockHttpServletResponse> respostas = new ArrayList<>();
        try {
            List<Callable<MockHttpServletResponse>> pedidos = new ArrayList<>();
            for (int i = 0; i < 5; i++) {
                pedidos.add(() -> chamar(HttpMethod.POST, "/api/assinatura/assinar", dono, corpo));
            }
            for (Future<MockHttpServletResponse> f : pool.invokeAll(pedidos)) {
                respostas.add(f.get());
            }
        } finally {
            pool.shutdownNow();
        }
        assertEquals(1, respostas.stream().filter(x -> x.getStatus() == 201).count());
        assertEquals(4, respostas.stream().filter(x -> x.getStatus() == 200).count());
        assertEquals(1, respostas.stream().map(x -> {
            try {
                return json(x).get("invoiceUrl").asString();
            } catch (Exception e) {
                throw new RuntimeException(e);
            }
        }).distinct().count());
        assertEquals(1, assinaturasCriadas(c).size());

        // No dia seguinte a fatura de ontem não é reaproveitada: sai uma nova e a antiga é removida no Asaas
        String antiga = de(c).getAssinaturaPendenteTroca().getAsaasSubscriptionId();
        hoje(HOJE.plusDays(1));
        assertEquals(201, chamar(HttpMethod.POST, "/api/assinatura/assinar", dono, corpo).getStatus());
        verify(asaas).removerAssinatura(antiga);
        assertEquals(2, assinaturasCriadas(c).size());
    }

    @Test
    void asaasDesligadoForaDoArOuRecusandoDados() throws Exception {
        Clinica c = clinica();
        trial(c);
        User dono = usuario(c, RoleEnum.PROPRIETARIO);
        String corpo = pedido(PlanoEnum.PRO, CicloAssinaturaEnum.MENSAL);

        when(asaas.habilitado()).thenReturn(false);
        erro(chamar(HttpMethod.POST, "/api/assinatura/assinar", dono, corpo), 503, INDISPONIVEL);
        when(asaas.habilitado()).thenReturn(true);

        doThrow(new AsaasApiException(500, "")).when(asaas).criarCliente(any());
        erro(chamar(HttpMethod.POST, "/api/assinatura/assinar", dono, corpo), 503, INDISPONIVEL);

        doThrow(new AsaasApiException(400, "invalid_cpfCnpj")).when(asaas).criarCliente(any());
        MockHttpServletResponse r = chamar(HttpMethod.POST, "/api/assinatura/assinar", dono, corpo);
        erro(r, 400, "O Asaas recusou os dados de faturamento. Confira nome, CPF/CNPJ, e-mail e telefone.");
        assertFalse(r.getContentAsString().contains("invalid_cpfCnpj"));
        assertNull(de(c).getAsaasCustomerId());

        // Assinatura criada mas sem fatura: é removida no Asaas para não ficar uma cobrança órfã
        doReturn("cus_falha" + c.getId()).when(asaas).criarCliente(any());
        doReturn("sub_sem_fatura" + c.getId()).when(asaas).criarAssinatura(any());
        doReturn(Optional.empty()).when(asaas).primeiraCobranca("sub_sem_fatura" + c.getId());
        erro(chamar(HttpMethod.POST, "/api/assinatura/assinar", dono, corpo), 503, INDISPONIVEL);
        verify(asaas).removerAssinatura("sub_sem_fatura" + c.getId());
        assertNull(de(c).getAssinaturaPendenteTroca());
        assertEquals("cus_falha" + c.getId(), de(c).getAsaasCustomerId(), "o cliente criado fica guardado para a próxima tentativa");
    }

    @Test
    void logsNuncaTrazemCpfCnpjNemAChave(org.springframework.boot.test.system.CapturedOutput saida) throws Exception {
        Clinica c = clinica();
        trial(c);
        User dono = usuario(c, RoleEnum.PROPRIETARIO);
        assertEquals(201, chamar(HttpMethod.POST, "/api/assinatura/assinar", dono, pedido(PlanoEnum.PRO, CicloAssinaturaEnum.MENSAL)).getStatus());
        doThrow(new AsaasApiException(400, "invalid_cpfCnpj")).when(asaas).criarAssinatura(any());
        chamar(HttpMethod.POST, "/api/assinatura/assinar", dono, pedido(PlanoEnum.MASTER, CicloAssinaturaEnum.MENSAL));
        assertTrue(saida.getOut().contains("invalid_cpfCnpj"), "o código do erro vai para o log");
        for (String proibido : List.of("52998224725", "529.982.247-25", "98765-4321", "11987654321")) {
            assertFalse(saida.getOut().contains(proibido) || saida.getErr().contains(proibido), proibido);
        }
    }

    @Test
    void webhookDaCobrancaChegouAntesDaRespostaAoDono_PlanoECicloSaoCompletados() throws Exception {
        Clinica c = clinica();
        trial(c);
        User dono = usuario(c, RoleEnum.PROPRIETARIO);
        String sub = "sub_corrida" + c.getId();
        String pay = "pay_corrida" + c.getId();
        doReturn(sub).when(asaas).criarAssinatura(any());
        doReturn(Optional.of(new AsaasClient.Cobranca(pay, "https://sandbox.asaas.com/i/corrida", HOJE, "PENDING", null, "UNDEFINED", null)))
                .when(asaas).primeiraCobranca(sub);
        // O PAYMENT_CREATED foi gravado sem saber de qual checkout era
        cobrancaRepository.save(AsaasCobranca.builder().clinicaId(c.getId()).asaasPaymentId(pay).asaasSubscriptionId(sub)
                .status("PENDING").dueDate(HOJE).build());

        assertEquals(201, chamar(HttpMethod.POST, "/api/assinatura/assinar", dono, pedido(PlanoEnum.MASTER, CicloAssinaturaEnum.ANUAL)).getStatus());
        AsaasCobranca completada = cobrancaRepository.findByAsaasPaymentId(pay).orElseThrow();
        assertEquals(PlanoEnum.MASTER, completada.getPlano());
        assertEquals(CicloAssinaturaEnum.ANUAL, completada.getCiclo());
        JsonNode fatura = json(get("/api/assinatura/faturas", dono)).get("content").get(0);
        assertEquals("MASTER", fatura.get("plano").asString());
    }

    @Test
    void jaNoMesmoPlano_400() throws Exception {
        Clinica c = clinica();
        ativa(c, PlanoEnum.PRO, CicloAssinaturaEnum.MENSAL, "sub_" + c.getId(), HOJE.plusDays(10));
        erro(chamar(HttpMethod.POST, "/api/assinatura/assinar", usuario(c, RoleEnum.PROPRIETARIO),
                pedido(PlanoEnum.PRO, CicloAssinaturaEnum.MENSAL)), 400, "O consultório já está no plano Pro (mensal).");
        assertTrue(assinaturasCriadas(c).isEmpty());
    }

    // ───────────── cancelamento ─────────────

    @Test
    void cancelarMantemOAcessoAteOFimDoPeriodoPago() throws Exception {
        Clinica c = clinica();
        String sub = "sub_cancelar" + c.getId();
        ativa(c, PlanoEnum.PRO, CicloAssinaturaEnum.MENSAL, sub, HOJE.plusDays(10));
        User dono = usuario(c, RoleEnum.PROPRIETARIO);

        JsonNode resumo = json(chamar(HttpMethod.POST, "/api/assinatura/cancelar", dono, null));
        assertEquals("CANCELAMENTO_AGENDADO", resumo.get("status").asString());
        verify(asaas).removerAssinatura(sub);
        assertNotNull(de(c).getCancelamentoAgendadoEm());

        hoje(HOJE.plusDays(10));
        assertEquals(200, get("/api/pacientes", dono).getStatus());
        hoje(HOJE.plusDays(11));
        erro(get("/api/pacientes", dono), 402, CANCELADA);
        assertEquals("CANCELADA", json(get("/api/assinatura", dono)).get("status").asString());

        assertEquals(200, chamar(HttpMethod.POST, "/api/assinatura/cancelar", dono, null).getStatus(), "idempotente");
        verify(asaas, times(1)).removerAssinatura(sub);
    }

    @Test
    void cancelarSemPeriodoPagoEncerraNaHora() throws Exception {
        Clinica c = clinica();
        assinatura(c, b -> b.status(StatusAssinaturaEnum.INADIMPLENTE).plano(PlanoEnum.START).ciclo(CicloAssinaturaEnum.MENSAL)
                .asaasSubscriptionId("sub_atrasada" + c.getId()).acessoPagoAte(HOJE.minusDays(2)).atrasadoDesde(HOJE.minusDays(2))
                .ultimaInvoiceUrl("https://sandbox.asaas.com/i/atrasada").proximoVencimento(HOJE.plusDays(28)));
        User dono = usuario(c, RoleEnum.PROPRIETARIO);
        assertEquals(200, get("/api/pacientes", dono).getStatus(), "ainda na carência");
        JsonNode resumo = json(chamar(HttpMethod.POST, "/api/assinatura/cancelar", dono, null));
        assertEquals("CANCELADA", resumo.get("status").asString());
        assertTrue(resumo.get("atrasadoDesde").isNull());
        assertTrue(resumo.get("proximoVencimento").isNull());
        Assinatura cancelada = de(c);
        assertNull(cancelada.getUltimaInvoiceUrl());
        assertNull(cancelada.getProximoVencimento());
        assertNull(cancelada.getAtrasadoDesde());
        erro(get("/api/pacientes", dono), 402, CANCELADA);
    }

    @Test
    void cancelarNoTesteGratis_SoDescartaOCheckoutAberto() throws Exception {
        Clinica c = clinica();
        trial(c);
        User dono = usuario(c, RoleEnum.PROPRIETARIO);
        erro(chamar(HttpMethod.POST, "/api/assinatura/cancelar", dono, null), 400, "Não há assinatura paga para cancelar.");

        String sub = json(chamar(HttpMethod.POST, "/api/assinatura/assinar", dono, pedido(PlanoEnum.PRO, CicloAssinaturaEnum.MENSAL)))
                .get("subscriptionId").asString();
        assertEquals("TRIAL", json(chamar(HttpMethod.POST, "/api/assinatura/cancelar", dono, null)).get("status").asString());
        verify(asaas).removerAssinatura(sub);
        assertNull(de(c).getAssinaturaPendenteTroca());
        assertEquals(StatusAssinaturaEnum.TRIAL, de(c).getStatus());
    }

    // ───────────── 7. clínicas anteriores à cobrança ─────────────

    @Test
    void clinicaSemAssinaturaOuCortesiaNuncaRecebe402() throws Exception {
        Clinica legada = clinica();
        Clinica cortesia = clinica();
        assinatura(cortesia, b -> b.status(StatusAssinaturaEnum.CORTESIA));
        hoje(HOJE.plusYears(3));
        for (Clinica c : List.of(legada, cortesia)) {
            User dono = usuario(c, RoleEnum.PROPRIETARIO);
            assertEquals(200, get("/api/pacientes", dono).getStatus());
            assertEquals(200, get("/api/estoque", dono).getStatus());
            JsonNode resumo = json(get("/api/assinatura", dono));
            assertEquals("CORTESIA", resumo.get("status").asString());
            assertFalse(resumo.get("bloqueada").asBoolean());
        }
    }

    @Test
    void migracaoMarcaCortesiaSoOndeFalta() {
        Clinica legada = clinica();
        Clinica emTeste = clinica();
        Assinatura trial = trial(emTeste);

        inicializacao.inicializar();
        inicializacao.inicializar();

        assertEquals(StatusAssinaturaEnum.CORTESIA, de(legada).getStatus());
        assertEquals(1, assinaturaRepository.findAll().stream().filter(a -> a.getClinicaId().equals(legada.getId())).count());
        Assinatura depois = de(emTeste);
        assertEquals(StatusAssinaturaEnum.TRIAL, depois.getStatus());
        assertEquals(trial.getVersion(), depois.getVersion());
    }
}
