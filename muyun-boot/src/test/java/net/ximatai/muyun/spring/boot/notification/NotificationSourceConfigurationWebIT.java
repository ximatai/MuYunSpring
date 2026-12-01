package net.ximatai.muyun.spring.boot.notification;

import com.fasterxml.jackson.databind.JsonNode;
import net.ximatai.muyun.spring.boot.MuYunSpringApplication;
import net.ximatai.muyun.spring.common.identity.CurrentUserContext;
import net.ximatai.muyun.spring.common.platform.ActionExecutionContextHolder;
import net.ximatai.muyun.spring.common.platform.ActionExecutionPolicy;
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
import net.ximatai.muyun.spring.platform.notification.NotificationSourceConfigurationService;
import net.ximatai.muyun.spring.platform.notification.NotificationSourceContribution;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.restclient.RestTemplateBuilder;
import org.springframework.boot.resttestclient.TestRestTemplate;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Bean;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import static net.ximatai.muyun.spring.platform.notification.NotificationSourceContribution.Appearance;
import static net.ximatai.muyun.spring.platform.notification.NotificationSourceContribution.Count;
import static net.ximatai.muyun.spring.platform.notification.NotificationSourceContribution.CountTarget;
import static net.ximatai.muyun.spring.platform.notification.NotificationSourceContribution.DisplayTarget;
import static net.ximatai.muyun.spring.platform.notification.NotificationSourceContribution.Item;
import static net.ximatai.muyun.spring.platform.notification.NotificationSourceContribution.Permission;
import static net.ximatai.muyun.spring.platform.notification.NotificationSourceContribution.RecordTarget;
import static net.ximatai.muyun.spring.platform.notification.NotificationSourceContribution.StandardList;
import static org.assertj.core.api.Assertions.assertThat;

@Testcontainers(disabledWithoutDocker = true)
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
@SpringBootTest(classes = {MuYunSpringApplication.class, NotificationSourceConfigurationWebIT.HostSources.class},
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {"muyun.database.repository-schema-mode=ENSURE", "muyun.runtime.mode=development",
                "spring.http.converters.preferred-json-mapper=jackson2"})
class NotificationSourceConfigurationWebIT {
    @Container static final PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>("postgres:16-alpine");
    private static final String MODULE = NotificationSourceConfigurationService.MODULE_ALIAS;
    private static final String PATH = "/" + MODULE;
    private static final String BUSINESS = "business.safety_alert";
    private static final String ANNOUNCEMENT = "platform.announcement_board.pending";
    private static final String MAIL = "platform.internal_mail";
    private static final String RECORD_MODULE = "iam.user";

    @LocalServerPort int port;
    @Autowired JdbcTemplate jdbc;
    @Autowired TenantService tenants;
    @Autowired RoleService roles;
    private TestRestTemplate http;

    @BeforeEach void initializeHttp() {
        http = new TestRestTemplate(new RestTemplateBuilder().rootUri("http://localhost:" + port + "/api"));
    }

