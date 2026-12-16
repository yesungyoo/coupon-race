package com.yesung.coupon_race;

import com.yesung.coupon_race.coupon.application.CouponIssueService;
import com.yesung.coupon_race.coupon.application.redis.BlacklistSyncService;
import com.yesung.coupon_race.coupon.application.redis.RedisCouponInitializer;
import com.yesung.coupon_race.coupon.application.redis.RedisCouponIssueWorker;
import com.yesung.coupon_race.coupon.domain.Coupon;
import com.yesung.coupon_race.coupon.domain.CouponIssue;
import com.yesung.coupon_race.coupon.infrastructure.BlacklistRepository;
import com.yesung.coupon_race.coupon.infrastructure.CouponIssueRepository;
import com.yesung.coupon_race.coupon.infrastructure.CouponRepository;
import com.yesung.coupon_race.coupon.infrastructure.RedisCouponRepository;
import com.yesung.coupon_race.support.TestDataCleaner;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import static com.yesung.coupon_race.coupon.application.CouponIssueResult.*;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

@SpringBootTest(properties = "coupon.issue.strategy=redis")
@Import(TestcontainersConfiguration.class)
class RedisCouponIssueServiceTest {

    @Autowired CouponIssueService service;
    @Autowired CouponRepository coupons;
    @MockitoSpyBean CouponIssueRepository issues;
    @MockitoSpyBean RedisCouponIssueWorker worker;
    @Autowired BlacklistRepository blacklist;
    @Autowired BlacklistSyncService sync;
    @Autowired RedisCouponInitializer initializer;
    @Autowired RedisCouponRepository scripts;
    @Autowired StringRedisTemplate redis;
    @Autowired TestDataCleaner cleaner;
    @Autowired EntityManager entityManager;

    @BeforeEach
    void reset() {
        cleaner.cleanAll();
    }

    private Coupon create(int stock) {
        Coupon coupon = coupons.saveAndFlush(new Coupon("Sale", stock));
        initializer.initialize(coupon);
        return coupon;
    }

    @Test
    void persistsAndDoesNotResetStockOnReinitialization() {
        Coupon coupon = create(10);
        assertThat(service.issue(coupon.getId(), 1L)).isEqualTo(SUCCESS);
        initializer.initialize(coupon);
        assertState(coupon, 9, "1");
    }

    @Test
    void rejectsAnotherUserWhenSoldOut() {
        Coupon coupon = create(1);
        assertThat(service.issue(coupon.getId(), 1L)).isEqualTo(SUCCESS);
        assertThat(service.issue(coupon.getId(), 2L)).isEqualTo(OUT_OF_STOCK);
        assertState(coupon, 0, "1");
    }

    @Test
    void checksDuplicateBeforeStock() {
        Coupon coupon = create(1);
        assertThat(service.issue(coupon.getId(), 1L)).isEqualTo(SUCCESS);
        assertThat(service.issue(coupon.getId(), 1L)).isEqualTo(ALREADY_ISSUED);
        assertState(coupon, 0, "1");
    }

    @Test
    void syncsBlacklistAndBlocksIssuance() {
        Coupon coupon = create(10);
        sync.add(1L);
        assertThat(blacklist.existsByUserId(1L)).isTrue();
        assertThat(redis.opsForSet().isMember("coupon:blacklist", "1")).isTrue();
        assertThat(service.issue(coupon.getId(), 1L)).isEqualTo(BLACKLISTED);
        assertState(coupon, 10);

        sync.remove(1L);
        assertThat(blacklist.existsByUserId(1L)).isFalse();
        assertThat(redis.opsForSet().isMember("coupon:blacklist", "1")).isFalse();
        assertThat(service.issue(coupon.getId(), 1L)).isEqualTo(SUCCESS);
        assertState(coupon, 9, "1");
    }

