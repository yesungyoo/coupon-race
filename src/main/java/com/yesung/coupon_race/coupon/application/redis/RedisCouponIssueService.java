package com.yesung.coupon_race.coupon.application.redis;

import com.yesung.coupon_race.coupon.application.CouponIssueResult;
import com.yesung.coupon_race.coupon.application.CouponIssueService;
import com.yesung.coupon_race.coupon.infrastructure.MySqlErrors;
import com.yesung.coupon_race.coupon.infrastructure.RedisCouponRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import static com.yesung.coupon_race.coupon.application.CouponIssueResult.*;

@Slf4j
@RequiredArgsConstructor
public class RedisCouponIssueService implements CouponIssueService {
    private final RedisCouponRepository redis;
    private final RedisCouponIssueWorker worker;

    @Override
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    public CouponIssueResult issue(Long couponId, Long userId) {
        long code = redis.issue(couponId, userId);
        if (code >= 0) {
            return persist(couponId, userId);
        }
        return switch (Math.toIntExact(code)) {
            case -4 -> throw new IllegalStateException("Redis stock not initialized for coupon " + couponId);
            case -3 -> BLACKLISTED;
            case -2 -> ALREADY_ISSUED;
            case -1 -> OUT_OF_STOCK;
            default -> throw new IllegalStateException("Unexpected issue script result: " + code);
        };
    }

    private CouponIssueResult persist(Long couponId, Long userId) {
        try {
            worker.save(couponId, userId);
            return SUCCESS;
        } catch (RuntimeException failure) {
            boolean duplicate = failure instanceof DataIntegrityViolationException violation
                    && MySqlErrors.isDuplicateKeyViolation(violation);
            try {
                redis.compensate(couponId, userId, duplicate);
            } catch (RuntimeException compensation) {
                var error = new IllegalStateException("Redis compensation failed", compensation);
                error.addSuppressed(failure);
                log.error("Recovery required for coupon {} and user {}", couponId, userId, error);
                throw error;
            }
            if (duplicate) {
                return ALREADY_ISSUED;
            }
            throw failure;
        }
    }
}
