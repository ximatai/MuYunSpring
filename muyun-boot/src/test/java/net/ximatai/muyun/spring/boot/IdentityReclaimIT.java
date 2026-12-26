package net.ximatai.muyun.spring.boot;

import com.fasterxml.jackson.databind.JsonNode;
import net.ximatai.muyun.spring.iam.federation.ExternalIdentityReclaimProtection;
import net.ximatai.muyun.spring.iam.role.DefaultTenantRoleProvisioner;
import net.ximatai.muyun.spring.web.CurrentUserWebFilter;
import net.ximatai.muyun.spring.common.identity.CurrentUser;
import net.ximatai.muyun.spring.common.identity.CurrentUserContext;
import net.ximatai.muyun.spring.common.tenant.TenantContext;
import net.ximatai.muyun.spring.iam.federation.*;
import net.ximatai.muyun.spring.iam.organization.*;
import net.ximatai.muyun.spring.iam.department.*;
import net.ximatai.muyun.spring.iam.position.*;
import net.ximatai.muyun.spring.iam.role.*;
import net.ximatai.muyun.spring.iam.tenant.Tenant;
import net.ximatai.muyun.spring.iam.user.PasswordStatus;
import net.ximatai.muyun.spring.iam.user.UserAccount;
import net.ximatai.muyun.spring.iam.user.UserAccountService;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import java.util.List;
import java.util.Map;
import static org.assertj.core.api.Assertions.assertThat;

class IdentityReclaimIT extends FederationHttpFixture {
    private static final String RECLAIM_PATH = "/iam.external_identity/reclaim";

    @Test
    void bulkReclaimReviewsFortyFourAndKeepsTheBusinessProtectedIdentityUsable() throws Exception {
        var fixture = reclaimFixture("reclaim_roster", 44);
        var selected = reclaimBindings(fixture.provider());
        var keep = selected.getFirst();
        reclaimProtection.decisions.put(keep.id(), ExternalIdentityReclaimProtection.Decision.PROTECT);
        try {
            String token = reclaimSystemToken();
            var candidates = initializationExchange(HttpMethod.GET, RECLAIM_PATH + "/candidates?providerId="
                    + fixture.provider() + "&size=10", null, token);
            assertThat(candidates.getStatusCode()).isEqualTo(HttpStatus.OK);
            assertThat(candidates.getBody().path("records").size()).isEqualTo(10);
            assertThat(candidates.getBody().path("total").asInt()).isEqualTo(44);
            var reviewed = reclaimPreview(fixture.provider(), selected, token);
            String id = reviewed.path("id").asText();
            assertThat(reclaimRow(reviewed, keep.id()).path("reason").asText()).isEqualTo("BUSINESS_REFERENCE");
            assertThat(reclaimRow(reviewed, selected.get(1).id()).path("decision").asText()).isEqualTo("EXCEPTION_REQUIRED");
            var body = Map.of("abandonBindingIds", selected.stream().skip(1).map(ReclaimBinding::id).toList());
            String path = RECLAIM_PATH + "/" + id + "/confirmWithAbandonment";
            var appended = initializationExchange(HttpMethod.POST, path,
                    Map.of("abandonBindingIds", List.of(selected.get(1).id(), keep.id())), token);
            assertThat(appended.getStatusCode().is4xxClientError()).isTrue();
            assertThat(initializationExchange(HttpMethod.POST, path, Map.of("abandonBindingIds", List.of("added-after-preview")), token)
                    .getStatusCode().is4xxClientError()).isTrue();
            String job;
            try (var executor = java.util.concurrent.Executors.newVirtualThreadPerTaskExecutor()) {
                var first = executor.submit(() -> directoryJobReceipt(path, body, token, MediaType.TEXT_PLAIN, TENANT));
                var replay = executor.submit(() -> directoryJobReceipt(path, body, token, MediaType.TEXT_PLAIN, TENANT));
                job = first.get();
                assertThat(replay.get()).isEqualTo(job);
            }
            assertThat(jobs.runOne(DirectorySyncJob.CHANNEL, "reclaim-roster")).isTrue();
            assertThat(jobRuns.findById(job).getStatus()).isEqualTo("PARTIAL");
            var result = reclaimReview(id, token);
            assertThat(reclaimRow(result, keep.id()).path("outcome").asText()).isEqualTo("PROTECTED");
            for (var removed : selected.subList(1, selected.size())) {
                var resultRow = reclaimRow(result, removed.id());
                assertThat(resultRow.path("outcome").asText()).isEqualTo("RECLAIMED");
                assertThat(resultRow.path("abandonmentApproved").asBoolean()).isTrue();
                assertThat(count("iam_user", "id", removed.userId())).isEqualTo(1);
                assertThat(count("iam_employee_account", "user_id", removed.userId())).isEqualTo(1);
            }
            assertThat(count("iam_external_identity", "provider_id", fixture.provider())).isEqualTo(1);
            assertThat(count("iam_directory_rebind_block", "provider_id", fixture.provider())).isEqualTo(43);
            assertThat(count("iam_employment_role_grant", "source_provider_id", fixture.provider())).isEqualTo(1);
            runReclaimDirectory(fixture);
            assertThat(count("iam_external_identity", "provider_id", fixture.provider())).isEqualTo(1);
            var login = provisioningScan(fixture.provider(), keep.externalId()).path("result");
            assertThat(login.path("status").asText()).isEqualTo("succeeded");
            assertThat(login.path("login").path("token").asText()).isNotBlank();
        } finally {
            reclaimProtection.decisions.clear();
        }
    }

