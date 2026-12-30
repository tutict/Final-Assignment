package com.tutict.finalassignmentbackend.common.cache;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.cache.Cache;
import org.springframework.cache.CacheManager;
import org.springframework.cache.transaction.TransactionAwareCacheDecorator;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/** One owner for commit-only invalidation, including transaction-aware cache adapters. */
public final class CommittedCacheInvalidator {
    private static final Logger log = LoggerFactory.getLogger(CommittedCacheInvalidator.class);
    private final CacheManager manager;
    public CommittedCacheInvalidator(CacheManager manager) { this.manager = manager; }

    public void invalidate(String... names) {
        Runnable clear = () -> {
            for (String name : names) {
                try {
                    Cache cache = manager.getCache(name);
                    if (cache instanceof TransactionAwareCacheDecorator decorated) cache = decorated.getTargetCache();
                    if (cache != null) cache.clear();
                } catch (RuntimeException error) {
                    // Preserve the configured fail-open cache contract after a durable business commit.
                    log.warn("Committed cache invalidation failed for {}", name, error);
                }
            }
        };
        if (!TransactionSynchronizationManager.isSynchronizationActive()) { clear.run(); return; }
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override public void afterCommit() { clear.run(); }
        });
    }
}
