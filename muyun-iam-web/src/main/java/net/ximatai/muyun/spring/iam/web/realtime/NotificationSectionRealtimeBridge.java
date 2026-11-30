package net.ximatai.muyun.spring.iam.web.realtime;

import net.ximatai.muyun.spring.common.tenant.TenantContext;
import net.ximatai.muyun.spring.common.web.RequestTraceContext;
import net.ximatai.muyun.spring.iam.user.UserSessionService;
import net.ximatai.muyun.spring.platform.notification.NotificationSectionChanged;
import net.ximatai.muyun.spring.web.realtime.RealtimeDestinations;
import net.ximatai.muyun.spring.web.realtime.RealtimeEnvelope;
import net.ximatai.muyun.spring.web.realtime.RealtimeSessionMessagePublisher;
import net.ximatai.muyun.spring.web.realtime.StompRealtimeSessionMessagePublisher;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.event.EventListener;
import org.springframework.messaging.simp.SimpMessagingTemplate;

import java.util.Objects;

public class NotificationSectionRealtimeBridge {
    private static final Logger LOG = LoggerFactory.getLogger(NotificationSectionRealtimeBridge.class);
    private static final String MESSAGE_TYPE = "platform.notification-section-changed";

    private final RealtimeConnectionRegistry connections;
    private final UserSessionService sessions;
    private final RealtimeSessionMessagePublisher messaging;

    public NotificationSectionRealtimeBridge(RealtimeConnectionRegistry connections, UserSessionService sessions,
                                             SimpMessagingTemplate messaging) {
        this(connections, sessions, new StompRealtimeSessionMessagePublisher(messaging));
    }

    public NotificationSectionRealtimeBridge(RealtimeConnectionRegistry connections, UserSessionService sessions,
                                             RealtimeSessionMessagePublisher messaging) {
        this.connections = Objects.requireNonNull(connections, "connections");
        this.sessions = Objects.requireNonNull(sessions, "sessions");
        this.messaging = Objects.requireNonNull(messaging, "messaging");
    }

    @EventListener
    public void sectionChanged(NotificationSectionChanged change) {
        var payload = new Payload(change.tenantId(), change.sectionKey());
        var envelope = RealtimeEnvelope.of(MESSAGE_TYPE, RequestTraceContext.currentTraceId().orElse(null), payload);
        for (var entry : connections.sessionPrincipals().entrySet()) {
            var principal = entry.getValue();
            String userId = principal.getName();
            if (!change.userIds().contains(userId)
                    || !change.tenantId().equals(principal.currentUser().tenantId())) continue;
            try (var ignored = TenantContext.bypassTenantFilter("notification section session lookup")) {
                var user = sessions.currentUserSnapshot(principal.token());
                if (user.isPresent() && !user.get().passwordChangeRequired()
                        && userId.equals(user.get().userId()) && change.tenantId().equals(user.get().tenantId())) {
                    messaging.sendToSession(entry.getKey(), RealtimeDestinations.NOTIFICATION_SECTION_CHANGES, envelope);
                }
            } catch (RuntimeException failure) {
                LOG.debug("Failed to deliver notification section change for {}", change.sectionKey(), failure);
            }
        }
    }

    private record Payload(String tenantId, String sectionKey) {
    }
}
