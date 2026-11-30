package net.ximatai.muyun.spring.platform.web.realtime;

import net.ximatai.muyun.spring.web.realtime.*;

import com.fasterxml.jackson.databind.JsonNode;
import net.ximatai.muyun.spring.ability.action.CommittedChangeSet;
import net.ximatai.muyun.spring.ability.action.DataChange;
import net.ximatai.muyun.spring.platform.web.PlatformRecordActionAvailability;
import net.ximatai.muyun.spring.platform.web.PlatformRecordActionAvailabilityService;
import net.ximatai.muyun.spring.common.identity.CurrentUser;
import net.ximatai.muyun.spring.common.i18n.LanguageCatalog;
import net.ximatai.muyun.spring.common.i18n.TextResolver;
import net.ximatai.muyun.spring.common.i18n.TextResources;
import net.ximatai.muyun.spring.common.identity.CurrentUserContext;
import net.ximatai.muyun.spring.iam.user.UserSessionLifecycleEvent;
import net.ximatai.muyun.spring.iam.user.UserSessionService;
import net.ximatai.muyun.spring.platform.notification.BusinessNotification;
import net.ximatai.muyun.spring.platform.notification.BusinessNotificationDelivery;
import net.ximatai.muyun.spring.platform.notification.BusinessNotificationRecipients;
import net.ximatai.muyun.spring.platform.notification.DefaultBusinessNotificationRecipientResolver;
import net.ximatai.muyun.spring.platform.notification.NotificationSectionChanged;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.SpringBootConfiguration;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.messaging.converter.MappingJackson2MessageConverter;
import org.springframework.messaging.simp.stomp.StompFrameHandler;
import org.springframework.messaging.simp.stomp.StompHeaders;
import org.springframework.messaging.simp.stomp.StompSession;
import org.springframework.messaging.simp.stomp.StompSessionHandlerAdapter;
import org.springframework.messaging.simp.user.SimpUserRegistry;
import org.springframework.messaging.simp.user.SimpSubscription;
import org.springframework.messaging.simp.user.UserDestinationResolver;
import org.springframework.messaging.simp.SimpMessageHeaderAccessor;
import org.springframework.messaging.simp.SimpMessageType;
import org.springframework.messaging.simp.broker.SimpleBrokerMessageHandler;
import org.springframework.messaging.support.MessageBuilder;
import org.springframework.web.socket.client.standard.StandardWebSocketClient;
import org.springframework.web.socket.WebSocketHttpHeaders;
import org.springframework.web.socket.messaging.WebSocketStompClient;

import java.lang.reflect.Type;
import java.time.Duration;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

@SpringBootTest(
        classes = RealtimeWebSocketIT.TestApplication.class,
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = "server.servlet.context-path=/api"
)
class RealtimeWebSocketIT {
    private static final Duration TIMEOUT = Duration.ofSeconds(5);

    @LocalServerPort
    private int port;

    @Autowired
    private DataChangeRealtimePublisher dataChangeRealtimePublisher;

    @Autowired
    private ApplicationEventPublisher applicationEventPublisher;

    @Autowired
    private UserSessionService userSessionService;

    @Autowired
    private BusinessNotificationDelivery businessNotificationDelivery;

    @Autowired
    private PlatformRecordActionAvailabilityService actionAvailabilityService;

    @org.springframework.test.context.bean.override.mockito.MockitoBean
    private net.ximatai.muyun.spring.platform.web.PlatformModuleRuntimeContextService runtimeContexts;

    @Autowired
    private SimpUserRegistry userRegistry;

    @Autowired
    private UserDestinationResolver userDestinationResolver;

    @Autowired
    private SimpleBrokerMessageHandler broker;

    @SpringBootConfiguration
    @EnableAutoConfiguration(excludeName = {
            "org.springframework.boot.jdbc.autoconfigure.DataSourceAutoConfiguration",
            "org.springframework.boot.jdbc.autoconfigure.JdbcTemplateAutoConfiguration",
            "org.springframework.boot.transaction.autoconfigure.TransactionAutoConfiguration",
            "net.ximatai.muyun.database.spring.boot.MuYunDatabaseAutoConfiguration"
    })
    @Import({DefaultBusinessNotificationRecipientResolver.class,
            net.ximatai.muyun.spring.iam.web.realtime.MuYunSpringRealtimeConfiguration.class})
    static class TestApplication {
        @Bean
        UserSessionService userSessionService() {
            return mock(UserSessionService.class);
        }

