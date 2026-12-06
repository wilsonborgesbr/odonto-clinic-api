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
import java.net.http.HttpClient;
import java.time.Duration;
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

    public void removerWebhook(Acesso acesso, String webhookId) {
        executar(() -> http.delete().uri(url(acesso, "/webhooks/{id}"), webhookId)
                .header("access_token", acesso.apiKey())
                .retrieve().onStatus(s -> s.isError(), this::falhar).toBodilessEntity());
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
        throw new AsaasClinicaApiException(res.getStatusCode().value(), String.join(",", codigos));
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
