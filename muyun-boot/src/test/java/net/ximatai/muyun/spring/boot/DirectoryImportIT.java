package net.ximatai.muyun.spring.boot;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import net.ximatai.muyun.spring.iam.role.DefaultTenantRoleProvisioner;
import net.ximatai.muyun.spring.web.CurrentUserWebFilter;
import net.ximatai.muyun.spring.iam.organization.Organization;
import net.ximatai.muyun.spring.iam.position.Position;
import net.ximatai.muyun.spring.iam.role.Role;
import net.ximatai.muyun.spring.iam.federation.MockExternalDirectoryProtocol;
import net.ximatai.muyun.database.core.orm.Criteria;
import net.ximatai.muyun.database.core.orm.PageRequest;
import net.ximatai.muyun.spring.common.identity.CurrentUser;
import net.ximatai.muyun.spring.common.identity.CurrentUserContext;
import net.ximatai.muyun.spring.common.tenant.TenantContext;
import net.ximatai.muyun.spring.iam.federation.*;
import net.ximatai.muyun.spring.iam.organization.*;
import net.ximatai.muyun.spring.iam.department.*;
import net.ximatai.muyun.spring.iam.position.*;
import net.ximatai.muyun.spring.iam.role.*;
import net.ximatai.muyun.spring.iam.federation.ExternalDirectoryProtocol;
import net.ximatai.muyun.spring.iam.federation.ExternalIdentity;
import net.ximatai.muyun.spring.iam.federation.ExternalIdentityBindingSource;
import net.ximatai.muyun.spring.iam.federation.IdentityProvider;
import net.ximatai.muyun.spring.iam.federation.MockExternalLoginProtocol;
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
import java.time.Instant;
import java.util.List;
import java.util.Map;
import static org.assertj.core.api.Assertions.assertThat;

class DirectoryImportIT extends FederationHttpFixture {
    @Test
    void directorySubmissionPreservesRawJobIdAndTenantAdministratorCanOpenJob() {
        var fixture = provisioningFixture("directory_receipt", ProvisioningMode.AUTO);
        String username = "directory-receipt-admin";
        try (var actor = CurrentUserContext.use(CurrentUser.systemUser("directory-receipt-it", "Test"));
             var tenant = TenantContext.use(TENANT)) {
            var admin = new UserAccount();
            admin.setUsername(username);
            admin.setEnabled(true);
            admin.setPasswordStatus(PasswordStatus.NORMAL);
            userAccountService.createUser(admin, PASSWORD);
            applicationContext.getBean(net.ximatai.muyun.spring.iam.role.DefaultTenantRoleProvisioner.class)
                    .grantTenantAdminRoleToUser(TENANT, admin.getId());
        }
        String token = passwordLogin(username);
        String policyPath = "/iam.tenant_identity_policy/" + fixture.policy();
        for (String action : List.of("preview", "synchronize")) {
            String path = policyPath + "/" + action;
            String jobRunId = directoryJobReceipt(path, Map.of(), token, MediaType.APPLICATION_JSON);
            assertThat(directoryJobReceipt(path, Map.of(), token, MediaType.TEXT_PLAIN)).isEqualTo(jobRunId);
            assertCanOpenDirectoryJob(jobRunId, token);
        }

        try (var actor = CurrentUserContext.use(CurrentUser.systemUser("directory-receipt-it", "Test"));
             var tenant = TenantContext.use(TENANT)) {
            var policy = tenantIdentityPolicyService.select(fixture.policy());
            policy.setSyncRoots("[]");
            tenantIdentityPolicyService.update(policy);
        }
        assertCanOpenDirectoryJob(directoryJobReceipt(policyPath + "/preview", Map.of(), token, MediaType.TEXT_PLAIN), token);
        var report = post(policyPath + "/scopeImpact", Map.of(), token);
        assertThat(report.getStatusCode()).isEqualTo(HttpStatus.OK);
        String scopeId = report.getBody().path("scopeId").asText();
        String topicRunId = report.getBody().path("runId").asText();
        assertThat(scopeId).isNotBlank();
        assertThat(topicRunId).isNotBlank();
        String confirmedJob = directoryJobReceipt(policyPath + "/confirmScope",
                Map.of("scopeId", scopeId, "runId", topicRunId), token, MediaType.TEXT_PLAIN);
        assertThat(confirmedJob).isNotEqualTo(topicRunId);
        assertCanOpenDirectoryJob(confirmedJob, token);
    }

