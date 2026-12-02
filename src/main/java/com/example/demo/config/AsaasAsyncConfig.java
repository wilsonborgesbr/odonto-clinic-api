package com.example.demo.config;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;

import java.util.concurrent.Executor;

/** Chamadas ao Asaas disparadas por webhook rodam fora da requisição: o Asaas exige resposta rápida. */
@Configuration
public class AsaasAsyncConfig {

    public static final String ASAAS_EXECUTOR = "asaasExecutor";

    @Bean(name = ASAAS_EXECUTOR)
    public Executor asaasExecutor() {
        ThreadPoolTaskExecutor executor = new ThreadPoolTaskExecutor();
        executor.setCorePoolSize(1);
        executor.setMaxPoolSize(2);
        executor.setQueueCapacity(200);
        executor.setThreadNamePrefix("asaas-");
        executor.setWaitForTasksToCompleteOnShutdown(true);
        executor.setAwaitTerminationSeconds(10);
        return executor;
    }
}
