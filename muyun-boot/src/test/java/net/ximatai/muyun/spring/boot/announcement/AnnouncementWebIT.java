package net.ximatai.muyun.spring.boot.announcement;

import com.fasterxml.jackson.databind.JsonNode;
import net.ximatai.muyun.spring.boot.MuYunSpringApplication;
import net.ximatai.muyun.spring.common.tenant.TenantContext;
import net.ximatai.muyun.spring.iam.role.Role;
import net.ximatai.muyun.spring.iam.role.RoleAssignmentType;
import net.ximatai.muyun.spring.iam.role.RoleKind;
import net.ximatai.muyun.spring.iam.role.RoleOwnerScopeType;
import net.ximatai.muyun.spring.iam.role.RoleService;
import net.ximatai.muyun.spring.iam.role.RoleSharePolicy;
import net.ximatai.muyun.spring.iam.tenant.Tenant;
import net.ximatai.muyun.spring.iam.tenant.TenantService;
import net.ximatai.muyun.spring.platform.announcement.AnnouncementBoard;
import net.ximatai.muyun.spring.platform.announcement.AnnouncementService;
import net.ximatai.muyun.spring.platform.notification.BusinessNotification;
import net.ximatai.muyun.spring.platform.notification.BusinessNotificationDelivery;
import net.ximatai.muyun.spring.platform.notification.NotificationSectionChanged;
import net.ximatai.muyun.spring.platform.web.StaticModuleDefinitionCatalog;
import net.ximatai.muyun.spring.web.realtime.RealtimeDestinations;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.restclient.RestTemplateBuilder;
import org.springframework.boot.resttestclient.TestRestTemplate;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Bean;
import org.springframework.context.event.EventListener;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.messaging.converter.MappingJackson2MessageConverter;
import org.springframework.messaging.simp.SimpMessageHeaderAccessor;
import org.springframework.messaging.simp.SimpMessageType;
import org.springframework.messaging.simp.broker.SimpleBrokerMessageHandler;
import org.springframework.messaging.simp.stomp.StompFrameHandler;
import org.springframework.messaging.simp.stomp.StompHeaders;
import org.springframework.messaging.simp.stomp.StompSessionHandlerAdapter;
import org.springframework.messaging.simp.user.SimpUserRegistry;
import org.springframework.messaging.simp.user.UserDestinationResolver;
import org.springframework.messaging.support.MessageBuilder;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.web.socket.WebSocketHttpHeaders;
import org.springframework.web.socket.client.standard.StandardWebSocketClient;
import org.springframework.web.socket.messaging.WebSocketStompClient;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.lang.reflect.Type;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.Executors;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;

@Testcontainers(disabledWithoutDocker = true)
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
@SpringBootTest(classes = {MuYunSpringApplication.class, AnnouncementWebIT.EventConfiguration.class},
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {"muyun.database.repository-schema-mode=ENSURE", "muyun.runtime.mode=development",
                "spring.http.converters.preferred-json-mapper=jackson2"})
class AnnouncementWebIT {
    @Container static final PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>("postgres:16-alpine");
    private static final String BOARD = "/" + AnnouncementBoard.MODULE_ALIAS;
    private static final String MANAGEMENT = "/" + AnnouncementService.MODULE_ALIAS;

    @LocalServerPort int port;
    @Autowired JdbcTemplate jdbc;
    @Autowired TenantService tenants;
    @Autowired RoleService roles;
    @Autowired CommittedEvents events;
    @Autowired StaticModuleDefinitionCatalog modules;
    @Autowired SimpUserRegistry userRegistry;
    @Autowired UserDestinationResolver userDestinations;
    @Autowired SimpleBrokerMessageHandler broker;
    @MockitoSpyBean BusinessNotificationDelivery notificationDelivery;

    private TestRestTemplate http;

    @BeforeEach void initializeHttp() {
        http = new TestRestTemplate(new RestTemplateBuilder().rootUri("http://localhost:" + port + "/api"));
    }

