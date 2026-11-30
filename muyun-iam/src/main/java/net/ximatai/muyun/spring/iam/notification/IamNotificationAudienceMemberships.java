package net.ximatai.muyun.spring.iam.notification;

import net.ximatai.muyun.database.core.IDatabaseOperations;
import net.ximatai.muyun.spring.common.tenant.ActiveTenantVerifier;
import net.ximatai.muyun.spring.platform.notification.NotificationAudienceMemberships;
import org.springframework.stereotype.Service;

import java.util.Optional;

@Service
public class IamNotificationAudienceMemberships implements NotificationAudienceMemberships {
    private final IamNotificationAudienceQueries queries;

    public IamNotificationAudienceMemberships(IDatabaseOperations<?> database, ActiveTenantVerifier tenants) {
        this.queries = new IamNotificationAudienceQueries(database, tenants);
    }

    @Override
    public Optional<Memberships> forAccount(String userId) {
        return queries.forAccount(userId);
    }
}
