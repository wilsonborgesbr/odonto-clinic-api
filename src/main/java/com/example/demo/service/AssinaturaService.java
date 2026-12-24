package com.example.demo.service;

import com.example.demo.asaas.AsaasApiException;
import com.example.demo.asaas.AsaasClient;
import com.example.demo.config.AsaasAsyncConfig;
import com.example.demo.dto.AssinaturaDTOs.AssinarRequest;
import com.example.demo.dto.AssinaturaDTOs.Boleto;
import com.example.demo.dto.AssinaturaDTOs.CheckoutResponse;
import com.example.demo.dto.AssinaturaDTOs.DadosPagamentoResponse;
import com.example.demo.dto.AssinaturaDTOs.FaturaResponse;
import com.example.demo.dto.AssinaturaDTOs.Pix;
import com.example.demo.dto.AssinaturaDTOs.PlanoResponse;
import com.example.demo.dto.AssinaturaDTOs.ResumoResponse;
import com.example.demo.enums.CicloAssinaturaEnum;
import com.example.demo.enums.PlanoEnum;
import com.example.demo.enums.StatusAssinaturaEnum;
import com.example.demo.exception.CampoInvalidoException;
import com.example.demo.model.AsaasCobranca;
import com.example.demo.model.Assinatura;
import com.example.demo.model.Assinatura.CheckoutPendente;
import com.example.demo.model.Assinatura.DadosFaturamento;
import com.example.demo.model.User;
import com.example.demo.repository.AsaasCobrancaRepository;
import com.example.demo.repository.AssinaturaRepository;
import com.example.demo.util.FormatadorTexto;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;
import com.example.demo.enums.TipoPessoaEnum;
import com.example.demo.model.Clinica;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Executor;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.function.Consumer;
import java.util.function.Supplier;

/** Assinatura do Bokka pela clínica: teste grátis, contratação pela fatura do Asaas e cancelamento. */
@Service
public class AssinaturaService {

    private static final Logger log = LoggerFactory.getLogger(AssinaturaService.class);

    static final String MSG_SO_GESTOR = "Somente o proprietário ou sócio pode gerenciar a assinatura.";
    static final String MSG_INDISPONIVEL = "O serviço de pagamento está indisponível no momento. Tente novamente em alguns minutos.";
    static final String MSG_DADOS_RECUSADOS = "O Asaas recusou os dados de faturamento. Confira nome, CPF/CNPJ, e-mail e telefone.";
    static final String MSG_CPF_CNPJ = "CPF ou CNPJ inválido. Verifique os números digitados.";
    static final String MSG_TELEFONE = "Telefone inválido. Informe o DDD e o número.";
    static final String MSG_NADA_A_CANCELAR = "Não há assinatura paga para cancelar.";
    static final String MSG_FATURA_NAO_ENCONTRADA = "Fatura não encontrada.";
    static final String MSG_FATURA_FECHADA = "Esta fatura não está mais em aberto. Atualize a página para ver a situação atual.";
    private static final int TENTATIVAS = 5;
    private static final String CARTAO = "CREDIT_CARD";

    @Autowired
    private DenominacaoService denominacaoService;

    @Autowired
    private AssinaturaRepository assinaturaRepository;
    @Autowired
    private AsaasCobrancaRepository cobrancaRepository;
    @Autowired
    private AsaasClient asaasClient;
    @Autowired
    private PlanoLimiteService planoLimiteService;
    @Autowired
    private RelogioAssinatura relogio;
    @Autowired
    private MongoTemplate mongoTemplate;
    @Autowired
    @Qualifier(AsaasAsyncConfig.ASAAS_CONSULTA_EXECUTOR)
    private Executor consultaExecutor;
    /** Pix e boleto juntos, em paralelo: abaixo dos 30 s em que o frontend desiste da requisição. */
    @Value("${asaas.consulta-timeout-ms:22000}")
    private long consultaTimeoutMs;

    /** Contratar e cancelar falam com o Asaas: uma operação por clínica de cada vez (o clique duplo espera e reaproveita). */
    private final Map<String, Object> travas = new ConcurrentHashMap<>();

    // ───────────── leitura ─────────────

    /** Clínica sem documento (legado anterior à cobrança) é cortesia: nunca é bloqueada de surpresa. */
    public Assinatura vigente(String clinicaId) {
        return assinaturaRepository.findByClinicaId(clinicaId).orElseGet(() -> Assinatura.cortesia(clinicaId));
    }

