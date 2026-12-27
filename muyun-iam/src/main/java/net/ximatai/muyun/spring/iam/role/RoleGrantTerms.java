package net.ximatai.muyun.spring.iam.role;

import net.ximatai.muyun.spring.ability.PlatformAbilityRuntime;
import net.ximatai.muyun.spring.ability.action.BusinessExceptions;
import net.ximatai.muyun.spring.common.i18n.TextReference;

import java.time.Instant;
import java.time.format.DateTimeParseException;
import java.time.temporal.ChronoUnit;

/** Explicit values for a manual assignment. An omitted deadline is permanent. */
public record RoleGrantTerms(Instant expiresAt, String reason) {
    public static final RoleGrantTerms PERMANENT = new RoleGrantTerms(null, null);
    static final int REASON_LIMIT = 240;

    public RoleGrantTerms {
        if (reason != null) {
            reason = reason.strip();
            if (reason.isEmpty()) reason = null;
            else if (reason.length() > REASON_LIMIT || reason.indexOf(0) >= 0) {
                throw BusinessExceptions.warningText("iam.role.invalid-grant-reason",
                        TextReference.code("iam.role.invalid-grant-reason", "授权事由最多 240 个字符，不能包含空字符"));
            }
        }
        if (expiresAt != null) expiresAt = expiresAt.truncatedTo(ChronoUnit.MILLIS);
    }

    /** A malformed deadline must never turn into an unlimited grant. */
    public static RoleGrantTerms requested(String expiresAt, Boolean permanent, String reason) {
        if (Boolean.TRUE.equals(permanent) && expiresAt != null || Boolean.FALSE.equals(permanent) && expiresAt == null) {
            throw invalidDeadline();
        }
        try {
            return new RoleGrantTerms(expiresAt == null ? null : Instant.parse(expiresAt), reason);
        } catch (DateTimeParseException invalid) {
            throw invalidDeadline();
        }
    }

    private static RuntimeException invalidDeadline() {
        return BusinessExceptions.warningText("iam.role.invalid-grant-time",
                TextReference.code("iam.role.invalid-grant-time", "请指定有效的授权截止时间或选择长期有效"));
    }

    boolean matches(RoleGrant grant) {
        return java.util.Objects.equals(grant.getExpiresAt(), expiresAt)
                && java.util.Objects.equals(grant.getReason(), reason);
    }

    void requireValidDeadline() {
        if (expiresAt != null && !expiresAt.isAfter(PlatformAbilityRuntime.timeService().now())) {
            throw BusinessExceptions.warningText("iam.role.invalid-grant-deadline",
                    TextReference.code("iam.role.invalid-grant-deadline", "授权截止时间必须晚于当前时间"));
        }
    }

    void applyTo(RoleGrant grant) {
        requireValidDeadline();
        grant.setExpiresAt(expiresAt);
        grant.setReason(reason);
    }
}