    @Test void definesSeparatePersonalAndManagementActionsWithoutGenericCrud() {
        var board = modules.find(AnnouncementBoard.MODULE_ALIAS).orElseThrow();
        var management = modules.find(AnnouncementService.MODULE_ALIAS).orElseThrow();
        assertThat(board.actions()).extracting(action -> action.actionCode())
                .containsExactlyInAnyOrder("menu", "pendingCount", "boardPage", "readAnnouncement", "signAnnouncement");
        assertThat(management.actions()).extracting(action -> action.actionCode())
                .containsExactlyInAnyOrder("menu", "manage", "edit", "publish", "withdraw");
        assertThat(board.entities()).isEmpty();
        assertThat(management.entities()).isEmpty();
        assertStatus(request(null, HttpMethod.GET, BOARD + "/pending/count", null), HttpStatus.UNAUTHORIZED);
        String tenant = tenant();
        var reader = user(tenant);
        var publisher = user(tenant);
        grant(publisher, "menu", AnnouncementService.MANAGE);
        var readerMenu = englishMenu(reader);
        assertEnglishMenu(readerMenu, AnnouncementBoard.MODULE_ALIAS, AnnouncementBoard.ROUTE, "Announcement board");
        assertEnglishMenu(readerMenu, "iam.workflow_workbench", "/workflow/workbench", "Approval workbench");
        assertThat(findMenu(readerMenu, AnnouncementService.MODULE_ALIAS).isMissingNode()).isTrue();
        var publisherMenu = englishMenu(publisher);
        assertEnglishMenu(publisherMenu, AnnouncementBoard.MODULE_ALIAS, AnnouncementBoard.ROUTE, "Announcement board");
        assertEnglishMenu(publisherMenu, AnnouncementService.MODULE_ALIAS, AnnouncementService.ROUTE, "Announcement management");
        assertStatus(request(reader, HttpMethod.GET, "/platform.module/" + AnnouncementBoard.MODULE_ALIAS + "/context", null),
                HttpStatus.OK);
        assertStatus(request(reader, HttpMethod.GET, "/platform.module/" + AnnouncementService.MODULE_ALIAS + "/context", null),
                HttpStatus.FORBIDDEN);
        assertStatus(request(publisher, HttpMethod.GET, "/platform.module/" + AnnouncementService.MODULE_ALIAS + "/context", null),
                HttpStatus.OK);
    }

    @Test void editorCanSearchAndRehydrateAllFourAudienceDimensionsWithoutIamManagement() {
        String tenant = tenant();
        var editor = user(tenant);
        grant(editor, AnnouncementService.EDIT);
        var reader = user(tenant);
        var foreign = user(tenant());
        String organization = id();
        String department = id();
        String category = id();
        String position = id();
        jdbc.update("INSERT INTO iam_organization (id, tenant_id, title, code, enabled, deleted) "
                + "VALUES (?, ?, 'Night School', 'SCHOOL', true, false)", organization, tenant);
        jdbc.update("INSERT INTO iam_department (id, tenant_id, organization_id, title, code, enabled, deleted) "
                + "VALUES (?, ?, ?, 'Night Office', 'OFFICE', true, false)", department, tenant, organization);
        jdbc.update("INSERT INTO iam_position_category (id, tenant_id, title, code, enabled, deleted) "
                + "VALUES (?, ?, 'Night Jobs', 'JOBS', true, false)", category, tenant);
        jdbc.update("INSERT INTO iam_position (id, tenant_id, category_id, title, code, enabled, deleted) "
                + "VALUES (?, ?, ?, 'Night Supervisor', 'SUPERVISOR', true, false)", position, tenant, category);
        jdbc.update("UPDATE iam_user SET username = 'night-editor' WHERE id = ?", editor.id());
        jdbc.update("UPDATE iam_user SET username = 'night-foreign' WHERE id = ?", foreign.id());

        assertStatus(request(editor, HttpMethod.POST, "/iam.user/query", Map.of()), HttpStatus.FORBIDDEN);
        for (var module : List.of("iam.organization", "iam.department", "iam.position", "iam.user")) {
            assertThat(request(editor, HttpMethod.POST, "/" + module + "/navigator/reference/query", Map.of())
                    .getStatusCode()).isIn(HttpStatus.FORBIDDEN, HttpStatus.NOT_FOUND);
        }
        for (var dimension : Map.of("organizations", organization, "departments", department,
                "positions", position, "users", editor.id()).entrySet()) {
            String path = MANAGEMENT + "/audience/" + dimension.getKey();
            assertStatus(request(reader, HttpMethod.POST, path + "/search", Map.of("keyword", "Night")),
                    HttpStatus.FORBIDDEN);
            var found = body(request(editor, HttpMethod.POST, path + "/search", Map.of("keyword", "Night")));
            assertThat(found.path("records")).hasSize(1);
            assertThat(found.path("records").get(0).path("id").asText()).isEqualTo(dimension.getValue());
            var resolved = body(request(editor, HttpMethod.POST, path + "/resolve",
                    Map.of("ids", List.of(dimension.getValue(), foreign.id()))));
            assertThat(resolved.path("records")).hasSize(1);
            assertThat(resolved.path("records").get(0).path("title").asText())
                    .isEqualTo(found.path("records").get(0).path("title").asText());
        }
        var input = content("Night announcement", "Details", Map.of("organizationIds", List.of(organization),
                "departmentIds", List.of(department), "positionIds", List.of(position),
                "userIds", List.of(editor.id())), null);
        var draft = create(editor, input);
        var saved = body(request(editor, HttpMethod.POST, MANAGEMENT + "/" + draft.path("id").asText() + "/draft",
                Map.of("revision", draft.path("revision").asInt(), "content", input)));
        assertThat(saved.path("revision").asInt()).isGreaterThan(draft.path("revision").asInt());
    }

