package net.ximatai.muyun.spring.platform.web.notification;

import net.ximatai.muyun.spring.platform.notification.BusinessNotification;
import org.slf4j.LoggerFactory;

import java.util.List;

@FunctionalInterface
public interface BusinessNotificationNotifier {
    void notifyUser(String userId, BusinessNotification notification);

    /**
     * Delivers to the validated WebSocket sessions. User-only implementations are called once
     * when the caller permits a user queue and every observed connection for the account was eligible.
     */
    default void notifySessions(String userId, List<String> sessionIds, boolean allSessionsEligible,
                                BusinessNotification notification) {
        if (sessionIds.isEmpty() || notification == null) return;
        if (allSessionsEligible) {
            notifyUser(userId, notification);
        } else {
            LoggerFactory.getLogger(BusinessNotificationNotifier.class).warn(
                    "Business notification notifier {} skipped session-scoped notification {}: implement notifySessions",
                    getClass().getName(), notification.code());
        }
    }
}
