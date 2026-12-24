package io.orchestrix.worker.config;

import org.redisson.Redisson;
import org.redisson.api.RedissonClient;
import org.redisson.config.Config;
import org.redisson.config.SingleServerConfig;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.actuate.health.Health;
import org.springframework.boot.actuate.health.HealthIndicator;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
public class RedisConfig {

    @Bean(destroyMethod = "shutdown")
    public RedissonClient redissonClient(@Value("${orchestrix.redis.address}") String address,
                                         @Value("${orchestrix.redis.password:}") String password,
                                         WorkerProperties properties) {
        Config config = new Config();
        config.setLockWatchdogTimeout(properties.lockTimeout().toMillis());
        SingleServerConfig server = config.useSingleServer().setAddress(address);
        if (!password.isBlank()) {
            server.setPassword(password);
        }
        return Redisson.create(config);
    }

    @Bean
    public HealthIndicator redisHealthIndicator(RedissonClient redisson) {
        return () -> {
            try {
                redisson.getBucket("orchestrix:health").isExists();
                return Health.up().build();
            } catch (RuntimeException e) {
                return Health.down(e).build();
            }
        };
    }
}
