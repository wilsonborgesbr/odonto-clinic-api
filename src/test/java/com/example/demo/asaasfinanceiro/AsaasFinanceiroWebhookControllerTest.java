package com.example.demo.asaasfinanceiro;

import com.example.demo.controller.AsaasFinanceiroWebhookController;
import com.example.demo.service.RateLimitService;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.mock.web.MockHttpServletRequest;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** Banco fora ao gravar o evento: 500 para o Asaas reenviar (nunca 200, que perderia o pagamento). */
class AsaasFinanceiroWebhookControllerTest {

    @Test
    void falhaDeBanco500_EEmAndamento409() {
        ConexaoAsaasFinanceiroService conexao = mock(ConexaoAsaasFinanceiroService.class);
        WebhookAsaasFinanceiroService webhook = mock(WebhookAsaasFinanceiroService.class);
        when(conexao.webhookDisponivel()).thenReturn(true);
        when(conexao.webhookAutentico("c1", "tok")).thenReturn(true);
        AsaasFinanceiroWebhookController controller = new AsaasFinanceiroWebhookController(conexao, webhook, new RateLimitService());
        String corpo = "{\"id\":\"evt_1\",\"event\":\"PAYMENT_RECEIVED\",\"payment\":{\"id\":\"pay_1\"}}";

        when(webhook.receber(eq("c1"), eq("evt_1"), eq("PAYMENT_RECEIVED"), any()))
                .thenThrow(new DataAccessResourceFailureException("mongo fora"));
        assertEquals(500, controller.receber("c1", "tok", corpo, new MockHttpServletRequest()).getStatusCode().value());

        when(webhook.receber(eq("c1"), eq("evt_1"), eq("PAYMENT_RECEIVED"), any()))
                .thenReturn(WebhookAsaasFinanceiroService.EM_ANDAMENTO);
        assertEquals(409, controller.receber("c1", "tok", corpo, new MockHttpServletRequest()).getStatusCode().value());

        when(webhook.receber(eq("c1"), eq("evt_1"), eq("PAYMENT_RECEIVED"), any())).thenReturn("PROCESSADO");
        assertEquals(200, controller.receber("c1", "tok", corpo, new MockHttpServletRequest()).getStatusCode().value());
    }
}
