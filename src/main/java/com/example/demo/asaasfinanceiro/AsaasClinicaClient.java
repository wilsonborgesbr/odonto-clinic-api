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

    /** {@code ajudaCodigoServico}: orientação do Asaas sobre o código do serviço municipal (pode ser nula). */
    public record OpcoesMunicipais(String tipoAutenticacao, Boolean suportaCancelamento, Boolean usaRegimesEspeciais,
                                   String ajudaCodigoServico) {
        public OpcoesMunicipais(String tipoAutenticacao, Boolean suportaCancelamento) {
            this(tipoAutenticacao, suportaCancelamento, null, null);
        }
    }

    /**
     * Informações fiscais da conta (configuradas no painel do Asaas). Só indicadores: usuário, senha, token e
     * certificado da prefeitura nunca são lidos nem guardados pelo Bokka.
     */
    public record InformacoesFiscais(String regimeSimplesNacional, Boolean simplesNacional,
                                     boolean inscricaoMunicipalInformada, boolean credencialPrefeituraEnviada) {}

    /** Serviço da lista da prefeitura da conta. {@code aliquotaIss} como o Asaas devolve (percentual). */
    public record ServicoMunicipal(String id, String descricao, BigDecimal aliquotaIss) {}

    public record PaginaServicos(List<ServicoMunicipal> servicos, boolean temMais, int total, int offset, int limit) {}

    /** Alíquotas em percentual, como a clínica configurou. */
    public record Impostos(boolean reterIss, BigDecimal iss, BigDecimal pis, BigDecimal cofins, BigDecimal csll,
                           BigDecimal inss, BigDecimal ir) {}

    /**
     * NFS-e a agendar: {@code payment} (vinculada à cobrança) ou {@code customer} (avulsa). Serviço da lista
     * ({@code servicoMunicipalId}) ou código manual, nunca os dois. O toString não mostra a descrição.
     */
    public record NovaNotaFiscal(String payment, String customer, String descricao, String observacoes, BigDecimal valor,
                                 LocalDate competencia, String servicoMunicipalId, String servicoMunicipalCodigo,
                                 String servicoMunicipalNome, Impostos impostos, String externalReference) {
        @Override
        public String toString() {
            return "NovaNotaFiscal[externalReference=" + externalReference + "]";
        }
    }

    /**
     * NFS-e lida da API ou do webhook (mesmo formato). {@code mensagem}: o statusDescription da prefeitura, já sem
     * números de documento e limitado; mesmo assim nunca vai para o log.
     */
    public record NotaFiscal(String id, String status, String mensagem, String payment, String customer, BigDecimal valor,
                             LocalDate competencia, String numero, String codigoVerificacao, String rpsSerie,
                             String rpsNumero, String pdfUrl, String xmlUrl, String externalReference) {
        @Override
        public String toString() {
            return "NotaFiscal[id=" + id + ", status=" + status + "]";
        }
    }

    /** Endereço do cliente; a cidade o Asaas deduz do CEP. */
    public record EnderecoCliente(String cep, String logradouro, String numero, String complemento, String bairro) {}

    /** O toString não mostra o token. */
    public record NovoWebhook(String nome, String url, String email, String authToken, List<String> eventos) {
        @Override
        public String toString() {
            return "NovoWebhook[nome=" + nome + ", url=" + url + ", eventos=" + eventos + "]";
        }
    }

    /** O toString não mostra CPF, e-mail, telefone nem endereço. */
    public record NovoCliente(String nome, String cpfCnpj, String email, String celular, String externalReference,
                              EnderecoCliente endereco) {
        public NovoCliente(String nome, String cpfCnpj, String email, String celular, String externalReference) {
            this(nome, cpfCnpj, email, celular, externalReference, null);
        }

        public NovoCliente semEndereco() {
            return new NovoCliente(nome, cpfCnpj, email, celular, externalReference, null);
        }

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
        Boolean regimesEspeciais = c != null && c.hasNonNull("usesSpecialTaxRegimes")
                ? c.get("usesSpecialTaxRegimes").asBoolean() : null;
        return new OpcoesMunicipais(texto(c, "authenticationType"), cancelamento, regimesEspeciais,
                limitar(texto(c, "municipalServiceCodeHelp"), 1000));
    }

    /** Informações fiscais da conta; nulo quando a conta ainda não as configurou no Asaas (404). */
    public InformacoesFiscais informacoesFiscais(Acesso acesso) {
        JsonNode c;
        try {
            c = get(acesso, "/fiscalInfo/");
        } catch (AsaasClinicaApiException e) {
            if (e.naoEncontrado()) {
                return null;
            }
            throw e;
        }
        String regime = texto(c, "simpleNationalType");
        Boolean simples = regime != null ? !"NOT_OPTANT".equals(regime)
                : c != null && c.hasNonNull("simplesNacional") ? c.get("simplesNacional").asBoolean() : null;
        boolean credencial = c != null && (c.path("certificateSent").asBoolean(false)
                || c.path("passwordSent").asBoolean(false) || c.path("accessTokenSent").asBoolean(false));
        return new InformacoesFiscais(regime, simples, texto(c, "municipalInscription") != null, credencial);
    }

    /** Lista paginada de serviços da prefeitura da conta ({@code limit} até 100). */
    public PaginaServicos servicosMunicipais(Acesso acesso, String descricao, int offset, int limit) {
        boolean filtrar = descricao != null && !descricao.isBlank();
        JsonNode c = executar(() -> (filtrar
                ? http.get().uri(url(acesso, "/fiscalInfo/services?description={d}&offset={o}&limit={l}"), descricao.trim(), offset, limit)
                : http.get().uri(url(acesso, "/fiscalInfo/services?offset={o}&limit={l}"), offset, limit))
                .header("access_token", acesso.apiKey())
                .retrieve().onStatus(s -> s.isError(), this::falhar).body(JsonNode.class));
        List<ServicoMunicipal> servicos = new ArrayList<>();
        for (JsonNode item : c == null ? JSON.createArrayNode() : c.path("data")) {
            if (texto(item, "id") != null) {
                servicos.add(new ServicoMunicipal(texto(item, "id"), limitar(texto(item, "description"), 300),
                        decimal(item, "issTax")));
            }
        }
        int total = c != null && c.path("totalCount").isNumber() ? c.get("totalCount").asInt() : servicos.size();
        return new PaginaServicos(servicos, c != null && c.path("hasMore").asBoolean(false), total, offset, limit);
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

    // ───────────── notas fiscais (NFS-e) ─────────────

    /** Agenda a NFS-e (status inicial SCHEDULED). Nunca envia {@code updatePayment}: a cobrança não muda. */
    public NotaFiscal agendarNotaFiscal(Acesso acesso, NovaNotaFiscal nova) {
        Map<String, Object> taxes = new LinkedHashMap<>();
        Impostos i = nova.impostos();
        taxes.put("retainIss", i.reterIss());
        taxes.put("iss", i.iss());
        taxes.put("pis", i.pis());
        taxes.put("cofins", i.cofins());
        taxes.put("csll", i.csll());
        taxes.put("inss", i.inss());
        taxes.put("ir", i.ir());
        Map<String, Object> corpo = new LinkedHashMap<>();
        if (nova.payment() != null) corpo.put("payment", nova.payment());
        else corpo.put("customer", nova.customer());
        corpo.put("serviceDescription", nova.descricao());
        corpo.put("observations", nova.observacoes() == null ? "" : nova.observacoes());
        corpo.put("value", nova.valor());
        corpo.put("deductions", BigDecimal.ZERO);
        corpo.put("effectiveDate", nova.competencia().toString());
        if (nova.servicoMunicipalId() != null) corpo.put("municipalServiceId", nova.servicoMunicipalId());
        else corpo.put("municipalServiceCode", nova.servicoMunicipalCodigo());
        corpo.put("municipalServiceName", nova.servicoMunicipalNome());
        corpo.put("externalReference", nova.externalReference());
        corpo.put("taxes", taxes);
        return notaComId(enviar(acesso, http.post().uri(url(acesso, "/invoices")), corpo));
    }

    /** Emite agora a nota agendada. */
    public NotaFiscal autorizarNotaFiscal(Acesso acesso, String invoiceId) {
        return notaComId(postSemCorpo(acesso, "/invoices/{id}/authorize", invoiceId));
    }

    /** Pede o cancelamento à prefeitura (só nota autorizada, em município que aceita cancelar pela API). */
    public NotaFiscal cancelarNotaFiscal(Acesso acesso, String invoiceId) {
        return notaComId(postSemCorpo(acesso, "/invoices/{id}/cancel", invoiceId));
    }

    public NotaFiscal consultarNotaFiscal(Acesso acesso, String invoiceId) {
        return notaComId(executar(() -> http.get().uri(url(acesso, "/invoices/{id}"), invoiceId)
                .header("access_token", acesso.apiKey())
                .retrieve().onStatus(s -> s.isError(), this::falhar).body(JsonNode.class)));
    }

    /** Notas com esta referência externa (o id da nota no Bokka): acha a nota criada por uma tentativa que caiu. */
    public List<NotaFiscal> buscarNotasPorReferencia(Acesso acesso, String externalReference) {
        JsonNode c = executar(() -> http.get().uri(url(acesso, "/invoices?externalReference={ref}&limit=10"), externalReference)
                .header("access_token", acesso.apiKey())
                .retrieve().onStatus(s -> s.isError(), this::falhar).body(JsonNode.class));
        List<NotaFiscal> lista = new ArrayList<>();
        for (JsonNode n : c == null ? JSON.createArrayNode() : c.path("data")) {
            NotaFiscal nota = notaFiscal(n);
            // O filtro é conferido aqui também: uma nota de outra referência nunca é adotada
            if (nota.id() != null && externalReference.equals(nota.externalReference())) {
                lista.add(nota);
            }
        }
        return lista;
    }

    /** Lê uma NFS-e da API ou do nó {@code invoice} do webhook. */
    public static NotaFiscal notaFiscal(JsonNode n) {
        String mensagem = DadosPessoais.semDocumentos(texto(n, "statusDescription"));
        return new NotaFiscal(texto(n, "id"), texto(n, "status"), limitar(mensagem, 500), texto(n, "payment"),
                texto(n, "customer"), decimal(n, "value"), data(n, "effectiveDate"), limitar(texto(n, "number"), 60),
                limitar(texto(n, "validationCode"), 100), limitar(texto(n, "rpsSerie"), 20), limitar(texto(n, "rpsNumber"), 30),
                limitar(texto(n, "pdfUrl"), 1000), limitar(texto(n, "xmlUrl"), 1000), texto(n, "externalReference"));
    }

    private static NotaFiscal notaComId(JsonNode resposta) {
        NotaFiscal nota = notaFiscal(resposta);
        if (nota.id() == null) {
            throw new AsaasClinicaApiException("Resposta do Asaas sem o id da nota fiscal.", null);
        }
        return nota;
    }

    private JsonNode postSemCorpo(Acesso acesso, String caminho, String id) {
        return executar(() -> http.post().uri(url(acesso, caminho), id)
                .header("access_token", acesso.apiKey())
                .retrieve().onStatus(s -> s.isError(), this::falhar).body(JsonNode.class));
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
        EnderecoCliente e = novo.endereco();
        if (e != null) {
            String cep = e.cep() == null ? "" : e.cep().replaceAll("\\D", "");
            if (cep.length() == 8) corpo.put("postalCode", cep);
            if (preenchido(e.logradouro())) corpo.put("address", e.logradouro().trim());
            if (preenchido(e.numero())) corpo.put("addressNumber", e.numero().trim());
            if (preenchido(e.complemento())) corpo.put("complement", limitar(e.complemento().trim(), 255));
            if (preenchido(e.bairro())) corpo.put("province", e.bairro().trim());
        }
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

    private static boolean preenchido(String v) {
        return v != null && !v.isBlank();
    }

    private static String limitar(String v, int max) {
        return v == null || v.length() <= max ? v : v.substring(0, max);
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
