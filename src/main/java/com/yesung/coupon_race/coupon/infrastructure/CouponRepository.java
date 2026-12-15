package com.yesung.coupon_race.coupon.infrastructure;

import com.yesung.coupon_race.coupon.domain.Coupon;
import org.springframework.data.jpa.repository.JpaRepository;

public interface CouponRepository extends JpaRepository<Coupon, Long> {
}
