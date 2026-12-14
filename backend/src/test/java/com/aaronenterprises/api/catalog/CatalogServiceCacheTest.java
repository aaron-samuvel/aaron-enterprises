package com.aaronenterprises.api.catalog;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.reset;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.github.benmanes.caffeine.cache.Caffeine;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.cache.CacheManager;
import org.springframework.cache.annotation.EnableCaching;
import org.springframework.cache.caffeine.CaffeineCacheManager;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.test.context.ContextConfiguration;
import org.springframework.test.context.junit.jupiter.SpringExtension;

@ExtendWith(SpringExtension.class)
@ContextConfiguration(classes = CatalogServiceCacheTest.TestConfiguration.class)
class CatalogServiceCacheTest {

    @Configuration
    @EnableCaching
    static class TestConfiguration {

        @Bean
        CatalogProductRepository products() {
            return mock(CatalogProductRepository.class);
        }

        @Bean
        CatalogService catalogService(CatalogProductRepository products) {
            return new CatalogService(products);
        }

        @Bean
        CacheManager cacheManager() {
            CaffeineCacheManager manager = new CaffeineCacheManager("catalog-pages", "catalog-products");
            manager.setCaffeine(Caffeine.newBuilder().maximumSize(256));
            return manager;
        }
    }

    @Autowired
    private CatalogService catalog;

    @Autowired
    private CatalogProductRepository products;

    @Autowired
    private CacheManager cacheManager;

    @BeforeEach
    void resetCacheAndRepository() {
        reset(products);
        cacheManager.getCache("catalog-pages").clear();
        cacheManager.getCache("catalog-products").clear();
    }

    @Test
    void repeatedBrowseUsesCachedPage() {
        when(products.findCatalog(null, null, null, 25)).thenReturn(List.of());

        CatalogPageResponse first = catalog.browse(null, null, 24, null);
        CatalogPageResponse second = catalog.browse(null, null, 24, null);

        assertThat(second).isEqualTo(first);
        verify(products, times(1)).findCatalog(null, null, null, 25);
    }

    @Test
    void repeatedProductLookupUsesCachedProduct() {
        CatalogProduct product = mock(CatalogProduct.class);
        when(products.findBySlugAndPublishedTrue("bearing")).thenReturn(Optional.of(product));

        ProductResponse first = catalog.getPublished("bearing");
        ProductResponse second = catalog.getPublished("bearing");

        assertThat(second).isEqualTo(first);
        verify(products, times(1)).findBySlugAndPublishedTrue("bearing");
    }

    @Test
    void browseFiltersUseDistinctCacheKeys() {
        when(products.findCatalog("Bearings", null, null, 25)).thenReturn(List.of());
        when(products.findCatalog("Seals", null, null, 25)).thenReturn(List.of());

        catalog.browse(null, "Bearings", 24, null);
        catalog.browse(null, "Seals", 24, null);

        verify(products, times(1)).findCatalog("Bearings", null, null, 25);
        verify(products, times(1)).findCatalog("Seals", null, null, 25);
    }

    @Test
    void concurrentBrowseMissesShareOneRepositoryLoad() throws Exception {
        int concurrentRequests = 8;
        CountDownLatch callersReady = new CountDownLatch(concurrentRequests);
        CountDownLatch startCallers = new CountDownLatch(1);
        CountDownLatch repositoryEntered = new CountDownLatch(1);
        CountDownLatch finishRepository = new CountDownLatch(1);
        when(products.findCatalog(null, null, null, 25)).thenAnswer(invocation -> {
            repositoryEntered.countDown();
            if (!finishRepository.await(5, TimeUnit.SECONDS)) {
                throw new IllegalStateException("Timed out waiting to release the repository stub.");
            }
            return List.of();
        });

        ExecutorService executor = Executors.newFixedThreadPool(concurrentRequests);
        List<Future<CatalogPageResponse>> responses = new ArrayList<>();
        try {
            for (int index = 0; index < concurrentRequests; index++) {
                responses.add(executor.submit(() -> {
                    callersReady.countDown();
                    if (!startCallers.await(5, TimeUnit.SECONDS)) {
                        throw new IllegalStateException("Timed out waiting to start concurrent requests.");
                    }
                    return catalog.browse(null, null, 24, null);
                }));
            }

            assertThat(callersReady.await(5, TimeUnit.SECONDS)).isTrue();
            startCallers.countDown();
            assertThat(repositoryEntered.await(5, TimeUnit.SECONDS)).isTrue();
            Thread.sleep(100);
            finishRepository.countDown();

            for (Future<CatalogPageResponse> response : responses) {
                assertThat(response.get(5, TimeUnit.SECONDS)).isEqualTo(new CatalogPageResponse(List.of(), null));
            }
        } finally {
            startCallers.countDown();
            finishRepository.countDown();
            executor.shutdownNow();
        }

        verify(products, times(1)).findCatalog(null, null, null, 25);
    }
}
