package com.yesung.coupon_race.config;

import com.yesung.coupon_race.coupon.application.optimistic.OptimisticCouponIssueService;
import com.yesung.coupon_race.coupon.application.optimistic.OptimisticCouponIssueWorker;
import com.yesung.coupon_race.coupon.application.pessimistic.PessimisticCouponIssueService;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;

@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(CouponIssueProperties.class)
public class CouponIssueConfig {

    @Configuration(proxyBeanMethods = false)
    @ConditionalOnProperty(name = "coupon.issue.strategy", havingValue = "pessimistic", matchIfMissing = true)
    @Import(PessimisticCouponIssueService.class)
    static class Pessimistic {}

    @Configuration(proxyBeanMethods = false)
    @ConditionalOnProperty(name = "coupon.issue.strategy", havingValue = "optimistic")
    @Import({OptimisticCouponIssueService.class, OptimisticCouponIssueWorker.class})
    static class Optimistic {}
}
