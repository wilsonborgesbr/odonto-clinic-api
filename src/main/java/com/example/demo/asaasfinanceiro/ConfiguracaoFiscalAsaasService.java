package com.example.demo.asaasfinanceiro;

import com.example.demo.asaasfinanceiro.AsaasClinicaClient.Acesso;
import com.example.demo.enums.DenominacaoEnum;
import com.example.demo.service.DenominacaoService;
import com.example.demo.asaasfinanceiro.AsaasClinicaClient.InformacoesFiscais;
import com.example.demo.asaasfinanceiro.AsaasClinicaClient.OpcoesMunicipais;
import com.example.demo.asaasfinanceiro.AsaasClinicaClient.PaginaServicos;
import com.example.demo.asaasfinanceiro.ConexaoAsaasFinanceiroService.ConexaoAtiva;
import com.example.demo.dto.NotaFiscalAsaasDTOs.PadroesFiscaisRequest;
import com.example.demo.dto.NotaFiscalAsaasDTOs.PadroesFiscaisResponse;
import com.example.demo.dto.NotaFiscalAsaasDTOs.ServicoMunicipalResponse;
import com.example.demo.dto.NotaFiscalAsaasDTOs.ServicosMunicipaisResponse;
import com.example.demo.dto.NotaFiscalAsaasDTOs.SituacaoFiscalResponse;
import com.example.demo.exception.CampoInvalidoException;
import com.example.demo.model.AsaasConfiguracaoFiscal;
import com.example.demo.model.User;
import com.example.demo.repository.AsaasConfiguracaoFiscalRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;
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
 * Configuração de NFS-e da clínica. A parte sensível (inscrição municipal, regime, certificado e senha da prefeitura)
 * fica no painel do Asaas e só é lida como indicador; aqui se guardam os padrões de emissão. Só proprietário e sócio.
 * Nunca registra em log a chave, o corpo das respostas do Asaas nem textos digitados pela clínica.
 */
@Service
public class ConfiguracaoFiscalAsaasService {

    private static final Logger log = LoggerFactory.getLogger(ConfiguracaoFiscalAsaasService.class);

    static final String MSG_SO_GESTOR = "Somente o proprietário ou sócio pode configurar a emissão de notas fiscais.";
    static String msgConecte(DenominacaoEnum termo) {
        return "Conecte a conta Asaas " + termo.da() + " para configurar a emissão de notas fiscais.";
    }
    static final String MSG_ASAAS_FORA = "O Asaas não respondeu. Tente novamente em alguns minutos.";
    static final String MSG_SEM_PERMISSAO_FISCAL = "A chave de API conectada não tem permissão para consultar as informações "
            + "fiscais no Asaas. Gere uma chave com acesso às notas fiscais e conecte a conta novamente.";
    static String avisoDadosFiscaisPendentes(DenominacaoEnum termo) {
        return "Os dados fiscais " + termo.da() + " ainda não foram configurados no Asaas. "
            + "Cadastre a inscrição municipal, o regime tributário e o certificado digital no painel do Asaas, na área de "
            + "notas fiscais, e depois clique em Verificar novamente.";
    }
    static final String AVISO_CREDENCIAL = "A credencial da prefeitura (certificado digital, token ou usuário e senha) ainda não "
            + "foi enviada ao Asaas. Envie a credencial no painel do Asaas, na área de notas fiscais, e depois clique em Verificar novamente.";
    static final String AVISO_PESSOA_FISICA = "A emissão de notas fiscais exige uma conta Asaas de pessoa jurídica (CNPJ). "
            + "A conta conectada é de pessoa física.";
    /** Código do Asaas para recurso que só existe em conta de pessoa jurídica (visto no sandbox em municipalOptions). */
    static final String CODIGO_PESSOA_FISICA = "invalid_person_type";
    static final String AVISO_MUNICIPIO = "O município da conta Asaas não está disponível para emissão de notas fiscais pelo Asaas.";
    static final String AVISO_PADROES = "Escolha o serviço municipal e confira as alíquotas para liberar a emissão de notas fiscais.";
    static final String ORIENTACAO_MANUAL = "A prefeitura da conta não oferece a lista de serviços pelo Asaas (por exemplo, "
            + "no Portal Nacional). Informe o código e o nome do serviço municipal conforme o cadastro da prefeitura.";
    static final String MSG_SERVICO_OBRIGATORIO = "Escolha o serviço municipal da lista ou informe o código do serviço.";
    static final String MSG_SERVICO_DUPLO = "Informe o serviço da lista ou o código manual, não os dois.";
    static final String MSG_DESCRICAO_CLINICA = "A descrição padrão não pode citar procedimento, dente, face ou diagnóstico. "
            + "Use um texto administrativo, como \"" + TextoFiscal.DESCRICAO_PADRAO + "\".";
    static final String MSG_DESCRICAO_DOCUMENTO = "A descrição padrão não pode conter número de documento.";
    static final String MSG_BUSCA = "A busca pode ter no máximo 100 caracteres.";
    static final String MSG_PAGINA = "Página inválida.";
    static final String MSG_TAMANHO = "O tamanho da página deve ficar entre 1 e 100.";
    static final int MAX_PAGINA = 10_000;
    static String avisoEmissaoIndisponivel(DenominacaoEnum termo) {
        return "A emissão de notas fiscais ainda não está liberada para " + termo.a() + ". "
                + "Peça ao proprietário ou sócio para concluir a configuração fiscal.";
    }

