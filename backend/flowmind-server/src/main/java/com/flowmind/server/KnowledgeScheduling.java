package com.flowmind.server;

import org.springframework.context.annotation.*;
import org.springframework.scheduling.concurrent.ThreadPoolTaskScheduler;

@Configuration
@Profile("!test")
class KnowledgeScheduling {
    @Bean
    ThreadPoolTaskScheduler knowledgeScheduler() {
        var scheduler=new ThreadPoolTaskScheduler();
        scheduler.setThreadNamePrefix("knowledge-");
        return scheduler;
    }

    @Bean
    ThreadPoolTaskScheduler migrationScheduler() {
        var scheduler=new ThreadPoolTaskScheduler();
        scheduler.setThreadNamePrefix("migration-");
        return scheduler;
    }

    @Bean
    ThreadPoolTaskScheduler taskScheduler() {
        return new ThreadPoolTaskScheduler();
    }
}
