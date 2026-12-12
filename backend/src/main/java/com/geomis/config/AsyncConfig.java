package com.geomis.config;

import com.geomis.usuarios.Atual;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;

import java.util.concurrent.Executor;

@Configuration
public class AsyncConfig {

    /** Mensagens de conversas monitoradas: podem rodar em paralelo. */
    @Bean(name = "webhookExecutor")
    Executor webhookExecutor() {
        ThreadPoolTaskExecutor ex = new ThreadPoolTaskExecutor();
        ex.setCorePoolSize(2);
        ex.setMaxPoolSize(4);
        ex.setQueueCapacity(500);
        ex.setThreadNamePrefix("webhook-");
        ex.setTaskDecorator(Atual::propagar); // a tarefa roda como quem a criou (REGRAS.md 19)
        ex.initialize();
        return ex;
    }

    /** Envio de e-mail (código de login). */
    @Bean(name = "mailExecutor")
    Executor mailExecutor() {
        ThreadPoolTaskExecutor ex = new ThreadPoolTaskExecutor();
        ex.setCorePoolSize(1);
        ex.setMaxPoolSize(2);
        ex.setQueueCapacity(50);
        ex.setThreadNamePrefix("mail-");
        ex.setTaskDecorator(Atual::propagar); // a tarefa roda como quem a criou (REGRAS.md 19)
        ex.initialize();
        return ex;
    }

    /** Conversa com o agente: uma thread só, para manter a ordem das mensagens. */
    @Bean(name = "agentExecutor")
    Executor agentExecutor() {
        ThreadPoolTaskExecutor ex = new ThreadPoolTaskExecutor();
        ex.setCorePoolSize(1);
        ex.setMaxPoolSize(1);
        ex.setQueueCapacity(100);
        ex.setThreadNamePrefix("agent-");
        ex.setTaskDecorator(Atual::propagar); // a tarefa roda como quem a criou (REGRAS.md 19)
        ex.initialize();
        return ex;
    }
}
