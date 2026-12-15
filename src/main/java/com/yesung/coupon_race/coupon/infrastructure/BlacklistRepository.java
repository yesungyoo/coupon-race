package com.yesung.coupon_race.coupon.infrastructure;

import com.yesung.coupon_race.coupon.domain.Blacklist;
import org.springframework.data.jpa.repository.JpaRepository;

public interface BlacklistRepository extends JpaRepository<Blacklist, Long> {
    boolean existsByUserId(Long userId);

    void deleteByUserId(Long userId);
}
