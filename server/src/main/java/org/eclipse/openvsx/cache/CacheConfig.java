/******************************************************************************
 * Copyright (c) 2025 Precies. Software OU and others
 *
 * See the NOTICE file(s) distributed with this work for additional
 * information regarding copyright ownership.
 *
 * This program and the accompanying materials are made available under the
 * terms of the Eclipse Public License 2.0 which is available at
 * https://www.eclipse.org/legal/epl-2.0.
 *
 * SPDX-License-Identifier: EPL-2.0
 *****************************************************************************/
package org.eclipse.openvsx.cache;

import java.net.URI;
import java.time.Duration;
import java.util.List;
import java.util.OptionalLong;
import java.util.Properties;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import com.github.benmanes.caffeine.cache.Scheduler;
import com.github.benmanes.caffeine.jcache.CacheManagerImpl;
import com.github.benmanes.caffeine.jcache.configuration.CaffeineConfiguration;
import com.github.benmanes.caffeine.jcache.spi.CaffeineCachingProvider;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnExpression;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.data.redis.autoconfigure.DataRedisProperties;
import org.springframework.cache.CacheManager;
import org.springframework.cache.annotation.EnableCaching;
import org.springframework.cache.caffeine.CaffeineCacheManager;
import org.springframework.cache.jcache.JCacheCacheManager;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Primary;
import org.springframework.data.redis.cache.BatchStrategies;
import org.springframework.data.redis.cache.RedisCacheConfiguration;
import org.springframework.data.redis.cache.RedisCacheManager;
import org.springframework.data.redis.cache.RedisCacheWriter;
import org.springframework.data.redis.connection.RedisConnectionFactory;
import org.springframework.data.redis.serializer.*;
import redis.clients.jedis.*;
import tools.jackson.databind.json.JsonMapper;

import org.eclipse.openvsx.adapter.ExtensionQueryResult;
import org.eclipse.openvsx.cache.jedis.JedisUtil;
import org.eclipse.openvsx.entities.ExtensionVersion;
import org.eclipse.openvsx.json.ExtensionJson;
import org.eclipse.openvsx.json.NamespaceDetailsJson;
import org.eclipse.openvsx.search.SearchResult;

import static org.eclipse.openvsx.cache.CacheService.*;

@Configuration
@EnableCaching(proxyTargetClass = true)
public class CacheConfig {

    /**
     * Keys per SCAN round trip when clearing by pattern. A larger batch means fewer round trips and a
     * longer pause inside Redis for each one; this is the order of magnitude the Redis documentation
     * suggests, and these caches hold thousands of keys rather than millions.
     */
    private static final int SCAN_BATCH_SIZE = 256;

    protected final Logger logger = LoggerFactory.getLogger(CacheConfig.class);

    /**
     * Whether the caches count hits, misses and evictions for the admin dashboard. Off by default:
     * every implementation here counts on the lookup path, so this is paid on every cache read for
     * numbers nothing consults unless somebody is looking at the dashboard.
     */
    @Value("${ovsx.caching.statistics.enabled:false}")
    boolean statisticsEnabled;

    @Bean
    public Cache<Object, Object> extensionCache(
            @Value("${ovsx.caching.files-extension.tti:PT1H}") Duration timeToIdle,
            @Value("${ovsx.caching.files-extension.max-size:20}") long maxSize
    ) {
        return recordStatsIfEnabled(
                Caffeine.newBuilder()
                        .removalListener(new ExpiredFileListener())
                        .expireAfterAccess(timeToIdle)
                        .maximumSize(maxSize)
                        .scheduler(Scheduler.systemScheduler()))
                .build();
    }