    static String avisoEmissaoSemResposta(DenominacaoEnum termo) {
        return "Não foi possível confirmar no Asaas se " + termo.a() + " está " + termo.apta()
                + " a emitir notas fiscais. Tente novamente em alguns minutos.";
    }
    /** Aptidão confirmada (sim ou não) vale por este tempo; sem resposta do Asaas, só por {@link #APTIDAO_SEM_RESPOSTA}. */
    static final java.time.Duration APTIDAO_VALIDA = java.time.Duration.ofMinutes(5);
    static final java.time.Duration APTIDAO_SEM_RESPOSTA = java.time.Duration.ofSeconds(30);
    private static final int TENTATIVAS_GRAVACAO = 3;

    /** Resultado de uma consulta ao Asaas feita com prazo. */
    private record Consulta<T>(T dados, AsaasClinicaApiException erro) {
        boolean ok() { return erro == null; }
        boolean chaveInvalida() { return erro != null && erro.status() == 401; }
        boolean semPermissao() { return erro != null && erro.status() == 403; }
        boolean recusada() { return erro != null && !erro.indisponivel() && !erro.chaveRecusada(); }
        boolean pessoaFisica() { return erro != null && erro.temCodigo(CODIGO_PESSOA_FISICA); }
    }

    private final AsaasConfiguracaoFiscalRepository repository;
    private final ConexaoAsaasFinanceiroService conexoes;
    private final AsaasClinicaClient client;
    private final AsaasFinanceiroProperties props;
    private final Executor executor;
    private final DenominacaoService denominacaoService;
    /** Uma consulta por clínica de cada vez: as linhas da tabela que pedem juntas esperam a mesma resposta. */
    private final java.util.concurrent.ConcurrentHashMap<String, CompletableFuture<Aptidao>> aptidoes =
            new java.util.concurrent.ConcurrentHashMap<>();

    /**
     * Indicador mínimo para quem emite notas (sem dados da configuração): {@code apta} nulo quando o Asaas não respondeu.
     */
    public record Aptidao(Boolean apta, String aviso, long expiraEmNanos) {
        boolean valida() {
            return System.nanoTime() < expiraEmNanos;
        }
    }

    public ConfiguracaoFiscalAsaasService(AsaasConfiguracaoFiscalRepository repository, ConexaoAsaasFinanceiroService conexoes,
                                          AsaasClinicaClient client, AsaasFinanceiroProperties props,
                                          @Qualifier(ASAAS_FINANCEIRO_CONSULTA_EXECUTOR) Executor executor,
                                          DenominacaoService denominacaoService) {
        this.repository = repository;
        this.denominacaoService = denominacaoService;
        this.conexoes = conexoes;
        this.client = client;
        this.props = props;
        this.executor = executor;
    }

