package com.example.demo.asaasfinanceiro;

import com.example.demo.enums.AmbienteAsaasEnum;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.client.ClientHttpResponse;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.io.IOException;
import java.math.BigDecimal;
import java.net.http.HttpClient;
import java.time.Duration;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;

/**
 * API v3 do Asaas na conta de cada clínica. Sem estado: a chave e o ambiente chegam em cada chamada, então
 * esta classe nunca conhece a chave do Bokka (que fica só no {@code com.example.demo.asaas.AsaasClient}).
 * Nunca registra a chave, o token do webhook nem o corpo das respostas.
 */
@Component
public class AsaasClinicaClient {

    static final Duration TIMEOUT_CONEXAO = Duration.ofSeconds(5);
    static final Duration TIMEOUT_LEITURA = Duration.ofSeconds(15);
    static final String USER_AGENT = "Bokka/1.0";

    /** Credencial de uma chamada. O toString não mostra a chave. */
    public record Acesso(AmbienteAsaasEnum ambiente, String apiKey) {
        public Acesso {
            if (ambiente == null || apiKey == null || apiKey.isBlank()) {
                throw new IllegalArgumentException("Ambiente e chave do Asaas são obrigatórios.");
            }
        }

        @Override
        public String toString() {
            return "Acesso[ambiente=" + ambiente + "]";
        }
    }

    /** Situação cadastral (PENDING, AWAITING_APPROVAL, APPROVED, REJECTED). */
    public record StatusConta(String geral, String dadosComerciais, String contaBancaria, String documentacao) {}

    public record DadosComerciais(String nome, String email) {}

    public record OpcoesMunicipais(String tipoAutenticacao, Boolean suportaCancelamento) {}

    /** O toString não mostra o token. */
    public record NovoWebhook(String nome, String url, String email, String authToken, List<String> eventos) {
        @Override
        public String toString() {
            return "NovoWebhook[nome=" + nome + ", url=" + url + ", eventos=" + eventos + "]";
        }
    }

    /** O toString não mostra CPF, e-mail nem telefone. */
    public record NovoCliente(String nome, String cpfCnpj, String email, String celular, String externalReference) {
        @Override
        public String toString() {
            return "NovoCliente[externalReference=" + externalReference + "]";
        }
    }

    public record NovaCobranca(String customer, String billingType, BigDecimal valor, LocalDate vencimento,
                               String descricao, String externalReference) {}

    /** {@code valorDevolvido}: soma dos estornos (parciais) já concluídos, null se nenhum. */
    public record Cobranca(String id, String status, String billingType, BigDecimal valor, BigDecimal valorLiquido,
                           LocalDate vencimento, String invoiceUrl, String bankSlipUrl, String externalReference,
                           boolean removida, LocalDate pagoEm, LocalDate creditoPrevistoEm, BigDecimal valorDevolvido) {}

    public record PixQrCode(String imagemBase64, String copiaECola, LocalDateTime expiraEm) {}

    public record LinhaDigitavel(String linhaDigitavel, String codigoBarras) {}

    private static final JsonMapper JSON = JsonMapper.builder().build();

    private final RestClient http;

    @Autowired
    public AsaasClinicaClient() {
        this(RestClient.builder().requestFactory(requestFactory()));
    }

    AsaasClinicaClient(RestClient.Builder builder) {
        this.http = builder
                .defaultHeader(HttpHeaders.USER_AGENT, USER_AGENT)
                .defaultHeader(HttpHeaders.ACCEPT, MediaType.APPLICATION_JSON_VALUE)
                .build();
    }

    private static JdkClientHttpRequestFactory requestFactory() {
        JdkClientHttpRequestFactory fabrica = new JdkClientHttpRequestFactory(
                HttpClient.newBuilder().connectTimeout(TIMEOUT_CONEXAO).build());
        fabrica.setReadTimeout(TIMEOUT_LEITURA);
        return fabrica;
    }

    /** Também serve para validar a chave: 401 = chave inválida para o ambiente. */
    public StatusConta statusConta(Acesso acesso) {
        JsonNode c = get(acesso, "/myAccount/status/");
        return new StatusConta(texto(c, "general"), texto(c, "commercialInfo"), texto(c, "bankAccountInfo"),
                texto(c, "documentation"));
    }