    @Bean
    public Cache<Object, Object> webResourceCache(
            @Value("${ovsx.caching.files-webresource.tti:PT1H}") Duration timeToIdle,
            @Value("${ovsx.caching.files-webresource.max-size:150}") long maxEntries,
            // 2 GiB total; each entry's weight is its file size in bytes rather than a flat 1, so
            // this bounds the cache's disk footprint instead of just the number of cached files.
            @Value("${ovsx.caching.files-webresource.max-total-size:2147483648}") long maxTotalSize
    ) {
        // Charge every entry at least this much of the weight budget, so at most maxEntries entries
        // can ever fit regardless of how small they are -- the same cache then respects both limits:
        // total bytes stay within maxTotalSize (a file's real size still counts when it's the larger
        // of the two), and the entry count stays within maxEntries (its floor share of the budget).
        var floorWeight = maxEntries > 0 ? Math.ceilDiv(maxTotalSize, maxEntries) : 0;
        return recordStatsIfEnabled(
                Caffeine.newBuilder()
                        .removalListener(new ExpiredFileListener())
                        .expireAfterAccess(timeToIdle)
                        .maximumWeight(maxTotalSize)
                        .weigher(new FileSizeWeigher(floorWeight))
                        .scheduler(Scheduler.systemScheduler()))
                .build();
    }

    @Bean
    public Cache<Object, Object> browseCache(
            @Value("${ovsx.caching.files-browse.tti:PT1H}") Duration timeToIdle,
            @Value("${ovsx.caching.files-browse.max-size:50}") long maxSize
    ) {
        return recordStatsIfEnabled(
                Caffeine.newBuilder()
                        .expireAfterAccess(timeToIdle)
                        .maximumSize(maxSize)
                        .scheduler(Scheduler.systemScheduler()))
                .build();
    }

    @Bean
    public @Qualifier("fileCacheManager") CacheManager fileCacheManager(
            Cache<Object, Object> extensionCache,
            Cache<Object, Object> webResourceCache,
            Cache<Object, Object> browseCache
    ) {
        logger.info("Configure file cache manager");
        CaffeineCacheManager caffeineCacheManager = new CaffeineCacheManager();
        caffeineCacheManager.registerCustomCache(CACHE_EXTENSION_FILES, extensionCache);
        caffeineCacheManager.registerCustomCache(CACHE_WEB_RESOURCE_FILES, webResourceCache);
        caffeineCacheManager.registerCustomCache(CACHE_BROWSE_EXTENSION_FILES, browseCache);
        return caffeineCacheManager;
    }

    @Bean
    public Cache<Object, Object> settingCache(
            @Value("${ovsx.caching.setting.ttl:PT1M}") Duration timeToIdle
    ) {
        return recordStatsIfEnabled(
                Caffeine.newBuilder()
                        .expireAfterWrite(timeToIdle)
                        .scheduler(Scheduler.systemScheduler()))
                .build();
    }

    @Bean
    public @Qualifier("localCacheManager") CacheManager localCacheManager(
            Cache<Object, Object> settingCache
    ) {
        logger.info("Configure local cache manager");
        CaffeineCacheManager caffeineCacheManager = new CaffeineCacheManager();
        caffeineCacheManager.registerCustomCache(CACHE_SETTING, settingCache);

        return caffeineCacheManager;
    }

    @Bean
    @ConditionalOnExpression("${bucket4j.enabled:false} && '${bucket4j.cache-to-use:}' == 'redis-jedis'")
    public RedisClient redisClient(DataRedisProperties properties) {
        logger.info("Configure 'redis-jedis' bucket4j rate-limiting cache");
        var builder = RedisClient.builder();

        builder.hostAndPort(properties.getHost(), properties.getPort());
        builder.clientConfig(JedisUtil.getClientConfig(properties));

        return builder.build();
    }

    @Bean
    @ConditionalOnExpression("${bucket4j.enabled:false} && '${bucket4j.cache-to-use:}' == 'redis-cluster-jedis'")
    public RedisClusterClient redisClusterClient(DataRedisProperties properties) {
        logger.info("Configure 'redis-cluster-jedis' bucket4j rate-limiting cache");

        var builder = RedisClusterClient.builder();
        builder.nodes(JedisUtil.getNodes(properties));
        builder.clientConfig(JedisUtil.getClientConfig(properties));
        // pubsub subscriptions never rediscover nodes themselves, so without this they keep
        // retrying stale node addresses after the cluster nodes change
        builder.topologyRefreshPeriod(Duration.ofSeconds(60));

        return builder.build();
    }

