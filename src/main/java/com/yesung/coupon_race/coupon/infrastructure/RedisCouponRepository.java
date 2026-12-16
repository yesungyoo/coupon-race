package com.yesung.coupon_race.coupon.infrastructure;

import lombok.RequiredArgsConstructor;
import org.springframework.core.io.ClassPathResource;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;

import java.util.List;
import java.util.Objects;

@RequiredArgsConstructor
public class RedisCouponRepository {
    private static final String BLACKLIST = "coupon:blacklist";
    private static final DefaultRedisScript<Long> ISSUE = script("issue-coupon.lua");
    private static final DefaultRedisScript<Long> COMPENSATE = script("compensate-coupon.lua");

    private final StringRedisTemplate redis;

    private static DefaultRedisScript<Long> script(String name) {
        var script = new DefaultRedisScript<Long>();
        script.setLocation(new ClassPathResource("scripts/" + name));
        script.setResultType(Long.class);
        return script;
    }

    private String stock(Long id) {
        return "coupon:{" + id + "}:stock";
    }

    private String issued(Long id) {
        return "coupon:{" + id + "}:issued";
    }

    public void initialize(Long id, int remaining) {
        redis.opsForValue().setIfAbsent(stock(Objects.requireNonNull(id)), Integer.toString(remaining));
    }

    /** Returns the stock after DECR on success, or a negative rejection code. */
    public long issue(Long id, Long user) {
        return Objects.requireNonNull(redis.execute(ISSUE,
                List.of(stock(id), issued(id), BLACKLIST), user.toString()));
    }

    public void compensate(Long id, Long user, boolean keepIssued) {
        compensate(id, user.toString(), keepIssued ? "1" : "0");
    }

    public void reconcileStock(Long id, Long user, int remaining) {
        compensate(id, user.toString(), "reset", Integer.toString(remaining));
    }

    private void compensate(Long id, String... args) {
        Long result = redis.execute(COMPENSATE, List.of(stock(id), issued(id)), (Object[]) args);
        if (result == null || result < 0) {
            throw new IllegalStateException("Cannot restore Redis stock for coupon " + id);
        }
    }

    public void setBlacklisted(Long user, boolean blocked) {
        if (blocked) {
            redis.opsForSet().add(BLACKLIST, user.toString());
        } else {
            redis.opsForSet().remove(BLACKLIST, user.toString());
        }
    }
}
