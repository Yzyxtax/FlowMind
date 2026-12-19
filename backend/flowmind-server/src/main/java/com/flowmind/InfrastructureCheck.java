package com.flowmind;

import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.context.annotation.Profile;
import org.springframework.data.redis.connection.RedisConnectionFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

@Component
@Profile("!test")
record InfrastructureCheck(JdbcTemplate jdbc, RedisConnectionFactory redis) implements ApplicationRunner {
    @Override
    public void run(ApplicationArguments args) {
        jdbc.queryForList("SELECT embedding FROM knowledge_chunk LIMIT 0");
        try (var connection = redis.getConnection()) {
            if (!"PONG".equals(connection.ping())) {
                throw new IllegalStateException("Redis health check failed");
            }
        }
    }
}
