package com.watermelon0117.aicraft.config;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Parses the deliberately small duration syntax accepted by the server config.
 */
public final class CooldownDuration {
    private static final Pattern DURATION_PATTERN = Pattern.compile("([1-9][0-9]*)([smhd])");

    private CooldownDuration() {
    }

    public static boolean isValid(Object value) {
        if (!(value instanceof String duration)) {
            return false;
        }

        try {
            parseMillis(duration);
            return true;
        } catch (IllegalArgumentException exception) {
            return false;
        }
    }

    public static long parseMillis(String value) {
        if (value == null) {
            throw invalidDuration(null, null);
        }

        Matcher matcher = DURATION_PATTERN.matcher(value);
        if (!matcher.matches()) {
            throw invalidDuration(value, null);
        }

        try {
            long amount = Long.parseLong(matcher.group(1));
            long unitMillis = switch (matcher.group(2).charAt(0)) {
                case 's' -> 1_000L;
                case 'm' -> 60_000L;
                case 'h' -> 3_600_000L;
                case 'd' -> 86_400_000L;
                default -> throw new IllegalStateException("Validated duration has an unsupported unit");
            };
            return Math.multiplyExact(amount, unitMillis);
        } catch (NumberFormatException | ArithmeticException exception) {
            throw invalidDuration(value, exception);
        }
    }

    private static IllegalArgumentException invalidDuration(String value, Exception cause) {
        String message = "Invalid cooldown duration '" + value
                + "': expected a positive integer followed by s, m, h, or d, within the millisecond range";
        return cause == null ? new IllegalArgumentException(message) : new IllegalArgumentException(message, cause);
    }
}