    // ───────────── situação ─────────────

    /** Lê no Asaas (em paralelo, com prazo) se a conta está apta a emitir. Nunca falha por causa do Asaas. */
    public SituacaoFiscalResponse situacao(User user) {
        exigirGestor(user);
        SituacaoFiscalResponse s = situacaoDaClinica(user.getClinicaId());
        // O Verificar novamente do gestor também atualiza o que os demais usuários veem
        aptidoes.put(user.getClinicaId(), CompletableFuture.completedFuture(aptidao(s, denominacaoService.daClinica(user.getClinicaId()))));
        return s;
    }

    // ───────────── aptidão (para quem emite) ─────────────

    /**
     * Se a clínica está apta a emitir, com cache por clínica: a tela pode perguntar a cada conta sem chamar o Asaas a
     * cada vez. Nunca falha; erro inesperado vira {@code apta} nulo.
     */
    public Aptidao aptidao(String clinicaId) {
        CompletableFuture<Aptidao> nova = new CompletableFuture<>();
        CompletableFuture<Aptidao> vigente = aptidoes.compute(clinicaId, (k, atual) ->
                atual != null && (!atual.isDone() || (!atual.isCompletedExceptionally() && atual.join().valida())) ? atual : nova);
        if (vigente == nova) {
            // Tudo que lê o banco fica dentro do try: a consulta pendente já está no cache e precisa sempre concluir
            DenominacaoEnum termo = DenominacaoEnum.CLINICA;
            try {
                termo = denominacaoService.daClinica(clinicaId);
                nova.complete(aptidao(situacaoDaClinica(clinicaId), termo));
            } catch (RuntimeException e) {
                log.warn("Não foi possível avaliar a aptidão fiscal da clínica {}: {}", clinicaId, e.getClass().getSimpleName());
                nova.complete(new Aptidao(null, avisoEmissaoSemResposta(termo), System.nanoTime() + APTIDAO_SEM_RESPOSTA.toNanos()));
            }
        }
        try {
            return vigente.join();
        } catch (RuntimeException e) {
            return new Aptidao(null, avisoEmissaoSemResposta(DenominacaoEnum.CLINICA), 0);
        }
    }

    /** Conexão, desconexão ou chave recusada mudam a aptidão: a próxima consulta lê de novo. */
    public void invalidarAptidao(String clinicaId) {
        if (clinicaId != null) {
            aptidoes.remove(clinicaId);
        }
    }

    @org.springframework.context.event.EventListener
    public void chaveRecusada(ChaveAsaasRecusadaEvento evento) {
        invalidarAptidao(evento.clinicaId());
    }

    private static Aptidao aptidao(SituacaoFiscalResponse s, DenominacaoEnum termo) {
        if (s.aptaParaEmitir()) {
            return new Aptidao(true, null, System.nanoTime() + APTIDAO_VALIDA.toNanos());
        }
        if (Boolean.FALSE.equals(s.contaPessoaJuridica())) {
            return new Aptidao(false, AVISO_PESSOA_FISICA, System.nanoTime() + APTIDAO_VALIDA.toNanos());
        }
        if (MSG_ASAAS_FORA.equals(s.aviso())) {
            return new Aptidao(null, avisoEmissaoSemResposta(termo), System.nanoTime() + APTIDAO_SEM_RESPOSTA.toNanos());
        }
        return new Aptidao(false, avisoEmissaoIndisponivel(termo), System.nanoTime() + APTIDAO_VALIDA.toNanos());
    }