    @Test void savesOneTenantRevisionAndOnlyRuntimeReadersWithTargetAccessReceiveBusinessSettings() throws Exception {
        String tenant = tenant();
        var manager = user(tenant);
        grant(manager, MODULE, "menu", "manage");
        // The default announcement board is available in every tenant. The restricted target is a separate action.
        var reader = user(tenant);
        var foreign = user(tenant());
        grant(foreign, MODULE, "menu", "manage");

        assertStatus(request(null, HttpMethod.GET, PATH + "/effective", null), HttpStatus.UNAUTHORIZED);
        assertStatus(request(reader, HttpMethod.GET, PATH, null), HttpStatus.FORBIDDEN);
        assertStatus(request(reader, HttpMethod.PUT, PATH, save(-1, "pending", MAIL), null), HttpStatus.FORBIDDEN);
        assertStatus(request(foreign, HttpMethod.GET, PATH + "/effective", null, tenant), HttpStatus.FORBIDDEN);
        assertThat(body(request(manager, HttpMethod.GET, "/platform.menu/mine", null)).toString())
                .contains(NotificationSourceConfigurationService.ROUTE);
        assertThat(body(request(reader, HttpMethod.GET, "/platform.menu/mine", null)).toString())
                .doesNotContain(NotificationSourceConfigurationService.ROUTE);
        assertThat(body(request(manager, HttpMethod.GET, PATH, null)).path("version").asInt()).isEqualTo(-1);
        assertThat(body(request(manager, HttpMethod.GET, PATH, null)).at("/choices/0/counts")).hasSize(1);

        var wrongModule = Map.of("version", -1, "order", List.of(MAIL), "business",
                Map.of(MAIL, Map.of("enabled", false, "title", "Forged")));
        assertStatus(request(manager, HttpMethod.PUT, PATH, wrongModule), HttpStatus.BAD_REQUEST);
        assertStatus(request(manager, HttpMethod.PUT, PATH, Map.of("version", -1, "order", List.of(MAIL),
                "business", Map.of(), "tenantId", foreign.tenant())), HttpStatus.BAD_REQUEST);
        assertStatus(request(manager, HttpMethod.PUT, PATH, save(-1, "restricted", MAIL)), HttpStatus.BAD_REQUEST);
        assertStatus(request(manager, HttpMethod.PUT, PATH, save(-1, "https://outside.example", MAIL)), HttpStatus.BAD_REQUEST);
        assertThat(body(request(manager, HttpMethod.GET, PATH, null)).path("version").asInt()).isEqualTo(-1);

        try (var threads = Executors.newFixedThreadPool(2)) {
            var first = threads.submit(() -> request(manager, HttpMethod.PUT, PATH, save(-1, "pending", MAIL)));
            var second = threads.submit(() -> request(manager, HttpMethod.PUT, PATH, save(-1, "pending", ANNOUNCEMENT)));
            assertThat(List.of(first.get(15, TimeUnit.SECONDS).getStatusCode(), second.get(15, TimeUnit.SECONDS).getStatusCode()))
                    .containsExactlyInAnyOrder(HttpStatus.OK, HttpStatus.CONFLICT);
        }
        var saved = body(request(manager, HttpMethod.GET, PATH, null));
        assertThat(saved.path("version").asInt()).isZero();
        assertThat(saved.at("/business/" + BUSINESS + "/title").asText()).isEqualTo("Inspection alerts");
        assertThat(jdbc.queryForObject("select count(*) from platform_notification_source_configuration where tenant_id = ?",
                Integer.class, tenant)).isEqualTo(1);
        var effective = body(request(reader, HttpMethod.GET, PATH + "/effective", null));
        assertThat(effective.path("order")).isEqualTo(saved.path("order"));
        assertThat(effective.at("/business/" + BUSINESS + "/displayTarget").asText()).isEqualTo("standard");
        var isolated = body(request(foreign, HttpMethod.GET, PATH + "/effective", null));
        assertThat(isolated.path("order")).isEmpty();
        assertThat(isolated.at("/business/" + BUSINESS + "/title").isNull()).isTrue();

        grant(manager, AnnouncementService.MODULE_ALIAS, AnnouncementService.EDIT);
        assertThat(body(request(manager, HttpMethod.GET, PATH, null)).at("/choices/0/counts")).hasSize(2);
        var edited = body(request(manager, HttpMethod.PUT, PATH, save(0, "restricted", MAIL)));
        assertThat(edited.path("version").asInt()).isEqualTo(1);
        assertStatus(request(manager, HttpMethod.PUT, PATH, save(0, "pending", MAIL)), HttpStatus.CONFLICT);
        var hidden = body(request(reader, HttpMethod.GET, PATH + "/effective", null));
        assertThat(hidden.at("/business/" + BUSINESS).isMissingNode()).isTrue();
        assertThat(hidden.path("order").toString()).doesNotContain(BUSINESS);
    }

    @Test void onlyPersistsBusinessIconIdsAndKeepsExistingOverridesUntilReset() {
        var manager = user(tenant());
        grant(manager, MODULE, "manage");
        var effectiveIcon = "/standard/" + BUSINESS + "/appearance/icon";
        var settingIcon = "/business/" + BUSINESS + "/icon";

        body(request(manager, HttpMethod.PUT, PATH, save(-1, "pending", MAIL)));
        var stored = body(request(manager, HttpMethod.GET, PATH, null));
        assertThat(stored.at(settingIcon).asText()).isEqualTo("safety");

        for (String invalid : List.of("PIN", " pin ", "unsupported-icon", "zoom-in", "")) {
            assertStatus(request(manager, HttpMethod.PUT, PATH, withIcon(0, invalid)), HttpStatus.BAD_REQUEST);
        }
        var edited = body(request(manager, HttpMethod.PUT, PATH, withIcon(0, "pin")));
        assertThat(edited.at(settingIcon).asText()).isEqualTo("pin");
        assertThat(body(request(manager, HttpMethod.GET, PATH + "/effective", null)).at(settingIcon).asText())
                .isEqualTo("pin");

        body(request(manager, HttpMethod.PUT, PATH, withIcon(1, null)));
        var effective = body(request(manager, HttpMethod.GET, PATH + "/effective", null));
        assertThat(effective.at(settingIcon).isNull()).isTrue();
        assertThat(effective.at(effectiveIcon).asText()).isEqualTo("safety");
    }

