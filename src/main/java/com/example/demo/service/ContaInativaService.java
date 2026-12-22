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
 * é excluída. Também atende a exclusão a pedido do titular. Os registros feitos nas clínicas ficam com as clínicas. Nunca loga e-mail nem dados da pessoa.
 */
@Service
public class ContaInativaService {

    static final int MESES_SEM_VINCULO = 12;
    static final int DIAS_ATE_EXCLUIR = 30;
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

    /** Todo dia: primeiro exclui as que já venceram o prazo do aviso, depois avisa as que completaram 12 meses. */
    @Scheduled(cron = "${conta.inativa.cron:0 15 4 * * *}", zone = "America/Sao_Paulo")
    public void executar() {
        LocalDateTime agora = LocalDateTime.now();
        int excluidas = excluirVencidas(agora);
        int avisadas = avisar(agora);
        if (excluidas > 0 || avisadas > 0) {
            log.info("Contas inativas: {} avisadas, {} excluídas.", avisadas, excluidas);
        }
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
                if (contaService.temVinculoAtivo(conta.getId())) {
                    contaService.atualizarSemVinculoAtivo(conta.getId());
                    continue;
                }
                excluir(conta.getId());
                excluidas++;
            } catch (RuntimeException e) {
                log.error("Falha ao excluir a conta inativa {}: {}", conta.getId(), e.getClass().getSimpleName());
            }
        }
        return excluidas;
    }

    /**
     * Apaga a Conta (e-mail, senha e foto) e as cópias da senha e da foto nos vínculos. Os vínculos ficam nas clínicas, sem
     * conta e sem senha: se a clínica reativar a pessoa, ela define a senha de novo por Esqueci minha senha.
     */
    private void excluir(String contaId) {
        List<User> usuarios = mongoTemplate.find(Query.query(Criteria.where("contaId").is(contaId)), User.class);
        List<String> vinculos = usuarios.stream().map(User::getId).toList();
        // Como na inativação pelo dono: a conexão com o Google (tokens OAuth) não sobrevive à exclusão
        usuarios.forEach(u -> conexaoGoogleService.desconectarDoUsuario(u.getClinicaId(), u.getId()));
        for (String id : vinculos) {
            // O e-mail sai do vínculo; o marcador é único (índice de e-mail por clínica) e não recebe mensagens (.invalid)
            mongoTemplate.updateFirst(Query.query(Criteria.where("id").is(id)),
                    new Update().unset("contaId").unset("password").unset("fotoAtualizadaEm").inc("versaoSessao", 1)
                            .set("email", EMAIL_EXCLUIDO_PREFIXO + id + EMAIL_EXCLUIDO_SUFIXO).set("updatedAt", LocalDateTime.now()),
                    User.class);
        }
        if (!vinculos.isEmpty()) {
            mongoTemplate.remove(Query.query(Criteria.where("userId").in(vinculos)), FotoUsuario.class);
        }
        mongoTemplate.remove(Query.query(Criteria.where("contaId").is(contaId)), FotoConta.class);
        mongoTemplate.remove(Query.query(Criteria.where("userId").is(PREFIXO_CONTA + contaId)), AuthToken.class);
        mongoTemplate.remove(Query.query(Criteria.where("id").is(contaId)), Conta.class);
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
        boolean donoDeClinicaAtiva = mongoTemplate.find(Query.query(Criteria.where("contaId").is(contaId)
                        .and("role").is(RoleEnum.PROPRIETARIO).and("ativo").is(true)), User.class).stream()
                .anyMatch(u -> clinicaRepository.existsByIdAndAtivoTrue(u.getClinicaId()));
        if (donoDeClinicaAtiva) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, MSG_PROPRIETARIO);
        }
        mongoTemplate.updateMulti(Query.query(Criteria.where("contaId").is(contaId)),
                new Update().set("ativo", false), User.class);
        excluir(contaId);
        log.info("Conta {} excluída a pedido do titular.", contaId);
        return new MensagemDTO(MSG_EXCLUIDA);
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
