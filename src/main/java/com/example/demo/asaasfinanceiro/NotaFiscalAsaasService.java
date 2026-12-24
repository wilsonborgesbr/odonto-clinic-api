package com.example.demo.asaasfinanceiro;

import com.example.demo.asaasfinanceiro.AsaasClinicaClient.Acesso;
import com.example.demo.enums.DenominacaoEnum;
import com.example.demo.service.DenominacaoService;
import com.example.demo.asaasfinanceiro.AsaasClinicaClient.Impostos;
import com.example.demo.asaasfinanceiro.AsaasClinicaClient.NotaFiscal;
import com.example.demo.asaasfinanceiro.AsaasClinicaClient.NovaNotaFiscal;
import com.example.demo.asaasfinanceiro.ClienteAsaasPaciente.Pagador;
import com.example.demo.asaasfinanceiro.ClienteAsaasPaciente.SituacaoEndereco;
import com.example.demo.asaasfinanceiro.ConexaoAsaasFinanceiroService.ConexaoAtiva;
import com.example.demo.dto.NotaFiscalAsaasDTOs.EmitirNotaRequest;
import com.example.demo.dto.NotaFiscalAsaasDTOs.NotaFiscalResponse;
import com.example.demo.dto.NotaFiscalAsaasDTOs.NotasDaContaResponse;
import com.example.demo.dto.NotaFiscalAsaasDTOs.PaginaNotasResponse;
import com.example.demo.enums.OrigemNotaFiscalAsaasEnum;
import com.example.demo.enums.StatusCobrancaAsaasEnum;
import com.example.demo.enums.StatusFinanceiroEnum;
import com.example.demo.enums.StatusNotaFiscalAsaasEnum;
import com.example.demo.exception.CampoInvalidoException;
import com.example.demo.model.AsaasCobrancaPaciente;
import com.example.demo.model.AsaasConfiguracaoFiscal;
import com.example.demo.model.AsaasNotaFiscal;
import com.example.demo.model.AsaasNotaFiscal.Alerta;
import com.example.demo.model.ContaReceber;
import com.example.demo.model.Paciente;
import com.example.demo.model.User;
import com.example.demo.repository.AsaasCobrancaPacienteRepository;
import com.example.demo.repository.AsaasConfiguracaoFiscalRepository;
import com.example.demo.repository.AsaasNotaFiscalRepository;
import com.example.demo.repository.ContaReceberRepository;
import com.example.demo.repository.PacienteRepository;
import com.example.demo.service.VersaoFinanceiroService;
import com.example.demo.util.FusoBrasil;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.data.domain.Sort;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Clock;
import java.time.Duration;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Locale;

/**
 * NFS-e de uma conta a receber pela conta Asaas da clínica. Vinculada: o pagamento veio de uma única cobrança Asaas
 * confirmada ou recebida (a nota leva o {@code payment}). Avulsa: houve recebimento manual (a nota leva o
 * {@code customer} do vínculo do paciente). O valor nunca passa do que foi efetivamente recebido.
 *
 * <p>A emissão é idempotente: uma reserva CRIANDO sob o índice único (clinicaId, contaReceberId, ativa) barra o clique
 * duplo; se a resposta do Asaas se perde, a reserva fica INCERTA e a próxima tentativa procura no Asaas pela referência
 * externa (o id da nota no Bokka) antes de criar outra. Nunca vai para o log CPF, endereço, chave de API, a mensagem da
 * prefeitura ou o corpo do payload fiscal.
 */
@Service
public class NotaFiscalAsaasService {

    private static final Logger log = LoggerFactory.getLogger(NotaFiscalAsaasService.class);
    private static final Locale PT_BR = Locale.forLanguageTag("pt-BR");

    static final String MSG_NOTA_NAO_ENCONTRADA = "Nota fiscal não encontrada.";
    static final String MSG_CONTA_NAO_ENCONTRADA = "Conta a receber não encontrada.";
    static final String MSG_PACIENTE_NAO_ENCONTRADO = "Paciente da conta a receber não encontrado.";
    static final String MSG_CONTA_CANCELADA = "Esta conta a receber está cancelada.";
    static final String MSG_SEM_RECEBIMENTO = "Esta conta a receber ainda não tem valor recebido. A nota fiscal só pode ser "
            + "emitida depois do pagamento.";
    static final String MSG_CONTESTADA = "O pagamento desta conta foi contestado no cartão (chargeback). A nota fiscal não "
            + "pode ser emitida enquanto a contestação estiver em aberto.";
    static final String MSG_ESTORNADA = "O pagamento desta conta pelo Asaas foi estornado. A nota fiscal não pode ser emitida.";
    static final String MSG_VALOR_MAIOR = "O valor da nota não pode ser maior que o valor recebido (R$ %s).";
    static final String MSG_CONFIGURE = "Configure os dados fiscais (serviço municipal, impostos e descrição) antes de "
            + "emitir notas fiscais.";
    static final String MSG_EMITINDO = "Já existe uma nota fiscal em processamento para esta conta. Aguarde alguns segundos e "
            + "verifique novamente.";
    static final String MSG_ASAAS_FORA = ConexaoAsaasFinanceiroService.MSG_ASAAS_FORA;
    static final String MSG_ASAAS_RECUSOU = "O Asaas recusou a nota fiscal.";
    static final String MSG_SEM_PERMISSAO = "A chave de API conectada não tem permissão para emitir notas fiscais. Crie "
            + "no Asaas uma chave com permissão para notas fiscais e reconecte a conta.";
    static String msgClienteDaClinica(DenominacaoEnum termo) {
        return "O cliente deste paciente foi cadastrado " + termo.pela()
                + " direto no Asaas, e o Bokka não altera esse cadastro. Confira o CPF e o endereço completo do cliente no painel do Asaas.";
    }
    static final String MSG_DESCRICAO_CLINICA = "A descrição da nota não pode citar procedimento, dente, face ou "
            + "diagnóstico. Use um texto administrativo, como \"" + TextoFiscal.DESCRICAO_PADRAO + "\".";
    static final String MSG_DESCRICAO_DOCUMENTO = "A descrição da nota não pode conter número de documento.";
    static final String MSG_SO_AUTORIZADA = "Só uma nota fiscal autorizada pode ser cancelada.";
    static final String MSG_SEM_CANCELAMENTO = "A prefeitura do município não permite cancelar a nota fiscal pelo Asaas. "
            + "Faça o cancelamento no portal da prefeitura.";
    static final String MSG_CANCELAMENTO_DESCONHECIDO = "Não foi possível confirmar se a prefeitura aceita o cancelamento "
            + "pelo Asaas. Abra a configuração fiscal, clique em Verificar novamente e tente outra vez.";
    static final String MSG_NAO_CRIADA = "A nota fiscal não chegou a ser criada no Asaas. Emita a nota novamente.";
    static final String MSG_PERIODO = "A data inicial não pode ser depois da data final.";
    static final String MSG_PAGINA = "Página inválida.";
    static final String MSG_TAMANHO = "O tamanho da página deve ficar entre 1 e 100.";
    static final String AVISO_EM_PROCESSAMENTO = "A nota foi enviada ao Asaas e aguarda a prefeitura. Clique em Atualizar "
            + "situação em alguns minutos.";
    static String avisoClienteDaClinica(DenominacaoEnum termo) {
        return "O cadastro deste cliente no Asaas é " + termo.da() + " e não foi alterado pelo "
                + "Bokka. Se a prefeitura recusar a nota, complete o endereço do cliente no painel do Asaas.";
    }
    static final String ALERTA_ESTORNO = "O pagamento desta conta foi estornado depois da emissão da nota. Avalie se a "
            + "nota deve ser cancelada.";
    static final String ALERTA_CHARGEBACK = "O pagamento desta conta foi contestado no cartão (chargeback) depois da "
            + "emissão da nota. Avalie se a nota deve ser cancelada.";