    private static Map<String, Object> withIcon(int version, String icon) {
        var source = new LinkedHashMap<String, Object>();
        source.put("enabled", true);
        source.put("countTarget", "pending");
        source.put("displayTarget", "standard");
        source.put("icon", icon);
        return Map.of("version", version, "order", List.of(MAIL, BUSINESS), "business", Map.of(BUSINESS, source));
    }

    @Test void executesOnlyEnabledSelectedStandardQueriesForTheCurrentUserAndTenant() {
        jdbc.execute("""
                CREATE TABLE IF NOT EXISTS notification_test_safety_alert (
                    id text PRIMARY KEY, tenant_id text NOT NULL, owner_id text NOT NULL,
                    title text NOT NULL, urgent boolean NOT NULL, occurred_at timestamptz NOT NULL, target_id text)
                """);
        String tenant = tenant();
        var manager = user(tenant);
        var responder = user(tenant);
        var colleague = user(tenant);
        var foreign = user(tenant());
        grant(manager, MODULE, "manage");
        grant(responder, MODULE, "manage");
        grant(manager, AnnouncementService.MODULE_ALIAS, AnnouncementService.EDIT, "menu");
        grant(responder, AnnouncementService.MODULE_ALIAS, AnnouncementService.EDIT);
        recordAlert(responder, "East gate helmet offline", true, responder.id());
        recordAlert(responder, "West gate helmet low battery", false);
        recordAlert(colleague, "Colleague only", true);
        recordAlert(foreign, "Other tenant only", true);
        var pending = standardPath("pending", "standard");
        var restricted = standardPath("restricted", "summary");
        var effective = PATH + "/effective";

        assertStatus(request(null, HttpMethod.GET, pending + "/count", null), HttpStatus.UNAUTHORIZED);
        assertStatus(request(responder, HttpMethod.GET, pending + "/count", null), HttpStatus.FORBIDDEN);
        var catalog = body(request(manager, HttpMethod.GET, PATH, null));
        assertThat(catalog.at("/choices/0/appearance/title").asText()).isEqualTo("Helmet alerts");
        assertThat(catalog.at("/choices/0/displays/0/fullEntryDeclared").booleanValue()).isTrue();
        assertThat(catalog.at("/choices/0/displays/0/fullEntryModuleAlias").asText())
                .isEqualTo(AnnouncementService.MODULE_ALIAS);
        assertThat(catalog.at("/choices/0/displays/1/fullEntryDeclared").isBoolean()).isTrue();
        assertThat(catalog.at("/choices/0/displays/1/fullEntryDeclared").booleanValue()).isFalse();
        var restrictedCatalog = body(request(responder, HttpMethod.GET, PATH, null));
        assertThat(restrictedCatalog.at("/choices/0/displays/0/fullEntryDeclared").booleanValue()).isTrue();
        assertThat(restrictedCatalog.at("/choices/0/displays/0/fullEntryModuleAlias").isNull()).isTrue();
        body(request(manager, HttpMethod.PUT, PATH, save(-1, "pending", MAIL)));
        assertThat(body(request(manager, HttpMethod.GET, effective, null))
                .at("/standard/" + BUSINESS + "/fullEntryModuleAlias").asText())
                .isEqualTo(AnnouncementService.MODULE_ALIAS);
        assertThat(body(request(responder, HttpMethod.GET, effective, null))
                .at("/standard/" + BUSINESS + "/fullEntryModuleAlias").isNull()).isTrue();
        assertThat(body(request(responder, HttpMethod.GET, pending + "/count", null)).path("count").asInt())
                .isEqualTo(2);
        var items = body(request(responder, HttpMethod.GET, pending + "/items", null));
        assertThat(items).hasSize(2);
        assertThat(items.at("/0/title").asText()).isEqualTo("East gate helmet offline");
        assertThat(items.at("/0/occurredAt").asText()).isEqualTo("2026-11-28T01:40:00Z");
        assertThat(items.at("/0/target").isMissingNode()).isTrue();
        String viewRole = grant(responder, RECORD_MODULE, "menu");
        assertThat(body(request(responder, HttpMethod.GET, pending + "/items", null)).at("/0/target")
                .isMissingNode()).isTrue();
        try (var ignored = TenantContext.use(tenant)) {
            roles.grantAction(viewRole, RECORD_MODULE, "view");
        }
        items = body(request(responder, HttpMethod.GET, pending + "/items", null));
        assertThat(items.at("/0/target/moduleAlias").asText()).isEqualTo(RECORD_MODULE);
        assertThat(items.at("/0/target/recordId").asText()).isEqualTo(responder.id());
        assertThat(items.at("/1/target").isMissingNode()).isTrue();
        assertThat(body(request(responder, HttpMethod.GET, "/" + RECORD_MODULE + "/view/" + responder.id(), null))
                .path("id").asText()).isEqualTo(responder.id());
        recordAlert(responder, "Wrong tenant target", false, foreign.id());
        recordAlert(responder, "Missing target", false, id());
        items = body(request(responder, HttpMethod.GET, pending + "/items", null));
        assertThat(items).hasSize(4);
        assertThat(items.toString()).doesNotContain(foreign.id());
        assertThat(items.findValues("target")).hasSize(1);
        try (var ignored = TenantContext.use(tenant)) {
            roles.revokeAction(viewRole, RECORD_MODULE, "view");
        }
        assertThat(body(request(responder, HttpMethod.GET, pending + "/items", null)).at("/0/target")
                .isMissingNode()).isTrue();
        assertThat(items.toString()).doesNotContain("Colleague only", "Other tenant only");
        assertThat(body(request(manager, HttpMethod.GET, pending + "/items", null))).isEmpty();
        assertStatus(request(foreign, HttpMethod.GET, pending + "/items", null), HttpStatus.FORBIDDEN);
        assertStatus(request(foreign, HttpMethod.GET, pending + "/count", null, tenant), HttpStatus.FORBIDDEN);

        body(request(manager, HttpMethod.PUT, PATH, settings(0, "restricted", "summary", true, MAIL)));
        assertStatus(request(responder, HttpMethod.GET, pending + "/count", null), HttpStatus.FORBIDDEN);
        assertStatus(request(colleague, HttpMethod.GET, restricted + "/count", null), HttpStatus.FORBIDDEN);
        assertStatus(request(colleague, HttpMethod.GET, restricted + "/items", null), HttpStatus.FORBIDDEN);
        assertThat(body(request(responder, HttpMethod.GET, restricted + "/count", null)).path("count").asInt())
                .isEqualTo(1);
        assertThat(body(request(responder, HttpMethod.GET, restricted + "/items", null))).hasSize(1);
        assertThat(body(request(manager, HttpMethod.GET, effective, null))
                .at("/standard/" + BUSINESS + "/fullEntryModuleAlias").isNull()).isTrue();
        body(request(manager, HttpMethod.PUT, PATH, settings(1, "restricted", "summary", false, MAIL)));
        assertStatus(request(responder, HttpMethod.GET, restricted + "/items", null), HttpStatus.FORBIDDEN);
        assertThat(body(request(responder, HttpMethod.GET, effective, null)).path("standard")).isEmpty();
    }

