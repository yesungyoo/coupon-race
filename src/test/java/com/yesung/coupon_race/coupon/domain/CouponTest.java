package com.yesung.coupon_race.coupon.domain;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.*;

class CouponTest {

    @Test
    void decreasesStockWithoutChangingTotal() {
        Coupon coupon = new Coupon("Sale", 2);
        assertThat(coupon.getRemainingQuantity()).isEqualTo(2);
        coupon.decreaseStock();
        assertThat(coupon.getRemainingQuantity()).isOne();
        coupon.decreaseStock();
        assertThat(coupon.getRemainingQuantity()).isZero();
        assertThat(coupon.getTotalQuantity()).isEqualTo(2);
    }

    @Test
    void rejectsNonPositiveQuantity() {
        assertThatIllegalArgumentException().isThrownBy(() -> new Coupon("Sale", 0));
        assertThatIllegalArgumentException().isThrownBy(() -> new Coupon("Sale", -1));
    }

    @Test
    void cannotDecreaseSoldOutStock() {
        Coupon coupon = new Coupon("Sale", 1);
        coupon.decreaseStock();
        assertThatThrownBy(coupon::decreaseStock).isInstanceOf(OutOfStockException.class);
        assertThat(coupon.getRemainingQuantity()).isZero();
    }
}
