package com.example.demo.service;

import com.example.demo.dto.AtivarContaDTO;
import com.example.demo.dto.AuthResponseDTO;
import com.example.demo.dto.MensagemDTO;
import com.example.demo.email.EmailDispatcher;
import com.example.demo.email.EmailService;
import com.example.demo.email.EmailTemplateService;
import com.example.demo.enums.StatusContaEnum;
import com.example.demo.enums.TipoTokenAuthEnum;
import com.example.demo.model.AuthToken;
import com.example.demo.model.Clinica;
import com.example.demo.model.Conta;
import com.example.demo.model.User;
import com.example.demo.repository.ClinicaRepository;
import com.example.demo.repository.ContaRepository;
import com.example.demo.exception.CampoInvalidoException;
import com.example.demo.util.FormatadorTexto;
import com.example.demo.repository.UserRepository;
import com.example.demo.util.LimiteSenha;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.mongodb.core.FindAndModifyOptions;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;
import org.springframework.http.HttpStatus;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

import java.time.Duration;
import java.time.LocalDateTime;
import java.util.Map;

/** Convite por e-mail: quem é convidado define a própria senha e ativa a conta; ninguém digita a senha de outra pessoa. */
@Service
public class ConviteUsuarioService {

    static final Duration VALIDADE = Duration.ofHours(72);
    static final String TEXTO_VALIDADE = "72 horas";
    static final int MAX_POR_USUARIO = 3;
    static final Duration JANELA_USUARIO = Duration.ofMinutes(15);
    static final int MAX_POR_CLINICA = 30;
    static final Duration JANELA_CLINICA = Duration.ofHours(1);
    static final String MSG_LIMITE = "Muitos convites enviados. Aguarde alguns minutos e tente novamente.";
    static final String MSG_REENVIADO = "Convite reenviado.";

    private final BCryptPasswordEncoder encoder = new BCryptPasswordEncoder();

    @Autowired
    private AuthTokenService authTokenService;

    @Autowired
    private EmailService emailService;

    @Autowired
    private EmailTemplateService templateService;

    @Autowired
    private EmailDispatcher dispatcher;

    @Autowired
    private UserRepository userRepository;

    @Autowired
    private ClinicaRepository clinicaRepository;

    @Autowired
    private AcessoUsuarioService acessoUsuarioService;

    @Autowired
    private TokenService tokenService;

    @Autowired
    private RateLimitService rateLimitService;

    @Autowired
    private MongoTemplate mongoTemplate;

    @Autowired
    private ContaRepository contaRepository;

    @Autowired
    private ContaService contaService;

    static final String MSG_NOVA_SENHA = "A nova senha é obrigatória";
    static final String MSG_SENHA = "Informe a senha da sua conta.";
    static final String MSG_SENHA_INCORRETA = "Senha incorreta.";
    static final String MSG_LIMITE_SENHA = "Muitas tentativas. Aguarde alguns minutos e tente novamente.";
    static final int MAX_ERROS_SENHA = 5;
    static final Duration JANELA_SENHA = Duration.ofMinutes(15);

    /** Conta um envio e recusa com 429 no limite. Chamar antes de gravar. {@code userId} nulo na criação. */
    public void registrarEnvio(String clinicaId, String userId) {
        boolean porUsuario = userId == null
                || rateLimitService.registrarSePermitido("convite:user:" + userId, MAX_POR_USUARIO, JANELA_USUARIO);
        if (!porUsuario || !rateLimitService.registrarSePermitido("convite:clinica:" + clinicaId, MAX_POR_CLINICA, JANELA_CLINICA)) {
            throw new ResponseStatusException(HttpStatus.TOO_MANY_REQUESTS, MSG_LIMITE);
        }
    }

    /**
     * Emite o token (o anterior deixa de valer) e envia o e-mail em segundo plano. O token nasce na requisição, e não
     * na fila de envio, para um convite antigo nunca ser emitido depois de uma troca de e-mail.
     */
    public void enviar(User convidado, User convidante, String ip) {
        Clinica clinica = clinicaRepository.findById(convidado.getClinicaId())
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Clínica não encontrada."));
        var emitido = authTokenService.emitir(convidado.getId(), clinica.getId(), TipoTokenAuthEnum.ATIVACAO_CONTA,
                VALIDADE, ip, convidante.getId());
        String destino = convidado.getEmail();
        String nomeClinica = vazioSeNulo(clinica.getNome());
        var termo = clinica.denominacaoEfetiva();
        Map<String, String> variaveis = Map.of(
                "nome", vazioSeNulo(convidado.getName()),
                "nomeConvidante", vazioSeNulo(convidante.getName()),
                "nomeClinica", nomeClinica,
                "doLocal", termo.da(),
                "aoLocal", termo.ao(),
                "esteLocal", termo.esta(),
                "umLocal", termo.uma(),
                "link", templateService.linkFrontend("/ativar-conta", "token", emitido.token()),
                "validade", TEXTO_VALIDADE);
        String assunto = "Convite para acessar " + nomeClinica.replaceAll("[\\r\\n]+", " ") + " no Bokka";
        dispatcher.executar("convite-ativacao", () -> emailService.enviar(destino, assunto,
                templateService.renderizar("convite-ativacao", variaveis),
                templateService.renderizarTexto("convite-ativacao", variaveis),
                "convite-ativacao"));
    }

