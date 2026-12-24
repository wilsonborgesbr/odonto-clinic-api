package com.example.demo.config;

import com.example.demo.controller.SaudeController;
import com.example.demo.enums.DenominacaoEnum;
import com.example.demo.enums.StatusAssinaturaEnum;
import com.example.demo.exception.ForaDoPlanoException;
import com.example.demo.model.Assinatura;
import com.example.demo.model.User;
import com.example.demo.service.AssinaturaService;
import com.example.demo.service.DenominacaoService;
import com.example.demo.service.PlanoLimiteService;
import com.example.demo.service.RelogioAssinatura;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.http.HttpStatus;
import org.springframework.http.server.PathContainer;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.filter.OncePerRequestFilter;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.servlet.HandlerExceptionResolver;
import org.springframework.web.util.ServletRequestPathUtils;

import java.io.IOException;
import java.util.Set;

/**
 * Bloqueio por assinatura, separado do {@code Clinica.ativo}: com a cobrança em aberto o dono continua logando para
 * pagar. Rotas operacionais respondem 402 (o frontend não desloga com 402); sessão e assinatura seguem liberadas.
 * Também barra, com 403 e mensagem, os módulos que o plano contratado não inclui.
 */
public class AssinaturaFilter extends OncePerRequestFilter {

    static final String MSG_TRIAL_EXPIRADO = "Seu período de teste terminou. Escolha um plano para continuar usando o Bokka.";

    private static final Set<String> LIBERADAS = Set.of("/api/usuarios/me", "/api/usuarios/me/preferences");
    private static final String[] PREFIXOS_LIBERADOS = {"/api/assinatura", "/api/public/webhooks"};

    private final AssinaturaService assinaturaService;
    private final PlanoLimiteService planoLimiteService;
    private final RelogioAssinatura relogio;
    private final HandlerExceptionResolver resolvedorDeErros;
    private final DenominacaoService denominacaoService;

    public AssinaturaFilter(AssinaturaService assinaturaService, PlanoLimiteService planoLimiteService, RelogioAssinatura relogio,
                            HandlerExceptionResolver resolvedorDeErros, DenominacaoService denominacaoService) {
        this.assinaturaService = assinaturaService;
        this.planoLimiteService = planoLimiteService;
        this.relogio = relogio;
        this.resolvedorDeErros = resolvedorDeErros;
        this.denominacaoService = denominacaoService;
    }

    /** A saúde do monitoramento não depende de assinatura nem de login: nem passa por aqui. */
    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        return ehSaude(request);
    }

    static boolean ehSaude(HttpServletRequest request) {
        return SaudeController.CAMINHO.equals(caminhoRoteado(request));
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        String caminho = caminhoRoteado(request);
        if (auth == null || !(auth.getPrincipal() instanceof User user) || !caminho.startsWith("/api/") || liberada(caminho)) {
            chain.doFilter(request, response);
            return;
        }

        Assinatura assinatura = assinaturaService.vigente(user.getClinicaId());
        StatusAssinaturaEnum status = assinatura.statusEfetivo(relogio.hoje());
        if (status.bloqueiaAcesso()) {
            recusar(request, response, new ResponseStatusException(HttpStatus.PAYMENT_REQUIRED,
                    mensagem(status, denominacaoService.daClinica(user.getClinicaId()))));
            return;
        }
        String foraDoPlano = planoLimiteService.moduloBloqueado(assinatura, caminho, request.getMethod());
        if (foraDoPlano != null) {
            recusar(request, response, new ForaDoPlanoException(foraDoPlano));
            return;
        }
        chain.doFilter(request, response);
    }

    /**
     * O caminho como o Spring o compara com as rotas: cada trecho já decodificado e sem parâmetros de ponto e vírgula. A URL
     * crua não serve: {@code /api/%65stoque} chega ao controller de estoque, mas não se parece com a rota barrada.
     */
    static String caminhoRoteado(HttpServletRequest request) {
        StringBuilder caminho = new StringBuilder();
        for (PathContainer.Element parte : ServletRequestPathUtils.parse(request).pathWithinApplication().elements()) {
            caminho.append(parte instanceof PathContainer.PathSegment trecho ? trecho.valueToMatch() : parte.value());
        }
        return caminho.toString();
    }

    private void recusar(HttpServletRequest request, HttpServletResponse response, ResponseStatusException erro) {
        resolvedorDeErros.resolveException(request, response, null, erro);
    }

    private static boolean liberada(String caminho) {
        if (LIBERADAS.contains(caminho)) {
            return true;
        }
        for (String prefixo : PREFIXOS_LIBERADOS) {
            if (caminho.equals(prefixo) || caminho.startsWith(prefixo + "/")) {
                return true;
            }
        }
        return false;
    }

    static String mensagem(StatusAssinaturaEnum status, DenominacaoEnum termo) {
        return switch (status) {
            case TRIAL_EXPIRADO -> MSG_TRIAL_EXPIRADO;
            case SUSPENSA -> "O acesso " + termo.da() + " está suspenso por pendência financeira. Regularize a fatura para voltar a usar o sistema.";
            default -> "A assinatura " + termo.desta() + " está cancelada. Assine um plano para reativar o acesso.";
        };
    }
}