    private SituacaoFiscalResponse situacaoDaClinica(String clinicaId) {
        AsaasConfiguracaoFiscal config = repository.findByClinicaId(clinicaId).orElse(null);
        ConexaoAtiva conexao;
        try {
            conexao = conexoes.conexaoAtiva(clinicaId);
        } catch (ResponseStatusException e) {
            return semAsaas(config, false, motivoSemConexao(e));
        }
        Acesso acesso = conexao.acesso();

        long prazo = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(props.consultaTimeoutMs());
        CompletableFuture<InformacoesFiscais> fFiscal = disparar(() -> client.informacoesFiscais(acesso));
        CompletableFuture<OpcoesMunicipais> fMunicipio = disparar(() -> client.opcoesMunicipais(acesso));
        Consulta<InformacoesFiscais> fiscal = aguardar(fFiscal, prazo);
        Consulta<OpcoesMunicipais> municipio = aguardar(fMunicipio, prazo);

        if (fiscal.chaveInvalida() || municipio.chaveInvalida()) {
            conexoes.marcarChaveRecusada(clinicaId);
            return semAsaas(config, false, ConexaoAsaasFinanceiroService.AVISO_CHAVE_RECUSADA);
        }
        if (fiscal.semPermissao() || municipio.semPermissao()) {
            return semAsaas(config, true, MSG_SEM_PERMISSAO_FISCAL);
        }
        if (fiscal.pessoaFisica() || municipio.pessoaFisica()) {
            // Conta de pessoa física: não é o município que está fora, a NFS-e simplesmente não existe para ela
            return new SituacaoFiscalResponse(true, true, false, null, null, null, null,
                    config == null ? null : config.getSuportaCancelamento(), null, null, null, padroes(config), false,
                    AVISO_PESSOA_FISICA);
        }

        Boolean configurados = fiscal.ok() ? fiscal.dados() != null : null;
        Boolean integrado = municipio.ok() ? Boolean.TRUE : municipio.recusada() ? Boolean.FALSE : null;
        OpcoesMunicipais opcoes = municipio.ok() ? municipio.dados() : null;
        InformacoesFiscais info = fiscal.ok() ? fiscal.dados() : null;
        if (opcoes != null && opcoes.suportaCancelamento() != null && config != null) {
            config = gravarSuportaCancelamento(config, opcoes.suportaCancelamento());
        }

        // O município exige alguma credencial (certificado, token ou usuário e senha): sem ela enviada, a prefeitura recusa
        boolean semCredencial = opcoes != null && opcoes.tipoAutenticacao() != null && info != null
                && !info.credencialPrefeituraEnviada();
        boolean apta = Boolean.TRUE.equals(integrado) && Boolean.TRUE.equals(configurados) && !semCredencial
                && config != null && config.completa();
        String aviso;
        if (!fiscal.ok() && !municipio.ok()) {
            aviso = MSG_ASAAS_FORA;
        } else if (Boolean.FALSE.equals(integrado)) {
            aviso = AVISO_MUNICIPIO;
        } else if (Boolean.FALSE.equals(configurados)) {
            aviso = avisoDadosFiscaisPendentes(denominacaoService.daClinica(clinicaId));
        } else if (semCredencial) {
            aviso = AVISO_CREDENCIAL;
        } else if (configurados == null || integrado == null) {
            aviso = MSG_ASAAS_FORA;
        } else {
            aviso = apta ? null : AVISO_PADROES;
        }
        return new SituacaoFiscalResponse(true, fiscal.ok() || municipio.ok(), municipio.ok() ? Boolean.TRUE : null,
                integrado, configurados,
                info == null ? null : info.credencialPrefeituraEnviada(),
                opcoes == null ? null : opcoes.tipoAutenticacao(),
                opcoes != null ? opcoes.suportaCancelamento() : config == null ? null : config.getSuportaCancelamento(),
                info == null ? null : info.simplesNacional(),
                info == null ? null : info.regimeSimplesNacional(),
                opcoes == null ? null : opcoes.ajudaCodigoServico(),
                padroes(config), apta, aviso);
    }

    private SituacaoFiscalResponse semAsaas(AsaasConfiguracaoFiscal config, boolean conectado, String aviso) {
        return new SituacaoFiscalResponse(conectado, false, null, null, null, null, null,
                config == null ? null : config.getSuportaCancelamento(), null, null, null, padroes(config), false, aviso);
    }