        @Bean
        LanguageCatalog languageCatalog() {
            return LanguageCatalog.load(getClass().getClassLoader(), "zh-CN");
        }

        @Bean
        TextResolver textResolver(LanguageCatalog catalog) {
            return new TextResources(catalog, java.util.Map.of());
        }

        @Bean
        PlatformRecordActionAvailabilityService actionAvailabilityService() {
            return mock(PlatformRecordActionAvailabilityService.class);
        }
    }

    @Test
    void shouldSendSectionHintsOnlyToSelectedActiveUsersInTheEventTenant() throws Exception {
        var recipient = CurrentUser.tenantUser("section-user", "Recipient", "tenant-a");
        var unselected = CurrentUser.tenantUser("section-other", "Unselected", "tenant-a");
        var foreign = CurrentUser.tenantUser("section-foreign", "Foreign", "tenant-b");
        var principals = java.util.Map.of("active-a", recipient, "active-b", recipient, "expired", recipient,
                "unselected", unselected, "foreign", foreign);
        principals.forEach((token, user) -> {
            when(userSessionService.currentUser(token)).thenReturn(Optional.of(user));
            when(userSessionService.currentSessionId(token)).thenReturn(Optional.of(token + "-session"));
            when(userSessionService.currentUserSnapshot(token)).thenReturn(
                    token.equals("expired") ? Optional.empty() : Optional.of(user));
        });
        var client = stompClient();
        var connections = new java.util.ArrayList<StompSession>();
        var queues = new java.util.LinkedHashMap<String, BlockingQueue<JsonNode>>();
        String destination = "/user" + RealtimeDestinations.NOTIFICATION_SECTION_CHANGES.destination();
        try {
            for (String token : principals.keySet()) {
                var session = connect(client, token);
                connections.add(session);
                var queue = new LinkedBlockingQueue<JsonNode>();
                queues.put(token, queue);
                session.subscribe(destination, frameHandler(queue));
            }
            awaitServerSubscriptions(destination, principals.size());

            applicationEventPublisher.publishEvent(new NotificationSectionChanged("tenant-a", "sales.alerts",
                    Set.of(recipient.userId(), foreign.userId(), "offline")));

            var hint = queues.get("active-a").poll(TIMEOUT.toMillis(), TimeUnit.MILLISECONDS);
            assertThat(hint).isNotNull();
            assertThat(queues.get("active-b").poll(TIMEOUT.toMillis(), TimeUnit.MILLISECONDS)).isEqualTo(hint);
            assertThat(hint.path("type").asText()).isEqualTo("platform.notification-section-changed");
            var payload = hint.path("payload");
            assertThat(payload.size()).isEqualTo(2);
            assertThat(payload.path("tenantId").asText()).isEqualTo("tenant-a");
            assertThat(payload.path("sectionKey").asText()).isEqualTo("sales.alerts");
            for (var queue : queues.values()) {
                assertThat(queue.poll(150, TimeUnit.MILLISECONDS)).isNull();
            }
        } finally {
            connections.forEach(session -> { if (session.isConnected()) session.disconnect(); });
            client.stop();
        }
    }