    /** Nome exibido: razão social, senão nome de exibição, senão o nome do titular. */
    public DadosComerciais dadosComerciais(Acesso acesso) {
        JsonNode c = get(acesso, "/myAccount/commercialInfo/");
        String nome = primeiro(texto(c, "companyName"), texto(c, "tradingName"), texto(c, "name"));
        return new DadosComerciais(nome, texto(c, "email"));
    }

    /** Saldo disponível da conta Asaas inteira (não só o que veio de pacientes do Bokka). */
    public BigDecimal saldo(Acesso acesso) {
        JsonNode c = get(acesso, "/finance/balance");
        BigDecimal saldo = decimal(c, "balance");
        if (saldo == null) {
            throw new AsaasClinicaApiException("Resposta do Asaas sem o saldo.", null);
        }
        return saldo;
    }

    /** Exigências da prefeitura do município da conta para emitir NFS-e pelo Asaas. */
    public OpcoesMunicipais opcoesMunicipais(Acesso acesso) {
        JsonNode c = get(acesso, "/fiscalInfo/municipalOptions");
        Boolean cancelamento = c != null && c.hasNonNull("supportsCancellation")
                ? c.get("supportsCancellation").asBoolean() : null;
        return new OpcoesMunicipais(texto(c, "authenticationType"), cancelamento);
    }

    public String criarWebhook(Acesso acesso, NovoWebhook novo) {
        Map<String, Object> corpo = new LinkedHashMap<>();
        corpo.put("name", novo.nome());
        corpo.put("url", novo.url());
        corpo.put("email", novo.email());
        corpo.put("enabled", true);
        corpo.put("interrupted", false);
        corpo.put("apiVersion", 3);
        corpo.put("authToken", novo.authToken());
        corpo.put("sendType", "SEQUENTIALLY");
        corpo.put("events", novo.eventos());
        JsonNode resposta = executar(() -> http.post().uri(url(acesso, "/webhooks"))
                .header("access_token", acesso.apiKey())
                .contentType(MediaType.APPLICATION_JSON)
                .body(corpo)
                .retrieve().onStatus(s -> s.isError(), this::falhar).body(JsonNode.class));
        String id = texto(resposta, "id");
        if (id == null) {
            throw new AsaasClinicaApiException("Resposta do Asaas sem o id do webhook.", null);
        }
        return id;
    }

    /**
     * Troca a lista de eventos de um webhook já cadastrado. O Asaas mantém o que não for enviado; o token vai junto para
     * a autenticação não depender disso.
     */
    public void atualizarEventosWebhook(Acesso acesso, String webhookId, String authToken, List<String> eventos) {
        enviar(acesso, http.put().uri(url(acesso, "/webhooks/{id}"), webhookId),
                Map.of("authToken", authToken, "events", eventos));
    }

    public void removerWebhook(Acesso acesso, String webhookId) {
        executar(() -> http.delete().uri(url(acesso, "/webhooks/{id}"), webhookId)
                .header("access_token", acesso.apiKey())
                .retrieve().onStatus(s -> s.isError(), this::falhar).toBodilessEntity());
    }

    /** Cliente já cadastrado na conta com este CPF/CNPJ (o primeiro não removido), ou null. */
    public String buscarClientePorCpfCnpj(Acesso acesso, String cpfCnpj) {
        JsonNode c = executar(() -> http.get().uri(url(acesso, "/customers?cpfCnpj={doc}&limit=10"), cpfCnpj)
                .header("access_token", acesso.apiKey())
                .retrieve().onStatus(s -> s.isError(), this::falhar).body(JsonNode.class));
        for (JsonNode cliente : c == null ? JSON.createArrayNode() : c.path("data")) {
            if (!cliente.path("deleted").asBoolean(false) && texto(cliente, "id") != null) {
                return texto(cliente, "id");
            }
        }
        return null;
    }

    public String criarCliente(Acesso acesso, NovoCliente novo) {
        JsonNode resposta = enviar(acesso, http.post().uri(url(acesso, "/customers")), corpoCliente(novo));
        String id = texto(resposta, "id");
        if (id == null) {
            throw new AsaasClinicaApiException("Resposta do Asaas sem o id do cliente.", null);
        }
        return id;
    }

