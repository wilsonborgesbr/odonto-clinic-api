package com.example.demo.controller;

import com.example.demo.dto.AtivarContaDTO;
import com.example.demo.dto.AuthResponseDTO;
import com.example.demo.dto.ClinicaDisponivelDTO;
import com.example.demo.dto.ConfirmarEmailDTO;
import com.example.demo.dto.ConfirmarEmailResponseDTO;
import com.example.demo.dto.LoginRequestDTO;
import com.example.demo.dto.LoginResponse;
import com.example.demo.dto.MensagemDTO;
import com.example.demo.dto.RecuperarSenhaDTO;
import com.example.demo.dto.RedefinirSenhaDTO;
import com.example.demo.dto.RegisterClinicaRequestDTO;
import com.example.demo.dto.SelecionarClinicaRequestDTO;
import com.example.demo.dto.UpdateProfileDTO;
import com.example.demo.dto.ValidarCodigoRecuperacaoDTO;
import com.example.demo.dto.ValidarCodigoResponseDTO;
import com.example.demo.dto.ValidarTokenRequestDTO;
import com.example.demo.dto.ValidarTokenResponseDTO;
import com.example.demo.enums.RoleEnum;
import com.example.demo.enums.StatusContaEnum;
import com.example.demo.enums.TipoTokenAuthEnum;
import com.example.demo.exception.CampoInvalidoException;
import com.example.demo.model.Clinica;
import com.example.demo.model.User;
import com.example.demo.repository.ClinicaRepository;
import com.example.demo.repository.UserRepository;
import com.example.demo.security.AuthContextHelper;
import com.example.demo.util.FormatadorTexto;
import com.example.demo.util.LimiteSenha;
import com.example.demo.service.AssinaturaService;
import com.example.demo.service.AuthTokenService;
import com.example.demo.service.ConfirmacaoEmailService;
import com.example.demo.service.ConviteUsuarioService;
import com.example.demo.service.LoginService;
import com.example.demo.service.RateLimitService;
import com.example.demo.service.RecuperacaoSenhaService;
import com.example.demo.service.UserLookupService;
import com.example.demo.service.TokenService;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;
import io.swagger.v3.oas.annotations.tags.Tag;

import java.time.Duration;
import java.time.LocalDateTime;
import java.util.regex.Pattern;

@RestController
@RequestMapping("/auth")
@Tag(name = "Autenticação", description = "Login multi-tenant, registro de clínica e perfil")
public class AuthController {

    @Autowired
    private UserRepository userRepository;

    @Autowired
    private ClinicaRepository clinicaRepository;

    @Autowired
    private UserLookupService userLookupService;

    @Autowired
    private TokenService tokenService;

    @Autowired
    private LoginService loginService;

    @Autowired
    private RecuperacaoSenhaService recuperacaoSenhaService;

    @Autowired
    private ConfirmacaoEmailService confirmacaoEmailService;

    @Autowired
    private ConviteUsuarioService conviteUsuarioService;

    @Autowired
    private AuthTokenService authTokenService;

    @Autowired
    private AssinaturaService assinaturaService;

    @Autowired
    private RateLimitService rateLimitService;

    static final int MAX_CONSULTAS_CODIGO_POR_IP = 30;
    static final String MSG_CODIGO_EM_USO = "Código de clínica já em uso.";
    static final String MSG_LIMITE_CONSULTA_CODIGO = "Muitas consultas seguidas. Aguarde um minuto e tente novamente.";
    private static final Duration JANELA_CONSULTA_CODIGO = Duration.ofMinutes(1);
    // Cada cadastro cria clínica e usuário e manda e-mail: o limite por e-mail impede inundar a caixa de alguém
    // trocando de IP, já que o mesmo e-mail pode existir em várias clínicas
    static final int MAX_CADASTROS_POR_IP = 10;
    static final int MAX_CADASTROS_POR_EMAIL = 3;
    static final String MSG_LIMITE_CADASTRO = "Muitas tentativas de cadastro em pouco tempo. Tente novamente mais tarde.";
    private static final Duration JANELA_CADASTRO = Duration.ofHours(1);
    // Rotas que recebem um token de e-mail (link de senha, convite, confirmação): o token é longo e aleatório, e o limite
    // por IP barra quem tenta adivinhar. Cada rota conta à parte; o fluxo normal usa duas ou três chamadas.
    static final int MAX_USOS_DE_TOKEN_POR_IP = 20;
    static final String MSG_LIMITE_TOKEN = "Muitas tentativas. Aguarde alguns minutos e tente novamente.";
    private static final Duration JANELA_TOKEN = Duration.ofMinutes(15);
    private static final Pattern CODIGO_CLINICA = Pattern.compile(RegisterClinicaRequestDTO.REGEX_CODIGO);

    /**
     * Login: (clinicaCodigo + email + senha). O código da clínica identifica o tenant; o email é único dentro
     * dela. Sem código, a senha precisa casar antes de qualquer informação sobre clínicas ser devolvida:
     * 200 com o token, ou 200 {status: SELECAO_CLINICA} quando a mesma senha casa em mais de uma clínica.
     */
    @PostMapping("/login")
    public ResponseEntity<LoginResponse> login(@RequestBody @Valid LoginRequestDTO data, HttpServletRequest request) {
        return ResponseEntity.ok(loginService.login(data, request.getRemoteAddr()));
    }