    @Test
    void shouldDeliverTheBusinessCardToBothValidSessionsAndExcludeAStillSubscribedExpiredSession() throws Exception {
        var recipient = CurrentUser.tenantUser("card-user", "Recipient", "tenant-a");
        var other = CurrentUser.tenantUser("card-other", "Other", "tenant-a");
        var foreign = CurrentUser.tenantUser(recipient.userId(), "Foreign", "tenant-b");
        var principals = java.util.Map.of("card-active-a", recipient, "card-active-b", recipient,
                "card-expired", recipient, "card-other", other, "card-foreign", foreign);
        principals.forEach((token, user) -> {
            when(userSessionService.currentUser(token)).thenReturn(Optional.of(user));
            when(userSessionService.currentSessionId(token)).thenReturn(Optional.of(token + "-session"));
            when(userSessionService.currentUserSnapshot(token)).thenReturn(
                    token.equals("card-expired") ? Optional.empty() : Optional.of(user));
        });
        var client = stompClient();
        var connections = new java.util.ArrayList<StompSession>();
        var queues = new java.util.LinkedHashMap<String, BlockingQueue<JsonNode>>();
        String destination = "/user" + RealtimeDestinations.USER_BUSINESS_NOTIFICATIONS.destination();
        try {
            for (String token : principals.keySet()) {
                var session = connect(client, token);
                connections.add(session);
                var queue = new LinkedBlockingQueue<JsonNode>();
                queues.put(token, queue);
                session.subscribe(destination, frameHandler(queue));
            }
            awaitServerSubscriptions(destination, principals.size());
            var selected = new BusinessNotificationRecipients(false, null, null, null, null, List.of(recipient.userId()));
            businessNotificationDelivery.deliverBatchInTenant("tenant-a", List.of(new BusinessNotification(
                    "card", "test.card", "Card", null, "Card body", true, selected, List.of(),
                    null, null, null, null, java.util.Map.of(), java.util.Map.of(), "test.pending"),
                    new BusinessNotification("card-two", "test.card", "Card two", null,
                            "Second card body", true, selected, List.of())));

            var firstClient = List.of(
                    receive(queues.get("card-active-a")), receive(queues.get("card-active-a")));
            var secondClient = List.of(
                    receive(queues.get("card-active-b")), receive(queues.get("card-active-b")));
            assertThat(secondClient).containsExactlyInAnyOrderElementsOf(firstClient);
            assertThat(firstClient).extracting(card -> card.path("payload").path("id").asText())
                    .containsExactlyInAnyOrder("card", "card-two");
            var card = firstClient.stream()
                    .filter(message -> message.path("payload").path("id").asText().equals("card"))
                    .findFirst().orElseThrow();
            assertThat(card.path("type").asText()).isEqualTo("platform.business-notification");
            assertThat(card.path("payload").path("content").asText()).isEqualTo("Card body");
            assertThat(card.path("payload").path("sectionKey").asText()).isEqualTo("test.pending");
            assertThat(card.path("payload").has("recipients")).isFalse();
            assertThat(queues.get("card-expired").poll(150, TimeUnit.MILLISECONDS)).isNull();
            assertThat(queues.get("card-other").poll(150, TimeUnit.MILLISECONDS)).isNull();
            assertThat(queues.get("card-foreign").poll(150, TimeUnit.MILLISECONDS)).isNull();

            when(userSessionService.currentUser("card-reconnected")).thenReturn(Optional.of(recipient));
            when(userSessionService.currentSessionId("card-reconnected")).thenReturn(Optional.of("card-resumed"));
            when(userSessionService.currentUserSnapshot("card-reconnected")).thenReturn(Optional.of(recipient));
            var reconnected = connect(client, "card-reconnected");
            connections.add(reconnected);
            var inbox = new LinkedBlockingQueue<JsonNode>();
            reconnected.subscribe(destination, frameHandler(inbox));
            awaitServerSubscriptions(destination, principals.size() + 1);
            assertThat(inbox.poll(150, TimeUnit.MILLISECONDS)).isNull();
            when(userSessionService.currentUserSnapshot("card-reconnected")).thenReturn(Optional.empty());

            when(userSessionService.currentUserSnapshot("card-active-a")).thenReturn(Optional.empty());
            when(userSessionService.currentUserSnapshot("card-active-b")).thenReturn(Optional.empty());
            businessNotificationDelivery.deliverInTenant("tenant-a", new BusinessNotification("card-later", "test.card", "Card", null,
                    "Should not arrive", true, selected, List.of()));
            for (var queue : queues.values()) assertThat(queue.poll(100, TimeUnit.MILLISECONDS)).isNull();
        } finally {
            connections.forEach(session -> { if (session.isConnected()) session.disconnect(); });
            client.stop();
        }
    }

    private static JsonNode receive(BlockingQueue<JsonNode> queue) throws InterruptedException {
        var message = queue.poll(TIMEOUT.toMillis(), TimeUnit.MILLISECONDS);
        assertThat(message).isNotNull();
        return message;
    }

