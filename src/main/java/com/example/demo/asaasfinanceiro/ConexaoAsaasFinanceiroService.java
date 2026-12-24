package com.example.demo.asaasfinanceiro;

import com.example.demo.asaasfinanceiro.AsaasClinicaClient.Acesso;
import com.example.demo.enums.DenominacaoEnum;
import com.example.demo.service.DenominacaoService;
import com.example.demo.asaasfinanceiro.AsaasClinicaClient.OpcoesMunicipais;
import com.example.demo.asaasfinanceiro.AsaasClinicaClient.StatusConta;
import com.example.demo.dto.AsaasFinanceiroDTOs.StatusResponse;
import com.example.demo.enums.AmbienteAsaasEnum;
import com.example.demo.enums.SyncStatusAsaasEnum;
import com.example.demo.exception.CampoInvalidoException;
import com.example.demo.model.AsaasFinanceiroConexao;
import com.example.demo.model.User;
import com.example.demo.repository.AsaasFinanceiroConexaoRepository;
import com.example.demo.service.RateLimitService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.HexFormat;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Executor;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.function.Supplier;

import static com.example.demo.asaasfinanceiro.AsaasFinanceiroAsyncConfig.ASAAS_FINANCEIRO_CONSULTA_EXECUTOR;
import static com.example.demo.asaasfinanceiro.CriptografiaAsaasFinanceiro.CAMPO_API_KEY;
import static com.example.demo.asaasfinanceiro.CriptografiaAsaasFinanceiro.CAMPO_WEBHOOK_TOKEN;

/**
 * Conexão da conta Asaas da própria clínica (BYO API key). Só proprietário e sócio. A chave e o token do webhook
 * são cifrados antes de gravar, nunca voltam em resposta (só os 4 últimos caracteres da chave) e nunca vão para log.
 */
@Service
public class ConexaoAsaasFinanceiroService {

    private static final Logger log = LoggerFactory.getLogger(ConexaoAsaasFinanceiroService.class);

    static final String MSG_NAO_CONFIGURADO = "A integração com o Asaas está indisponível no momento. Tente novamente mais tarde.";
    static final String MSG_ASAAS_FORA = "O Asaas não respondeu. Tente novamente em alguns minutos.";
    static final String MSG_JA_CONECTADA = "Já existe uma conta Asaas conectada. Desconecte a conta atual antes de conectar outra.";
    static final String MSG_LIMITE = "Muitas tentativas de conexão. Aguarde alguns minutos e tente novamente.";
    static final String MSG_CONTA_SEM_EMAIL = "A conta Asaas não tem e-mail cadastrado. Complete os dados comerciais no Asaas e tente novamente.";
    static final String MSG_WEBHOOK_RECUSADO = "O Asaas recusou o cadastro do webhook do Bokka. Confira no Asaas, em Integrações > Webhooks, "
            + "se a conta já tem 10 webhooks e tente novamente.";
    static final String AVISO_CHAVE_RECUSADA = "O Asaas recusou a chave salva (revogada ou expirada). Desconecte e reconecte utilizando uma nova chave de API.";
    static final String AVISO_CHAVE_ILEGIVEL = "Não foi possível ler a chave salva. Desconecte e reconecte a conta Asaas.";
    static final String AVISO_REMOVER_WEBHOOK = "A chave foi apagada do Bokka, mas o Asaas não deixou remover o webhook. "
            + "Remova o webhook \"Bokka\" no painel do Asaas, em Integrações > Webhooks.";