    @Test void snapshotsOfflineSignersAndSeparatesCurrentVisibilityFromVersionReceipts() {
        String tenant = tenant();
        var editor = user(tenant);
        grant(editor, AnnouncementService.MANAGE, AnnouncementService.EDIT, AnnouncementService.PUBLISH, AnnouncementService.WITHDRAW);
        var signer = user(tenant);
        var offline = user(tenant);
        jdbc.update("UPDATE iam_user SET username = 'shift-editor' WHERE id = ?", editor.id());
        jdbc.update("UPDATE iam_user SET username = 'shift-signer' WHERE id = ?", signer.id());
        var foreign = user(tenant());
        var draft = create(editor, content("Original", "Published original", Map.of("everyone", true),
                Map.of("userIds", List.of(signer.id(), signer.id(), offline.id(), foreign.id()))));
        String id = draft.path("id").asText();

        assertThat(board(signer, false).path("records")).isEmpty();
        assertStatus(request(signer, HttpMethod.GET, MANAGEMENT + "/" + id, null), HttpStatus.FORBIDDEN);
        var first = publish(editor, draft);
        assertThat(first.path("currentVersionNumber").asInt()).isEqualTo(1);
        String originalVersion = first.path("currentVersionId").asText();
        assertArrival(tenant, originalVersion, editor.id(), signer.id(), offline.id());
        String originalBoard = versionPath(BOARD, id, originalVersion);
        assertThat(count(signer)).isEqualTo(1);
        assertThat(count(offline)).isEqualTo(1);
        assertThat(count(foreign)).isZero();
        assertThat(board(signer, true).path("records")).hasSize(1);
        assertThat(board(signer, true).path("records").get(0).has("body")).isFalse();
        assertThat(board(signer, true).path("records").get(0).path("readAt").isNull()).isTrue();
        var originalStatus = body(request(signer, HttpMethod.GET, originalBoard, null));
        assertThat(originalStatus.path("item").path("readAt").isNull()).isTrue();
        assertThat(originalStatus.path("evaluatedAt").asText()).isNotBlank();
        assertThat(originalStatus.has("body")).isFalse();
        assertThat(events.forTenant(tenant)).containsExactly(new NotificationSectionChanged(tenant,
                AnnouncementBoard.SECTION_KEY, Set.of(editor.id(), signer.id(), offline.id())));

        var newcomer = user(tenant);
        assertThat(board(newcomer, false).path("records")).hasSize(1);
        assertThat(board(newcomer, true).path("records")).isEmpty();
        assertThat(count(newcomer)).isZero();
        assertStatus(request(foreign, HttpMethod.POST, originalBoard + "/read", null), HttpStatus.NOT_FOUND);
        assertStatus(request(signer, HttpMethod.POST, originalBoard + "/sign", null), HttpStatus.BAD_REQUEST);
        assertThat(body(request(newcomer, HttpMethod.POST, originalBoard + "/read", null)).path("body").asText())
                .isEqualTo("Published original");
        assertStatus(request(newcomer, HttpMethod.POST, originalBoard + "/sign", null), HttpStatus.FORBIDDEN);
        var read = body(request(signer, HttpMethod.POST, originalBoard + "/read", null));
        assertThat(read.path("item").path("readAt").asText()).isNotBlank();
        assertThat(count(signer)).isEqualTo(1);
        var signed = body(request(signer, HttpMethod.POST, originalBoard + "/sign", null));
        assertThat(signed.path("signedAt").asText()).isNotBlank();
        assertThat(body(request(signer, HttpMethod.POST, originalBoard + "/sign", null)).path("signedAt"))
                .isEqualTo(signed.path("signedAt"));
        assertThat(count(signer)).isZero();

        var revised = body(request(editor, HttpMethod.POST, MANAGEMENT + "/" + id + "/draft",
                Map.of("revision", first.path("revision").asInt(),
                        "content", content("Correction", "Published correction", Map.of("everyone", true),
                                Map.of("userIds", List.of(signer.id()))))));
        assertThat(body(request(offline, HttpMethod.POST, originalBoard + "/read", null)).path("body").asText())
                .isEqualTo("Published original");
        var second = publish(editor, revised);
        String secondVersion = second.path("currentVersionId").asText();
        assertArrival(tenant, secondVersion, signer.id());
        String secondBoard = versionPath(BOARD, id, secondVersion);
        assertThat(secondVersion).isNotEqualTo(originalVersion);
        assertStatus(request(offline, HttpMethod.POST, originalBoard + "/sign", null), HttpStatus.NOT_FOUND);
        assertStatus(request(offline, HttpMethod.GET, originalBoard, null), HttpStatus.NOT_FOUND);
        assertThat(count(offline)).isZero();
        assertThat(count(signer)).isEqualTo(1);
        assertThat(body(request(editor, HttpMethod.GET, versionPath(MANAGEMENT, id, originalVersion), null))
                .path("signedCount").asInt()).isEqualTo(1);
        assertThat(body(request(editor, HttpMethod.GET, versionPath(MANAGEMENT, id, originalVersion), null))
                .path("requiredCount").asInt()).isEqualTo(2);
        assertThat(body(request(signer, HttpMethod.POST, secondBoard + "/read", null)).path("body").asText())
                .isEqualTo("Published correction");
        assertStatus(request(signer, HttpMethod.POST, secondBoard + "/sign", null), HttpStatus.OK);

        assertStatus(request(editor, HttpMethod.POST, MANAGEMENT + "/" + id + "/withdraw",
                Map.of("revision", second.path("revision").asInt(), "versionId", secondVersion, "reason", "Replaced by policy")),
                HttpStatus.OK);
        assertThat(board(signer, false).path("records")).isEmpty();
        assertStatus(request(signer, HttpMethod.POST, secondBoard + "/read", null), HttpStatus.NOT_FOUND);
        assertStatus(request(signer, HttpMethod.GET, secondBoard, null), HttpStatus.NOT_FOUND);
        var withdrawn = body(request(editor, HttpMethod.GET, versionPath(MANAGEMENT, id, secondVersion), null));
        assertThat(withdrawn.path("withdrawalReason").asText()).isEqualTo("Replaced by policy");
        assertThat(withdrawn.path("withdrawnBy").asText()).isEqualTo(editor.id());
        assertThat(withdrawn.path("publisherLabel").asText()).isEqualTo("shift-editor");
        assertThat(withdrawn.path("withdrawerLabel").asText()).isEqualTo("shift-editor");
        assertThat(withdrawn.path("version").path("withdrawnAt").asText()).isNotBlank();
        assertThat(withdrawn.path("signedCount").asInt()).isEqualTo(1);
        var receipt = body(request(editor, HttpMethod.POST, versionPath(MANAGEMENT, id, secondVersion)
                + "/receipts/page", null)).path("records").get(0);
        assertThat(receipt.path("userId").asText()).isEqualTo(signer.id());
        assertThat(receipt.path("userLabel").asText()).isEqualTo("shift-signer");
        assertThat(receipt.path("signedAt").asText()).isNotBlank();
        jdbc.update("UPDATE iam_user SET deleted = true WHERE id = ?", signer.id());
        assertThat(body(request(editor, HttpMethod.POST, versionPath(MANAGEMENT, id, secondVersion)
                + "/receipts/page", null)).path("records").get(0).path("userLabel").asText()).isEqualTo(signer.id());
        org.mockito.Mockito.verify(notificationDelivery, org.mockito.Mockito.times(2)).deliverInTenant(
                org.mockito.ArgumentMatchers.eq(tenant), org.mockito.ArgumentMatchers.any());
    }

