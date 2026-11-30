package net.ximatai.muyun.spring.boot.notification;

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
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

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

    private static Map<String, Object> save(int version, String countTarget, String first) {
        return Map.of("version", version, "order", List.of(first, BUSINESS), "business", Map.of(BUSINESS,
                Map.of("enabled", true, "title", "Inspection alerts", "icon", "safety",
                        "countTarget", countTarget, "displayTarget", "standard")));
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

    private void grant(Account user, String module, String... actions) {
        try (var ignored = TenantContext.use(user.tenant())) {
            var role = new Role();
            role.setTitle("Notification source test " + module);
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
        @Bean NotificationSourceContribution safetyAlerts() {
            var publicAction = new NotificationSourceContribution.Permission(AnnouncementBoard.MODULE_ALIAS, "boardPage");
            var restrictedAction = new NotificationSourceContribution.Permission(
                    AnnouncementService.MODULE_ALIAS, AnnouncementService.EDIT);
            return new NotificationSourceContribution(BUSINESS, true,
                    List.of(new NotificationSourceContribution.CountTarget("pending", "Pending alerts", publicAction),
                            new NotificationSourceContribution.CountTarget("restricted", "Restricted alerts", restrictedAction)),
                    List.of(new NotificationSourceContribution.DisplayTarget("standard", "Alert rows",
                            NotificationSourceContribution.DisplayMode.LIST, publicAction)));
        }
    }
}
