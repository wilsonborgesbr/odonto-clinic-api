package com.example.demo.asaasfinanceiro;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;

import java.util.concurrent.Executor;

/**
 * Threads próprias das consultas às contas Asaas das clínicas. Nunca compartilha os executores da assinatura do
 * Bokka: o pico de uma clínica não atrasa os webhooks de cobrança do Bokka. Cheio, recusa na hora.
 */
@Configuration
public class AsaasFinanceiroAsyncConfig {

    public static final String ASAAS_FINANCEIRO_CONSULTA_EXECUTOR = "asaasFinanceiroConsultaExecutor";
    public static final String ASAAS_FINANCEIRO_SALDO_EXECUTOR = "asaasFinanceiroSaldoExecutor";

    @Bean(name = ASAAS_FINANCEIRO_CONSULTA_EXECUTOR)
    public Executor asaasFinanceiroConsultaExecutor() {
        ThreadPoolTaskExecutor executor = new ThreadPoolTaskExecutor();
        executor.setCorePoolSize(4);
        executor.setMaxPoolSize(16);
        executor.setQueueCapacity(16);
        executor.setThreadNamePrefix("asaas-financeiro-consulta-");
        return executor;
    }

    /** Só para o saldo: a tela consulta sempre, e um Asaas lento não pode ocupar as threads das cobranças. */
    @Bean(name = ASAAS_FINANCEIRO_SALDO_EXECUTOR)
    public Executor asaasFinanceiroSaldoExecutor() {
        ThreadPoolTaskExecutor executor = new ThreadPoolTaskExecutor();
        executor.setCorePoolSize(2);
        executor.setMaxPoolSize(4);
        executor.setQueueCapacity(8);
        executor.setThreadNamePrefix("asaas-financeiro-saldo-");
        return executor;
    }
}
