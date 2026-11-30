package net.ximatai.muyun.spring.platform.notification;

import org.slf4j.LoggerFactory;

import java.util.List;

/** Internal delivery boundary so transport and recipient lookup remain replaceable. */
public interface BusinessNotificationDelivery {
    void deliver(BusinessNotification notification);

    /** Scoped deliveries require a transport that validates each connection against the tenant. */
    default void deliverInTenant(String tenantId, BusinessNotification notification) {
        if (notification == null) return;
        LoggerFactory.getLogger(BusinessNotificationDelivery.class).warn(
                "Business notification delivery {} skipped scoped notification {}: implement deliverInTenant",
                getClass().getName(), notification.code());
    }

    /** Sends one committed group to a tenant. Existing scoped implementations can deliver card by card. */
    default void deliverBatchInTenant(String tenantId, List<BusinessNotification> notifications) {
        for (var notification : notifications) {
            try {
                deliverInTenant(tenantId, notification);
            } catch (RuntimeException failure) {
                LoggerFactory.getLogger(BusinessNotificationDelivery.class).warn(
                        "Failed to deliver scoped business notification {}", notification.code(), failure);
            }
        }
    }
}
