package com.example.demo.service;

import com.example.demo.dto.MensagemDTO;
import com.example.demo.dto.RecuperarSenhaDTO;
import com.example.demo.dto.RedefinirSenhaDTO;
import com.example.demo.dto.ValidarCodigoRecuperacaoDTO;
import com.example.demo.dto.ValidarCodigoResponseDTO;
import com.example.demo.dto.ValidarTokenRequestDTO;
import com.example.demo.dto.ValidarTokenResponseDTO;
import com.example.demo.email.EmailDispatcher;
import com.example.demo.email.EmailService;
import com.example.demo.email.EmailTemplateService;
import com.example.demo.enums.TipoTokenAuthEnum;
import com.example.demo.model.AuthToken;
import com.example.demo.model.Clinica;
import com.example.demo.model.Conta;
import com.example.demo.model.User;
import com.example.demo.repository.ClinicaRepository;
import com.example.demo.repository.ContaRepository;
import com.example.demo.repository.UserRepository;
import com.example.demo.util.FormatadorTexto;
import com.example.demo.util.LimiteSenha;
import com.example.demo.util.FusoBrasil;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import com.example.demo.exception.CampoInvalidoException;
import org.springframework.http.HttpStatus;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

import java.time.Duration;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Collectors;

@Service
public class RecuperacaoSenhaService {

    static final String MSG_NEUTRA = "Se os dados informados estiverem corretos, enviamos as instruções para o seu e-mail.";
    static final Duration VALIDADE = Duration.ofMinutes(30);
    static final String TEXTO_VALIDADE = "30 minutos";
    static final Duration VALIDADE_CODIGO = Duration.ofMinutes(15);
    static final String TEXTO_VALIDADE_CODIGO = "15 minutos";
    static final Duration VALIDADE_TICKET = Duration.ofMinutes(5);
    static final int MAX_VALIDACOES_POR_EMAIL = 5;
    static final int MAX_VALIDACOES_POR_IP = 10;
    static final String MSG_CODIGO_INVALIDO = "Código inválido ou expirado. Verifique os dados ou solicite um novo.";
    static final String MSG_LIMITE_CODIGO = "Muitas tentativas. Aguarde alguns minutos e tente novamente.";
    static final String ASSUNTO_RESET = "Redefinir sua senha no Bokka";
    static final String ASSUNTO_ALERTA = "Sua senha foi alterada - Bokka";
    static final String ASSUNTO_EMAIL_ALTERADO = "O e-mail da sua conta foi alterado - Bokka";
    static final int MAX_PEDIDOS_POR_EMAIL = 3;
    static final int MAX_PEDIDOS_POR_IP = 10;
    static final Duration JANELA = Duration.ofMinutes(15);

    private static final DateTimeFormatter DATA_HORA =
            DateTimeFormatter.ofPattern("dd/MM/yyyy 'às' HH:mm", Locale.forLanguageTag("pt-BR"));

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
    private UserLookupService userLookupService;

    @Autowired
    private AcessoUsuarioService acessoUsuarioService;

    @Autowired
    private RateLimitService rateLimitService;

    @Autowired
    private org.springframework.data.mongodb.core.MongoTemplate mongoTemplate;

    @Autowired
    private TokenService tokenService;

    @Autowired
    private ContaRepository contaRepository;

    /** Tokens de senha da conta única guardam "conta:<contaId>" no lugar do userId (nunca colide com um ObjectId). */
    static final String PREFIXO_CONTA = "conta:";

    /** Piso de tempo da validação do código: toda resposta (certa ou errada) leva pelo menos isto. */
    @Value("${recuperacao.codigo.tempo-minimo-ms:250}")
    private long tempoMinimoValidacaoMs = 250;

    /**
     * Sempre devolve a mesma mensagem, exista a conta ou não, e mesmo com o limite estourado. O que depende
     * de a conta existir (emitir token e enviar) roda em segundo plano para não alterar o tempo de resposta.
     */
    public MensagemDTO solicitar(RecuperarSenhaDTO dto, String ip) {
        String email = FormatadorTexto.email(dto.getEmail());
        boolean porEmail = rateLimitService.registrarSePermitido("recuperar:email:" + email, MAX_PEDIDOS_POR_EMAIL, JANELA);
        boolean porIp = rateLimitService.registrarSePermitido("recuperar:ip:" + ip, MAX_PEDIDOS_POR_IP, JANELA);
        if (!porEmail || !porIp) {
            return new MensagemDTO(MSG_NEUTRA);
        }

        // O código da clínica deixou de existir: se vier de um link ou tela antiga, é ignorado
        Optional<Conta> conta = contaDoEmail(email);
        if (conta.isPresent()) {
            enviarResetConta(conta.get(), ip);
            return new MensagemDTO(MSG_NEUTRA);
        }
        for (Alvo alvo : localizarContas(email, null)) {
            enviarReset(alvo, ip);
        }
        return new MensagemDTO(MSG_NEUTRA);
    }

