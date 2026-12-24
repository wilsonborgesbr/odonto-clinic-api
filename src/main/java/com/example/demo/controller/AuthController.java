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
import com.example.demo.util.CodigoClinica;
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
import com.example.demo.service.DenominacaoService;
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
    private DenominacaoService denominacaoService;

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
    // O código da clínica não aparece para o usuário: só chega aqui quem envia o campo antigo (clientes antigos)
    static final String MSG_CODIGO_EM_USO = "Não foi possível concluir o cadastro com estes dados. Atualize a página e tente novamente.";
    static final String MSG_LIMITE_CONSULTA_CODIGO = "Muitas consultas seguidas. Aguarde um minuto e tente novamente.";
    private static final Duration JANELA_CONSULTA_CODIGO = Duration.ofMinutes(1);
    // Cada cadastro cria clínica e usuário e manda e-mail: o limite por e-mail impede inundar a caixa de alguém
    // trocando de IP, já que o mesmo e-mail pode existir em várias clínicas
    static final int MAX_CADASTROS_POR_IP = 10;
    static final int MAX_CADASTROS_POR_EMAIL = 3;
    static final String MSG_SENHA_DA_CONTA =
            "Este e-mail já tem conta no Bokka. Informe a senha da sua conta ou use Esqueci minha senha.";
    static final int MAX_TENTATIVAS_CODIGO = 5;
    static final String MSG_CODIGO_INDISPONIVEL = "Não foi possível concluir o cadastro agora. Tente novamente.";
    static final String MSG_CADASTRO_SIMULTANEO = "Outro cadastro com este e-mail está em andamento. Tente novamente.";
    static final String MSG_LIMITE_CADASTRO = "Muitas tentativas de cadastro em pouco tempo. Tente novamente mais tarde.";
    private static final Duration JANELA_CADASTRO = Duration.ofHours(1);
    // Rotas que recebem um token de e-mail (link de senha, convite, confirmação): o token é longo e aleatório, e o limite
    // por IP barra quem tenta adivinhar. Cada rota conta à parte; o fluxo normal usa duas ou três chamadas.
    static final int MAX_USOS_DE_TOKEN_POR_IP = 20;
    static final String MSG_LIMITE_TOKEN = "Muitas tentativas. Aguarde alguns minutos e tente novamente.";
    private static final Duration JANELA_TOKEN = Duration.ofMinutes(15);
    private static final Pattern CODIGO_CLINICA = Pattern.compile(RegisterClinicaRequestDTO.REGEX_CODIGO);

    /**
     * Login por e-mail e senha (conta única, docs/contrato-conta-unica.md, seção 3). A senha precisa casar antes de
     * qualquer informação sobre clínicas ser devolvida: 200 com o token, ou 200 {status: SELECAO_CLINICA} com 2 ou mais
     * clínicas. O {@code clinicaCodigo} de clientes antigos é aceito e ignorado.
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

    @Autowired
    private com.example.demo.service.ContaService contaService;

    @Autowired
    private com.example.demo.repository.ContaRepository contaRepository;

    @Autowired
    private org.springframework.data.mongodb.core.MongoTemplate mongoTemplate;

    static final String MSG_LOGOTIPO = "Logotipo não cadastrado.";
    static final int MAX_LOGOTIPOS_POR_IP = 120;
    static final java.time.Duration JANELA_LOGOTIPO = java.time.Duration.ofMinutes(1);

    /** Clínicas da conta do logado (docs/contrato-conta-unica.md). */
    @GetMapping("/minhas-clinicas")
    public ResponseEntity<java.util.List<com.example.demo.dto.MinhaClinicaDTO>> minhasClinicas() {
        return ResponseEntity.ok(contaService.minhasClinicas(AuthContextHelper.currentUser()));
    }

    /** Token de outra clínica da mesma conta, sem pedir senha. */
    @PostMapping("/trocar-clinica")
    public ResponseEntity<AuthResponseDTO> trocarClinica(@RequestBody(required = false) com.example.demo.dto.TrocarClinicaDTO data) {
        return ResponseEntity.ok(loginService.trocarClinica(data == null ? null : data.clinicaId()));
    }

    /**
     * Logotipo para a tela de escolha: vale com o token de acesso (conta com vínculo ativo na clínica) ou com o ticket
     * do login no cabeçalho X-Ticket-Selecao. Sem direito ou sem logotipo: 404, sem dizer qual dos dois.
     */
    @GetMapping("/clinicas/{clinicaId}/logotipo")
    public ResponseEntity<byte[]> logotipo(@PathVariable String clinicaId,
                                           @RequestHeader(value = "X-Ticket-Selecao", required = false) String ticket,
                                           @RequestParam(value = "v", required = false) String versao,
                                           HttpServletRequest request) {
        if (!rateLimitService.registrarSePermitido("logotipo:ip:" + request.getRemoteAddr(), MAX_LOGOTIPOS_POR_IP, JANELA_LOGOTIPO)) {
            throw new ResponseStatusException(HttpStatus.TOO_MANY_REQUESTS, MSG_LIMITE_TOKEN);
        }
        var auth = org.springframework.security.core.context.SecurityContextHolder.getContext().getAuthentication();
        boolean pode;
        if (auth != null && auth.getPrincipal() instanceof User logado) {
            pode = clinicaId.equals(logado.getClinicaId()) || contaService.vinculoAtivo(logado.getContaId(), clinicaId).isPresent();
        } else {
            pode = ticket != null && !ticket.isBlank() && loginService.ticketIncluiClinica(ticket, clinicaId);
        }
        com.example.demo.model.LogoClinica logo = pode ? mongoTemplate.findById(clinicaId, com.example.demo.model.LogoClinica.class) : null;
        if (logo == null) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, MSG_LOGOTIPO);
        }
        return ResponseEntity.ok().contentType(org.springframework.http.MediaType.parseMediaType(logo.getTipo()))
                .cacheControl(com.example.demo.util.CacheDeFoto.para(versao)).body(logo.getDados());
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

    /** Resposta ao aviso de exclusão por inatividade: mantém a conta (docs/contrato-conta-unica.md, seção 4). */
    @PostMapping("/manter-conta")
    public ResponseEntity<com.example.demo.dto.MensagemDTO> manterConta(@RequestBody @Valid ConfirmarEmailDTO data,
                                                                       HttpServletRequest request) {
        limitarToken("manter-conta", request);
        return ResponseEntity.ok(contaInativaService.manter(data.getToken()));
    }

    @org.springframework.beans.factory.annotation.Autowired
    private com.example.demo.service.ContaInativaService contaInativaService;

    /** Exclusão da conta a pedido do titular logado, com a senha atual (docs/contrato-conta-unica.md, seção 4). */
    @PostMapping("/excluir-conta")
    public ResponseEntity<com.example.demo.dto.MensagemDTO> excluirConta(
            @RequestBody(required = false) java.util.Map<String, String> data) {
        return ResponseEntity.ok(contaInativaService.excluirAPedido(AuthContextHelper.currentUser(),
                data == null ? null : data.get("senhaAtual")));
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
        // Código informado (clientes antigos) segue a regra de antes; sem ele, o sistema gera a partir do nome
        String codigoInformado = data.getClinicaCodigo() == null ? null : data.getClinicaCodigo().toLowerCase();

        // Conta única (docs/contrato-conta-unica.md, seção 6): e-mail que já tem conta só cadastra clínica com a senha
        // da conta, com o limite de tentativas do login. Nada é criado antes de a senha conferir.
        BCryptPasswordEncoder encoder = new BCryptPasswordEncoder();
        String email = FormatadorTexto.email(data.getAdminEmail());
        com.example.demo.model.Conta conta = contaRepository.findByEmail(email).orElse(null);
        if (conta != null) {
            loginService.conferirSenhaDaConta(conta, data.getAdminPassword(), request.getRemoteAddr(), "adminPassword",
                    MSG_SENHA_DA_CONTA);
        }

        if (codigoInformado != null && clinicaRepository.existsByCodigo(codigoInformado)) {
            throw new CampoInvalidoException("clinicaCodigo", MSG_CODIGO_EM_USO);
        }

        boolean contaNova = conta == null;
        if (contaNova) {
            try {
                conta = contaRepository.save(com.example.demo.model.Conta.builder().email(email)
                        .password(encoder.encode(data.getAdminPassword())).emailConfirmado(false)
                        .createdAt(LocalDateTime.now()).updatedAt(LocalDateTime.now()).build());
            } catch (DuplicateKeyException e) {
                throw new ResponseStatusException(HttpStatus.CONFLICT, MSG_CADASTRO_SIMULTANEO);
            }
        }

        Clinica clinica = Clinica.builder()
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
        Clinica salva = salvarComCodigo(clinica, codigoInformado, contaNova, conta);
        // Sem assinatura a clínica seria tratada como cortesia: se o teste grátis não grava, o cadastro não fica
        try {
            assinaturaService.iniciarTrial(salva.getId());
        } catch (RuntimeException e) {
            clinicaRepository.deleteById(salva.getId());
            descartarContaNova(contaNova, conta);
            throw e;
        }

        boolean emailConfirmado = !contaNova && conta.emailEstaConfirmado();
        User proprietario = User.builder()
                .name(data.getAdminNome())
                .email(email)
                .password(conta.getPassword())
                .contaId(conta.getId())
                .fotoAtualizadaEm(conta.getFotoAtualizadaEm())
                .clinicaId(salva.getId())
                .role(RoleEnum.PROPRIETARIO)
                .ativo(true)
                .emailConfirmado(emailConfirmado)
                .statusConta(StatusContaEnum.ATIVO)
                .createdAt(LocalDateTime.now())
                .updatedAt(LocalDateTime.now())
                .build();
        User salvo = userRepository.save(proprietario);
        contaService.retirarPedidoDeExclusao(salvo.getContaId());
        contaService.atualizarSemVinculoAtivo(salvo.getContaId());

        if (!emailConfirmado) {
            confirmacaoEmailService.enviarConfirmacao(salvo, salva, request.getRemoteAddr());
        }

        String token = tokenService.generateToken(salvo, salva.getNome());
        return ResponseEntity.status(HttpStatus.CREATED).body(AuthResponseDTO.de(token, salvo));
    }

    static final String MSG_EMAIL_EM_USO_CONTA = "Este e-mail já está em uso. Informe outro endereço.";

    /** O e-mail da conta vale em todas as clínicas: não pode ser de outra conta nem de outro usuário dessas clínicas. */
    private void exigirEmailLivreParaConta(String novoEmail, String contaId) {
        if (contaRepository.existsByEmail(novoEmail)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, MSG_EMAIL_EM_USO_CONTA);
        }
        boolean emUsoEmOutraClinica = mongoTemplate.find(org.springframework.data.mongodb.core.query.Query.query(
                        org.springframework.data.mongodb.core.query.Criteria.where("contaId").is(contaId)), User.class).stream()
                .anyMatch(u -> userLookupService.emailEmUso(novoEmail, u.getClinicaId()));
        if (emUsoEmOutraClinica) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, MSG_EMAIL_EM_USO_CONTA);
        }
    }

    /** Troca o e-mail na Conta e nos vínculos dela; o dono que muda o e-mail precisa confirmá-lo de novo. */
    private void aplicarEmailNaConta(String contaId, String novoEmail, boolean reconfirmar) {
        var porId = org.springframework.data.mongodb.core.query.Query.query(
                org.springframework.data.mongodb.core.query.Criteria.where("id").is(contaId));
        // Encerra as sessões de todas as clínicas: quem continua recebe o token novo na resposta
        var conta = new org.springframework.data.mongodb.core.query.Update().set("email", novoEmail).set("updatedAt", LocalDateTime.now())
                .inc("versaoSessao", 1);
        var vinculos = new org.springframework.data.mongodb.core.query.Update().set("email", novoEmail);
        if (reconfirmar) {
            conta.set("emailConfirmado", false).unset("emailConfirmadoEm");
            vinculos.set("emailConfirmado", false).unset("emailConfirmadoEm");
        }
        try {
            mongoTemplate.updateFirst(porId, conta, com.example.demo.model.Conta.class);
        } catch (DuplicateKeyException e) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, MSG_EMAIL_EM_USO_CONTA);
        }
        mongoTemplate.updateMulti(org.springframework.data.mongodb.core.query.Query.query(
                org.springframework.data.mongodb.core.query.Criteria.where("contaId").is(contaId)), vinculos, User.class);
    }

    /**
     * Grava a clínica. Com código informado, duplicidade é 400 como antes. Sem ele, o código sai do nome e, se já existir
     * (na checagem ou na corrida, pelo índice único), ganha um sufixo curto e tenta de novo.
     */
    private Clinica salvarComCodigo(Clinica clinica, String codigoInformado, boolean contaNova,
                                    com.example.demo.model.Conta conta) {
        String base = codigoInformado == null ? CodigoClinica.base(clinica.getNome()) : null;
        String codigo = codigoInformado != null ? codigoInformado
                : clinicaRepository.existsByCodigo(base) ? CodigoClinica.comSufixo(base) : base;
        for (int tentativa = 1; ; tentativa++) {
            clinica.setId(null);
            clinica.setCodigo(codigo);
            try {
                return clinicaRepository.save(clinica);
            } catch (DuplicateKeyException e) {
                if (codigoInformado != null) {
                    descartarContaNova(contaNova, conta);
                    throw new CampoInvalidoException("clinicaCodigo", MSG_CODIGO_EM_USO);
                }
                if (tentativa >= MAX_TENTATIVAS_CODIGO) {
                    descartarContaNova(contaNova, conta);
                    throw new ResponseStatusException(HttpStatus.CONFLICT, MSG_CODIGO_INDISPONIVEL);
                }
                codigo = CodigoClinica.comSufixo(base);
            }
        }
    }

    /** Cadastro que não chegou ao fim: a conta criada para ele não fica sem vínculo nenhum. */
    private void descartarContaNova(boolean contaNova, com.example.demo.model.Conta conta) {
        if (contaNova && conta != null) {
            contaRepository.deleteById(conta.getId());
        }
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
        String emailAntigo = currentUser.getEmail();
        boolean emailMudou = false;
        if (novoEmail != null && !novoEmail.equals(currentUser.getEmail())) {
            emailMudou = !novoEmail.equalsIgnoreCase(currentUser.getEmail());
            if (emailMudou) {
                // Trocar o e-mail muda onde chegam a recuperação de senha e os avisos: exige a senha atual
                recuperacaoSenhaService.conferirSenhaAtual(currentUser, data.getSenhaAtual());
            }
            if (emailMudou && userLookupService.emailEmUso(novoEmail, currentUser.getClinicaId())) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "E-mail já cadastrado " + denominacaoService.daClinica(currentUser.getClinicaId()).nesta() + ".");
            }
            if (emailMudou && currentUser.getContaId() != null) {
                exigirEmailLivreParaConta(novoEmail, currentUser.getContaId());
            }
            currentUser.setEmail(novoEmail);
        }

        boolean reconfirmar = emailMudou && (currentUser.getContaId() != null || currentUser.getRole() == RoleEnum.PROPRIETARIO);
        if (reconfirmar) {
            currentUser.setEmailConfirmado(false);
            currentUser.setEmailConfirmadoEm(null);
            authTokenService.invalidarPendentes(currentUser.getId(), TipoTokenAuthEnum.CONFIRMAR_EMAIL_DONO);
        }

        currentUser.setUpdatedAt(LocalDateTime.now());
        if (emailMudou && currentUser.getContaId() != null) {
            aplicarEmailNaConta(currentUser.getContaId(), novoEmail, reconfirmar);
        } else if (emailMudou) {
            currentUser.setVersaoSessao(currentUser.versaoSessaoEfetiva() + 1);
        }
        try {
            userRepository.save(currentUser);
        } catch (DuplicateKeyException e) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "E-mail já cadastrado " + denominacaoService.daClinica(currentUser.getClinicaId()).nesta() + ".");
        }

        Clinica clinica = clinicaRepository.findById(currentUser.getClinicaId())
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Clínica não encontrada."));

        if (reconfirmar) {
            confirmacaoEmailService.enviarConfirmacao(currentUser, clinica, request.getRemoteAddr());
        }
        if (emailMudou && emailAntigo != null) {
            recuperacaoSenhaService.enviarAlertaEmailAlterado(emailAntigo, currentUser.getName(), novoEmail);
        }

        String newToken = tokenService.generateToken(currentUser, clinica.getNome());
        return ResponseEntity.ok(AuthResponseDTO.de(newToken, currentUser));
    }
}