    public MensagemDTO reenviar(User convidado, User convidante, String ip) {
        if (!convidado.pendenteAtivacao()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Este usuário já ativou a conta.");
        }
        if (!acessoUsuarioService.podeAtivar(convidado)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                    "Usuário ou cadastro vinculado inativo. Reative antes de reenviar o convite.");
        }
        registrarEnvio(convidado.getClinicaId(), convidado.getId());
        enviar(convidado, convidante, ip);
        return new MensagemDTO(MSG_REENVIADO);
    }

    public void invalidar(User convidado) {
        authTokenService.invalidarPendentes(convidado.getId(), TipoTokenAuthEnum.ATIVACAO_CONTA);
    }

    /**
     * Tudo é conferido antes de queimar o token; a gravação só acontece se o vínculo ainda estiver pendente e ativo.
     * Conta única (docs/contrato-conta-unica.md): sem conta, a nova senha cria a Conta; com conta, a senha atual dela
     * confirma o aceite e não muda; conta bloqueada pela migração define a senha pelo próprio link. Nos três casos o
     * vínculo recebe o contaId (e uma cópia do hash, para o plano de volta).
     */
    public AuthResponseDTO ativar(AtivarContaDTO dto) {
        AuthToken token = authTokenService.validar(dto.getToken(), TipoTokenAuthEnum.ATIVACAO_CONTA);
        User user = userRepository.findById(token.getUserId())
                .filter(acessoUsuarioService::podeAtivar)
                .orElseThrow(this::invalido);
        Clinica clinica = clinicaRepository.findById(user.getClinicaId())
                .filter(c -> Boolean.TRUE.equals(c.getAtivo()))
                .orElseThrow(this::invalido);
        String email = FormatadorTexto.email(user.getEmail());
        Conta existente = contaRepository.findByEmail(email).orElse(null);
        LocalDateTime agora = LocalDateTime.now();

        Conta conta;
        String hash;
        if (existente != null && existente.aceitaLoginPorSenha()) {
            String chave = "ativar:conta:" + existente.getId();
            if (rateLimitService.atingiuLimite(chave, MAX_ERROS_SENHA, JANELA_SENHA)) {
                throw new ResponseStatusException(HttpStatus.TOO_MANY_REQUESTS, MSG_LIMITE_SENHA);
            }
            if (dto.getSenha() == null || dto.getSenha().isEmpty()) {
                throw new CampoInvalidoException("senha", MSG_SENHA);
            }
            if (!encoder.matches(dto.getSenha(), existente.getPassword())) {
                rateLimitService.registrar(chave, JANELA_SENHA);
                throw new CampoInvalidoException("senha", MSG_SENHA_INCORRETA);
            }
            rateLimitService.esquecer(chave);
            authTokenService.consumir(dto.getToken(), TipoTokenAuthEnum.ATIVACAO_CONTA);
            conta = existente;
            hash = existente.getPassword();
        } else {
            if (dto.getNovaSenha() == null || dto.getNovaSenha().isBlank()) {
                throw new CampoInvalidoException("novaSenha", MSG_NOVA_SENHA);
            }
            LimiteSenha.exigir("novaSenha", dto.getNovaSenha());
            hash = encoder.encode(dto.getNovaSenha());
            authTokenService.consumir(dto.getToken(), TipoTokenAuthEnum.ATIVACAO_CONTA);
            if (existente != null) {
                // Conta bloqueada pela migração: quem controla o e-mail define a senha única (encerra outras sessões)
                conta = mongoTemplate.findAndModify(Query.query(Criteria.where("id").is(existente.getId())),
                        new Update().set("password", hash).unset("senhaBloqueada").set("emailConfirmado", true)
                                .set("updatedAt", agora).inc("versaoSessao", 1),
                        FindAndModifyOptions.options().returnNew(true), Conta.class);
                Conta.espelharSenha(mongoTemplate, existente.getId(), hash);
            } else {
                try {
                    conta = contaRepository.save(Conta.builder().email(email).password(hash).emailConfirmado(true)
                            .emailConfirmadoEm(agora).createdAt(agora).updatedAt(agora).build());
                } catch (org.springframework.dao.DuplicateKeyException e) {
                    throw invalido();
                }
            }
        }

        User ativado = mongoTemplate.findAndModify(
                Query.query(Criteria.where("id").is(user.getId()).and("clinicaId").is(user.getClinicaId())
                        .and("ativo").is(true).and("statusConta").is(StatusContaEnum.PENDENTE_ATIVACAO)),
                new Update().set("contaId", conta.getId()).set("email", conta.getEmail()).set("password", hash)
                        .set("statusConta", StatusContaEnum.ATIVO)
                        .set("emailConfirmado", true).set("emailConfirmadoEm", agora).set("updatedAt", agora)
                        .set("fotoAtualizadaEm", conta.getFotoAtualizadaEm()),
                FindAndModifyOptions.options().returnNew(true), User.class);
        if (ativado == null) {
            throw invalido();
        }
        contaService.atualizarSemVinculoAtivo(conta.getId());
        return AuthResponseDTO.de(tokenService.generateToken(ativado, clinica.getNome()), ativado);
    }

    private ResponseStatusException invalido() {
        return new ResponseStatusException(HttpStatus.BAD_REQUEST, AuthTokenService.MENSAGEM_INVALIDO);
    }

    private static String vazioSeNulo(String valor) {
        return valor == null ? "" : valor;
    }
}
