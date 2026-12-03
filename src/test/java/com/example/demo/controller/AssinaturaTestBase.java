package com.example.demo.controller;

import com.example.demo.asaas.AsaasClient;
import com.example.demo.enums.CicloAssinaturaEnum;
import com.example.demo.enums.PermissaoEnum;
import com.example.demo.enums.PlanoEnum;
import com.example.demo.enums.RoleEnum;
import com.example.demo.enums.StatusAssinaturaEnum;
import com.example.demo.model.Assinatura;
import com.example.demo.model.Clinica;
import com.example.demo.model.User;
import com.example.demo.repository.AsaasCobrancaRepository;
import com.example.demo.repository.AsaasWebhookEventoRepository;
import com.example.demo.repository.AssinaturaRepository;
import com.example.demo.repository.ClinicaRepository;
import com.example.demo.repository.UserRepository;
import com.example.demo.service.RelogioAssinatura;
import com.example.demo.service.TokenService;
import com.example.demo.util.FusoBrasil;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.LocalDate;
import java.util.EnumSet;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Consumer;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.lenient;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.request;

/** Apoio dos testes de cobrança: clínica, usuários, relógio controlado e Asaas simulado. */
abstract class AssinaturaTestBase {

    static final JsonMapper JSON = JsonMapper.builder().build();
    static final String TOKEN_WEBHOOK = "segredo-do-webhook-de-teste-0123456789";
    static final LocalDate HOJE = LocalDate.of(2026, 12, 2);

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
    @Autowired AssinaturaRepository assinaturaRepository;
    @Autowired AsaasCobrancaRepository cobrancaRepository;
    @Autowired AsaasWebhookEventoRepository eventoRepository;
    @Autowired TokenService tokenService;
    @Autowired RelogioAssinatura relogio;
    @Autowired MongoTemplate mongoTemplate;
    @MockitoBean AsaasClient asaas;

    private int sequencia;

    @AfterAll
    static void derrubarBanco(@Autowired MongoTemplate mongo) {
        mongo.getDb().drop();
    }

    @BeforeEach
    void prepararBase() {
        hoje(HOJE);
        lenient().when(asaas.habilitado()).thenReturn(true);
        lenient().when(asaas.criarCliente(any())).thenAnswer(i -> "cus_" + UUID.randomUUID());
        lenient().when(asaas.criarAssinatura(any())).thenAnswer(i -> "sub_" + UUID.randomUUID());
        lenient().when(asaas.primeiraCobranca(anyString())).thenAnswer(i -> {
            String n = String.valueOf(++sequencia);
            return Optional.of(new AsaasClient.Cobranca("pay_chk_" + n + "_" + UUID.randomUUID(),
                    "https://sandbox.asaas.com/i/" + n, relogio.hoje(), "PENDING", null, "UNDEFINED", "https://sandbox.asaas.com/b/pdf/" + n));
        });
    }

    @AfterEach
    void restaurarRelogio() {
        relogio.usar(Clock.systemUTC());
    }

    void hoje(LocalDate dia) {
        relogio.usar(Clock.fixed(dia.atTime(12, 0).atZone(FusoBrasil.ZONA).toInstant(), FusoBrasil.ZONA));
    }

    Clinica clinica() {
        String codigo = "c-" + UUID.randomUUID().toString().substring(0, 8);
        return clinicaRepository.save(Clinica.builder().codigo(codigo).nome("Clínica " + codigo).ativo(true).build());
    }

    /** Com todas as permissões de módulo: o que separa dono/sócio do resto é o cargo. */
    User usuario(Clinica clinica, RoleEnum role) {
        return userRepository.save(User.builder().name("U " + role).email(UUID.randomUUID() + "@teste.com").password("x")
                .clinicaId(clinica.getId()).role(role).permissoes(EnumSet.allOf(PermissaoEnum.class))
                .ativo(true).build());
    }

    Assinatura assinatura(Clinica clinica, Consumer<Assinatura.AssinaturaBuilder> ajuste) {
        Assinatura.AssinaturaBuilder b = Assinatura.builder().clinicaId(clinica.getId());
        ajuste.accept(b);
        return assinaturaRepository.save(b.build());
    }