    public ResumoResponse resumo(User user) {
        Assinatura a = vigente(user.getClinicaId());
        LocalDate hoje = relogio.hoje();
        StatusAssinaturaEnum efetivo = a.statusEfetivo(hoje);
        Long diasTrial = efetivo == StatusAssinaturaEnum.TRIAL ? ChronoUnit.DAYS.between(hoje, a.getTrialFim()) : null;
        Long diasCarencia = efetivo == StatusAssinaturaEnum.INADIMPLENTE && a.getAtrasadoDesde() != null
                ? ChronoUnit.DAYS.between(hoje, a.getAtrasadoDesde().plusDays(Assinatura.DIAS_CARENCIA)) : null;
        boolean gestor = user.temAcessoTotal();
        return new ResumoResponse(efetivo, efetivo.bloqueiaAcesso(), a.getPlano(), a.getCiclo(), a.getTrialFim(), diasTrial,
                a.getAcessoPagoAte(), a.getAtrasadoDesde(), diasCarencia, a.getProximoVencimento(),
                gestor ? a.getUltimaInvoiceUrl() : null, gestor);
    }

    public List<PlanoResponse> planos() {
        return Arrays.stream(PlanoEnum.values()).map(PlanoResponse::de).toList();
    }

    public Page<FaturaResponse> faturas(User user, Pageable pageable) {
        exigirGestor(user);
        return cobrancaRepository.findByClinicaIdOrderByDueDateDesc(user.getClinicaId(), pageable).map(FaturaResponse::de);
    }

