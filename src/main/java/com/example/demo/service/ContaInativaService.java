package com.example.demo.service;

import com.example.demo.dto.MensagemDTO;
import com.example.demo.email.EmailService;
import com.example.demo.email.EmailTemplateService;
import com.example.demo.enums.TipoTokenAuthEnum;
import com.example.demo.enums.RoleEnum;
import com.example.demo.model.AuthToken;
import com.example.demo.model.Conta;
import com.example.demo.model.FotoConta;
import com.example.demo.model.FotoUsuario;
import com.example.demo.model.User;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Contas sem vínculo ativo (docs/contrato-conta-unica.md, seção 4): com 12 meses, recebem um e-mail de aviso com o link
 * para manter a conta; 30 dias depois do aviso, sem resposta e ainda sem vínculo ativo, a conta (e-mail, senha e foto)
 * é excluída. A foto tem prazo próprio e não depende de e-mail: é apagada após 30 dias sem nenhum vínculo ativo, e a
 * conta permanece. Também atende a exclusão a pedido do titular. Os registros feitos nas clínicas ficam com as
 * clínicas. Nunca loga e-mail nem dados da pessoa.
 */
@Service
public class ContaInativaService {

    static final int MESES_SEM_VINCULO = 12;
    static final int DIAS_ATE_EXCLUIR = 30;
    static final int DIAS_ATE_APAGAR_FOTO = 30;
    static final String ASSUNTO = "Aviso de exclusão da sua conta no Bokka";
    public static final String MSG_MANTIDA = "Sua conta foi mantida. Ela continua disponível para acessar uma clínica ou cadastrar a sua.";
    public static final String MSG_EXCLUIDA = "Sua conta foi excluída.";
    public static final String MSG_PROPRIETARIO = "Você é o proprietário de uma clínica ativa. Para excluir a sua conta, "
            + "fale antes com o suporte pelo e-mail suporte@bokka.com.br.";
    static final String MSG_SEM_CONTA = "Conta não encontrada.";
    static final String EMAIL_EXCLUIDO_PREFIXO = "excluido-";
    static final String EMAIL_EXCLUIDO_SUFIXO = "@conta-excluida.invalid";
    private static final String PREFIXO_CONTA = RecuperacaoSenhaService.PREFIXO_CONTA;
    private static final DateTimeFormatter DATA = DateTimeFormatter.ofPattern("dd/MM/yyyy", Locale.forLanguageTag("pt-BR"));

    private static final Logger log = LoggerFactory.getLogger(ContaInativaService.class);

    private final MongoTemplate mongoTemplate;
    private final ContaService contaService;
    private final AuthTokenService authTokenService;
    private final EmailService emailService;
    private final EmailTemplateService templateService;
    private final RecuperacaoSenhaService recuperacaoSenhaService;
    private final com.example.demo.repository.ClinicaRepository clinicaRepository;
    @org.springframework.beans.factory.annotation.Autowired
    private com.example.demo.googlecalendar.ConexaoGoogleService conexaoGoogleService;

    public ContaInativaService(MongoTemplate mongoTemplate, ContaService contaService, AuthTokenService authTokenService,
                               EmailService emailService, EmailTemplateService templateService,
                               RecuperacaoSenhaService recuperacaoSenhaService,
                               com.example.demo.repository.ClinicaRepository clinicaRepository) {
        this.recuperacaoSenhaService = recuperacaoSenhaService;
        this.clinicaRepository = clinicaRepository;
        this.mongoTemplate = mongoTemplate;
        this.contaService = contaService;
        this.authTokenService = authTokenService;
        this.emailService = emailService;
        this.templateService = templateService;
    }

    /** Todo dia: exclui as que venceram o prazo do aviso, apaga as fotos sem clínica e avisa as de 12 meses. */
    @Scheduled(cron = "${conta.inativa.cron:0 15 4 * * *}", zone = "America/Sao_Paulo")
    public void executar() {
        LocalDateTime agora = LocalDateTime.now();
        int excluidas = excluirVencidas(agora);
        int fotos = apagarFotosSemClinica(agora);
        int avisadas = avisar(agora);
        if (fotos > 0) {
            log.info("Fotos de contas sem clínica: {} apagadas.", fotos);
        }
        if (excluidas > 0 || avisadas > 0) {
            log.info("Contas inativas: {} avisadas, {} excluídas.", avisadas, excluidas);
        }
    }