    /** Reserva CRIANDO mais velha que isso é de uma requisição que caiu no meio: pode ser retomada. */
    static final Duration RESERVA_ABANDONADA = Duration.ofMinutes(2);
    private static final int TENTATIVAS = 3;

    private final AsaasNotaFiscalRepository notas;
    private final AsaasCobrancaPacienteRepository cobrancas;
    private final AsaasConfiguracaoFiscalRepository configuracoes;
    private final ContaReceberRepository contas;
    private final PacienteRepository pacientes;
    private final ConexaoAsaasFinanceiroService conexoes;
    private final ClienteAsaasPaciente clientes;
    private final AsaasClinicaClient client;
    private final SaldoAsaasService saldoAsaas;
    private final VersaoFinanceiroService versoes;
    private final MongoTemplate mongoTemplate;
    private final ConfiguracaoFiscalAsaasService configuracaoFiscal;
    private final DenominacaoService denominacaoService;
    private Clock relogio = Clock.systemUTC();

    public NotaFiscalAsaasService(AsaasNotaFiscalRepository notas, AsaasCobrancaPacienteRepository cobrancas,
                                  AsaasConfiguracaoFiscalRepository configuracoes, ContaReceberRepository contas,
                                  PacienteRepository pacientes, ConexaoAsaasFinanceiroService conexoes,
                                  ClienteAsaasPaciente clientes, AsaasClinicaClient client, SaldoAsaasService saldoAsaas,
                                  VersaoFinanceiroService versoes, MongoTemplate mongoTemplate,
                                  ConfiguracaoFiscalAsaasService configuracaoFiscal, DenominacaoService denominacaoService) {
        this.notas = notas;
        this.denominacaoService = denominacaoService;
        this.cobrancas = cobrancas;
        this.configuracoes = configuracoes;
        this.contas = contas;
        this.pacientes = pacientes;
        this.conexoes = conexoes;
        this.clientes = clientes;
        this.client = client;
        this.saldoAsaas = saldoAsaas;
        this.versoes = versoes;
        this.mongoTemplate = mongoTemplate;
        this.configuracaoFiscal = configuracaoFiscal;
    }

    void usarRelogio(Clock relogio) {
        this.relogio = relogio;
    }

    // ───────────── origem e valor ─────────────

    /** O que a conta permite emitir agora: origem, teto do valor e a cobrança vinculada (ou o motivo do bloqueio). */
    private record Base(OrigemNotaFiscalAsaasEnum origem, BigDecimal recebido, AsaasCobrancaPaciente cobranca, String bloqueio) {}

    private Base base(String clinicaId, ContaReceber conta) {
        if (conta.getStatus() == StatusFinanceiroEnum.CANCELADO) {
            return new Base(null, BigDecimal.ZERO, null, MSG_CONTA_CANCELADA);
        }
        List<AsaasCobrancaPaciente> daConta = cobrancas.findByClinicaIdAndContaReceberId(clinicaId, conta.getId());
        BigDecimal recebido = dinheiro(conta.getValorPago());
        if (recebido.signum() <= 0) {
            // A cobrança contestada ou estornada só explica o bloqueio quando nada mais pagou a conta depois
            if (daConta.stream().anyMatch(c -> c.getStatus() == StatusCobrancaAsaasEnum.CONTESTADA)) {
                return new Base(null, BigDecimal.ZERO, null, MSG_CONTESTADA);
            }
            if (daConta.stream().anyMatch(c -> c.getStatus() == StatusCobrancaAsaasEnum.ESTORNADA)) {
                return new Base(null, BigDecimal.ZERO, null, MSG_ESTORNADA);
            }
            return new Base(null, BigDecimal.ZERO, null, MSG_SEM_RECEBIMENTO);
        }
        List<AsaasCobrancaPaciente> pagas = daConta.stream()
                .filter(c -> c.getStatus().paga() && liquido(c).signum() > 0).toList();
        BigDecimal pelasCobrancas = pagas.stream().map(NotaFiscalAsaasService::liquido).reduce(BigDecimal.ZERO, BigDecimal::add);
        // Tudo veio de uma única cobrança Asaas: a nota fica vinculada a ela, limitada ao que ela pagou
        if (pagas.size() == 1 && recebido.compareTo(pelasCobrancas) <= 0) {
            return new Base(OrigemNotaFiscalAsaasEnum.COBRANCA_ASAAS, recebido.min(pelasCobrancas), pagas.get(0), null);
        }
        return new Base(OrigemNotaFiscalAsaasEnum.AVULSA, recebido, null, null);
    }