    static final int TAMANHO_MINIMO_CHAVE = 20;
    static final String MSG_CHAVE_TAMANHO = "Chave de API do Asaas com tamanho inválido.";
    static final int MAX_CONEXOES_POR_JANELA = 10;
    static final Duration JANELA_CONEXOES = Duration.ofMinutes(15);
    static final String NOME_WEBHOOK = "Bokka";
    /** Cobranças e notas fiscais (NFS-e). Conexão antiga recebe a lista nova na próxima cobrança ou nota. */
    static final List<String> EVENTOS_WEBHOOK = List.of("PAYMENT_CREATED", "PAYMENT_UPDATED", "PAYMENT_CONFIRMED",
            "PAYMENT_RECEIVED", "PAYMENT_OVERDUE", "PAYMENT_REFUNDED", "PAYMENT_DELETED",
            "PAYMENT_PARTIALLY_REFUNDED", "PAYMENT_REFUND_IN_PROGRESS", "PAYMENT_CHARGEBACK_REQUESTED",
            "PAYMENT_CHARGEBACK_DISPUTE", "PAYMENT_AWAITING_CHARGEBACK_REVERSAL",
            "INVOICE_CREATED", "INVOICE_UPDATED", "INVOICE_SYNCHRONIZED", "INVOICE_AUTHORIZED",
            "INVOICE_PROCESSING_CANCELLATION", "INVOICE_CANCELED", "INVOICE_CANCELLATION_DENIED", "INVOICE_ERROR");

    private record Consulta<T>(T dados, AsaasClinicaApiException erro) {
        boolean ok() { return erro == null; }
        boolean chaveRecusada() { return erro != null && erro.chaveRecusada(); }
        /** Só o 401 é a chave: um 403 numa rota específica (ex.: módulo fiscal) não invalida a chave inteira. */
        boolean chaveInvalida() { return erro != null && erro.status() == 401; }
        /** Recusa definitiva do Asaas (4xx que não é chave nem limite de requisições). */
        boolean recusadaPeloAsaas() { return erro != null && !erro.indisponivel() && !erro.chaveRecusada(); }
    }

    private final AsaasFinanceiroConexaoRepository repository;
    private final MongoTemplate mongoTemplate;
    private final AsaasClinicaClient client;
    private final CriptografiaAsaasFinanceiro cripto;
    private final AsaasFinanceiroProperties props;
    private final RateLimitService rateLimitService;
    private final Executor executor;
    private final DenominacaoService denominacaoService;
    private final SecureRandom aleatorio = new SecureRandom();

    public ConexaoAsaasFinanceiroService(AsaasFinanceiroConexaoRepository repository, MongoTemplate mongoTemplate,
                                         AsaasClinicaClient client, CriptografiaAsaasFinanceiro cripto,
                                         AsaasFinanceiroProperties props, RateLimitService rateLimitService,
                                         @Qualifier(ASAAS_FINANCEIRO_CONSULTA_EXECUTOR) Executor executor,
                                         DenominacaoService denominacaoService) {
        this.repository = repository;
        this.denominacaoService = denominacaoService;
        this.mongoTemplate = mongoTemplate;
        this.client = client;
        this.cripto = cripto;
        this.props = props;
        this.rateLimitService = rateLimitService;
        this.executor = executor;
    }

    private org.springframework.context.ApplicationEventPublisher eventos;

    @org.springframework.beans.factory.annotation.Autowired
    void usarEventos(org.springframework.context.ApplicationEventPublisher eventos) {
        this.eventos = eventos;
    }

    // ───────────── status ─────────────

