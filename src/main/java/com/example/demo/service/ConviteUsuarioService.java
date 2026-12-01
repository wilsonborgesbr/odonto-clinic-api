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
import com.example.demo.model.User;
import com.example.demo.repository.ClinicaRepository;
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
        Map<String, String> variaveis = Map.of(
                "nome", vazioSeNulo(convidado.getName()),
                "nomeConvidante", vazioSeNulo(convidante.getName()),
                "nomeClinica", nomeClinica,
                "codigoClinica", vazioSeNulo(clinica.getCodigo()),
                "link", templateService.linkFrontend("/ativar-conta", "token", emitido.token(), "c", vazioSeNulo(clinica.getCodigo())),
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

    /** Tudo é conferido antes de queimar o token; a gravação só acontece se a conta ainda estiver pendente e ativa. */
    public AuthResponseDTO ativar(AtivarContaDTO dto) {
        AuthToken token = authTokenService.validar(dto.getToken(), TipoTokenAuthEnum.ATIVACAO_CONTA);
        User user = userRepository.findById(token.getUserId())
                .filter(acessoUsuarioService::podeAtivar)
                .orElseThrow(this::invalido);
        Clinica clinica = clinicaRepository.findById(user.getClinicaId())
                .filter(c -> Boolean.TRUE.equals(c.getAtivo()))
                .orElseThrow(this::invalido);
        LimiteSenha.exigir("novaSenha", dto.getNovaSenha());
        String hash = encoder.encode(dto.getNovaSenha());

        authTokenService.consumir(dto.getToken(), TipoTokenAuthEnum.ATIVACAO_CONTA);
        LocalDateTime agora = LocalDateTime.now();
        User ativado = mongoTemplate.findAndModify(
                Query.query(Criteria.where("id").is(user.getId()).and("clinicaId").is(user.getClinicaId())
                        .and("ativo").is(true).and("statusConta").is(StatusContaEnum.PENDENTE_ATIVACAO)),
                new Update().set("password", hash).set("statusConta", StatusContaEnum.ATIVO)
                        .set("emailConfirmado", true).set("emailConfirmadoEm", agora).set("updatedAt", agora),
                FindAndModifyOptions.options().returnNew(true), User.class);
        if (ativado == null) {
            throw invalido();
        }
        return AuthResponseDTO.de(tokenService.generateToken(ativado, clinica.getCodigo(), clinica.getNome()), ativado);
    }

    private ResponseStatusException invalido() {
        return new ResponseStatusException(HttpStatus.BAD_REQUEST, AuthTokenService.MENSAGEM_INVALIDO);
    }

    private static String vazioSeNulo(String valor) {
        return valor == null ? "" : valor;
    }
}