    @Test void committedAnnouncementReachesAnAuthenticatedUserThroughTheRealStompQueue() throws Exception {
        String tenant = tenant();
        var editor = user(tenant);
        grant(editor, AnnouncementService.MANAGE, AnnouncementService.EDIT, AnnouncementService.PUBLISH);
        var reader = user(tenant);
        var draft = create(editor, content("Original", "Private announcement body",
                Map.of("userIds", List.of(reader.id())), null));

        var client = new WebSocketStompClient(new StandardWebSocketClient());
        client.setMessageConverter(new MappingJackson2MessageConverter());
        var headers = new StompHeaders();
        headers.add("Authorization", "Bearer " + session(reader));
        var queue = new LinkedBlockingQueue<JsonNode>();
        var socket = client.connectAsync("ws://localhost:" + port + "/api/ws/platform", new WebSocketHttpHeaders(),
                headers, new StompSessionHandlerAdapter() {}).get(5, TimeUnit.SECONDS);
        try {
            String destination = "/user" + RealtimeDestinations.USER_BUSINESS_NOTIFICATIONS.destination();
            socket.subscribe(destination, new StompFrameHandler() {
                @Override public Type getPayloadType(StompHeaders incoming) { return JsonNode.class; }
                @Override public void handleFrame(StompHeaders incoming, Object payload) { queue.add((JsonNode) payload); }
            });
            awaitBusinessCardSubscription(destination);
            assertThat(queue).isEmpty();
            var published = publish(editor, draft);
            var envelope = queue.poll(5, TimeUnit.SECONDS);
            assertThat(envelope).isNotNull();
            assertThat(envelope.path("type").asText()).isEqualTo("platform.business-notification");
            var payload = envelope.path("payload");
            assertThat(payload.path("id").asText()).isEqualTo(AnnouncementBoard.SECTION_KEY + ":"
                    + published.path("currentVersionId").asText());
            assertThat(payload.path("sectionKey").asText()).isEqualTo(AnnouncementBoard.SECTION_KEY);
            assertThat(payload.toString()).doesNotContain("Private announcement body");
            assertThat(queue.poll(200, TimeUnit.MILLISECONDS)).isNull();
        } finally {
            socket.disconnect();
            client.stop();
        }
    }

