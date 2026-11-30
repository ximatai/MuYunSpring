package net.ximatai.muyun.spring.iam.web.realtime;

import net.ximatai.muyun.spring.common.identity.CurrentUser;
import net.ximatai.muyun.spring.common.identity.CurrentUserContext;
import net.ximatai.muyun.spring.common.tenant.TenantContext;
import net.ximatai.muyun.spring.iam.user.UserSessionService;
import net.ximatai.muyun.spring.web.realtime.CurrentUserPrincipal;
import net.ximatai.muyun.spring.platform.notification.BusinessNotification;
import net.ximatai.muyun.spring.platform.notification.BusinessNotificationDelivery;
import net.ximatai.muyun.spring.platform.notification.BusinessNotificationRecipientResolver;
import net.ximatai.muyun.spring.platform.web.notification.BusinessNotificationNotifier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

/** Delivers ephemeral notifications only to users with a live WebSocket connection. */
public class OnlineBusinessNotificationDelivery implements BusinessNotificationDelivery {
    private static final Logger LOGGER = LoggerFactory.getLogger(OnlineBusinessNotificationDelivery.class);

    private final RealtimeConnectionRegistry connectionRegistry;
    private final UserSessionService userSessionService;
    private final BusinessNotificationRecipientResolver recipientResolver;
    private final BusinessNotificationNotifier notifier;

    public OnlineBusinessNotificationDelivery(RealtimeConnectionRegistry connectionRegistry,
                                              UserSessionService userSessionService,
                                              BusinessNotificationRecipientResolver recipientResolver,
                                              BusinessNotificationNotifier notifier) {
        this.connectionRegistry = Objects.requireNonNull(connectionRegistry, "connectionRegistry");
        this.userSessionService = Objects.requireNonNull(userSessionService, "userSessionService");
        this.recipientResolver = Objects.requireNonNull(recipientResolver, "recipientResolver");
        this.notifier = Objects.requireNonNull(notifier, "notifier");
    }

    @Override
    public void deliver(BusinessNotification notification) {
        if (notification != null) deliverOnline(null, List.of(notification));
    }

    @Override
    public void deliverInTenant(String tenantId, BusinessNotification notification) {
        if (notification != null) deliverBatchInTenant(tenantId, List.of(notification));
    }

    @Override
    public void deliverBatchInTenant(String tenantId, List<BusinessNotification> notifications) {
        if (tenantId == null || tenantId.isBlank() || notifications.isEmpty()) return;
        deliverOnline(tenantId, notifications);
    }

    private void deliverOnline(String tenantId, List<BusinessNotification> notifications) {
        boolean fixedRecipients = notifications.stream().allMatch(OnlineBusinessNotificationDelivery::hasOnlyUserIds);
        Map<String, List<BusinessNotification>> cardsByUser = new HashMap<>();
        if (fixedRecipients) {
            for (var card : notifications) {
                for (String userId : card.recipients().userIds()) {
                    cardsByUser.computeIfAbsent(userId, ignored -> new ArrayList<>()).add(card);
                }
            }
            if (cardsByUser.isEmpty()) return;
        }

        Map<String, Integer> observed = new HashMap<>();
        Map<String, Optional<CurrentUser>> snapshots = new HashMap<>();
        Map<CurrentUser, Map<String, CurrentUserPrincipal>> eligible = new LinkedHashMap<>();
        connectionRegistry.sessionPrincipals().forEach((sessionId, principal) -> {
            String userId = principal.getName();
            if (fixedRecipients && !cardsByUser.containsKey(userId)) return;
            if (tenantId == null) observed.merge(userId, 1, Integer::sum);
            else if (principal.currentUser().system() || !tenantId.equals(principal.currentUser().tenantId())) return;

            snapshots.computeIfAbsent(principal.token(), ignored -> currentUser(principal))
                    .filter(user -> !user.passwordChangeRequired() && userId.equals(user.userId()))
                    .filter(user -> Objects.equals(user.tenantId(), principal.currentUser().tenantId()))
                    .filter(user -> tenantId == null || !user.system())
                    .ifPresent(user -> eligible.computeIfAbsent(user, ignored -> new HashMap<>()).put(sessionId, principal));
        });
        eligible.forEach((user, sessions) -> {
            var cards = fixedRecipients ? cardsByUser.get(user.userId()) : notifications;
            for (var card : cards) {
                deliverIfMatched(user, sessions, observed.get(user.userId()), card);
            }
        });
    }

    private static boolean hasOnlyUserIds(BusinessNotification notification) {
        var recipients = notification.recipients();
        return !recipients.systemWide() && recipients.tenantIds().isEmpty() && recipients.organizationIds().isEmpty()
                && recipients.departmentIds().isEmpty() && recipients.positionIds().isEmpty();
    }

    private void deliverIfMatched(CurrentUser user, Map<String, CurrentUserPrincipal> sessions,
                                  Integer observedConnections, BusinessNotification notification) {
        try (CurrentUserContext.Scope ignoredUser = CurrentUserContext.use(user);
             TenantContext.Scope ignoredTenant = tenantScope(user)) {
            if (recipientResolver.matches(user, notification.recipients())) {
                var active = sessions.entrySet().stream()
                        .filter(entry -> connectionRegistry.contains(entry.getKey(), entry.getValue()))
                        .map(Map.Entry::getKey).toList();
                if (active.isEmpty()) return;
                boolean allowUserQueueFallback = observedConnections != null && active.size() == observedConnections;
                notifier.notifySessions(user.userId(), active, allowUserQueueFallback, notification);
            }
        } catch (RuntimeException exception) {
            LOGGER.debug("Failed to deliver business notification: userId={}, notificationCode={}",
                    user.userId(), notification.code(), exception);
        }
    }

    private Optional<CurrentUser> currentUser(CurrentUserPrincipal principal) {
        try (TenantContext.Scope ignored = TenantContext.bypassTenantFilter("business notification recipient lookup")) {
            return userSessionService.currentUserSnapshot(principal.token());
        } catch (RuntimeException failure) {
            LOGGER.debug("Failed to validate business notification session for userId={}", principal.getName(), failure);
            return Optional.empty();
        }
    }

    private TenantContext.Scope tenantScope(CurrentUser user) {
        if (user.system() || user.tenantId() == null || user.tenantId().isBlank()) {
            return TenantContext.system("business notification delivery");
        }
        return TenantContext.use(user.tenantId());
    }
}
