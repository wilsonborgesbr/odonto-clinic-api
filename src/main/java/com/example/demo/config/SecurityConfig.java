package com.example.demo.config;

import com.example.demo.controller.SaudeController;
import com.example.demo.enums.PermissaoEnum;
import com.example.demo.service.AssinaturaService;
import com.example.demo.service.PlanoLimiteService;
import com.example.demo.service.RelogioAssinatura;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.Environment;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.security.authorization.AuthenticatedAuthorizationManager;
import org.springframework.security.authorization.AuthorizationDecision;
import org.springframework.security.authorization.AuthorizationManager;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.security.core.userdetails.UsernameNotFoundException;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.access.intercept.RequestAuthorizationContext;
import org.springframework.security.web.authentication.UsernamePasswordAuthenticationFilter;
import org.springframework.web.cors.CorsConfiguration;
import org.springframework.web.cors.CorsConfigurationSource;
import org.springframework.web.cors.UrlBasedCorsConfigurationSource;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.servlet.HandlerExceptionResolver;

import java.util.List;

@Configuration
@EnableWebSecurity
public class SecurityConfig {

    private static final String AGENDAMENTOS = PermissaoEnum.AGENDAMENTOS.name();
    private static final String PACIENTES = PermissaoEnum.PACIENTES.name();
    private static final String ANAMNESE = PermissaoEnum.ANAMNESE.name();
    private static final String DOCUMENTOS = PermissaoEnum.DOCUMENTOS.name();
    private static final String ODONTOGRAMA = PermissaoEnum.ODONTOGRAMA.name();
    private static final String ESTOQUE = PermissaoEnum.ESTOQUE.name();
    private static final String PROCEDIMENTOS = PermissaoEnum.PROCEDIMENTOS.name();
    private static final String DENTISTAS = PermissaoEnum.DENTISTAS.name();
    private static final String FUNCIONARIOS = PermissaoEnum.FUNCIONARIOS.name();
    private static final String CONVENIOS = PermissaoEnum.CONVENIOS.name();
    private static final String AUDITORIA_FINANCEIRA = PermissaoEnum.AUDITORIA_FINANCEIRA.name();
    private static final String EMITIR_NOTA_FISCAL = PermissaoEnum.EMITIR_NOTA_FISCAL.name();
    private static final String TABELA_PRECOS = PermissaoEnum.TABELA_PRECOS.name();

    @Autowired
    private SecurityFilter securityFilter;

    @Autowired
    private AssinaturaService assinaturaService;

    @Autowired
    private PlanoLimiteService planoLimiteService;

    @Autowired
    private RelogioAssinatura relogioAssinatura;

    @Autowired
    private com.example.demo.service.DenominacaoService denominacaoService;

    private static final String PERFIL_LOCAL = "local";

    @Autowired
    private Environment ambiente;

    @Value("${app.cors.allowed-origins}")
    private List<String> origensPermitidas;

    /** Swagger aberto só no perfil local; fora dele, mesmo ligado por engano, exige login. */
    private AuthorizationManager<RequestAuthorizationContext> acessoAoSwagger() {
        return ambiente.matchesProfiles(PERFIL_LOCAL) ? (autenticacao, contexto) -> new AuthorizationDecision(true)
                : AuthenticatedAuthorizationManager.authenticated();
    }

