package net.ximatai.muyun.spring.platform.notification;

import net.ximatai.muyun.spring.common.util.Preconditions;

import java.util.Objects;

/**
 * Replaces a source occurrence's current presentation. The source owns the occurrence ID and the
 * monotonically increasing revision. Publish the occurrence's transitions in source order.
 * Repeating a revision or sending an older revision is a no-op. Recipients are resolved on the
 * first accepted update and retained for the life of the occurrence. The optional navigation
 * target is part of the current presentation and can be replaced or cleared with a new revision.
 */
public record RetainedReminderUpdate(String sourceType, String sourceId, int revision,
                                     String title, String content, Change change,
                                     BusinessNotificationRecipients recipients, RetainedReminderTarget target) {
    public RetainedReminderUpdate(String sourceType, String sourceId, int revision, String title,
                                  String content, Change change, BusinessNotificationRecipients recipients) {
        this(sourceType, sourceId, revision, title, content, change, recipients, null);
    }

    public enum Change {
        UPDATE, REQUIRE_ACKNOWLEDGEMENT, RESOLVE, ESCALATE
    }

    public RetainedReminderUpdate {
        sourceType = bounded(sourceType, "reminder source type", 96);
        sourceId = bounded(sourceId, "reminder source occurrence ID", 192);
        title = bounded(title, "reminder title", 256);
        content = Preconditions.requireText(content, "reminder content");
        if (revision < 1) throw new IllegalArgumentException("reminder revision must be positive");
        change = Objects.requireNonNull(change, "reminder change");
        recipients = recipients == null ? BusinessNotificationRecipients.none() : recipients;
    }

    private static String bounded(String value, String name, int maxLength) {
        String text = Preconditions.requireText(value, name);
        if (text.length() > maxLength) throw new IllegalArgumentException(name + " is too long");
        return text;
    }
}
