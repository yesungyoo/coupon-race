package com.yesung.coupon_race.coupon.domain;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.*;

class CouponIssueTest {

    @Test
    void recordsIssueDetails() {
        var before = java.time.LocalDateTime.now();
        CouponIssue issue = new CouponIssue(1L, 2L);
        assertThat(issue.getCouponId()).isEqualTo(1L);
        assertThat(issue.getUserId()).isEqualTo(2L);
        assertThat(issue.getIssuedAt()).isBetween(before, java.time.LocalDateTime.now());
    }
}
