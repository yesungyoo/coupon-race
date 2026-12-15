package com.yesung.coupon_race.coupon.application;

public enum CouponIssueResult {
    SUCCESS,
    OUT_OF_STOCK,
    ALREADY_ISSUED,
    BLACKLISTED,
    RETRY_EXHAUSTED
}
