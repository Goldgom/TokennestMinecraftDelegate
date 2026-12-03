package top.goldgom.aibotassist;

import java.net.http.HttpHeaders;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;

/** Retry timing for one upstream model generation, shared by the client and server. */
public final class ModelRetry {
    private static final long[] DELAYS_MS = {1_000, 2_000, 4_000, 8_000, 12_000};
    private static final long MAX_RETRY_AFTER_MS = 60_000;
    public static final int MAX_ATTEMPTS = DELAYS_MS.length + 1;
    public static final long STOP = -1;

    private ModelRetry() {}

    public static long delayAfter(int attempt, long retryAfterMs) {
        if (attempt >= MAX_ATTEMPTS || retryAfterMs > MAX_RETRY_AFTER_MS) return STOP;
        return Math.max(DELAYS_MS[attempt - 1], retryAfterMs);
    }

    public static boolean isTransientStatus(int status) {
        return switch (status) {
            case 408, 409, 425, 429 -> true;
            case 501, 505, 511 -> false;
            default -> status >= 500 && status < 600;
        };
    }

    public static long retryAfterMs(HttpHeaders headers) {
        String value = headers.firstValue("Retry-After").orElse("").strip();
        if (value.isEmpty()) return 0;
        if (value.chars().allMatch(c -> c >= '0' && c <= '9')) {
            try {
                return 1_000 * Math.min(Long.parseLong(value), MAX_RETRY_AFTER_MS / 1_000 + 1);
            } catch (NumberFormatException tooLarge) {
                return MAX_RETRY_AFTER_MS + 1;
            }
        }
        try {
            long targetMs = ZonedDateTime.parse(value, DateTimeFormatter.RFC_1123_DATE_TIME).toInstant().toEpochMilli();
            return Math.max(0, targetMs - System.currentTimeMillis());
        } catch (DateTimeParseException invalid) {
            return 0;
        }
    }
}