    @Test
    void keepsRedisReservationWhenCommitResponseIsLost() {
        Coupon coupon = create(10);
        doAnswer(invocation -> {
            CouponIssue issue = invocation.getArgument(0);
            entityManager.persist(issue);
            entityManager.flush();
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    throw new IllegalStateException("Commit response lost");
                }
            });
            return issue;
        }).when(issues).saveAndFlush(any(CouponIssue.class));

        assertThat(service.issue(coupon.getId(), 1L)).isEqualTo(SUCCESS);
        verify(issues).existsByCouponIdAndUserId(coupon.getId(), 1L);
        assertState(coupon, 9, "1");
    }

    @Test
    void restoresRedisAndPropagatesSaveFailureWhenVerificationAlsoFails() {
        Coupon coupon = create(10);
        Long id = coupon.getId();
        assertThat(service.issue(id, 1L)).isEqualTo(SUCCESS);
        var saveFailure = new IllegalStateException("Insert failed");
        var verificationFailure = new IllegalStateException("Lookup failed");
        doThrow(saveFailure).when(issues).saveAndFlush(any(CouponIssue.class));
        doThrow(verificationFailure).when(worker).isIssued(id, 2L);

        assertThatThrownBy(() -> service.issue(id, 2L)).isSameAs(saveFailure);
        assertThat(saveFailure.getSuppressed()).contains(verificationFailure);
        assertState(coupon, 9, "1");
    }

    @Test
    void rollsBackAndCompensatesOnceOnInsertFailure() {
        Coupon coupon = create(10);
        var failure = new IllegalStateException("Insert failed");
        doThrow(failure).when(issues).saveAndFlush(any(CouponIssue.class));

        assertThatThrownBy(() -> service.issue(coupon.getId(), 1L)).isSameAs(failure);
        assertState(coupon, 10);
        scripts.compensate(coupon.getId(), 1L, false);
        assertState(coupon, 10);
    }

    @Test
    void restoresMissingMembershipOnDatabaseDuplicate() {
        Coupon coupon = create(10);
        assertThat(service.issue(coupon.getId(), 1L)).isEqualTo(SUCCESS);
        redis.delete("coupon:{" + coupon.getId() + "}:issued");
        assertThat(service.issue(coupon.getId(), 1L)).isEqualTo(ALREADY_ISSUED);
        assertState(coupon, 9, "1");
    }

    @Test
    void reconcilesStaleStockInsteadOfRestoringItOnEveryRequest() {
        Coupon coupon = create(1);
        Long id = coupon.getId();
        assertThat(service.issue(id, 1L)).isEqualTo(SUCCESS);
        redis.opsForValue().set("coupon:{" + id + "}:stock", "5");

        assertThat(service.issue(id, 2L)).isEqualTo(OUT_OF_STOCK);
        assertState(coupon, 0, "1");
        assertThat(service.issue(id, 3L)).isEqualTo(OUT_OF_STOCK);
        assertState(coupon, 0, "1");
    }

    @Test
    void missingStockIsNotSoldOut() {
        Coupon coupon = coupons.saveAndFlush(new Coupon("Sale", 10));
        assertThatIllegalStateException().isThrownBy(() -> service.issue(coupon.getId(), 1L))
                .withMessageContaining("not initialized");
        assertThat(issues.count()).isZero();
    }

    private void assertState(Coupon original, int remaining, String... users) {
        Long id = original.getId();
        Coupon current = coupons.findById(id).orElseThrow();
        assertThat(current.getRemainingQuantity()).isEqualTo(remaining);
        assertThat(current.getVersion()).isEqualTo(original.getVersion() + users.length);
        assertThat(issues.countByCouponId(id)).isEqualTo(users.length);
        for (String user : users) {
            assertThat(issues.existsByCouponIdAndUserId(id, Long.valueOf(user))).isTrue();
        }
        String prefix = "coupon:{" + id + "}:";
        assertThat(redis.opsForValue().get(prefix + "stock")).isEqualTo(Integer.toString(remaining));
        assertThat(redis.opsForSet().members(prefix + "issued")).containsExactlyInAnyOrder(users);
    }
}
