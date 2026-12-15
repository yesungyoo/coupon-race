package com.yesung.coupon_race;

import com.yesung.coupon_race.coupon.domain.*;
import com.yesung.coupon_race.coupon.infrastructure.*;
import com.yesung.coupon_race.support.TestDataCleaner;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.redis.core.StringRedisTemplate;

import static org.assertj.core.api.Assertions.*;

@SpringBootTest
@Import(TestcontainersConfiguration.class)
class CouponPersistenceTest {

    @Autowired CouponRepository coupons;
    @Autowired CouponIssueRepository issues;
    @Autowired BlacklistRepository blacklist;
    @Autowired TestDataCleaner cleaner;
    @Autowired StringRedisTemplate redis;

    @BeforeEach
    void reset() {
        cleaner.cleanAll();
    }

    @Test
    void enforcesUniquenessPerCouponAndUser() {
        Long first = coupons.save(new Coupon("First", 3)).getId();
        Long second = coupons.save(new Coupon("Second", 3)).getId();
        issues.save(new CouponIssue(first, 1L));
        issues.save(new CouponIssue(first, 2L));
        issues.save(new CouponIssue(second, 1L));

        assertThat(issues.countByCouponId(first)).isEqualTo(2);
        assertThat(issues.existsByCouponIdAndUserId(first, 2L)).isTrue();
        assertThat(issues.existsByCouponIdAndUserId(second, 2L)).isFalse();
        assertThatThrownBy(() -> issues.saveAndFlush(new CouponIssue(first, 1L)))
                .isInstanceOf(DataIntegrityViolationException.class);
    }

    @Test
    void enforcesUniqueBlacklistUser() {
        blacklist.save(new Blacklist(1L));
        assertThat(blacklist.existsByUserId(1L)).isTrue();
        assertThat(blacklist.existsByUserId(2L)).isFalse();
        assertThatThrownBy(() -> blacklist.saveAndFlush(new Blacklist(1L)))
                .isInstanceOf(DataIntegrityViolationException.class);
    }

    @Test
    void clearsTablesSequencesAndRedis() {
        Long id = coupons.save(new Coupon("Sale", 1)).getId();
        issues.save(new CouponIssue(id, 1L));
        blacklist.save(new Blacklist(2L));
        redis.opsForValue().set("coupon:stock", "1");

        cleaner.cleanAll();

        assertThat(coupons.count()).isZero();
        assertThat(issues.count()).isZero();
        assertThat(blacklist.count()).isZero();
        assertThat(redis.hasKey("coupon:stock")).isFalse();
        Long next = coupons.save(new Coupon("Sale", 1)).getId();
        assertThat(next).isEqualTo(1L);
        assertThat(issues.save(new CouponIssue(next, 1L)).getId()).isEqualTo(1L);
        assertThat(blacklist.save(new Blacklist(2L)).getId()).isEqualTo(1L);
    }
}
