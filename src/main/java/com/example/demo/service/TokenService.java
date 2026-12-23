package com.example.demo.service;

import com.auth0.jwt.JWT;
import com.auth0.jwt.algorithms.Algorithm;
import com.auth0.jwt.exceptions.JWTCreationException;
import com.auth0.jwt.exceptions.JWTVerificationException;
import com.auth0.jwt.interfaces.DecodedJWT;
import com.example.demo.enums.PermissaoEnum;
import com.example.demo.model.Conta;
import com.example.demo.model.User;
import com.example.demo.repository.ContaRepository;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.stream.Collectors;

@Service
public class TokenService {

    @Value("${api.security.token.secret}")
    private String secret;

    @Autowired
    private ContaRepository contaRepository;

    private static final String ISSUER = "auth-api";
    private static final String ISSUER_TICKET = "auth-api-selecao-clinica";
    static final Duration VALIDADE_TICKET = Duration.ofMinutes(5);

    /**
     * Gera JWT com todas as claims necessárias pro RBAC:
     * - sub (email), name
     * - clinicaId (identifica o tenant) e clinicaNome (nome comercial, só para exibição). O código da clínica não vai
     *   no token: é só do backend (tokens antigos com a claim clinicaCodigo seguem aceitos, a claim é ignorada)
     * - role
     * - permissoes (array — o frontend usa direto pra montar sidebar)
     * - contaId e versaoSessao: com conta única, a versão é a da Conta (trocar a senha derruba todas as clínicas);
     *   sem contaId (legado), a do próprio vínculo
     */
    public String generateToken(User user, String clinicaNome) {
        int versaoSessao = versaoSessaoDe(user);
        try {
            Algorithm algorithm = Algorithm.HMAC256(secret);
            List<String> perms = user.permissoesEfetivas().stream()
                    .map(PermissaoEnum::name)
                    .collect(Collectors.toList());

            return JWT.create()
                    .withIssuer(ISSUER)
                    .withSubject(user.getEmail())
                    .withClaim("name", user.getName())
                    .withClaim("userId", user.getId())
                    .withClaim("clinicaId", user.getClinicaId())
                    .withClaim("clinicaNome", clinicaNome)
                    .withClaim("role", user.getRole() != null ? user.getRole().name() : null)
                    .withClaim("permissoes", perms)
                    .withClaim("contaId", user.getContaId())
                    .withClaim("versaoSessao", versaoSessao)
                    .withExpiresAt(genExpirationDate())
                    .sign(algorithm);
        } catch (JWTCreationException exception) {
            throw new RuntimeException("Erro ao gerar token", exception);
        }
    }

    /**
     * Ticket assinado de curta duração emitido quando a mesma senha casa em mais de uma clínica.
     * Usa outro issuer e não tem clinicaId: nunca é aceito como token de acesso pelo {@code SecurityFilter}.
     */
    public String generateTicketSelecaoClinica(List<String> userIds) {
        return gerarTicket(userIds, null);
    }

    /** Ticket que guarda também a versão de sessão de cada conta: trocar a senha antes de escolher invalida a escolha. */
    public String generateTicketSelecaoClinicaDe(List<User> usuarios) {
        return gerarTicket(usuarios.stream().map(User::getId).toList(),
                usuarios.stream().map(this::versaoSessaoDe).toList());
    }

    /** Versão de sessão de cada conta do ticket (ticket sem versões: 0); lança {@link JWTVerificationException} se inválido. */
    public java.util.Map<String, Integer> validarTicketComVersoes(String ticket) {
        DecodedJWT decoded = JWT.require(Algorithm.HMAC256(secret)).withIssuer(ISSUER_TICKET).build().verify(ticket);
        List<String> ids = decoded.getClaim("userIds").asList(String.class);
        List<Integer> versoes = decoded.getClaim("versoes").asList(Integer.class);
        java.util.Map<String, Integer> resultado = new java.util.LinkedHashMap<>();
        if (ids != null) {
            for (int i = 0; i < ids.size(); i++) {
                resultado.put(ids.get(i), versoes != null && i < versoes.size() ? versoes.get(i) : 0);
            }
        }
        return resultado;
    }

    private String gerarTicket(List<String> userIds, List<Integer> versoes) {
        try {
            var ticket = JWT.create()
                    .withIssuer(ISSUER_TICKET)
                    .withClaim("userIds", userIds)
                    .withExpiresAt(Instant.now().plus(VALIDADE_TICKET));
            if (versoes != null) {
                ticket.withClaim("versoes", versoes);
            }
            return ticket.sign(Algorithm.HMAC256(secret));
        } catch (JWTCreationException exception) {
            throw new RuntimeException("Erro ao gerar ticket", exception);
        }
    }

    /** Ids de usuário autorizados pelo ticket; lança {@link JWTVerificationException} se inválido ou expirado. */
    public List<String> validarTicketSelecaoClinica(String ticket) {
        DecodedJWT decoded = JWT.require(Algorithm.HMAC256(secret)).withIssuer(ISSUER_TICKET).build().verify(ticket);
        List<String> ids = decoded.getClaim("userIds").asList(String.class);
        return ids == null ? List.of() : ids;
    }

    /** Retorna o subject (email) se o token for válido, senão string vazia. */
    public String validateToken(String token) {
        try {
            return decode(token).getSubject();
        } catch (JWTVerificationException exception) {
            return "";
        }
    }

    /** Decodifica o token retornando o objeto completo (para leitura de claims). */
    public DecodedJWT decode(String token) {
        Algorithm algorithm = Algorithm.HMAC256(secret);
        return JWT.require(algorithm).withIssuer(ISSUER).build().verify(token);
    }

    /** Versão de sessão que vale para o vínculo: a da Conta quando houver contaId (Conta inexistente: -1, nunca aceita). */
    public int versaoSessaoDe(User user) {
        if (user.getContaId() == null) {
            return user.versaoSessaoEfetiva();
        }
        return contaRepository.findById(user.getContaId()).map(Conta::versaoSessaoEfetiva).orElse(-1);
    }

    private Instant genExpirationDate() {
        return LocalDateTime.now().plusHours(24).toInstant(ZoneOffset.of("-03:00"));
    }
}
