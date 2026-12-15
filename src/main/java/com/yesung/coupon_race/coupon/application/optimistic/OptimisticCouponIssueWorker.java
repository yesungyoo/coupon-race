package com.yesung.coupon_race.coupon.application.optimistic;

import com.yesung.coupon_race.coupon.application.CouponIssueResult;
import com.yesung.coupon_race.coupon.domain.Coupon;
import com.yesung.coupon_race.coupon.domain.CouponIssue;
import com.yesung.coupon_race.coupon.infrastructure.CouponIssueRepository;
import com.yesung.coupon_race.coupon.infrastructure.CouponRepository;
import jakarta.persistence.EntityNotFoundException;
import lombok.RequiredArgsConstructor;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@RequiredArgsConstructor
public class OptimisticCouponIssueWorker {

    private final CouponRepository couponRepository;
    private final CouponIssueRepository couponIssueRepository;

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public CouponIssueResult issueOnce(Long couponId, Long userId) {
        Coupon coupon = couponRepository.findById(couponId)
                .orElseThrow(() -> new EntityNotFoundException("Coupon not found: " + couponId));

        if (couponIssueRepository.existsByCouponIdAndUserId(couponId, userId)) {
            return CouponIssueResult.ALREADY_ISSUED;
        }
        if (coupon.getRemainingQuantity() <= 0) {
            return CouponIssueResult.OUT_OF_STOCK;
        }

        coupon.decreaseStock();
        couponIssueRepository.saveAndFlush(new CouponIssue(couponId, userId));
        return CouponIssueResult.SUCCESS;
    }
}