    @Bean
    public SecurityFilterChain securityFilterChain(HttpSecurity httpSecurity,
            @Qualifier("handlerExceptionResolver") HandlerExceptionResolver resolvedorDeErros) throws Exception {
        return httpSecurity
                // Habilita CORS usando o bean corsConfigurationSource() abaixo
                .cors(cors -> cors.configurationSource(corsConfigurationSource()))
                // Desabilitamos o CSRF pois usaremos tokens e a API será stateless
                .csrf(csrf -> csrf.disable())
                // Configuramos a API para não guardar sessão (stateless), pois usaremos o JWT
                .sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                // Configuramos quais rotas são públicas e quais são privadas
                .authorizeHttpRequests(authorize -> authorize
                        .requestMatchers(HttpMethod.POST, "/auth/login").permitAll()
                        .requestMatchers(HttpMethod.POST, "/auth/login/selecionar-clinica").permitAll()
                        .requestMatchers(HttpMethod.POST, "/auth/register-clinica").permitAll()
                        .requestMatchers(HttpMethod.GET, "/auth/clinica-disponivel").permitAll()
                        .requestMatchers(HttpMethod.POST, "/auth/recuperar-senha").permitAll()
                        .requestMatchers(HttpMethod.POST, "/auth/validar-token").permitAll()
                        .requestMatchers(HttpMethod.POST, "/auth/validar-codigo-recuperacao").permitAll()
                        .requestMatchers(HttpMethod.POST, "/auth/redefinir-senha").permitAll()
                        .requestMatchers(HttpMethod.POST, "/auth/ativar-conta").permitAll()
                        .requestMatchers(HttpMethod.POST, "/auth/confirmar-email").permitAll()
                        .requestMatchers(HttpMethod.POST, "/auth/manter-conta").permitAll()
                        // Logotipo da tela de escolha: autorizado no controller (token de acesso ou ticket do login)
                        .requestMatchers(HttpMethod.GET, "/auth/clinicas/*/logotipo").permitAll()
                        // Retorno do OAuth do Google (navegador, sem JWT; autenticado pelo state assinado)
                        .requestMatchers(HttpMethod.GET, "/api/google-calendar/callback").permitAll()
                        // Notificações do Google Calendar (autenticadas pelos cabeçalhos X-Goog-*)
                        .requestMatchers(HttpMethod.POST, "/api/public/webhooks/google-calendar").permitAll()
                        // Eventos de cobrança do Asaas (autenticados pelo cabeçalho asaas-access-token)
                        .requestMatchers(HttpMethod.POST, "/api/public/webhooks/asaas").permitAll()
                        // Eventos da conta Asaas de cada clínica (autenticados pelo token próprio da clínica)
                        .requestMatchers(HttpMethod.POST, "/api/public/webhooks/asaas-financeiro/*").permitAll()
                        .requestMatchers("/error").permitAll()
                        // Saúde para o monitoramento: só UP ou DOWN, sem detalhe interno
                        .requestMatchers(HttpMethod.GET, SaudeController.CAMINHO).permitAll()
                        .requestMatchers("/swagger-ui/**", "/v3/api-docs/**").access(acessoAoSwagger())
                        .requestMatchers("/api/agendamentos/**").hasAuthority(AGENDAMENTOS)
                        // Nome e ficha do paciente também são lidos pela agenda, pelo odontograma e pelo financeiro
                        .requestMatchers(HttpMethod.GET, "/api/pacientes", "/api/pacientes/resumo")
                                .hasAnyAuthority(PACIENTES, AGENDAMENTOS, AUDITORIA_FINANCEIRA)
                        .requestMatchers(HttpMethod.GET, "/api/pacientes/*").hasAnyAuthority(PACIENTES, AGENDAMENTOS, ODONTOGRAMA)
                        .requestMatchers(HttpMethod.GET, "/api/pacientes/*/foto").hasAnyAuthority(PACIENTES, AGENDAMENTOS, ODONTOGRAMA)
                        .requestMatchers("/api/pacientes/**").hasAuthority(PACIENTES)
                        .requestMatchers("/api/anamneses/**").hasAuthority(ANAMNESE)
                        .requestMatchers("/api/documentos/**").hasAuthority(DOCUMENTOS)
                        // Cadastrar item no estoque lança a despesa da compra
                        .requestMatchers(HttpMethod.POST, "/api/contas-pagar").hasAnyAuthority(AUDITORIA_FINANCEIRA, ESTOQUE)
                        .requestMatchers("/api/contas-pagar/**", "/api/contas-receber/**").hasAuthority(AUDITORIA_FINANCEIRA)
                        .requestMatchers("/api/financeiro/asaas/cobrancas", "/api/financeiro/asaas/cobrancas/**").hasAuthority(AUDITORIA_FINANCEIRA)
                        .requestMatchers("/api/financeiro/asaas/notas", "/api/financeiro/asaas/notas/**").hasAuthority(EMITIR_NOTA_FISCAL)
                        // Polling da tela financeira (o saldo do Asaas é checado no serviço: só proprietário e sócio)
                        .requestMatchers(HttpMethod.GET, "/api/financeiro/versao").hasAuthority(AUDITORIA_FINANCEIRA)
                        // O financeiro mostra o valor investido em estoque
                        .requestMatchers(HttpMethod.GET, "/api/estoque/**").hasAnyAuthority(ESTOQUE, AUDITORIA_FINANCEIRA)
                        .requestMatchers("/api/estoque/**").hasAuthority(ESTOQUE)
                        // Gera contas a receber de um procedimento: é ação do financeiro, não do cadastro clínico
                        .requestMatchers(HttpMethod.POST, "/api/procedimentos/*/contas-receber").hasAuthority(AUDITORIA_FINANCEIRA)
                        // Altera os dois: o procedimento e o odontograma
                        .requestMatchers(HttpMethod.POST, "/api/procedimentos/*/vincular-odontograma")
                                .hasAllAuthorities(PROCEDIMENTOS, ODONTOGRAMA)
                        // Orçamento revela tratamento: a recepção só vê se o proprietário liberar a permissão
                        // Desfazer uma aprovação apaga contas: exige também a auditoria financeira
                        .requestMatchers(HttpMethod.POST, "/api/orcamentos/*/desfazer-aprovacao")
                                .hasAllAuthorities(PROCEDIMENTOS, AUDITORIA_FINANCEIRA)
                        .requestMatchers("/api/orcamentos/**").hasAuthority(PROCEDIMENTOS)
                        // Logotipo: todo logado da clínica lê (PDF); alterar exige proprietário ou sócio (no serviço)
                        .requestMatchers("/api/clinica/logo").authenticated()
                        // Dados da clínica: todo logado lê; alterar exige proprietário ou sócio (no serviço)
                        .requestMatchers("/api/clinica/dados").authenticated()
                        // Tabelas de preços: lidas por quem lança procedimentos; alterar, copiar e reajustar exigem TABELA_PRECOS
                        .requestMatchers(HttpMethod.GET, "/api/clinica/tabela-valores-particular").hasAnyAuthority(PROCEDIMENTOS, ODONTOGRAMA, TABELA_PRECOS)
                        .requestMatchers(HttpMethod.PUT, "/api/clinica/tabela-valores-particular").hasAuthority(TABELA_PRECOS)
                        .requestMatchers(HttpMethod.POST, "/api/clinica/tabela-valores-particular/reajuste").hasAuthority(TABELA_PRECOS)
                        .requestMatchers(HttpMethod.GET, "/api/clinica/tabela-valores-particular/historico", "/api/clinica/tabela-valores-particular/historico/*")
                        .hasAnyAuthority(PROCEDIMENTOS, ODONTOGRAMA, TABELA_PRECOS)
                        .requestMatchers(HttpMethod.PUT, "/api/convenios/*/tabela-valores").hasAuthority(TABELA_PRECOS)
                        .requestMatchers(HttpMethod.POST, "/api/convenios/*/tabela-valores/copiar", "/api/convenios/*/tabela-valores/reajuste")
                        .hasAuthority(TABELA_PRECOS)
                        .requestMatchers(HttpMethod.GET, "/api/convenios/*/tabela-valores/historico", "/api/convenios/*/tabela-valores/historico/*")
                        .hasAnyAuthority(CONVENIOS, TABELA_PRECOS)
                        // A tela do odontograma lista os procedimentos, e a de procedimentos lê o odontograma
                        .requestMatchers(HttpMethod.GET, "/api/procedimentos/**", "/api/odontogramas/**")
                                .hasAnyAuthority(PROCEDIMENTOS, ODONTOGRAMA)
                        .requestMatchers("/api/procedimentos/**").hasAuthority(PROCEDIMENTOS)
                        .requestMatchers("/api/odontogramas/**").hasAuthority(ODONTOGRAMA)
                        // A agenda escolhe o dentista pela lista
                        .requestMatchers(HttpMethod.GET, "/api/dentistas").hasAnyAuthority(DENTISTAS, AGENDAMENTOS)
                        .requestMatchers(HttpMethod.GET, "/api/dentistas/*/foto").hasAnyAuthority(DENTISTAS, AGENDAMENTOS)
                        .requestMatchers("/api/dentistas/**").hasAuthority(DENTISTAS)
                        .requestMatchers("/api/funcionarios/**").hasAuthority(FUNCIONARIOS)
                        // O cadastro do paciente escolhe o convênio; a ficha (também aberta pela agenda) mostra o nome
                        .requestMatchers(HttpMethod.GET, "/api/convenios").hasAnyAuthority(CONVENIOS, PACIENTES, TABELA_PRECOS)
                        .requestMatchers(HttpMethod.GET, "/api/convenios/*").hasAnyAuthority(CONVENIOS, PACIENTES, AGENDAMENTOS, TABELA_PRECOS)
                        .requestMatchers("/api/convenios/**").hasAuthority(CONVENIOS)
                        // Relatórios: produtividade é da agenda; os demais são financeiros (rota nova nasce financeira)
                        .requestMatchers("/api/relatorios/produtividade/**").hasAuthority(AGENDAMENTOS)
                        .requestMatchers(HttpMethod.GET, "/api/relatorios/procedimentos").hasAuthority(PROCEDIMENTOS)
                        .requestMatchers(HttpMethod.GET, "/api/relatorios/retencao").hasAllAuthorities(PACIENTES, AGENDAMENTOS)
                        .requestMatchers(HttpMethod.GET, "/api/relatorios/origem-pacientes").hasAuthority(PACIENTES)
                        .requestMatchers(HttpMethod.GET, "/api/relatorios/estoque").hasAuthority(ESTOQUE)
                        .requestMatchers("/api/relatorios/**").hasAuthority(AUDITORIA_FINANCEIRA)
                        .anyRequest().authenticated() // Qualquer outra requisição precisa de um token válido
                )
                // Logado sem permissão: 403 no formato padrão da API, com "mensagem" (a sessão continua válida)
                .exceptionHandling(erros -> erros.accessDeniedHandler((request, response, e) ->
                        resolvedorDeErros.resolveException(request, response, null,
                                new ResponseStatusException(HttpStatus.FORBIDDEN, "Sem permissão para acessar este recurso.")))
                        // Sessão encerrada pela troca de senha: 401 com mensagem; sem login, segue o 403 padrão de antes
                        .authenticationEntryPoint((request, response, e) -> {
                            if (Boolean.TRUE.equals(request.getAttribute(SecurityFilter.SESSAO_ENCERRADA))) {
                                resolvedorDeErros.resolveException(request, response, null,
                                        new ResponseStatusException(HttpStatus.UNAUTHORIZED, SecurityFilter.MSG_SESSAO_ENCERRADA));
                            } else {
                                new org.springframework.security.web.authentication.Http403ForbiddenEntryPoint().commence(request, response, e);
                            }
                        }))
                // Adicionamos nosso filtro antes do filtro padrão do Spring Security
                .addFilterBefore(securityFilter, UsernamePasswordAuthenticationFilter.class)
                // Depois de autenticar: clínica com assinatura bloqueada recebe 402 (não é um @Component, para não rodar duas vezes)
                .addFilterAfter(new AssinaturaFilter(assinaturaService, planoLimiteService, relogioAssinatura, resolvedorDeErros, denominacaoService),
                        UsernamePasswordAuthenticationFilter.class)
                .build();
    }