    @Test
    void shouldFanOutOnlyAuthorizedCollectionHintsThroughRealUserQueues() throws Exception {
        var source = CurrentUser.tenantUser("fan-source", "Source", "tenant-a");
        var viewer = CurrentUser.tenantUser("fan-viewer", "Viewer", "tenant-a");
        var denied = CurrentUser.tenantUser("fan-denied", "Denied", "tenant-a");
        var foreign = CurrentUser.tenantUser("fan-foreign", "Foreign", "tenant-b");
        var permission = new java.util.concurrent.atomic.AtomicBoolean(true);
        when(runtimeContexts.context("sales.order")).thenAnswer(invocation -> {
            var context = mock(net.ximatai.muyun.spring.platform.web.PlatformModuleRuntimeContext.class);
            var query = mock(net.ximatai.muyun.spring.platform.web.PlatformModuleRuntimeAction.class);
            when(query.actionCode()).thenReturn("query");
            when(query.authorized()).thenReturn(permission.get() && CurrentUserContext.currentUser().orElseThrow().equals(viewer));
            when(context.actions()).thenReturn(List.of(query)); return context;
        });
        for (var user : List.of(source, viewer, denied, foreign)) {
            when(userSessionService.currentUser(user.userId())).thenReturn(Optional.of(user));
            when(userSessionService.currentUserSnapshot(user.userId())).thenReturn(Optional.of(user));
            when(userSessionService.currentSessionId(user.userId())).thenReturn(Optional.of(user.userId() + "-session"));
        }
        var client = stompClient(); var connected = new java.util.ArrayList<StompSession>();
        var queues = new java.util.LinkedHashMap<String, BlockingQueue<JsonNode>>();
        try {
            for (var user : List.of(source, viewer, denied, foreign)) {
                var session = connect(client, user.userId()); connected.add(session);
                var queue = new LinkedBlockingQueue<JsonNode>(); queues.put(user.userId(), queue);
                session.subscribe(userDataChangeDestination(), frameHandler(queue));
            }
            awaitServerSubscriptions(userDataChangeDestination(), 4);
            try (var user = CurrentUserContext.use(source); var tenant = net.ximatai.muyun.spring.common.tenant.TenantContext.use("tenant-a")) {
                dataChangeRealtimePublisher.publish(new CommittedChangeSet("fan-one", List.of(DataChange.recordUpdated("sales.order", "private-id"))));
                var hint = queues.get(viewer.userId()).poll(TIMEOUT.toMillis(), TimeUnit.MILLISECONDS);
                assertThat(hint).isNotNull();
                var change = hint.path("payload").path("changes").get(0);
                assertThat(change.path("type").asText()).isEqualTo("collection-changed");
                assertThat(change.path("recordId").isNull() || change.path("recordId").isMissingNode()).isTrue();
                assertThat(queues.get(denied.userId()).poll(100, TimeUnit.MILLISECONDS)).isNull();
                assertThat(queues.get(foreign.userId()).poll(100, TimeUnit.MILLISECONDS)).isNull();
                permission.set(false);
                dataChangeRealtimePublisher.publish(new CommittedChangeSet("fan-two", List.of(DataChange.recordDeleted("sales.order", "private-id"))));
                assertThat(queues.get(viewer.userId()).poll(200, TimeUnit.MILLISECONDS)).isNull();
            }
        } finally {
            connected.forEach(session -> { if (session.isConnected()) session.disconnect(); }); client.stop();
        }
    }