    /**
     * Passo 1 do fluxo por código: confere o código de 6 dígitos e devolve um ticket de 5 minutos para o
     * {@code /redefinir-senha}. Conta inexistente, clínica inexistente ou inativa, código errado, vencido,
     * bloqueado ou já usado dão a mesma resposta (400), e o tempo é nivelado por um piso fixo.
     */
    public ValidarCodigoResponseDTO validarCodigo(ValidarCodigoRecuperacaoDTO dto, String ip) {
        String email = FormatadorTexto.email(dto.getEmail());
        boolean porIp = rateLimitService.registrarSePermitido("validar-codigo:ip:" + ip, MAX_VALIDACOES_POR_IP, JANELA);
        boolean porEmail = rateLimitService.registrarSePermitido("validar-codigo:email:" + email, MAX_VALIDACOES_POR_EMAIL, JANELA);
        if (!porIp || !porEmail) {
            throw new ResponseStatusException(HttpStatus.TOO_MANY_REQUESTS, MSG_LIMITE_CODIGO);
        }

        long inicio = System.nanoTime();
        try {
            Optional<Conta> conta = contaDoEmail(email);
            if (conta.isPresent()) {
                String chave = PREFIXO_CONTA + conta.get().getId();
                AuthToken consumido = authTokenService.consumirPorCodigo(chave, TipoTokenAuthEnum.RESET_SENHA, dto.getCodigo())
                        .orElseThrow(this::codigoInvalido);
                var ticket = authTokenService.emitir(chave, consumido.getClinicaId(), TipoTokenAuthEnum.RESET_SENHA, VALIDADE_TICKET, ip);
                return new ValidarCodigoResponseDTO(true, ticket.token(), nomeDaConta(conta.get()), null, null);
            }
            List<Alvo> alvos = localizarContas(email, null);
            if (alvos.size() != 1) {
                authTokenService.simularConferencia(dto.getCodigo());
                throw codigoInvalido();
            }
            Alvo alvo = alvos.get(0);
            AuthToken consumido = authTokenService
                    .consumirPorCodigo(alvo.user().getId(), TipoTokenAuthEnum.RESET_SENHA, dto.getCodigo())
                    .orElseThrow(this::codigoInvalido);
            var ticket = authTokenService.emitir(alvo.user().getId(), consumido.getClinicaId(),
                    TipoTokenAuthEnum.RESET_SENHA, VALIDADE_TICKET, ip);
            return new ValidarCodigoResponseDTO(true, ticket.token(), alvo.user().getName(),
                    alvo.clinica().getNome(), alvo.clinica().getCodigo());
        } finally {
            aguardarPisoDeTempo(inicio);
        }
    }

