package com.example.demo.asaasfinanceiro;

import com.example.demo.dto.SaldoAsaasResponse;
import com.example.demo.enums.DenominacaoEnum;
import com.example.demo.service.DenominacaoService;
import com.example.demo.model.User;
import com.example.demo.util.FusoBrasil;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Executor;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicLong;

import static com.example.demo.asaasfinanceiro.AsaasFinanceiroAsyncConfig.ASAAS_FINANCEIRO_SALDO_EXECUTOR;

/**
 * Saldo da conta Asaas da clínica, guardado por 60 s por clínica e descartado quando chega um webhook que mexe em
 * dinheiro. Nunca falha por causa do Asaas: devolve {@code disponivel: false} e a tela mostra "indisponível agora".
 * Nunca registra o valor do saldo.
 */
@Service
public class SaldoAsaasService {

    private static final Logger log = LoggerFactory.getLogger(SaldoAsaasService.class);

    static final Duration VALIDADE = Duration.ofSeconds(60);
    /** Falha guardada por menos tempo: o Asaas voltando aparece logo, sem martelar um Asaas fora do ar. */
    static final Duration VALIDADE_FALHA = Duration.ofSeconds(15);
    static final Duration PRAZO = Duration.ofSeconds(4);
    static String msgSoGestor(DenominacaoEnum termo) {
        return "Somente o proprietário ou sócio pode ver o saldo da conta Asaas " + termo.da() + ".";
    }

    private record Guardado(SaldoAsaasResponse resposta, Instant validoAte) {}

    private final ConexaoAsaasFinanceiroService conexoes;
    private final AsaasClinicaClient client;
    private final Executor executor;
    private final Map<String, Guardado> guardados = new ConcurrentHashMap<>();
    /** Sobe a cada invalidação: consulta que começou antes dela não guarda um saldo velho. */
    private final Map<String, AtomicLong> geracoes = new ConcurrentHashMap<>();
    private Clock relogio = Clock.systemUTC();

    private final DenominacaoService denominacaoService;

    public SaldoAsaasService(ConexaoAsaasFinanceiroService conexoes, AsaasClinicaClient client,
                             @Qualifier(ASAAS_FINANCEIRO_SALDO_EXECUTOR) Executor executor, DenominacaoService denominacaoService) {
        this.conexoes = conexoes;
        this.denominacaoService = denominacaoService;
        this.client = client;
        this.executor = executor;
    }

    void usarRelogio(Clock relogio) {
        this.relogio = relogio;
    }

    public SaldoAsaasResponse saldo(User user) {
        if (!user.temAcessoTotal()) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, msgSoGestor(denominacaoService.daClinica(user.getClinicaId())));
        }
        String clinicaId = user.getClinicaId();
        Instant agora = relogio.instant();
        Guardado g = guardados.get(clinicaId);
        if (g != null && agora.isBefore(g.validoAte())) {
            return g.resposta();
        }
        long geracao = geracao(clinicaId).get();
        SaldoAsaasResponse resposta = consultar(clinicaId);
        if (geracao(clinicaId).get() == geracao) {
            guardados.put(clinicaId, new Guardado(resposta, agora.plus(resposta.disponivel() ? VALIDADE : VALIDADE_FALHA)));
        }
        return resposta;
    }

    /** Chegou pagamento, estorno ou outro movimento: a próxima leitura consulta o Asaas de novo. */
    public void invalidar(String clinicaId) {
        if (clinicaId == null) {
            return;
        }
        geracao(clinicaId).incrementAndGet();
        guardados.remove(clinicaId);
    }

    private AtomicLong geracao(String clinicaId) {
        return geracoes.computeIfAbsent(clinicaId, id -> new AtomicLong());
    }

    private SaldoAsaasResponse consultar(String clinicaId) {
        ConexaoAsaasFinanceiroService.ConexaoAtiva conexao;
        try {
            conexao = conexoes.conexaoAtiva(clinicaId);
        } catch (ResponseStatusException e) {
            if (ConexaoAsaasFinanceiroService.AVISO_CHAVE_RECUSADA.equals(e.getReason())) {
                return SaldoAsaasResponse.indisponivel(SaldoAsaasResponse.CHAVE_RECUSADA);
            }
            return SaldoAsaasResponse.indisponivel(ConexaoAsaasFinanceiroService.termoSemConexao(e.getReason()) != null
                    ? SaldoAsaasResponse.SEM_CONEXAO : SaldoAsaasResponse.ASAAS_INDISPONIVEL);
        }
        try {
            BigDecimal saldo = comPrazo(conexao.acesso());
            return SaldoAsaasResponse.de(saldo, LocalDateTime.ofInstant(relogio.instant(), FusoBrasil.ZONA));
        } catch (AsaasClinicaApiException e) {
            if (e.chaveRecusada()) {
                conexoes.marcarChaveRecusada(clinicaId);
                return SaldoAsaasResponse.indisponivel(SaldoAsaasResponse.CHAVE_RECUSADA);
            }
            log.warn("Saldo do Asaas indisponível para a clínica {} (status {}).", clinicaId, e.status());
            return SaldoAsaasResponse.indisponivel(SaldoAsaasResponse.ASAAS_INDISPONIVEL);
        }
    }

    private BigDecimal comPrazo(AsaasClinicaClient.Acesso acesso) {
        CompletableFuture<BigDecimal> futuro;
        try {
            futuro = CompletableFuture.supplyAsync(() -> client.saldo(acesso), executor);
        } catch (RejectedExecutionException e) {
            throw new AsaasClinicaApiException("Fila de consultas de saldo cheia.", null);
        }
        try {
            return futuro.get(PRAZO.toMillis(), TimeUnit.MILLISECONDS);
        } catch (TimeoutException e) {
            futuro.cancel(true);
            throw new AsaasClinicaApiException("Tempo esgotado na consulta do saldo.", null);
        } catch (ExecutionException e) {
            if (e.getCause() instanceof AsaasClinicaApiException erro) {
                throw erro;
            }
            throw new AsaasClinicaApiException("Erro inesperado na consulta do saldo.", null);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            futuro.cancel(true);
            throw new AsaasClinicaApiException("Consulta do saldo interrompida.", null);
        }
    }
}