    @Test
    void bulkReclaimRechecksRuntimeProtectionAndRollsBackOnlyTheFailingRow() {
        var fixture = reclaimFixture("reclaim_runtime", 6);
        var selected = reclaimBindings(fixture.provider());
        var afterScan = selected.get(0);
        var stale = selected.get(1);
        var gone = selected.get(2);
        var unknown = selected.get(3);
        var failed = selected.get(4);
        var success = selected.get(5);
        try (var actor = CurrentUserContext.use(CurrentUser.systemUser("reclaim-fixture", "Test"));
             var tenant = TenantContext.use(TENANT)) {
            userAccountService.changePassword(success.userId(), PASSWORD);
        }
        String token = reclaimSystemToken();
        var reviewed = reclaimPreview(fixture.provider(), selected, token);
        assertThat(reclaimRow(reviewed, success.id()).path("decision").asText()).isEqualTo("ELIGIBLE");
        var id = reviewed.path("id").asText();
        var body = Map.of("abandonBindingIds", selected.subList(0, 5).stream().map(ReclaimBinding::id).toList());
        String job = directoryJobReceipt(RECLAIM_PATH + "/" + id + "/confirmWithAbandonment",
                body, token, MediaType.TEXT_PLAIN, TENANT);
        assertThat(provisioningScan(fixture.provider(), afterScan.externalId()).path("result").path("status").asText())
                .isEqualTo("succeeded");
        jdbcTemplate.update("update iam_external_identity set version=version+1 where id=?", stale.id());
        try (var actor = CurrentUserContext.use(CurrentUser.systemUser("reclaim-fixture", "Test"));
             var tenant = TenantContext.use(TENANT)) {
            assertThat(externalIdentityService.delete(gone.id(), gone.version())).isEqualTo(1);
        }
        String failedSession = expiredReclaimSession(failed);
        String successSession = expiredReclaimSession(success);
        reclaimProtection.throwFor = unknown.id();
        jdbcTemplate.execute("""
                create function fail_iam_reclaim_fixture() returns trigger language plpgsql as $$
                begin
                  if new.outcome = 'RECLAIMED' and new.binding_id = TG_ARGV[0] then
                    raise exception 'synthetic reclaim result persistence failure';
                  end if;
                  return new;
                end $$;
                """);
        try {
            jdbcTemplate.execute("create trigger fail_iam_reclaim_fixture before update on iam_external_identity_reclaim_item "
                    + "for each row execute function fail_iam_reclaim_fixture('" + failed.id() + "')");
            assertThat(jobs.runOne(DirectorySyncJob.CHANNEL, "reclaim-runtime")).isTrue();
            assertThat(jobRuns.findById(job).getStatus()).isEqualTo("PARTIAL");
            var result = reclaimReview(id, token);
            assertReclaimOutcome(result, afterScan, "PROTECTED", "ACTIVE_SESSION");
            assertReclaimOutcome(result, stale, "STALE", "BINDING_CHANGED");
            assertReclaimOutcome(result, gone, "ALREADY_RECLAIMED", "BINDING_GONE");
            assertReclaimOutcome(result, unknown, "PROTECTED", "REFERENCE_CHECK_UNAVAILABLE");
            assertReclaimOutcome(result, failed, "FAILED", "ROW_ROLLED_BACK");
            assertReclaimOutcome(result, success, "RECLAIMED", "UNBOUND");
            assertThat(count("iam_external_identity", "id", failed.id())).isEqualTo(1);
            assertThat(count("iam_directory_rebind_block", "external_user_id", failed.externalId())).isZero();
            assertThat(count("iam_external_identity", "id", success.id())).isZero();
            assertThat(jdbcTemplate.queryForObject("select revoked_at is null from iam_user_session where id = ?", Boolean.class, failedSession)).isTrue();
            assertThat(jdbcTemplate.queryForObject("select revoked_at is not null from iam_user_session where id = ?", Boolean.class, successSession)).isTrue();
            assertThat(jdbcTemplate.queryForObject("""
                    select count(*) from iam_employee_position p join iam_employee_account a on a.employee_id = p.employee_id
                    where a.user_id = ? and p.source_provider_id = ? and p.source_status = 'active'
                    """, Integer.class, failed.userId(), fixture.provider())).isEqualTo(1);
            assertThat(jdbcTemplate.queryForObject("""
                    select count(*) from iam_employment_role_grant g
                    join iam_employee_position p on p.id = g.employee_position_id
                    join iam_employee_account a on a.employee_id = p.employee_id
                    where a.user_id = ? and g.source_provider_id = ? and g.deleted = false
                    """, Integer.class, failed.userId(), fixture.provider())).isEqualTo(1);
        } finally {
            reclaimProtection.throwFor = null;
            jdbcTemplate.execute("drop trigger if exists fail_iam_reclaim_fixture on iam_external_identity_reclaim_item");
            jdbcTemplate.execute("drop function fail_iam_reclaim_fixture()");
        }
    }

