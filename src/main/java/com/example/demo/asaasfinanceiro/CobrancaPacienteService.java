package com.example.demo.asaasfinanceiro;

import com.example.demo.asaasfinanceiro.AsaasClinicaClient.Acesso;
import com.example.demo.asaasfinanceiro.AsaasClinicaClient.Cobranca;
import com.example.demo.asaasfinanceiro.AsaasClinicaClient.LinhaDigitavel;
import com.example.demo.asaasfinanceiro.AsaasClinicaClient.NovaCobranca;
import com.example.demo.asaasfinanceiro.AsaasClinicaClient.NovoCliente;
import com.example.demo.asaasfinanceiro.AsaasClinicaClient.PixQrCode;
import com.example.demo.asaasfinanceiro.ConexaoAsaasFinanceiroService.ConexaoAtiva;
import com.example.demo.dto.CobrancaAsaasDTOs.Boleto;
import com.example.demo.dto.CobrancaAsaasDTOs.ContaDoPaciente;
import com.example.demo.dto.CobrancaAsaasDTOs.ResumoCobranca;
import com.example.demo.dto.CobrancaAsaasDTOs.CobrancaResponse;
import com.example.demo.dto.CobrancaAsaasDTOs.GerarCobrancaRequest;
import com.example.demo.dto.CobrancaAsaasDTOs.Pix;
import com.example.demo.enums.StatusCobrancaAsaasEnum;
import com.example.demo.enums.StatusFinanceiroEnum;
import com.example.demo.enums.TipoCobrancaAsaasEnum;
import com.example.demo.exception.CampoInvalidoException;
import com.example.demo.model.AsaasCobrancaPaciente;
import com.example.demo.model.AsaasPacienteVinculo;
import com.example.demo.model.ContaReceber;
import com.example.demo.model.Paciente;
import com.example.demo.model.User;
import com.example.demo.repository.AsaasCobrancaPacienteRepository;
import com.example.demo.repository.AsaasPacienteVinculoRepository;
import com.example.demo.repository.ContaReceberRepository;
import com.example.demo.repository.PacienteRepository;
import com.example.demo.util.FusoBrasil;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Clock;
import java.time.Duration;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Executor;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.function.Supplier;

import static com.example.demo.asaasfinanceiro.AsaasFinanceiroAsyncConfig.ASAAS_FINANCEIRO_CONSULTA_EXECUTOR;

/**
 * Cobrança Pix, boleto ou cartão de crédito na conta Asaas da clínica, sempre a partir de uma conta a receber já existente. É uma opção a
 * mais: a conta a receber continua funcionando 100% manual para quem não usa o Asaas, e nada aqui a altera ao gerar a
 * cobrança (só o pagamento confirmado pelo webhook dá a baixa).
 *
 * <p>Nunca vai para o Asaas nem para o log nenhum dado clínico: a descrição é sempre genérica.
 */
@Service
public class CobrancaPacienteService {

    private static final Logger log = LoggerFactory.getLogger(CobrancaPacienteService.class);

    static final String DESCRICAO = "Atendimento odontológico";
    static final String MSG_CONTA_NAO_ENCONTRADA = "Conta a receber não encontrada.";
    static final String MSG_CONTA_QUITADA = "Esta conta a receber já está paga.";
    static final String MSG_CONTA_CANCELADA = "Esta conta a receber está cancelada.";
    static final String MSG_SEM_SALDO = "Esta conta a receber não tem saldo em aberto para cobrar.";
    static final String MSG_PACIENTE_NAO_ENCONTRADO = "Paciente da conta a receber não encontrado.";
    static final String MSG_PACIENTE_DA_FICHA = "Paciente não encontrado.";
    static final String MSG_CPF_PACIENTE = "O CPF do paciente está vazio ou inválido. Corrija o cadastro do paciente para gerar a cobrança.";
    static final String MSG_CPF_RESPONSAVEL = "O CPF do responsável pelo paciente está inválido. Corrija o cadastro do paciente para gerar a cobrança.";
    static final String MSG_NOME_PACIENTE = "O nome do paciente está vazio. Corrija o cadastro do paciente para gerar a cobrança.";
    static final String MSG_VENCIMENTO_PASSADO = "A data de vencimento não pode estar no passado.";
    static final String MSG_GERANDO = "Já existe uma cobrança sendo gerada para esta conta. Aguarde alguns segundos e confira de novo.";
    static final String MSG_ASAAS_FORA = ConexaoAsaasFinanceiroService.MSG_ASAAS_FORA;
    static final String MSG_ASAAS_RECUSOU = "O Asaas recusou a cobrança.";
    static final String MSG_SEM_COBRANCA = "Esta conta a receber ainda não tem cobrança no Asaas.";