    private void awaitBusinessCardSubscription(String destination) throws InterruptedException {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
        while (System.nanoTime() < deadline) {
            var ready = userRegistry.findSubscriptions(subscription -> {
                if (!destination.equals(subscription.getDestination())) return false;
                String sessionId = subscription.getSession().getId();
                var subscribe = SimpMessageHeaderAccessor.create(SimpMessageType.SUBSCRIBE);
                subscribe.setDestination(destination);
                subscribe.setSessionId(sessionId);
                var resolved = userDestinations.resolveDestination(
                        MessageBuilder.createMessage(new byte[0], subscribe.getMessageHeaders()));
                if (resolved == null || resolved.getTargetDestinations().isEmpty()) return false;
                var message = SimpMessageHeaderAccessor.create(SimpMessageType.MESSAGE);
                message.setDestination(resolved.getTargetDestinations().iterator().next());
                return broker.getSubscriptionRegistry()
                        .findSubscriptions(MessageBuilder.createMessage(new byte[0], message.getMessageHeaders()))
                        .getOrDefault(sessionId, List.of()).contains(subscription.getId());
            });
            if (!ready.isEmpty()) return;
            TimeUnit.MILLISECONDS.sleep(25);
        }
        throw new AssertionError("STOMP subscription did not reach the broker");
    }

    @Test void publishingOrdinaryCorrectionOnlyInvalidatesTheBoard() {
        String tenant = tenant();
        var editor = user(tenant);
        grant(editor, AnnouncementService.MANAGE, AnnouncementService.EDIT, AnnouncementService.PUBLISH);
        var reader = user(tenant);
        var audience = Map.of("userIds", List.of(reader.id()));
        var draft = create(editor, content("Original", "Original details", audience, null));
        var first = publish(editor, draft);
        assertArrival(tenant, first.path("currentVersionId").asText(), reader.id());
        var revised = body(request(editor, HttpMethod.POST, MANAGEMENT + "/" + draft.path("id").asText() + "/draft",
                Map.of("revision", first.path("revision").asInt(),
                        "content", content("Correction", "Corrected details", audience, null))));
        publish(editor, revised);
        org.mockito.Mockito.verify(notificationDelivery).deliverInTenant(
                org.mockito.ArgumentMatchers.eq(tenant), org.mockito.ArgumentMatchers.any());
        assertThat(events.forTenant(tenant)).containsExactly(
                new NotificationSectionChanged(tenant, AnnouncementBoard.SECTION_KEY, Set.of(reader.id())),
                new NotificationSectionChanged(tenant, AnnouncementBoard.SECTION_KEY, Set.of(reader.id())));
    }

    private void assertArrival(String tenant, String versionId, String... recipients) {
        var matching = org.mockito.Mockito.mockingDetails(notificationDelivery).getInvocations().stream()
                .filter(call -> call.getMethod().getName().equals("deliverInTenant"))
                .filter(call -> tenant.equals(call.getArgument(0)))
                .map(call -> call.<BusinessNotification>getArgument(1))
                .filter(notice -> notice.id().equals(AnnouncementBoard.SECTION_KEY + ":" + versionId))
                .toList();
        assertThat(matching).singleElement().satisfies(notice -> {
            assertThat(notice.recipients().userIds()).containsExactlyInAnyOrder(recipients);
            assertThat(notice.content()).doesNotContain("Published original", "Original details");
        });
    }

    @Test void twoConcurrentPublishesUseOneDraftAndScopeChecksProtectRestrictedReleases() throws Exception {
        String tenant = tenant();
        var editor = user(tenant);
        grant(editor, AnnouncementService.MANAGE, AnnouncementService.EDIT, AnnouncementService.PUBLISH);
        var allowed = user(tenant);
        var hidden = user(tenant);
        var foreignEditor = user(tenant());
        grant(foreignEditor, AnnouncementService.MANAGE);
        var draft = create(editor, content("Private", "Restricted content", Map.of("userIds", List.of(allowed.id())), null));
        String id = draft.path("id").asText();
        var payload = Map.of("revision", draft.path("revision").asInt());
        try (var threads = Executors.newFixedThreadPool(2)) {
            var first = threads.submit(() -> request(editor, HttpMethod.POST, MANAGEMENT + "/" + id + "/publish", payload));
            var second = threads.submit(() -> request(editor, HttpMethod.POST, MANAGEMENT + "/" + id + "/publish", payload));
            var firstResponse = first.get(15, TimeUnit.SECONDS);
            var secondResponse = second.get(15, TimeUnit.SECONDS);
            assertThat(List.of(firstResponse.getStatusCode(), secondResponse.getStatusCode()))
                    .as("%s / %s", firstResponse.getBody(), secondResponse.getBody())
                    .containsExactlyInAnyOrder(HttpStatus.OK, HttpStatus.CONFLICT);
            var current = body(firstResponse.getStatusCode().is2xxSuccessful() ? firstResponse : secondResponse);
            var versionId = current.path("currentVersionId").asText();
            assertThat(board(hidden, false).path("records")).isEmpty();
            assertThat(board(allowed, false).path("records")).hasSize(1);
            assertThat(count(allowed)).isZero();
            assertStatus(request(hidden, HttpMethod.POST, versionPath(BOARD, id, versionId) + "/read", null), HttpStatus.NOT_FOUND);
            assertStatus(request(foreignEditor, HttpMethod.GET, MANAGEMENT + "/" + id, null), HttpStatus.NOT_FOUND);
            assertStatus(request(editor, HttpMethod.POST, MANAGEMENT + "/" + id + "/withdraw",
                    Map.of("revision", current.path("revision").asInt(), "versionId", versionId, "reason", "Denied")),
                    HttpStatus.FORBIDDEN);
        }
    }

