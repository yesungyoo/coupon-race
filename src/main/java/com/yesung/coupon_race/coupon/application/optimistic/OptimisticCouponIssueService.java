package com.yesung.coupon_race.coupon.application.optimistic;

import com.yesung.coupon_race.config.CouponIssueProperties;
import com.yesung.coupon_race.coupon.application.CouponIssueResult;
import com.yesung.coupon_race.coupon.application.CouponIssueService;
import com.yesung.coupon_race.coupon.infrastructure.BlacklistRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import static com.yesung.coupon_race.coupon.infrastructure.MySqlErrors.isDuplicateKeyViolation;

@RequiredArgsConstructor
public class OptimisticCouponIssueService implements CouponIssueService {

    private final BlacklistRepository blacklistRepository;
    private final OptimisticCouponIssueWorker worker;
    private final CouponIssueProperties properties;

    @Override
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    public CouponIssueResult issue(Long couponId, Long userId) {
        if (blacklistRepository.existsByUserId(userId)) {
            return CouponIssueResult.BLACKLISTED;
        }

        int maxRetries = properties.optimistic().maxRetries();
        for (int retry = 0; ; retry++) {
            try {
                return worker.issueOnce(couponId, userId);
            } catch (OptimisticLockingFailureException e) {
                if (retry >= maxRetries) {
                    return CouponIssueResult.RETRY_EXHAUSTED;
                }
            } catch (DataIntegrityViolationException e) {
                if (isDuplicateKeyViolation(e)) {
                    return CouponIssueResult.ALREADY_ISSUED;
                }
                throw e;
            }
        }
    }
}
