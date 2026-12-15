package com.yesung.coupon_race;

import com.yesung.coupon_race.coupon.application.CouponIssueResult;
import com.yesung.coupon_race.coupon.application.CouponIssueService;
import com.yesung.coupon_race.coupon.domain.Coupon;
import com.yesung.coupon_race.coupon.domain.CouponIssue;
import com.yesung.coupon_race.coupon.infrastructure.CouponIssueRepository;
import com.yesung.coupon_race.coupon.infrastructure.CouponRepository;
import com.yesung.coupon_race.support.TestDataCleaner;
import com.zaxxer.hikari.HikariDataSource;
import jakarta.persistence.EntityManagerFactory;
import org.hibernate.engine.spi.SessionFactoryImplementor;
import org.hibernate.event.spi.EventType;
import org.hibernate.event.spi.PostUpdateEventListener;
import org.hibernate.event.spi.PostUpdateEvent;
import org.hibernate.persister.entity.EntityPersister;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.TestInstance;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.TestPropertySource;

import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.concurrent.*;
import java.util.stream.IntStream;

import static com.yesung.coupon_race.coupon.application.CouponIssueResult.*;
import static java.util.concurrent.TimeUnit.SECONDS;
import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest(properties = "spring.datasource.hikari.maximum-pool-size=64")
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@DirtiesContext
@Import(TestcontainersConfiguration.class)
abstract class CouponIssueConcurrencyTest {

    abstract boolean pessimistic();

    private static final int POOL_SIZE = 32;
    private static final int STOCK = 100;
    private static final int TIMEOUT_SECONDS = 120;

    @Autowired CouponIssueService service;
    @Autowired CouponRepository coupons;
    @Autowired CouponIssueRepository issues;
    @Autowired TestDataCleaner cleaner;
    @Autowired EntityManagerFactory entityManagerFactory;
    private final ConcurrentLinkedQueue<Integer> trace = new ConcurrentLinkedQueue<>();
    @Autowired HikariDataSource pool;

    @Test
    void sellsOutWithoutOverselling() throws Exception {
        runScenario(1000, false);
    }

    @Test
    void issuesOnlyOncePerUser() throws Exception {
        runScenario(10, true);
    }

    @BeforeAll
    void observeStockUpdates() {
        var factory = entityManagerFactory.unwrap(SessionFactoryImplementor.class);
        factory.getEventEngine().getListenerRegistry().appendListeners(EventType.POST_UPDATE,
                new PostUpdateEventListener() {
                    @Override
                    public void onPostUpdate(PostUpdateEvent event) {
                        if (event.getEntity() instanceof Coupon coupon) {
                            trace.add(coupon.getRemainingQuantity());
                        }
                    }

                    @Override
                    public boolean requiresPostCommitHandling(EntityPersister persister) {
                        return false;
                    }
                });
    }

    private void runScenario(int requests, boolean sameUser) throws Exception {
        for (int round = 0; round <= 1; round++) {
            cleaner.cleanAll();
            trace.clear();
            long id = coupons.saveAndFlush(new Coupon("Race", STOCK)).getId();
            var time = ZonedDateTime.now(ZoneId.of("Asia/Seoul"));
            Batch batch = execute(id, requests, sameUser);
            int remaining = verify(id, requests, sameUser, batch.responses());
            if (round > 0) {
                var counts = new EnumMap<CouponIssueResult, Integer>(CouponIssueResult.class);
                for (var result : CouponIssueResult.values()) {
                    counts.put(result, 0);
                }
                batch.responses().forEach(response -> counts.merge(response.result(), 1, Integer::sum));
                System.out.printf("RACE %s %s requests=%d ms=%.3f %s remaining=%d pool=%d java=%s%n",
                        time, getClass().getSimpleName(), requests, batch.nanos() / 1_000_000.0,
                        counts, remaining, pool.getMaximumPoolSize(), Runtime.version());
            }
        }
    }