    /**
     * Pix e boleto de uma fatura em aberto, para pagar dentro do Bokka, consultados em paralelo no Asaas. Forma que o
     * Asaas não oferece, ou que falhou enquanto a outra veio, vem nula (o cartão segue sempre pelo {@code invoiceUrl}).
     * 503 só quando nenhuma das duas veio e ao menos uma falhou por indisponibilidade.
     */
    public DadosPagamentoResponse dadosParaPagar(User user, String paymentId) {
        exigirGestor(user);
        AsaasCobranca c = cobrancaRepository.findByClinicaIdAndAsaasPaymentId(user.getClinicaId(), paymentId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, MSG_FATURA_NAO_ENCONTRADA));
        if (!c.emAberto()) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, MSG_FATURA_FECHADA);
        }
        if (CARTAO.equals(c.getBillingType())) {
            return dadosPagamento(c, null, null);
        }

        long prazo = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(consultaTimeoutMs);
        CompletableFuture<Forma<AsaasClient.PixQrCode>> pixPendente =
                consultar("Pix", paymentId, () -> asaasClient.pixQrCode(paymentId));
        CompletableFuture<Forma<AsaasClient.LinhaDigitavel>> boletoPendente =
                consultar("boleto", paymentId, () -> asaasClient.linhaDigitavel(paymentId));
        Forma<AsaasClient.PixQrCode> pix = aguardar(pixPendente, "Pix", paymentId, prazo);
        Forma<AsaasClient.LinhaDigitavel> boleto = aguardar(boletoPendente, "boleto", paymentId, prazo);

        // As duas consultas com 404: a cobrança já foi removida no Asaas e o webhook ainda não chegou
        if (pix.situacao() == Situacao.REMOVIDA && boleto.situacao() == Situacao.REMOVIDA) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, MSG_FATURA_FECHADA);
        }
        if (pix.dados() == null && boleto.dados() == null
                && (pix.situacao() == Situacao.INDISPONIVEL || boleto.situacao() == Situacao.INDISPONIVEL)) {
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, MSG_INDISPONIVEL);
        }
        return dadosPagamento(c, pix.dados(), boleto.dados());
    }

    private static DadosPagamentoResponse dadosPagamento(AsaasCobranca c, AsaasClient.PixQrCode p, AsaasClient.LinhaDigitavel b) {
        return new DadosPagamentoResponse(c.getAsaasPaymentId(), c.getValor(), c.getStatus(), c.getDueDate(), c.getInvoiceUrl(),
                p == null ? null : new Pix(p.encodedImage(), p.payload(), p.expirationDate()),
                b == null ? null : new Boleto(b.identificationField(), b.barCode(), b.nossoNumero(), c.getBankSlipUrl()));
    }

    private enum Situacao { OK, RECUSADA, REMOVIDA, INDISPONIVEL }

    private record Forma<T>(T dados, Situacao situacao) {
        static <T> Forma<T> indisponivel() {
            return new Forma<>(null, Situacao.INDISPONIVEL);
        }
    }

    private <T> CompletableFuture<Forma<T>> consultar(String forma, String paymentId, Supplier<T> chamada) {
        try {
            return CompletableFuture.supplyAsync(() -> classificar(forma, paymentId, chamada), consultaExecutor);
        } catch (RejectedExecutionException e) {
            log.warn("Fila de consultas ao Asaas cheia; {} da cobrança {} não consultado.", forma, paymentId);
            return CompletableFuture.completedFuture(Forma.indisponivel());
        }
    }

    /** Recusa do Asaas para aquela forma: RECUSADA (404: REMOVIDA). Comunicação, erro dele, chave recusada ou 429: INDISPONIVEL. */
    private <T> Forma<T> classificar(String forma, String paymentId, Supplier<T> chamada) {
        try {
            return new Forma<>(chamada.get(), Situacao.OK);
        } catch (AsaasApiException e) {
            int status = e.status();
            if (status == 0 || status >= 500 || status == 401 || status == 403 || status == 429) {
                log.warn("Asaas indisponível ao buscar {} da cobrança {}: {}", forma, paymentId, e.getMessage());
                return Forma.indisponivel();
            }
            log.info("Asaas sem {} para a cobrança {}: {}", forma, paymentId, e.getMessage());
            return new Forma<>(null, e.naoEncontrado() ? Situacao.REMOVIDA : Situacao.RECUSADA);
        } catch (RuntimeException e) {
            log.warn("Falha inesperada ao buscar {} da cobrança {} no Asaas: {}", forma, paymentId, e.getClass().getSimpleName());
            return Forma.indisponivel();
        }
    }

    private <T> Forma<T> aguardar(CompletableFuture<Forma<T>> pendente, String forma, String paymentId, long prazoNanos) {
        try {
            return pendente.get(Math.max(0, prazoNanos - System.nanoTime()), TimeUnit.NANOSECONDS);
        } catch (TimeoutException e) {
            pendente.cancel(true);
            log.warn("Asaas não respondeu a tempo ao buscar {} da cobrança {}.", forma, paymentId);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } catch (ExecutionException e) {
            log.warn("Falha ao buscar {} da cobrança {} no Asaas.", forma, paymentId);
        }
        return Forma.indisponivel();
    }

    // ───────────── cadastro da clínica ─────────────

    /** Teste grátis de 7 dias, sem nada no Asaas. Sobrescreve a cortesia que a migração possa ter gravado na corrida. */
    public void iniciarTrial(String clinicaId) {
        LocalDate hoje = relogio.hoje();
        Update update = new Update()
                .set("status", StatusAssinaturaEnum.TRIAL)
                .set("trialInicio", hoje)
                .set("trialFim", hoje.plusDays(Assinatura.DIAS_TRIAL))
                .set("updatedAt", relogio.agora())
                .setOnInsert("createdAt", relogio.agora())
                .inc("version", 1);
        mongoTemplate.upsert(Query.query(Criteria.where("clinicaId").is(clinicaId)), update, Assinatura.class);
    }

    // ───────────── contratação ─────────────

    public record Checkout(CheckoutResponse resposta, boolean novo) {}

    public Checkout assinar(User ator, AssinarRequest pedido) {
        exigirGestor(ator);
        String clinicaId = ator.getClinicaId();
        DadosFaturamento dados = dadosFaturamento(pedido);
        PlanoEnum plano = pedido.plano();
        CicloAssinaturaEnum ciclo = pedido.ciclo();

        synchronized (trava(clinicaId)) {
            Assinatura atual = garantirDocumento(clinicaId);
            LocalDate hoje = relogio.hoje();
            CheckoutPendente pendente = atual.getAssinaturaPendenteTroca();

            if (pendente != null && pendente.getPlano() == plano && pendente.getCiclo() == ciclo
                    && dados.equals(atual.getDadosFaturamento()) && pendente.getInvoiceUrl() != null
                    && pendente.getCriadaEm() != null && pendente.getVencimento() != null && !hoje.isAfter(pendente.getVencimento())) {
                return new Checkout(resposta(pendente), false);
            }
            if (atual.statusEfetivo(hoje) == StatusAssinaturaEnum.ATIVA && atual.getPlano() == plano && atual.getCiclo() == ciclo) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                        denominacaoService.daClinica(clinicaId).aMaiusculo() + " já está no plano " + plano.nome() + " (" + ciclo.rotulo().toLowerCase(Locale.ROOT) + ").");
            }
            planoLimiteService.validarMudancaDePlano(clinicaId, plano);
            if (!asaasClient.habilitado()) {
                throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, MSG_INDISPONIVEL);
            }

            try {
                if (pendente != null) {
                    // A fatura antiga não pode continuar pagável depois de trocada por outra
                    asaasClient.removerAssinatura(pendente.getAsaasSubscriptionId());
                    String antiga = pendente.getAsaasSubscriptionId();
                    alterar(clinicaId, a -> {
                        if (a.getAssinaturaPendenteTroca() != null
                                && antiga.equals(a.getAssinaturaPendenteTroca().getAsaasSubscriptionId())) {
                            a.setAssinaturaPendenteTroca(null);
                        }
                    });
                }
                String customerId = garantirCliente(atual, dados);
                preencherClinica(clinicaId, dados);
                return new Checkout(abrirCheckout(clinicaId, customerId, plano, ciclo, hoje), true);
            } catch (AsaasApiException e) {
                log.warn("Contratação recusada pelo Asaas (clínica {}): {}", clinicaId, e.getMessage());
                throw new ResponseStatusException(e.dadosRecusados() ? HttpStatus.BAD_REQUEST : HttpStatus.SERVICE_UNAVAILABLE,
                        e.dadosRecusados() ? MSG_DADOS_RECUSADOS : MSG_INDISPONIVEL);
            }
        }
    }

    /**
     * Completa a clínica com os dados aceitos pelo Asaas, só onde estão vazios: documento (se não houver CPF nem CNPJ),
     * telefone e e-mail de contato. Nunca sobrescreve; falha aqui não impede a contratação.
     */
    private void preencherClinica(String clinicaId, DadosFaturamento dados) {
        try {
            String doc = dados.getCpfCnpj();
            boolean pf = doc.length() == 11;
            mongoTemplate.updateFirst(Query.query(Criteria.where("id").is(clinicaId)
                            .and("cpf").in(null, "").and("cnpj").in(null, "")),
                    new Update().set(pf ? "cpf" : "cnpj", pf ? FormatadorTexto.cpf(doc) : FormatadorTexto.cnpj(doc))
                            .set("tipoPessoa", pf ? TipoPessoaEnum.PF : TipoPessoaEnum.PJ),
                    Clinica.class);
            if (dados.getTelefone() != null) {
                mongoTemplate.updateFirst(Query.query(Criteria.where("id").is(clinicaId).and("telefone").in(null, "")),
                        new Update().set("telefone", FormatadorTexto.telefoneCentral(dados.getTelefone(), "Telefone")), Clinica.class);
            }
            mongoTemplate.updateFirst(Query.query(Criteria.where("id").is(clinicaId).and("emailContato").in(null, "")),
                    new Update().set("emailContato", dados.getEmail()), Clinica.class);
        } catch (RuntimeException e) {
            log.warn("Não foi possível completar os dados da clínica {} após a contratação: {}", clinicaId, e.getClass().getSimpleName());
        }
    }

    private String garantirCliente(Assinatura atual, DadosFaturamento dados) {
        String clinicaId = atual.getClinicaId();
        AsaasClient.Cliente cliente = new AsaasClient.Cliente(dados.getNome(), dados.getCpfCnpj(), dados.getEmail(),
                dados.getTelefone(), clinicaId);
        String customerId = atual.getAsaasCustomerId();
        if (customerId == null) {
            String criado = asaasClient.criarCliente(cliente);
            alterar(clinicaId, a -> {
                a.setAsaasCustomerId(criado);
                a.setDadosFaturamento(dados);
            });
            return criado;
        }
        if (!dados.equals(atual.getDadosFaturamento())) {
            asaasClient.atualizarCliente(customerId, cliente);
            alterar(clinicaId, a -> a.setDadosFaturamento(dados));
        }
        return customerId;
    }

    private CheckoutResponse abrirCheckout(String clinicaId, String customerId, PlanoEnum plano, CicloAssinaturaEnum ciclo,
                                           LocalDate hoje) {
        String subscriptionId = asaasClient.criarAssinatura(new AsaasClient.NovaAssinatura(customerId, plano.valor(ciclo), hoje,
                ciclo.cicloAsaas(), "Bokka — Plano " + plano.nome() + " (" + ciclo.rotulo() + ")",
                "clinica:" + clinicaId + ":" + plano.name() + ":" + ciclo.name()));
        try {
            AsaasClient.Cobranca cobranca = asaasClient.primeiraCobranca(subscriptionId)
                    .filter(c -> c.id() != null && c.invoiceUrl() != null)
                    .orElseThrow(() -> new AsaasApiException("Assinatura criada sem cobrança no Asaas.", null));
            CheckoutPendente pendente = CheckoutPendente.builder()
                    .asaasSubscriptionId(subscriptionId)
                    .plano(plano)
                    .ciclo(ciclo)
                    .asaasPaymentId(cobranca.id())
                    .invoiceUrl(cobranca.invoiceUrl())
                    .valor(plano.valor(ciclo))
                    .vencimento(cobranca.vencimento() != null ? cobranca.vencimento() : hoje)
                    .criadaEm(relogio.agora())
                    .build();
            alterar(clinicaId, a -> a.setAssinaturaPendenteTroca(pendente));
            registrarCobrancaPendente(clinicaId, subscriptionId, plano, ciclo, cobranca);
            return resposta(pendente);
        } catch (RuntimeException e) {
            removerSemFalhar(subscriptionId);
            throw e;
        }
    }

    private void registrarCobrancaPendente(String clinicaId, String subscriptionId, PlanoEnum plano, CicloAssinaturaEnum ciclo,
                                           AsaasClient.Cobranca c) {
        try {
            cobrancaRepository.insert(AsaasCobranca.builder()
                    .clinicaId(clinicaId)
                    .asaasPaymentId(c.id())
                    .asaasSubscriptionId(subscriptionId)
                    .plano(plano)
                    .ciclo(ciclo)
                    .valor(c.valor() != null ? c.valor() : plano.valor(ciclo))
                    .status(c.status() != null ? c.status() : AsaasCobranca.PENDING)
                    .billingType(c.billingType())
                    .dueDate(c.vencimento())
                    .invoiceUrl(c.invoiceUrl())
                    .bankSlipUrl(c.bankSlipUrl())
                    .createdAt(relogio.agora())
                    .updatedAt(relogio.agora())
                    .build());
        } catch (DuplicateKeyException e) {
            // O webhook PAYMENT_CREATED chegou antes, quando o checkout ainda não estava gravado: completa plano e ciclo
            completarPlanoECiclo(c.id(), plano, ciclo);
        }
    }

    private void completarPlanoECiclo(String paymentId, PlanoEnum plano, CicloAssinaturaEnum ciclo) {
        for (int tentativa = 1; tentativa <= TENTATIVAS; tentativa++) {
            AsaasCobranca existente = cobrancaRepository.findByAsaasPaymentId(paymentId).orElse(null);
            if (existente == null || (existente.getPlano() != null && existente.getCiclo() != null)) {
                return;
            }
            if (existente.getPlano() == null) existente.setPlano(plano);
            if (existente.getCiclo() == null) existente.setCiclo(ciclo);
            existente.setUpdatedAt(relogio.agora());
            try {
                cobrancaRepository.save(existente);
                return;
            } catch (OptimisticLockingFailureException ignorada) {
                // outro evento gravou a cobrança no meio: lê de novo
            }
        }
    }

    private void removerSemFalhar(String subscriptionId) {
        try {
            asaasClient.removerAssinatura(subscriptionId);
        } catch (RuntimeException e) {
            log.error("Assinatura {} ficou aberta no Asaas sem registro no Bokka: remover pelo painel. {}", subscriptionId, e.getMessage());
        }
    }

    // ───────────── cancelamento ─────────────

    public ResumoResponse cancelar(User ator) {
        exigirGestor(ator);
        String clinicaId = ator.getClinicaId();
        synchronized (trava(clinicaId)) {
            Assinatura atual = assinaturaRepository.findByClinicaId(clinicaId)
                    .orElseThrow(() -> new ResponseStatusException(HttpStatus.BAD_REQUEST, MSG_NADA_A_CANCELAR));
            CheckoutPendente pendente = atual.getAssinaturaPendenteTroca();
            String vigente = atual.getAsaasSubscriptionId();
            boolean jaCancelada = atual.getStatus() == StatusAssinaturaEnum.CANCELAMENTO_AGENDADO
                    || atual.getStatus() == StatusAssinaturaEnum.CANCELADA;
            if (pendente == null && (vigente == null || jaCancelada)) {
                if (jaCancelada) {
                    return resumo(ator);
                }
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, MSG_NADA_A_CANCELAR);
            }
            try {
                if (pendente != null) {
                    asaasClient.removerAssinatura(pendente.getAsaasSubscriptionId());
                }
                if (vigente != null && !jaCancelada) {
                    asaasClient.removerAssinatura(vigente);
                }
            } catch (AsaasApiException e) {
                log.warn("Cancelamento falhou no Asaas (clínica {}): {}", clinicaId, e.getMessage());
                throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, MSG_INDISPONIVEL);
            }
            LocalDate hoje = relogio.hoje();
            alterar(clinicaId, a -> {
                a.setAssinaturaPendenteTroca(null);
                if (a.getAsaasSubscriptionId() != null && a.getStatus() != StatusAssinaturaEnum.CANCELAMENTO_AGENDADO
                        && a.getStatus() != StatusAssinaturaEnum.CANCELADA) {
                    encerrar(a, hoje, relogio);
                }
            });
            return resumo(ator);
        }
    }

    /**
     * Mantém o acesso até o fim do período já pago; sem período pago, encerra na hora. Sem assinatura no Asaas não há
     * próximo vencimento nem fatura a pagar.
     */
    static void encerrar(Assinatura a, LocalDate hoje, RelogioAssinatura relogio) {
        a.setProximoVencimento(null);
        a.setUltimaInvoiceUrl(null);
        a.setAtrasadoDesde(null);
        if (a.getAcessoPagoAte() != null && !hoje.isAfter(a.getAcessoPagoAte())) {
            a.setStatus(StatusAssinaturaEnum.CANCELAMENTO_AGENDADO);
            a.setCancelamentoAgendadoEm(relogio.agora());
        } else {
            a.setStatus(StatusAssinaturaEnum.CANCELADA);
        }
    }

    // ───────────── infraestrutura ─────────────

    private static void exigirGestor(User user) {
        if (!user.temAcessoTotal()) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, MSG_SO_GESTOR);
        }
    }

    private Object trava(String clinicaId) {
        return travas.computeIfAbsent(clinicaId, k -> new Object());
    }

    private Assinatura garantirDocumento(String clinicaId) {
        Optional<Assinatura> existente = assinaturaRepository.findByClinicaId(clinicaId);
        if (existente.isPresent()) {
            return existente.get();
        }
        try {
            Assinatura nova = Assinatura.cortesia(clinicaId);
            nova.setCreatedAt(relogio.agora());
            nova.setUpdatedAt(relogio.agora());
            return assinaturaRepository.insert(nova);
        } catch (DuplicateKeyException e) {
            return assinaturaRepository.findByClinicaId(clinicaId).orElseThrow(() -> e);
        }
    }

    /** Lê, aplica e grava com controle de versão; se outra gravação passou na frente, aplica de novo sobre a nova. */
    Assinatura alterar(String clinicaId, Consumer<Assinatura> mudanca) {
        for (int tentativa = 1; ; tentativa++) {
            Assinatura a = garantirDocumento(clinicaId);
            mudanca.accept(a);
            a.setUpdatedAt(relogio.agora());
            try {
                return assinaturaRepository.save(a);
            } catch (OptimisticLockingFailureException e) {
                if (tentativa >= TENTATIVAS) {
                    throw e;
                }
            }
        }
    }

    private static CheckoutResponse resposta(CheckoutPendente p) {
        return new CheckoutResponse(p.getAsaasSubscriptionId(), p.getAsaasPaymentId(), p.getInvoiceUrl(), p.getValor(),
                p.getVencimento(), p.getPlano(), p.getCiclo());
    }

    private static DadosFaturamento dadosFaturamento(AssinarRequest pedido) {
        String documento = pedido.cpfCnpj().trim().replaceAll("[.\\-/\\s]", "").toUpperCase(Locale.ROOT);
        boolean valido = documento.length() == 11 ? FormatadorTexto.cpfValido(documento) : FormatadorTexto.cnpjValido(documento);
        if (!valido) {
            throw new CampoInvalidoException("cpfCnpj", MSG_CPF_CNPJ);
        }
        String telefone = null;
        if (pedido.telefone() != null && !pedido.telefone().isBlank()) {
            telefone = pedido.telefone().replaceAll("\\D", "");
            if (!pedido.telefone().matches("[\\d()\\-+.\\s]+") || telefone.length() < 10 || telefone.length() > 11) {
                throw new CampoInvalidoException("telefone", MSG_TELEFONE);
            }
        }
        return DadosFaturamento.builder()
                .nome(pedido.nome().trim())
                .cpfCnpj(documento)
                .email(Objects.requireNonNull(FormatadorTexto.email(pedido.email())))
                .telefone(telefone)
                .build();
    }
}