    @Test
    @SuppressWarnings("removal")
    void shouldDeliverDataChangeEnvelopeOnlyToCurrentUserQueue() throws Exception {
        when(userSessionService.currentUser("token-1"))
                .thenReturn(Optional.of(CurrentUser.tenantUser("user-1", "User 1", "tenant-a")));
        when(userSessionService.currentUser("token-2"))
                .thenReturn(Optional.of(CurrentUser.tenantUser("user-2", "User 2", "tenant-b")));
        when(userSessionService.currentSessionId("token-1")).thenReturn(Optional.of("session-1"));
        when(userSessionService.currentSessionId("token-2")).thenReturn(Optional.of("session-2"));
        WebSocketStompClient stompClient = stompClient();
        BlockingQueue<JsonNode> user1Messages = new LinkedBlockingQueue<>();
        BlockingQueue<JsonNode> user2Messages = new LinkedBlockingQueue<>();

        StompSession user1Session = connect(stompClient, "token-1");
        StompSession user2Session = connect(stompClient, "token-2");
        try {
            user1Session.subscribe(userDataChangeDestination(), frameHandler(user1Messages));
            user2Session.subscribe(userDataChangeDestination(), frameHandler(user2Messages));
            awaitServerSubscriptions(userDataChangeDestination(), 2);

            try (CurrentUserContext.Scope ignored = CurrentUserContext.use(
                    CurrentUser.tenantUser("user-1", "User 1", "tenant-a"))) {
                dataChangeRealtimePublisher.publish(new CommittedChangeSet("change-set-1",
                        List.of(DataChange.recordUpdated("iam.employee", "employee-1"))));
            }

            JsonNode envelope = user1Messages.poll(TIMEOUT.toMillis(), TimeUnit.MILLISECONDS);
            assertThat(envelope).isNotNull();
            assertThat(envelope.path("type").asText()).isEqualTo(StompDataChangeRealtimePublisher.MESSAGE_TYPE);
            assertThat(envelope.path("payload").path("changeSetId").asText()).isEqualTo("change-set-1");
            assertThat(envelope.path("payload").path("changes").get(0).path("moduleAlias").asText())
                    .isEqualTo("iam.employee");
            assertThat(user2Messages.poll(300, TimeUnit.MILLISECONDS)).isNull();
        } finally {
            if (user1Session.isConnected()) {
                user1Session.disconnect();
            }
            if (user2Session.isConnected()) {
                user2Session.disconnect();
            }
            stompClient.stop();
        }
    }

    @Test
    @SuppressWarnings("removal")
    void shouldDeliverDataChangeEnvelopeToEverySessionOfSameUser() throws Exception {
        CurrentUser admin = CurrentUser.systemUser("admin-1", "Admin");
        when(userSessionService.currentUser("token-admin-a")).thenReturn(Optional.of(admin));
        when(userSessionService.currentUser("token-admin-b")).thenReturn(Optional.of(admin));
        when(userSessionService.currentSessionId("token-admin-a")).thenReturn(Optional.of("admin-session-a"));
        when(userSessionService.currentSessionId("token-admin-b")).thenReturn(Optional.of("admin-session-b"));
        WebSocketStompClient stompClient = stompClient();
        BlockingQueue<JsonNode> adminAMessages = new LinkedBlockingQueue<>();
        BlockingQueue<JsonNode> adminBMessages = new LinkedBlockingQueue<>();

        StompSession adminASession = connect(stompClient, "token-admin-a");
        StompSession adminBSession = connect(stompClient, "token-admin-b");
        try {
            adminASession.subscribe(userDataChangeDestination(), frameHandler(adminAMessages));
            adminBSession.subscribe(userDataChangeDestination(), frameHandler(adminBMessages));
            awaitServerSubscriptions(userDataChangeDestination(), 2);

            try (CurrentUserContext.Scope ignored = CurrentUserContext.use(admin)) {
                dataChangeRealtimePublisher.publish(new CommittedChangeSet("change-set-1",
                        List.of(DataChange.recordUpdated("iam.employee", "employee-1"))));
            }

            assertDataChangeEnvelope(adminAMessages.poll(TIMEOUT.toMillis(), TimeUnit.MILLISECONDS),
                    "change-set-1", "iam.employee", "employee-1");
            assertDataChangeEnvelope(adminBMessages.poll(TIMEOUT.toMillis(), TimeUnit.MILLISECONDS),
                    "change-set-1", "iam.employee", "employee-1");
        } finally {
            if (adminASession.isConnected()) {
                adminASession.disconnect();
            }
            if (adminBSession.isConnected()) {
                adminBSession.disconnect();
            }
            stompClient.stop();
        }
    }

