package net.ximatai.muyun.spring.platform.notification;

import java.time.Instant;

/** A reminder projected only for the current recipient. */
public record RetainedReminderView(String id, int revision, String title, String content, boolean active,
                                   Instant updatedAt, Instant readAt, boolean acknowledgementPending,
                                   Instant acknowledgedAt, RetainedReminderTarget target) {
}