    private void recordAlert(Account owner, String title, boolean urgent) {
        recordAlert(owner, title, urgent, null);
    }

    private void recordAlert(Account owner, String title, boolean urgent, String targetId) {
        jdbc.update("insert into notification_test_safety_alert values (?, ?, ?, ?, ?, ?, ?)",
                id(), owner.tenant(), owner.id(), title, urgent, Timestamp.from(Instant.parse("2026-11-28T01:40:00Z")), targetId);
    }

    private static String standardPath(String count, String display) {
        return PATH + "/standard/" + BUSINESS + "/" + count + "/" + display;
    }

    private static Map<String, Object> save(int version, String countTarget, String first) {
        return settings(version, countTarget, "standard", true, first);
    }

    private static Map<String, Object> settings(int version, String count, String display, boolean enabled, String first) {
        return Map.of("version", version, "order", List.of(first, BUSINESS), "business", Map.of(BUSINESS,
                Map.of("enabled", enabled, "title", "Inspection alerts", "icon", "safety",
                        "countTarget", count, "displayTarget", display)));
    }

    private ResponseEntity<JsonNode> request(Account user, HttpMethod method, String path, Object payload) {
        return request(user, method, path, payload, null);
    }

    private ResponseEntity<JsonNode> request(Account user, HttpMethod method, String path, Object payload, String tenantHeader) {
        var headers = new HttpHeaders();
        if (user != null) headers.setBearerAuth(session(user));
        if (tenantHeader != null) headers.set("X-MuYun-Tenant-Id", tenantHeader);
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
        try (var ignored = TenantContext.system("create isolated notification test tenant")) {
            var tenant = new Tenant();
            tenant.setAlias("notification_" + id().substring(0, 12));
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

    private String grant(Account user, String module, String... actions) {
        try (var ignored = TenantContext.use(user.tenant())) {
            var role = new Role();
            role.setTitle("Notification " + user.id().substring(0, 8) + " " + module);
            role.setAssignmentType(RoleAssignmentType.ACCOUNT);
            role.setRoleKind(RoleKind.STANDARD);
            role.setOwnerScopeType(RoleOwnerScopeType.TENANT);
            role.setOwnerScopeId(user.tenant());
            role.setOwnerScopeKey("tenant:" + user.tenant());
            role.setSharePolicy(RoleSharePolicy.PRIVATE);
            role.setEnabled(true);
            String roleId = roles.insert(role);
            for (String action : actions) roles.grantAction(roleId, module, action);
            roles.grantAccountRoleResult(roleId, user.id(), user.tenant());
            return roleId;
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
    static class HostSources {
        @Bean NotificationSourceContribution safetyAlerts(JdbcTemplate jdbc) {
            var publicAction = new Permission(AnnouncementBoard.MODULE_ALIAS, "boardPage");
            var restrictedAction = new Permission(AnnouncementService.MODULE_ALIAS, AnnouncementService.EDIT);
            return new NotificationSourceContribution(BUSINESS, false,
                    List.of(new CountTarget("pending", "Pending alerts", publicAction, policy -> count(jdbc, false, policy)),
                            new CountTarget("restricted", "Restricted alerts", restrictedAction,
                                    policy -> count(jdbc, true, policy))),
                    List.of(new DisplayTarget("standard", "Alert rows", publicAction,
                                    new StandardList(policy -> items(jdbc, false, policy), AnnouncementService.MODULE_ALIAS)),
                            new DisplayTarget("summary", "Urgent rows", publicAction,
                                    new StandardList(policy -> items(jdbc, true, policy), null))),
                    new Appearance("Helmet alerts", "safety"));
        }

        private static Count count(JdbcTemplate jdbc, boolean urgentOnly, ActionExecutionPolicy policy) {
            assertAuthorizedQuery(urgentOnly ? AnnouncementService.EDIT : "boardPage", policy);
            return new Count(jdbc.queryForObject("""
                    select count(*) from notification_test_safety_alert
                    where tenant_id = ? and owner_id = ? and (not ? or urgent)
                    """, Long.class, TenantContext.currentTenantId().orElseThrow(),
                    CurrentUserContext.currentUser().orElseThrow().userId(), urgentOnly));
        }

        private static List<Item> items(JdbcTemplate jdbc, boolean urgentOnly, ActionExecutionPolicy policy) {
            assertAuthorizedQuery("boardPage", policy);
            return jdbc.query("""
                    select id, title, occurred_at, target_id from notification_test_safety_alert
                    where tenant_id = ? and owner_id = ? and (not ? or urgent)
                    order by occurred_at desc, title limit 20
                    """, (row, n) -> {
                String targetId = row.getString("target_id");
                return new Item(row.getString(1), row.getString(2), "Inspection", row.getTimestamp(3).toInstant(),
                        targetId == null ? null : new RecordTarget(RECORD_MODULE, targetId));
            }, TenantContext.currentTenantId().orElseThrow(),
                    CurrentUserContext.currentUser().orElseThrow().userId(), urgentOnly);
        }

        private static void assertAuthorizedQuery(String actionCode, ActionExecutionPolicy policy) {
            var action = ActionExecutionContextHolder.current().orElseThrow();
            assertThat(action.actionPolicy()).isSameAs(policy);
            assertThat(action.actionCode()).isEqualTo(actionCode);
            assertThat(action.authorizationResult()).isNotNull();
        }
    }
}