    Assinatura ativa(Clinica clinica, PlanoEnum plano, CicloAssinaturaEnum ciclo, String subscriptionId, LocalDate pagoAte) {
        return assinatura(clinica, b -> b.status(StatusAssinaturaEnum.ATIVA).plano(plano).ciclo(ciclo)
                .asaasCustomerId("cus_" + clinica.getId()).asaasSubscriptionId(subscriptionId).acessoPagoAte(pagoAte));
    }

    Assinatura de(Clinica clinica) {
        return assinaturaRepository.findByClinicaId(clinica.getId()).orElseThrow();
    }

    MockHttpServletResponse chamar(HttpMethod metodo, String url, User ator, String corpo) throws Exception {
        var req = request(metodo, url).contentType(MediaType.APPLICATION_JSON);
        if (corpo != null) {
            req.content(corpo);
        }
        if (ator != null) {
            Clinica c = clinicaRepository.findById(ator.getClinicaId()).orElseThrow();
            req.header("Authorization", "Bearer " + tokenService.generateToken(ator, c.getCodigo(), c.getNome()));
        }
        MockHttpServletResponse r = mvc.perform(req).andReturn().getResponse();
        r.setCharacterEncoding("UTF-8");
        return r;
    }

    MockHttpServletResponse get(String url, User ator) throws Exception {
        return chamar(HttpMethod.GET, url, ator, null);
    }

    JsonNode json(MockHttpServletResponse r) throws Exception {
        return JSON.readTree(r.getContentAsString());
    }

    void erro(MockHttpServletResponse r, int status, String mensagem) throws Exception {
        assertEquals(status, r.getStatus(), r.getContentAsString());
        assertEquals(mensagem, json(r).get("mensagem").asString());
    }

    static String pedido(PlanoEnum plano, CicloAssinaturaEnum ciclo) {
        return "{\"plano\":\"" + plano + "\",\"ciclo\":\"" + ciclo + "\",\"nome\":\"Clínica Sorriso Ltda\","
                + "\"cpfCnpj\":\"529.982.247-25\",\"email\":\"Financeiro@Sorriso.com.br\",\"telefone\":\"(11) 98765-4321\"}";
    }

    // ───────────── webhook ─────────────

    MockHttpServletResponse webhook(String corpo) throws Exception {
        MockHttpServletResponse r = mvc.perform(request(HttpMethod.POST, "/api/public/webhooks/asaas")
                .contentType(MediaType.APPLICATION_JSON).header("asaas-access-token", TOKEN_WEBHOOK).content(corpo))
                .andReturn().getResponse();
        r.setCharacterEncoding("UTF-8");
        return r;
    }

    static String evento(String eventId, String tipo, String pagamento) {
        return "{\"id\":\"" + eventId + "\",\"event\":\"" + tipo + "\",\"dateCreated\":\"2026-12-02 10:00:00\",\"payment\":" + pagamento + "}";
    }

    static String eventoAssinatura(String eventId, String tipo, String subscriptionId, String customer) {
        return "{\"id\":\"" + eventId + "\",\"event\":\"" + tipo + "\",\"subscription\":{\"object\":\"subscription\",\"id\":\""
                + subscriptionId + "\",\"customer\":\"" + customer + "\",\"status\":\"INACTIVE\"}}";
    }

    static String pagamento(String id, String subscriptionId, String customer, LocalDate vencimento, LocalDate pagoEm,
                            BigDecimal valor, String billingType) {
        return "{\"object\":\"payment\",\"id\":\"" + id + "\",\"customer\":\"" + customer + "\",\"subscription\":"
                + (subscriptionId == null ? "null" : "\"" + subscriptionId + "\"") + ",\"value\":" + valor
                + ",\"netValue\":" + valor + ",\"billingType\":\"" + billingType + "\",\"dueDate\":\"" + vencimento + "\""
                + ",\"invoiceUrl\":\"https://sandbox.asaas.com/i/" + id + "\""
                + (pagoEm == null ? "" : ",\"clientPaymentDate\":\"" + pagoEm + "\",\"confirmedDate\":\"" + pagoEm + "\"") + "}";
    }

    static String pagamento(String id, String subscriptionId, String customer, LocalDate vencimento, LocalDate pagoEm) {
        return pagamento(id, subscriptionId, customer, vencimento, pagoEm, new BigDecimal("119.90"), "PIX");
    }
}
