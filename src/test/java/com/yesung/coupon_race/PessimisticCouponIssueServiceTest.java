package com.yesung.coupon_race;

import com.yesung.coupon_race.coupon.application.CouponIssueService;
import com.yesung.coupon_race.coupon.domain.Blacklist;
import com.yesung.coupon_race.coupon.domain.Coupon;
import com.yesung.coupon_race.coupon.infrastructure.BlacklistRepository;
import com.yesung.coupon_race.coupon.infrastructure.CouponIssueRepository;
import com.yesung.coupon_race.coupon.infrastructure.CouponRepository;
import com.yesung.coupon_race.support.TestDataCleaner;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;

import static com.yesung.coupon_race.coupon.application.CouponIssueResult.*;
import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest(properties = "coupon.issue.strategy=pessimistic")
@Import(TestcontainersConfiguration.class)
class PessimisticCouponIssueServiceTest {

    @Autowired CouponIssueService service;
    @Autowired CouponRepository coupons;
    @Autowired CouponIssueRepository issues;
    @Autowired BlacklistRepository blacklist;
    @Autowired TestDataCleaner cleaner;

    @BeforeEach
    void reset() {
        cleaner.cleanAll();
    }

    @Test
    void issuesCouponAndDecreasesStock() {
        Long id = coupons.save(new Coupon("Sale", 10)).getId();

        assertThat(service.issue(id, 1L)).isEqualTo(SUCCESS);

        assertState(id, 9, 1);
        assertThat(issues.existsByCouponIdAndUserId(id, 1L)).isTrue();
    }

    @Test
    void rejectsAnotherUserWhenSoldOut() {
        Long id = coupons.save(new Coupon("Sale", 1)).getId();
        assertThat(service.issue(id, 1L)).isEqualTo(SUCCESS);

        assertThat(service.issue(id, 2L)).isEqualTo(OUT_OF_STOCK);

        assertState(id, 0, 1);
        assertThat(issues.existsByCouponIdAndUserId(id, 2L)).isFalse();
    }

    @Test
    void rejectsDuplicateBeforeCheckingStock() {
        Long id = coupons.save(new Coupon("Sale", 1)).getId();
        assertThat(service.issue(id, 1L)).isEqualTo(SUCCESS);

        assertThat(service.issue(id, 1L)).isEqualTo(ALREADY_ISSUED);

        assertState(id, 0, 1);
    }

    @Test
    void rejectsBlacklistedUser() {
        Long id = coupons.save(new Coupon("Sale", 10)).getId();
        blacklist.save(new Blacklist(1L));

        assertThat(service.issue(id, 1L)).isEqualTo(BLACKLISTED);

        assertState(id, 10, 0);
    }

    private void assertState(Long id, int remaining, long count) {
        assertThat(coupons.findById(id).orElseThrow().getRemainingQuantity()).isEqualTo(remaining);
        assertThat(issues.countByCouponId(id)).isEqualTo(count);
    }
}