    /** Apaga a foto das contas há 30 dias ou mais sem vínculo ativo; devolve de quantas contas apagou. */
    public int apagarFotosSemClinica(LocalDateTime agora) {
        Query semClinica = Query.query(Criteria.where("semVinculoAtivoDesde").lte(agora.minusDays(DIAS_ATE_APAGAR_FOTO)));
        semClinica.fields().include("id");
        int apagadas = 0;
        for (Conta conta : mongoTemplate.find(semClinica, Conta.class)) {
            try {
                List<String> vinculos = idsDosVinculos(conta.getId());
                if (!temFoto(conta.getId(), vinculos)) {
                    continue;
                }
                // A trava: quem tem acesso ativo em qualquer clínica nunca perde a foto
                if (contaService.temVinculoAtivo(conta.getId())) {
                    contaService.atualizarSemVinculoAtivo(conta.getId());
                    continue;
                }
                apagarFotos(conta.getId(), vinculos);
                apagadas++;
            } catch (RuntimeException e) {
                log.error("Falha ao apagar a foto da conta {}: {}", conta.getId(), e.getClass().getSimpleName());
            }
        }
        return apagadas;
    }

    private List<String> idsDosVinculos(String contaId) {
        return mongoTemplate.find(Query.query(Criteria.where("contaId").is(contaId)), User.class).stream()
                .map(User::getId).toList();
    }

    private boolean temFoto(String contaId, List<String> vinculos) {
        return mongoTemplate.exists(Query.query(Criteria.where("contaId").is(contaId)), FotoConta.class)
                || mongoTemplate.exists(Query.query(Criteria.where("userId").in(vinculos)), FotoUsuario.class);
    }

    /** Elimina a foto da conta sem clínica ou excluída: as duas coleções e a versão guardada na conta e nos vínculos. */
    private void apagarFotos(String contaId, List<String> vinculos) {
        mongoTemplate.remove(Query.query(Criteria.where("userId").in(vinculos)), FotoUsuario.class);
        mongoTemplate.remove(Query.query(Criteria.where("contaId").is(contaId)), FotoConta.class);
        Update semFoto = new Update().unset("fotoAtualizadaEm");
        mongoTemplate.updateFirst(Query.query(Criteria.where("id").is(contaId)), semFoto, Conta.class);
        mongoTemplate.updateMulti(Query.query(Criteria.where("contaId").is(contaId)), semFoto, User.class);
    }

    /** Avisa as contas com 12 meses sem vínculo ativo. Só marca o aviso se o e-mail saiu de verdade. */
    public int avisar(LocalDateTime agora) {
        List<Conta> candidatas = mongoTemplate.find(Query.query(Criteria.where("semVinculoAtivoDesde").lte(agora.minusMonths(MESES_SEM_VINCULO))
                .and("avisoInatividadeEnviadoEm").exists(false).and("email").type(2)), Conta.class);
        int avisadas = 0;
        for (Conta conta : candidatas) {
            try {
                if (contaService.temVinculoAtivo(conta.getId())) {
                    contaService.atualizarSemVinculoAtivo(conta.getId());
                    continue;
                }
                if (enviarAviso(conta, agora)) {
                    mongoTemplate.updateFirst(Query.query(Criteria.where("id").is(conta.getId()).and("avisoInatividadeEnviadoEm").exists(false)),
                            new Update().set("avisoInatividadeEnviadoEm", agora), Conta.class);
                    avisadas++;
                } else {
                    authTokenService.invalidarPendentes(PREFIXO_CONTA + conta.getId(), TipoTokenAuthEnum.MANTER_CONTA);
                    log.warn("Aviso de conta inativa não enviado (conta {}); nova tentativa no próximo dia.", conta.getId());
                }
            } catch (RuntimeException e) {
                log.error("Falha ao avisar a conta inativa {}: {}", conta.getId(), e.getClass().getSimpleName());
            }
        }
        return avisadas;
    }

