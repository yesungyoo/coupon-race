package com.yesung.coupon_race.coupon.application.redis;

import com.yesung.coupon_race.coupon.domain.CouponIssue;
import com.yesung.coupon_race.coupon.infrastructure.CouponIssueRepository;
import com.yesung.coupon_race.coupon.infrastructure.CouponRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@RequiredArgsConstructor
public class RedisCouponIssueWorker {
    private final CouponRepository coupons;
    private final CouponIssueRepository issues;

    @Transactional(propagation = Propagation.REQUIRES_NEW, readOnly = true)
    public boolean isIssued(Long couponId, Long userId) {
        return issues.existsByCouponIdAndUserId(couponId, userId);
    }

    public int remainingStock(Long couponId) {
        return coupons.findById(couponId).map(coupon -> coupon.getRemainingQuantity()).orElse(0);
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void save(Long couponId, Long userId) {
        if (coupons.decreaseStockIfAvailable(couponId) != 1) {
            throw new CouponStockMismatchException(couponId);
        }
        issues.saveAndFlush(new CouponIssue(couponId, userId));
    }
}