    @Test void organizationMembershipAndExpiryLimitCurrentAccessWithoutChangingTheSignedDenominator() {
        String tenant = tenant();
        var editor = user(tenant);
        grant(editor, AnnouncementService.MANAGE, AnnouncementService.EDIT, AnnouncementService.PUBLISH);
        var signer = user(tenant);
        String organization = id();
        String department = id();
        jdbc.update("""
                INSERT INTO iam_organization (id, tenant_id, title, code, enabled, deleted)
                VALUES (?, ?, 'Announcement organization', 'ANNOUNCEMENT_ORG', true, false)
                """, organization, tenant);
        jdbc.update("""
                INSERT INTO iam_department (id, tenant_id, organization_id, title, code, enabled, deleted)
                VALUES (?, ?, ?, 'Announcement department', 'ANNOUNCEMENT_DEPT', true, false)
                """, department, tenant, organization);
        String employee = bindEmployee(signer, organization, department);
        var scope = Map.of("organizationIds", List.of(organization));
        var input = new java.util.HashMap<>(content("Organization policy", "Membership policy", scope, scope));
        input.put("expiresAt", Instant.now().plusSeconds(3600).toString());
        var published = publish(editor, create(editor, input));
        String announcementId = published.path("id").asText();
        String versionId = published.path("currentVersionId").asText();
        String boardVersion = versionPath(BOARD, announcementId, versionId);
        assertThat(count(signer)).isEqualTo(1);

        var newcomer = user(tenant);
        bindEmployee(newcomer, organization, department);
        assertThat(board(newcomer, false).path("records")).hasSize(1);
        assertThat(count(newcomer)).isZero();

        jdbc.update("UPDATE iam_employee SET enabled = false WHERE id = ?", employee);
        assertThat(board(signer, false).path("records")).isEmpty();
        assertThat(count(signer)).isZero();
        assertStatus(request(signer, HttpMethod.POST, boardVersion + "/read", null), HttpStatus.NOT_FOUND);
        jdbc.update("UPDATE iam_employee SET enabled = true WHERE id = ?", employee);
        assertThat(count(signer)).isEqualTo(1);

        jdbc.update("UPDATE platform_announcement_version SET expires_at = ? WHERE id = ?",
                Timestamp.from(Instant.now().minusSeconds(1)), versionId);
        assertThat(board(newcomer, false).path("records")).isEmpty();
        assertThat(count(signer)).isZero();
        assertStatus(request(signer, HttpMethod.POST, boardVersion + "/read", null), HttpStatus.NOT_FOUND);
        assertStatus(request(signer, HttpMethod.GET, boardVersion, null), HttpStatus.NOT_FOUND);
        assertThat(body(request(editor, HttpMethod.GET, versionPath(MANAGEMENT, announcementId, versionId), null))
                .path("requiredCount").asInt()).isEqualTo(1);
    }

