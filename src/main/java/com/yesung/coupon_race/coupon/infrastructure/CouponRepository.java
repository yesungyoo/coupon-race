package com.yesung.coupon_race.coupon.infrastructure;

import com.yesung.coupon_race.coupon.domain.Coupon;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Optional;

public interface CouponRepository extends JpaRepository<Coupon, Long> {

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select c from Coupon c where c.id = :couponId")
    Optional<Coupon> findByIdWithLock(@Param("couponId") Long couponId);

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("""
            update Coupon c
               set c.remainingQuantity = c.remainingQuantity - 1,
                   c.version = c.version + 1
             where c.id = :couponId and c.remainingQuantity > 0
            """)
    int decreaseStockIfAvailable(@Param("couponId") Long couponId);
}