    private Batch execute(long id, int requests, boolean sameUser) throws InterruptedException {
        var ready = new CountDownLatch(requests);
        var start = new CountDownLatch(1);
        var done = new CountDownLatch(requests);
        // All callers must reach the barrier before competing for the fixed worker pool.
        var callers = Executors.newVirtualThreadPerTaskExecutor();
        var workers = Executors.newFixedThreadPool(POOL_SIZE);
        var futures = new ArrayList<Future<Response>>();
        try {
            for (int i = 1; i <= requests; i++) {
                long user = sameUser ? 1L : i;
                futures.add(callers.submit(() -> {
                    try {
                        ready.countDown();
                        if (!start.await(TIMEOUT_SECONDS, SECONDS)) {
                            throw new TimeoutException("Start signal missing");
                        }
                        var call = workers.submit(() -> service.issue(id, user));
                        return new Response(user, call.get(TIMEOUT_SECONDS, SECONDS));
                    } finally {
                        done.countDown();
                    }
                }));
            }
            assertThat(ready.await(TIMEOUT_SECONDS, SECONDS)).as("ready").isTrue();
            long begin = System.nanoTime();
            start.countDown();
            boolean completed = done.await(TIMEOUT_SECONDS, SECONDS);
            long elapsed = System.nanoTime() - begin;
            var responses = new ArrayList<Response>();
            var errors = new AssertionError("Request failures");
            for (var future : futures) {
                try {
                    responses.add(future.get(completed ? 1 : 0, SECONDS));
                } catch (ExecutionException | TimeoutException | CancellationException e) {
                    errors.addSuppressed(e);
                }
            }
            if (errors.getSuppressed().length > 0) {
                throw errors;
            }
            assertThat(completed).as("finished within timeout").isTrue();
            return new Batch(responses, elapsed);
        } finally {
            callers.shutdownNow();
            workers.shutdownNow();
            assertThat(callers.awaitTermination(10, SECONDS)).isTrue();
            assertThat(workers.awaitTermination(10, SECONDS)).isTrue();
        }
    }

    private int verify(long id, int requests, boolean sameUser, List<Response> responses) {
        assertThat(responses).hasSize(requests);
        assertThat(responses).extracting(Response::result)
                .allMatch(result -> result != null && result != BLACKLISTED);
        var winners = responses.stream().filter(r -> r.result() == SUCCESS).map(Response::user).toList();
        assertThat(winners).doesNotHaveDuplicates();
        if (pessimistic()) {
            assertThat(winners).hasSize(sameUser ? 1 : STOCK);
        }

        var history = issues.findAll();
        assertThat(history).hasSizeLessThanOrEqualTo(STOCK);
        assertThat(history).allMatch(issue -> issue.getCouponId() == id);
        assertThat(history).extracting(CouponIssue::getUserId)
                .doesNotHaveDuplicates().containsExactlyInAnyOrderElementsOf(winners);
        int remaining = coupons.findById(id).orElseThrow().getRemainingQuantity();
        assertThat(remaining).isNotNegative();
        assertThat(remaining + history.size()).isEqualTo(STOCK);
        assertThat(trace.stream().sorted().toList())
                .containsExactlyElementsOf(IntStream.range(remaining, STOCK).boxed().toList());
        return remaining;
    }

    private record Response(long user, CouponIssueResult result) {}
    private record Batch(List<Response> responses, long nanos) {}
}

@TestPropertySource(properties = "coupon.issue.strategy=pessimistic")
class PessimisticCouponIssueConcurrencyTest extends CouponIssueConcurrencyTest {
    @Override
    boolean pessimistic() {
        return true;
    }
}

@TestPropertySource(properties = {"coupon.issue.strategy=optimistic", "coupon.issue.optimistic.max-retries=3"})
class OptimisticCouponIssueConcurrencyTest extends CouponIssueConcurrencyTest {
    @Override
    boolean pessimistic() {
        return false;
    }
}
