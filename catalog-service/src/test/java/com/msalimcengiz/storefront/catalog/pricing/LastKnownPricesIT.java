package com.msalimcengiz.storefront.catalog.pricing;

import static org.assertj.core.api.Assertions.assertThat;

import com.msalimcengiz.storefront.catalog.CatalogProperties;
import com.msalimcengiz.storefront.catalog.product.Price;
import java.math.BigDecimal;
import java.time.Duration;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.data.redis.connection.RedisStandaloneConfiguration;
import org.springframework.data.redis.connection.lettuce.LettuceClientConfiguration;
import org.springframework.data.redis.connection.lettuce.LettuceConnectionFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.testcontainers.containers.GenericContainer;

/** Two catalog instances sharing their last known prices through a real Redis, and what happens when it is gone. */
class LastKnownPricesIT {

    @SuppressWarnings("resource")
    static final GenericContainer<?> redis = new GenericContainer<>("redis:7-alpine").withExposedPorts(6379);
    static LettuceConnectionFactory connections;

    static final Price PRICE = new Price(new BigDecimal("129.90"), "TRY", false);

    @BeforeAll
    static void start() {
        redis.start();
        connections = new LettuceConnectionFactory(
                new RedisStandaloneConfiguration(redis.getHost(), redis.getMappedPort(6379)),
                LettuceClientConfiguration.builder().commandTimeout(Duration.ofMillis(200)).build());
        connections.afterPropertiesSet();
    }

    @AfterAll
    static void stop() {
        connections.destroy();
        redis.stop();
    }

    private static LastKnownPrices instance(boolean shared) {
        var properties = new CatalogProperties(
                new CatalogProperties.Pricing("http://unused", Duration.ofMillis(100), Duration.ofMillis(100), shared),
                new CatalogProperties.Inventory(Duration.ofMillis(100)));
        var template = new StringRedisTemplate(connections);
        @SuppressWarnings("unchecked")
        ObjectProvider<StringRedisTemplate> provider = org.mockito.Mockito.mock(ObjectProvider.class);
        org.mockito.Mockito.when(provider.getIfAvailable()).thenReturn(template);
        return new LastKnownPrices(properties, provider);
    }

    @Test
    void a_price_seen_by_one_instance_is_known_to_the_other() {
        var a = instance(true);
        var b = instance(true);

        a.remember("KB-100", PRICE);

        assertThat(b.find("KB-100")).contains(PRICE);
        assertThat(b.find("MS-200")).isEmpty();
    }

    @Test
    void without_the_shared_cache_each_instance_knows_only_what_it_saw() {
        var a = instance(false);
        var b = instance(false);

        a.remember("SP-020", PRICE);

        assertThat(a.find("SP-020")).contains(PRICE);
        assertThat(b.find("SP-020")).isEmpty();
    }

    @Test
    void when_redis_is_gone_nothing_throws_and_the_instance_still_knows_its_own_prices() {
        var a = instance(true);
        a.remember("DK-001", PRICE);
        redis.getDockerClient().pauseContainerCmd(redis.getContainerId()).exec(); // every command now times out
        try {
            long start = System.nanoTime();
            a.remember("CB-003", PRICE);

            assertThat(a.find("DK-001")).contains(PRICE);
            assertThat(instance(true).find("DK-001")).isEmpty();
            assertThat((System.nanoTime() - start) / 1_000_000).isLessThan(2_000);
        } finally {
            redis.getDockerClient().unpauseContainerCmd(redis.getContainerId()).exec();
        }
        // CB-003 could not be stored while Redis was away; the next successful price call stores it.
        a.remember("CB-003", PRICE);
        assertThat(instance(true).find("CB-003")).contains(PRICE);
    }
}