    /** Valor lido do Asaas; perder a corrida para uma gravação simultânea não importa (a próxima leitura grava). */
    private AsaasConfiguracaoFiscal gravarSuportaCancelamento(AsaasConfiguracaoFiscal config, boolean suporta) {
        if (Objects.equals(config.getSuportaCancelamento(), suporta)) {
            return config;
        }
        config.setSuportaCancelamento(suporta);
        try {
            return repository.save(config);
        } catch (OptimisticLockingFailureException e) {
            return repository.findByClinicaId(config.getClinicaId()).orElse(config);
        }
    }

    // ───────────── padrões ─────────────

    /** Grava os padrões de emissão. Não chama o Asaas: a clínica pode deixar pronto antes de concluir o cadastro lá. */
    public PadroesFiscaisResponse salvar(User user, PadroesFiscaisRequest req) {
        exigirGestor(user);
        String id = vazioComoNulo(req.servicoMunicipalId());
        String codigo = vazioComoNulo(req.servicoMunicipalCodigo());
        if (id == null && codigo == null) {
            throw new CampoInvalidoException("servicoMunicipalId", MSG_SERVICO_OBRIGATORIO);
        }
        if (id != null && codigo != null) {
            throw new CampoInvalidoException("servicoMunicipalCodigo", MSG_SERVICO_DUPLO);
        }
        String descricao = vazioComoNulo(req.descricaoPadrao());
        descricao = descricao == null ? TextoFiscal.DESCRICAO_PADRAO : descricao.replaceAll("\\s+", " ");
        if (TextoFiscal.temDadoClinico(descricao)) {
            throw new CampoInvalidoException("descricaoPadrao", MSG_DESCRICAO_CLINICA);
        }
        if (TextoFiscal.temDocumento(descricao)) {
            throw new CampoInvalidoException("descricaoPadrao", MSG_DESCRICAO_DOCUMENTO);
        }

        String clinicaId = user.getClinicaId();
        for (int tentativa = 1; ; tentativa++) {
            LocalDateTime agora = LocalDateTime.now();
            AsaasConfiguracaoFiscal c = repository.findByClinicaId(clinicaId)
                    .orElseGet(() -> AsaasConfiguracaoFiscal.builder().clinicaId(clinicaId).createdAt(agora).build());
            c.setServicoMunicipalId(id);
            c.setServicoMunicipalCodigo(codigo);
            c.setServicoMunicipalNome(req.servicoMunicipalNome().trim());
            c.setIss(req.iss());
            c.setPis(zeroSeNulo(req.pis()));
            c.setCofins(zeroSeNulo(req.cofins()));
            c.setCsll(zeroSeNulo(req.csll()));
            c.setInss(zeroSeNulo(req.inss()));
            c.setIr(zeroSeNulo(req.ir()));
            c.setReterIss(req.reterIss());
            c.setDescricaoPadrao(descricao);
            c.setAtualizadoPorUserId(user.getId());
            c.setAtualizadoPorNome(user.getName());
            c.setUpdatedAt(agora);
            try {
                AsaasConfiguracaoFiscal salva = repository.save(c);
                invalidarAptidao(clinicaId);
                log.info("Padrões de NFS-e da clínica {} atualizados.", clinicaId);
                return padroes(salva);
            } catch (OptimisticLockingFailureException | DuplicateKeyException e) {
                // Outra gravação da mesma clínica no mesmo instante: relê e aplica este pedido por cima
                if (tentativa >= TENTATIVAS_GRAVACAO) {
                    throw new ResponseStatusException(HttpStatus.CONFLICT,
                            "A configuração fiscal foi alterada ao mesmo tempo por outra pessoa. Tente novamente.");
                }
            }
        }
    }

    // ───────────── serviços municipais ─────────────

