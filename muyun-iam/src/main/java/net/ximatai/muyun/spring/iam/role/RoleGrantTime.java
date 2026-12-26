package net.ximatai.muyun.spring.iam.role;

import net.ximatai.muyun.spring.ability.PlatformAbilityRuntime;

import java.time.Instant;
import java.util.function.Supplier;

/** Keep repeated role reads inside a single read-only explanation on the same side of a deadline. */
final class RoleGrantTime {
    private static final ThreadLocal<Instant> EXPLANATION_TIME = new ThreadLocal<>();

    private RoleGrantTime() {}

    static Instant now() {
        Instant instant = EXPLANATION_TIME.get();
        return instant == null ? PlatformAbilityRuntime.timeService().now() : instant;
    }

    static <T> T explain(Supplier<T> calculation) {
        if (EXPLANATION_TIME.get() != null) return calculation.get();
        EXPLANATION_TIME.set(PlatformAbilityRuntime.timeService().now());
        try {
            return calculation.get();
        } finally {
            EXPLANATION_TIME.remove();
        }
    }
}