    /** O que a cobrança ainda paga da conta: a baixa já desconta o estorno parcial (BaixaContaReceberAsaas.registrarDevolucao). */
    private static BigDecimal liquido(AsaasCobrancaPaciente c) {
        return (c.getValorBaixado() == null ? BigDecimal.ZERO : c.getValorBaixado()).setScale(2, RoundingMode.HALF_UP);
    }

    private static BigDecimal dinheiro(Double v) {
        return BigDecimal.valueOf(v == null ? 0 : v).setScale(2, RoundingMode.HALF_UP);
    }

    // ───────────── emitir ─────────────

    /**
     * Pedir de novo com uma nota valendo para a conta devolve a mesma (clique duplo não emite duas). A nota é agendada
     * (POST /invoices) e logo autorizada; se a autorização não responder, a nota fica agendada e o webhook ou o botão
     * Atualizar situação conclui.
     */
    public NotaFiscalResponse emitir(User user, EmitirNotaRequest req) {
        String clinicaId = user.getClinicaId();
        ContaReceber conta = contas.findByIdAndClinicaId(req.contaReceberId(), clinicaId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, MSG_CONTA_NAO_ENCONTRADA));
        ConexaoAtiva conexao = conexoes.conexaoAtiva(clinicaId);
        AsaasConfiguracaoFiscal config = configuracoes.findByClinicaId(clinicaId).orElse(null);

