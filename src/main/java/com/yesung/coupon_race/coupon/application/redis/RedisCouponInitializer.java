package com.yesung.coupon_race.coupon.application.redis;

import com.yesung.coupon_race.coupon.domain.Coupon;
import com.yesung.coupon_race.coupon.infrastructure.RedisCouponRepository;
import lombok.RequiredArgsConstructor;

@RequiredArgsConstructor
public class RedisCouponInitializer {
    private final RedisCouponRepository redis;

    public void initialize(Coupon coupon) {
        redis.initialize(coupon.getId(), coupon.getRemainingQuantity());
    }
}