    @PostMapping("/login/selecionar-clinica")
    public ResponseEntity<AuthResponseDTO> selecionarClinica(
            @RequestBody @Valid SelecionarClinicaRequestDTO data, HttpServletRequest request) {
        return ResponseEntity.ok(loginService.selecionarClinica(data.getTicket(), data.getClinicaId(), request.getRemoteAddr()));
    }

    /** Resposta sempre 200 e igual, exista ou não a conta (anti-enumeração). */
    @PostMapping("/recuperar-senha")
    public ResponseEntity<MensagemDTO> recuperarSenha(
            @RequestBody @Valid RecuperarSenhaDTO data, HttpServletRequest request) {
        return ResponseEntity.ok(recuperacaoSenhaService.solicitar(data, request.getRemoteAddr()));
    }

    @PostMapping("/validar-token")
    public ResponseEntity<ValidarTokenResponseDTO> validarToken(@RequestBody @Valid ValidarTokenRequestDTO data,
                                                                HttpServletRequest request) {
        limitarToken("validar-token", request);
        return ResponseEntity.ok(recuperacaoSenhaService.validarToken(data));
    }

    /** Troca o código de 6 dígitos do e-mail por um ticket de 5 min aceito em {@code /redefinir-senha}. */
    @PostMapping("/validar-codigo-recuperacao")
    public ResponseEntity<ValidarCodigoResponseDTO> validarCodigoRecuperacao(
            @RequestBody @Valid ValidarCodigoRecuperacaoDTO data, HttpServletRequest request) {
        return ResponseEntity.ok(recuperacaoSenhaService.validarCodigo(data, request.getRemoteAddr()));
    }

    @PostMapping("/redefinir-senha")
    public ResponseEntity<MensagemDTO> redefinirSenha(@RequestBody @Valid RedefinirSenhaDTO data, HttpServletRequest request) {
        limitarToken("redefinir-senha", request);
        return ResponseEntity.ok(recuperacaoSenhaService.redefinir(data));
    }

    /** Convidado define a senha, a conta passa a ATIVO e já entra. */
    @PostMapping("/ativar-conta")
    public ResponseEntity<AuthResponseDTO> ativarConta(@RequestBody @Valid AtivarContaDTO data, HttpServletRequest request) {
        limitarToken("ativar-conta", request);
        return ResponseEntity.ok(conviteUsuarioService.ativar(data));
    }

    @PostMapping("/confirmar-email")
    public ResponseEntity<ConfirmarEmailResponseDTO> confirmarEmail(@RequestBody @Valid ConfirmarEmailDTO data,
                                                                    HttpServletRequest request) {
        limitarToken("confirmar-email", request);
        return ResponseEntity.ok(new ConfirmarEmailResponseDTO(confirmacaoEmailService.confirmar(data.getToken())));
    }

    @PostMapping("/reenviar-confirmacao")
    public ResponseEntity<MensagemDTO> reenviarConfirmacao(HttpServletRequest request) {
        return ResponseEntity.ok(confirmacaoEmailService.reenviar(request.getRemoteAddr()));
    }

    private void limitarToken(String rota, HttpServletRequest request) {
        if (!rateLimitService.registrarSePermitido("token:" + rota + ":ip:" + request.getRemoteAddr(),
                MAX_USOS_DE_TOKEN_POR_IP, JANELA_TOKEN)) {
            throw new ResponseStatusException(HttpStatus.TOO_MANY_REQUESTS, MSG_LIMITE_TOKEN);
        }
    }

    /** Checagem ao vivo do formulário de cadastro: diz só se o código está livre, nada sobre a clínica que o usa. */
    @GetMapping("/clinica-disponivel")
    public ResponseEntity<ClinicaDisponivelDTO> clinicaDisponivel(@RequestParam(required = false) String codigo,
                                                                  HttpServletRequest request) {
        if (!rateLimitService.registrarSePermitido("clinica-disponivel:ip:" + request.getRemoteAddr(),
                MAX_CONSULTAS_CODIGO_POR_IP, JANELA_CONSULTA_CODIGO)) {
            throw new ResponseStatusException(HttpStatus.TOO_MANY_REQUESTS, MSG_LIMITE_CONSULTA_CODIGO);
        }
        if (codigo == null || !CODIGO_CLINICA.matcher(codigo).matches()) {
            throw new CampoInvalidoException("clinicaCodigo", RegisterClinicaRequestDTO.MSG_CODIGO);
        }
        return ResponseEntity.ok(new ClinicaDisponivelDTO(!clinicaRepository.existsByCodigo(codigo)));
    }