    /** Reserva CRIANDO mais velha que isso é de uma requisição que caiu no meio: pode ser retomada. */
    static final Duration RESERVA_ABANDONADA = Duration.ofMinutes(2);
    static final Duration PRAZO_DETALHES = Duration.ofSeconds(8);

    private final AsaasCobrancaPacienteRepository cobrancas;
    private final AsaasPacienteVinculoRepository vinculos;
    private final ContaReceberRepository contas;
    private final PacienteRepository pacientes;
    private final ConexaoAsaasFinanceiroService conexoes;
    private final AsaasClinicaClient client;
    private final BaixaContaReceberAsaas baixa;
    private final Executor executor;
    private Clock relogio = Clock.systemUTC();

    public CobrancaPacienteService(AsaasCobrancaPacienteRepository cobrancas, AsaasPacienteVinculoRepository vinculos,
                                   ContaReceberRepository contas, PacienteRepository pacientes,
                                   ConexaoAsaasFinanceiroService conexoes, AsaasClinicaClient client,
                                   BaixaContaReceberAsaas baixa, @Qualifier(ASAAS_FINANCEIRO_CONSULTA_EXECUTOR) Executor executor) {
        this.cobrancas = cobrancas;
        this.vinculos = vinculos;
        this.contas = contas;
        this.pacientes = pacientes;
        this.conexoes = conexoes;
        this.client = client;
        this.baixa = baixa;
        this.executor = executor;
    }

    void usarRelogio(Clock relogio) {
        this.relogio = relogio;
    }

    private record Pagador(String nome, String cpf, boolean responsavel) {
        @Override
        public String toString() {
            return "Pagador[responsavel=" + responsavel + "]";
        }
    }

    // ───────────── gerar ─────────────

    /**
     * Pedir de novo o mesmo tipo com uma cobrança em aberto devolve a mesma (clique duplo não cria duas); outro tipo
     * dá 409. Asaas fora do ar: 503 e nada fica valendo; se a criação caiu sem resposta, a próxima tentativa procura no
     * Asaas pela referência da conta antes de criar outra.
     */
    public CobrancaResponse gerar(User user, GerarCobrancaRequest req) {
        String clinicaId = user.getClinicaId();
        ContaReceber conta = contas.findByIdAndClinicaId(req.contaReceberId(), clinicaId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, MSG_CONTA_NAO_ENCONTRADA));
        ConexaoAtiva conexao = conexoes.conexaoAtiva(clinicaId);

