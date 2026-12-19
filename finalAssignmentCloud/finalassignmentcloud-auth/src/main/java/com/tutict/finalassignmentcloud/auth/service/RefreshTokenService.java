package com.tutict.finalassignmentcloud.auth.service;

import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.UpdateWrapper;
import com.tutict.finalassignmentcloud.auth.entity.auth.RefreshToken;
import com.tutict.finalassignmentcloud.auth.mapper.auth.RefreshTokenMapper;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.security.SecureRandom;
import java.time.LocalDateTime;
import java.util.Base64;
import java.util.HexFormat;
import java.util.List;

/**
 * refresh token 生命周期管理：创建、校验、旋转、吊销。
 *
 * <p>与 monolith 的 RefreshTokenService 保持同一套契约：
 * <ul>
 *   <li>token 静态加密存储（ML-KEM 信封），明文不落库；</li>
 *   <li>lookup_digest（HMAC-SHA-256）唯一索引，O(1) 查找；</li>
 *   <li>旋转用乐观锁（id + revoked=false）防御并发重用；</li>
 *   <li>遗留无 digest 旧行：首次使用时线性回扫并 backfill。</li>
 * </ul>
 */
@Service
public class RefreshTokenService {

    private static final SecureRandom SECURE_RANDOM = new SecureRandom();
    private static final int REFRESH_TOKEN_BYTES = 32;
    private static final String HMAC_ALGORITHM = "HmacSHA256";
    /**
     * 旧版写死的查找键。refresh_tokens.lookup_digest 与单体/Quarkus 共用同一张表，
     * 默认值保持与该键兼容；配置 jwt.refresh-token-lookup-key 后新行用新键，旧摘要仍可回退命中并回填。
     */
    private static final String LEGACY_HMAC_KEY = "refresh-token-lookup-v1";
    private static final int LEGACY_LOOKUP_BATCH_SIZE = 200;

    private final RefreshTokenMapper refreshTokenMapper;
    private final PqcTokenCrypto pqcTokenCrypto;
    private final long refreshExpirationSeconds;
    private final String lookupKey;

    /**
     * 兼容既有三参数构造（单测直接 new）。
     */
    public RefreshTokenService(RefreshTokenMapper refreshTokenMapper,
                               PqcTokenCrypto pqcTokenCrypto,
                               long refreshExpirationSeconds) {
        this(refreshTokenMapper, pqcTokenCrypto, refreshExpirationSeconds, LEGACY_HMAC_KEY);
    }

    @Autowired
    public RefreshTokenService(RefreshTokenMapper refreshTokenMapper,
                               PqcTokenCrypto pqcTokenCrypto,
                               @Value("${jwt.refresh-token-expiration:604800}") long refreshExpirationSeconds,
                               @Value("${jwt.refresh-token-lookup-key:}") String lookupKey) {
        this.refreshTokenMapper = refreshTokenMapper;
        this.pqcTokenCrypto = pqcTokenCrypto;
        this.refreshExpirationSeconds = refreshExpirationSeconds;
        this.lookupKey = StringUtils.hasText(lookupKey) ? lookupKey : LEGACY_HMAC_KEY;
    }

    @Transactional
    public String createRefreshToken(Long userId) {
        if (userId == null) {
            throw new IllegalArgumentException("userId must not be null");
        }
        if (refreshExpirationSeconds <= 0) {
            throw new IllegalStateException("jwt.refresh-token-expiration must be greater than 0 seconds");
        }

        String raw = generateRawToken();
        LocalDateTime now = LocalDateTime.now();

        RefreshToken entity = new RefreshToken();
        entity.setToken(pqcTokenCrypto.encrypt(raw));
        entity.setLookupDigest(computeDigest(raw));
        entity.setUserId(userId);
        entity.setExpiresAt(now.plusSeconds(refreshExpirationSeconds));
        entity.setRevoked(false);
        entity.setCreatedAt(now);
        refreshTokenMapper.insert(entity);
        return raw;
    }

    @Transactional
    public Long validateRefreshToken(String raw) {
        RefreshToken token = requireActiveToken(raw);
        return token.getUserId();
    }

    @Transactional
    public String rotateRefreshToken(Long userId, String raw) {
        RefreshToken existing = requireActiveToken(raw);
        if (!existing.getUserId().equals(userId)) {
            throw new BadCredentialsException("Invalid refresh token");
        }

        // Use optimistic locking via id + revoked=false to handle concurrent rotate
        UpdateWrapper<RefreshToken> update = new UpdateWrapper<>();
        update.eq("id", existing.getId())
                .eq("revoked", false)
                .set("revoked", true);
        int rows = refreshTokenMapper.update(null, update);
        if (rows == 0) {
            throw new BadCredentialsException("Refresh token has already been used");
        }

        return createRefreshToken(userId);
    }

    @Transactional
    public void revokeUserTokens(Long userId) {
        if (userId == null) {
            return;
        }
        UpdateWrapper<RefreshToken> update = new UpdateWrapper<>();
        update.eq("user_id", userId)
                .eq("revoked", false)
                .set("revoked", true);
        refreshTokenMapper.update(null, update);
    }