    /**
     * Auto-cadastro de nova clínica. Cria a Clínica + teste grátis de 7 dias + primeiro User (PROPRIETARIO)
     * numa única chamada. Único endpoint público de escrita além do login. Limitado por IP e por e-mail.
     */
    @PostMapping("/register-clinica")
    public ResponseEntity<AuthResponseDTO> registerClinica(@RequestBody @Valid RegisterClinicaRequestDTO data,
                                                           HttpServletRequest request) {
        boolean porIp = rateLimitService.registrarSePermitido("cadastro:ip:" + request.getRemoteAddr(),
                MAX_CADASTROS_POR_IP, JANELA_CADASTRO);
        boolean porEmail = rateLimitService.registrarSePermitido("cadastro:email:" + FormatadorTexto.email(data.getAdminEmail()),
                MAX_CADASTROS_POR_EMAIL, JANELA_CADASTRO);
        if (!porIp || !porEmail) {
            throw new ResponseStatusException(HttpStatus.TOO_MANY_REQUESTS, MSG_LIMITE_CADASTRO);
        }
        LimiteSenha.exigir("adminPassword", data.getAdminPassword());
        String codigo = data.getClinicaCodigo().toLowerCase();

        if (clinicaRepository.existsByCodigo(codigo)) {
            throw new CampoInvalidoException("clinicaCodigo", MSG_CODIGO_EM_USO);
        }

        Clinica clinica = Clinica.builder()
                .codigo(codigo)
                .nome(data.getClinicaNome())
                .cnpj(data.getCnpj())
                .telefone(data.getTelefone())
                .emailContato(data.getEmailContato())
                .endereco(data.getEndereco())
                .ativo(true)
                .createdAt(LocalDateTime.now())
                .updatedAt(LocalDateTime.now())
                .build();
        FormatadorTexto.normalizar(clinica);
        clinica.setTipoPessoa(clinica.getCnpj() != null ? com.example.demo.enums.TipoPessoaEnum.PJ : com.example.demo.enums.TipoPessoaEnum.PF);
        Clinica salva;
        try {
            salva = clinicaRepository.save(clinica);
        } catch (DuplicateKeyException e) {
            throw new CampoInvalidoException("clinicaCodigo", MSG_CODIGO_EM_USO);
        }
        // Sem assinatura a clínica seria tratada como cortesia: se o teste grátis não grava, o cadastro não fica
        try {
            assinaturaService.iniciarTrial(salva.getId());
        } catch (RuntimeException e) {
            clinicaRepository.deleteById(salva.getId());
            throw e;
        }

        String encrypted = new BCryptPasswordEncoder().encode(data.getAdminPassword());
        User proprietario = User.builder()
                .name(data.getAdminNome())
                .email(FormatadorTexto.email(data.getAdminEmail()))
                .password(encrypted)
                .clinicaId(salva.getId())
                .role(RoleEnum.PROPRIETARIO)
                .ativo(true)
                .emailConfirmado(false)
                .statusConta(StatusContaEnum.ATIVO)
                .createdAt(LocalDateTime.now())
                .updatedAt(LocalDateTime.now())
                .build();
        User salvo = userRepository.save(proprietario);

        confirmacaoEmailService.enviarConfirmacao(salvo, salva, request.getRemoteAddr());

        String token = tokenService.generateToken(proprietario, salva.getCodigo(), salva.getNome());
        return ResponseEntity.status(HttpStatus.CREATED).body(AuthResponseDTO.de(token, proprietario));
    }

    /**
     * Atualiza nome e/ou e-mail do próprio usuário logado.
     * Novo token é emitido para refletir claims atualizadas.
     */
    @PutMapping("/profile")
    public ResponseEntity<AuthResponseDTO> updateProfile(@RequestBody @Valid UpdateProfileDTO data,
                                                         HttpServletRequest request) {
        User currentUser = AuthContextHelper.currentUser();

        currentUser.setName(data.getName());

        String novoEmail = FormatadorTexto.email(data.getEmail());
        boolean emailMudou = false;
        if (novoEmail != null && !novoEmail.equals(currentUser.getEmail())) {
            emailMudou = !novoEmail.equalsIgnoreCase(currentUser.getEmail());
            if (emailMudou && userLookupService.emailEmUso(novoEmail, currentUser.getClinicaId())) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "E-mail já cadastrado nesta clínica.");
            }
            currentUser.setEmail(novoEmail);
        }

        boolean reconfirmar = emailMudou && currentUser.getRole() == RoleEnum.PROPRIETARIO;
        if (reconfirmar) {
            currentUser.setEmailConfirmado(false);
            currentUser.setEmailConfirmadoEm(null);
            authTokenService.invalidarPendentes(currentUser.getId(), TipoTokenAuthEnum.CONFIRMAR_EMAIL_DONO);
        }

        currentUser.setUpdatedAt(LocalDateTime.now());
        try {
            userRepository.save(currentUser);
        } catch (DuplicateKeyException e) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "E-mail já cadastrado nesta clínica.");
        }

        Clinica clinica = clinicaRepository.findById(currentUser.getClinicaId())
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Clínica não encontrada."));

        if (reconfirmar) {
            confirmacaoEmailService.enviarConfirmacao(currentUser, clinica, request.getRemoteAddr());
        }

        String newToken = tokenService.generateToken(currentUser, clinica.getCodigo(), clinica.getNome());
        return ResponseEntity.ok(AuthResponseDTO.de(newToken, currentUser));
    }
}
