package com.example.config;

import java.time.Duration;


import com.fasterxml.jackson.annotation.JsonTypeInfo;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.cache.autoconfigure.RedisCacheManagerBuilderCustomizer;
import org.springframework.cache.Cache;
import org.springframework.cache.annotation.CachingConfigurer;
import org.springframework.cache.interceptor.CacheErrorHandler;
import org.springframework.cache.interceptor.SimpleCacheErrorHandler;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.data.redis.cache.RedisCacheConfiguration;
import org.springframework.data.redis.cache.RedisCacheWriter;
import org.springframework.data.redis.connection.RedisConnectionFactory;
import org.springframework.data.redis.serializer.GenericJacksonJsonRedisSerializer;
import org.springframework.data.redis.serializer.RedisSerializationContext;
import tools.jackson.databind.DefaultTyping;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.jsontype.BasicPolymorphicTypeValidator;
import tools.jackson.databind.jsontype.PolymorphicTypeValidator;

@Configuration
public class RedisConfig implements CachingConfigurer {

	private static final Logger log = LoggerFactory.getLogger(RedisConfig.class);
	
	
	@Bean
	public RedisCacheConfiguration cacheConfiguration() {

	    // A cached value names its own class, so only the classes that are really cached may be created
	    PolymorphicTypeValidator cachedTypes = BasicPolymorphicTypeValidator.builder()
	            .allowIfSubType("com.example.")
	            .allowIfSubType(Number.class)
	            .build();

	    JsonMapper redisMapper = JsonMapper.builderWithJackson2Defaults()
	            .activateDefaultTyping(cachedTypes, DefaultTyping.NON_FINAL, JsonTypeInfo.As.PROPERTY)
	            .build();

	    return RedisCacheConfiguration.defaultCacheConfig()
	            .disableCachingNullValues()
	            .serializeValuesWith(RedisSerializationContext.SerializationPair.fromSerializer(new GenericJacksonJsonRedisSerializer(redisMapper)))
	            .entryTtl(Duration.ofHours(1));
	}

	// Lettuce writes in the background by default. A total still on its way could then land after the eviction
	// of a newer edit, and stay wrong until it expires.
	@Bean
	public RedisCacheManagerBuilderCustomizer immediateCacheWrites(RedisConnectionFactory connectionFactory) {
		return builder -> builder.cacheWriter(
				RedisCacheWriter.create(connectionFactory, writer -> writer.immediateWrites()));
	}

	// Entries written before this config loaded are JDK-serialized with no TTL, and Jackson cannot
	// read them. Treating a failed read as a miss replaces them with a readable entry that expires.
	@Override
	public CacheErrorHandler errorHandler() {
		return new SimpleCacheErrorHandler() {
			@Override
			public void handleCacheGetError(RuntimeException exception, Cache cache, Object key) {
				log.warn("Unreadable entry in cache {}; reloading it", cache.getName(), exception);
			}
		};
	}
}