        AsaasNotaFiscal ativa = notas.findByClinicaIdAndContaReceberIdAndAtivaTrue(clinicaId, conta.getId()).orElse(null);
        if (ativa != null && !ativa.getStatus().interna()) {
            return resposta(ativa, config, null);
        }
        if (ativa != null && ativa.getStatus() == StatusNotaFiscalAsaasEnum.CRIANDO && !abandonada(ativa)) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, MSG_EMITINDO);
        }
        if (config == null || !config.completa()) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, MSG_CONFIGURE);
        }

        Base base = base(clinicaId, conta);
        if (base.bloqueio() != null) {
            throw new ResponseStatusException(base.bloqueio().equals(MSG_CONTESTADA) || base.bloqueio().equals(MSG_ESTORNADA)
                    ? HttpStatus.CONFLICT : HttpStatus.BAD_REQUEST, base.bloqueio());
        }
        BigDecimal valor = req.valor() == null ? base.recebido() : req.valor().setScale(2, RoundingMode.HALF_UP);
        if (valor.compareTo(base.recebido()) > 0) {
            throw new CampoInvalidoException("valor", String.format(MSG_VALOR_MAIOR, reais(base.recebido())));
        }
        String descricao = descricao(req.descricao(), config);

        Paciente paciente = pacientes.findByIdAndClinicaId(conta.getPacienteId(), clinicaId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.BAD_REQUEST, MSG_PACIENTE_NAO_ENCONTRADO));
        Pagador pagador = ClienteAsaasPaciente.pagador(paciente, ClienteAsaasPaciente.ACAO_NOTA_FISCAL);
        ClienteAsaasPaciente.exigirEnderecoCompleto(paciente);

        boolean procurar = ativa != null;
        conexoes.atualizarEventosDoWebhook(clinicaId);
        AsaasNotaFiscal reserva = reservar(clinicaId, conta, user, base, valor, descricao, ativa);
        Acesso acesso = conexao.acesso();
        boolean procurado = !procurar;
        boolean postEnviado = false;
        SituacaoEndereco endereco = null;
        try {
            NotaFiscal criada = null;
            if (procurar) {
                criada = orfa(acesso, reserva.getId());
                procurado = true;
            }
            if (criada == null) {
                String customer = base.cobranca() != null && base.cobranca().getAsaasCustomerId() != null
                        ? base.cobranca().getAsaasCustomerId()
                        : clientes.resolver(conexao, clinicaId, paciente, pagador);
                endereco = clientes.garantirEndereco(conexao, clinicaId, paciente, pagador, customer);
                reserva.setAsaasCustomerId(customer);
                postEnviado = true;
                criada = client.agendarNotaFiscal(acesso, new NovaNotaFiscal(
                        base.cobranca() != null ? base.cobranca().getAsaasPaymentId() : null,
                        base.cobranca() != null ? null : customer, descricao, null, valor, reserva.getDataCompetencia(),
                        config.getServicoMunicipalId(), config.getServicoMunicipalCodigo(), config.getServicoMunicipalNome(),
                        impostos(config), reserva.getId()));
            }
            registrar(reserva, criada, StatusNotaFiscalAsaasEnum.doAsaas(criada.status()), null);
            if (reserva.getStatus().interna()) {
                reserva.mudarStatus(StatusNotaFiscalAsaasEnum.AGENDADA);
            }
            AsaasNotaFiscal salva = salvarCriada(reserva, clinicaId, criada.id());
            log.info("Nota fiscal Asaas {} agendada na clínica {} para a conta a receber {}.", criada.id(), clinicaId, conta.getId());
            salva = autorizar(salva, acesso);
            versoes.mudou(clinicaId);
            return resposta(salva, config, endereco == SituacaoEndereco.CLIENTE_DA_CLINICA ? avisoClienteDaClinica(denominacaoService.daClinica(clinicaId)) : null);
        } catch (AsaasClinicaApiException e) {
            desfazerReserva(reserva, !procurado || (postEnviado && e.indisponivel()));
            if (e.indisponivel() || e.chaveRecusada()) {
                throw erroDoAsaas(clinicaId, e);
            }
            if (e.naoEncontrado()) {
                clientes.esquecer(clinicaId, paciente.getId());
            }
            log.warn("Asaas recusou a nota fiscal da conta {} na clínica {} (HTTP {}).", conta.getId(), clinicaId, e.status());
            String mensagem = mensagemRecusa(e);
            if (endereco == SituacaoEndereco.CLIENTE_DA_CLINICA) {
                mensagem = mensagem + " " + msgClienteDaClinica(denominacaoService.daClinica(clinicaId));
            }
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, mensagem);
        } catch (RuntimeException e) {
            desfazerReserva(reserva, !procurado || postEnviado);
            throw e;
        }
    }

    private String descricao(String pedida, AsaasConfiguracaoFiscal config) {
        String d = pedida == null || pedida.isBlank() ? config.getDescricaoPadrao() : pedida.trim().replaceAll("\\s+", " ");
        if (TextoFiscal.temDadoClinico(d)) {
            throw new CampoInvalidoException("descricao", MSG_DESCRICAO_CLINICA);
        }
        if (TextoFiscal.temDocumento(d)) {
            throw new CampoInvalidoException("descricao", MSG_DESCRICAO_DOCUMENTO);
        }
        return d;
    }

    private static Impostos impostos(AsaasConfiguracaoFiscal c) {
        return new Impostos(Boolean.TRUE.equals(c.getReterIss()), zero(c.getIss()), zero(c.getPis()), zero(c.getCofins()),
                zero(c.getCsll()), zero(c.getInss()), zero(c.getIr()));
    }

    private static BigDecimal zero(BigDecimal v) {
        return v == null ? BigDecimal.ZERO : v;
    }

    private static boolean abandonada(AsaasNotaFiscal n) {
        LocalDateTime desde = n.getUpdatedAt() != null ? n.getUpdatedAt() : n.getCreatedAt();
        return desde == null || desde.isBefore(LocalDateTime.now().minus(RESERVA_ABANDONADA));
    }

    private AsaasNotaFiscal reservar(String clinicaId, ContaReceber conta, User user, Base base, BigDecimal valor,
                                     String descricao, AsaasNotaFiscal retomada) {
        LocalDateTime agora = LocalDateTime.now();
        AsaasNotaFiscal r = retomada != null ? retomada : AsaasNotaFiscal.builder()
                .clinicaId(clinicaId).contaReceberId(conta.getId()).createdAt(agora).build();
        r.setPacienteId(conta.getPacienteId());
        r.setOrigem(base.origem());
        r.setAsaasPaymentId(base.cobranca() != null ? base.cobranca().getAsaasPaymentId() : null);
        r.setValor(valor);
        r.setDescricao(descricao);
        r.setDataCompetencia(FusoBrasil.hoje(relogio));
        r.mudarStatus(StatusNotaFiscalAsaasEnum.CRIANDO);
        r.setEmitidaPorUserId(user.getId());
        r.setEmitidaPorNome(user.getName());
        r.setEmitidaEm(agora);
        r.setUpdatedAt(agora);
        try {
            return notas.save(r);
        } catch (DuplicateKeyException | OptimisticLockingFailureException e) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, MSG_EMITINDO);
        }
    }

    /** Nota criada por uma tentativa anterior cuja resposta se perdeu (mesma referência externa). */
    private NotaFiscal orfa(Acesso acesso, String notaId) {
        return client.buscarNotasPorReferencia(acesso, notaId).stream()
                .filter(n -> !"CANCELED".equals(n.status()) && !"ERROR".equals(n.status()))
                .findFirst().orElse(null);
    }

    private void desfazerReserva(AsaasNotaFiscal reserva, boolean incerta) {
        try {
            AsaasNotaFiscal atual = notas.findById(reserva.getId()).orElse(null);
            if (atual == null || !atual.getStatus().interna()) {
                return; // o webhook adotou a reserva no meio do caminho
            }
            if (incerta) {
                atual.mudarStatus(StatusNotaFiscalAsaasEnum.INCERTA);
                atual.setUpdatedAt(LocalDateTime.now());
                notas.save(atual);
            } else {
                notas.delete(atual);
            }
        } catch (RuntimeException e) {
            log.error("Não foi possível liberar a reserva da nota fiscal {}: {}", reserva.getId(), e.getClass().getSimpleName());
        }
    }

    private AsaasNotaFiscal salvarCriada(AsaasNotaFiscal reserva, String clinicaId, String invoiceId) {
        try {
            return notas.save(reserva);
        } catch (OptimisticLockingFailureException | DuplicateKeyException e) {
            return notas.findByClinicaIdAndAsaasInvoiceId(clinicaId, invoiceId).orElseThrow(() -> e);
        }
    }

    /** Autoriza a nota agendada. Falha aqui não desfaz nada: a nota existe no Asaas e a situação é atualizada depois. */
    private AsaasNotaFiscal autorizar(AsaasNotaFiscal nota, Acesso acesso) {
        if (nota.getStatus() != StatusNotaFiscalAsaasEnum.AGENDADA) {
            return nota;
        }
        try {
            NotaFiscal autorizada = client.autorizarNotaFiscal(acesso, nota.getAsaasInvoiceId());
            return aplicarComRetentativa(nota, autorizada, null);
        } catch (AsaasClinicaApiException e) {
            log.warn("Autorização da nota fiscal Asaas {} da clínica {} não concluída agora (HTTP {}).",
                    nota.getAsaasInvoiceId(), nota.getClinicaId(), e.status());
            if (e.status() == 401) {
                conexoes.marcarChaveRecusada(nota.getClinicaId());
            }
            return nota;
        }
    }

    // ───────────── situação vinda do Asaas ─────────────

    /**
     * Aplica a situação lida do Asaas (resposta da API ou webhook) sem nunca voltar atrás. Devolve se a nota mudou.
     * Reentrega com a mesma situação só completa dados (número, PDF); evento atrasado é ignorado.
     */
    private boolean registrar(AsaasNotaFiscal n, NotaFiscal d, StatusNotaFiscalAsaasEnum novo, String evento) {
        StatusNotaFiscalAsaasEnum anterior = n.getStatus();
        if (novo == null) {
            novo = anterior;
        }
        boolean mudaStatus = novo != anterior;
        if (mudaStatus && !anterior.podeMudarPara(novo)) {
            return false;
        }
        if (mudaStatus && !Boolean.TRUE.equals(n.getAtiva()) && novo.ativa() && outraAtiva(n)) {
            // Nota com erro reemitida no painel depois que a clínica já emitiu outra pelo Bokka: fica como está
            log.warn("Nota fiscal Asaas {} da clínica {} voltou a valer, mas a conta já tem outra nota ativa.",
                    n.getAsaasInvoiceId(), n.getClinicaId());
            return false;
        }
        if (mudaStatus) {
            n.mudarStatus(novo);
            n.setMensagemPrefeitura(d.mensagem());
        } else if (d.mensagem() != null) {
            n.setMensagemPrefeitura(d.mensagem());
        }
        if (n.getAsaasInvoiceId() == null) n.setAsaasInvoiceId(d.id());
        if (d.numero() != null) n.setNumero(d.numero());
        if (d.codigoVerificacao() != null) n.setCodigoVerificacao(d.codigoVerificacao());
        if (d.rpsSerie() != null) n.setRpsSerie(d.rpsSerie());
        if (d.rpsNumero() != null) n.setRpsNumero(d.rpsNumero());
        if (d.pdfUrl() != null) n.setPdfUrl(d.pdfUrl());
        if (d.xmlUrl() != null) n.setXmlUrl(d.xmlUrl());
        if (evento != null) n.setUltimoEventoAsaas(evento);
        if (mudaStatus && novo == StatusNotaFiscalAsaasEnum.AUTORIZADA && n.getAlerta() == null) {
            // Pagamento desfeito enquanto a nota estava na prefeitura: o alerta vale do mesmo jeito
            alertaPendente(n);
        }
        n.setUpdatedAt(LocalDateTime.now());
        return true;
    }

    private boolean outraAtiva(AsaasNotaFiscal n) {
        return notas.findByClinicaIdAndContaReceberIdAndAtivaTrue(n.getClinicaId(), n.getContaReceberId())
                .filter(o -> !o.getId().equals(n.getId())).isPresent();
    }

    /**
     * Na autorização: vinculada só olha a própria cobrança; avulsa só alerta se um pagamento desfeito depois da emissão
     * deixou a conta com menos que o valor da nota.
     */
    private void alertaPendente(AsaasNotaFiscal n) {
        List<AsaasCobrancaPaciente> desfeitas = cobrancas.findByClinicaIdAndContaReceberId(n.getClinicaId(), n.getContaReceberId())
                .stream().filter(c -> c.getStatus() == StatusCobrancaAsaasEnum.CONTESTADA || c.getStatus() == StatusCobrancaAsaasEnum.ESTORNADA)
                .filter(c -> n.getOrigem() == OrigemNotaFiscalAsaasEnum.COBRANCA_ASAAS
                        ? c.getAsaasPaymentId() != null && c.getAsaasPaymentId().equals(n.getAsaasPaymentId())
                        : depoisDaEmissao(c, n) && contaFicouAbaixoDaNota(n))
                .toList();
        if (desfeitas.isEmpty()) {
            return;
        }
        boolean chargeback = desfeitas.stream().anyMatch(c -> c.getStatus() == StatusCobrancaAsaasEnum.CONTESTADA);
        n.setAlerta(chargeback ? Alerta.CHARGEBACK : Alerta.ESTORNO);
        n.setAlertaEm(LocalDateTime.now());
    }

    private static boolean depoisDaEmissao(AsaasCobrancaPaciente c, AsaasNotaFiscal n) {
        return n.getEmitidaEm() == null || c.getUpdatedAt() == null || !c.getUpdatedAt().isBefore(n.getEmitidaEm());
    }

    /** O recebido atual da conta ficou abaixo do valor da nota: algum valor que ela cobria saiu. */
    private boolean contaFicouAbaixoDaNota(AsaasNotaFiscal n) {
        BigDecimal recebido = contas.findByIdAndClinicaId(n.getContaReceberId(), n.getClinicaId())
                .map(c -> dinheiro(c.getValorPago())).orElse(BigDecimal.ZERO);
        return n.getValor() != null && n.getValor().compareTo(recebido) > 0;
    }

    /** Salva a situação lida do Asaas; concorrência com o webhook relê e reaplica. */
    private AsaasNotaFiscal aplicarComRetentativa(AsaasNotaFiscal nota, NotaFiscal dados, String evento) {
        AsaasNotaFiscal atual = nota;
        for (int tentativa = 1; ; tentativa++) {
            StatusNotaFiscalAsaasEnum antes = atual.getStatus();
            if (!registrar(atual, dados, StatusNotaFiscalAsaasEnum.doAsaas(dados.status()), evento)) {
                return atual;
            }
            try {
                AsaasNotaFiscal salva = notas.save(atual);
                depoisDeMudar(salva, antes);
                return salva;
            } catch (OptimisticLockingFailureException e) {
                if (tentativa >= TENTATIVAS) {
                    throw e;
                }
                atual = notas.findById(nota.getId()).orElseThrow(() -> e);
            }
        }
    }

    private void depoisDeMudar(AsaasNotaFiscal n, StatusNotaFiscalAsaasEnum antes) {
        if (n.getStatus() != antes && n.getStatus() == StatusNotaFiscalAsaasEnum.AUTORIZADA) {
            // A emissão da nota é tarifada pelo Asaas: o saldo mudou
            saldoAsaas.invalidar(n.getClinicaId());
        }
        versoes.mudou(n.getClinicaId());
    }

    // ───────────── webhook ─────────────

    /**
     * Evento INVOICE_* do webhook (o nó {@code invoice}). Nota que o Bokka não conhece (emitida no painel do Asaas) é
     * ignorada; a reserva cuja resposta se perdeu é adotada pela referência externa. Concorrência sobe para o webhook
     * tentar de novo.
     */
    public String webhook(String clinicaId, String evento, NotaFiscal dados) {
        if (dados.id() == null) {
            return com.example.demo.model.AsaasFinanceiroWebhookEvento.IGNORADO_EVENTO_NAO_TRATADO;
        }
        AsaasNotaFiscal n = notas.findByClinicaIdAndAsaasInvoiceId(clinicaId, dados.id())
                .orElseGet(() -> adotarReserva(clinicaId, dados));
        if (n == null) {
            return com.example.demo.model.AsaasFinanceiroWebhookEvento.IGNORADO_NOTA_DESCONHECIDA;
        }
        StatusNotaFiscalAsaasEnum novo = switch (evento) {
            case "INVOICE_SYNCHRONIZED" -> StatusNotaFiscalAsaasEnum.SINCRONIZADA;
            case "INVOICE_AUTHORIZED" -> StatusNotaFiscalAsaasEnum.AUTORIZADA;
            case "INVOICE_PROCESSING_CANCELLATION" -> StatusNotaFiscalAsaasEnum.CANCELANDO;
            case "INVOICE_CANCELED" -> StatusNotaFiscalAsaasEnum.CANCELADA;
            case "INVOICE_CANCELLATION_DENIED" -> StatusNotaFiscalAsaasEnum.CANCELAMENTO_RECUSADO;
            case "INVOICE_ERROR" -> StatusNotaFiscalAsaasEnum.ERRO;
            default -> StatusNotaFiscalAsaasEnum.doAsaas(dados.status());
        };
        if (novo == null && n.getStatus().interna()) {
            novo = StatusNotaFiscalAsaasEnum.AGENDADA;
        }
        StatusNotaFiscalAsaasEnum antes = n.getStatus();
        if (!registrar(n, dados, novo, evento)) {
            return com.example.demo.model.AsaasFinanceiroWebhookEvento.IGNORADO_FORA_DE_ORDEM;
        }
        AsaasNotaFiscal salva = notas.save(n);
        if (salva.getStatus() != antes) {
            log.info("Nota fiscal Asaas {} da clínica {}: {} para {}.", dados.id(), clinicaId, antes, salva.getStatus());
        }
        depoisDeMudar(salva, antes);
        return com.example.demo.model.AsaasFinanceiroWebhookEvento.PROCESSADO;
    }

    private AsaasNotaFiscal adotarReserva(String clinicaId, NotaFiscal dados) {
        if (dados.externalReference() == null) {
            return null;
        }
        return notas.findByIdAndClinicaId(dados.externalReference(), clinicaId)
                .filter(n -> n.getStatus().interna() && n.getAsaasInvoiceId() == null)
                .orElse(null);
    }

    /**
     * Pagamento desfeito (estorno total ou chargeback) em conta com nota autorizada: só marca o alerta para a clínica
     * decidir. Nunca cancela a nota sozinho. Atualização atômica, sem disputar versão com o webhook da nota.
     */
    public void alertarPagamentoDesfeito(String clinicaId, String contaReceberId, String asaasPaymentId, boolean tirouValor,
                                         Alerta alerta) {
        Query query = Query.query(Criteria.where("clinicaId").is(clinicaId).and("contaReceberId").is(contaReceberId)
                .and("ativa").is(true).and("status").in(StatusNotaFiscalAsaasEnum.AUTORIZADA, StatusNotaFiscalAsaasEnum.CANCELAMENTO_RECUSADO));
        boolean alertou = false;
        for (AsaasNotaFiscal n : mongoTemplate.find(query, AsaasNotaFiscal.class)) {
            // Vinculada: só o pagamento da própria nota. Avulsa: só se o desfeito tirou da conta o que a nota cobre
            boolean afeta = n.getOrigem() == OrigemNotaFiscalAsaasEnum.COBRANCA_ASAAS
                    ? asaasPaymentId != null && asaasPaymentId.equals(n.getAsaasPaymentId())
                    : tirouValor && contaFicouAbaixoDaNota(n);
            if (!afeta) {
                continue;
            }
            LocalDateTime agora = LocalDateTime.now();
            Update update = new Update().set("alerta", alerta).set("alertaEm", agora).set("updatedAt", agora).inc("versao", 1L);
            Query daNota = Query.query(Criteria.where("_id").is(n.getId()).and("ativa").is(true));
            alertou |= mongoTemplate.updateFirst(daNota, update, AsaasNotaFiscal.class).getModifiedCount() > 0;
        }
        if (alertou) {
            log.warn("Conta a receber {} da clínica {} tem nota fiscal autorizada e o pagamento foi desfeito ({}).",
                    contaReceberId, clinicaId, alerta);
            versoes.mudou(clinicaId);
        }
    }

    // ───────────── atualizar situação ─────────────

    /**
     * Botão Atualizar situação: lê a nota no Asaas e aplica (sem voltar atrás). Nota agendada é autorizada de novo.
     * Reserva incerta procura a nota pela referência; sem nada no Asaas, a reserva é liberada para emitir de novo.
     */
    public NotaFiscalResponse atualizar(User user, String id) {
        String clinicaId = user.getClinicaId();
        AsaasNotaFiscal n = daClinica(clinicaId, id);
        ConexaoAtiva conexao = conexoes.conexaoAtiva(clinicaId);
        AsaasConfiguracaoFiscal config = configuracoes.findByClinicaId(clinicaId).orElse(null);
        try {
            if (n.getStatus().interna()) {
                if (n.getStatus() == StatusNotaFiscalAsaasEnum.CRIANDO && !abandonada(n)) {
                    throw new ResponseStatusException(HttpStatus.CONFLICT, MSG_EMITINDO);
                }
                NotaFiscal achada = orfa(conexao.acesso(), n.getId());
                if (achada == null) {
                    notas.delete(n);
                    versoes.mudou(clinicaId);
                    throw new ResponseStatusException(HttpStatus.CONFLICT, MSG_NAO_CRIADA);
                }
                StatusNotaFiscalAsaasEnum st = StatusNotaFiscalAsaasEnum.doAsaas(achada.status());
                registrar(n, achada, st != null ? st : StatusNotaFiscalAsaasEnum.AGENDADA, null);
                n = salvarCriada(n, clinicaId, achada.id());
                versoes.mudou(clinicaId);
            } else {
                n = aplicarComRetentativa(n, client.consultarNotaFiscal(conexao.acesso(), n.getAsaasInvoiceId()), null);
            }
            n = autorizar(n, conexao.acesso());
            return resposta(n, config, null);
        } catch (AsaasClinicaApiException e) {
            throw erroDoAsaas(clinicaId, e);
        }
    }

    // ───────────── cancelar ─────────────

    /** Só nota autorizada, em município cuja prefeitura aceita cancelar pela API. A nota nunca é apagada. */
    public NotaFiscalResponse cancelar(User user, String id) {
        String clinicaId = user.getClinicaId();
        AsaasNotaFiscal n = daClinica(clinicaId, id);
        if (n.getStatus() != StatusNotaFiscalAsaasEnum.AUTORIZADA) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, MSG_SO_AUTORIZADA);
        }
        AsaasConfiguracaoFiscal config = configuracoes.findByClinicaId(clinicaId).orElse(null);
        Boolean suporta = config == null ? null : config.getSuportaCancelamento();
        if (suporta == null) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, MSG_CANCELAMENTO_DESCONHECIDO);
        }
        if (!suporta) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, MSG_SEM_CANCELAMENTO);
        }
        ConexaoAtiva conexao = conexoes.conexaoAtiva(clinicaId);
        NotaFiscal resposta;
        try {
            resposta = client.cancelarNotaFiscal(conexao.acesso(), n.getAsaasInvoiceId());
        } catch (AsaasClinicaApiException e) {
            throw erroDoAsaas(clinicaId, e);
        }
        StatusNotaFiscalAsaasEnum st = StatusNotaFiscalAsaasEnum.doAsaas(resposta.status());
        NotaFiscal dados = st == null || st == StatusNotaFiscalAsaasEnum.AUTORIZADA
                ? new NotaFiscal(resposta.id(), "PROCESSING_CANCELLATION", resposta.mensagem(), resposta.payment(),
                        resposta.customer(), resposta.valor(), resposta.competencia(), resposta.numero(),
                        resposta.codigoVerificacao(), resposta.rpsSerie(), resposta.rpsNumero(), resposta.pdfUrl(),
                        resposta.xmlUrl(), resposta.externalReference())
                : resposta;
        LocalDateTime agora = LocalDateTime.now();
        AsaasNotaFiscal atual = n;
        for (int tentativa = 1; ; tentativa++) {
            atual.setCanceladaPorUserId(user.getId());
            atual.setCanceladaPorNome(user.getName());
            atual.setCanceladaEm(agora);
            StatusNotaFiscalAsaasEnum antes = atual.getStatus();
            registrar(atual, dados, StatusNotaFiscalAsaasEnum.doAsaas(dados.status()), null);
            try {
                atual = notas.save(atual);
                depoisDeMudar(atual, antes);
                break;
            } catch (OptimisticLockingFailureException e) {
                if (tentativa >= TENTATIVAS) {
                    throw e;
                }
                atual = notas.findById(n.getId()).orElseThrow(() -> e);
            }
        }
        log.info("Cancelamento da nota fiscal Asaas {} pedido na clínica {}.", atual.getAsaasInvoiceId(), clinicaId);
        return resposta(atual, config, null);
    }

    private ResponseStatusException erroDoAsaas(String clinicaId, AsaasClinicaApiException e) {
        if (e.indisponivel()) {
            return new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, MSG_ASAAS_FORA);
        }
        if (e.status() == 403) {
            // Chave válida sem a permissão de notas fiscais: a conexão continua valendo para as cobranças
            return new ResponseStatusException(HttpStatus.CONFLICT, MSG_SEM_PERMISSAO);
        }
        if (e.chaveRecusada()) {
            conexoes.marcarChaveRecusada(clinicaId);
            return new ResponseStatusException(HttpStatus.CONFLICT, ConexaoAsaasFinanceiroService.AVISO_CHAVE_RECUSADA);
        }
        log.warn("Asaas recusou a operação de nota fiscal na clínica {} (HTTP {}).", clinicaId, e.status());
        return new ResponseStatusException(HttpStatus.BAD_REQUEST, mensagemRecusa(e));
    }

    // ───────────── consultas ─────────────

    public NotaFiscalResponse consultar(User user, String id) {
        String clinicaId = user.getClinicaId();
        return resposta(daClinica(clinicaId, id), configuracoes.findByClinicaId(clinicaId).orElse(null), null);
    }

    /** Notas da conta (mais recente primeiro), a prévia da próxima emissão e se a clínica está apta (com cache). */
    public NotasDaContaResponse porConta(User user, String contaReceberId) {
        String clinicaId = user.getClinicaId();
        ContaReceber conta = contas.findByIdAndClinicaId(contaReceberId, clinicaId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, MSG_CONTA_NAO_ENCONTRADA));
        AsaasConfiguracaoFiscal config = configuracoes.findByClinicaId(clinicaId).orElse(null);
        Base base = base(clinicaId, conta);
        List<AsaasNotaFiscal> daConta = notas.findByClinicaIdAndContaReceberIdOrderByCreatedAtDesc(clinicaId, conta.getId());
        List<NotaFiscalResponse> lista = daConta.stream().map(n -> resposta(n, config, null)).toList();
        // Só quando o botão de emitir pode aparecer: o polling da conta com nota em andamento nunca chama o Asaas
        boolean podeEmitir = base.bloqueio() == null && daConta.stream().noneMatch(n -> Boolean.TRUE.equals(n.getAtiva()));
        ConfiguracaoFiscalAsaasService.Aptidao aptidao = podeEmitir ? configuracaoFiscal.aptidao(clinicaId) : null;
        String descricaoPadrao = config != null && config.getDescricaoPadrao() != null && !config.getDescricaoPadrao().isBlank()
                ? config.getDescricaoPadrao() : TextoFiscal.DESCRICAO_PADRAO;
        return new NotasDaContaResponse(conta.getId(), base.recebido(), base.origem(), base.bloqueio(),
                aptidao == null ? null : aptidao.apta(), aptidao == null ? null : aptidao.aviso(), descricaoPadrao, lista);
    }

    /** Listagem por paciente, conta e período (data de competência), sempre da clínica do usuário. */
    static final int MAX_CONTAS = 200;
    static final String MSG_CONTAS_MAXIMO = "Informe no máximo " + MAX_CONTAS + " contas.";
    static final String MSG_CONTAS_VAZIO = "Informe ao menos uma conta.";
    static final String MSG_CONTAS_INVALIDA = "Identificador de conta inválido.";

    /**
     * Uma nota por conta pedida, para o selo da lista de contas a receber: a ativa (só pode haver uma) ou, sem ativa, a
     * mais recente. Conta sem nota não aparece. Contas de outra clínica são ignoradas pelo filtro da clínica.
     */
    public PaginaNotasResponse porContas(User user, String contaReceberIds) {
        List<String> ids = java.util.Arrays.stream(contaReceberIds.split(",")).map(String::trim).filter(v -> !v.isEmpty())
                .distinct().toList();
        if (ids.isEmpty()) throw new CampoInvalidoException("contaReceberIds", MSG_CONTAS_VAZIO);
        if (ids.size() > MAX_CONTAS) throw new CampoInvalidoException("contaReceberIds", MSG_CONTAS_MAXIMO);
        if (ids.stream().anyMatch(v -> v.length() > 64)) throw new CampoInvalidoException("contaReceberIds", MSG_CONTAS_INVALIDA);
        String clinicaId = user.getClinicaId();
        Query query = Query.query(Criteria.where("clinicaId").is(clinicaId).and("contaReceberId").in(ids))
                .with(Sort.by(Sort.Direction.DESC, "createdAt"));
        java.util.Map<String, AsaasNotaFiscal> porConta = new java.util.LinkedHashMap<>();
        for (AsaasNotaFiscal n : mongoTemplate.find(query, AsaasNotaFiscal.class)) {
            AsaasNotaFiscal atual = porConta.get(n.getContaReceberId());
            if (atual == null || (!Boolean.TRUE.equals(atual.getAtiva()) && Boolean.TRUE.equals(n.getAtiva()))) {
                porConta.put(n.getContaReceberId(), n);
            }
        }
        AsaasConfiguracaoFiscal config = configuracoes.findByClinicaId(clinicaId).orElse(null);
        List<NotaFiscalResponse> lista = porConta.values().stream()
                .sorted(java.util.Comparator.comparing(AsaasNotaFiscal::getCreatedAt,
                        java.util.Comparator.nullsLast(java.util.Comparator.reverseOrder())))
                .map(n -> resposta(n, config, null)).toList();
        return new PaginaNotasResponse(lista, lista.size(), 0, lista.size());
    }

    public PaginaNotasResponse listar(User user, String pacienteId, String contaReceberId, LocalDate de, LocalDate ate,
                                      int pagina, int tamanho) {
        if (pagina < 0 || pagina > ConfiguracaoFiscalAsaasService.MAX_PAGINA) throw new CampoInvalidoException("pagina", MSG_PAGINA);
        if (tamanho < 1 || tamanho > 100) throw new CampoInvalidoException("tamanho", MSG_TAMANHO);
        if (de != null && ate != null && de.isAfter(ate)) throw new CampoInvalidoException("de", MSG_PERIODO);
        String clinicaId = user.getClinicaId();
        Criteria c = Criteria.where("clinicaId").is(clinicaId);
        if (pacienteId != null && !pacienteId.isBlank()) c = c.and("pacienteId").is(pacienteId);
        if (contaReceberId != null && !contaReceberId.isBlank()) c = c.and("contaReceberId").is(contaReceberId);
        if (de != null || ate != null) {
            Criteria periodo = Criteria.where("dataCompetencia");
            if (de != null) periodo = periodo.gte(de);
            if (ate != null) periodo = periodo.lte(ate);
            c = new Criteria().andOperator(c, periodo);
        }
        Query query = Query.query(c);
        long total = mongoTemplate.count(query, AsaasNotaFiscal.class);
        query.with(Sort.by(Sort.Direction.DESC, "createdAt")).skip((long) pagina * tamanho).limit(tamanho);
        AsaasConfiguracaoFiscal config = configuracoes.findByClinicaId(clinicaId).orElse(null);
        List<NotaFiscalResponse> lista = mongoTemplate.find(query, AsaasNotaFiscal.class).stream()
                .map(n -> resposta(n, config, null)).toList();
        return new PaginaNotasResponse(lista, total, pagina, tamanho);
    }

    private AsaasNotaFiscal daClinica(String clinicaId, String id) {
        return notas.findByIdAndClinicaId(id, clinicaId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, MSG_NOTA_NAO_ENCONTRADA));
    }

    private static NotaFiscalResponse resposta(AsaasNotaFiscal n, AsaasConfiguracaoFiscal config, String aviso) {
        boolean podeCancelar = n.getStatus() == StatusNotaFiscalAsaasEnum.AUTORIZADA && config != null
                && Boolean.TRUE.equals(config.getSuportaCancelamento());
        if (aviso == null && (n.getStatus() == StatusNotaFiscalAsaasEnum.AGENDADA
                || n.getStatus() == StatusNotaFiscalAsaasEnum.SINCRONIZADA || n.getStatus().interna())) {
            aviso = AVISO_EM_PROCESSAMENTO;
        }
        String alertaMensagem = n.getAlerta() == null ? null
                : n.getAlerta() == Alerta.CHARGEBACK ? ALERTA_CHARGEBACK : ALERTA_ESTORNO;
        return new NotaFiscalResponse(n.getId(), n.getContaReceberId(), n.getPacienteId(), n.getOrigem(), n.getStatus(),
                n.getValor(), n.getDataCompetencia(), n.getDescricao(), n.getNumero(), n.getCodigoVerificacao(),
                n.getRpsSerie(), n.getRpsNumero(), n.getPdfUrl(), n.getXmlUrl(), n.getMensagemPrefeitura(), podeCancelar,
                n.getAlerta() == null ? null : n.getAlerta().name(), alertaMensagem, n.getEmitidaPorNome(), n.getEmitidaEm(),
                n.getCanceladaPorNome(), n.getCanceladaEm(), n.getUpdatedAt(), aviso);
    }

    private static String reais(BigDecimal v) {
        return String.format(PT_BR, "%,.2f", v);
    }

    private static String mensagemRecusa(AsaasClinicaApiException e) {
        return e.descricoes().isEmpty() ? MSG_ASAAS_RECUSOU
                : MSG_ASAAS_RECUSOU + " " + DadosPessoais.semDocumentos(String.join(" ", e.descricoes()));
    }
}
