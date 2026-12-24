package com.example.demo.config;

import com.example.demo.enums.RoleEnum;
import com.example.demo.model.User;
import com.example.demo.service.AssinaturaService;
import com.example.demo.service.PlanoLimiteService;
import com.example.demo.service.RelogioAssinatura;
import jakarta.servlet.FilterChain;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.servlet.HandlerExceptionResolver;

import static org.mockito.Mockito.*;

/**
 * Segunda barreira: mesmo que algo autentique a chamada da saúde, o filtro de assinatura não consulta assinatura nem
 * plano nessa rota. O filtro de login já não autentica a saúde, então só um teste direto do filtro enxerga esta isenção.
 */
class AssinaturaFilterSaudeTest {

    @AfterEach
    void limpar() {
        SecurityContextHolder.clearContext();
    }

    @ParameterizedTest
    @ValueSource(strings = {"/api/public/saude", "/api/public/%73aude", "/api/public/saude;x=1"})
    void saudeComUsuarioAutenticado_PassaSemConsultarAssinatura(String url) throws Exception {
        AssinaturaService assinaturas = mock(AssinaturaService.class);
        PlanoLimiteService planos = mock(PlanoLimiteService.class);
        AssinaturaFilter filtro = new AssinaturaFilter(assinaturas, planos, mock(RelogioAssinatura.class),
                mock(HandlerExceptionResolver.class), mock(com.example.demo.service.DenominacaoService.class));
        User user = User.builder().id("u1").clinicaId("c1").email("a@b.com").role(RoleEnum.PROPRIETARIO).ativo(true).build();
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(user, null, user.getAuthorities()));
        FilterChain cadeia = mock(FilterChain.class);
        MockHttpServletRequest request = new MockHttpServletRequest("GET", url);
        MockHttpServletResponse response = new MockHttpServletResponse();

        filtro.doFilter(request, response, cadeia);

        verify(cadeia).doFilter(request, response);
        verifyNoInteractions(assinaturas, planos);
    }
}