    /** Confirma no Asaas a situação da conta e do município (em paralelo) e guarda o que mudou. */
    public StatusResponse status(User user) {
        exigirGestor(user);
        exigirCriptografia();
        AsaasFinanceiroConexao c = repository.findByClinicaId(user.getClinicaId()).orElse(null);
        if (c == null || !c.conectada()) {
            return resposta(c, false, null);
        }
        Acesso acesso = acesso(c);
        if (acesso == null) {
            return resposta(c, false, AVISO_CHAVE_ILEGIVEL);
        }

        long prazo = prazo();
        CompletableFuture<StatusConta> fStatus = disparar(() -> client.statusConta(acesso));
        CompletableFuture<OpcoesMunicipais> fMunicipio = disparar(() -> client.opcoesMunicipais(acesso));
        Consulta<StatusConta> status = aguardar(fStatus, prazo);
        Consulta<OpcoesMunicipais> municipio = aguardar(fMunicipio, prazo);

        if (status.ok()) {
            c.setContaStatusKyc(status.dados().geral());
        }
        Boolean integrado = municipioIntegrado(municipio);
        if (integrado != null) {
            c.setMunicipioIntegrado(integrado);
        }
        if (status.chaveRecusada() || municipio.chaveInvalida()) {
            c.setSyncStatus(SyncStatusAsaasEnum.ERRO_AUTH);
        } else if (status.ok()) {
            c.setSyncStatus(SyncStatusAsaasEnum.ATIVO);
        }
        if (status.ok() || integrado != null || c.getSyncStatus() == SyncStatusAsaasEnum.ERRO_AUTH) {
            c.setUpdatedAt(LocalDateTime.now());
            try {
                c = repository.save(c);
            } catch (OptimisticLockingFailureException e) {
                // Outra requisição (ex.: desconectar) mudou a conexão agora: vale a versão dela
                return resposta(repository.findByClinicaId(user.getClinicaId()).orElse(null), false, null);
            }
        }
        // Depois do save: a gravação da conexão inteira não pode apagar a lista de eventos recém-atualizada
        if (status.ok()) {
            atualizarEventosDoWebhook(c, acesso);
        }
        String aviso = c.getSyncStatus() == SyncStatusAsaasEnum.ERRO_AUTH ? AVISO_CHAVE_RECUSADA : null;
        return resposta(c, status.ok(), aviso);
    }

    // ───────────── conectar ─────────────