    public long getRefreshTokenExpirationSeconds() {
        return refreshExpirationSeconds;
    }

    private RefreshToken requireActiveToken(String raw) {
        if (!StringUtils.hasText(raw)) {
            throw new BadCredentialsException("Refresh token is required");
        }

        String digest = computeDigest(raw);

        // O(1) lookup by digest - single row query instead of full table scan
        RefreshToken token = findActiveByDigest(digest);

        if (token == null && !LEGACY_HMAC_KEY.equals(lookupKey)) {
            // 配置了新的查找键时，仍允许命中旧键写入的摘要，并回填为新键摘要以便后续 O(1) 命中。
            RefreshToken legacyKeyed = findActiveByDigest(computeDigest(raw, LEGACY_HMAC_KEY));
            if (legacyKeyed != null) {
                token = legacyKeyed;
            }
        }

        if (token == null) {
            // Fallback: try legacy lookup without digest (for tokens created before migration)
            token = legacyLookup(raw);
            if (token == null) {
                throw new BadCredentialsException("Invalid refresh token");
            }
        }

        // Constant-time comparison
        String decrypted;
        try {
            decrypted = pqcTokenCrypto.decrypt(token.getToken());
        } catch (Exception ex) {
            throw new BadCredentialsException("Invalid refresh token");
        }

        if (!pqcTokenCrypto.constantTimeEquals(raw, decrypted)) {
            throw new BadCredentialsException("Invalid refresh token");
        }

        if (!digest.equals(token.getLookupDigest())) {
            backfillDigest(token, digest);
        }
        return token;
    }

    private void backfillDigest(RefreshToken token, String digest) {
        UpdateWrapper<RefreshToken> update = new UpdateWrapper<>();
        update.eq("id", token.getId())
                .eq("revoked", false)
                .gt("expires_at", LocalDateTime.now());
        if (token.getLookupDigest() == null) {
            update.isNull("lookup_digest");
        } else {
            update.eq("lookup_digest", token.getLookupDigest());
        }
        update.set("lookup_digest", digest);
        // 回填不能写回陈旧的 revoked=false；失去 CAS 的请求不得继续使用已吊销的快照。
        if (refreshTokenMapper.update(null, update) == 0) {
            throw new BadCredentialsException("Refresh token changed or was revoked");
        }
        token.setLookupDigest(digest);
    }

    /**
     * Legacy fallback: scan active tokens without digest (one-time migration support).
     * This should not be called for new tokens that have lookup_digest.
     * 按 id 游标分页扫描全部遗留行，不再存在前 100 行之外找不到的上限。
     */
    private RefreshToken legacyLookup(String raw) {
        Long lastId = null;
        while (true) {
            QueryWrapper<RefreshToken> query = new QueryWrapper<>();
            query.eq("revoked", false)
                    .gt("expires_at", LocalDateTime.now())
                    .isNull("lookup_digest");
            if (lastId != null) {
                query.gt("id", lastId);
            }
            query.orderByAsc("id").last("LIMIT " + LEGACY_LOOKUP_BATCH_SIZE);
            List<RefreshToken> candidates = refreshTokenMapper.selectList(query);
            if (candidates == null || candidates.isEmpty()) {
                return null;
            }

            for (RefreshToken candidate : candidates) {
                if (candidate == null) {
                    continue;
                }
                String decrypted;
                try {
                    decrypted = pqcTokenCrypto.decrypt(candidate.getToken());
                } catch (Exception ex) {
                    continue;
                }
                if (pqcTokenCrypto.constantTimeEquals(raw, decrypted)) {
                    // 完整验证后由调用方执行仅更新摘要的条件回填。
                    return candidate;
                }
            }

            if (candidates.size() < LEGACY_LOOKUP_BATCH_SIZE) {
                return null;
            }
            Long nextId = candidates.get(candidates.size() - 1).getId();
            if (nextId == null || nextId.equals(lastId)) {
                return null;
            }
            lastId = nextId;
        }
    }

    private RefreshToken findActiveByDigest(String digest) {
        QueryWrapper<RefreshToken> query = new QueryWrapper<>();
        query.eq("lookup_digest", digest)
                .eq("revoked", false)
                .gt("expires_at", LocalDateTime.now());
        return refreshTokenMapper.selectOne(query);
    }

    private String computeDigest(String raw) {
        return computeDigest(raw, lookupKey);
    }

    private String computeDigest(String raw, String key) {
        try {
            Mac mac = Mac.getInstance(HMAC_ALGORITHM);
            SecretKeySpec keySpec = new SecretKeySpec(
                    key.getBytes(java.nio.charset.StandardCharsets.UTF_8), HMAC_ALGORITHM);
            mac.init(keySpec);
            return HexFormat.of().formatHex(mac.doFinal(raw.getBytes(java.nio.charset.StandardCharsets.UTF_8)));
        } catch (Exception ex) {
            throw new IllegalStateException("Failed to compute refresh token digest", ex);
        }
    }

    private String generateRawToken() {
        byte[] bytes = new byte[REFRESH_TOKEN_BYTES];
        SECURE_RANDOM.nextBytes(bytes);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }
}
