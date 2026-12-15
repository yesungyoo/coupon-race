package com.yesung.coupon_race.coupon.application.pessimistic;

import com.yesung.coupon_race.coupon.application.CouponIssueResult;
import com.yesung.coupon_race.coupon.application.CouponIssueService;
import com.yesung.coupon_race.coupon.domain.Coupon;
import com.yesung.coupon_race.coupon.domain.CouponIssue;
import com.yesung.coupon_race.coupon.infrastructure.BlacklistRepository;
import com.yesung.coupon_race.coupon.infrastructure.CouponIssueRepository;
import com.yesung.coupon_race.coupon.infrastructure.CouponRepository;
import jakarta.persistence.EntityNotFoundException;
import lombok.RequiredArgsConstructor;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import static com.yesung.coupon_race.coupon.infrastructure.MySqlErrors.isDuplicateKeyViolation;

@RequiredArgsConstructor
public class PessimisticCouponIssueService implements CouponIssueService {

    private final BlacklistRepository blacklistRepository;
    private final CouponRepository couponRepository;
    private final CouponIssueRepository couponIssueRepository;
    private final TransactionTemplate transactionTemplate;

    @Override
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    public CouponIssueResult issue(Long couponId, Long userId) {
        if (blacklistRepository.existsByUserId(userId)) {
            return CouponIssueResult.BLACKLISTED;
        }

        try {
            return transactionTemplate.execute(status -> issueInTransaction(couponId, userId));
        } catch (DataIntegrityViolationException e) {
            if (isDuplicateKeyViolation(e)) {
                return CouponIssueResult.ALREADY_ISSUED;
            }
            throw e;
        }
    }

    private CouponIssueResult issueInTransaction(Long couponId, Long userId) {
        // Acquire the row lock before the first consistent read establishes the snapshot.
        Coupon coupon = couponRepository.findByIdWithLock(couponId)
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
