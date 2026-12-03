package com.example.demo.asaas;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.client.ClientHttpResponse;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.stereotype.Service;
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
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Supplier;

/** API v3 do Asaas sobre HTTP puro. Nunca registra a chave, o corpo dos pedidos nem o CPF/CNPJ. */
@Service
public class AsaasClient {

    static final Duration TIMEOUT_CONEXAO = Duration.ofSeconds(5);
    static final Duration TIMEOUT_LEITURA = Duration.ofSeconds(15);

    public record Cliente(String nome, String cpfCnpj, String email, String telefone, String externalReference) {}

    public record NovaAssinatura(String customer, BigDecimal valor, LocalDate vencimento, String ciclo,
                                 String descricao, String externalReference) {}

    public record Cobranca(String id, String invoiceUrl, LocalDate vencimento, String status, BigDecimal valor,
                           String billingType, String bankSlipUrl) {}

    public record PixQrCode(String encodedImage, String payload, LocalDateTime expirationDate) {}

    public record LinhaDigitavel(String identificationField, String barCode, String nossoNumero) {}

    private static final DateTimeFormatter DATA_HORA_ASAAS = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");

    private final RestClient http;
    private final AsaasProperties props;

    @Autowired
    public AsaasClient(AsaasProperties props) {
        this(RestClient.builder().requestFactory(requestFactory()), props);
    }

    AsaasClient(RestClient.Builder builder, AsaasProperties props) {
        this.props = props;
        this.http = builder
                .baseUrl(props.baseUrl())
                .defaultHeader("access_token", props.apiKey())
                .defaultHeader(HttpHeaders.USER_AGENT, props.userAgent())
                .defaultHeader(HttpHeaders.ACCEPT, MediaType.APPLICATION_JSON_VALUE)
                .build();
    }

    private static JdkClientHttpRequestFactory requestFactory() {
        JdkClientHttpRequestFactory fabrica = new JdkClientHttpRequestFactory(
                HttpClient.newBuilder().connectTimeout(TIMEOUT_CONEXAO).build());
        fabrica.setReadTimeout(TIMEOUT_LEITURA);
        return fabrica;
    }

    public boolean habilitado() {
        return props.habilitado();
    }

    public String criarCliente(Cliente cliente) {
        Map<String, Object> corpo = dadosCliente(cliente);
        corpo.put("externalReference", cliente.externalReference());
        corpo.put("notificationDisabled", false);
        return idObrigatorio(post("/customers", corpo));
    }

    public void atualizarCliente(String customerId, Cliente cliente) {
        executar(() -> http.put().uri("/customers/{id}", customerId)
                .contentType(MediaType.APPLICATION_JSON)
                .body(dadosCliente(cliente))
                .retrieve().onStatus(s -> s.isError(), this::falhar).toBodilessEntity());
    }

    public String criarAssinatura(NovaAssinatura nova) {
        Map<String, Object> corpo = new LinkedHashMap<>();
        corpo.put("customer", nova.customer());
        corpo.put("billingType", "UNDEFINED");
        corpo.put("value", nova.valor());
        corpo.put("nextDueDate", nova.vencimento().toString());
        corpo.put("cycle", nova.ciclo());
        corpo.put("description", nova.descricao());
        corpo.put("externalReference", nova.externalReference());
        return idObrigatorio(post("/subscriptions", corpo));
    }

    /** {@code POST /subscriptions} não devolve o link da fatura: ele vem da primeira cobrança gerada. */
    public Optional<Cobranca> primeiraCobranca(String subscriptionId) {
        JsonNode corpo = executar(() -> http.get().uri("/subscriptions/{id}/payments?limit=1", subscriptionId)
                .retrieve().onStatus(s -> s.isError(), this::falhar).body(JsonNode.class));
        JsonNode dados = corpo == null ? null : corpo.get("data");
        if (dados == null || !dados.isArray() || dados.isEmpty()) {
            return Optional.empty();
        }
        JsonNode c = dados.get(0);
        return Optional.of(new Cobranca(texto(c, "id"), texto(c, "invoiceUrl"), data(texto(c, "dueDate")),
                texto(c, "status"), c.hasNonNull("value") ? c.get("value").decimalValue() : null, texto(c, "billingType"),
                texto(c, "bankSlipUrl")));
    }

