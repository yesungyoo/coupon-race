package com.yesung.coupon_race.support;

import org.springframework.data.redis.core.RedisCallback;
import org.springframework.data.redis.core.StringRedisTemplate;

import javax.sql.DataSource;
import java.sql.SQLException;

public record TestDataCleaner(DataSource dataSource, StringRedisTemplate redis) {

    public void cleanDatabase() {
        try (var connection = dataSource.getConnection();
             var statement = connection.createStatement()) {
            statement.execute("SET FOREIGN_KEY_CHECKS = 0");
            try {
                statement.execute("TRUNCATE TABLE coupon_issues");
                statement.execute("TRUNCATE TABLE coupons");
                statement.execute("TRUNCATE TABLE blacklist");
            } finally {
                statement.execute("SET FOREIGN_KEY_CHECKS = 1");
            }
        } catch (SQLException e) {
            throw new IllegalStateException("Failed to reset test tables", e);
        }
    }

    public void cleanRedis() {
        redis.execute((RedisCallback<Void>) connection -> {
            connection.serverCommands().flushDb();
            return null;
        });
    }

    public void cleanAll() {
        cleanDatabase();
        cleanRedis();
    }
}