    private boolean enviarAviso(Conta conta, LocalDateTime agora) {
        authTokenService.invalidarPendentes(PREFIXO_CONTA + conta.getId(), TipoTokenAuthEnum.MANTER_CONTA);
        var emitido = authTokenService.emitir(PREFIXO_CONTA + conta.getId(), null, TipoTokenAuthEnum.MANTER_CONTA,
                Duration.ofDays(DIAS_ATE_EXCLUIR), "rotina-contas-inativas");
        String link = templateService.linkFrontend("/manter-conta", "token", emitido.token());
        String nome = nomeDaConta(conta.getId());
        Map<String, String> variaveis = Map.of(
                "saudacao", nome.isBlank() ? "Olá!" : "Olá, " + nome + "!",
                "link", link,
                "prazo", agora.toLocalDate().plusDays(DIAS_ATE_EXCLUIR).format(DATA));
        return emailService.enviarConfirmando(conta.getEmail(), ASSUNTO,
                templateService.renderizar("aviso-conta-inativa", variaveis),
                templateService.renderizarTexto("aviso-conta-inativa", variaveis),
                "conta-inativa");
    }

    /** Exclui as contas avisadas há 30 dias ou mais que continuam sem vínculo ativo. */
    public int excluirVencidas(LocalDateTime agora) {
        List<Conta> vencidas = mongoTemplate.find(Query.query(Criteria.where("avisoInatividadeEnviadoEm").lte(agora.minusDays(DIAS_ATE_EXCLUIR))
                .and("semVinculoAtivoDesde").exists(true)), Conta.class);
        int excluidas = 0;
        for (Conta conta : vencidas) {
            try {
                if (Conta.EXCLUSAO_PEDIDA_PELO_TITULAR.equals(conta.getAvisoInatividadeEnviadoEm())) {
                    // Pedido do titular interrompido: vínculo ainda ativo não o cancela, salvo clínica que ficaria sem dono
                    if (donoDeClinicaAtiva(conta.getId())) {
                        log.warn("Exclusão pedida pelo titular pendente: a conta {} é proprietária de clínica ativa.", conta.getId());
                        continue;
                    }
                    if (!concluirExclusaoPedida(conta.getId())) {
                        continue;
                    }
                } else if (contaService.temVinculoAtivo(conta.getId())) {
                    contaService.atualizarSemVinculoAtivo(conta.getId());
                    continue;
                } else {
                    excluir(conta.getId(), false);
                }
                excluidas++;
            } catch (RuntimeException e) {
                log.error("Falha ao excluir a conta inativa {}: {}", conta.getId(), e.getClass().getSimpleName());
            }
        }
        return excluidas;
    }

    /**
     * Apaga a Conta (e-mail, senha e foto) e as cópias da senha e da foto nos vínculos. Os vínculos ficam nas clínicas, sem
     * conta, sem senha e sem o e-mail: para a pessoa voltar, a clínica precisa convidá-la novamente. As fotos saem
     * antes de o contaId sair dos vínculos, para uma exclusão interrompida não deixar foto órfã.
     *
     * No pedido do titular a etapa do Google pode demorar minutos; se nesse tempo a conta virou proprietária de clínica
     * ativa, nada é apagado nem desativado e o retorno é falso.
     */
    private boolean excluir(String contaId, boolean aPedido) {
        List<User> usuarios = mongoTemplate.find(Query.query(Criteria.where("contaId").is(contaId)), User.class);
        List<String> vinculos = usuarios.stream().map(User::getId).toList();
        // Como na inativação pelo dono: a conexão com o Google (tokens OAuth) não sobrevive à exclusão
        usuarios.forEach(u -> conexaoGoogleService.desconectarDoUsuario(u.getClinicaId(), u.getId()));
        if (aPedido) {
            if (donoDeClinicaAtiva(contaId)) {
                log.warn("Exclusão pedida pelo titular interrompida: a conta {} é proprietária de clínica ativa.", contaId);
                return false;
            }
            mongoTemplate.updateMulti(Query.query(Criteria.where("contaId").is(contaId)),
                    new Update().set("ativo", false), User.class);
        }
        apagarFotos(contaId, vinculos);
        for (String id : vinculos) {
            // O e-mail sai do vínculo; o marcador é único (índice de e-mail por clínica) e não recebe mensagens (.invalid)
            mongoTemplate.updateFirst(Query.query(Criteria.where("id").is(id)),
                    new Update().unset("contaId").unset("password").unset("fotoAtualizadaEm").inc("versaoSessao", 1)
                            .set("email", EMAIL_EXCLUIDO_PREFIXO + id + EMAIL_EXCLUIDO_SUFIXO).set("updatedAt", LocalDateTime.now()),
                    User.class);
        }
        mongoTemplate.remove(Query.query(Criteria.where("userId").is(PREFIXO_CONTA + contaId)), AuthToken.class);
        mongoTemplate.remove(Query.query(Criteria.where("id").is(contaId)), Conta.class);
        // De novo, já sem a conta: cobre a foto enviada durante a exclusão (o envio posterior se desfaz sozinho)
        mongoTemplate.remove(Query.query(Criteria.where("contaId").is(contaId)), FotoConta.class);
        return true;
    }

