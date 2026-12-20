package com.example.demo.controller;

import com.example.demo.enums.CicloAssinaturaEnum;
import com.example.demo.enums.PermissaoEnum;
import com.example.demo.enums.PlanoEnum;
import com.example.demo.enums.RoleEnum;
import com.example.demo.enums.StatusAssinaturaEnum;
import com.example.demo.model.Clinica;
import com.example.demo.model.User;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIf;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.security.crypto.password.PasswordEncoder;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.EnumSet;

import static org.junit.jupiter.api.Assertions.*;

/**
 * A trava de plano e o bloqueio por assinatura não são contornados escrevendo a mesma rota de outro jeito. No servidor de
 * verdade (Tomcat e firewall do Spring Security), que é quem decide o que chega ao controller.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "spring.mongodb.uri=mongodb://localhost:27017/tmp_teste_url_codificada",
        "asaas.webhook-token=" + AssinaturaTestBase.TOKEN_WEBHOOK})
@AutoConfigureMockMvc
@EnabledIf("com.example.demo.controller.AssinaturaTestBase#mongoLocalDisponivel")
class UrlCodificadaIntegracaoTest extends AssinaturaTestBase {

    private static final HttpClient HTTP = HttpClient.newHttpClient();

    @Value("${local.server.port}") int porta;
    @Autowired PasswordEncoder senhas;

    private Clinica start;
    private Clinica vencida;
    private User donoStart;
    private User donoVencida;

    @BeforeEach
    void clinicas() {
        start = clinica();
        ativa(start, PlanoEnum.START, CicloAssinaturaEnum.MENSAL, "sub_" + start.getId(), HOJE.plusDays(10));
        donoStart = usuario(start, RoleEnum.PROPRIETARIO);
        vencida = clinica();
        assinatura(vencida, b -> b.status(StatusAssinaturaEnum.TRIAL).trialFim(HOJE.minusDays(1)));
        donoVencida = usuario(vencida, RoleEnum.PROPRIETARIO);
    }

    private HttpResponse<String> abrir(String caminho, User ator) throws Exception {
        Clinica c = clinicaRepository.findById(ator.getClinicaId()).orElseThrow();
        return HTTP.send(HttpRequest.newBuilder(URI.create("http://localhost:" + porta + caminho))
                .header("Authorization", "Bearer " + tokenService.generateToken(ator, c.getCodigo(), c.getNome())).build(),
                HttpResponse.BodyHandlers.ofString());
    }

    @ParameterizedTest
    @ValueSource(strings = {"/api/estoque", "/api/%65stoque", "/%61pi/estoque", "/api/%65%73%74%6F%71%75%65",
            "/api/estoqu%65/abaixo-minimo", "/api/google-calendar/%61uth-url", "/api/financeiro/asaas/%6Eotas",
            "/api/relatorios/%64re"})
    void start_ForaDoPlano_MesmoComLetraCodificada(String url) throws Exception {
        HttpResponse<String> r = abrir(url, donoStart);
        assertEquals(403, r.statusCode(), r.body());
        assertEquals("FORA_DO_PLANO", JSON.readTree(r.body()).get("codigo").asString(), r.body());
    }

    @ParameterizedTest
    @ValueSource(strings = {"/api/pacientes", "/%61pi/pacientes", "/api/%70acientes", "/api/%65stoque"})
    void testeVencido_402_MesmoComLetraCodificada(String url) throws Exception {
        HttpResponse<String> r = abrir(url, donoVencida);
        assertEquals(402, r.statusCode(), r.body());
    }

    /** Dupla codificação, ponto e vírgula, barra dupla, barra no final e volta de pasta: nunca entregam o recurso. */
    @ParameterizedTest
    @ValueSource(strings = {"/api/%2565stoque", "/api/estoque;x=1", "/api;x=1/estoque", "/api/estoque%3Bx=1", "//api/estoque",
            "/api//estoque", "/api/estoque/", "/api/%65stoque/", "/api%2Festoque", "/api/%2e/estoque", "/api/assinatura/../estoque",
            "/api/assinatura/%2e%2e/estoque", "/api/assinatura/..;/estoque"})
    void outrasEscritasDaMesmaRota_NuncaAbrem(String url) throws Exception {
        for (User ator : new User[]{donoStart, donoVencida}) {
            int status = abrir(url, ator).statusCode();
            assertTrue(status >= 400 && status < 500, url + " respondeu " + status);
        }
    }

    @Test
    void rotasNormaisELiberadas_ContinuamAbrindo() throws Exception {
        for (String url : new String[]{"/api/pacientes", "/api/p%61cientes", "/api/contas-receber", "/api/assinatura",
                "/api/google-calendar/status", "/api/google-calendar/%73tatus"}) {
            assertEquals(200, abrir(url, donoStart).statusCode(), url);
        }
        // Com a assinatura bloqueada, sessão e assinatura seguem abertas para o dono pagar
        for (String url : new String[]{"/api/assinatura", "/api/%61ssinatura", "/api/assinatura/planos", "/api/assinatura/faturas",
                "/api/usuarios/me", "/api/usuarios/%6De"}) {
            assertEquals(200, abrir(url, donoVencida).statusCode(), url);
        }
        assertEquals(402, abrir("/api/usuarios", donoVencida).statusCode());

        donoVencida.setPassword(senhas.encode("Senha@123"));
        userRepository.save(donoVencida);
        HttpResponse<String> login = HTTP.send(HttpRequest.newBuilder(URI.create("http://localhost:" + porta + "/auth/login"))
                .header("Content-Type", "application/json").POST(HttpRequest.BodyPublishers.ofString(
                        "{\"email\":\"" + donoVencida.getEmail() + "\",\"password\":\"Senha@123\"}")).build(),
                HttpResponse.BodyHandlers.ofString());
        assertEquals(200, login.statusCode(), login.body());
    }

    /** O SecurityConfig já compara pelo caminho do Spring: a permissão de módulo não cai com a letra codificada. */
    @Test
    void permissaoDeModulo_ValeNaUrlCodificada() throws Exception {
        Clinica pro = clinica();
        ativa(pro, PlanoEnum.PRO, CicloAssinaturaEnum.MENSAL, "sub_" + pro.getId(), HOJE.plusDays(10));
        User semEstoque = usuario(pro, RoleEnum.RECEPCIONISTA);
        semEstoque.setPermissoes(EnumSet.of(PermissaoEnum.DASHBOARD));
        userRepository.save(semEstoque);
        for (String url : new String[]{"/api/estoque", "/api/%65stoque", "/%61pi/pacientes"}) {
            HttpResponse<String> r = abrir(url, semEstoque);
            assertEquals(403, r.statusCode(), url);
            assertEquals("Sem permissão para acessar este recurso.", JSON.readTree(r.body()).get("mensagem").asString(), url);
        }
        assertEquals(200, abrir("/api/%65stoque", usuario(pro, RoleEnum.PROPRIETARIO)).statusCode());
    }
}