    public ServicosMunicipaisResponse servicos(User user, String busca, int pagina, int tamanho) {
        exigirGestor(user);
        String filtro = vazioComoNulo(busca);
        if (filtro != null && filtro.length() > 100) {
            throw new CampoInvalidoException("busca", MSG_BUSCA);
        }
        if (pagina < 0 || pagina > MAX_PAGINA) {
            throw new CampoInvalidoException("pagina", MSG_PAGINA);
        }
        if (tamanho < 1 || tamanho > 100) {
            throw new CampoInvalidoException("tamanho", MSG_TAMANHO);
        }
        String clinicaId = user.getClinicaId();
        ConexaoAtiva conexao;
        try {
            conexao = conexoes.conexaoAtiva(clinicaId);
        } catch (ResponseStatusException e) {
            throw new ResponseStatusException(e.getStatusCode(), motivoSemConexao(e));
        }

        PaginaServicos pg;
        try {
            pg = client.servicosMunicipais(conexao.acesso(), filtro, pagina * tamanho, tamanho);
        } catch (AsaasClinicaApiException e) {
            if (e.indisponivel()) {
                throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, MSG_ASAAS_FORA);
            }
            if (e.status() == 401) {
                conexoes.marcarChaveRecusada(clinicaId);
                throw new ResponseStatusException(HttpStatus.CONFLICT, ConexaoAsaasFinanceiroService.AVISO_CHAVE_RECUSADA);
            }
            if (e.status() == 403) {
                throw new ResponseStatusException(HttpStatus.CONFLICT, MSG_SEM_PERMISSAO_FISCAL);
            }
            log.info("Asaas sem lista de serviços municipais na clínica {} (HTTP {}): código manual.", clinicaId, e.status());
            return new ServicosMunicipaisResponse(List.of(), false, 0, pagina, tamanho, false, ORIENTACAO_MANUAL);
        }
        boolean semLista = pg.servicos().isEmpty() && pg.total() == 0 && filtro == null && pagina == 0;
        List<ServicoMunicipalResponse> itens = pg.servicos().stream()
                .map(s -> new ServicoMunicipalResponse(s.id(), s.descricao(), s.aliquotaIss())).toList();
        return new ServicosMunicipaisResponse(itens, pg.temMais(), pg.total(), pagina, tamanho, !semLista,
                semLista ? ORIENTACAO_MANUAL : null);
    }

    // ───────────── apoio ─────────────

    private static PadroesFiscaisResponse padroes(AsaasConfiguracaoFiscal c) {
        if (c == null) {
            return null;
        }
        return new PadroesFiscaisResponse(c.getServicoMunicipalId(), c.getServicoMunicipalCodigo(), c.getServicoMunicipalNome(),
                c.getIss(), c.getPis(), c.getCofins(), c.getCsll(), c.getInss(), c.getIr(), c.getReterIss(),
                c.getDescricaoPadrao(), c.getSuportaCancelamento(), c.getAtualizadoPorNome(), c.getUpdatedAt());
    }

    /** "Sem conexão" da cobrança vira a orientação da nota fiscal; os demais motivos (chave recusada) seguem iguais. */
    private static String motivoSemConexao(ResponseStatusException e) {
        DenominacaoEnum termo = ConexaoAsaasFinanceiroService.termoSemConexao(e.getReason());
        return termo != null ? msgConecte(termo) : e.getReason();
    }

    private static String vazioComoNulo(String v) {
        return v == null || v.isBlank() ? null : v.trim();
    }

    private static BigDecimal zeroSeNulo(BigDecimal v) {
        return v == null ? BigDecimal.ZERO : v;
    }

    private static void exigirGestor(User user) {
        if (!user.temAcessoTotal()) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, MSG_SO_GESTOR);
        }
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
            log.warn("Erro inesperado na consulta fiscal ao Asaas: {}",
                    e.getCause() == null ? "?" : e.getCause().getClass().getSimpleName());
            return new Consulta<>(null, new AsaasClinicaApiException("Erro inesperado na consulta ao Asaas.", null));
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            futuro.cancel(true);
            return new Consulta<>(null, new AsaasClinicaApiException("Consulta ao Asaas interrompida.", null));
        }
    }
}