    /**
     * Exclusão a pedido do titular, com a senha atual. Quem é proprietário de uma clínica ativa não exclui por aqui: a
     * clínica não pode ficar sem dono (409). Os vínculos ficam inativos nas clínicas, sem e-mail, senha nem foto.
     */
    public MensagemDTO excluirAPedido(User logado, String senhaAtual) {
        if (logado.getContaId() == null) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, MSG_SEM_CONTA);
        }
        recuperacaoSenhaService.conferirSenhaAtual(logado, senhaAtual);
        String contaId = logado.getContaId();
        if (donoDeClinicaAtiva(contaId)) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, MSG_PROPRIETARIO);
        }
        // Um link antigo de "Manter minha conta" não pode desfazer o pedido
        authTokenService.invalidarPendentes(PREFIXO_CONTA + contaId, TipoTokenAuthEnum.MANTER_CONTA);
        // Marcado antes de tudo: se a exclusão parar no meio, a rotina a conclui no dia seguinte
        mongoTemplate.updateFirst(Query.query(Criteria.where("id").is(contaId)), new Update()
                .set("semVinculoAtivoDesde", LocalDateTime.now())
                .set("avisoInatividadeEnviadoEm", Conta.EXCLUSAO_PEDIDA_PELO_TITULAR), Conta.class);
        if (!concluirExclusaoPedida(contaId)) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, MSG_PROPRIETARIO);
        }
        return new MensagemDTO(MSG_EXCLUIDA);
    }

    private boolean donoDeClinicaAtiva(String contaId) {
        return mongoTemplate.find(Query.query(Criteria.where("contaId").is(contaId)
                        .and("role").is(RoleEnum.PROPRIETARIO).and("ativo").is(true)), User.class).stream()
                .anyMatch(u -> clinicaRepository.existsByIdAndAtivoTrue(u.getClinicaId()));
    }

    /** Usado pelo pedido e pela rotina: o registro em log (usado após restaurar um backup) sai nos dois caminhos. */
    private boolean concluirExclusaoPedida(String contaId) {
        if (!excluir(contaId, true)) {
            return false;
        }
        log.info("Conta {} excluída a pedido do titular.", contaId);
        return true;
    }

    /** O titular responde ao aviso: a conta é mantida e o prazo de 12 meses recomeça. */
    public MensagemDTO manter(String token) {
        AuthToken consumido = authTokenService.consumir(token, TipoTokenAuthEnum.MANTER_CONTA);
        String userId = consumido.getUserId();
        if (userId != null && userId.startsWith(PREFIXO_CONTA)) {
            String contaId = userId.substring(PREFIXO_CONTA.length());
            mongoTemplate.updateFirst(Query.query(Criteria.where("id").is(contaId).and("semVinculoAtivoDesde").exists(true)),
                    new Update().set("semVinculoAtivoDesde", LocalDateTime.now()).unset("avisoInatividadeEnviadoEm"), Conta.class);
            mongoTemplate.updateFirst(Query.query(Criteria.where("id").is(contaId)), new Update().unset("avisoInatividadeEnviadoEm"), Conta.class);
        }
        return new MensagemDTO(MSG_MANTIDA);
    }

    private String nomeDaConta(String contaId) {
        return mongoTemplate.find(Query.query(Criteria.where("contaId").is(contaId)), User.class).stream()
                .map(User::getName).filter(n -> n != null && !n.isBlank()).findFirst().orElse("");
    }
}