    @Test
    @SuppressWarnings("removal")
    void shouldPublishUserSessionLifecycleEventToConnectedAuthorizedUser() throws Exception {
        CurrentUser admin = CurrentUser.systemUser("platform.user.super_admin", "Admin");
        when(userSessionService.currentUser("token-admin")).thenReturn(Optional.of(admin));
        when(userSessionService.currentSessionId("token-admin")).thenReturn(Optional.of("admin-session"));
        when(userSessionService.currentUserSnapshot("token-admin")).thenReturn(Optional.of(admin));
        when(actionAvailabilityService.recordActions("iam.user", "user-1")).thenReturn(
                new PlatformRecordActionAvailability("user-1",
                        List.of(new PlatformRecordActionAvailability.Action("sessions", true, null))));
        WebSocketStompClient stompClient = stompClient();
        BlockingQueue<JsonNode> messages = new LinkedBlockingQueue<>();

        StompSession adminSession = connect(stompClient, "token-admin");
        try {
            adminSession.subscribe(userBusinessEventDestination(), frameHandler(messages));
            awaitServerSubscriptions(userBusinessEventDestination(), 1);

            applicationEventPublisher.publishEvent(UserSessionLifecycleEvent.loggedIn("user-1", "session-1"));

            JsonNode envelope = messages.poll(TIMEOUT.toMillis(), TimeUnit.MILLISECONDS);
            assertThat(envelope).isNotNull();
            assertThat(envelope.path("type").asText()).isEqualTo(StompBusinessRealtimeNotifier.MESSAGE_TYPE);
            assertThat(envelope.path("payload").path("type").asText())
                    .isEqualTo("iam.user.session.collectionChanged");
            assertThat(envelope.path("payload").path("recordId").asText()).isEqualTo("user-1");
            assertThat(envelope.path("payload").path("reason").asText()).isEqualTo("LOGGED_IN");
        } finally {
            if (adminSession.isConnected()) {
                adminSession.disconnect();
            }
            stompClient.stop();
        }
    }

    @Test
    @SuppressWarnings("removal")
    void shouldPublishPresenceLifecycleEventsThroughStompConnection() throws Exception {
        CurrentUser admin = CurrentUser.systemUser("platform.user.super_admin", "Admin");
        CurrentUser user = CurrentUser.tenantUser("user-1", "User 1", "tenant-a");
        when(userSessionService.currentUser("token-admin")).thenReturn(Optional.of(admin));
        when(userSessionService.currentSessionId("token-admin")).thenReturn(Optional.of("admin-session"));
        when(userSessionService.currentUserSnapshot("token-admin")).thenReturn(Optional.of(admin));
        when(userSessionService.currentUser("token-user")).thenReturn(Optional.of(user));
        when(userSessionService.currentSessionId("token-user")).thenReturn(Optional.of("user-session-1"));
        when(actionAvailabilityService.recordActions("iam.user", "user-1")).thenReturn(
                new PlatformRecordActionAvailability("user-1",
                        List.of(new PlatformRecordActionAvailability.Action("sessions", true, null))));
        WebSocketStompClient stompClient = stompClient();
        BlockingQueue<JsonNode> messages = new LinkedBlockingQueue<>();

        StompSession adminSession = connect(stompClient, "token-admin");
        StompSession userSession = null;
        try {
            adminSession.subscribe(userBusinessEventDestination(), frameHandler(messages));
            awaitServerSubscriptions(userBusinessEventDestination(), 1);

            userSession = connect(stompClient, "token-user");
            assertUserSessionBusinessEvent(messages.poll(TIMEOUT.toMillis(), TimeUnit.MILLISECONDS),
                    "user-1", "PRESENCE_CONNECTED");

            userSession.disconnect();
            userSession = null;

            assertUserSessionBusinessEvent(messages.poll(TIMEOUT.toMillis(), TimeUnit.MILLISECONDS),
                    "user-1", "PRESENCE_DISCONNECTED");
        } finally {
            if (userSession != null && userSession.isConnected()) {
                userSession.disconnect();
            }
            if (adminSession.isConnected()) {
                adminSession.disconnect();
            }
            stompClient.stop();
        }
    }

    private StompSession connect(WebSocketStompClient stompClient, String token) throws Exception {
        StompHeaders connectHeaders = new StompHeaders();
        connectHeaders.add("Authorization", "Bearer " + token);
        return stompClient.connectAsync(
                        "ws://localhost:" + port + "/api/ws/platform",
                        new WebSocketHttpHeaders(),
                        connectHeaders,
                        new StompSessionHandlerAdapter() {
                        })
                .get(TIMEOUT.toMillis(), TimeUnit.MILLISECONDS);
    }

    private WebSocketStompClient stompClient() {
        WebSocketStompClient stompClient = new WebSocketStompClient(new StandardWebSocketClient());
        stompClient.setMessageConverter(new MappingJackson2MessageConverter());
        return stompClient;
    }

