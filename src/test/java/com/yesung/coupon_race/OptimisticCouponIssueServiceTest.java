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
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;

import static com.yesung.coupon_race.coupon.application.CouponIssueResult.*;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.*;

@SpringBootTest(properties = "coupon.issue.strategy=optimistic")
@Import(TestcontainersConfiguration.class)
class OptimisticCouponIssueServiceTest {

    @Autowired CouponIssueService service;
    @Autowired CouponRepository coupons;
    @MockitoSpyBean CouponIssueRepository issues;
    @Autowired BlacklistRepository blacklist;
    @Autowired TestDataCleaner cleaner;
    @Autowired JdbcTemplate jdbc;

    @BeforeEach
    void reset() {
        cleaner.cleanAll();
    }

    @Test
    void issuesAndIncrementsVersion() {
        Coupon coupon = coupons.save(new Coupon("Sale", 10));
        assertThat(service.issue(coupon.getId(), 1L)).isEqualTo(SUCCESS);
        assertState(coupon, 9, 1);
        assertThat(issues.existsByCouponIdAndUserId(coupon.getId(), 1L)).isTrue();
    }

    @Test
    void rejectsAnotherUserWhenSoldOut() {
        Coupon coupon = coupons.save(new Coupon("Sale", 1));
        assertThat(service.issue(coupon.getId(), 1L)).isEqualTo(SUCCESS);
        assertThat(service.issue(coupon.getId(), 2L)).isEqualTo(OUT_OF_STOCK);
        assertState(coupon, 0, 1);
    }

    @Test
    void rejectsDuplicateBeforeCheckingStock() {
        Coupon coupon = coupons.save(new Coupon("Sale", 1));
        assertThat(service.issue(coupon.getId(), 1L)).isEqualTo(SUCCESS);
        assertThat(service.issue(coupon.getId(), 1L)).isEqualTo(ALREADY_ISSUED);
        assertState(coupon, 0, 1);
    }

    @Test
    void rejectsBlacklistedUser() {
        Coupon coupon = coupons.save(new Coupon("Sale", 10));
        blacklist.save(new Blacklist(1L));
        assertThat(service.issue(coupon.getId(), 1L)).isEqualTo(BLACKLISTED);
        assertState(coupon, 10, 0);
    }

    @Test
    void rollsBackInitialAttemptAndThreeRetries() {
        Coupon coupon = coupons.save(new Coupon("Sale", 10));
        Long id = coupon.getId();
        // Bypass Hibernate after the read so its version check fails on flush.
        doAnswer(invocation -> {
            assertThat(jdbc.update("UPDATE coupons SET version = version + 1 WHERE id = ? AND version = ?",
                    id, coupon.getVersion())).isOne();
            return false;
        }).when(issues).existsByCouponIdAndUserId(id, 1L);

        assertThat(service.issue(id, 1L)).isEqualTo(RETRY_EXHAUSTED);

        verify(issues, times(4)).existsByCouponIdAndUserId(id, 1L);
        assertState(coupon, 10, 0);
    }

    private void assertState(Coupon original, int remaining, int issued) {
        Coupon current = coupons.findById(original.getId()).orElseThrow();
        assertThat(current.getRemainingQuantity()).isEqualTo(remaining);
        assertThat(current.getVersion()).isEqualTo(original.getVersion() + issued);
        assertThat(issues.countByCouponId(original.getId())).isEqualTo(issued);
    }
}
