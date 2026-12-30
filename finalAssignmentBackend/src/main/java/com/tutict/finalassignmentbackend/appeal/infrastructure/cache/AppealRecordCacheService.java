package com.tutict.finalassignmentbackend.appeal.infrastructure.cache;

import org.springframework.cache.Cache;
import org.springframework.cache.CacheManager;
import org.springframework.cache.transaction.TransactionAwareCacheDecorator;
import org.springframework.stereotype.Service;
import com.tutict.finalassignmentbackend.common.cache.CommittedCacheInvalidator;

@Service
public class AppealRecordCacheService {

    public static final String CACHE_NAME = "appealRecordCache";

    private final CommittedCacheInvalidator invalidator;

    public AppealRecordCacheService(CacheManager cacheManager) {
        this.invalidator = new CommittedCacheInvalidator(cacheManager);
    }

    public void evictAll() {
        invalidator.invalidate(CACHE_NAME);
    }
}
