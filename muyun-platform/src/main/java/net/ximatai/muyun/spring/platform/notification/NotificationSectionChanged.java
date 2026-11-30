package net.ximatai.muyun.spring.platform.notification;

import java.util.Set;

/** Committed change to the authoritative data for a notification section. */
public record NotificationSectionChanged(String tenantId, String sectionKey, Set<String> userIds) {
    public NotificationSectionChanged {
        userIds = Set.copyOf(userIds);
    }
}
