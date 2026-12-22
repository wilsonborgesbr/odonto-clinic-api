package com.example.demo.service;

import com.auth0.jwt.exceptions.JWTVerificationException;
import com.example.demo.dto.AuthResponseDTO;
import com.example.demo.dto.LoginRequestDTO;
import com.example.demo.dto.LoginResponse;
import com.example.demo.dto.SelecaoClinicaDTO;
import com.example.demo.dto.SelecaoClinicaDTO.ClinicaOpcao;
import com.example.demo.model.Clinica;
import com.example.demo.model.Conta;
import com.example.demo.model.User;
import com.example.demo.repository.ClinicaRepository;
import com.example.demo.repository.ContaRepository;
import com.example.demo.repository.UserRepository;
import com.example.demo.util.FormatadorTexto;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

import java.time.Duration;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

@Service
public class LoginService {

    static final int MAX_FALHAS_POR_EMAIL = 10;
    static final int MAX_FALHAS_POR_IP = 30;
    static final Duration JANELA = Duration.ofMinutes(15);

    static final String MSG_CREDENCIAIS = "Credenciais inválidas.";
    static final String MSG_LIMITE = "Muitas tentativas. Aguarde alguns minutos e tente novamente.";
    static final String MSG_TICKET = "Ticket inválido ou expirado. Faça login novamente.";
    public static final String MSG_SEM_CLINICA = "Você não tem acesso ativo a nenhuma clínica.";

    private final BCryptPasswordEncoder encoder = new BCryptPasswordEncoder();
    /** Hash descartável para gastar o mesmo tempo de BCrypt quando o e-mail não existe. */
    private final String hashFalso = encoder.encode(UUID.randomUUID().toString());

    @Autowired
    private UserRepository userRepository;

    @Autowired
    private ClinicaRepository clinicaRepository;

    @Autowired
    private UserLookupService userLookupService;

    @Autowired
    private AcessoUsuarioService acessoUsuarioService;

    @Autowired
    private TokenService tokenService;

    @Autowired
    private RateLimitService rateLimitService;

    @Autowired
    private ContaRepository contaRepository;

    @Autowired
    private ContaService contaService;

    public LoginResponse login(LoginRequestDTO data, String ip) {
        String email = FormatadorTexto.email(data.getEmail());
        String chaveIp = "login:ip:" + ip;
        String chaveEmail = "login:email:" + email;
        verificarLimite(chaveEmail, chaveIp);

        // O código da clínica não existe mais no login: se vier (frontend antigo), é ignorado
        Conta conta = email == null ? null : contaRepository.findByEmail(email).orElse(null);
        LoginResponse resposta = conta != null
                ? loginPorConta(data, conta, chaveEmail, chaveIp)
                : loginSemCodigo(data, email, chaveEmail, chaveIp);
        rateLimitService.esquecer(chaveEmail);
        return resposta;
    }

