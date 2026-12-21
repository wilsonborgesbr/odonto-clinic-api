package com.example.demo.config;

import com.example.demo.repository.ClinicaRepository;
import com.example.demo.service.AcessoUsuarioService;
import com.example.demo.service.UserLookupService;
import com.example.demo.service.TokenService;
import com.auth0.jwt.exceptions.JWTVerificationException;
import com.auth0.jwt.interfaces.DecodedJWT;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;

@Component
public class SecurityFilter extends OncePerRequestFilter {

    /** Marca a requisição cujo token é de uma sessão encerrada pela troca de senha; rota protegida responde 401. */
    public static final String SESSAO_ENCERRADA = "bokka.sessaoEncerrada";
    public static final String MSG_SESSAO_ENCERRADA = "Sessão encerrada. Entre novamente.";

    @Autowired
    private TokenService tokenService;

    @Autowired
    private UserLookupService userLookupService;

    @Autowired
    private ClinicaRepository clinicaRepository;

    @Autowired
    private AcessoUsuarioService acessoUsuarioService;

    /**
     * A saúde do monitoramento ignora o token: sem isso, um JWT válido faria o filtro consultar o banco a cada chamada,
     * fora do cache e do tempo máximo da saúde, e daria 500 com o Mongo fora em vez de DOWN.
     */
    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        return AssinaturaFilter.ehSaude(request);
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request,
                                    HttpServletResponse response,
                                    FilterChain filterChain) throws ServletException, IOException {
        var token = recoverToken(request);
        if (token != null && !token.isBlank()) {
            try {
                DecodedJWT decoded = tokenService.decode(token);
                String email = decoded.getSubject();
                String clinicaId = decoded.getClaim("clinicaId").asString();
                String userId = decoded.getClaim("userId").asString();
                // Token antigo sem a claim vale 0; trocar a senha sobe a versão e derruba as outras sessões
                Integer claimVersao = decoded.getClaim("versaoSessao").asInt();
                int versao = claimVersao == null ? 0 : claimVersao;

                if (email != null && clinicaId != null && userId != null) {
                    userLookupService.buscarPorEmail(email, clinicaId)
                            // O e-mail de um usuário removido pode ser reaproveitado: o token vale só para a conta de origem
                            .filter(user -> userId.equals(user.getId()))
                            .filter(user -> {
                                boolean vale = user.versaoSessaoEfetiva() == versao;
                                if (!vale) {
                                    request.setAttribute(SESSAO_ENCERRADA, Boolean.TRUE);
                                }
                                return vale;
                            })
                            .filter(acessoUsuarioService::podeEntrar)
                            .filter(user -> clinicaRepository.existsByIdAndAtivoTrue(user.getClinicaId()))
                            .ifPresent(user -> {
                                var auth = new UsernamePasswordAuthenticationToken(
                                        user, null, user.getAuthorities());
                                SecurityContextHolder.getContext().setAuthentication(auth);
                            });
                }
            } catch (JWTVerificationException ignored) {
                // Token inválido ou expirado — segue sem autenticar (retornará 401 no controller protegido).
            }
        }

        filterChain.doFilter(request, response);
    }

    private String recoverToken(HttpServletRequest request) {
        var authHeader = request.getHeader("Authorization");
        if (authHeader == null) return null;
        return authHeader.replace("Bearer ", "");
    }
}