    /**
     * Autenticação real acontece no {@code AuthController} via BCrypt manual —
     * o Spring Security só valida o JWT via {@link SecurityFilter}. Este
     * UserDetailsService vazio evita que o Spring Boot logue uma senha padrão
     * e crie um user "user" default no startup.
     */
    @Bean
    public UserDetailsService userDetailsService() {
        return (String username) -> {
            throw new UsernameNotFoundException("Autenticação por username não é usada — use POST /auth/login");
        };
    }

    @Bean
    public PasswordEncoder passwordEncoder() {
        return new BCryptPasswordEncoder();
    }

    // Libera o frontend (Vite dev) a chamar a API — inclui preflight OPTIONS
    @Bean
    public CorsConfigurationSource corsConfigurationSource() {
        CorsConfiguration config = new CorsConfiguration();
        config.setAllowedOrigins(origensPermitidas);
        config.setAllowedMethods(List.of("GET", "POST", "PUT", "PATCH", "DELETE", "OPTIONS"));
        config.setAllowedHeaders(List.of("*"));
        config.setExposedHeaders(List.of("Authorization"));
        config.setAllowCredentials(true);

        UrlBasedCorsConfigurationSource source = new UrlBasedCorsConfigurationSource();
        source.registerCorsConfiguration("/**", config);
        return source;
    }
}
