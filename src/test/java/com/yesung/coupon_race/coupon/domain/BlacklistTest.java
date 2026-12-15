package com.yesung.coupon_race.coupon.domain;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.*;

class BlacklistTest {

    @Test
    void storesUserId() {
        assertThat(new Blacklist(2L).getUserId()).isEqualTo(2L);
    }
}