        if (conta.getStatus() == StatusFinanceiroEnum.PAGO) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, MSG_CONTA_QUITADA);
        }
        if (conta.getStatus() == StatusFinanceiroEnum.CANCELADO) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, MSG_CONTA_CANCELADA);
        }
        BigDecimal saldo = saldo(conta);
        if (saldo.signum() <= 0) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, MSG_SEM_SALDO);
        }
        LocalDate hoje = FusoBrasil.hoje(relogio);
        LocalDate vencimento = vencimento(req.vencimento(), conta, hoje);

        AsaasCobrancaPaciente aberta = cobrancas.findByClinicaIdAndContaReceberIdAndAbertaTrue(clinicaId, conta.getId()).orElse(null);
        if (aberta != null && !aberta.getStatus().interna()) {
            return mesmaOuConflito(aberta, req.tipo(), conexao);
        }
        if (aberta != null && aberta.getStatus() == StatusCobrancaAsaasEnum.CRIANDO && !abandonada(aberta)) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, MSG_GERANDO);
        }

        Paciente paciente = pacientes.findByIdAndClinicaId(conta.getPacienteId(), clinicaId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.BAD_REQUEST, MSG_PACIENTE_NAO_ENCONTRADO));
        Pagador pagador = pagador(paciente);

        boolean procurar = aberta != null;
        conexoes.atualizarEventosDoWebhook(clinicaId);
        AsaasCobrancaPaciente reserva = reservar(clinicaId, conta, req.tipo(), user, aberta);
        Acesso acesso = conexao.acesso();
        // Retomada de INCERTA: enquanto não se confirmou no Asaas que não há órfã, a reserva nunca é apagada
        boolean procurado = !procurar;
        boolean postEnviado = false;
        try {
            String customer = cliente(conexao, clinicaId, paciente, pagador);
            Cobranca criada = null;
            if (procurar) {
                criada = adotavel(acesso, clinicaId, conta.getId());
                procurado = true;
            }
            if (criada == null) {
                postEnviado = true;
                criada = client.criarCobranca(acesso, new NovaCobranca(customer, req.tipo().name(), saldo, vencimento,
                        descricao(conta), conta.getId()));
            }
            reserva.setAsaasCustomerId(customer);
            preencher(reserva, criada);
            if (reserva.getStatus().paga()) {
                // Órfã que o paciente já pagou: a baixa é dada aqui, senão o webhook a veria paga e não baixaria
                baixa.registrarPagamento(reserva, criada, reserva.getStatus() == StatusCobrancaAsaasEnum.RECEBIDA,
                        criada.pagoEm() != null ? criada.pagoEm() : hoje);
            }
            reserva.setUpdatedAt(LocalDateTime.now());
            AsaasCobrancaPaciente salva = salvarCriada(reserva, clinicaId, criada.id());
            log.info("Cobrança Asaas {} gerada na clínica {} para a conta a receber {}.", criada.id(), clinicaId, conta.getId());
            if (salva.getTipo() != req.tipo() && salva.getStatus().aberta()) {
                return mesmaOuConflito(salva, req.tipo(), conexao);
            }
            return resposta(salva, conexao);
        } catch (AsaasClinicaApiException e) {
            desfazerReserva(reserva, !procurado || (postEnviado && e.indisponivel()));
            if (e.indisponivel()) {
                throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, MSG_ASAAS_FORA);
            }
            if (e.chaveRecusada()) {
                conexoes.marcarChaveRecusada(clinicaId);
                throw new ResponseStatusException(HttpStatus.CONFLICT, ConexaoAsaasFinanceiroService.AVISO_CHAVE_RECUSADA);
            }
            // Cliente removido no painel do Asaas, por exemplo: a próxima tentativa resolve o cliente de novo
            vinculos.findByClinicaIdAndPacienteId(clinicaId, paciente.getId()).ifPresent(vinculos::delete);
            log.warn("Asaas recusou a cobrança da conta {} na clínica {}: {}", conta.getId(), clinicaId, e.getMessage());
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, mensagemRecusa(e));
        } catch (RuntimeException e) {
            desfazerReserva(reserva, !procurado || postEnviado);
            throw e;
        }
    }

    private static BigDecimal saldo(ContaReceber conta) {
        double total = conta.getValorTotal() == null ? 0 : conta.getValorTotal();
        double pago = conta.getValorPago() == null ? 0 : conta.getValorPago();
        return BigDecimal.valueOf(total).subtract(BigDecimal.valueOf(pago)).setScale(2, RoundingMode.HALF_UP);
    }

    private static LocalDate vencimento(LocalDate pedido, ContaReceber conta, LocalDate hoje) {
        if (pedido != null) {
            if (pedido.isBefore(hoje)) {
                throw new CampoInvalidoException("vencimento", MSG_VENCIMENTO_PASSADO);
            }
            return pedido;
        }
        LocalDate daConta = conta.getDataVencimento();
        return daConta == null || daConta.isBefore(hoje) ? hoje : daConta;
    }

    /** Responsável com nome e CPF preenchidos paga pelo paciente; senão, o próprio paciente. */
    private static Pagador pagador(Paciente p) {
        String cpfResponsavel = Cpf.digitos(p.getResponsavelCpf());
        if (cpfResponsavel != null && p.getResponsavelNome() != null && !p.getResponsavelNome().isBlank()) {
            if (!Cpf.valido(cpfResponsavel)) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, MSG_CPF_RESPONSAVEL);
            }
            return new Pagador(p.getResponsavelNome().trim(), cpfResponsavel, true);
        }
        if (p.getNomeCompleto() == null || p.getNomeCompleto().isBlank()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, MSG_NOME_PACIENTE);
        }
        String cpf = Cpf.digitos(p.getCpf());
        if (!Cpf.valido(cpf)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, MSG_CPF_PACIENTE);
        }
        return new Pagador(p.getNomeCompleto().trim(), cpf, false);
    }

    /** Texto administrativo genérico: nunca a descrição da conta, que pode ter procedimento, dente ou diagnóstico. */
    static String descricao(ContaReceber conta) {
        if (conta.getParcelaAtual() != null && conta.getNumeroParcelas() != null && conta.getNumeroParcelas() > 1) {
            return DESCRICAO + ", parcela " + conta.getParcelaAtual() + " de " + conta.getNumeroParcelas();
        }
        return DESCRICAO;
    }

    private CobrancaResponse mesmaOuConflito(AsaasCobrancaPaciente aberta, TipoCobrancaAsaasEnum pedido, ConexaoAtiva conexao) {
        if (aberta.getTipo() == pedido) {
            return resposta(aberta, conexao);
        }
        throw new ResponseStatusException(HttpStatus.CONFLICT, "Esta conta já tem uma cobrança "
                + switch (aberta.getTipo()) {
                    case PIX -> "Pix";
                    case BOLETO -> "por boleto";
                    case CREDIT_CARD -> "no cartão de crédito";
                }
                + " em aberto no Asaas. Use a cobrança atual ou cancele-a no Asaas antes de gerar outra.");
    }

    private static boolean abandonada(AsaasCobrancaPaciente reserva) {
        LocalDateTime desde = reserva.getUpdatedAt() != null ? reserva.getUpdatedAt() : reserva.getCreatedAt();
        return desde == null || desde.isBefore(LocalDateTime.now().minus(RESERVA_ABANDONADA));
    }

    /** O índice único parcial (clinicaId, contaReceberId, aberta) garante uma reserva só por conta. */
    private AsaasCobrancaPaciente reservar(String clinicaId, ContaReceber conta, TipoCobrancaAsaasEnum tipo, User user,
                                           AsaasCobrancaPaciente retomada) {
        LocalDateTime agora = LocalDateTime.now();
        AsaasCobrancaPaciente r = retomada != null ? retomada : AsaasCobrancaPaciente.builder()
                .clinicaId(clinicaId).contaReceberId(conta.getId()).createdAt(agora).build();
        r.setPacienteId(conta.getPacienteId());
        r.setTipo(tipo);
        r.mudarStatus(StatusCobrancaAsaasEnum.CRIANDO);
        r.setCriadaPorUserId(user.getId());
        r.setUpdatedAt(agora);
        try {
            return cobrancas.save(r);
        } catch (DuplicateKeyException | OptimisticLockingFailureException e) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, MSG_GERANDO);
        }
    }

    /** Criação que pode ter dado certo no Asaas fica INCERTA (a próxima procura antes de criar); o resto é apagado. */
    private void desfazerReserva(AsaasCobrancaPaciente reserva, boolean incerta) {
        try {
            AsaasCobrancaPaciente atual = cobrancas.findById(reserva.getId()).orElse(null);
            if (atual == null || !atual.getStatus().interna()) {
                return; // o webhook adotou a reserva no meio do caminho
            }
            if (incerta) {
                atual.mudarStatus(StatusCobrancaAsaasEnum.INCERTA);
                atual.setUpdatedAt(LocalDateTime.now());
                cobrancas.save(atual);
            } else {
                cobrancas.delete(atual);
            }
        } catch (RuntimeException e) {
            log.error("Não foi possível liberar a reserva de cobrança {}: {}", reserva.getId(), e.getClass().getSimpleName());
        }
    }

    /**
     * Cobrança com a referência desta conta que o Bokka ainda não conhece (criada por uma tentativa que caiu). Estornada
     * ou contestada não serve: não cobra mais nada e não pode virar a cobrança da conta.
     */
    private Cobranca adotavel(Acesso acesso, String clinicaId, String contaId) {
        for (Cobranca c : client.buscarCobrancasPorReferencia(acesso, contaId)) {
            StatusCobrancaAsaasEnum status = statusDe(c.status());
            if (status != StatusCobrancaAsaasEnum.ESTORNADA && status != StatusCobrancaAsaasEnum.CONTESTADA
                    && cobrancas.findByClinicaIdAndAsaasPaymentId(clinicaId, c.id()).isEmpty()) {
                return c;
            }
        }
        return null;
    }

    /** O webhook pode ter adotado a reserva enquanto o Asaas respondia: vale a versão gravada, se for a mesma cobrança. */
    private AsaasCobrancaPaciente salvarCriada(AsaasCobrancaPaciente reserva, String clinicaId, String paymentId) {
        try {
            return cobrancas.save(reserva);
        } catch (OptimisticLockingFailureException | DuplicateKeyException e) {
            return cobrancas.findByClinicaIdAndAsaasPaymentId(clinicaId, paymentId).orElseThrow(() -> e);
        }
    }

    /** Copia os dados do Asaas (resposta da API ou payload do webhook) para a cobrança local. */
    static void preencher(AsaasCobrancaPaciente c, Cobranca p) {
        c.setAsaasPaymentId(p.id());
        if (p.billingType() != null) {
            try {
                c.setTipo(TipoCobrancaAsaasEnum.valueOf(p.billingType()));
            } catch (IllegalArgumentException ignorado) {
                // tipo trocado no painel para um que o Bokka ainda não trata: mantém o pedido
            }
        }
        if (p.valor() != null) c.setValor(p.valor());
        if (p.valorLiquido() != null) c.setValorLiquido(p.valorLiquido());
        if (p.vencimento() != null) c.setVencimento(p.vencimento());
        if (p.invoiceUrl() != null) c.setInvoiceUrl(p.invoiceUrl());
        if (p.bankSlipUrl() != null) c.setBankSlipUrl(p.bankSlipUrl());
        c.mudarStatus(p.removida() ? StatusCobrancaAsaasEnum.REMOVIDA : statusDe(p.status()));
    }

    static StatusCobrancaAsaasEnum statusDe(String asaas) {
        if (asaas == null) {
            return StatusCobrancaAsaasEnum.PENDENTE;
        }
        return switch (asaas) {
            case "OVERDUE" -> StatusCobrancaAsaasEnum.VENCIDA;
            // Disputa de chargeback ganha pela clínica: o dinheiro é dela e está a caminho
            case "CONFIRMED", "AWAITING_CHARGEBACK_REVERSAL" -> StatusCobrancaAsaasEnum.CONFIRMADA;
            case "RECEIVED", "RECEIVED_IN_CASH" -> StatusCobrancaAsaasEnum.RECEBIDA;
            case "CHARGEBACK_REQUESTED", "CHARGEBACK_DISPUTE" -> StatusCobrancaAsaasEnum.CONTESTADA;
            case "REFUNDED", "REFUND_REQUESTED", "REFUND_IN_PROGRESS" -> StatusCobrancaAsaasEnum.ESTORNADA;
            default -> StatusCobrancaAsaasEnum.PENDENTE;
        };
    }

    // ───────────── cliente (customer) ─────────────

    /**
     * Vínculo válido (mesma conexão e mesmo pagador) é reaproveitado; o cliente criado pelo Bokka é atualizado quando o
     * cadastro do paciente mudou. Sem vínculo: reaproveita o cliente que a clínica já tinha no Asaas com o mesmo CPF
     * (sem sobrescrever nada), senão cria.
     */
    private String cliente(ConexaoAtiva conexao, String clinicaId, Paciente paciente, Pagador pagador) {
        Acesso acesso = conexao.acesso();
        AsaasPacienteVinculo v = vinculos.findByClinicaIdAndPacienteId(clinicaId, paciente.getId()).orElse(null);
        LocalDateTime agora = LocalDateTime.now();
        if (v != null && v.getAsaasCustomerId() != null && Objects.equals(v.getConexaoDesde(), conexao.conectadoEm())
                && pagador.cpf().equals(v.getPagadorCpfCnpj())) {
            if (!Boolean.TRUE.equals(v.getCriadoPeloBokka()) || !cadastroMudou(paciente, v)) {
                return v.getAsaasCustomerId();
            }
            try {
                client.atualizarCliente(acesso, v.getAsaasCustomerId(), novoCliente(paciente, pagador));
                v.setUltimaAtualizacaoCadastroEm(agora);
                v.setUpdatedAt(agora);
                vinculos.save(v);
                return v.getAsaasCustomerId();
            } catch (AsaasClinicaApiException e) {
                if (e.indisponivel() || e.chaveRecusada()) {
                    throw e;
                }
                if (!e.naoEncontrado()) {
                    // Dado de contato que o Asaas não aceitou: cobra mesmo assim com o cadastro que já está lá
                    log.warn("Asaas não atualizou o cliente do paciente {} na clínica {}: {}", paciente.getId(), clinicaId, e.getMessage());
                    return v.getAsaasCustomerId();
                }
            }
        }

        String customer = client.buscarClientePorCpfCnpj(acesso, pagador.cpf());
        boolean criado = false;
        if (customer == null) {
            customer = client.criarCliente(acesso, novoCliente(paciente, pagador));
            criado = true;
        }
        AsaasPacienteVinculo novo = v != null ? v : AsaasPacienteVinculo.builder()
                .clinicaId(clinicaId).pacienteId(paciente.getId()).createdAt(agora).build();
        novo.setAsaasCustomerId(customer);
        novo.setPagadorCpfCnpj(pagador.cpf());
        novo.setCriadoPeloBokka(criado);
        novo.setConexaoDesde(conexao.conectadoEm());
        novo.setUltimaAtualizacaoCadastroEm(agora);
        novo.setUpdatedAt(agora);
        try {
            vinculos.save(novo);
        } catch (DuplicateKeyException e) {
            // Outra cobrança do mesmo paciente gravou o vínculo agora: o cliente resolvido continua valendo
        }
        return customer;
    }

    private static boolean cadastroMudou(Paciente paciente, AsaasPacienteVinculo v) {
        return paciente.getUpdatedAt() != null && (v.getUltimaAtualizacaoCadastroEm() == null
                || paciente.getUpdatedAt().isAfter(v.getUltimaAtualizacaoCadastroEm()));
    }

    /** Contato só quando tem formato aceitável: e-mail ou celular malformado não pode impedir a cobrança. */
    private static NovoCliente novoCliente(Paciente p, Pagador pagador) {
        String email = p.getEmail() != null && p.getEmail().trim().matches("[^@\\s]+@[^@\\s]+\\.[^@\\s]+") ? p.getEmail().trim() : null;
        String celular = Cpf.digitos(p.getTelefoneCelular());
        if (celular != null && celular.length() != 10 && celular.length() != 11) {
            celular = null;
        }
        return new NovoCliente(pagador.nome(), pagador.cpf(), email, celular, null);
    }

    // ───────────── cancelar a cobrança aberta de uma conta recebida por fora ─────────────

    /**
     * A conta foi recebida (no todo ou em parte), quitada ou cancelada fora do Asaas: a cobrança em aberto ficou com o
     * valor errado e não pode mais ser paga. Remove no Asaas e marca REMOVIDA. Nunca falha nem demora mais que o prazo
     * das consultas: o fluxo manual não depende do Asaas. O que escapar (Asaas fora, criação ainda em andamento,
     * paciente pagando no mesmo instante) é contido pela baixa do webhook, que não soma além do saldo.
     */
    public void cancelarAbertaDaConta(String clinicaId, String contaId) {
        try {
            AsaasCobrancaPaciente aberta = cobrancas.findByClinicaIdAndContaReceberIdAndAbertaTrue(clinicaId, contaId).orElse(null);
            if (aberta == null) {
                return;
            }
            if (aberta.getStatus().interna() || aberta.getAsaasPaymentId() == null) {
                log.warn("Conta a receber {} da clínica {} recebida por fora com a cobrança Asaas ainda sendo criada.", contaId, clinicaId);
                return;
            }
            ConexaoAtiva conexao = conexoes.conexaoAtivaSeHouver(clinicaId).orElse(null);
            if (conexao == null) {
                log.warn("Cobrança Asaas {} não cancelada: a clínica {} está sem conexão ativa.", aberta.getAsaasPaymentId(), clinicaId);
                return;
            }
            try {
                comPrazo(() -> {
                    client.removerCobranca(conexao.acesso(), aberta.getAsaasPaymentId());
                    return Boolean.TRUE;
                });
            } catch (AsaasClinicaApiException e) {
                if (e.chaveRecusada()) {
                    conexoes.marcarChaveRecusada(clinicaId);
                }
                if (!e.naoEncontrado()) {
                    // Já paga no Asaas (a remoção é recusada) ou Asaas fora: o webhook traz o pagamento, limitado ao saldo
                    log.warn("Cobrança Asaas {} da clínica {} não cancelada: {}", aberta.getAsaasPaymentId(), clinicaId, e.getMessage());
                    return;
                }
            }
            marcarCanceladaPeloBokka(aberta.getId());
            log.info("Cobrança Asaas {} cancelada na clínica {}: a conta a receber {} foi recebida ou cancelada por fora.",
                    aberta.getAsaasPaymentId(), clinicaId, contaId);
        } catch (RuntimeException e) {
            log.error("Falha ao cancelar a cobrança Asaas da conta {} na clínica {}: {}", contaId, clinicaId, e.getClass().getSimpleName());
        }
    }

    /** O webhook pode ter mexido na cobrança no meio (remoção chegando antes, ou pagamento): só a aberta vira REMOVIDA. */
    private void marcarCanceladaPeloBokka(String id) {
        for (int tentativa = 1; tentativa <= 3; tentativa++) {
            AsaasCobrancaPaciente atual = cobrancas.findById(id).orElse(null);
            if (atual == null || (!atual.getStatus().aberta() && atual.getStatus() != StatusCobrancaAsaasEnum.REMOVIDA)) {
                return;
            }
            atual.mudarStatus(StatusCobrancaAsaasEnum.REMOVIDA);
            atual.setCanceladaPeloBokka(true);
            atual.setUpdatedAt(LocalDateTime.now());
            try {
                cobrancas.save(atual);
                return;
            } catch (OptimisticLockingFailureException e) {
                // relê e decide de novo
            }
        }
    }

    // ───────────── consultar ─────────────

    /** A cobrança mais recente da conta, com Pix ou linha digitável quando está em aberto e o Asaas responde. */
    public CobrancaResponse consultar(User user, String contaReceberId) {
        String clinicaId = user.getClinicaId();
        contas.findByIdAndClinicaId(contaReceberId, clinicaId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, MSG_CONTA_NAO_ENCONTRADA));
        AsaasCobrancaPaciente c = cobrancas
                .findFirstByClinicaIdAndContaReceberIdAndAsaasPaymentIdNotNullOrderByCreatedAtDesc(clinicaId, contaReceberId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, MSG_SEM_COBRANCA));
        return resposta(c, c.getStatus().aberta() ? conexoes.conexaoAtivaSeHouver(clinicaId).orElse(null) : null);
    }

    /**
     * Contas a receber do paciente (opcionalmente só as de um procedimento) com a cobrança mais recente de cada uma, para a
     * ficha do paciente. Só lê o Bokka: não chama o Asaas e funciona mesmo com a conexão desfeita (histórico).
     */
    public List<ContaDoPaciente> listarPorPaciente(User user, String pacienteId, String procedimentoId) {
        String clinicaId = user.getClinicaId();
        pacientes.findByIdAndClinicaId(pacienteId, clinicaId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, MSG_PACIENTE_DA_FICHA));
        String filtro = procedimentoId == null || procedimentoId.isBlank() ? null : procedimentoId;
        List<ContaReceber> doPaciente = contas.findByClinicaIdAndPacienteId(clinicaId, pacienteId).stream()
                .filter(c -> filtro == null || filtro.equals(c.getProcedimentoId()))
                .sorted(Comparator.comparing(ContaReceber::getDataVencimento, Comparator.nullsLast(Comparator.naturalOrder()))
                        .thenComparing(ContaReceber::getParcelaAtual, Comparator.nullsLast(Comparator.naturalOrder())))
                .toList();
        if (doPaciente.isEmpty()) {
            return List.of();
        }
        Map<String, AsaasCobrancaPaciente> recentes = new HashMap<>();
        for (AsaasCobrancaPaciente c : cobrancas.findByClinicaIdAndContaReceberIdInAndAsaasPaymentIdNotNull(
                clinicaId, doPaciente.stream().map(ContaReceber::getId).toList())) {
            recentes.merge(c.getContaReceberId(), c, (a, b) -> maisRecente(b, a) ? b : a);
        }
        return doPaciente.stream().map(conta -> contaDoPaciente(conta, recentes.get(conta.getId()))).toList();
    }

    private static boolean maisRecente(AsaasCobrancaPaciente a, AsaasCobrancaPaciente b) {
        return a.getCreatedAt() != null && (b.getCreatedAt() == null || a.getCreatedAt().isAfter(b.getCreatedAt()));
    }

    private static ContaDoPaciente contaDoPaciente(ContaReceber conta, AsaasCobrancaPaciente c) {
        double total = conta.getValorTotal() != null ? conta.getValorTotal() : 0.0;
        double pago = conta.getValorPago() != null ? conta.getValorPago() : 0.0;
        double saldo = BigDecimal.valueOf(Math.max(0.0, total - pago)).setScale(2, RoundingMode.HALF_UP).doubleValue();
        ResumoCobranca resumo = c == null ? null : new ResumoCobranca(c.getId(), c.getTipo(), c.getStatus(), c.getValor(),
                c.getVencimento(), c.getPagoEm(), c.getInvoiceUrl(), Boolean.TRUE.equals(c.getPagamentoEmDuplicidade()),
                c.getValorExcedente(), Boolean.TRUE.equals(c.getCanceladaPeloBokka()), c.getCreditoPrevistoEm(),
                c.getValorDevolvido());
        return new ContaDoPaciente(conta.getId(), conta.getProcedimentoId(), conta.getDescricao(), conta.getValorTotal(),
                conta.getValorPago(), saldo, conta.getDataVencimento(), conta.getDataPagamento(), conta.getStatus(),
                conta.getParcelaAtual(), conta.getNumeroParcelas(), resumo, conta.getFormaPagamento(),
                conta.getRecebimentos() == null ? List.of() : conta.getRecebimentos());
    }

    // ───────────── resposta ─────────────

    private CobrancaResponse resposta(AsaasCobrancaPaciente c, ConexaoAtiva conexao) {
        Pix pix = null;
        Boleto boleto = null;
        if (conexao != null && c.getStatus().aberta() && c.getAsaasPaymentId() != null) {
            try {
                if (c.getTipo() == TipoCobrancaAsaasEnum.PIX) {
                    PixQrCode q = comPrazo(() -> client.pixQrCode(conexao.acesso(), c.getAsaasPaymentId()));
                    pix = new Pix(q.copiaECola(), q.imagemBase64(), q.expiraEm());
                } else if (c.getTipo() == TipoCobrancaAsaasEnum.BOLETO) {
                    LinhaDigitavel l = comPrazo(() -> client.linhaDigitavel(conexao.acesso(), c.getAsaasPaymentId()));
                    boleto = new Boleto(l.linhaDigitavel(), l.codigoBarras());
                }
            } catch (AsaasClinicaApiException e) {
                if (e.chaveRecusada()) {
                    conexoes.marcarChaveRecusada(c.getClinicaId());
                }
                log.warn("Detalhes da cobrança {} indisponíveis agora: {}", c.getAsaasPaymentId(), e.getMessage());
            }
        }
        return new CobrancaResponse(c.getId(), c.getContaReceberId(), c.getTipo(), c.getStatus(), c.getValor(),
                c.getValorLiquido(), c.getTaxaAsaas(), c.getVencimento(), c.getPagoEm(), c.getInvoiceUrl(),
                c.getBankSlipUrl(), pix, boleto, Boolean.TRUE.equals(c.getPagamentoEmDuplicidade()), c.getCreatedAt(),
                c.getValorExcedente(), Boolean.TRUE.equals(c.getCanceladaPeloBokka()), c.getCreditoPrevistoEm(),
                c.getValorDevolvido());
    }

    private <T> T comPrazo(Supplier<T> chamada) {
        CompletableFuture<T> futuro;
        try {
            futuro = CompletableFuture.supplyAsync(chamada, executor);
        } catch (RejectedExecutionException e) {
            throw new AsaasClinicaApiException("Fila de consultas ao Asaas cheia.", null);
        }
        try {
            return futuro.get(PRAZO_DETALHES.toMillis(), TimeUnit.MILLISECONDS);
        } catch (TimeoutException e) {
            futuro.cancel(true);
            throw new AsaasClinicaApiException("Tempo esgotado na consulta ao Asaas.", null);
        } catch (ExecutionException e) {
            if (e.getCause() instanceof AsaasClinicaApiException erro) {
                throw erro;
            }
            throw new AsaasClinicaApiException("Erro inesperado na consulta ao Asaas.", null);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            futuro.cancel(true);
            throw new AsaasClinicaApiException("Consulta ao Asaas interrompida.", null);
        }
    }

    private static String mensagemRecusa(AsaasClinicaApiException e) {
        return e.descricoes().isEmpty() ? MSG_ASAAS_RECUSOU : MSG_ASAAS_RECUSOU + " " + DadosPessoais.semDocumentos(String.join(" ", e.descricoes()));
    }
}