    /**
     * Conta única: a senha é conferida na Conta e só depois se olha os vínculos. Senha errada e conta bloqueada pela
     * migração respondem igual ao e-mail inexistente. Sem vínculo ativo, a resposta é clara (a senha já provou a posse).
     */
    private LoginResponse loginPorConta(LoginRequestDTO data, Conta conta, String chaveEmail, String chaveIp) {
        if (!conta.aceitaLoginPorSenha()) {
            encoder.matches(data.getPassword(), hashFalso);
            throw falhar(chaveEmail, chaveIp, MSG_CREDENCIAIS);
        }
        if (!encoder.matches(data.getPassword(), conta.getPassword())) {
            throw falhar(chaveEmail, chaveIp, MSG_CREDENCIAIS);
        }
        List<User> vinculos = contaService.vinculosAtivos(conta.getId());
        if (vinculos.isEmpty()) {
            // Mesmo com convite pendente: a resposta não conta se há convite (ele chega pelo link do e-mail)
            rateLimitService.esquecer(chaveEmail);
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, MSG_SEM_CLINICA);
        }
        Map<String, Clinica> clinicas = clinicaRepository.findAllById(vinculos.stream().map(User::getClinicaId).toList())
                .stream().collect(Collectors.toMap(Clinica::getId, Function.identity()));
        if (vinculos.size() == 1) {
            User user = vinculos.get(0);
            Clinica clinica = clinicas.get(user.getClinicaId());
            return AuthResponseDTO.de(tokenService.generateToken(user, clinica.getCodigo(), clinica.getNome()), user);
        }
        return SelecaoClinicaDTO.de(tokenService.generateTicketSelecaoClinicaDe(vinculos),
                contaService.opcoes(vinculos.stream().map(u -> clinicas.get(u.getClinicaId())).toList()));
    }

    /**
     * Sem código: procura o e-mail em todas as clínicas, mas só revela algo depois que a senha casa.
     * Senha errada, e-mail inexistente e conta inativa respondem igual (401 genérico, mesmo custo de BCrypt).
     */
    private LoginResponse loginSemCodigo(LoginRequestDTO data, String email, String chaveEmail, String chaveIp) {
        Map<String, Clinica> clinicasAtivas = new LinkedHashMap<>();
        List<User> candidatos = new ArrayList<>();
        List<User> contas = userLookupService.buscarContasPorEmail(email);
        if (!contas.isEmpty()) {
            Map<String, Clinica> porId = clinicaRepository.findAllById(
                            contas.stream().map(User::getClinicaId).distinct().toList()).stream()
                    .filter(c -> Boolean.TRUE.equals(c.getAtivo()))
                    .collect(Collectors.toMap(Clinica::getId, Function.identity()));
            for (User conta : contas) {
                if (porId.containsKey(conta.getClinicaId()) && acessoUsuarioService.podeEntrar(conta)) {
                    candidatos.add(conta);
                    clinicasAtivas.put(conta.getClinicaId(), porId.get(conta.getClinicaId()));
                }
            }
        }

        if (candidatos.isEmpty()) {
            encoder.matches(data.getPassword(), hashFalso);
            throw falhar(chaveEmail, chaveIp, MSG_CREDENCIAIS);
        }

        List<User> casaram = new ArrayList<>();
        for (User candidato : candidatos) {
            if (senhaConfere(data.getPassword(), candidato)) {
                casaram.add(candidato);
            }
        }

        if (casaram.isEmpty()) {
            throw falhar(chaveEmail, chaveIp, MSG_CREDENCIAIS);
        }
        if (casaram.size() == 1) {
            User user = casaram.get(0);
            Clinica clinica = clinicasAtivas.get(user.getClinicaId());
            return AuthResponseDTO.de(tokenService.generateToken(user, clinica.getCodigo(), clinica.getNome()), user);
        }

        List<ClinicaOpcao> opcoes = contaService.opcoes(casaram.stream().map(u -> clinicasAtivas.get(u.getClinicaId())).toList());
        String ticket = tokenService.generateTicketSelecaoClinicaDe(casaram);
        return SelecaoClinicaDTO.de(ticket, opcoes);
    }

    public AuthResponseDTO selecionarClinica(String ticket, String clinicaId, String ip) {
        String chaveIp = "selecao:ip:" + ip;
        if (rateLimitService.atingiuLimite(chaveIp, MAX_FALHAS_POR_IP, JANELA)) {
            throw new ResponseStatusException(HttpStatus.TOO_MANY_REQUESTS, MSG_LIMITE);
        }

        java.util.Map<String, Integer> versoes;
        try {
            versoes = tokenService.validarTicketComVersoes(ticket);
        } catch (JWTVerificationException e) {
            rateLimitService.registrar(chaveIp, JANELA);
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, MSG_TICKET);
        }

        User user = userRepository.findAllById(new ArrayList<>(versoes.keySet())).stream()
                .filter(u -> clinicaId.equals(u.getClinicaId()))
                // Senha trocada depois do ticket: a escolha não vale mais
                .filter(u -> versoes.get(u.getId()) == tokenService.versaoSessaoDe(u))
                .filter(acessoUsuarioService::podeEntrar)
                .findFirst()
                .orElse(null);
        Clinica clinica = user == null ? null : clinicaRepository.findById(user.getClinicaId())
                .filter(c -> Boolean.TRUE.equals(c.getAtivo()))
                .orElse(null);
        if (clinica == null) {
            rateLimitService.registrar(chaveIp, JANELA);
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, MSG_TICKET);
        }
        return AuthResponseDTO.de(tokenService.generateToken(user, clinica.getCodigo(), clinica.getNome()), user);
    }

    static final String MSG_CLINICA_NAO_ENCONTRADA = "Clínica não encontrada.";

    /** Troca de clínica sem pedir senha: só entre vínculos ativos da mesma conta (o SecurityFilter já conferiu a sessão). */
    public AuthResponseDTO trocarClinica(String clinicaId) {
        User logado = com.example.demo.security.AuthContextHelper.currentUser();
        User destino = contaService.vinculoAtivo(logado.getContaId(), clinicaId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, MSG_CLINICA_NAO_ENCONTRADA));
        Clinica clinica = clinicaRepository.findById(destino.getClinicaId())
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, MSG_CLINICA_NAO_ENCONTRADA));
        return AuthResponseDTO.de(tokenService.generateToken(destino, clinica.getCodigo(), clinica.getNome()), destino);
    }

    /** O ticket da tela de escolha ainda vale e inclui um vínculo ativo nesta clínica (para mostrar o logotipo). */
    public boolean ticketIncluiClinica(String ticket, String clinicaId) {
        java.util.Map<String, Integer> versoes;
        try {
            versoes = tokenService.validarTicketComVersoes(ticket);
        } catch (JWTVerificationException e) {
            return false;
        }
        return userRepository.findAllById(new ArrayList<>(versoes.keySet())).stream()
                .filter(u -> clinicaId.equals(u.getClinicaId()))
                .filter(u -> versoes.get(u.getId()) == tokenService.versaoSessaoDe(u))
                .filter(acessoUsuarioService::podeEntrar)
                .anyMatch(u -> clinicaRepository.existsByIdAndAtivoTrue(clinicaId));
    }

    private boolean senhaConfere(String senha, User user) {
        return user.getPassword() != null && encoder.matches(senha, user.getPassword());
    }

    /**
     * Confere a senha da Conta fora do login (cadastro de clínica com e-mail que já tem conta), com o mesmo limite de
     * tentativas por e-mail e por IP do login. Senha errada ou conta bloqueada: erro no campo indicado.
     */
    public void conferirSenhaDaConta(Conta conta, String senha, String ip, String campo, String mensagem) {
        String chaveEmail = "login:email:" + conta.getEmail();
        String chaveIp = "login:ip:" + ip;
        verificarLimite(chaveEmail, chaveIp);
        boolean confere = conta.aceitaLoginPorSenha() && senha != null && encoder.matches(senha, conta.getPassword());
        if (!conta.aceitaLoginPorSenha()) {
            encoder.matches(senha == null ? "" : senha, hashFalso);
        }
        if (!confere) {
            falhar(chaveEmail, chaveIp, mensagem);
            throw new com.example.demo.exception.CampoInvalidoException(campo, mensagem);
        }
        rateLimitService.esquecer(chaveEmail);
    }

    private void verificarLimite(String chaveEmail, String chaveIp) {
        if (rateLimitService.atingiuLimite(chaveEmail, MAX_FALHAS_POR_EMAIL, JANELA)
                || rateLimitService.atingiuLimite(chaveIp, MAX_FALHAS_POR_IP, JANELA)) {
            throw new ResponseStatusException(HttpStatus.TOO_MANY_REQUESTS, MSG_LIMITE);
        }
    }

    private ResponseStatusException falhar(String chaveEmail, String chaveIp, String mensagem) {
        rateLimitService.registrar(chaveEmail, JANELA);
        rateLimitService.registrar(chaveIp, JANELA);
        return new ResponseStatusException(HttpStatus.UNAUTHORIZED, mensagem);
    }
}
