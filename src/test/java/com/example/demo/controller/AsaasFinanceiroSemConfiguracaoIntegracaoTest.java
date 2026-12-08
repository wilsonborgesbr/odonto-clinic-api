package com.example.demo.controller;

import com.example.demo.asaasfinanceiro.AsaasClinicaClient;
import com.example.demo.enums.CicloAssinaturaEnum;
import com.example.demo.enums.PlanoEnum;
import com.example.demo.enums.RoleEnum;
import com.example.demo.enums.SyncStatusAsaasEnum;
import com.example.demo.model.AsaasFinanceiroConexao;
import com.example.demo.model.Clinica;
import com.example.demo.model.User;
import com.example.demo.repository.AsaasFinanceiroConexaoRepository;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIf;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.request;

/**
 * Sem ASAAS_CLIENTES_ENCRYPTION_KEY o servidor sobe (a assinatura do Bokka segue funcionando), mas a integração das
 * clínicas fica desligada: 503 nas 3 rotas e no webhook, nada gravado, nenhuma chamada ao Asaas.
 */
@SpringBootTest(properties = {"spring.mongodb.uri=mongodb://localhost:27017/tmp_teste_asaas_financeiro_sem_chave",
        "asaas-financeiro.encryption-key=",
        "asaas-financeiro.webhook-base-url=https://api.bokka.test",
        "api.security.token.secret=segredo-jwt-de-teste-que-nunca-pode-virar-chave"})
@AutoConfigureMockMvc
@EnabledIf("com.example.demo.controller.AssinaturaTestBase#mongoLocalDisponivel")
class AsaasFinanceiroSemConfiguracaoIntegracaoTest extends AssinaturaTestBase {

    private static final String MSG = "A integração com o Asaas está indisponível no momento. Tente novamente mais tarde.";

    @MockitoBean AsaasClinicaClient asaasClinica;
    @Autowired AsaasFinanceiroConexaoRepository conexaoRepository;

    @Test
    void semChaveDeCriptografia_TudoResponde503ENadaEGravado() throws Exception {
        Clinica c = clinica();
        ativa(c, PlanoEnum.MASTER, CicloAssinaturaEnum.MENSAL, "sub_x", HOJE.plusDays(10));
        User dono = usuario(c, RoleEnum.PROPRIETARIO);

        erro(chamar(HttpMethod.POST, "/api/financeiro/asaas/conectar", dono,
                "{\"apiKey\":\"chave-de-teste-com-tamanho-suficiente\"}"), 503, MSG);
        erro(get("/api/financeiro/asaas/status", dono), 503, MSG);
        erro(chamar(HttpMethod.POST, "/api/financeiro/asaas/desconectar", dono, null), 503, MSG);

        conexaoRepository.save(AsaasFinanceiroConexao.builder().clinicaId(c.getId()).apiKeyEncrypted("v1.x")
                .webhookTokenEncrypted("v1.y").syncStatus(SyncStatusAsaasEnum.ATIVO).build());
        assertEquals(503, mvc.perform(request(HttpMethod.POST, "/api/public/webhooks/asaas-financeiro/" + c.getId())
                .contentType(MediaType.APPLICATION_JSON).header("asaas-access-token", "qualquer").content("{}"))
                .andReturn().getResponse().getStatus());

        assertEquals(1, conexaoRepository.count(), "só o registro que o próprio teste gravou");
        verifyNoInteractions(asaasClinica, asaas);
    }

    @Test
    void assinaturaDoBokkaContinuaFuncionando() throws Exception {
        Clinica c = clinica();
        ativa(c, PlanoEnum.PRO, CicloAssinaturaEnum.MENSAL, "sub_y", HOJE.plusDays(10));
        assertEquals(200, get("/api/assinatura", usuario(c, RoleEnum.PROPRIETARIO)).getStatus());
    }
}
