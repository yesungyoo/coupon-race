package com.yesung.coupon_race.coupon.domain;

import jakarta.persistence.*;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

@Entity
@Table(name = "coupons")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class Coupon {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Version
    @Column(nullable = false)
    private Long version;

    @Column(nullable = false)
    private String name;

    @Column(nullable = false)
    private int totalQuantity;

    @Column(nullable = false)
    private int remainingQuantity;

    public Coupon(String name, int totalQuantity) {
        if (totalQuantity < 1) {
            throw new IllegalArgumentException("Total quantity must be positive");
        }
        this.name = name;
        this.totalQuantity = totalQuantity;
        this.remainingQuantity = totalQuantity;
    }

    public void decreaseStock() {
        if (remainingQuantity <= 0) {
            throw new OutOfStockException();
        }
        remainingQuantity--;
    }
}