    @Test void countAndBoundedPagesUseCurrentSelectorsAndNextPendingExpiryWithoutLoadingVersionContent() throws Exception {
        String tenant = tenant();
        var editor = user(tenant);
        grant(editor, AnnouncementService.EDIT, AnnouncementService.PUBLISH);
        var signer = user(tenant);
        var other = user(tenant);
        var visibleToSigner = Map.of("userIds", List.of(signer.id()));
        var visibleToOther = Map.of("userIds", List.of(other.id()));

        Instant later = Instant.now().plusSeconds(120).truncatedTo(java.time.temporal.ChronoUnit.MILLIS);
        var laterRelease = publish(editor, create(editor,
                expiringContent("Pending later", visibleToSigner, visibleToSigner, later)));
        publish(editor, create(editor,
                expiringContent("Other account", visibleToOther, visibleToOther, later.minusSeconds(30))));
        publish(editor, create(editor,
                expiringContent("No signature", visibleToSigner, null, later.minusSeconds(20))));
        Instant first = Instant.now().plusSeconds(8).truncatedTo(java.time.temporal.ChronoUnit.MILLIS);
        var firstRelease = publish(editor, create(editor,
                expiringContent("Pending soon", visibleToSigner, visibleToSigner, first)));

        // Metadata reads must remain available independently of the immutable body projection.
        jdbc.update("UPDATE platform_announcement_version_content SET content_text = ? WHERE id IN (?, ?)",
                "unparseable text fixture", firstRelease.path("currentVersionId").asText(),
                laterRelease.path("currentVersionId").asText());
        JsonNode pending = pending(signer);
        assertThat(pending.path("count").asInt()).isEqualTo(2);
        assertThat(Instant.parse(pending.path("evaluatedAt").asText())).isBefore(first);
        assertThat(Instant.parse(pending.path("nextExpiresAt").asText())).isEqualTo(first);
        var firstPage = page(signer, true, 1);
        assertThat(firstPage.path("total").asInt()).isEqualTo(2);
        assertThat(firstPage.path("records")).hasSize(1);
        assertThat(firstPage.path("records").get(0).path("title").asText()).isEqualTo("Pending soon");
        var secondPage = page(signer, true, 2);
        assertThat(secondPage.path("records")).hasSize(1);
        assertThat(secondPage.path("records").get(0).path("title").asText()).isEqualTo("Pending later");
        assertThat(page(signer, false, 3).path("total").asInt()).isEqualTo(3);

        while (Instant.now().isBefore(first)) Thread.sleep(30);
        var afterExpiry = pending(signer);
        assertThat(afterExpiry.path("count").asInt()).isEqualTo(1);
        assertThat(Instant.parse(afterExpiry.path("nextExpiresAt").asText())).isEqualTo(later);
        assertThat(page(signer, true, 2).path("records")).isEmpty();
    }

    private static Map<String, Object> expiringContent(String title, Map<String, ?> visibility, Map<String, ?> signer,
                                                       Instant expiresAt) {
        var input = new java.util.HashMap<>(content(title, "Published content", visibility, signer));
        input.put("expiresAt", expiresAt.toString());
        return input;
    }

    private JsonNode page(Account user, boolean pending, int pageNumber) {
        return body(request(user, HttpMethod.POST, BOARD + "/page",
                Map.of("pendingOnly", pending, "page", Map.of("pageNum", pageNumber, "pageSize", 1))));
    }

    private JsonNode pending(Account user) {
        return body(request(user, HttpMethod.GET, BOARD + "/pending/count", null));
    }

    private String bindEmployee(Account user, String organization, String department) {
        String employee = id();
        jdbc.update("""
                INSERT INTO iam_employee (id, tenant_id, title, organization_id, department_id,
                    employee_no, enabled, deleted) VALUES (?, ?, ?, ?, ?, ?, true, false)
                """, employee, user.tenant(), employee, organization, department, employee);
        jdbc.update("""
                INSERT INTO iam_employee_account (id, tenant_id, employee_id, user_id, deleted)
                VALUES (?, ?, ?, ?, false)
                """, id(), user.tenant(), employee, user.id());
        return employee;
    }

    private JsonNode create(Account editor, Map<String, Object> content) {
        var response = request(editor, HttpMethod.POST, MANAGEMENT + "/drafts", content);
        assertStatus(response, HttpStatus.CREATED);
        JsonNode draft = response.getBody().path("data");
        assertThat(draft.path("id").asText()).as("Create body: %s", response.getBody()).isNotBlank();
        return draft;
    }

    private JsonNode publish(Account editor, JsonNode draft) {
        return body(request(editor, HttpMethod.POST, MANAGEMENT + "/" + draft.path("id").asText() + "/publish",
                Map.of("revision", draft.path("revision").asInt())));
    }

    private JsonNode board(Account user, boolean pendingOnly) {
        return body(request(user, HttpMethod.POST, BOARD + "/page", Map.of("pendingOnly", pendingOnly)));
    }

    private int count(Account user) {
        return pending(user).path("count").asInt();
    }

    private static String versionPath(String prefix, String id, String version) {
        return prefix + "/" + id + "/versions/" + version;
    }

    private static Map<String, Object> content(String title, String body, Map<String, ?> visibility, Map<String, ?> signer) {
        return signer == null ? Map.of("title", title, "body", body, "visibility", visibility, "signatureRequired", false)
                : Map.of("title", title, "body", body, "visibility", visibility, "signatureRequired", true,
                        "signatureAudience", signer);
    }

    private JsonNode englishMenu(Account user) {
        var headers = new HttpHeaders();
        headers.setBearerAuth(session(user));
        headers.setAcceptLanguageAsLocales(List.of(Locale.ENGLISH));
        var response = http.exchange("/platform.menu/mine", HttpMethod.GET, new HttpEntity<>(headers), JsonNode.class);
        assertThat(response.getHeaders().getContentLanguage()).isEqualTo(Locale.ENGLISH);
        return body(response).path("records");
    }

