package net.ximatai.muyun.spring.boot;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpServer;
import net.ximatai.muyun.database.core.orm.*;
import net.ximatai.muyun.spring.common.identity.*;
import net.ximatai.muyun.spring.common.tenant.TenantContext;
import net.ximatai.muyun.spring.iam.federation.*;
import net.ximatai.muyun.spring.iam.organization.*;
import net.ximatai.muyun.spring.iam.position.*;
import net.ximatai.muyun.spring.iam.tenant.*;
import net.ximatai.muyun.spring.iam.user.*;
import net.ximatai.muyun.spring.platform.job.*;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.web.client.RestClient;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.*;

import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.concurrent.atomic.*;
import static org.assertj.core.api.Assertions.*;

/** Real vendor HTTP → directory job/IAM persistence → one-time login transaction/session. */
@Testcontainers
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
@SpringBootTest(classes = MuYunSpringApplication.class, webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class WeLinkFederationIT {
    @Container static final PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>("postgres:16-alpine");
    static final HttpServer vendor;
    static final AtomicInteger exchanges = new AtomicInteger();
    static final AtomicBoolean departed = new AtomicBoolean();
    static {
        try {
            vendor = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
            vendor.createContext("/", request -> {
                String path = request.getRequestURI().getPath();
                String body = switch (path) {
                    case "/api/auth/v2/tickets" -> "{\"code\":0,\"access_token\":\"application-ticket\",\"expires_in\":7200}";
                    case "/api/contact/v2/department/detail" -> request.getRequestURI().getQuery().contains("deptCode=team")
                            ? "{\"code\":0,\"data\":{\"deptCode\":\"team\",\"parentCode\":\"root\",\"deptNameCn\":\"Team\"}}"
                            : "{\"code\":0,\"data\":{\"deptCode\":\"root\",\"deptNameCn\":\"Company\"}}";
                    case "/api/contact/v2/department/list" -> request.getRequestURI().getQuery().contains("deptCode=0")
                            ? "{\"code\":0,\"data\":[{\"deptCode\":\"root\",\"parentCode\":\"0\",\"deptNameCn\":\"Company\"}]}"
                            : "{\"code\":0,\"hasMore\":0,\"data\":[{\"deptCode\":\"team\",\"parentCode\":\"root\",\"deptNameCn\":\"Team\"}]}";
                    case "/api/contact/v2/user/list" -> request.getRequestURI().getQuery().contains("deptCode=team")
                            ? "{\"code\":0,\"data\":[{\"userId\":\"alice\",\"userNameCn\":\"Alice\",\"employeeId\":\"WL001\",\"mainDeptCode\":\"team\",\"deptCodes\":[\"team\"],\"userStatus\":" + (departed.get() ? "6" : "3") + "}]}"
                            : "{\"code\":0,\"data\":[]}";
                    case "/api/oauth2/v1/token" -> exchanges.incrementAndGet() == 1
                            ? "{\"message\":\"success\",\"access_token\":\"user-token\"}" : "{\"message\":\"already redeemed\"}";
                    case "/api/auth/v1/userid" -> "{\"code\":0,\"userId\":\"alice\"}";
                    default -> "{\"code\":\"unknown\"}";
                };
                if (!path.endsWith("/tickets") && !path.endsWith("/token")) {
                    assertThat(request.getRequestHeaders().getFirst("x-wlk-Authorization"))
                            .isEqualTo(path.endsWith("/userid") ? "user-token" : "application-ticket");
                }
                byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
                request.sendResponseHeaders(200, bytes.length);
                request.getResponseBody().write(bytes);
                request.close();
            });
            vendor.start();
        } catch (Exception failure) { throw new ExceptionInInitializerError(failure); }
    }
    @AfterAll static void closeVendor() { vendor.stop(0); }
    @DynamicPropertySource static void properties(DynamicPropertyRegistry p) {
        p.add("spring.datasource.url", postgres::getJdbcUrl);
        p.add("spring.datasource.username", postgres::getUsername);
        p.add("spring.datasource.password", postgres::getPassword);
        p.add("muyun.database.repository-schema-mode", () -> "ENSURE");
        p.add("muyun.runtime.mode", () -> "development");
        p.add("muyun.iam.federation.enabled", () -> "true");
        p.add("muyun.iam.federation.welink.enabled", () -> "true");
        p.add("muyun.iam.federation.welink.allow-http-loopback", () -> "true");
        p.add("muyun.iam.federation.workbench-url", () -> "https://workbench.test/app/");
    }
    @Autowired net.ximatai.muyun.spring.starter.configuration.platform.JobNodeExecutor executor;
    @LocalServerPort int port;
    @Autowired TenantService tenants;
    @Autowired IdentityProviderService providers;
    @Autowired IdentityProviderDao providerRows;
    @Autowired TenantIdentityPolicyService policies;
    @Autowired DirectoryOrganizationImportService organizationImport;
    @Autowired OrganizationService organizations;
    @Autowired PositionCategoryService categories;
    @Autowired PositionService positions;
    @Autowired ExternalIdentityService identities;
    @Autowired ExternalLoginService logins;
    @Autowired JobService jobs;
    @Autowired JobRunDao jobRows;
    @Autowired DirectorySyncRunDao syncRows;
    @Autowired UserSessionDao sessions;
    @Autowired net.ximatai.muyun.spring.iam.department.DepartmentService departments;

    @Test void rejectsUnsafeProviderConfigurationBeforePersistenceWithoutAnyBindings() throws Exception {
        try (var current = CurrentUserContext.use(CurrentUser.systemUser("boundary-it", "boundary-it"));
             var system = TenantContext.system("identity provider boundary test")) {
            var provider = new IdentityProvider();
            provider.setId("welink_boundary_it"); provider.setTitle("Boundary"); provider.setProviderType("welink");
            provider.setClientSecretEnvironmentVariable("DATABASE_PASSWORD");
            assertThatThrownBy(() -> providers.insert(provider))
                    .isInstanceOf(net.ximatai.muyun.spring.common.exception.PlatformException.class)
                    .hasMessageContaining("MUYUN_[A-Z0-9_]+_CLIENT_SECRET");
            assertThat(providerRows.findById(provider.getId())).isNull();
            provider.setClientSecretEnvironmentVariable("MUYUN_WELINK_IT_CLIENT_SECRET");
            provider.setConfiguration("{\"apiBaseUrl\":\"https://attacker.test\"}");
            assertThatThrownBy(() -> providers.insert(provider))
                    .isInstanceOf(net.ximatai.muyun.spring.common.exception.PlatformException.class)
                    .hasMessageContaining("official origin");
            assertThat(providerRows.findById(provider.getId())).isNull();
            provider.setConfiguration(null);
            assertThatThrownBy(() -> providers.insert(provider))
                    .hasMessageContaining("external enterprise ID, application Client ID and secret environment variable are required");
            provider.setExternalEnterpriseId("test-enterprise");
            provider.setClientId("test-client");
            providers.insert(provider);
            assertThat(provider.getIdentityNamespace()).isEqualTo("welink:test-client");
            provider.setClientSecretEnvironmentVariable("DATABASE_PASSWORD");
            assertThatThrownBy(() -> providers.update(provider))
                    .isInstanceOf(net.ximatai.muyun.spring.common.exception.PlatformException.class)
                    .hasMessageContaining("MUYUN_[A-Z0-9_]+_CLIENT_SECRET");
            provider.setClientSecretEnvironmentVariable("MUYUN_WELINK_IT_CLIENT_SECRET");
            provider.setConfiguration("{\"apiBaseUrl\":\"https://attacker.test\"}");
            assertThatThrownBy(() -> providers.update(provider))
                    .isInstanceOf(net.ximatai.muyun.spring.common.exception.PlatformException.class)
                    .hasMessageContaining("official origin");
            var stored = providerRows.findById(provider.getId());
            assertThat(stored.getClientSecretEnvironmentVariable()).isEqualTo("MUYUN_WELINK_IT_CLIENT_SECRET");
            assertThat(stored.getConfiguration()).isNull();
        }
    }

    @Test void synchronizesThenLogsInAndRevokesAfterDeparture() throws Exception {
        executor.stop(); // Deterministic claims below; retain real job services, leases and handlers.
        try (var current = CurrentUserContext.use(CurrentUser.systemUser("welink-it", "welink-it"));
             var system = TenantContext.system("WeLink integration fixture")) {
            var tenant = new Tenant();
            tenant.setAlias("welink_it"); tenant.setTitle("WeLink tenant"); tenant.setEnabled(true);
            tenants.insert(tenant);
            var provider = new IdentityProvider();
            provider.setId("welink_it"); provider.setTitle("WeLink"); provider.setProviderType("welink");
            provider.setExternalEnterpriseId("test-enterprise");
            provider.setClientId("test-client"); provider.setClientSecretEnvironmentVariable("MUYUN_WELINK_IT_CLIENT_SECRET");
            provider.setConfiguration(new ObjectMapper().writeValueAsString(Map.of("apiBaseUrl",
                    "http://127.0.0.1:" + vendor.getAddress().getPort(), "departedStatuses", "6")));
            provider.setEnabled(true); providers.insert(provider);
            var rootRequest = new DirectoryOrganizationImportService.Source(provider.getId(), null);
            var childRequest = new DirectoryOrganizationImportService.Source(provider.getId(), "root");
            var roots = organizationImport.discover(tenant.getId(), rootRequest);
            assertThat(roots.available()).isTrue();
            assertThat(roots.nodes()).extracting(ExternalDirectoryProtocol.Department::id).containsExactly("root");
            assertThat(roots.approvedRoots()).isEmpty();
            assertThat(organizationImport.discover(tenant.getId(), childRequest).nodes())
                    .extracting(ExternalDirectoryProtocol.Department::id).containsExactly("team");
            try (var noActor = CurrentUserContext.without()) {
                assertThatThrownBy(() -> organizationImport.discover(tenant.getId(), rootRequest))
                        .isInstanceOf(net.ximatai.muyun.spring.common.exception.PlatformAccessDeniedException.class);
            }
            try (var scope = TenantContext.use(tenant.getId())) {
                var org = new Organization(); org.setCode("HQ"); org.setTitle("Headquarters"); organizations.insert(org);
                var category = new PositionCategory(); category.setCode("directory"); category.setTitle("Directory"); categories.insert(category);
                var position = new Position(); position.setCode("member"); position.setTitle("Member"); position.setCategoryId(category.getId()); positions.insert(position);
                var policy = new TenantIdentityPolicy(); policy.setProviderId(provider.getId()); policy.setEnabled(true);
                policy.setLoginEnabled(true); policy.setSyncEnabled(true); policy.setSyncScopeConfirmed(true);
                policy.setSyncPositionId(position.getId()); policy.setSyncExpression("0 0 * * * *");
                policy.setSyncRoots(new ObjectMapper().writeValueAsString(List.of(new DirectorySyncConfiguration.Root("root", org.getId()))));
                assertThat(TransactionSynchronizationManager.isActualTransactionActive()).isFalse();
                policies.insert(policy);
                String run = policies.synchronize(policy.getId(), false);
                assertThat(jobs.runOne(DirectorySyncJob.CHANNEL, "welink-it")).isTrue();
                assertThat(jobRows.findById(run).getResultCode())
                        .as("Sync diagnostics: %s", syncRows.query(Criteria.of().eq("jobRunId", run), new PageRequest(0, 1))
                                .stream().map(row -> row.getFailedPages() + " " + row.getStatistics()).toList())
                        .isEqualTo("DIRECTORY_COMPLETED");
                var binding = identities.list(Criteria.of().eq("providerId", provider.getId()), new PageRequest(0, 10)).getFirst();
                assertThat(binding.getExternalEnterpriseId()).isEqualTo("test-enterprise");
                assertThat(binding.getSourceStatus()).isEqualTo("active");
                var department = departments.listRaw(Criteria.of(), new PageRequest(0, 1)).getFirst();
                // Internal source commands must not turn ordinary background mutations into authorized writes.
                try (var background = TenantContext.tenantSystem(tenant.getId(), "test.other-job");
                     var noActor = CurrentUserContext.without()) {
                    assertThatThrownBy(() -> departments.update(department))
                            .isInstanceOf(net.ximatai.muyun.spring.common.exception.PlatformAccessDeniedException.class);
                }
                var start = logins.startLogin(tenant.getId(), provider.getId());
                assertThat(start.qrCode().providerType()).isEqualTo("welink");
                var completion = logins.complete(provider.getId(), start.state(), start.browserProof(),
                        Map.of("code", "one-time-code", "state", start.state()), "127.0.0.1", "WeLink IT");
                assertThat(completion.status()).isEqualTo(ExternalLoginStatus.SUCCEEDED);
                assertThat(completion.login().currentUser().userId()).isEqualTo(binding.getUserId());
                var profile = RestClient.create("http://127.0.0.1:" + port).get().uri("/api/iam.auth/profile")
                        .headers(headers -> headers.setBearerAuth(completion.login().token()))
                        .retrieve().body(com.fasterxml.jackson.databind.JsonNode.class);
                assertThat(profile).isNotNull();
                assertThat(profile.path("employee").path("organizationTitle").asText()).isEqualTo("Headquarters");
                assertThat(profile.path("employee").path("departmentTitle").asText()).isEqualTo("Team");
                assertThatThrownBy(() -> logins.complete(provider.getId(), start.state(), start.browserProof(),
                        Map.of("code", "one-time-code", "state", start.state()), "127.0.0.1", "WeLink IT"));
                assertThat(exchanges).hasValue(1);
                String repeatedRun = policies.synchronize(policy.getId(), false);
                assertThat(jobs.runOne(DirectorySyncJob.CHANNEL, "welink-it")).isTrue();
                assertThat(jobRows.findById(repeatedRun).getResultCode()).isEqualTo("DIRECTORY_COMPLETED");
                assertThat(identities.list(Criteria.of().eq("providerId", provider.getId()), new PageRequest(0, 10)))
                        .hasSize(1);
                departed.set(true);
                String departureRun = policies.synchronize(policy.getId(), false);
                assertThat(jobs.runOne(DirectorySyncJob.CHANNEL, "welink-it")).isTrue();
                assertThat(jobRows.findById(departureRun).getResultCode())
                        .as("Departure diagnostics: %s", syncRows.query(Criteria.of().eq("jobRunId", departureRun), new PageRequest(0, 1))
                                .stream().map(row -> row.getFailedPages() + " " + row.getStatistics()).toList())
                        .isEqualTo("DIRECTORY_COMPLETED");
                assertThat(identities.select(binding.getId()).getSourceStatus()).isEqualTo("departed");
                assertThat(sessions.query(Criteria.of().eq("userId", binding.getUserId()), new PageRequest(0, 10)))
                        .allSatisfy(session -> assertThat(session.getRevokedAt()).isNotNull());
            }
        }
    }
}