    @Test
    void organizationImportWritesOnlyReviewedNodesAndReusesTheirMappings() throws Exception {
        String providerId = "organization_import_http";
        var mapper = new ObjectMapper();
        try (var phase = TestPhase.start("directory.seed");
             var actor = CurrentUserContext.use(CurrentUser.systemUser("organization-import-it", "Test"));
             var system = TenantContext.system("organization import HTTP fixture")) {
            var provider = new IdentityProvider();
            provider.setId(providerId);
            provider.setTitle(providerId);
            provider.setProviderType(MockExternalLoginProtocol.PROVIDER_TYPE);
            provider.setExternalEnterpriseId(providerId);
            provider.setIdentityNamespace(providerId);
            var people = new java.util.ArrayList<>(List.of(
                            new ExternalDirectoryProtocol.Person("mapped-team", "Mapped employee", "OI101", "team", List.of("team", "branch"), "active", null, null),
                            new ExternalDirectoryProtocol.Person("mapped-direct", "Direct employee", "OI102", "branch", List.of("branch", "team"), "active", null, null),
                            new ExternalDirectoryProtocol.Person("mapped-missing", "Missing primary", "OI103", "excluded", List.of("excluded", "team"), "active", null, null),
                            new ExternalDirectoryProtocol.Person("mapped-parent", "Unassigned employee", "OI104", "pilot", List.of("pilot"), "active", null, null),
                            new ExternalDirectoryProtocol.Person("mapped-other", "Added employee", "OI105", "other", List.of("other"), "active", null, null)));
            for (int index = 0; index < 42; index++)
                people.add(new ExternalDirectoryProtocol.Person("original-" + index, "Original " + index,
                        "ORIG-" + index, "team", List.of("team"), "active", null, null));
            for (int index = 0; index < 4; index++)
                people.add(new ExternalDirectoryProtocol.Person("additional-" + index, "Additional " + index,
                        "ADD-" + index, "other", List.of("other"), "active", null, null));
            var directory = new net.ximatai.muyun.spring.iam.federation.MockExternalDirectoryProtocol.Data(
                    List.of(new ExternalDirectoryProtocol.Department("enterprise", null, "Company"),
                            new ExternalDirectoryProtocol.Department("pilot", "enterprise", "Import parent"),
                            new ExternalDirectoryProtocol.Department("branch", "pilot", "Import branch"),
                            new ExternalDirectoryProtocol.Department("intermediate", "branch", "Omitted intermediate"),
                            new ExternalDirectoryProtocol.Department("team", "intermediate", "Import team"),
                            new ExternalDirectoryProtocol.Department("excluded", "pilot", "Omitted sibling"),
                            new ExternalDirectoryProtocol.Department("other", "enterprise", "Other division")),
                    people,
                    List.of());
            provider.setConfiguration(mapper.writeValueAsString(Map.of("directory", mapper.writeValueAsString(directory))));
            identityProviderService.insert(provider);
        }
        jdbcTemplate.update("update iam_user set password_status = 'NORMAL' where id = ?",
                UserAccountService.PLATFORM_SUPER_ADMIN_USER_ID);
        var login = post("/iam.auth/login", Map.of("username", "admin", "password", "admin123"), null);
        String token = login.getBody().path("token").asText();
        assertThat(token).isNotBlank();
        String path = "/iam.tenant_identity_policy/initialization/" + TENANT;
        var source = Map.of("providerId", providerId, "rootId", "pilot");
        assertThat(exchange(HttpMethod.POST, path + "/organization-root", source, passwordLogin("alice")).getStatusCode())
                .isEqualTo(HttpStatus.FORBIDDEN);
        var root = initializationExchange(HttpMethod.POST, path + "/organization-root", source, token);
        assertThat(root.getStatusCode()).as("root lookup: %s", root.getBody()).isEqualTo(HttpStatus.OK);
        assertThat(root.getBody().toString()).contains("Company", "Import parent").doesNotContain("Other division");
        assertThat(initializationExchange(HttpMethod.POST, path + "/organization-tree", source, token).getStatusCode())
                .isEqualTo(HttpStatus.FORBIDDEN);
        var browsed = initializationExchange(HttpMethod.POST, path + "/organization-browse", source, token);
        assertThat(browsed.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(browsed.getBody().path("nodes").toString()).contains("Import team").doesNotContain("Other division");
        assertThat(initializationExchange(HttpMethod.POST, path + "/organization-browse",
                Map.of("providerId", providerId, "rootId", "other"), token).getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
        assertThat(exchange(HttpMethod.POST, path + "/organization-browse", source, passwordLogin("alice")).getStatusCode())
                .isEqualTo(HttpStatus.FORBIDDEN);
        assertThat(initializationExchange(HttpMethod.POST, path + "/organization-tree", source, token).getStatusCode())
                .isEqualTo(HttpStatus.FORBIDDEN);
        for (String department : List.of("pilot", "other")) {
            var grant = initializationExchange(HttpMethod.POST, path + "/grant",
                    Map.of("providerId", providerId, "departmentIds", List.of(department), "append", true), token);
            assertThat(grant.getStatusCode()).as("grant: %s", grant.getBody()).isEqualTo(HttpStatus.OK);
        }
        var tree = initializationExchange(HttpMethod.POST, path + "/organization-tree", source, token);
        assertThat(tree.getStatusCode()).as("visible tree: %s", tree.getBody()).isEqualTo(HttpStatus.OK);
        assertThat(tree.getBody().path("nodes").toString()).contains("Omitted intermediate").doesNotContain("Other division");
        var invalid = Map.of("providerId", providerId, "rootId", "pilot", "nodes", List.of(
                Map.of("id", "branch", "kind", "ORGANIZATION"),
                Map.of("id", "team", "kind", "DEPARTMENT"),
                Map.of("id", "other", "kind", "ORGANIZATION")));
        assertThat(initializationExchange(HttpMethod.POST, path + "/organization-preview", invalid, token).getStatusCode())
                .isEqualTo(HttpStatus.FORBIDDEN);
        String localOrganization;
        try (var phase = TestPhase.start("directory.seed");
             var actor = CurrentUserContext.use(CurrentUser.systemUser("organization-import-it", "Test"));
             var tenant = TenantContext.use(TENANT)) {
            var organization = new Organization();
            organization.setCode(providerId);
            organization.setTitle("Import existing target");
            localOrganization = organizations.insert(organization);
        }
        var invalidHierarchy = Map.of("providerId", providerId, "rootId", "pilot", "nodes", List.of(
                Map.of("id", "pilot", "kind", "DEPARTMENT", "organizationId", localOrganization),
                Map.of("id", "branch", "kind", "ORGANIZATION")));
        var invalidPreview = initializationExchange(HttpMethod.POST, path + "/organization-preview", invalidHierarchy, token);
        assertThat(invalidPreview.getStatusCode()).as("invalid hierarchy: %s", invalidPreview.getBody()).isEqualTo(HttpStatus.OK);
        assertThat(invalidPreview.getBody().path("fingerprint").isNull()).isTrue();
        assertThat(invalidPreview.getBody().path("rows").get(1).path("action").asText()).isEqualTo("CONFLICT");
        var plan = Map.of("providerId", providerId, "rootId", "pilot", "nodes", List.of(
                Map.of("id", "team", "kind", "DEPARTMENT"),
                Map.of("id", "branch", "kind", "ORGANIZATION"),
                Map.of("id", "pilot", "kind", "ORGANIZATION")));
        var preview = initializationExchange(HttpMethod.POST, path + "/organization-preview", plan, token);
        assertThat(preview.getStatusCode()).as("preview: %s", preview.getBody()).isEqualTo(HttpStatus.OK);
        assertThat(preview.getBody().path("rows").get(2).path("parentId").asText()).isEqualTo("branch");
        String fingerprint = preview.getBody().path("fingerprint").asText();
        assertThat(fingerprint).isNotBlank();
        assertThat(count("iam_directory_organization_import_mapping", "provider_id", providerId)).isZero();
        var changedPlan = Map.of("providerId", providerId, "rootId", "pilot", "nodes", List.of(
                Map.of("id", "pilot", "kind", "ORGANIZATION", "title", "Changed after preview"),
                Map.of("id", "branch", "kind", "ORGANIZATION"),
                Map.of("id", "team", "kind", "DEPARTMENT")));
        var stale = initializationExchange(HttpMethod.POST, path + "/organization-import",
                Map.of("selection", changedPlan, "fingerprint", fingerprint), token);
        assertThat(stale.getStatusCode().is4xxClientError()).as("stale preview: %s", stale.getBody()).isTrue();
        assertThat(count("iam_directory_organization_import_mapping", "provider_id", providerId)).isZero();
        var applied = initializationExchange(HttpMethod.POST, path + "/organization-import",
                Map.of("selection", plan, "fingerprint", fingerprint), token);
        assertThat(applied.getStatusCode()).as("apply: %s", applied.getBody()).isEqualTo(HttpStatus.OK);
        assertThat(applied.getBody().path("createdOrganizations").asInt()).isEqualTo(2);
        assertThat(applied.getBody().path("createdDepartments").asInt()).isEqualTo(1);
        assertThat(count("iam_directory_organization_import_mapping", "provider_id", providerId)).isEqualTo(3);
        assertThat(count("iam_external_identity", "provider_id", providerId)).isZero();
        String nestedOrganization = jdbcTemplate.queryForObject(
                "select id from iam_organization where title = 'Import branch'", String.class);
        assertThat(jdbcTemplate.queryForObject(
                "select parent_id from iam_organization where id = ?", String.class, nestedOrganization))
                .isEqualTo(jdbcTemplate.queryForObject(
                        "select id from iam_organization where title = 'Import parent'", String.class));
        assertThat(jdbcTemplate.queryForObject(
                "select organization_id from iam_department where title = 'Import team'", String.class))
                .isEqualTo(nestedOrganization);
        var again = initializationExchange(HttpMethod.POST, path + "/organization-preview", plan, token);
        assertThat(again.getStatusCode()).as("second preview: %s", again.getBody()).isEqualTo(HttpStatus.OK);
        var repeated = initializationExchange(HttpMethod.POST, path + "/organization-import",
                Map.of("selection", plan, "fingerprint", again.getBody().path("fingerprint").asText()), token);
        assertThat(repeated.getStatusCode()).as("reuse: %s", repeated.getBody()).isEqualTo(HttpStatus.OK);
        assertThat(repeated.getBody().path("reused").asInt()).isEqualTo(3);
        var mappedTree = initializationExchange(HttpMethod.POST, path + "/organization-tree", source, token).getBody();
        assertThat(mappedTree.path("mappings").path("pilot").path("kind").asText()).isEqualTo("ORGANIZATION");
        assertThat(mappedTree.path("mappings").path("team").path("targetTitle").asText()).isEqualTo("Import team");
        assertThat(mappedTree.path("mappings").has("other")).isFalse();
        String positionId;
        String roleId;
        String receivingId;
        try (var phase = TestPhase.start("directory.seed");
             var actor = CurrentUserContext.use(CurrentUser.systemUser("organization-import-it", "Test"));
             var tenant = TenantContext.use(TENANT)) {
            var category = new PositionCategory(); category.setCode(providerId); category.setTitle("Import category");
            categories.insert(category);
            var position = new Position(); position.setCode(providerId); position.setTitle("Import position"); position.setCategoryId(category.getId());
            positionId = positions.insert(position);
            var role = new Role(); role.setTitle("Import ordinary member");
            roleId = roles.insert(role);
            var receiver = new Department();
            receiver.setTitle("Import direct receiving");
            receiver.setCode(providerId);
            receiver.setOrganizationId(nestedOrganization);
            receivingId = departments.insert(receiver);
        }
        var importedOptions = initializationExchange(HttpMethod.POST, path + "/imported-options", source, token);
        assertThat(importedOptions.getStatusCode()).as("imported options: %s", importedOptions.getBody()).isEqualTo(HttpStatus.OK);
        assertThat(importedOptions.getBody().path("receivingDepartments").toString()).contains(receivingId);
        String departmentId = jdbcTemplate.queryForObject("select id from iam_department where title='Import team'", String.class);
        var staging = Map.<String, Object>of("providerId", providerId, "departmentId", "pilot", "positionId", positionId,
                "roleId", roleId, "receivingDepartments", Map.of(nestedOrganization, receivingId));
        String startPreview = path + "/stage-imported?expectedScopeId=&startPreview=true";
        String previewJob = directoryJobReceipt(startPreview, staging, token, MediaType.TEXT_PLAIN, TENANT);
        var staged = initializationExchange(HttpMethod.POST, path + "/state", source, token).getBody();
        String policyId = staged.path("policyId").asText();
        String scopeId = staged.path("scopeId").asText();
        assertThat(staged.path("previewJobId").asText()).isEqualTo(previewJob);
        String policyPath = "/iam.tenant_identity_policy/" + policyId;
        assertThat(initializationExchange(HttpMethod.POST, startPreview, staging, token).getStatusCode())
                .isEqualTo(HttpStatus.CONFLICT);
        assertThat(initializationExchange(HttpMethod.POST, policyPath + "/preview?expectedScopeId=stale", Map.of(), token)
                .getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
        var unchanged = initializationExchange(HttpMethod.POST, path + "/state", source, token).getBody();
        assertThat(unchanged.path("scopeId").asText()).isEqualTo(scopeId);
        assertThat(unchanged.path("previewJobId").asText()).isEqualTo(previewJob);
        assertCanOpenDirectoryJob(previewJob, token);
        var report = initializationExchange(HttpMethod.POST, policyPath + "/scopeImpact", Map.of(), token).getBody();
        assertThat(report.path("statistics").path("expectedAccountsCreated").asInt()).isEqualTo(44);
        var confirmation = Map.of("scopeId", report.path("scopeId").asText(), "runId", report.path("runId").asText());
        var pageRequest = new java.util.HashMap<String, Object>(confirmation);
        pageRequest.putAll(Map.of("policyId", policyId, "page", 1, "size", 25, "outcome", "UNPLACED"));
        var reviewed = initializationExchange(HttpMethod.POST, path + "/imported-people", pageRequest, token);
        assertThat(reviewed.getStatusCode()).as("person preview: %s", reviewed.getBody()).isEqualTo(HttpStatus.OK);
        assertThat(reviewed.getBody().path("total").asInt()).isEqualTo(2);
        assertThat(reviewed.getBody().path("records").toString()).contains("PRIMARY_NOT_IMPORTED", "DIRECT_UNASSIGNED");
        assertThat(count("iam_external_identity", "provider_id", providerId)).isZero();
        String job = directoryJobReceipt(policyPath + "/confirmScope", confirmation, token, MediaType.TEXT_PLAIN, TENANT);
        assertCanOpenDirectoryJob(job, token);
        assertThat(count("iam_external_identity", "provider_id", providerId)).isEqualTo(44);
        assertThat(count("iam_directory_department_mapping", "provider_id", providerId)).isZero();
        assertThat(jdbcTemplate.queryForList("select department_id from iam_employee_position where source_provider_id = ?",
                String.class, providerId)).containsExactlyInAnyOrderElementsOf(java.util.stream.Stream.concat(
                        java.util.stream.Stream.of(receivingId), java.util.stream.Stream.generate(() -> departmentId).limit(44)).toList());
        assertThat(count("iam_employment_role_grant", "source_provider_id", providerId)).isEqualTo(44);
        var initialSettings = initializationExchange(HttpMethod.GET, policyPath + "/imported-settings", null, token);
        assertThat(initialSettings.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(initialSettings.getBody().path("recentRun").isNull()).isTrue();
        assertThat(directoryJobReceipt(policyPath + "/confirmScope", confirmation, token, MediaType.TEXT_PLAIN, TENANT))
                .isEqualTo(job);
        String sync = directoryJobReceipt(policyPath + "/synchronize", Map.of(), token, MediaType.TEXT_PLAIN, TENANT);
        assertCanOpenDirectoryJob(sync, token);
        assertThat(count("iam_external_identity", "provider_id", providerId)).isEqualTo(44);
        String planId;
        try (var phase = TestPhase.start("directory.seed");
             var actor = CurrentUserContext.use(CurrentUser.systemUser("organization-import-it", "Test"));
             var tenant = TenantContext.use(TENANT)) {
            var policy = tenantIdentityPolicyService.select(policyId);
            policy.setSyncExpression("0 */5 * * * *");
            policy.setSyncZoneId("Asia/Shanghai");
            policy.setSyncEnabled(true);
            tenantIdentityPolicyService.update(policy);
            planId = tenantIdentityPolicyService.select(policyId).getSyncPlanId();
        }
        assertThat(planId).isNotBlank();
        assertThat(directoryJobReceipt(path + "/stage-imported", staging, token, MediaType.TEXT_PLAIN, TENANT)).isEqualTo(policyId);
        assertCanOpenDirectoryJob(directoryJobReceipt(policyPath + "/preview", Map.of(), token, MediaType.TEXT_PLAIN, TENANT), token);
        var revision = initializationExchange(HttpMethod.POST, policyPath + "/scopeImpact", Map.of(), token).getBody();
        assertThat(revision.path("statistics").path("expectedAccountsReused").asInt()).isEqualTo(44);
        assertThat(revision.path("baseScopeId").asText()).isEqualTo(confirmation.get("scopeId"));
        assertCanOpenDirectoryJob(directoryJobReceipt(policyPath + "/confirmScope",
                Map.of("scopeId", revision.path("scopeId").asText(), "runId", revision.path("runId").asText()),
                token, MediaType.TEXT_PLAIN, TENANT), token);
        jdbcTemplate.update("update platform_job_plan set next_fire_at = now() - interval '1 second' where id=?", planId);
        jobs.scan();
        String scheduled = jdbcTemplate.queryForObject(
                "select id from platform_job_run where plan_id=? and trigger_type='SCHEDULE' and status='PENDING'", String.class, planId);
        assertCanOpenDirectoryJob(scheduled, token);
        var scheduledRun = exchange(HttpMethod.GET, "/platform.job_run/view/" + scheduled, null, token).getBody();
        var scheduledCounts = mapper
                .readTree(scheduledRun.path("statisticsJson").asText());
        assertThat(scheduledCounts.path("people").asInt(-1)).isEqualTo(46);
        assertThat(scheduledCounts.path("accountsCreated").asInt(-1)).isZero();
        assertThat(scheduledCounts.path("accountsReused").asInt(-1)).isEqualTo(44);
        assertThat(scheduledCounts.path("peopleSkipped").asInt(-1)).isEqualTo(2);
        assertThat(count("iam_external_identity", "provider_id", providerId)).isEqualTo(44);
        String settingsPath = policyPath + "/imported-settings";
        var settings = initializationExchange(HttpMethod.GET, settingsPath, null, token);
        assertThat(settings.getStatusCode()).as("settings: %s", settings.getBody()).isEqualTo(HttpStatus.OK);
        assertThat(settings.getBody().path("nodes").toString()).contains("Import parent", "Import branch", "Import team");
        assertThat(settings.getBody().path("recentRun").path("id").asText()).isEqualTo(scheduled);
        assertThat(settings.getBody().path("recentRun").path("trigger").asText()).isEqualTo("SCHEDULE");
        assertThat(settings.getBody().path("nextRun").isTextual()).isTrue();
        var draft = initializationExchange(HttpMethod.POST, settingsPath + "/next-run",
                Map.of("expression", "0 0 6 * * MON-FRI"), token);
        assertThat(draft.getStatusCode()).as("schedule estimate: %s", draft.getBody()).isEqualTo(HttpStatus.OK);
        assertThat(draft.getBody().path("nextRun").isTextual()).isTrue();
        var change = Map.of("version", settings.getBody().path("version").asInt(), "loginEnabled", true,
                "syncEnabled", false, "expression", "0 0 6 * * MON-FRI");
        var changed = initializationExchange(HttpMethod.POST, settingsPath, change, token);
        assertThat(changed.getStatusCode()).as("save settings: %s", changed.getBody()).isEqualTo(HttpStatus.OK);
        assertThat(changed.getBody().path("loginEnabled").asBoolean()).isTrue();
        assertThat(changed.getBody().path("syncEnabled").asBoolean()).isFalse();
        assertThat(changed.getBody().path("nextRun").isNull()).isTrue();
        assertThat(initializationExchange(HttpMethod.POST, settingsPath, change, token).getStatusCode())
                .isEqualTo(HttpStatus.CONFLICT);
        assertThat(exchange(HttpMethod.GET, settingsPath, null, passwordLogin("alice")).getStatusCode())
                .isEqualTo(HttpStatus.FORBIDDEN);

        var supplement = Map.of("providerId", providerId, "rootId", "other", "nodes", List.of(
                Map.of("id", "other", "kind", "DEPARTMENT", "organizationId", nestedOrganization)));
        var supplementPreview = initializationExchange(HttpMethod.POST, path + "/organization-preview", supplement, token);
        assertThat(supplementPreview.getStatusCode()).isEqualTo(HttpStatus.OK);
        var supplementResult = initializationExchange(HttpMethod.POST, path + "/organization-import",
                Map.of("selection", supplement, "fingerprint", supplementPreview.getBody().path("fingerprint").asText()), token);
        assertThat(supplementResult.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(supplementResult.getBody().path("createdDepartments").asInt()).isEqualTo(1);
        var previousEmployees = jdbcTemplate.queryForList(
                "select user_id from iam_external_identity where provider_id = ? order by user_id", String.class, providerId);
        assertThat(previousEmployees).hasSize(44);
        String assignments = "select employee_id, department_id, position_id, primary_position from iam_employee_position "
                + "where source_provider_id = ? and not deleted order by employee_id, department_id, position_id";
        var previousAssignments = jdbcTemplate.queryForList(assignments, providerId);

        jdbcTemplate.update("update iam_organization set title = ? where id = ?", "Renamed imported organization",
                nestedOrganization);
        var addition = new java.util.HashMap<>(staging);
        addition.put("additionalRootIds", List.of("other"));
        assertThat(directoryJobReceipt(path + "/stage-imported", addition, token, MediaType.TEXT_PLAIN, TENANT))
                .isEqualTo(policyId);
        assertCanOpenDirectoryJob(directoryJobReceipt(policyPath + "/preview", Map.of(), token, MediaType.TEXT_PLAIN, TENANT), token);
        var appendPreview = initializationExchange(HttpMethod.POST, policyPath + "/scopeImpact", Map.of(), token).getBody();
        assertThat(appendPreview.path("statistics").path("expectedAccountsCreated").asInt()).isEqualTo(5);
        assertThat(appendPreview.path("statistics").path("expectedAccountsReused").asInt()).isEqualTo(44);
        assertThat(count("iam_external_identity", "provider_id", providerId)).isEqualTo(44);
        String firstAppend = directoryJobReceipt(policyPath + "/confirmScope",
                Map.of("scopeId", appendPreview.path("scopeId").asText(), "runId", appendPreview.path("runId").asText()),
                token, MediaType.TEXT_PLAIN, TENANT);
        jdbcTemplate.execute("""
                create function fail_remaining_append_fixture() returns trigger language plpgsql as $$
                begin
                  if new.directory_activation_scope_id is not null and new.provider_id = 'organization_import_http'
                    and exists (select 1 from iam_external_identity where
                        directory_activation_scope_id = new.directory_activation_scope_id and not deleted) then
                    raise exception 'synthetic append interruption after one committed binding';
                  end if;
                  return new;
                end $$;
                """);
        try {
            jdbcTemplate.execute("""
                    create trigger fail_remaining_append_fixture before insert on iam_external_identity
                    for each row execute function fail_remaining_append_fixture()
                    """);
            runQueuedJob(firstAppend, DirectorySyncJob.CHANNEL, "append-interruption-it", "PARTIAL");
        } finally {
            jdbcTemplate.execute("drop trigger if exists fail_remaining_append_fixture on iam_external_identity");
            jdbcTemplate.execute("drop function fail_remaining_append_fixture()");
        }
        String pendingExternalId = jdbcTemplate.queryForObject("""
                select external_user_id from iam_external_identity
                where provider_id = ? and directory_activation_scope_id = ? and not deleted
                """, String.class, providerId, appendPreview.path("scopeId").asText());
        assertThat(pendingExternalId).matches("mapped-other|additional-[0-3]");
        assertThat(directoryRootCount(policyId)).isEqualTo(1);

        String absentExternalId = "absent-original-member";
        try (var actor = CurrentUserContext.use(CurrentUser.systemUser("directory-absence-it", "Test"));
             var tenant = TenantContext.use(TENANT)) {
            createUser(absentExternalId);
            var absent = new ExternalIdentity();
            absent.setUserId(userAccountService.list(Criteria.of().eq("username", absentExternalId),
                    new PageRequest(0, 1)).getFirst().getId());
            absent.setProviderId(providerId);
            absent.setIdentityNamespace(providerId);
            absent.setExternalEnterpriseId(providerId);
            absent.setExternalUserId(absentExternalId);
            absent.setBindingSource(ExternalIdentityBindingSource.DIRECTORY_SYNC);
            absent.setBoundAt(Instant.now());
            absent.setSourceStatus("active");
            externalIdentityService.insert(absent);
        }
        passwordLogin(absentExternalId);
        String oldScopeSync = directoryJobReceipt(policyPath + "/synchronize", Map.of(), token, MediaType.TEXT_PLAIN, TENANT);
        runQueuedJob(oldScopeSync, DirectorySyncJob.CHANNEL, "append-old-scope-it", "SUCCEEDED");
        assertThat(directorySourceStatus(providerId, absentExternalId)).isEqualTo("missing");
        assertThat(directorySourceStatus(providerId, pendingExternalId)).isEqualTo("active");
        assertThat(jdbcTemplate.queryForObject("""
                select count(*) from iam_employment_role_grant g
                join iam_employee_position p on p.id = g.employee_position_id
                join iam_employee_account a on a.employee_id = p.employee_id
                join iam_external_identity x on x.user_id = a.user_id
                where x.provider_id = ? and x.external_user_id = ? and not g.deleted and g.enabled
                """, Integer.class, providerId, pendingExternalId)).isEqualTo(1);

        assertThat(directoryJobReceipt(path + "/stage-imported", addition, token, MediaType.TEXT_PLAIN, TENANT))
                .isEqualTo(policyId);
        assertCanOpenDirectoryJob(directoryJobReceipt(policyPath + "/preview", Map.of(), token, MediaType.TEXT_PLAIN, TENANT), token);
        var retryPreview = initializationExchange(HttpMethod.POST, policyPath + "/scopeImpact", Map.of(), token).getBody();
        assertThat(retryPreview.path("statistics").path("expectedAccountsCreated").asInt()).isEqualTo(4);
        assertThat(retryPreview.path("statistics").path("expectedAccountsReused").asInt()).isEqualTo(45);
        assertCanOpenDirectoryJob(directoryJobReceipt(policyPath + "/confirmScope",
                Map.of("scopeId", retryPreview.path("scopeId").asText(), "runId", retryPreview.path("runId").asText()),
                token, MediaType.TEXT_PLAIN, TENANT), token);
        assertThat(jdbcTemplate.queryForList("""
                select user_id from iam_external_identity
                where provider_id = ? and external_user_id <> ? order by user_id
                """, String.class, providerId, absentExternalId)).hasSize(49).containsAll(previousEmployees);
        assertThat(jdbcTemplate.queryForList(assignments, providerId)).containsAll(previousAssignments);
        var nextState = initializationExchange(HttpMethod.POST, path + "/state", Map.of("providerId", providerId), token).getBody();
        assertThat(nextState.path("importedRequest").path("additionalRootIds").get(0).asText()).isEqualTo("other");
        String nextSync = directoryJobReceipt(policyPath + "/synchronize", Map.of(), token, MediaType.TEXT_PLAIN, TENANT);
        assertCanOpenDirectoryJob(nextSync, token);
        assertThat(count("iam_external_identity", "provider_id", providerId)).isEqualTo(50);
        assertThat(directorySourceStatus(providerId, pendingExternalId)).isEqualTo("active");
    }

    private int directoryRootCount(String policyId) {
        return jdbcTemplate.queryForObject("""
                select jsonb_array_length(sync_roots::jsonb) from iam_tenant_identity_policy where id = ?
                """, Integer.class, policyId);
    }

    private String directorySourceStatus(String providerId, String externalId) {
        return jdbcTemplate.queryForObject("""
                select source_status from iam_external_identity where provider_id = ? and external_user_id = ?
                """, String.class, providerId, externalId);
    }

    @Test
    void tenantInitializationHttpRequiresPlatformAdminAndUsesReviewedRawReceipts() throws Exception {
        String providerId = "initialization_http";
        String otherTenantId = "initialization_other_it";
        String organizationId;
        String positionId;
        String roleId;
        try (var actor = CurrentUserContext.use(CurrentUser.systemUser("initialization-it", "Test"));
             var system = TenantContext.system("directory initialization HTTP fixture")) {
            var otherTenant = new Tenant();
            otherTenant.setAlias(otherTenantId);
            otherTenant.setTitle("Other initialization tenant");
            tenantService.insert(otherTenant);
            var provider = new IdentityProvider();
            provider.setId(providerId);
            provider.setTitle(providerId);
            provider.setProviderType(MockExternalLoginProtocol.PROVIDER_TYPE);
            provider.setExternalEnterpriseId("initialization-test-company");
            provider.setIdentityNamespace(providerId);
            var directory = new net.ximatai.muyun.spring.iam.federation.MockExternalDirectoryProtocol.Data(
                    List.of(new ExternalDirectoryProtocol.Department("enterprise", null, "Company"),
                            new ExternalDirectoryProtocol.Department("pilot", "enterprise", "Pilot"),
                            new ExternalDirectoryProtocol.Department("sibling", "enterprise", "Sibling")),
                    List.of(new ExternalDirectoryProtocol.Person("pilot-person", "Pilot member", "PI100",
                                    "pilot", List.of("pilot"), "active", null, null),
                            new ExternalDirectoryProtocol.Person("sibling-person", "Sibling member", "PI200",
                                    "sibling", List.of("sibling"), "active", null, null)), List.of());
            provider.setConfiguration(new ObjectMapper().writeValueAsString(
                    Map.of("directory", new ObjectMapper().writeValueAsString(directory))));
            identityProviderService.insert(provider);
            try (var tenant = TenantContext.use(TENANT)) {
                var organization = new Organization(); organization.setCode(providerId); organization.setTitle("Pilot");
                organizationId = organizations.insert(organization);
                var category = new PositionCategory(); category.setCode(providerId); category.setTitle("Pilot");
                categories.insert(category);
                var position = new Position(); position.setCode(providerId); position.setTitle("Member"); position.setCategoryId(category.getId());
                positionId = positions.insert(position);
                var role = new Role(); role.setTitle("Initialization ordinary member");
                roleId = roles.insert(role);
            }
        }
        jdbcTemplate.update("update iam_user set password_status = 'NORMAL' where id = ?",
                UserAccountService.PLATFORM_SUPER_ADMIN_USER_ID);
        var login = post("/iam.auth/login", Map.of("username", "admin", "password", "admin123"), null);
        assertThat(login.getStatusCode()).isEqualTo(HttpStatus.OK);
        String systemToken = login.getBody().path("token").asText();
        assertThat(systemToken).isNotBlank();
        String editorOptionsPath = "/iam.identity_provider/editor-options";
        var editorOptions = exchange(HttpMethod.GET, editorOptionsPath, null, systemToken);
        assertThat(editorOptions.getStatusCode()).as("identity provider editor: %s", editorOptions.getBody())
                .isEqualTo(HttpStatus.OK);
        assertThat(editorOptions.getBody().path("protocols").toString()).contains("\"type\":\"mock\"");
        assertThat(exchange(HttpMethod.GET, editorOptionsPath, null, passwordLogin("alice")).getStatusCode())
                .isEqualTo(HttpStatus.FORBIDDEN);
        String path = "/iam.tenant_identity_policy/initialization/" + TENANT;
        assertThat(exchange(HttpMethod.GET, path + "/providers", null, passwordLogin("alice")).getStatusCode())
                .isEqualTo(HttpStatus.FORBIDDEN);
        var providers = initializationExchange(HttpMethod.GET, path + "/providers", null, systemToken);
        assertThat(providers.getStatusCode()).as("initialization sources: %s", providers.getBody()).isEqualTo(HttpStatus.OK);
        assertThat(providers.getBody().toString()).contains(providerId);
        assertThat(initializationExchange(HttpMethod.GET,
                "/iam.tenant_identity_policy/initialization/" + otherTenantId + "/providers", null, systemToken)
                .getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
        var grant = initializationExchange(HttpMethod.POST, path + "/grant",
                Map.of("providerId", providerId, "departmentIds", List.of("pilot")), systemToken);
        assertThat(grant.getStatusCode()).as("initialization authorization: %s", grant.getBody()).isEqualTo(HttpStatus.OK);
        var candidates = initializationExchange(HttpMethod.POST, path + "/state", Map.of("providerId", providerId), systemToken);
        assertThat(candidates.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(candidates.getBody().path("departments").toString()).contains("pilot").doesNotContain("sibling");
        var selected = Map.of("providerId", providerId, "departmentId", "pilot", "organizationId", organizationId,
                "positionId", positionId, "roleId", roleId);
        String policyId = directoryJobReceipt(path + "/stage", selected, systemToken, MediaType.TEXT_PLAIN, TENANT);
        String policyPath = "/iam.tenant_identity_policy/" + policyId;
        String previewJob = directoryJobReceipt(policyPath + "/preview", Map.of(), systemToken, MediaType.TEXT_PLAIN, TENANT);
        String actionsPath = "/platform.job_run/actions/" + previewJob;
        var queuedActions = exchange(HttpMethod.GET, actionsPath, null, systemToken);
        assertThat(queuedActions.getStatusCode()).isEqualTo(HttpStatus.OK);
        var queuedByCode = new java.util.LinkedHashMap<String, Boolean>();
        queuedActions.getBody().path("actions").forEach(action ->
                queuedByCode.put(action.path("actionCode").asText(), action.path("available").asBoolean()));
        assertThat(queuedByCode).containsEntry("cancel", true).containsEntry("retry", false);
        assertCanOpenDirectoryJob(previewJob, systemToken);
        var finishedActions = exchange(HttpMethod.GET, actionsPath, null, systemToken);
        assertThat(finishedActions.getStatusCode()).isEqualTo(HttpStatus.OK);
        var finishedByCode = new java.util.LinkedHashMap<String, Boolean>();
        finishedActions.getBody().path("actions").forEach(action ->
                finishedByCode.put(action.path("actionCode").asText(), action.path("available").asBoolean()));
        assertThat(finishedByCode).containsEntry("cancel", false).containsEntry("retry", false);
        var preview = initializationExchange(HttpMethod.POST, policyPath + "/scopeImpact", Map.of(), systemToken);
        assertThat(preview.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(preview.getBody().path("statistics").path("expectedAccountsCreated").asInt()).isEqualTo(1);
        var confirm = Map.of("scopeId", preview.getBody().path("scopeId").asText(),
                "runId", preview.getBody().path("runId").asText());
        var wrongScopeHeaders = new HttpHeaders();
        wrongScopeHeaders.setBearerAuth(systemToken);
        wrongScopeHeaders.set(net.ximatai.muyun.spring.web.CurrentUserWebFilter.TENANT_HEADER, otherTenantId);
        assertThat(restTemplate.exchange(policyPath + "/confirmScope", HttpMethod.POST,
                new HttpEntity<>(confirm, wrongScopeHeaders), JsonNode.class).getStatusCode().is4xxClientError()).isTrue();
        String applied = directoryJobReceipt(policyPath + "/confirmScope", confirm, systemToken, MediaType.TEXT_PLAIN, TENANT);
        assertCanOpenDirectoryJob(applied, systemToken);
        assertThat(count("iam_external_identity", "provider_id", providerId)).isEqualTo(1);
        assertThat(count("iam_external_identity", "external_user_id", "sibling-person")).isZero();
        var supplementalGrant = initializationExchange(HttpMethod.POST, path + "/grant",
                Map.of("providerId", providerId, "departmentIds", List.of("sibling"), "append", true), systemToken);
        assertThat(supplementalGrant.getStatusCode()).as("supplemental grant: %s", supplementalGrant.getBody())
                .isEqualTo(HttpStatus.OK);
        var supplementalTree = initializationExchange(HttpMethod.POST, path + "/organization-tree",
                Map.of("providerId", providerId, "rootId", "sibling"), systemToken);
        assertThat(supplementalTree.getStatusCode()).isEqualTo(HttpStatus.OK);
        try (var actor = CurrentUserContext.use(CurrentUser.systemUser("initialization-it", "Test"));
             var tenant = TenantContext.use(TENANT)) {
            var policy = tenantIdentityPolicyService.select(policyId);
            assertThat(policy.getSyncScopeId()).isEqualTo(preview.getBody().path("scopeId").asText());
            assertThat(policy.getLoginEnabled()).isFalse();
            assertThat(policy.getBindingEnabled()).isFalse();
            policy.setLoginEnabled(true);
            tenantIdentityPolicyService.update(policy);
        }
        var start = post("/iam.auth/external/" + providerId + "/login", Map.of("tenantId", TENANT), null);
        var complete = completeFlow(providerId, start, "pilot-person");
        assertThat(complete.path("status").asText()).isEqualTo("succeeded");
        assertThat(complete.path("login").path("token").asText()).isNotBlank();
        assertThat(complete.path("login").path("currentUser").path("system").asBoolean()).isFalse();
    }
}