    private static void assertEnglishMenu(JsonNode menus, String alias, String route, String title) {
        JsonNode menu = findMenu(menus, alias);
        assertThat(menu.path("route").asText()).as(alias).isEqualTo(route);
        var english = menu.at("/titleText/languages/en");
        assertThat(english.path("text").asText()).as(alias).isEqualTo(title);
        assertThat(english.path("resourceTag").asText()).isEqualTo("en");
        assertThat(english.path("fallback").asBoolean(true)).isFalse();
    }

    private static JsonNode findMenu(JsonNode menus, String alias) {
        for (var node : menus) {
            var record = node.path("record");
            if (alias.equals(record.path("moduleAlias").asText())) return record;
            var child = findMenu(node.path("children"), alias);
            if (!child.isMissingNode()) return child;
        }
        return com.fasterxml.jackson.databind.node.MissingNode.getInstance();
    }

    private ResponseEntity<JsonNode> request(Account user, HttpMethod method, String path, Object payload) {
        var headers = new HttpHeaders();
        if (user != null) headers.setBearerAuth(session(user));
        return http.exchange(path, method, new HttpEntity<>(payload, headers), JsonNode.class);
    }

    private static JsonNode body(ResponseEntity<JsonNode> response) {
        assertStatus(response, HttpStatus.OK);
        JsonNode body = response.getBody();
        return body.has("data") && body.has("changeSetId") ? body.path("data") : body;
    }

    private static void assertStatus(ResponseEntity<JsonNode> response, HttpStatus status) {
        assertThat(response.getStatusCode()).withFailMessage("Expected %s, received %s: %s", status,
                response.getStatusCode(), response.getBody()).isEqualTo(status);
    }

    private String tenant() {
        try (var ignored = TenantContext.system("create isolated announcement test tenant")) {
            var tenant = new Tenant();
            tenant.setAlias("announcement_" + id().substring(0, 12));
            tenant.setTitle(tenant.getAlias());
            tenant.setEnabled(true);
            return tenants.insert(tenant);
        }
    }

    private Account user(String tenant) {
        String id = id();
        jdbc.update("""
                INSERT INTO iam_user (id, tenant_id, title, username, password_status, enabled, deleted,
                    auth_user_id, auth_module_alias) VALUES (?, ?, ?, ?, 'normal', true, false, ?, 'iam.user')
                """, id, tenant, id, id, id);
        return new Account(id, tenant);
    }

    private void grant(Account user, String... actions) {
        try (var ignored = TenantContext.use(user.tenant())) {
            var role = new Role();
            role.setTitle("Announcement publisher");
            role.setAssignmentType(RoleAssignmentType.ACCOUNT);
            role.setRoleKind(RoleKind.STANDARD);
            role.setOwnerScopeType(RoleOwnerScopeType.TENANT);
            role.setOwnerScopeId(user.tenant());
            role.setOwnerScopeKey("tenant:" + user.tenant());
            role.setSharePolicy(RoleSharePolicy.PRIVATE);
            role.setEnabled(true);
            String roleId = roles.insert(role);
            for (String action : actions) roles.grantAction(roleId, AnnouncementService.MODULE_ALIAS, action);
            roles.grantAccountRoleResult(roleId, user.id(), user.tenant());
        }
    }

    private String session(Account user) {
        String token = id();
        var now = Instant.now();
        jdbc.update("""
                INSERT INTO iam_user_session (id, tenant_id, user_id, username, token_hash, issued_at, expires_at,
                    max_expires_at, last_seen_at, password_change_required, deleted)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, false, false)
                """, id(), user.tenant(), user.id(), user.id(), tokenHash(token), Timestamp.from(now),
                Timestamp.from(now.plusSeconds(3600)), Timestamp.from(now.plusSeconds(86400)), Timestamp.from(now));
        return token;
    }

    private static String tokenHash(String token) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                    .digest(token.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    private static String id() { return UUID.randomUUID().toString().replace("-", ""); }

    @DynamicPropertySource static void database(DynamicPropertyRegistry properties) {
        properties.add("spring.datasource.url", postgres::getJdbcUrl);
        properties.add("spring.datasource.username", postgres::getUsername);
        properties.add("spring.datasource.password", postgres::getPassword);
    }

    private record Account(String id, String tenant) {}

    @TestConfiguration(proxyBeanMethods = false)
    static class EventConfiguration {
        @Bean CommittedEvents committedEvents() { return new CommittedEvents(); }
    }

    static class CommittedEvents {
        private final ConcurrentLinkedQueue<NotificationSectionChanged> events = new ConcurrentLinkedQueue<>();

        @EventListener
        void accept(NotificationSectionChanged event) { events.add(event); }

        List<NotificationSectionChanged> forTenant(String tenant) {
            return events.stream().filter(event -> event.tenantId().equals(tenant)).toList();
        }
    }
}
