package net.ximatai.muyun.spring.platform.notification;

import java.util.Set;

/** Resolves an authorized recipient selector to eligible account IDs in the effective tenant. */
public interface NotificationAudienceResolver {
    /**
     * Resolves the union of the selected scopes, including users without a login session.
     * The caller owns authorization to use the requested scopes and chooses when to persist the result.
     * A system-wide selector or a tenant ID outside the effective tenant is rejected.
     */
    Set<String> resolve(BusinessNotificationRecipients recipients);
}