    @Test
    void bulkReclaimRejectsForeignSourceTenantAndExpiryAndRechecksWithdrawnRole() {
        var fixture = reclaimFixture("reclaim_permissions", 1);
        var selected = reclaimBindings(fixture.provider());
        var item = selected.getFirst();
        String userId;
        String roleId;
        try (var actor = CurrentUserContext.use(CurrentUser.systemUser("reclaim-fixture", "Test"));
             var tenant = TenantContext.use(TENANT)) {
            var admin = new UserAccount();
            admin.setUsername("reclaim-operator");
            admin.setPasswordStatus(PasswordStatus.NORMAL);
            userId = userAccountService.createUser(admin, PASSWORD);
            roleId = applicationContext.getBean(DefaultTenantRoleProvisioner.class)
                    .grantTenantAdminRoleToUser(TENANT, userId).getId();
        }
        String token = passwordLogin("reclaim-operator");
        var foreignSource = initializationExchange(HttpMethod.POST, RECLAIM_PATH + "/preview",
                reclaimRequest(PROVIDER, selected), token);
        assertThat(foreignSource.getStatusCode().is4xxClientError()).isTrue();
        String otherTenant = "reclaim_foreign_it";
        try (var actor = CurrentUserContext.use(CurrentUser.systemUser("reclaim-fixture", "Test"));
             var system = TenantContext.system("reclaim tenant HTTP fixture")) {
            var tenant = new Tenant(); tenant.setAlias(otherTenant); tenant.setTitle("Reclaim foreign tenant");
            tenantService.insert(tenant);
        }
        var headers = new HttpHeaders();
        headers.setBearerAuth(reclaimSystemToken());
        headers.set(CurrentUserWebFilter.TENANT_HEADER, otherTenant);
        var foreignTenant = restTemplate.exchange(RECLAIM_PATH + "/preview", HttpMethod.POST,
                new HttpEntity<>(reclaimRequest(fixture.provider(), selected), headers), JsonNode.class);
        assertThat(foreignTenant.getStatusCode().is4xxClientError()).isTrue();
        var expired = reclaimPreview(fixture.provider(), selected, token).path("id").asText();
        jdbcTemplate.update("update iam_external_identity_reclaim_batch set expires_at = now() - interval '1 second' where id = ?", expired);
        var body = Map.of("abandonBindingIds", List.of(item.id()));
        assertReclaimUnavailable(expired, token, body);

        var reviewed = reclaimPreview(fixture.provider(), selected, token).path("id").asText();
        String job = directoryJobReceipt(RECLAIM_PATH + "/" + reviewed + "/confirmWithAbandonment", body, token, MediaType.TEXT_PLAIN, TENANT);
        jdbcTemplate.update("update iam_external_identity_reclaim_batch set expires_at = now() - interval '1 second' where id = ?", reviewed);
        var recent = initializationExchange(HttpMethod.GET, RECLAIM_PATH + "/candidates", null, token);
        assertThat(recent.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(recent.getBody().path("recent").valueStream().map(row -> row.path("id").asText()))
                .contains(reviewed).doesNotContain(expired);
        String retentionJob;
        try (var actor = CurrentUserContext.use(CurrentUser.systemUser("reclaim-retention-fixture", "Test"));
             var system = TenantContext.system("Synthetic reclaim retention")) {
            retentionJob = jobs.enqueue(DirectorySyncRetentionJob.TYPE, null, Map.of(), null).getId();
        }
        runQueuedJob(retentionJob, "default", "reclaim-retention", "SUCCEEDED");
        assertThat(count("iam_external_identity_reclaim_batch", "id", expired)).isZero();
        assertThat(count("iam_external_identity_reclaim_item", "batch_id", expired)).isZero();
        assertReclaimUnavailable(expired, token, body);
        assertThat(reclaimReview(reviewed, token).path("jobRunId").asText()).isEqualTo(job);
        assertThat(directoryJobReceipt(RECLAIM_PATH + "/" + reviewed + "/confirmWithAbandonment", body, token,
                MediaType.TEXT_PLAIN, TENANT)).isEqualTo(job);
        String grantId = jdbcTemplate.queryForObject("select id from iam_account_role_grant where user_id=? and role_id=?",
                String.class, userId, roleId);
        try (var actor = CurrentUserContext.use(CurrentUser.systemUser("reclaim-fixture", "Test"));
             var tenant = TenantContext.use(TENANT)) {
            assertThat(roles.deleteAccountRoleGrant(roleId, grantId, TENANT)).isEqualTo(1);
        }
        runQueuedJob(job, DirectorySyncJob.CHANNEL, "reclaim-revoked", "PARTIAL");
        assertThat(count("iam_external_identity", "id", item.id())).isEqualTo(1);
        assertThat(jdbcTemplate.queryForObject("select outcome_reason from iam_external_identity_reclaim_item where batch_id=?",
                String.class, reviewed)).isEqualTo("PERMISSION_WITHDRAWN");
    }

    private void assertReclaimUnavailable(String id, String token, Map<String, List<String>> body) {
        var review = initializationExchange(HttpMethod.GET, RECLAIM_PATH + "/" + id, null, token);
        assertThat(review.getStatusCode()).isEqualTo(HttpStatus.GONE);
        assertThat(review.getBody().path("code").asText()).isEqualTo("RECLAIM_PREVIEW_UNAVAILABLE");
        var headers = new HttpHeaders();
        headers.setBearerAuth(token);
        headers.setAccept(List.of(MediaType.TEXT_PLAIN));
        headers.set(CurrentUserWebFilter.TENANT_HEADER, TENANT);
        var confirmation = restTemplate.exchange(RECLAIM_PATH + "/" + id + "/confirmWithAbandonment",
                HttpMethod.POST, new HttpEntity<>(body, headers), JsonNode.class);
        assertThat(confirmation.getStatusCode()).isEqualTo(HttpStatus.GONE);
        assertThat(confirmation.getBody().path("code").asText()).isEqualTo("RECLAIM_PREVIEW_UNAVAILABLE");
    }

    private ProvisioningFixture reclaimFixture(String id, int size) {
        statusProtocol.failAfterPeoplePage = false;
        var fixture = provisioningFixture(id, ProvisioningMode.DISABLED);
        statusProtocol.directoryPeople = java.util.stream.IntStream.range(0, size)
                .mapToObj(index -> id + "-member-" + String.format("%02d", index)).toList();
        runReclaimDirectory(fixture);
        return fixture;
    }

    private void runReclaimDirectory(ProvisioningFixture fixture) {
        try (var actor = CurrentUserContext.use(CurrentUser.systemUser("reclaim-fixture", "Test"));
             var tenant = TenantContext.use(TENANT)) {
            tenantIdentityPolicyService.synchronize(fixture.policy(), false);
        }
        assertThat(jobs.runOne(DirectorySyncJob.CHANNEL, "reclaim-fixture")).isTrue();
    }

    private record ReclaimBinding(String id, int version, String userId, String externalId) {}

    private List<ReclaimBinding> reclaimBindings(String providerId) {
        return jdbcTemplate.query("""
                select id, version, user_id, external_user_id from iam_external_identity
                where tenant_id=? and provider_id=? order by external_user_id
                """, (row, index) -> new ReclaimBinding(row.getString(1), row.getInt(2), row.getString(3), row.getString(4)),
                TENANT, providerId);
    }

    private String reclaimSystemToken() {
        jdbcTemplate.update("update iam_user set password_status='NORMAL' where id=?", UserAccountService.PLATFORM_SUPER_ADMIN_USER_ID);
        var login = post("/iam.auth/login", Map.of("username", "admin", "password", "admin123"), null);
        assertThat(login.getStatusCode()).isEqualTo(HttpStatus.OK);
        return login.getBody().path("token").asText();
    }

    private static Map<String, Object> reclaimRequest(String provider, List<ReclaimBinding> bindings) {
        return Map.of("providerId", provider, "reason", "Synthetic retired directory relationships",
                "bindings", bindings.stream().map(row -> Map.of("id", row.id(), "version", row.version())).toList());
    }

    private JsonNode reclaimPreview(String provider, List<ReclaimBinding> bindings, String token) {
        var response = initializationExchange(HttpMethod.POST, RECLAIM_PATH + "/preview", reclaimRequest(provider, bindings), token);
        assertThat(response.getStatusCode()).as("%s", response.getBody()).isEqualTo(HttpStatus.OK);
        return response.getBody();
    }

    private JsonNode reclaimReview(String id, String token) {
        var response = initializationExchange(HttpMethod.GET, RECLAIM_PATH + "/" + id, null, token);
        assertThat(response.getStatusCode()).as("%s", response.getBody()).isEqualTo(HttpStatus.OK);
        return response.getBody();
    }

    private static JsonNode reclaimRow(JsonNode batch, String id) {
        return batch.path("rows").valueStream().filter(row -> id.equals(row.path("bindingId").asText())).findFirst().orElseThrow();
    }

    private static void assertReclaimOutcome(JsonNode batch, ReclaimBinding binding, String outcome, String reason) {
        var row = reclaimRow(batch, binding.id());
        assertThat(row.path("outcome").asText()).isEqualTo(outcome);
        assertThat(row.path("outcomeReason").asText()).isEqualTo(reason);
    }

    private String expiredReclaimSession(ReclaimBinding binding) {
        String id = java.util.UUID.randomUUID().toString().replace("-", "");
        jdbcTemplate.update("""
                insert into iam_user_session (id, tenant_id, user_id, username, token_hash, issued_at, expires_at,
                  max_expires_at, version, deleted, created_at, updated_at)
                values (?, ?, ?, ?, ?, now() - interval '2 hours', now() - interval '1 hour',
                  now() - interval '1 hour', 0, false, now(), now())
                """, id, TENANT, binding.userId(), binding.externalId(), sha256(id));
        return id;
    }
}
