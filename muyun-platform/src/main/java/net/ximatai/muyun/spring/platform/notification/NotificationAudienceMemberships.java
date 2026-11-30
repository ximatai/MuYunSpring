package net.ximatai.muyun.spring.platform.notification;

import java.util.Optional;
import java.util.Set;

/** The current audience dimensions of one account in the effective tenant. */
@FunctionalInterface
public interface NotificationAudienceMemberships {
    /** An empty result indicates that the account is ineligible or outside the tenant. */
    Optional<Memberships> forAccount(String userId);

    record Memberships(Set<String> organizationIds, Set<String> departmentIds, Set<String> positionIds) {
        public Memberships {
            organizationIds = Set.copyOf(organizationIds);
            departmentIds = Set.copyOf(departmentIds);
            positionIds = Set.copyOf(positionIds);
        }
    }
}
