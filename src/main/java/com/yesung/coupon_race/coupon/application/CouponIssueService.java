package com.yesung.coupon_race.coupon.application;

public interface CouponIssueService {
    CouponIssueResult issue(Long couponId, Long userId);
}