    public void atualizarCliente(Acesso acesso, String customerId, NovoCliente novo) {
        enviar(acesso, http.put().uri(url(acesso, "/customers/{id}"), customerId), corpoCliente(novo));
    }

    public Cobranca criarCobranca(Acesso acesso, NovaCobranca nova) {
        Map<String, Object> corpo = new LinkedHashMap<>();
        corpo.put("customer", nova.customer());
        corpo.put("billingType", nova.billingType());
        corpo.put("value", nova.valor());
        corpo.put("dueDate", nova.vencimento().toString());
        corpo.put("description", nova.descricao());
        corpo.put("externalReference", nova.externalReference());
        Cobranca c = cobranca(enviar(acesso, http.post().uri(url(acesso, "/payments")), corpo));
        if (c.id() == null) {
            throw new AsaasClinicaApiException("Resposta do Asaas sem o id da cobrança.", null);
        }
        return c;
    }

    /** Cobranças não removidas com esta referência externa (o id da conta a receber). */
    public List<Cobranca> buscarCobrancasPorReferencia(Acesso acesso, String externalReference) {
        JsonNode c = executar(() -> http.get().uri(url(acesso, "/payments?externalReference={ref}&limit=20"), externalReference)
                .header("access_token", acesso.apiKey())
                .retrieve().onStatus(s -> s.isError(), this::falhar).body(JsonNode.class));
        List<Cobranca> lista = new ArrayList<>();
        for (JsonNode p : c == null ? JSON.createArrayNode() : c.path("data")) {
            Cobranca cobranca = cobranca(p);
            if (cobranca.id() != null && !cobranca.removida()) {
                lista.add(cobranca);
            }
        }
        return lista;
    }

    /** Remove uma cobrança em aberto. O Asaas recusa a remoção de cobrança já paga (erro 4xx). */
    public void removerCobranca(Acesso acesso, String paymentId) {
        executar(() -> http.delete().uri(url(acesso, "/payments/{id}"), paymentId)
                .header("access_token", acesso.apiKey())
                .retrieve().onStatus(s -> s.isError(), this::falhar).toBodilessEntity());
    }

    public PixQrCode pixQrCode(Acesso acesso, String paymentId) {
        JsonNode c = executar(() -> http.get().uri(url(acesso, "/payments/{id}/pixQrCode"), paymentId)
                .header("access_token", acesso.apiKey())
                .retrieve().onStatus(s -> s.isError(), this::falhar).body(JsonNode.class));
        if (texto(c, "payload") == null) {
            throw new AsaasClinicaApiException("Resposta do Asaas sem o Pix copia e cola.", null);
        }
        LocalDateTime expira = null;
        try {
            expira = texto(c, "expirationDate") == null ? null
                    : LocalDateTime.parse(texto(c, "expirationDate").replace(' ', 'T'));
        } catch (RuntimeException ignorado) {
            // formato inesperado: segue sem a validade
        }
        return new PixQrCode(texto(c, "encodedImage"), texto(c, "payload"), expira);
    }

    public LinhaDigitavel linhaDigitavel(Acesso acesso, String paymentId) {
        JsonNode c = executar(() -> http.get().uri(url(acesso, "/payments/{id}/identificationField"), paymentId)
                .header("access_token", acesso.apiKey())
                .retrieve().onStatus(s -> s.isError(), this::falhar).body(JsonNode.class));
        if (texto(c, "identificationField") == null) {
            throw new AsaasClinicaApiException("Resposta do Asaas sem a linha digitável.", null);
        }
        return new LinhaDigitavel(texto(c, "identificationField"), texto(c, "barCode"));
    }

    /** Lê uma cobrança da API ou do payload do webhook (mesmo formato). */
    public static Cobranca cobranca(JsonNode p) {
        return new Cobranca(texto(p, "id"), texto(p, "status"), texto(p, "billingType"), decimal(p, "value"),
                decimal(p, "netValue"), data(p, "dueDate"), texto(p, "invoiceUrl"), texto(p, "bankSlipUrl"),
                texto(p, "externalReference"), p != null && p.path("deleted").asBoolean(false), dataPagamento(p),
                data(p, "estimatedCreditDate"), valorDevolvido(p));
    }