    /** QR Code Pix dinâmico da cobrança (vale para UNDEFINED quando o Pix está disponível na conta). */
    public PixQrCode pixQrCode(String paymentId) {
        JsonNode c = get("/payments/{id}/pixQrCode", paymentId);
        if (texto(c, "payload") == null) {
            throw new AsaasApiException("Resposta do Asaas sem o Pix copia e cola.", null);
        }
        return new PixQrCode(texto(c, "encodedImage"), texto(c, "payload"), dataHora(texto(c, "expirationDate")));
    }

    /** Linha digitável e código de barras do boleto da cobrança (vale para UNDEFINED quando o boleto está disponível). */
    public LinhaDigitavel linhaDigitavel(String paymentId) {
        JsonNode c = get("/payments/{id}/identificationField", paymentId);
        if (texto(c, "identificationField") == null) {
            throw new AsaasApiException("Resposta do Asaas sem a linha digitável.", null);
        }
        return new LinhaDigitavel(texto(c, "identificationField"), texto(c, "barCode"), texto(c, "nossoNumero"));
    }

    /** Já removida no Asaas (404) conta como sucesso. */
    public void removerAssinatura(String subscriptionId) {
        try {
            executar(() -> http.delete().uri("/subscriptions/{id}", subscriptionId)
                    .retrieve().onStatus(s -> s.isError(), this::falhar).toBodilessEntity());
        } catch (AsaasApiException e) {
            if (!e.naoEncontrado()) {
                throw e;
            }
        }
    }

    private Map<String, Object> dadosCliente(Cliente cliente) {
        Map<String, Object> corpo = new LinkedHashMap<>();
        corpo.put("name", cliente.nome());
        corpo.put("cpfCnpj", cliente.cpfCnpj());
        corpo.put("email", cliente.email());
        if (cliente.telefone() != null) {
            corpo.put("mobilePhone", cliente.telefone());
        }
        return corpo;
    }

    private JsonNode post(String caminho, Map<String, Object> corpo) {
        return executar(() -> http.post().uri(caminho)
                .contentType(MediaType.APPLICATION_JSON)
                .body(corpo)
                .retrieve().onStatus(s -> s.isError(), this::falhar).body(JsonNode.class));
    }

    private JsonNode get(String caminho, String id) {
        return executar(() -> http.get().uri(caminho, id)
                .retrieve().onStatus(s -> s.isError(), this::falhar).body(JsonNode.class));
    }

    private String idObrigatorio(JsonNode corpo) {
        String id = texto(corpo, "id");
        if (id == null) {
            throw new AsaasApiException("Resposta do Asaas sem id.", null);
        }
        return id;
    }

    private <T> T executar(Supplier<T> chamada) {
        if (!habilitado()) {
            throw new AsaasApiException("Integração com o Asaas desligada (asaas.api-key vazia).", null);
        }
        try {
            return chamada.get();
        } catch (AsaasApiException e) {
            throw e;
        } catch (RestClientException e) {
            throw new AsaasApiException("Falha de comunicação com o Asaas.", e);
        }
    }

    private void falhar(org.springframework.http.HttpRequest req, ClientHttpResponse res) throws IOException {
        List<String> codigos = new ArrayList<>();
        try {
            byte[] bytes = res.getBody().readNBytes(16 * 1024);
            if (bytes.length > 0) {
                JsonNode erros = JsonMapper.builder().build().readTree(bytes).path("errors");
                for (JsonNode erro : erros) {
                    String codigo = texto(erro, "code");
                    if (codigo != null && codigo.matches("[A-Za-z0-9_.-]{1,60}")) {
                        codigos.add(codigo);
                    }
                }
            }
        } catch (RuntimeException ignorado) {
            // corpo ilegível: segue só com o status
        }
        throw new AsaasApiException(res.getStatusCode().value(), String.join(",", codigos));
    }

    private static String texto(JsonNode no, String campo) {
        return no != null && no.hasNonNull(campo) ? no.get(campo).asString() : null;
    }

    private static LocalDate data(String valor) {
        try {
            return valor == null ? null : LocalDate.parse(valor);
        } catch (RuntimeException e) {
            return null;
        }
    }

    /** O Asaas manda "2027-12-10 23:59:59"; aceita também o formato ISO. */
    private static LocalDateTime dataHora(String valor) {
        if (valor == null) {
            return null;
        }
        try {
            return LocalDateTime.parse(valor, DATA_HORA_ASAAS);
        } catch (RuntimeException e) {
            try {
                return LocalDateTime.parse(valor);
            } catch (RuntimeException ignorado) {
                return null;
            }
        }
    }
}
