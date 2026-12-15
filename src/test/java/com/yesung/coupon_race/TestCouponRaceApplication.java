package com.yesung.coupon_race;

import org.springframework.boot.SpringApplication;

public class TestCouponRaceApplication {

	public static void main(String[] args) {
		SpringApplication.from(CouponRaceApplication::main).with(TestcontainersConfiguration.class).run(args);
	}

}