    @Bean
    @Primary
    @ConditionalOnProperty(value = "ovsx.redis.enabled", havingValue = "false", matchIfMissing = true)
    public JCacheCacheManager caffeineCacheManager(
            @Value("${ovsx.caching.average-review-rating.ttl:P3D}") Duration averageReviewRatingTtl,
            @Value("${ovsx.caching.average-review-rating.max-size:1}") long averageReviewRatingMaxSize,
            @Value("${ovsx.caching.namespace-details-json.ttl:PT1H}") Duration namespaceDetailsJsonTtl,
            @Value("${ovsx.caching.namespace-details-json.max-size:1024}") long namespaceDetailsJsonMaxSize,
            @Value("${ovsx.caching.database-search.ttl:PT1H}") Duration databaseSearchTtl,
            @Value("${ovsx.caching.database-search.max-size:1024}") long databaseSearchMaxSize,
            @Value("${ovsx.caching.extension-json.ttl:PT1H}") Duration extensionJsonTtl,
            @Value("${ovsx.caching.extension-json.max-size:1024}") long extensionJsonMaxSize,
            @Value("${ovsx.caching.latest-extension-version.ttl:PT1H}") Duration latestExtensionVersionTtl,
            @Value("${ovsx.caching.latest-extension-version.max-size:1024}") long latestExtensionVersionMaxSize,
            @Value("${ovsx.caching.latest-extension-version-vscode.ttl:PT1H}") Duration latestExtensionVersionVscodeTtl,
            @Value(
                "${ovsx.caching.latest-extension-version-vscode.max-size:1024}"
            ) long latestExtensionVersionVscodeMaxSize,
            @Value(
                "${ovsx.caching.latest-extension-versions-by-platform.ttl:PT1H}"
            ) Duration latestExtensionVersionsByPlatformTtl,
            @Value(
                "${ovsx.caching.latest-extension-versions-by-platform.max-size:1024}"
            ) long latestExtensionVersionsByPlatformMaxSize,
            @Value("${ovsx.caching.sitemap.ttl:PT1H}") Duration sitemapTtl,
            @Value("${ovsx.caching.sitemap.max-size:1}") long sitemapMaxSize,
            @Value("${ovsx.caching.malicious-extensions.ttl:P3D}") Duration maliciousExtensionsTtl,
            @Value("${ovsx.caching.malicious-extensions.max-size:1}") long maliciousExtensionsMaxSize,
            @Value("${ovsx.caching.rate-limiting.name:buckets}") String rateLimitingCacheName,
            @Value("${ovsx.caching.rate-limiting.tti:PT1H}") Duration rateLimitingTti,
            @Value("${ovsx.caching.rate-limiting.max-size:1024}") long rateLimitingMaxSize
    ) {
        logger.info("Configure Caffeine cache manager");
        var averageReviewRatingCache = createCaffeineConfiguration(
                averageReviewRatingTtl,
                averageReviewRatingMaxSize,
                false);
        var namespaceDetailsJsonCache = createCaffeineConfiguration(
                namespaceDetailsJsonTtl,
                namespaceDetailsJsonMaxSize,
                false);
        var databaseSearchCache = createCaffeineConfiguration(databaseSearchTtl, databaseSearchMaxSize, false);
        var extensionJsonCache = createCaffeineConfiguration(extensionJsonTtl, extensionJsonMaxSize, false);
        var latestExtensionVersionCache = createCaffeineConfiguration(
                latestExtensionVersionTtl,
                latestExtensionVersionMaxSize,
                false);
        var latestExtensionVersionVscodeCache = createCaffeineConfiguration(
                latestExtensionVersionVscodeTtl,
                latestExtensionVersionVscodeMaxSize,
                false);
        var latestExtensionVersionsByPlatformCache = createCaffeineConfiguration(
                latestExtensionVersionsByPlatformTtl,
                latestExtensionVersionsByPlatformMaxSize,
                false);
        var sitemapCache = createCaffeineConfiguration(sitemapTtl, sitemapMaxSize, false);
        var maliciousExtensionsCache = createCaffeineConfiguration(
                maliciousExtensionsTtl,
                maliciousExtensionsMaxSize,
                false);
        var rateLimitingCache = createCaffeineConfiguration(rateLimitingTti, rateLimitingMaxSize, true);

        var cacheManager = new CacheManagerImpl(
                new CaffeineCachingProvider(),
                false,
                URI.create("com.github.benmanes.caffeine.jcache.spi.CaffeineCachingProvider"),
                Thread.currentThread().getContextClassLoader(),
                new Properties());

        cacheManager.createCache(CACHE_AVERAGE_REVIEW_RATING, averageReviewRatingCache);
        cacheManager.createCache(CACHE_NAMESPACE_DETAILS_JSON, namespaceDetailsJsonCache);
        cacheManager.createCache(CACHE_DATABASE_SEARCH, databaseSearchCache);
        cacheManager.createCache(CACHE_EXTENSION_JSON, extensionJsonCache);
        cacheManager.createCache(CACHE_LATEST_EXTENSION_VERSION, latestExtensionVersionCache);
        cacheManager.createCache(CACHE_LATEST_EXTENSION_VERSION_VSCODE, latestExtensionVersionVscodeCache);
        cacheManager.createCache(CACHE_LATEST_EXTENSION_VERSIONS_BY_PLATFORM, latestExtensionVersionsByPlatformCache);
        cacheManager.createCache(CACHE_SITEMAP, sitemapCache);
        cacheManager.createCache(CACHE_MALICIOUS_EXTENSIONS, maliciousExtensionsCache);
        cacheManager.createCache(rateLimitingCacheName, rateLimitingCache);
        return new JCacheCacheManager(cacheManager);
    }