    /**
     * Valida a chave no Asaas, cadastra o webhook do Bokka na conta da clínica e só então grava (cifrado).
     * Se a gravação falhar, o webhook recém-criado é removido.
     */
    public StatusResponse conectar(User user, String apiKeyInformada) {
        exigirGestor(user);
        exigirCriptografia();
        if (props.webhookBaseUrl().isEmpty()) {
            log.warn("asaas-financeiro.webhook-base-url vazio: não dá para cadastrar o webhook das clínicas.");
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, MSG_NAO_CONFIGURADO);
        }
        String apiKey = apiKeyInformada == null ? "" : apiKeyInformada.trim();
        if (apiKey.length() < TAMANHO_MINIMO_CHAVE) {
            throw new CampoInvalidoException("apiKey", MSG_CHAVE_TAMANHO);
        }
        String clinicaId = user.getClinicaId();
        if (!rateLimitService.registrarSePermitido("asaas-financeiro:conectar:clinica:" + clinicaId,
                MAX_CONEXOES_POR_JANELA, JANELA_CONEXOES)) {
            throw new ResponseStatusException(HttpStatus.TOO_MANY_REQUESTS, MSG_LIMITE);
        }
        AsaasFinanceiroConexao atual = repository.findByClinicaId(clinicaId).orElse(null);
        if (atual != null && atual.conectada()) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, MSG_JA_CONECTADA);
        }

        AmbienteAsaasEnum ambiente = props.ambiente();
        Acesso acesso = new Acesso(ambiente, apiKey);

        long prazo = prazo();
        CompletableFuture<StatusConta> fStatus = disparar(() -> client.statusConta(acesso));
        CompletableFuture<AsaasClinicaClient.DadosComerciais> fDados = disparar(() -> client.dadosComerciais(acesso));
        CompletableFuture<OpcoesMunicipais> fMunicipio = disparar(() -> client.opcoesMunicipais(acesso));
        Consulta<StatusConta> status = aguardar(fStatus, prazo);
        if (!status.ok()) {
            fDados.cancel(true);
            fMunicipio.cancel(true);
            if (status.erro().indisponivel()) {
                throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, MSG_ASAAS_FORA);
            }
            throw new CampoInvalidoException("apiKey", msgChaveInvalida(ambiente));
        }
        Consulta<AsaasClinicaClient.DadosComerciais> dados = aguardar(fDados, prazo);
        Consulta<OpcoesMunicipais> municipio = aguardar(fMunicipio, prazo);
        if (!dados.ok()) {
            log.warn("Dados comerciais da conta Asaas da clínica {} indisponíveis: {}", clinicaId, dados.erro().getMessage());
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, MSG_ASAAS_FORA);
        }
        String email = dados.dados().email();
        if (email == null) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, MSG_CONTA_SEM_EMAIL);
        }

        String token = gerarToken();
        String webhookId = criarWebhook(acesso, clinicaId, email, token);

        LocalDateTime agora = LocalDateTime.now();
        AsaasFinanceiroConexao c = atual != null ? atual
                : AsaasFinanceiroConexao.builder().clinicaId(clinicaId).createdAt(agora).build();
        try {
            c.setAmbiente(ambiente);
            c.setApiKeyEncrypted(cripto.cifrar(clinicaId, CAMPO_API_KEY, apiKey));
            c.setApiKeyUltimos4(apiKey.substring(apiKey.length() - 4));
            c.setWebhookIdAsaas(webhookId);
            c.setWebhookTokenEncrypted(cripto.cifrar(clinicaId, CAMPO_WEBHOOK_TOKEN, token));
            c.setWebhookEventos(EVENTOS_WEBHOOK);
            c.setContaNome(dados.dados().nome());
            c.setContaStatusKyc(status.dados().geral());
            c.setMunicipioIntegrado(municipioIntegrado(municipio));
            c.setSyncStatus(SyncStatusAsaasEnum.ATIVO);
            c.setConectadoPorUserId(user.getId());
            c.setConectadoEm(agora);
            c.setDesconectadoPorUserId(null);
            c.setDesconectadoEm(null);
            c.setUpdatedAt(agora);
            c = repository.save(c);
        } catch (DuplicateKeyException | OptimisticLockingFailureException e) {
            removerWebhookSemFalhar(acesso, clinicaId, webhookId);
            throw new ResponseStatusException(HttpStatus.CONFLICT, MSG_JA_CONECTADA);
        } catch (RuntimeException e) {
            removerWebhookSemFalhar(acesso, clinicaId, webhookId);
            throw e;
        }
        log.info("Conta Asaas conectada na clínica {} (ambiente {}).", clinicaId, ambiente);
        return resposta(c, true, null);
    }

    private String criarWebhook(Acesso acesso, String clinicaId, String email, String token) {
        try {
            return client.criarWebhook(acesso, new AsaasClinicaClient.NovoWebhook(NOME_WEBHOOK,
                    props.urlWebhook(clinicaId), email, token, EVENTOS_WEBHOOK));
        } catch (AsaasClinicaApiException e) {
            if (e.indisponivel()) {
                throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, MSG_ASAAS_FORA);
            }
            if (e.chaveRecusada()) {
                throw new CampoInvalidoException("apiKey", msgChaveInvalida(acesso.ambiente()));
            }
            log.warn("Asaas recusou o webhook da clínica {}: {}", clinicaId, e.getMessage());
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, MSG_WEBHOOK_RECUSADO);
        }
    }

    private void removerWebhookSemFalhar(Acesso acesso, String clinicaId, String webhookId) {
        try {
            client.removerWebhook(acesso, webhookId);
        } catch (RuntimeException e) {
            log.warn("Webhook órfão no Asaas da clínica {} (id {}): {}", clinicaId, webhookId, e.getMessage());
        }
    }

    // ───────────── desconectar ─────────────

    /**
     * Remove o webhook no Asaas e apaga os segredos daqui. Asaas fora do ar: 503 e nada muda. Chave recusada pelo
     * Asaas: apaga daqui mesmo assim e avisa para remover o webhook no painel. Sem conexão: responde a situação atual.
     */
    public StatusResponse desconectar(User user) {
        exigirGestor(user);
        exigirCriptografia();
        String clinicaId = user.getClinicaId();
        AsaasFinanceiroConexao c = repository.findByClinicaId(clinicaId).orElse(null);
        if (c == null || !c.conectada()) {
            return resposta(c, false, null);
        }

        String aviso = null;
        if (c.getWebhookIdAsaas() != null) {
            Acesso acesso = acesso(c);
            if (acesso == null) {
                aviso = AVISO_REMOVER_WEBHOOK;
            } else {
                try {
                    client.removerWebhook(acesso, c.getWebhookIdAsaas());
                } catch (AsaasClinicaApiException e) {
                    if (e.indisponivel()) {
                        throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, MSG_ASAAS_FORA);
                    }
                    if (!e.naoEncontrado()) {
                        log.warn("Asaas não removeu o webhook da clínica {}: {}", clinicaId, e.getMessage());
                        aviso = AVISO_REMOVER_WEBHOOK;
                    }
                }
            }
        }

        // Atualização direta (sem a trava de versão): uma consulta de status em paralelo não pode impedir o apagamento
        LocalDateTime agora = LocalDateTime.now();
        mongoTemplate.updateFirst(Query.query(Criteria.where("clinicaId").is(clinicaId)),
                new Update().unset("apiKeyEncrypted").unset("webhookTokenEncrypted").unset("webhookIdAsaas")
                        .unset("webhookEventos")
                        .set("syncStatus", SyncStatusAsaasEnum.DESCONECTADO)
                        .set("desconectadoPorUserId", user.getId())
                        .set("desconectadoEm", agora)
                        .set("updatedAt", agora)
                        .inc("versao", 1),
                AsaasFinanceiroConexao.class);
        log.info("Conta Asaas desconectada na clínica {}.", clinicaId);
        return resposta(repository.findByClinicaId(clinicaId).orElse(null), false, aviso);
    }

    // ───────────── uso da conexão pelas cobranças ─────────────

    static String msgSemConexao(DenominacaoEnum termo) {
        return "Conecte a conta Asaas " + termo.da() + " antes de gerar cobranças pelo Asaas.";
    }

    /** O termo da mensagem de "sem conexão", ou nulo se o motivo for outro (chave recusada, servidor sem chave). */
    static DenominacaoEnum termoSemConexao(String motivo) {
        for (DenominacaoEnum termo : DenominacaoEnum.values()) {
            if (msgSemConexao(termo).equals(motivo)) {
                return termo;
            }
        }
        return null;
    }

    static String msgSoGestor(DenominacaoEnum termo) {
        return "Somente o proprietário ou sócio pode gerenciar a conta Asaas " + termo.da() + ".";
    }

    /** Chave decifrada da conexão ativa. O toString não mostra a chave. */
    public record ConexaoAtiva(Acesso acesso, LocalDateTime conectadoEm) {
        @Override
        public String toString() {
            return "ConexaoAtiva[" + acesso + "]";
        }
    }

    /**
     * Para gerar cobrança: 409 sem conexão ou com a chave recusada pelo Asaas (com a orientação), 503 se o servidor
     * estiver sem a chave de criptografia.
     */
    public ConexaoAtiva conexaoAtiva(String clinicaId) {
        AsaasFinanceiroConexao c = repository.findByClinicaId(clinicaId).orElse(null);
        if (c == null || !c.conectada()) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, msgSemConexao(denominacaoService.daClinica(clinicaId)));
        }
        if (c.getSyncStatus() == SyncStatusAsaasEnum.ERRO_AUTH) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, AVISO_CHAVE_RECUSADA);
        }
        exigirCriptografia();
        Acesso acesso = acesso(c);
        if (acesso == null) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, AVISO_CHAVE_ILEGIVEL);
        }
        return new ConexaoAtiva(acesso, c.getConectadoEm());
    }

    /** Igual a conexaoAtiva, mas sem erro: vazio quando não dá para falar com o Asaas da clínica agora. */
    public java.util.Optional<ConexaoAtiva> conexaoAtivaSeHouver(String clinicaId) {
        try {
            return java.util.Optional.of(conexaoAtiva(clinicaId));
        } catch (ResponseStatusException e) {
            return java.util.Optional.empty();
        }
    }

    /** O Asaas recusou a chave numa chamada qualquer: a conexão passa a ERRO_AUTH e a tela pede uma chave nova. */
    public void marcarChaveRecusada(String clinicaId) {
        try {
            marcarErroAuth(clinicaId);
        } finally {
            if (eventos != null) {
                eventos.publishEvent(new ChaveAsaasRecusadaEvento(clinicaId));
            }
        }
    }

    private void marcarErroAuth(String clinicaId) {
        mongoTemplate.updateFirst(Query.query(Criteria.where("clinicaId").is(clinicaId)
                        .and("syncStatus").is(SyncStatusAsaasEnum.ATIVO)),
                new Update().set("syncStatus", SyncStatusAsaasEnum.ERRO_AUTH).set("updatedAt", LocalDateTime.now())
                        .inc("versao", 1),
                AsaasFinanceiroConexao.class);
        log.warn("Asaas recusou a chave da clínica {}: conexão marcada como ERRO_AUTH.", clinicaId);
    }

    // ───────────── webhook ─────────────

    /** Para quem vai gerar cobrança: garante, sem esperar, que o webhook da clínica assina todos os eventos tratados. */
    public void atualizarEventosDoWebhook(String clinicaId) {
        AsaasFinanceiroConexao c = repository.findByClinicaId(clinicaId).orElse(null);
        Acesso acesso = c == null || !c.conectada() || eventosEmDia(c) ? null : acesso(c);
        if (acesso != null) {
            atualizarEventosDoWebhook(c, acesso);
        }
    }

    /**
     * Clínica conectada antes de o Bokka tratar um evento novo: o webhook dela no Asaas não o assina, e ele nunca
     * chegaria. Em segundo plano; se falhar, a próxima consulta de status ou cobrança tenta de novo.
     */
    private void atualizarEventosDoWebhook(AsaasFinanceiroConexao c, Acesso acesso) {
        if (eventosEmDia(c)) {
            return;
        }
        String clinicaId = c.getClinicaId();
        String webhookId = c.getWebhookIdAsaas();
        String tokenCifrado = c.getWebhookTokenEncrypted();
        disparar(() -> {
            try {
                client.atualizarEventosWebhook(acesso, webhookId, cripto.decifrar(clinicaId, CAMPO_WEBHOOK_TOKEN, tokenCifrado),
                        EVENTOS_WEBHOOK);
                // Só se ainda for o mesmo webhook (a clínica pode ter desconectado ou trocado de conta no meio)
                mongoTemplate.updateFirst(Query.query(Criteria.where("clinicaId").is(clinicaId).and("webhookIdAsaas").is(webhookId)),
                        new Update().set("webhookEventos", EVENTOS_WEBHOOK), AsaasFinanceiroConexao.class);
                log.info("Eventos do webhook Asaas da clínica {} atualizados.", clinicaId);
            } catch (AsaasClinicaApiException e) {
                // Só o status: a mensagem de recusa poderia repetir o que foi enviado, e o token vai no corpo
                log.warn("Eventos do webhook Asaas da clínica {} não atualizados: HTTP {}", clinicaId, e.status());
            } catch (RuntimeException e) {
                log.warn("Eventos do webhook Asaas da clínica {} não atualizados: {}", clinicaId, e.getClass().getSimpleName());
            }
            return null;
        });
    }

    private static boolean eventosEmDia(AsaasFinanceiroConexao c) {
        return c.getWebhookIdAsaas() == null || c.getWebhookTokenEncrypted() == null
                || (c.getWebhookEventos() != null && c.getWebhookEventos().containsAll(EVENTOS_WEBHOOK));
    }

    public boolean webhookDisponivel() {
        return cripto.disponivel();
    }

    /** Token do cabeçalho igual ao cadastrado para a clínica (comparação em tempo constante). */
    public boolean webhookAutentico(String clinicaId, String tokenRecebido) {
        if (clinicaId == null || tokenRecebido == null || tokenRecebido.isBlank()) {
            return false;
        }
        AsaasFinanceiroConexao c = repository.findByClinicaId(clinicaId).orElse(null);
        if (c == null || !c.conectada() || c.getWebhookTokenEncrypted() == null) {
            return false;
        }
        String esperado;
        try {
            esperado = cripto.decifrar(clinicaId, CAMPO_WEBHOOK_TOKEN, c.getWebhookTokenEncrypted());
        } catch (IllegalStateException e) {
            log.error("Token do webhook Asaas ilegível na clínica {}.", clinicaId);
            return false;
        }
        return MessageDigest.isEqual(esperado.getBytes(StandardCharsets.UTF_8),
                tokenRecebido.getBytes(StandardCharsets.UTF_8));
    }

    // ───────────── apoio ─────────────

    private Acesso acesso(AsaasFinanceiroConexao c) {
        try {
            return new Acesso(c.getAmbiente(), cripto.decifrar(c.getClinicaId(), CAMPO_API_KEY, c.getApiKeyEncrypted()));
        } catch (IllegalStateException | IllegalArgumentException e) {
            log.error("Chave Asaas ilegível na clínica {}: {}", c.getClinicaId(), e.getClass().getSimpleName());
            return null;
        }
    }

    /** true = o Asaas devolveu as exigências do município; false = recusou; nulo = não deu para saber agora. */
    private static Boolean municipioIntegrado(Consulta<OpcoesMunicipais> municipio) {
        if (municipio.ok()) {
            return true;
        }
        return municipio.recusadaPeloAsaas() ? false : null;
    }

    private long prazo() {
        return System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(props.consultaTimeoutMs());
    }

    private <T> CompletableFuture<T> disparar(Supplier<T> chamada) {
        try {
            return CompletableFuture.supplyAsync(chamada, executor);
        } catch (RejectedExecutionException e) {
            return CompletableFuture.failedFuture(new AsaasClinicaApiException("Fila de consultas ao Asaas cheia.", null));
        }
    }

    private <T> Consulta<T> aguardar(CompletableFuture<T> futuro, long prazo) {
        try {
            return new Consulta<>(futuro.get(Math.max(0, prazo - System.nanoTime()), TimeUnit.NANOSECONDS), null);
        } catch (TimeoutException e) {
            futuro.cancel(true);
            return new Consulta<>(null, new AsaasClinicaApiException("Tempo esgotado na consulta ao Asaas.", null));
        } catch (ExecutionException e) {
            if (e.getCause() instanceof AsaasClinicaApiException erro) {
                return new Consulta<>(null, erro);
            }
            log.warn("Erro inesperado na consulta ao Asaas: {}", e.getCause() == null ? "?" : e.getCause().getClass().getSimpleName());
            return new Consulta<>(null, new AsaasClinicaApiException("Erro inesperado na consulta ao Asaas.", null));
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            futuro.cancel(true);
            return new Consulta<>(null, new AsaasClinicaApiException("Consulta ao Asaas interrompida.", null));
        }
    }

    /** 64 caracteres hexadecimais aleatórios (32 bytes): sem espaços, sem sequência previsível. */
    private String gerarToken() {
        byte[] bytes = new byte[32];
        aleatorio.nextBytes(bytes);
        return HexFormat.of().formatHex(bytes);
    }

    private StatusResponse resposta(AsaasFinanceiroConexao c, boolean asaasRespondeu, String aviso) {
        if (c == null) {
            return new StatusResponse(false, props.ambiente(), null, null, null, null, SyncStatusAsaasEnum.DESCONECTADO,
                    null, null, false, aviso);
        }
        return new StatusResponse(c.conectada(), c.getAmbiente(), c.getApiKeyUltimos4(), c.getContaNome(),
                c.getContaStatusKyc(), c.getMunicipioIntegrado(), c.getSyncStatus(), c.getConectadoEm(),
                c.getDesconectadoEm(), asaasRespondeu, aviso);
    }

    static String msgChaveInvalida(AmbienteAsaasEnum ambiente) {
        return "Chave de API recusada pelo Asaas. Confira se copiou a chave inteira e se ela é da conta de "
                + (ambiente == AmbienteAsaasEnum.PRODUCAO ? "produção" : "sandbox (testes)") + ".";
    }

    private void exigirGestor(User user) {
        if (!user.temAcessoTotal()) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, msgSoGestor(denominacaoService.daClinica(user.getClinicaId())));
        }
    }

    private void exigirCriptografia() {
        if (!cripto.disponivel()) {
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, MSG_NAO_CONFIGURADO);
        }
    }
}
