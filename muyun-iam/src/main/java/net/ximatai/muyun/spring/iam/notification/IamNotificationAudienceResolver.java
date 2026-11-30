package net.ximatai.muyun.spring.iam.notification;

import net.ximatai.muyun.database.core.IDatabaseOperations;
import net.ximatai.muyun.spring.common.tenant.ActiveTenantVerifier;
import net.ximatai.muyun.spring.platform.notification.BusinessNotificationRecipients;
import net.ximatai.muyun.spring.platform.notification.NotificationAudienceResolver;
import org.springframework.stereotype.Service;

import java.util.Set;

@Service
public class IamNotificationAudienceResolver implements NotificationAudienceResolver {
    private final IamNotificationAudienceQueries queries;

    public IamNotificationAudienceResolver(IDatabaseOperations<?> database, ActiveTenantVerifier tenants) {
        this.queries = new IamNotificationAudienceQueries(database, tenants);
    }

    @Override
    public Set<String> resolve(BusinessNotificationRecipients recipients) {
        return queries.resolve(recipients);
    }
}