    private StompFrameHandler frameHandler(BlockingQueue<JsonNode> messages) {
        return new StompFrameHandler() {
            @Override
            public Type getPayloadType(StompHeaders headers) {
                return JsonNode.class;
            }

            @Override
            public void handleFrame(StompHeaders headers, Object payload) {
                messages.add((JsonNode) payload);
            }
        };
    }

    private String userDataChangeDestination() {
        return "/user" + RealtimeDestinations.DATA_CHANGES.destination();
    }

    private String userBusinessEventDestination() {
        return "/user" + RealtimeDestinations.USER_BUSINESS_EVENTS.destination();
    }

    private void assertDataChangeEnvelope(JsonNode envelope, String changeSetId, String moduleAlias,
                                          String recordId) {
        assertThat(envelope).isNotNull();
        assertThat(envelope.path("type").asText()).isEqualTo(StompDataChangeRealtimePublisher.MESSAGE_TYPE);
        assertThat(envelope.path("payload").path("changeSetId").asText()).isEqualTo(changeSetId);
        assertThat(envelope.path("payload").path("changes").get(0).path("moduleAlias").asText())
                .isEqualTo(moduleAlias);
        assertThat(envelope.path("payload").path("changes").get(0).path("recordId").asText())
                .isEqualTo(recordId);
    }

    private void assertUserSessionBusinessEvent(JsonNode envelope, String userId, String reason) {
        assertThat(envelope).isNotNull();
        assertThat(envelope.path("type").asText()).isEqualTo(StompBusinessRealtimeNotifier.MESSAGE_TYPE);
        assertThat(envelope.path("payload").path("type").asText())
                .isEqualTo("iam.user.session.collectionChanged");
        assertThat(envelope.path("payload").path("recordId").asText()).isEqualTo(userId);
        assertThat(envelope.path("payload").path("reason").asText()).isEqualTo(reason);
    }

    @AfterEach
    void awaitDisconnectedWebSocketSessions() throws InterruptedException {
        long deadline = System.nanoTime() + TIMEOUT.toNanos();
        while (System.nanoTime() < deadline) {
            if (userRegistry.getUserCount() == 0) {
                return;
            }
            TimeUnit.MILLISECONDS.sleep(50);
        }
        assertThat(userRegistry.getUserCount()).isZero();
    }

    private void awaitServerSubscriptions(String destination, int count) throws InterruptedException {
        long deadline = System.nanoTime() + TIMEOUT.toNanos();
        while (System.nanoTime() < deadline) {
            if (userRegistry.findSubscriptions(subscription -> destination.equals(subscription.getDestination())
                    && isBrokerSubscriptionReady(subscription)).size() >= count) {
                return;
            }
            TimeUnit.MILLISECONDS.sleep(50);
        }
        assertThat(userRegistry.findSubscriptions(subscription -> destination.equals(subscription.getDestination())
                    && isBrokerSubscriptionReady(subscription)))
                .hasSizeGreaterThanOrEqualTo(count);
    }

    private boolean isBrokerSubscriptionReady(SimpSubscription subscription) {
        // The user registry observes SUBSCRIBE before the broker necessarily registers it.
        // Resolve the actual destination and wait for this session's broker subscription.
        SimpMessageHeaderAccessor headers = SimpMessageHeaderAccessor.create(SimpMessageType.SUBSCRIBE);
        headers.setDestination(subscription.getDestination());
        headers.setSessionId(subscription.getSession().getId());
        var resolved = userDestinationResolver.resolveDestination(
                MessageBuilder.createMessage(new byte[0], headers.getMessageHeaders()));
        if (resolved == null) {
            return false;
        }
        return resolved.getTargetDestinations().stream().allMatch(destination -> {
            SimpMessageHeaderAccessor message = SimpMessageHeaderAccessor.create(SimpMessageType.MESSAGE);
            message.setDestination(destination);
            var subscriptions = broker.getSubscriptionRegistry().findSubscriptions(
                    MessageBuilder.createMessage(new byte[0], message.getMessageHeaders()));
            var sessionSubscriptions = subscriptions.get(subscription.getSession().getId());
            return sessionSubscriptions != null && sessionSubscriptions.contains(subscription.getId());
        });
    }

}
