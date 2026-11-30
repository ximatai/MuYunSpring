package net.ximatai.muyun.spring.platform.notification;

import net.ximatai.muyun.spring.common.i18n.TextReference;
import net.ximatai.muyun.spring.common.util.Preconditions;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Safe presentation of a new business arrival. Read business details through the authorized destination. */
public record NotificationArrival(String id, String code, String title, String content,
                                  Instant occurredAt, BusinessNotificationNavigateAction destination,
                                  Instant expiresAt) {
    public NotificationArrival(String id, String code, String title, String content,
                               Instant occurredAt, BusinessNotificationNavigateAction destination) {
        this(id, code, title, content, occurredAt, destination, null);
    }

    public NotificationArrival {
        id = Preconditions.requireText(id, "arrival ID");
        code = Preconditions.requireText(code, "arrival code");
        title = Preconditions.requireText(title, "arrival title");
        content = Preconditions.requireText(content, "arrival content");
    }

    BusinessNotification notification(String sectionKey, Set<String> userIds) {
        var recipients = new BusinessNotificationRecipients(false, null, null, null, null, List.copyOf(userIds));
        var texts = new java.util.LinkedHashMap<String, TextReference>();
        texts.put("title", TextReference.code(code + ".title", title));
        texts.put("content", TextReference.code(code + ".content", content));
        if (destination != null) {
            texts.put("action/" + destination.key() + "/label",
                    TextReference.code("platform.notification.arrival.open", destination.label()));
        }
        return new BusinessNotification(sectionKey + ":" + id, code, title, null, content, true, recipients,
                destination == null ? List.of() : List.of(destination), null, occurredAt, null, expiresAt,
                texts, Map.of(), sectionKey);
    }
}