    @SuppressWarnings("unchecked")
    private Caffeine<Object, Object> recordStatsIfEnabled(Caffeine<?, ?> builder) {
        // Caffeine's builder mutates in place and returns itself, so this is the same instance either
        // way; the generics only move because recordStats returns the builder's own type.
        return (Caffeine<Object, Object>) (statisticsEnabled ? builder.recordStats() : builder);
    }

    private CaffeineConfiguration<Object, Object> createCaffeineConfiguration(
            Duration duration,
            long maxSize,
            boolean tti
    ) {
        var configuration = new CaffeineConfiguration<>();
        configuration.setMaximumSize(OptionalLong.of(maxSize));
        // Counted in the JCache layer rather than in the Caffeine cache underneath, and only
        // reachable over JMX, which is how CacheInfoService reads it for the admin dashboard.
        configuration.setStatisticsEnabled(statisticsEnabled);
        if (tti) {
            configuration.setExpireAfterAccess(OptionalLong.of(duration.toNanos()));
        } else {
            configuration.setExpireAfterWrite(OptionalLong.of(duration.toNanos()));
        }

        return configuration;
    }

    @Bean
    @Primary
    @ConditionalOnProperty(value = "ovsx.redis.enabled", havingValue = "true")
    public CacheManager redisCacheManager(
            RedisConnectionFactory redisConnectionFactory,
            @Value("${ovsx.caching.average-review-rating.ttl:P3D}") Duration averageReviewRatingTtl,
            @Value("${ovsx.caching.namespace-details-json.ttl:PT1H}") Duration namespaceDetailsJsonTtl,
            @Value("${ovsx.caching.database-search.ttl:PT1H}") Duration databaseSearchTtl,
            @Value("${ovsx.caching.extension-json.ttl:PT1H}") Duration extensionJsonTtl,
            @Value("${ovsx.caching.latest-extension-version.ttl:PT1H}") Duration latestExtensionVersionTtl,
            @Value("${ovsx.caching.latest-extension-version-vscode.ttl:PT1H}") Duration latestExtensionVersionVscodeTtl,
            @Value(
                "${ovsx.caching.latest-extension-versions-by-platform.ttl:PT1H}"
            ) Duration latestExtensionVersionsByPlatformTtl,
            @Value("${ovsx.caching.sitemap.ttl:PT1H}") Duration sitemapTtl,
            @Value("${ovsx.caching.malicious-extensions.ttl:P3D}") Duration maliciousExtensionsTtl
    ) {
        logger.info("Configure Redis cache manager");
        var extensionVersionMapper = JsonMapper.builder()
                .changeDefaultPropertyInclusion(
                        incl -> incl.withContentInclusion(JsonInclude.Include.NON_NULL)
                                .withValueInclusion(JsonInclude.Include.NON_NULL))
                .build();

        var sharedMapper = JsonMapper.shared();

        var cacheWriter = redisCacheWriter(redisConnectionFactory);

        var builder = RedisCacheManager.builder(cacheWriter)
                .withCacheConfiguration(
                        CACHE_AVERAGE_REVIEW_RATING,
                        redisCacheConfig(new JacksonJsonRedisSerializer<>(Double.class), averageReviewRatingTtl))
                .withCacheConfiguration(
                        CACHE_NAMESPACE_DETAILS_JSON,
                        redisCacheConfig(
                                new JacksonJsonRedisSerializer<>(NamespaceDetailsJson.class),
                                namespaceDetailsJsonTtl))
                .withCacheConfiguration(
                        CACHE_DATABASE_SEARCH,
                        redisCacheConfig(new JacksonJsonRedisSerializer<>(SearchResult.class), databaseSearchTtl))
                .withCacheConfiguration(
                        CACHE_EXTENSION_JSON,
                        redisCacheConfig(new JacksonJsonRedisSerializer<>(ExtensionJson.class), extensionJsonTtl))
                .withCacheConfiguration(
                        CACHE_LATEST_EXTENSION_VERSION_VSCODE,
                        redisCacheConfig(
                                new JacksonJsonRedisSerializer<>(ExtensionQueryResult.Extension.class),
                                latestExtensionVersionVscodeTtl))
                .withCacheConfiguration(
                        CACHE_LATEST_EXTENSION_VERSION,
                        redisCacheConfig(
                                new JacksonJsonRedisSerializer<>(extensionVersionMapper, ExtensionVersion.class),
                                latestExtensionVersionTtl))
                .withCacheConfiguration(
                        CACHE_LATEST_EXTENSION_VERSIONS_BY_PLATFORM,
                        redisCacheConfig(
                                new JacksonJsonRedisSerializer<>(
                                        extensionVersionMapper,
                                        extensionVersionMapper.getTypeFactory()
                                                .constructParametricType(List.class, ExtensionVersion.class)),
                                latestExtensionVersionsByPlatformTtl))
                .withCacheConfiguration(
                        CACHE_SITEMAP,
                        redisCacheConfig(new StringRedisSerializer(), sitemapTtl))
                .withCacheConfiguration(
                        CACHE_MALICIOUS_EXTENSIONS,
                        redisCacheConfig(
                                new JacksonJsonRedisSerializer<>(
                                        sharedMapper,
                                        sharedMapper.getTypeFactory()
                                                .constructParametricType(List.class, String.class)),
                                maliciousExtensionsTtl));
        if (statisticsEnabled) {
            // Counted by the cache writer rather than by Redis, and off unless asked for, which is
            // how CacheInfoService reads hits and misses for the admin dashboard.
            builder.enableStatistics();
        }

        return builder.build();
    }

    public static <T> RedisCacheConfiguration redisCacheConfig(RedisSerializer<T> serializer, Duration ttl) {
        var serializationPair = RedisSerializationContext.SerializationPair.fromSerializer(serializer);
        return RedisCacheConfiguration.defaultCacheConfig()
                .serializeValuesWith(serializationPair)
                .entryTtl(ttl);
    }

    /**
     * A cache writer built from the connection factory alone clears by pattern with KEYS, which
     * blocks the server for as long as it takes to walk the whole keyspace - and clearing by pattern
     * is exactly what an eviction does on every publish and every review. SCAN walks it in batches
     * instead, so the server stays responsive between them. Shared with any feature module that
     * builds its own {@link RedisCacheManager}, so every Redis-backed cache in the app clears the
     * same way.
     */
    public static RedisCacheWriter redisCacheWriter(RedisConnectionFactory redisConnectionFactory) {
        return RedisCacheWriter
                .nonLockingRedisCacheWriter(redisConnectionFactory, BatchStrategies.scan(SCAN_BATCH_SIZE));
    }
}
