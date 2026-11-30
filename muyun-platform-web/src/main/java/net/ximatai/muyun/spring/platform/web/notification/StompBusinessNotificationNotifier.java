package net.ximatai.muyun.spring.platform.web.notification;

import net.ximatai.muyun.spring.common.i18n.TextReference;
import net.ximatai.muyun.spring.common.i18n.LanguageCatalog;
import net.ximatai.muyun.spring.common.i18n.TextResolver;
import net.ximatai.muyun.spring.common.i18n.TextPresentation;
import net.ximatai.muyun.spring.common.i18n.TextResources;
import java.util.Map;
import java.util.LinkedHashMap;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import net.ximatai.muyun.spring.common.web.RequestTraceContext;
import net.ximatai.muyun.spring.platform.notification.BusinessNotification;
import net.ximatai.muyun.spring.web.realtime.RealtimeDestinations;
import net.ximatai.muyun.spring.web.realtime.RealtimeEnvelope;
import net.ximatai.muyun.spring.web.realtime.RealtimeMessagePublisher;
import net.ximatai.muyun.spring.web.realtime.RealtimeSessionMessagePublisher;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

public class StompBusinessNotificationNotifier implements BusinessNotificationNotifier {
    private static final Logger LOG = LoggerFactory.getLogger(StompBusinessNotificationNotifier.class);
    public static final String MESSAGE_TYPE = "platform.business-notification";

    private final RealtimeMessagePublisher messagePublisher;
    private final Optional<RealtimeSessionMessagePublisher> sessionPublisher;
    private final java.util.function.Supplier<TextResolver> resolvers;
    private final java.util.function.Supplier<LanguageCatalog> catalogs;

    public StompBusinessNotificationNotifier(RealtimeMessagePublisher messagePublisher,
            java.util.function.Supplier<TextResolver> resolvers,
            java.util.function.Supplier<LanguageCatalog> catalogs) {
        this(messagePublisher, Optional.empty(), resolvers, catalogs);
    }

    public StompBusinessNotificationNotifier(RealtimeMessagePublisher messagePublisher,
            RealtimeSessionMessagePublisher sessionPublisher, java.util.function.Supplier<TextResolver> resolvers,
            java.util.function.Supplier<LanguageCatalog> catalogs) {
        this(messagePublisher, Optional.of(sessionPublisher), resolvers, catalogs);
    }

    private StompBusinessNotificationNotifier(RealtimeMessagePublisher messagePublisher,
            Optional<RealtimeSessionMessagePublisher> sessionPublisher, java.util.function.Supplier<TextResolver> resolvers,
            java.util.function.Supplier<LanguageCatalog> catalogs) {
        this.sessionPublisher = sessionPublisher;
        this.messagePublisher = java.util.Objects.requireNonNull(messagePublisher, "messagePublisher");
        this.resolvers = java.util.Objects.requireNonNull(resolvers, "resolvers");
        this.catalogs = java.util.Objects.requireNonNull(catalogs, "catalogs");
    }

    @Override
    public void notifyUser(String userId, BusinessNotification notification) {
        if (userId == null || userId.isBlank() || notification == null) return;
        messagePublisher.sendToUser(userId, RealtimeDestinations.USER_BUSINESS_NOTIFICATIONS, envelope(notification));
    }

    @Override
    public void notifySessions(String userId, List<String> sessionIds, boolean allSessionsEligible,
                                BusinessNotification notification) {
        if (sessionIds.isEmpty() || notification == null) return;
        if (sessionPublisher.isEmpty()) {
            BusinessNotificationNotifier.super.notifySessions(userId, sessionIds, allSessionsEligible, notification);
            return;
        }
        var envelope = envelope(notification);
        for (String sessionId : sessionIds) {
            try {
                sessionPublisher.get().sendToSession(sessionId, RealtimeDestinations.USER_BUSINESS_NOTIFICATIONS, envelope);
            } catch (RuntimeException failure) {
                LOG.debug("Failed to deliver one business notification connection for userId={}", userId, failure);
            }
        }
    }

    private RealtimeEnvelope<WebBusinessNotification> envelope(BusinessNotification notification) {
        var body = WebBusinessNotification.from(notification);
        var resolver = java.util.Objects.requireNonNull(resolvers.get(), "textResolver");
        var catalog = java.util.Objects.requireNonNull(catalogs.get(), "languageCatalog");
        if (!notification.textSources().isEmpty()) {
            var sources = new ArrayList<>(notification.textSources().values());
            notification.messageArgs().values().stream().filter(TextReference.class::isInstance)
                    .map(TextReference.class::cast).forEach(sources::add);
            var prepared = resolver.prepare(sources);
            var resources = new LinkedHashMap<String, TextPresentation>();
            notification.textSources().forEach((slot, source) -> {
                var languages = new LinkedHashMap<String, TextResources.Resolution>();
                for (var language : catalog.languages()) if (language.enabled()) {
                    var arguments = new LinkedHashMap<String, Object>();
                    notification.messageArgs().forEach((key, value) -> arguments.put(key,
                            value instanceof TextReference text ? prepared.resolve(text, Map.of(), language.tag()).text() : value));
                    languages.put(language.tag(), prepared.resolve(source, arguments, language.tag()));
                }
                resources.put(slot, new TextPresentation(source, languages));
            });
            body = body.withTextResources(resources);
        }
        return RealtimeEnvelope.of(MESSAGE_TYPE, RequestTraceContext.currentTraceId().orElse(null), body);
    }
}