    private void aguardarPisoDeTempo(long inicioNanos) {
        long faltaMs = tempoMinimoValidacaoMs - (System.nanoTime() - inicioNanos) / 1_000_000;
        if (faltaMs > 0) {
            try {
                Thread.sleep(faltaMs);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }
    }

    public ValidarTokenResponseDTO validarToken(ValidarTokenRequestDTO dto) {
        TipoTokenAuthEnum tipo = parseTipo(dto.getTipo());
        AuthToken token = authTokenService.validar(dto.getToken(), tipo);
        if (tipo == TipoTokenAuthEnum.RESET_SENHA && token.getUserId().startsWith(PREFIXO_CONTA)) {
            Conta conta = contaRepository.findById(token.getUserId().substring(PREFIXO_CONTA.length())).orElseThrow(this::invalido);
            return new ValidarTokenResponseDTO(true, nomeDaConta(conta), null, null, null);
        }
        boolean convite = tipo == TipoTokenAuthEnum.ATIVACAO_CONTA;
        User user = userRepository.findById(token.getUserId())
                .filter(convite ? acessoUsuarioService::podeAtivar : acessoUsuarioService::podeEntrar)
                .orElseThrow(this::invalido);
        Clinica clinica = clinicaAtiva(user);
        Boolean contaExistente = convite
                ? contaDoEmail(FormatadorTexto.email(user.getEmail())).filter(Conta::aceitaLoginPorSenha).isPresent()
                : null;
        return new ValidarTokenResponseDTO(true, user.getName(), clinica.getNome(), clinica.getCodigo(),
                convite ? nomeConvidante(token, user) : null, contaExistente);
    }

    static final int MIN_SENHA = 6;
    static final int MAX_ERROS_SENHA_ATUAL = 5;
    static final java.time.Duration JANELA_SENHA_ATUAL = java.time.Duration.ofMinutes(15);
    static final String MSG_SENHA_ATUAL = "Informe a senha atual.";
    static final String MSG_SENHA_INCORRETA = "Senha atual incorreta.";
    static final String MSG_TAMANHO_SENHA = "A senha deve ter entre 6 e 72 caracteres.";
    static final String MSG_SENHA_IGUAL = "A nova senha deve ser diferente da atual.";
    static final String MSG_CONFIRMACAO = "A confirmação não confere com a nova senha.";
    static final String MSG_LIMITE_SENHA = "Muitas tentativas. Aguarde alguns minutos e tente novamente.";

    /**
     * O logado troca a própria senha: exige a atual (5 erros em 15 minutos bloqueiam), aplica as regras do cadastro e da
     * redefinição, invalida links de redefinição pendentes e avisa por e-mail. Outras sessões continuam válidas.
     */
    public com.example.demo.dto.ClinicaDTOs.SenhaAlterada alterarDoLogado(com.example.demo.dto.ClinicaDTOs.AlterarSenha dto) {
        User logado = com.example.demo.security.AuthContextHelper.currentUser();
        User user = userRepository.findById(logado.getId()).orElseThrow(this::invalido);
        Conta conta = user.getContaId() == null ? null : contaRepository.findById(user.getContaId()).orElseThrow(this::invalido);
        String atual = dto == null ? null : dto.senhaAtual();
        String nova = dto == null ? null : dto.novaSenha();
        conferirSenhaAtual(user, atual);
        if (nova == null || nova.length() < MIN_SENHA || nova.length() > LimiteSenha.MAX_BYTES) {
            throw new CampoInvalidoException("novaSenha", MSG_TAMANHO_SENHA);
        }
        LimiteSenha.exigir("novaSenha", nova);
        if (nova.equals(atual)) {
            throw new CampoInvalidoException("novaSenha", MSG_SENHA_IGUAL);
        }
        if (!nova.equals(dto.confirmacao())) {
            throw new CampoInvalidoException("confirmacao", MSG_CONFIRMACAO);
        }
        if (conta != null) {
            // Conta única: a nova senha vale em todas as clínicas e encerra as sessões de todas elas
            String hash = encoder.encode(nova);
            mongoTemplate.updateFirst(
                    org.springframework.data.mongodb.core.query.Query.query(
                            org.springframework.data.mongodb.core.query.Criteria.where("id").is(conta.getId())),
                    new org.springframework.data.mongodb.core.query.Update()
                            .set("password", hash)
                            .unset("senhaBloqueada")
                            .set("updatedAt", LocalDateTime.now())
                            .inc("versaoSessao", 1),
                    Conta.class);
            Conta.espelharSenha(mongoTemplate, conta.getId(), hash);
            authTokenService.invalidarPendentes(PREFIXO_CONTA + conta.getId(), TipoTokenAuthEnum.RESET_SENHA);
            Clinica clinica = clinicaAtiva(user);
            enviarAlertaConta(conta, nomeDaConta(conta));
            return new com.example.demo.dto.ClinicaDTOs.SenhaAlterada("Senha alterada com sucesso.",
                    tokenService.generateToken(user, clinica.getCodigo(), clinica.getNome()));
        }
        // Só a senha e a data: não regrava o usuário inteiro lido no começo
        mongoTemplate.updateFirst(
                org.springframework.data.mongodb.core.query.Query.query(
                        org.springframework.data.mongodb.core.query.Criteria.where("id").is(user.getId())
                                .and("clinicaId").is(logado.getClinicaId())),
                new org.springframework.data.mongodb.core.query.Update()
                        .set("password", encoder.encode(nova))
                        .set("updatedAt", LocalDateTime.now())
                        .inc("versaoSessao", 1),
                User.class);
        authTokenService.invalidarPendentes(user.getId(), TipoTokenAuthEnum.RESET_SENHA);
        User atualizado = userRepository.findById(user.getId()).orElseThrow(this::invalido);
        Clinica clinica = clinicaAtiva(atualizado);
        enviarAlerta(atualizado, clinica);
        return new com.example.demo.dto.ClinicaDTOs.SenhaAlterada("Senha alterada com sucesso.",
                tokenService.generateToken(atualizado, clinica.getCodigo(), clinica.getNome()));
    }

    /**
     * Confere a senha atual do logado (da Conta, ou do vínculo no modelo anterior), com limite de erros por conta. Usada
     * para trocar a senha e o e-mail em Meu perfil.
     */
    public void conferirSenhaAtual(User user, String atual) {
        Conta conta = user.getContaId() == null ? null : contaRepository.findById(user.getContaId()).orElseThrow(this::invalido);
        String chave = conta != null ? "senha-atual:conta:" + conta.getId() : "senha-atual:user:" + user.getId();
        String hashAtual = conta != null ? conta.getPassword() : userRepository.findById(user.getId()).map(User::getPassword).orElse(null);
        if (rateLimitService.atingiuLimite(chave, MAX_ERROS_SENHA_ATUAL, JANELA_SENHA_ATUAL)) {
            throw new ResponseStatusException(HttpStatus.TOO_MANY_REQUESTS, MSG_LIMITE_SENHA);
        }
        if (atual == null || atual.isEmpty()) {
            throw new CampoInvalidoException("senhaAtual", MSG_SENHA_ATUAL);
        }
        if (hashAtual == null || !encoder.matches(atual, hashAtual)) {
            rateLimitService.registrar(chave, JANELA_SENHA_ATUAL);
            throw new CampoInvalidoException("senhaAtual", MSG_SENHA_INCORRETA);
        }
        rateLimitService.esquecer(chave);
    }

    /** Avisa o endereço antigo de que o e-mail da conta mudou; o novo aparece mascarado. */
    public void enviarAlertaEmailAlterado(String emailAntigo, String nome, String emailNovo) {
        String dataHora = DATA_HORA.format(java.time.ZonedDateTime.now(FusoBrasil.ZONA));
        String novoMascarado = mascarar(emailNovo);
        dispatcher.executar("email-alterado-alerta", () -> {
            Map<String, String> variaveis = Map.of(
                    "nome", nome == null ? "" : nome,
                    "emailNovo", novoMascarado,
                    "dataHora", dataHora);
            emailService.enviar(emailAntigo, ASSUNTO_EMAIL_ALTERADO,
                    templateService.renderizar("email-alterado", variaveis),
                    templateService.renderizarTexto("email-alterado", variaveis),
                    "email-alterado");
        });
    }

    static String mascarar(String email) {
        if (email == null || !email.contains("@")) {
            return "";
        }
        String[] partes = email.split("@", 2);
        return (partes[0].isEmpty() ? "" : partes[0].substring(0, 1)) + "***@" + partes[1];
    }

    public MensagemDTO redefinir(RedefinirSenhaDTO dto) {
        LimiteSenha.exigir("novaSenha", dto.getNovaSenha());
        AuthToken consumido = authTokenService.consumir(dto.getToken(), TipoTokenAuthEnum.RESET_SENHA);
        if (consumido.getUserId().startsWith(PREFIXO_CONTA)) {
            return redefinirConta(consumido.getUserId().substring(PREFIXO_CONTA.length()), dto.getNovaSenha());
        }
        User user = userRepository.findById(consumido.getUserId())
                .filter(acessoUsuarioService::podeEntrar)
                .orElseThrow(this::invalido);
        Clinica clinica = clinicaAtiva(user);

        user.setPassword(encoder.encode(dto.getNovaSenha()));
        user.setUpdatedAt(LocalDateTime.now());
        userRepository.save(user);
        User.incrementarVersaoSessao(mongoTemplate, user.getId());
        authTokenService.invalidarPendentes(user.getId(), TipoTokenAuthEnum.RESET_SENHA);

        enviarAlerta(user, clinica);
        return new MensagemDTO("Senha alterada com sucesso.");
    }

    /**
     * Redefinição pela conta única: vale para todas as clínicas, desbloqueia a conta da migração e encerra todas as
     * sessões. Funciona também sem vínculo ativo (a conta continua existindo).
     */
    private MensagemDTO redefinirConta(String contaId, String novaSenha) {
        Conta conta = contaRepository.findById(contaId).orElseThrow(this::invalido);
        String hash = encoder.encode(novaSenha);
        mongoTemplate.updateFirst(
                org.springframework.data.mongodb.core.query.Query.query(
                        org.springframework.data.mongodb.core.query.Criteria.where("id").is(contaId)),
                new org.springframework.data.mongodb.core.query.Update()
                        .set("password", hash)
                        .unset("senhaBloqueada")
                        .set("updatedAt", LocalDateTime.now())
                        .inc("versaoSessao", 1),
                Conta.class);
        Conta.espelharSenha(mongoTemplate, contaId, hash);
        authTokenService.invalidarPendentes(PREFIXO_CONTA + contaId, TipoTokenAuthEnum.RESET_SENHA);
        enviarAlertaConta(conta, nomeDaConta(conta));
        return new MensagemDTO("Senha alterada com sucesso.");
    }

    private Optional<Conta> contaDoEmail(String email) {
        return email == null ? Optional.empty() : contaRepository.findByEmail(email);
    }

    /** Nome para a saudação: o de um vínculo da conta (de preferência ativo); sem vínculo, vazio. */
    private String nomeDaConta(Conta conta) {
        List<User> vinculos = mongoTemplate.find(org.springframework.data.mongodb.core.query.Query.query(
                org.springframework.data.mongodb.core.query.Criteria.where("contaId").is(conta.getId())), User.class);
        return vinculos.stream().filter(u -> Boolean.TRUE.equals(u.getAtivo())).map(User::getName).filter(n -> n != null && !n.isBlank())
                .findFirst()
                .or(() -> vinculos.stream().map(User::getName).filter(n -> n != null && !n.isBlank()).findFirst())
                .orElse("");
    }

    private void enviarResetConta(Conta conta, String ip) {
        String chave = PREFIXO_CONTA + conta.getId();
        String nome = nomeDaConta(conta);
        String destino = conta.getEmail();
        dispatcher.executar("reset-senha", () -> {
            var emitido = authTokenService.emitirComCodigo(chave, null, TipoTokenAuthEnum.RESET_SENHA, VALIDADE, VALIDADE_CODIGO, ip);
            String link = templateService.linkFrontend("/redefinir-senha", "token", emitido.token());
            Map<String, String> variaveis = Map.of(
                    "nome", nome,
                    "link", link,
                    "validade", TEXTO_VALIDADE,
                    "codigoFormatado", emitido.codigo().substring(0, 3) + " " + emitido.codigo().substring(3),
                    "validadeCodigo", TEXTO_VALIDADE_CODIGO);
            emailService.enviar(destino, ASSUNTO_RESET,
                    templateService.renderizar("reset-senha-conta", variaveis),
                    templateService.renderizarTexto("reset-senha-conta", variaveis),
                    "reset-senha");
        });
    }

    private void enviarAlertaConta(Conta conta, String nome) {
        String destino = conta.getEmail();
        String dataHora = DATA_HORA.format(java.time.ZonedDateTime.now(FusoBrasil.ZONA));
        dispatcher.executar("senha-alterada-alerta", () -> {
            Map<String, String> variaveis = Map.of(
                    "nome", nome,
                    "link", templateService.linkFrontend("/recuperar-senha"),
                    "dataHora", dataHora);
            emailService.enviar(destino, ASSUNTO_ALERTA,
                    templateService.renderizar("senha-alterada-conta", variaveis),
                    templateService.renderizarTexto("senha-alterada-conta", variaveis),
                    "senha-alterada");
        });
    }

    private String nomeConvidante(AuthToken token, User convidado) {
        return Optional.ofNullable(token.getEmitidoPor())
                .flatMap(userRepository::findById)
                .filter(u -> convidado.getClinicaId().equals(u.getClinicaId()))
                .map(User::getName)
                .orElse(null);
    }

    private Clinica clinicaAtiva(User user) {
        return clinicaRepository.findById(user.getClinicaId())
                .filter(c -> Boolean.TRUE.equals(c.getAtivo()))
                .orElseThrow(this::invalido);
    }

    private record Alvo(User user, Clinica clinica) {}

    private List<Alvo> localizarContas(String email, String clinicaCodigo) {
        if (email == null) {
            return List.of();
        }
        String codigo = clinicaCodigo == null ? "" : clinicaCodigo.trim().toLowerCase();
        List<Alvo> alvos = new ArrayList<>();
        if (!codigo.isEmpty()) {
            Optional<Clinica> clinica = clinicaRepository.findByCodigo(codigo).filter(c -> Boolean.TRUE.equals(c.getAtivo()));
            clinica.flatMap(c -> userLookupService.buscarPorEmail(email, c.getId())
                            .filter(acessoUsuarioService::podeEntrar)
                            .map(u -> new Alvo(u, c)))
                    .ifPresent(alvos::add);
            return alvos;
        }
        List<User> contas = userLookupService.buscarContasPorEmail(email).stream().filter(acessoUsuarioService::podeEntrar).toList();
        if (contas.isEmpty()) {
            return alvos;
        }
        Map<String, Clinica> clinicas = clinicaRepository.findAllById(
                        contas.stream().map(User::getClinicaId).distinct().toList()).stream()
                .filter(c -> Boolean.TRUE.equals(c.getAtivo()))
                .collect(Collectors.toMap(Clinica::getId, c -> c));
        for (User conta : contas) {
            Clinica clinica = clinicas.get(conta.getClinicaId());
            if (clinica != null) {
                alvos.add(new Alvo(conta, clinica));
            }
        }
        return alvos;
    }

    private void enviarReset(Alvo alvo, String ip) {
        String userId = alvo.user().getId();
        String clinicaId = alvo.clinica().getId();
        String codigo = alvo.clinica().getCodigo();
        String nome = alvo.user().getName();
        String nomeClinica = alvo.clinica().getNome();
        String destino = alvo.user().getEmail();
        dispatcher.executar("reset-senha", () -> {
            var emitido = authTokenService.emitirComCodigo(userId, clinicaId, TipoTokenAuthEnum.RESET_SENHA,
                    VALIDADE, VALIDADE_CODIGO, ip);
            String link = templateService.linkFrontend("/redefinir-senha", "token", emitido.token(), "c", codigo);
            Map<String, String> variaveis = Map.of(
                    "nome", vazioSeNulo(nome),
                    "nomeClinica", vazioSeNulo(nomeClinica),
                    "link", link,
                    "validade", TEXTO_VALIDADE,
                    "codigoFormatado", emitido.codigo().substring(0, 3) + " " + emitido.codigo().substring(3),
                    "validadeCodigo", TEXTO_VALIDADE_CODIGO);
            emailService.enviar(destino, ASSUNTO_RESET,
                    templateService.renderizar("reset-senha", variaveis),
                    templateService.renderizarTexto("reset-senha", variaveis),
                    "reset-senha");
        });
    }

    private void enviarAlerta(User user, Clinica clinica) {
        String nome = vazioSeNulo(user.getName());
        String nomeClinica = vazioSeNulo(clinica.getNome());
        String destino = user.getEmail();
        String codigo = clinica.getCodigo();
        String dataHora = DATA_HORA.format(java.time.ZonedDateTime.now(FusoBrasil.ZONA));
        dispatcher.executar("senha-alterada-alerta", () -> {
            String link = templateService.linkFrontend("/recuperar-senha", "c", codigo);
            Map<String, String> variaveis = Map.of(
                    "nome", nome,
                    "nomeClinica", nomeClinica,
                    "link", link,
                    "dataHora", dataHora);
            emailService.enviar(destino, ASSUNTO_ALERTA,
                    templateService.renderizar("senha-alterada-alerta", variaveis),
                    templateService.renderizarTexto("senha-alterada-alerta", variaveis),
                    "senha-alterada");
        });
    }

    private TipoTokenAuthEnum parseTipo(String tipo) {
        try {
            return TipoTokenAuthEnum.valueOf(tipo.trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException | NullPointerException e) {
            throw invalido();
        }
    }

    private String vazioSeNulo(String valor) {
        return valor == null ? "" : valor;
    }

    private ResponseStatusException codigoInvalido() {
        return new ResponseStatusException(HttpStatus.BAD_REQUEST, MSG_CODIGO_INVALIDO);
    }

    private ResponseStatusException invalido() {
        return new ResponseStatusException(HttpStatus.BAD_REQUEST, AuthTokenService.MENSAGEM_INVALIDO);
    }
}
