package com.example.config;

import java.time.Duration;
import io.github.bucket4j.distributed.ExpirationAfterWriteStrategy;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import io.github.bucket4j.distributed.proxy.ProxyManager;
import io.github.bucket4j.redis.lettuce.cas.LettuceBasedProxyManager;
import io.lettuce.core.ClientOptions;
import io.lettuce.core.RedisClient;
import io.lettuce.core.SocketOptions;
import io.lettuce.core.TimeoutOptions;

@Configuration
public class RateLimitingConfig {
	
	@Value("${spring.data.redis.host}")
    private String redisHost;

    @Value("${spring.data.redis.port}")
    private int redisPort;

    @Value("${spring.data.redis.password:}")
    private String redisPassword;
    
    @Value("${spring.data.redis.ssl.enabled}")
    private boolean sslEnabled;

    @Value("${spring.data.redis.timeout}")
    private Duration commandTimeout;

    @Value("${spring.data.redis.connect-timeout}")
    private Duration connectTimeout;

    @Bean
    public RedisClient redisClient() {
        String scheme = sslEnabled ? "rediss" : "redis";
        
        String redisUri;
        if (redisPassword != null && !redisPassword.isEmpty()) {
            redisUri = String.format("%s://default:%s@%s:%d", scheme, redisPassword, redisHost, redisPort);
        } else {
            redisUri = String.format("%s://%s:%d", scheme, redisHost, redisPort);
        }
        
        // Bucket4j waits for the answer without a limit of its own, so without these a request would hang
        // for as long as Redis is down.
        RedisClient client = RedisClient.create(redisUri);
        client.setOptions(ClientOptions.builder()
                .socketOptions(SocketOptions.builder().connectTimeout(connectTimeout).build())
                .timeoutOptions(TimeoutOptions.enabled(commandTimeout))
                .build());
        return client;
    }
    
    @Bean
    public ProxyManager<byte[]> proxyManager(RedisClient redisClient) {
        return LettuceBasedProxyManager.builderFor(redisClient)
                .withExpirationStrategy(
                    ExpirationAfterWriteStrategy.basedOnTimeForRefillingBucketUpToMax(Duration.ofSeconds(10)))
                .build();
    }
	
}
