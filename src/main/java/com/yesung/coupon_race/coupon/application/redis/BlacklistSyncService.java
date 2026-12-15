package com.yesung.coupon_race.coupon.application.redis;

import com.yesung.coupon_race.coupon.domain.Blacklist;
import com.yesung.coupon_race.coupon.infrastructure.BlacklistRepository;
import com.yesung.coupon_race.coupon.infrastructure.RedisCouponRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

@Slf4j
@RequiredArgsConstructor
@Transactional(propagation = Propagation.NOT_SUPPORTED)
public class BlacklistSyncService {
    private final BlacklistRepository blacklist;
    private final RedisCouponRepository redis;
    private final TransactionTemplate transactions;

    public void add(Long userId) {
        transactions.executeWithoutResult(status -> {
            if (!blacklist.existsByUserId(userId)) {
                blacklist.save(new Blacklist(userId));
            }
        });
        sync(userId, true);
    }

    public void remove(Long userId) {
        transactions.executeWithoutResult(status -> blacklist.deleteByUserId(userId));
        sync(userId, false);
    }

    private void sync(Long userId, boolean blocked) {
        try {
            redis.setBlacklisted(userId, blocked);
        } catch (RuntimeException failure) {
            log.error("Blacklist sync failed after MySQL commit for user {}", userId, failure);
            throw failure;
        }
    }
}
