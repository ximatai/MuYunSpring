package net.ximatai.muyun.spring.platform.announcement;

import net.ximatai.muyun.spring.platform.notification.BusinessNotificationRecipients;

import java.util.List;
import java.util.Objects;
import java.util.stream.Stream;

/** Tenant-relative audience. Selected dimensions form a union. */
public record AnnouncementAudience(
        boolean everyone,
        List<String> organizationIds,
        List<String> departmentIds,
        List<String> positionIds,
        List<String> userIds
) {
    public AnnouncementAudience {
        organizationIds = normalized(organizationIds);
        departmentIds = normalized(departmentIds);
        positionIds = normalized(positionIds);
        userIds = normalized(userIds);
    }

    boolean empty() {
        return !everyone && organizationIds.isEmpty() && departmentIds.isEmpty()
                && positionIds.isEmpty() && userIds.isEmpty();
    }

    BusinessNotificationRecipients recipients(String tenantId) {
        return new BusinessNotificationRecipients(false, everyone ? List.of(tenantId) : List.of(),
                organizationIds, departmentIds, positionIds, userIds);
    }

    static AnnouncementAudience users(String userId) {
        return new AnnouncementAudience(false, List.of(), List.of(), List.of(), List.of(userId));
    }

    private static List<String> normalized(List<String> ids) {
        return ids == null ? List.of()
                : ids.stream().filter(Objects::nonNull).map(String::strip).filter(id -> !id.isEmpty()).distinct().toList();
    }

    boolean exceedsLimits() {
        return Stream.of(organizationIds, departmentIds, positionIds, userIds)
                .anyMatch(ids -> ids.size() > 1000 || ids.stream().anyMatch(id -> id.length() > 64));
    }
}
