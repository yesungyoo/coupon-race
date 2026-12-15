package com.yesung.coupon_race.coupon.infrastructure;

import org.springframework.dao.DataIntegrityViolationException;

import java.sql.SQLException;

public final class MySqlErrors {
    private static final int DUPLICATE_ENTRY = 1062;

    private MySqlErrors() {}

    public static boolean isDuplicateKeyViolation(DataIntegrityViolationException error) {
        return error.getMostSpecificCause() instanceof SQLException sql
                && sql.getErrorCode() == DUPLICATE_ENTRY;
    }
}
