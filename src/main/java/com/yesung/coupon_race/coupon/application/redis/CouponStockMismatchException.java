package com.yesung.coupon_race.coupon.application.redis;

public class CouponStockMismatchException extends IllegalStateException {
    public CouponStockMismatchException(Long couponId) {
        super("Redis and MySQL stock mismatch for coupon " + couponId);
    }
}
