package com.yesung.coupon_race.coupon.domain;

public class OutOfStockException extends RuntimeException {
    public OutOfStockException() {
        super("Coupon is out of stock");
    }
}