    /** O Asaas manda o estorno concluir antes de contar: só os DONE entram na soma. */
    private static BigDecimal valorDevolvido(JsonNode p) {
        BigDecimal total = null;
        for (JsonNode r : p == null ? JSON.createArrayNode() : p.path("refunds")) {
            BigDecimal valor = decimal(r, "value");
            if ("DONE".equals(texto(r, "status")) && valor != null && valor.signum() > 0) {
                total = total == null ? valor : total.add(valor);
            }
        }
        return total;
    }

    /** Dia do pagamento: o informado pelo pagador, senão a confirmação, senão o crédito. */
    public static LocalDate dataPagamento(JsonNode p) {
        LocalDate d = data(p, "clientPaymentDate");
        if (d == null) d = data(p, "confirmedDate");
        if (d == null) d = data(p, "paymentDate");
        return d;
    }

    private static Map<String, Object> corpoCliente(NovoCliente novo) {
        Map<String, Object> corpo = new LinkedHashMap<>();
        corpo.put("name", novo.nome());
        corpo.put("cpfCnpj", novo.cpfCnpj());
        if (novo.email() != null) corpo.put("email", novo.email());
        if (novo.celular() != null) corpo.put("mobilePhone", novo.celular());
        if (novo.externalReference() != null) corpo.put("externalReference", novo.externalReference());
        return corpo;
    }

    private JsonNode enviar(Acesso acesso, RestClient.RequestBodySpec req, Map<String, Object> corpo) {
        return executar(() -> req.header("access_token", acesso.apiKey())
                .contentType(MediaType.APPLICATION_JSON)
                .body(corpo)
                .retrieve().onStatus(s -> s.isError(), this::falhar).body(JsonNode.class));
    }

    private static BigDecimal decimal(JsonNode no, String campo) {
        return no != null && no.hasNonNull(campo) && no.get(campo).isNumber() ? no.get(campo).decimalValue() : null;
    }

    private static LocalDate data(JsonNode no, String campo) {
        try {
            return texto(no, campo) == null ? null : LocalDate.parse(texto(no, campo).substring(0, 10));
        } catch (RuntimeException e) {
            return null;
        }
    }

    private JsonNode get(Acesso acesso, String caminho) {
        return executar(() -> http.get().uri(url(acesso, caminho))
                .header("access_token", acesso.apiKey())
                .retrieve().onStatus(s -> s.isError(), this::falhar).body(JsonNode.class));
    }

    private static String url(Acesso acesso, String caminho) {
        return acesso.ambiente().baseUrl() + caminho;
    }

    private <T> T executar(Supplier<T> chamada) {
        try {
            return chamada.get();
        } catch (AsaasClinicaApiException e) {
            throw e;
        } catch (RestClientException e) {
            throw new AsaasClinicaApiException("Falha de comunicação com o Asaas.", null);
        }
    }

    private void falhar(org.springframework.http.HttpRequest req, ClientHttpResponse res) throws IOException {
        List<String> codigos = new ArrayList<>();
        List<String> descricoes = new ArrayList<>();
        try {
            byte[] bytes = res.getBody().readNBytes(16 * 1024);
            if (bytes.length > 0) {
                JsonNode erros = JSON.readTree(bytes).path("errors");
                for (JsonNode erro : erros) {
                    String codigo = texto(erro, "code");
                    if (codigo != null && codigo.matches("[A-Za-z0-9_.-]{1,60}")) {
                        codigos.add(codigo);
                    }
                    String descricao = DadosPessoais.semDocumentos(texto(erro, "description"));
                    if (descricao != null && descricoes.size() < 5) {
                        descricoes.add(descricao.length() > 300 ? descricao.substring(0, 300) : descricao);
                    }
                }
            }
        } catch (RuntimeException ignorado) {
            // corpo ilegível: segue só com o status
        }
        throw new AsaasClinicaApiException(res.getStatusCode().value(), String.join(",", codigos), descricoes);
    }

    private static String texto(JsonNode no, String campo) {
        return no != null && no.hasNonNull(campo) && !no.get(campo).asString().isBlank() ? no.get(campo).asString() : null;
    }

    private static String primeiro(String... valores) {
        for (String v : valores) {
            if (v != null) {
                return v;
            }
        }
        return null;
    }
}
