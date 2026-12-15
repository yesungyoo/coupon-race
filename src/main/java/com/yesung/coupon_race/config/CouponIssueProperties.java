package com.yesung.coupon_race.config;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

@ConfigurationProperties("coupon.issue")
public record CouponIssueProperties(
        @DefaultValue("pessimistic") Strategy strategy,
        @DefaultValue Optimistic optimistic) {

    public enum Strategy { PESSIMISTIC, OPTIMISTIC, REDIS }

    public record Optimistic(@DefaultValue("3") int maxRetries) {
        public Optimistic {
            if (maxRetries < 0) {
                throw new IllegalArgumentException("coupon.issue.optimistic.max-retries must be non-negative");
            }
        }
    }
}
