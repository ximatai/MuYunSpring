package net.ximatai.muyun.spring.boot;

import com.fasterxml.jackson.databind.JsonNode;
import net.ximatai.muyun.spring.ability.PlatformAbilityRuntime;
import net.ximatai.muyun.spring.common.identity.CurrentUser;
import net.ximatai.muyun.spring.common.identity.CurrentUserContext;
import net.ximatai.muyun.spring.common.platform.EntityCapability;
import net.ximatai.muyun.spring.common.tenant.TenantContext;
import net.ximatai.muyun.spring.common.time.PlatformTimeService;
import net.ximatai.muyun.spring.iam.role.DataScopePolicy;
import net.ximatai.muyun.spring.iam.role.DefaultOrganizationRoleProvisioner;
import net.ximatai.muyun.spring.iam.role.DefaultTenantRoleProvisioner;
import net.ximatai.muyun.spring.iam.role.TenantScopePolicy;
import net.ximatai.muyun.spring.platform.exchange.RecordExchangeReceipts;
import net.ximatai.muyun.spring.platform.module.PlatformModuleService;
import net.ximatai.muyun.spring.platform.workflow.WorkflowIdentityResolver;
import net.ximatai.muyun.spring.platform.workflow.WorkflowParticipantRule;
import net.ximatai.muyun.spring.web.CurrentUserWebFilter;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.UnaryOperator;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doReturn;

class RoleManagementWebIT extends ApplicationHttpFixture {
    @Autowired
    private DefaultTenantRoleProvisioner provisioner;

    @MockitoSpyBean
    private PlatformTimeService grantTime;

    @MockitoSpyBean
    private PlatformModuleService modules;

    @MockitoSpyBean
    private RecordExchangeReceipts receipts;

    @Autowired
    private WorkflowIdentityResolver workflowIdentities;

    private HttpHeaders admin;
    private HttpHeaders selection;
    private String tenant;
    private String account;

    private void openTenant(UnaryOperator<String> createTenant) {
        String suffix = Long.toUnsignedString(System.nanoTime(), 36);
        tenant = createTenant.apply("perm_" + suffix);
        account = "acct_" + suffix;
        insertUser(tenant, account, account);
        jdbcTemplate.update("update iam_user set password_status = 'normal' where id = ?", account);
        String token = issueSuperAdminSessionToken();
        admin = bearerHeaders(token);
        admin.set(CurrentUserWebFilter.TENANT_HEADER, tenant);
        selection = roleScopeHeaders(token, "tenant:" + tenant);
        selection.set(CurrentUserWebFilter.TENANT_HEADER, tenant);
    }

    @Test
    void tenantAdministratorCanInspectLocalAccountsAndUseReverseAssignmentsOnlyWithinTheTenant() {
        openTenant(this::provisionTenant);
        String operator = "admin_" + tenant;
        insertUser(tenant, operator, operator);
        jdbcTemplate.update("update iam_user set password_status = 'normal' where id = ?", operator);
        provisioner.grantTenantAdminRoleToUser(tenant, operator);
        var headers = bearerHeaders(issueActiveSessionToken(tenant, operator, operator));
        headers.set(HttpHeaders.ACCEPT_LANGUAGE, "en");
        var role = create("Cross checks", "account", "standard");
        String roleId = role.path("id").asText();
        var menu = get("/platform.menu/mine", headers);
        assertThat(menu.toString()).contains("iam.permission_query", "/iam/permissions", "/iam/role");
        var workspace = get("/iam.role/" + roleId + "/permissions", headers);
        var module = find(workspace.path("modules"), "moduleAlias", "iam.user");
        assertThat(module.path("title").asText()).isNotBlank().doesNotContain("用户");
        var accountRoles = "/iam.user/" + account + "/roles";
        assertThat(get(accountRoles, headers).path("choices").toString()).contains(roleId);
        post(accountRoles, Map.of("changes", List.of(add(roleId, account))), headers);
        var accountOverview = get("/iam.permission_query/overview/" + account, headers);
        assertThat(accountOverview.path("sources").toString()).contains(roleId);
        String otherTenant = insertActiveTenant("outside_" + tenant);
        String outsider = "other_" + account;
        insertUser(otherTenant, outsider, outsider);
        assertThat(post("/iam.permission_query/accounts", Map.of("keyword", outsider), headers)
                .path("records").isEmpty()).isTrue();
        for (String path : List.of("/iam.user/" + outsider + "/roles", "/iam.permission_query/overview/" + outsider)) {
            var denied = restTemplate.exchange(path, HttpMethod.GET, new HttpEntity<>(headers), JsonNode.class);
            assertThat(denied.getStatusCode().is4xxClientError()).as(path).isTrue();
        }
        reject("/iam.role/permissions/explain", Map.of("userId", outsider, "moduleAlias", "iam.user",
                "actionCode", "view"), headers);
        var ordinary = bearerHeaders(issueActiveSessionToken(tenant, account, account));
        assertThat(get("/platform.menu/mine", ordinary).toString()).doesNotContain("iam.permission_query");
        reject(accountRoles, Map.of("changes", List.of(add(roleId, account))), ordinary);
        reject("/iam.permission_query/accounts", Map.of(), ordinary);
    }

    @Test
    void sharedPlatformRoleRequiresAnExplicitTenantAndNeverMixesRosters() {
        openTenant(this::insertActiveTenant);
        String token = issueSuperAdminSessionToken();
        var system = bearerHeaders(token);
        var role = post("/iam.role/insert", Map.of("title", "Platform " + tenant, "roleKind", "standard",
                "assignmentType", "account", "sharePolicy", "platform", "enabled", true),
                roleScopeHeaders(token, "platform")).path("data");
        String id = role.path("id").asText();
        String roster = "/iam.role/" + id + "/account-members";
        String otherTenant = insertActiveTenant("foreign_" + tenant);
        String outsider = "other_" + account;
        insertUser(otherTenant, outsider, outsider);
        var addLocal = Map.of("version", role.path("version").asInt(), "changes", List.of(add(id, account)));
        reject(roster, addLocal, system);
        String local = roster + "?targetTenantId=" + tenant;
        String other = roster + "?targetTenantId=" + otherTenant;
        reject(other, addLocal, system);
        post(local, addLocal, system);
        assertThat(get(local, system).toString()).contains(account).doesNotContain(outsider);
        assertThat(get(other, system).isEmpty()).isTrue();
        assertThat(get("/iam.user/" + account + "/roles", admin).path("assignments").toString()).contains(id);
        post("/iam.role/permissionMatrix/" + id + "/replace", Map.of("version", role.path("version").asInt(),
                "actions", List.of(Map.of("moduleAlias", "iam.user", "actionCode", "view", "granted", true))), system);
        jdbcTemplate.update("""
                insert into iam_role_action (id, tenant_id, role_id, module_alias, action_code, enabled, deleted)
                values (?, ?, ?, 'iam.user', 'delete', true, false), (?, null, ?, 'iam.user', 'update', true, true)
                """, "foreign_" + tenant, otherTenant, id, "removed_" + tenant, id);
        var platform = get("/iam.role/" + id + "/permissions", system);
        assertThat(platform.path("catalog").path("crossTenantAllowed").asBoolean()).isTrue();
        var actions = find(platform.path("matrix").path("modules"), "moduleAlias", "iam.user").path("actions");
        assertThat(find(actions, "actionCode", "delete").path("granted").asBoolean()).isFalse();
        var overview = get("/iam.permission_query/overview/" + account);
        assertThat(find(overview.path("roles"), "id", id).path("actions").size()).isEqualTo(1);
        assertThat(overview.path("roles").toString()).contains("iam.user");
        for (var code : List.of("delete", "update")) {
            var denied = post("/iam.role/permissions/explain",
                    Map.of("userId", account, "moduleAlias", "iam.user", "actionCode", code), admin);
            assertThat(denied.path("actionAllowed").asBoolean()).isFalse();
        }
        var result = post("/iam.role/permissions/explain",
                Map.of("userId", account, "moduleAlias", "iam.user", "actionCode", "view"), admin);
        assertThat(result.path("actionAllowed").asBoolean()).isTrue();
        assertThat(result.path("actionRoleIds").toString()).contains(id);
    }

    @Test
    void sharedEmploymentGrantsAndInheritedTermsStayWithinTheSelectedTenant() {
        var sales = salesWithTwoPositions();
        String token = issueSuperAdminSessionToken();
        var system = bearerHeaders(token);
        var platform = roleScopeHeaders(token, "platform");
        String standard = post("/iam.role/insert", Map.of("title", "Shared " + tenant, "roleKind", "standard",
                "assignmentType", "employment", "sharePolicy", "platform", "enabled", true), platform)
                .path("data").path("id").asText();
        String group = post("/iam.role/insert", Map.of("title", "Group " + tenant, "roleKind", "group",
                "assignmentType", "employment", "memberRoleIds", standard, "sharePolicy", "platform", "enabled", true),
                platform).path("data").path("id").asText();
        String base = "/iam.role/" + group + "/employment-grants";
        String members = "/iam.role/" + standard + "/employment-members";
        String local = "?targetTenantId=" + tenant;
        String other = "?targetTenantId=" + insertActiveTenant("foreign_" + tenant);
        var until = Instant.now().plusSeconds(300).truncatedTo(ChronoUnit.MILLIS);
        var command = Map.of("employeePositionId", sales.first(), "expiresAt", until.toString(), "reason", "Branch A");
        reject(base, command, system);
        reject(base + other, command, system);
        var created = restTemplate.exchange(base + local, HttpMethod.POST, new HttpEntity<>(command, system), String.class);
        assertThat(created.getStatusCode().is2xxSuccessful()).as("%s", created.getBody()).isTrue();
        var denied = restTemplate.exchange(base, HttpMethod.GET, new HttpEntity<>(system), JsonNode.class);
        assertThat(denied.getStatusCode().is4xxClientError()).isTrue();
        assertThat(get(base + other, system)).isEmpty();
        assertThat(get(members + other, system)).isEmpty();
        assertThat(get(members + "/count" + other, system).asInt()).isZero();
        var grant = get(base + local, system).get(0);
        assertThat(grant.path("reason").asText()).isEqualTo("Branch A");
        String deletion = base + "/" + grant.path("id").asText() + "/delete";
        String revision = "&grantVersion=" + grant.path("version").asInt();
        reject(deletion + other + revision, Map.of(), system);
        reject(deletion + "?grantVersion=" + grant.path("version").asInt(), Map.of(), system);
        assertThat(get(members + "/count" + local, system).asInt()).isOne();
        var inherited = find(get(members + local, system), "groupId", group);
        assertThat(inherited.path("grantId")).isEqualTo(grant.path("id"));
        assertThat(Instant.parse(inherited.path("expiresAt").asText())).isEqualTo(until);
        doReturn(until).when(grantTime).now();
        assertThat(find(get(members + local, system), "groupId", group).path("expired").asBoolean()).isTrue();
        post(deletion + local + revision, Map.of(), system);
        assertThat(get(members + local, system)).isEmpty();
    }

    @Test
    void systemOperatorOpensPublishedMenusAndManagesSelectedTenantWithoutChangingLoginContext() {
        openTenant(this::insertActiveTenant);
        admin.remove(CurrentUserWebFilter.TENANT_HEADER);
        selection.remove(CurrentUserWebFilter.TENANT_HEADER);
        var menus = get("/platform.menu/mine");
        assertThat(menus.toString()).contains("iam.role", "/iam/role", "iam.permission_query", "/iam/permissions");
        var role = create("Project", "employment", "standard");
        String id = role.path("id").asText();
        insertOrganization(tenant, "copy_target", "COPY", "Copy target");
        String sharedPath = "/iam.role/shared/copy_target/" + id;
        assertThat(get(sharedPath + "/overview").path("memberPermissions").get(0).path("id").asText()).isEqualTo(id);
        var localId = post(sharedPath + "/copy", Map.of("title", "Local project"), admin).path("data").asText();
        assertThat(jdbcTemplate.queryForObject("select tenant_id from iam_role where id = ?", String.class, localId)).isEqualTo(tenant);
        var list = post("/iam.role/query", Map.of(), selection);
        var row = find(list.path("records"), "id", id);
        assertThat(row.path("tenantId").asText()).isEqualTo(tenant);
        assertThat(get("/iam.role/actions/" + id).path("actions").toString()).contains("rolePermissions");
        assertThat(get("/iam.role/" + id + "/permissions").path("roleId").asText()).isEqualTo(id);
        assertThat(get("/iam.role/" + id + "/employment-members").isEmpty()).isTrue();
        var change = ((com.fasterxml.jackson.databind.node.ObjectNode) row).put("description", "Updated");
        post("/iam.role/update/" + id, change, selection);
        var updated = get("/iam.role/view/" + id, selection);
        assertThat(updated.path("description").asText()).isEqualTo("Updated");
        post("/iam.role/disable/" + id, Map.of("version", updated.path("version").asInt()), selection);
        var disabled = get("/iam.role/view/" + id, selection);
        assertThat(disabled.path("enabled").asBoolean()).isFalse();
        post("/iam.role/enable/" + id, Map.of("version", disabled.path("version").asInt()), selection);
        assertThat(get("/iam.role/view/" + id, selection).path("enabled").asBoolean()).isTrue();
    }

    @Test
    void readsEditsCopiesAndExplainsWithoutCopyingMembers() {
        openTenant(this::insertActiveTenant);
        JsonNode role = create("Operations", "account", "standard");
        String id = role.path("id").asText();
        var list = post("/iam.role/query", Map.of("page", Map.of("pageNum", 1, "pageSize", 100)), selection);
        assertThat(list.path("records").toString()).contains(id, "assignmentType", "roleKind", "version");
        var decisions = get("/iam.role/actions/" + id);
        assertThat(decisions.path("actions").toString()).contains("rolePermissions", "accountRoleGrants");
        String editor = "/iam.role/" + id + "/permissions";
        var workspace = get(editor);
        assertThat(workspace.path("version").asInt()).isEqualTo(role.path("version").asInt());
        assertThat(workspace.path("defaults").path("read").asText()).isEqualTo("owner");
        var userActions = find(workspace.path("matrix").path("modules"), "moduleAlias", "iam.user").path("actions");
        assertThat(workspace.path("matrix").toString()).doesNotContain("iam.permission_query", "manageRoles", "explainPermissions");
        assertThat(find(userActions, "actionCode", "view").path("shortcut").asText()).isEqualTo("read");
        assertThat(find(userActions, "actionCode", "delete").path("sensitive").asBoolean()).isTrue();
        var grants = List.of(
                Map.of("moduleAlias", "iam.user", "actionCode", "query", "granted", true),
                Map.of("moduleAlias", "iam.user", "actionCode", "menu", "granted", true),
                Map.of("moduleAlias", "iam.employee", "actionCode", "view", "granted", true));
        String endpoint = "/iam.role/permissionMatrix/" + id + "/replace";
        var save = Map.of("version", role.path("version").asInt(), "actions", grants);
        assertThat(workspace.path("catalog").path("crossTenantAllowed").asBoolean(true)).isFalse();
        reject(endpoint, Map.of("version", role.path("version").asInt(), "actions",
                List.of(Map.of("moduleAlias", "iam.user", "actionCode", "view", "granted", true,
                        "tenantScopePolicy", "allTenants"))), admin);
        reject(endpoint, Map.of("version", role.path("version").asInt(), "actions",
                List.of(Map.of("moduleAlias", "iam.user", "actionCode", "manageRoles", "granted", true))), admin);
        reject(endpoint, Map.of("version", role.path("version").asInt(), "actions", List.of(grants.getFirst(),
                Map.of("moduleAlias", "iam.role", "actionCode", "explainPermissions", "granted", true))), admin);
        post(endpoint, save, admin);
        var updated = get(editor);
        assertThat(updated.path("version").asInt()).isGreaterThan(role.path("version").asInt());
        reject(endpoint, save, admin);
        var members = "/iam.role/" + id + "/account-members";
        post(members, Map.of("version", updated.path("version").asInt(), "changes", List.of(add(id, account))), admin);
        assertThat(get(members + "/count").asInt()).isOne();
        assertThat(get(members).get(0).path("subject").path("username").asText()).isEqualTo(account);
        String copy = post("/iam.role/" + id + "/copy", Map.of("title", "Second role"), admin).path("data").asText();
        assertThat(copy).isNotBlank().isNotEqualTo(id);
        var copied = get("/iam.role/" + copy + "/permissions");
        assertThat(find(find(copied.path("matrix").path("modules"), "moduleAlias", "iam.user").path("actions"),
                "actionCode", "view").path("granted").asBoolean()).isTrue();
        assertThat(get("/iam.role/" + copy + "/account-members").isEmpty()).isTrue();
        var overview = get("/iam.permission_query/overview/" + account);
        assertThat(overview.path("sources").toString()).contains(id).doesNotContain(copy);
        assertThat(overview.path("roles").toString()).contains("iam.user");
        var people = post("/iam.permission_query/accounts",
                Map.of("keyword", account, "page", Map.of("pageNum", 1, "pageSize", 40)), admin);
        assertThat(people.path("records").toString()).contains(account);
        var result = post("/iam.role/permissions/explain",
                Map.of("userId", account, "moduleAlias", "iam.user", "actionCode", "query"), admin);
        assertThat(result.path("actionAllowed").asBoolean()).isTrue();
        var ordinary = bearerHeaders(issueActiveSessionToken(tenant, account, account));
        assertThat(restTemplate.exchange("/iam.permission_query/overview/" + account, HttpMethod.GET,
                new HttpEntity<>(ordinary), JsonNode.class).getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
    }

    @Test
    void organizationTemplateUsesOneRevisionAndReturnsThePersistedVersion(
            @Autowired DefaultOrganizationRoleProvisioner organizations) {
        openTenant(this::insertActiveTenant);
        var org = "org_" + tenant;
        insertOrganization(tenant, org, "HQ", "Headquarters");
        var created = organizations.ensureOrganizationAdminRole(tenant, org);
        assertThat(jdbcTemplate.queryForObject("select count(*) from iam_role_action where role_id = ?",
                Integer.class, created.getId())).isGreaterThan(1);
        assertThat(created.getVersion()).isOne();
        assertThat(organizations.ensureOrganizationAdminRole(tenant, org).getVersion()).isEqualTo(created.getVersion());
        assertThat(jdbcTemplate.queryForObject("select version from iam_role where id = ?",
                Integer.class, created.getId())).isEqualTo(created.getVersion());
    }

    @Test
    void singleAndBatchPermissionWritesInvalidateOpenMatrixDrafts() {
        openTenant(this::insertActiveTenant);
        var role = create("Versioned role", "account", "standard");
        String id = role.path("id").asText();
        String matrix = "/iam.role/permissionMatrix/" + id + "/replace";
        String workspace = "/iam.role/" + id + "/permissions";
        var action = Map.of("moduleAlias", "iam.user", "actionCode", "view");
        var draft = List.of(Map.of("moduleAlias", "iam.user", "actionCode", "view",
                "granted", true, "dataScopePolicy", "all"));
        int version = role.path("version").asInt();
        for (String suffix : List.of("", "/batch")) {
            var body = suffix.isEmpty() ? action : Map.of("actions", List.of(action));
            post("/iam.role/grant/" + id + suffix, body, admin);
            int granted = get(workspace).path("version").asInt();
            assertThat(granted).isGreaterThan(version);
            post("/iam.role/revoke/" + id + suffix, body, admin);
            var stale = restTemplate.exchange(matrix, HttpMethod.POST,
                    new HttpEntity<>(Map.of("version", granted, "actions", draft), admin), JsonNode.class);
            assertThat(stale.getStatusCode()).as("%s", stale.getBody()).isEqualTo(HttpStatus.CONFLICT);
            reject(matrix, Map.of("actions", draft), admin);
            reject(matrix, Map.of("version", granted, "actions", List.of()), admin);
            var revoked = get(workspace);
            version = revoked.path("version").asInt();
            assertThat(version).isGreaterThan(granted);
            assertThat(userViewGranted(revoked)).isFalse();
        }
        // A rejected write must not invalidate other open drafts.
        reject("/iam.role/grant/" + id, Map.of("moduleAlias", "iam.user", "actionCode", "view",
                "dataScopePolicy", "department"), admin);
        assertThat(get(workspace).path("version").asInt()).isEqualTo(version);
    }

    @Test
    void revocationDoesNotRequireEditingAnObsoleteRoleOwner() {
        openTenant(this::insertActiveTenant);
        var org = "old_" + tenant;
        insertOrganization(tenant, org, "OLD", "Former office");
        var scope = roleScopeHeaders(issueSuperAdminSessionToken(), "organization:" + org);
        var id = post("/iam.role/insert", Map.of("title", "Former employee", "roleKind", "standard",
                "assignmentType", "account", "enabled", true), scope).path("data").path("id").asText();
        var action = Map.of("moduleAlias", "iam.user", "actionCode", "view");
        post("/iam.role/grant/" + id, action, admin);
        var path = "/iam.role/" + id + "/permissions";
        int version = get(path).path("version").asInt();
        jdbcTemplate.update("update iam_organization set deleted = true where id = ?", org);
        post("/iam.role/revoke/" + id, action, admin);
        var result = get(path);
        assertThat(userViewGranted(result)).isFalse();
        assertThat(result.path("version").asInt()).isGreaterThan(version);
        reject("/iam.role/grant/" + id, action, admin);
    }

    @Test
    void failedChildInsertRollsBackTheRevisionAndEarlierActions() {
        openTenant(this::insertActiveTenant);
        var role = create("Rollback", "account", "standard");
        var id = role.path("id").asText();
        // A retained row is invisible to active queries, but still occupies the unique key.
        jdbcTemplate.update("""
                insert into iam_role_action (id, tenant_id, role_id, module_alias, action_code, enabled, deleted)
                values (?, ?, ?, 'iam.user', 'view', true, true)
                """, "retained_" + tenant, tenant, id);
        var menu = Map.of("moduleAlias", "iam.user", "actionCode", "menu");
        var view = Map.of("moduleAlias", "iam.user", "actionCode", "view");
        for (var suffix : List.of("", "/batch")) {
            var body = suffix.isEmpty() ? view : Map.of("actions", List.of(menu, view));
            var response = restTemplate.exchange("/iam.role/grant/" + id + suffix, HttpMethod.POST,
                    new HttpEntity<>(body, admin), JsonNode.class);
            assertThat(response.getStatusCode().isError()).as("%s", response.getBody()).isTrue();
            assertThat(get("/iam.role/" + id + "/permissions").path("version")).isEqualTo(role.path("version"));
            assertThat(jdbcTemplate.queryForObject("select count(*) from iam_role_action where role_id = ? and not deleted",
                    Integer.class, id)).isZero();
        }
    }

    @Test
    void copyingRejectsUnresolvedRoleDefaultsWithoutInsertingTheTarget() {
        openTenant(this::insertActiveTenant);
        var id = create("Incomplete", "account", "standard").path("id").asText();
        post("/iam.role/grant/" + id, Map.of("moduleAlias", "iam.user", "actionCode", "view"), admin);
        jdbcTemplate.update("update iam_role set default_read_scope = null where id = ?", id);
        reject("/iam.role/" + id + "/copy", Map.of("title", "Invalid copy"), admin);
        assertThat(jdbcTemplate.queryForObject("select count(*) from iam_role where tenant_id = ? and title = ?",
                Integer.class, tenant, "Invalid copy")).isZero();
    }

    @Test
    void copyingReadsTheSourceAndItsActionsFromOneSnapshot() {
        openTenant(this::insertActiveTenant);
        var role = create("Concurrent source", "account", "standard");
        var id = role.path("id").asText();
        String matrix = "/iam.role/permissionMatrix/" + id + "/replace";
        post(matrix, Map.of("version", role.path("version").asInt(), "defaults",
                Map.of("read", "all", "update", "owner", "delete", "owner")), admin);
        int version = get("/iam.role/" + id + "/permissions").path("version").asInt();
        // Commit a second administrator's request between reading the source role and its actions.
        var edited = new java.util.concurrent.atomic.AtomicBoolean();
        doAnswer(call -> {
            if (edited.compareAndSet(false, true)) {
                post(matrix, Map.of("version", version, "defaults",
                        Map.of("read", "owner", "update", "owner", "delete", "owner"),
                        "actions", List.of(Map.of("moduleAlias", "iam.user", "actionCode", "view",
                                "granted", true))), admin);
            }
            return call.callRealMethod();
        }).when(modules).listVisibleModules(tenant);
        var copy = post("/iam.role/" + id + "/copy", Map.of("title", "Snapshot copy"), admin).path("data").asText();
        var result = get("/iam.role/" + copy + "/permissions");
        assertThat(result.path("defaults").path("read").asText()).isEqualTo("all");
        assertThat(userViewGranted(result)).isFalse();
        var current = get("/iam.role/" + id + "/permissions");
        assertThat(current.path("defaults").path("read").asText()).isEqualTo("owner");
        assertThat(userViewGranted(current)).isTrue();
    }

    private boolean userViewGranted(JsonNode workspace) {
        var actions = find(workspace.path("matrix").path("modules"), "moduleAlias", "iam.user").path("actions");
        return find(actions, "actionCode", "view").path("granted").asBoolean();
    }

    @Test
    void sameNamedRolesRetainTheirOrganizationInChoicesAndEffectiveSources() {
        openTenant(this::insertActiveTenant);
        String accountRoles = "/iam.user/" + account + "/roles";
        var byCode = new java.util.LinkedHashMap<String, String>();
        for (var code : List.of("EAST", "WEST")) {
            var id = code + "_" + tenant;
            insertOrganization(tenant, id, code, "Sales");
            var scope = roleScopeHeaders(issueSuperAdminSessionToken(), "organization:" + id);
            var role = post("/iam.role/insert", Map.of("title", "Reviewer", "roleKind", "standard",
                    "assignmentType", "account", "enabled", true), scope).path("data");
            byCode.put(code, role.path("id").asText());
        }
        var hidden = create("Reviewer", "employment", "standard").path("id").asText();
        var person = get(accountRoles);
        assertThat(person.path("roleOrigins").has(hidden)).isFalse();
        byCode.forEach((code, id) -> {
            assertThat(find(person.path("choices"), "id", id).path("title").asText()).isEqualTo("Reviewer");
            var origin = person.path("roleOrigins").path(id);
            String selectionKey = origin.path("selectionKey").asText();
            assertThat(selectionKey).isEqualTo("organization:" + code + "_" + tenant);
            var selection = get("/iam.role/scope-selection/descriptor?selectionKey=" + selectionKey)
                    .path("directSelections").get(0);
            assertThat(selection.path("selectionKey").asText()).isEqualTo(selectionKey);
            assertThat(selection.path("title").asText()).isEqualTo("Sales · " + code);
            assertThat(origin.path("organizationTitle").asText()).isEqualTo("Sales");
            assertThat(origin.path("organizationCode").asText()).isEqualTo(code);
            assertThat(origin.path("ownerScopeType").asText()).isEqualTo("organization");
            assertThat(origin.path("assignmentType").asText()).isEqualTo("account");
        });
        String selected = byCode.get("WEST");
        post(accountRoles, Map.of("changes", List.of(add(selected, account))), admin);
        var effective = get("/iam.permission_query/overview/" + account);
        assertThat(effective.path("sources")).hasSize(1);
        assertThat(effective.path("sources").get(0).path("roleId").asText()).isEqualTo(selected);
        assertThat(effective.path("roleOrigins").size()).isEqualTo(1);
        assertThat(effective.path("roleOrigins").path(selected)).isEqualTo(person.path("roleOrigins").path(selected));
    }

    @Test
    void rosterRejectsARevisionCommittedWhileWaitingForTheRoleWriteLock() throws Exception {
        openTenant(this::insertActiveTenant);
        var role = create("Concurrent assignment", "account", "standard");
        String id = role.path("id").asText();
        String members = "/iam.role/" + id + "/account-members";
        var request = Map.of("version", role.path("version").asInt(), "changes", List.of(add(id, account)));
        var response = postWhileRoleLocked(id, members, request, admin, () -> roleService.grantAction(id, "iam.user", "view"));
        assertThat(response.getStatusCode()).as("%s", response.getBody()).isEqualTo(HttpStatus.CONFLICT);
        assertThat(get(members)).isEmpty();
        var current = get("/iam.role/" + id + "/permissions");
        assertThat(userViewGranted(current)).isTrue();
        post(members, Map.of("version", current.path("version").asInt(), "changes", List.of(add(id, account))), admin);
        assertThat(get(members)).hasSize(1);
    }

    @Test
    void delegatedGroupEditRechecksNewMembersAfterWaitingForTheGroupLock() throws Exception {
        delegatedSales("view", "update");
        String home = "o_" + tenant;
        var operator = roleScopeHeaders(issueActiveSessionToken(tenant, account, account), "organization:" + home);
        var owner = roleScopeHeaders(issueSuperAdminSessionToken(), "organization:" + home);
        String first = organizationRole(home, "Existing member", "employment");
        String next = organizationRole(home, "Proposed member", "employment");
        String group = post("/iam.role/insert", Map.of("title", "Operators", "roleKind", "group",
                "memberRoleIds", first, "enabled", true), owner).path("data").path("id").asText();
        String view = "/iam.role/view/" + group;
        var before = get(view, operator);
        var change = ((com.fasterxml.jackson.databind.node.ObjectNode) before.deepCopy())
                .put("memberRoleIds", first + "," + next);
        String update = "/iam.role/update/" + group;
        var result = postWhileRoleLocked(group, update, change, operator, () ->
                roleService.grantAction(next, "iam.role", "employmentRoleGrants",
                        DataScopePolicy.ALL, TenantScopePolicy.CURRENT_TENANT));
        assertThat(result.getStatusCode()).as("%s", result.getBody()).isEqualTo(HttpStatus.FORBIDDEN);
        assertThat(get(view, operator)).isEqualTo(before);
        post("/iam.role/revoke/" + next, Map.of("moduleAlias", "iam.role", "actionCode", "employmentRoleGrants"), admin);
        post(update, change, operator);
        assertThat(get(view, operator).path("memberRoleIds").asText().split(",")).containsExactlyInAnyOrder(first, next);
    }

    private ResponseEntity<JsonNode> postWhileRoleLocked(String id, String path, Object request, HttpHeaders headers,
                                                         Runnable concurrentEdit) throws Exception {
        var pending = transactionTemplate.execute(status -> {
            PlatformAbilityRuntime.lockMutationPartition("iam.role", id);
            var response = java.util.concurrent.CompletableFuture.supplyAsync(() -> restTemplate.exchange(
                    path, HttpMethod.POST, new HttpEntity<>(request, headers), JsonNode.class));
            // Wait for the other connection to reach this exact partition, not for a fixed delay.
            long deadline = System.nanoTime() + java.util.concurrent.TimeUnit.SECONDS.toNanos(10);
            while (!Boolean.TRUE.equals(jdbcTemplate.queryForObject("""
                    select exists (select 1 from pg_locks where locktype = 'advisory' and not granted
                        and pg_backend_pid() = any(pg_blocking_pids(pid)))
                    """, Boolean.class))) {
                assertThat(response.isDone()).as("HTTP write must wait for the role definition").isFalse();
                assertThat(System.nanoTime()).as("HTTP write reached the role lock").isLessThan(deadline);
                java.util.concurrent.locks.LockSupport.parkNanos(10_000_000);
            }
            try (var operator = CurrentUserContext.use(CurrentUser.systemUser("editor", "Role editor"));
                 var scope = TenantContext.use(tenant)) {
                concurrentEdit.run();
            }
            return response;
        });
        return pending.get(10, java.util.concurrent.TimeUnit.SECONDS);
    }

    @Test
    void personAndRoleEditsAreAtomicAndBoundToTheirTarget() {
        openTenant(this::insertActiveTenant);
        var role = create("Review", "account", "standard");
        String id = role.path("id").asText();
        String members = "/iam.role/" + id + "/account-members";
        String reverse = "/iam.user/" + account + "/roles";
        String another = "other_" + account;
        insertUser(tenant, another, another);
        String outside = insertActiveTenant("other_" + tenant);
        String foreign = "foreign_" + account;
        insertUser(outside, foreign, foreign);
        reject(members, Map.of("version", role.path("version").asInt(), "changes",
                List.of(add(id, account), add(id, foreign))), admin);
        assertThat(get(members).isEmpty()).isTrue();
        reject(reverse, Map.of("changes", List.of(add(id, another))), admin);
        assertThat(get(reverse).path("choices").toString()).contains(id);
        post(reverse, Map.of("changes", List.of(add(id, account))), admin);
        var removal = removeAssignment(get(members).get(0));
        reject("/iam.user/" + another + "/roles", Map.of("changes", List.of(removal)), admin);
        assertThat(get(reverse).path("assignments").findValuesAsText("grantId")).contains(removal.get("removeGrantId"));
        post(reverse, Map.of("changes", List.of(removal)), admin);
        assertThat(get(members).isEmpty()).isTrue();
    }

    @Test
    void keepsEveryPositionAndSeparatesManualDirectoryAndInheritedGrants() {
        openTenant(this::insertActiveTenant);
        String org = "o_" + tenant, dept = "d_" + tenant, employee = "e_" + tenant;
        String first = "p1_" + tenant, second = "p2_" + tenant;
        insertOrganization(tenant, org, org, "Sales");
        insertDepartment(tenant, dept, org, dept, "West");
        insertEmployee(tenant, employee, org, dept, "E100", "Jane", false);
        insertEmployeeAccount(tenant, "link_" + tenant, employee, account, false);
        insertPosition(first, employee, org, dept, true);
        insertPosition(second, employee, org, dept, false);
        var role = create("Sales", "employment", "standard");
        String id = role.path("id").asText();
        var group = post("/iam.role/insert", Map.of("title", "West team", "assignmentType", "employment",
                "roleKind", "group", "memberRoleIds", id, "enabled", true), selection).path("data");
        String groupId = group.path("id").asText();
        var roster = "/iam.role/" + id + "/employment-members";
        var people = post(roster + "/candidates", Map.of("keyword", "Jane",
                "page", Map.of("pageNum", 1, "pageSize", 1)), admin);
        assertThat(people.path("records").get(0).path("positions").size()).isEqualTo(2);
        var candidate = people.path("records").get(0).path("positions").get(0);
        assertThat(candidate.toString()).contains("Sales", "West");
        String reverse = "/iam.employee/" + employee + "/roles";
        reject(roster, Map.of("version", role.path("version").asInt(), "changes", List.of(
                add(id, second), Map.of("roleId", id, "subjectId", first, "expectedUserId", "previous-account"))), admin);
        assertThat(get(roster)).isEmpty();
        post(reverse, Map.of("changes", List.of(add(id, first), add(groupId, second))), admin);
        try (var ignored = TenantContext.use(tenant)) {
            roleService.ensureDirectoryEmploymentRole(id, first, "external");
        }
        var members = get(roster);
        assertThat(get(roster + "/count").asInt()).isEqualTo(3);
        assertThat(members.size()).isEqualTo(3);
        assertThat(find(members, "groupId", groupId).path("groupTitle").asText()).isEqualTo("West team");
        var inherited = find(members, "groupId", groupId);
        var directory = find(members, "source", "directory");
        for (var protectedRow : List.of(inherited, directory)) {
            var remove = removeAssignment(protectedRow);
            reject(roster, Map.of("version", role.path("version").asInt(), "changes", List.of(remove)), admin);
            reject(reverse, Map.of("changes", List.of(remove)), admin);
        }
        reject("/iam.role/" + id + "/employment-grants/" + directory.path("grantId").asText() + "/delete?grantVersion=" + directory.path("grantVersion").asInt(),
                Map.of(), admin);
        var projected = get(reverse);
        assertThat(projected.path("tenantId").asText()).isEqualTo(tenant);
        assertThat(projected.path("userId").asText()).isEqualTo(account);
        assertThat(projected.path("assignments").size()).isEqualTo(4);
        var positions = get("/iam.permission_query/overview/" + account).path("positions");
        assertThat(positions.path(first).toString()).contains("Sales", "West");
        assertThat(positions.path(second).toString()).contains("Sales", "West");
        assertThat(get("/iam.role/" + groupId + "/permissions").path("memberPermissions").get(0)
                .path("id").asText()).isEqualTo(id);
        assertThat(get(roster).size()).isEqualTo(3);
    }

    @Test
    void staticReferenceCandidatesRequireTheTargetsOwnReferenceGrant() {
        openTenant(this::insertActiveTenant);
        String category = "cat_" + tenant;
        jdbcTemplate.update("""
                insert into iam_position_category (id, tenant_id, code, title, parent_id, enabled, deleted)
                values (?, ?, 'category', 'Local category', 'root', true, false),
                       (?, ?, 'category', 'Other tenant category', 'root', true, false)
                """, category, tenant, "other_" + tenant, insertActiveTenant("other_" + tenant));
        var id = create("Reference operator", "account", "standard").path("id").asText();
        var grant = "/iam.role/grant/" + id;
        var view = Map.of("moduleAlias", "iam.position_category", "actionCode", "view");
        post(grant + "/batch", Map.of("actions", List.of(
                Map.of("moduleAlias", "iam.position", "actionCode", "reference"), view)), admin);
        post("/iam.user/" + account + "/roles", Map.of("changes", List.of(add(id, account))), admin);
        var user = bearerHeaders(issueActiveSessionToken(tenant, account, account));
        var endpoint = "/platform.module/iam.position/references/categoryId/resolve";
        var requests = List.of(Map.of("mode", "QUERY"), Map.of("mode", "TRANSLATE", "values", List.of(category)),
                Map.of("mode", "TREE"), Map.of("mode", "TREE_CHILDREN"));
        for (var body : requests) {
            var denied = restTemplate.exchange(endpoint, HttpMethod.POST, new HttpEntity<>(body, user), JsonNode.class);
            assertThat(denied.getStatusCode()).as("%s %s", body, denied.getBody()).isEqualTo(HttpStatus.FORBIDDEN);
        }

        post("/iam.role/revoke/" + id, view, admin);
        post(grant, Map.of("moduleAlias", "iam.position_category", "actionCode", "reference"), admin);
        for (var body : requests) {
            assertThat(post(endpoint, body, user).toString()).as("%s", body)
                    .contains(category, "Local category").doesNotContain("Other tenant category");
        }
        var detail = restTemplate.exchange("/iam.position_category/view/" + category, HttpMethod.GET,
                new HttpEntity<>(user), JsonNode.class);
        assertThat(detail.getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
    }

    @Test
    void staticReferenceCandidatesUseThePublishedTargetScopeInEveryDeliveryMode() {
        var sales = salesWithTwoPositions();
        String role = sales.standard();
        String org = "o_" + tenant;
        var other = insertActiveTenant("other_" + tenant);
        insertOrganization(other, "foreign_" + tenant, "OUT", "Outside the tenant");
        jdbcTemplate.update("update iam_organization set parent_id = 'root' where id in (?, ?)", org, "foreign_" + tenant);
        String declaration = " where module_alias = 'iam.organization' and action_code = 'reference'";
        var original = jdbcTemplate.queryForObject("select data_auth_override from platform_module_action" + declaration,
                Boolean.class);
        String override = "update platform_module_action set data_auth_override = ?" + declaration;
        try {
            assertThat(jdbcTemplate.update(override, false)).isOne();
            post("/iam.role/grant/" + role + "/batch", Map.of("actions", List.of(
                    Map.of("moduleAlias", "iam.employee", "actionCode", "reference", "dataScopePolicy", "all"),
                    Map.of("moduleAlias", "iam.organization", "actionCode", "reference"))), admin);
            post("/iam.employee/" + sales.employee() + "/roles",
                    Map.of("changes", List.of(add(role, sales.first()))), admin);
            var picker = "/platform.module/iam.employee/references/organizationId/resolve";
            var modes = List.of(Map.of("mode", "QUERY"), Map.of("mode", "TRANSLATE", "values", List.of(org)),
                    Map.of("mode", "TREE"), Map.of("mode", "TREE_CHILDREN"));
            for (var request : modes) {
                assertThat(post(picker, request, sales.user()).toString()).as("%s", request)
                        .contains(org, "Sales").doesNotContain("Outside the tenant");
            }
            forbidden("/iam.organization/view/" + org, null, sales.user());
            jdbcTemplate.update(override, true);
            for (var request : modes) {
                assertThat(post(picker, request, sales.user()).toString()).as("%s", request).doesNotContain("Sales");
            }
        } finally {
            jdbcTemplate.update(override, original);
        }
    }

    @Test
    void anAuthorizedSourceDisplaysDeclaredTitlesWithoutGrantingAccessToTargetCandidates() {
        var sales = salesWithTwoPositions();
        post("/iam.role/grant/" + sales.standard() + "/batch", Map.of("actions", List.of(
                Map.of("moduleAlias", "iam.employee", "actionCode", "view", "dataScopePolicy", "all"),
                Map.of("moduleAlias", "iam.employee", "actionCode", "reference", "dataScopePolicy", "all"))), admin);
        post("/iam.employee/" + sales.employee() + "/roles",
                Map.of("changes", List.of(add(sales.standard(), sales.first()))), admin);
        var user = sales.user();
        var path = "/iam.employee/view/" + sales.employee();
        user.set("X-MuYun-Page-Context", "{\"organization\":\"o_" + tenant + "\"}");
        var details = get(path, user);
        assertThat(details.path("organizationTitle").asText()).as("%s", details).isEqualTo("Sales");
        assertThat(details.path("departmentTitle").asText()).isEqualTo("east_" + tenant);
        var row = find(post("/iam.employee/query", Map.of("externalQueryValues",
                Map.of("organizationId", "o_" + tenant)), user).path("records"), "id", sales.employee());
        assertThat(row.path("organizationTitle").asText()).isEqualTo("Sales");
        assertThat(row.path("id").asText()).isEqualTo(sales.employee());

        var picker = "/platform.module/iam.employee/references/organizationId/resolve";
        var translate = Map.of("mode", "TRANSLATE", "values", List.of("o_" + tenant));
        forbidden(picker, translate, user);
        forbidden(picker, Map.of("mode", "QUERY"), user);
        post("/iam.role/grant/" + sales.standard(), Map.of("moduleAlias", "iam.organization",
                "actionCode", "reference", "dataScopePolicy", "all"), admin);
        assertThat(post(picker, translate, user).toString()).contains("Sales");
        forbidden("/iam.organization/view/o_" + tenant, null, user);
        jdbcTemplate.update("update iam_department set enabled = false where id = ?", "east_" + tenant);
        assertThat(get(path, user).path("departmentTitle").asText(null)).isNull();
        var other = insertActiveTenant("other_" + tenant);
        var foreign = "foreign_" + tenant;
        insertOrganization(other, foreign, "OUT", "Outside the tenant");
        jdbcTemplate.update("update iam_employee set organization_id = ? where id = ?", foreign, sales.employee());
        jdbcTemplate.update("update iam_department set enabled = true, deleted = true where id = ?", "east_" + tenant);
        user.set("X-MuYun-Page-Context", "{\"organization\":\"" + foreign + "\"}");
        var removed = get(path, user);
        assertThat(removed.path("organizationTitle").asText(null)).isNull();
        assertThat(removed.path("departmentTitle").asText(null)).isNull();
        assertThat(removed.toString()).doesNotContain("Outside the tenant");
    }

    private String organizationRole(String org, String title, String type) {
        var scope = roleScopeHeaders(issueSuperAdminSessionToken(), "organization:" + org);
        return post("/iam.role/insert", Map.of("title", title, "roleKind", "standard", "assignmentType", type,
                "enabled", true), scope).path("data").path("id").asText();
    }

    @Test
    void delegatedRoleAdministrationStaysInsideTheGrantedOrganization() {
        var sales = salesWithTwoPositions();
        var home = "o_" + tenant;
        var other = "outside_" + tenant;
        insertOrganization(tenant, other, other, "Separate business");
        var local = organizationRole(home, "Local", "account");
        var foreign = organizationRole(other, "Foreign", "account");
        var foreignEmployment = organizationRole(other, "Foreign staff", "employment");
        var tenantRole = create("Whole tenant", "account", "standard").path("id").asText();
        var grants = new ArrayList<Map<String, String>>();
        for (var code : List.of("rolePermissions", "accountRoleGrants", "employmentRoleGrants"))
            grants.add(Map.of("moduleAlias", "iam.role", "actionCode", code, "dataScopePolicy", "organization"));
        grants.add(Map.of("moduleAlias", "iam.role", "actionCode", "create"));
        post("/iam.role/grant/" + sales.standard() + "/batch", Map.of("actions", grants), admin);
        post("/iam.employee/" + sales.employee() + "/roles",
                Map.of("changes", List.of(add(sales.standard(), sales.first()))), admin);

        var user = sales.user();
        var action = Map.of("moduleAlias", "iam.user", "actionCode", "view");
        assertThat(jdbcTemplate.queryForList("""
                select owner_scope_key from iam_role where tenant_id = ? and id in (?, ?, ?) and enabled and not deleted
                """, String.class, tenant, local, foreign, tenantRole))
                .containsExactlyInAnyOrder("organization:" + home, "organization:" + other, "tenant:" + tenant);
        assertThat(jdbcTemplate.queryForList("""
                select action_code from iam_role_action where tenant_id = ? and role_id = ? and module_alias = 'iam.role'
                  and data_scope_policy = 'organization' and enabled and not deleted
                """, String.class, tenant, sales.standard()))
                .containsExactlyInAnyOrder("rolePermissions", "accountRoleGrants", "employmentRoleGrants");
        var explanation = post("/iam.role/permissions/explain", Map.of("userId", account,
                "moduleAlias", "iam.role", "actionCode", "rolePermissions", "recordId", foreign), admin);
        assertThat(explanation.path("decision").asText()).isEqualTo("ROLE_GRANTED");
        assertThat(explanation.path("roles")).singleElement().satisfies(grant -> {
            assertThat(grant.path("roleId").asText()).isEqualTo(sales.standard());
            assertThat(grant.path("organizationId").asText()).isEqualTo(home);
            assertThat(grant.path("employeePositionId").asText()).isEqualTo(sales.first());
        });
        post("/iam.role/grant/" + local, action, user);
        assertThat(userViewGranted(get("/iam.role/" + local + "/permissions", user))).isTrue();
        assertThat(get("/iam.role/" + local + "/account-members", user)).isEmpty();
        int version = get("/iam.role/" + foreign + "/permissions").path("version").asInt();
        assertThat(find(get("/iam.role/actions/" + local, user).path("actions"),
                "actionCode", "rolePermissions").path("available").asBoolean()).isTrue();
        assertThat(find(get("/iam.role/actions/" + foreign, user).path("actions"),
                "actionCode", "rolePermissions").path("available").asBoolean(true)).isFalse();
        var denied = new ArrayList<String>();
        java.util.function.BiConsumer<String, Object> check = (endpoint, body) -> {
            var result = restTemplate.exchange("/iam.role/" + endpoint, body == null ? HttpMethod.GET : HttpMethod.POST,
                    new HttpEntity<>(body, user), JsonNode.class);
            if (result.getStatusCode() != HttpStatus.FORBIDDEN) denied.add(endpoint + " " + result.getStatusCode());
        };
        check.accept("grant/" + foreign, action);
        check.accept("revoke/" + foreign, action);
        check.accept("grant/" + foreign + "/batch", Map.of("actions", List.of(action)));
        check.accept("revoke/" + foreign + "/batch", Map.of("actions", List.of(action)));
        check.accept(foreign + "/permissions", null);
        check.accept(foreign + "/copy", Map.of("title", "Forbidden copy"));
        check.accept("permissionMatrix/" + foreign + "/replace", Map.of("version", version, "actions", List.of()));
        check.accept("permissionMatrix/" + foreign, Map.of("moduleAliases", List.of("iam.user")));
        check.accept("authorizationModules/" + foreign, null);
        check.accept("dataScopePolicyCatalog/" + foreign, null);
        check.accept(foreign + "/account-members", null);
        check.accept(foreign + "/account-members", Map.of("version", version,
                "changes", List.of(add(foreign, account))));
        check.accept(foreign + "/account-members/count", null);
        check.accept(foreign + "/account-role-candidates/query", Map.of());
        check.accept(foreign + "/account-grants", null);
        check.accept(foreign + "/account-grants", Map.of("userId", account));
        check.accept(foreignEmployment + "/employment-members", null);
        check.accept(foreignEmployment + "/employment-members/count", null);
        check.accept(foreignEmployment + "/employment-members/candidates", Map.of());
        check.accept(foreignEmployment + "/employment-selector/query", Map.of());
        check.accept(foreignEmployment + "/employment-grants", Map.of("employeePositionId", sales.first()));
        check.accept(tenantRole + "/permissions", null);
        assertThat(denied).as("Out-of-scope requests that were not denied").isEmpty();
        assertThat(explanation.path("recordResult").asText()).isEqualTo("OUTSIDE_SCOPE_OR_MISSING");
        assertThat(recordResult("iam.role", "rolePermissions", local)).isEqualTo("MATCHED");
        assertThat(get("/iam.role/" + foreign + "/permissions").path("version").asInt()).isEqualTo(version);
        assertThat(get("/iam.role/" + foreign + "/account-members")).isEmpty();
        assertThat(get("/iam.role/" + foreignEmployment + "/employment-members")).isEmpty();
        assertThat(jdbcTemplate.queryForObject("select count(*) from iam_role_action where role_id = ?",
                Integer.class, foreign)).isZero();
        assertThat(jdbcTemplate.queryForObject("select count(*) from iam_role where tenant_id = ? and title = ?",
                Integer.class, tenant, "Forbidden copy")).isZero();
    }

    @Test
    void organizationAccountScopeIncludesDescendantsButNeverATenantWithTheSameId() {
        openTenant(this::insertActiveTenant);
        insertOrganization(tenant, tenant, "HOME", "Home");
        var child = "child_" + tenant;
        insertOrganization(tenant, child, "SUB", "Subsidiary");
        jdbcTemplate.update("update iam_organization set parent_id = ? where id = ?", tenant, child);
        var manager = organizationRole(tenant, "Manager", "account");
        var local = organizationRole(child, "Child", "account");
        var wholeTenant = create("Tenant", "account", "standard").path("id").asText();
        post("/iam.role/grant/" + manager + "/batch", Map.of("actions", List.of(
                Map.of("moduleAlias", "iam.role", "actionCode", "rolePermissions", "dataScopePolicy", "all"),
                Map.of("moduleAlias", "iam.role", "actionCode", "view", "dataScopePolicy", "all"))), admin);
        post("/iam.user/" + account + "/roles", Map.of("changes", List.of(add(manager, account))), admin);
        var token = issueActiveSessionToken(tenant, account, account);
        var localHeaders = roleScopeHeaders(token, "organization:" + child);
        assertThat(get("/iam.role/" + local + "/permissions", localHeaders).path("roleId").asText()).isEqualTo(local);
        assertThat(post("/iam.role/query", Map.of(), localHeaders).path("records").findValuesAsText("id"))
                .containsExactly(local);
        assertThat(recordResult("iam.role", "rolePermissions", wholeTenant)).isEqualTo("OUTSIDE_SCOPE_OR_MISSING");
        var denied = restTemplate.exchange("/iam.role/" + wholeTenant + "/permissions", HttpMethod.GET,
                new HttpEntity<>(localHeaders), JsonNode.class);
        assertThat(denied.getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
    }

    private Sales delegatedSales(String... actions) {
        var sales = salesWithTwoPositions();
        var grants = new ArrayList<Map<String, String>>();
        for (var code : actions) {
            grants.add("create".equals(code) ? Map.of("moduleAlias", "iam.role", "actionCode", code)
                    : Map.of("moduleAlias", "iam.role", "actionCode", code, "dataScopePolicy", "organization"));
        }
        post("/iam.role/grant/" + sales.standard() + "/batch", Map.of("actions", grants), admin);
        post("/iam.employee/" + sales.employee() + "/roles",
                Map.of("changes", List.of(add(sales.standard(), sales.first()))), admin);
        return sales;
    }

    private void forbidden(String endpoint, Object body, HttpHeaders headers) {
        var result = restTemplate.exchange(endpoint, body == null ? HttpMethod.GET : HttpMethod.POST,
                new HttpEntity<>(body, headers), JsonNode.class);
        assertThat(result.getStatusCode()).as("%s %s", endpoint, result.getBody()).isEqualTo(HttpStatus.FORBIDDEN);
    }

    @Test
    void moduleAccessNeedsAnExplicitParentAccountAndCannotUndoATenantRestriction() {
        openTenant(this::insertActiveTenant);
        String module = "branchaccess.contract";
        installDynamicReferenceTarget("branchaccess", module, "target");
        openTenantApplication(tenant, "branchaccess");
        insertOrganization(tenant, "parent", "HQ", "Headquarters");
        insertOrganization(tenant, "child", "BR", "Branch");
        jdbcTemplate.update("update iam_organization set parent_id = 'parent' where id = 'child'");
        var manager = organizationRole("parent", "Module manager", "account");
        var action = Map.of("moduleAlias", "iam.organization", "actionCode", "manageModuleAccess", "dataScopePolicy", "all");
        post("/iam.role/grant/" + manager, action, admin);
        post("/iam.user/" + account + "/roles", Map.of("changes", List.of(add(manager, account))), admin);
        var user = bearerHeaders(issueActiveSessionToken(tenant, account, account));
        var path = "/iam.organization/child/module-access";
        var block = Map.of("moduleAlias", module, "restrict", true, "version", -1);
        forbidden("/iam.organization/parent/module-access", block, user);
        var entry = find(post(path, block, user).path("modules"), "moduleAlias", module);
        assertThat(entry.path("issuerId").asText()).isEqualTo("parent");
        assertThat(entry.path("restrictedAt").asText()).isEqualTo("child");
        insertOrganization(tenant, "root_hq", "ROOT", "Global");
        jdbcTemplate.update("update iam_organization set parent_id = 'root_hq' where id = 'parent'");
        var root = organizationRole("root_hq", "Global manager", "account");
        post("/iam.role/grant/" + root, action, admin);
        post("/iam.user/" + account + "/roles", Map.of("changes", List.of(add(root, account))), admin);
        assertThat(find(get(path, user).path("modules"), "moduleAlias", module).path("editable").asBoolean()).isTrue();
        post(path, Map.of("moduleAlias", module, "restrict", false, "version", 0), user);
        post(path, Map.of("moduleAlias", module, "restrict", true, "version", 1), admin);
        assertThat(find(get(path, user).path("modules"), "moduleAlias", module).path("editable").asBoolean(true)).isFalse();
        forbidden(path, Map.of("moduleAlias", module, "restrict", false, "version", 2), user);
    }

    @Test
    void reopeningSharingRequiresExplicitReassignmentAndKeepsIndependentGrants() {
        var sales = delegatedSales("view", "create", "update", "rolePermissions", "employmentRoleGrants");
        assertThat(jdbcTemplate.queryForObject("""
                select is_nullable from information_schema.columns
                where table_schema = 'public' and table_name = 'iam_employment_role_grant'
                  and column_name = 'shared_assignment'
                """, String.class)).isEqualTo("NO");
        var shared = create("Shared source", "employment", "standard").path("id").asText();
        var grants = "/iam.role/" + shared + "/employment-grants";
        var assignment = Map.of("employeePositionId", sales.second());
        post(grants, assignment, sales.user());
        post(grants, Map.of("employeePositionId", sales.first()), admin);
        var group = post("/iam.role/insert", Map.of("title", "Branch group", "roleKind", "group",
                "assignmentType", "employment", "memberRoleIds", shared, "enabled", true),
                roleScopeHeaders(issueSuperAdminSessionToken(), "organization:o_" + tenant)).path("data").path("id").asText();
        for (var policy : List.of("private", "tenant")) {
            var row = (com.fasterxml.jackson.databind.node.ObjectNode) get("/iam.role/view/" + shared, selection);
            post("/iam.role/update/" + shared, row.put("sharePolicy", policy), selection);
            assertThat(get(grants).findValuesAsText("employeePositionId")).containsExactly(sales.first());
            assertThat(jdbcTemplate.queryForObject("select member_role_ids from iam_role where id = ?", String.class, group)).isNullOrEmpty();
        }
        post(grants, assignment, sales.user());
        assertThat(get(grants).findValuesAsText("employeePositionId")).containsExactlyInAnyOrder(sales.first(), sales.second());
    }

    @Test
    void sharedEmploymentRolesAreUsableWithoutDelegatingTheirDefinition() {
        var sales = delegatedSales("view", "create", "update", "rolePermissions", "employmentRoleGrants");
        var home = "o_" + tenant;
        var user = sales.user();
        var shared = create("Shared standard", "employment", "standard").path("id").asText();
        var endpoint = "/iam.role/shared/" + home;
        assertThat(get("/iam.role/shared?selectionKey=organization:" + home, user).findValuesAsText("id")).contains(shared).doesNotContain(sales.standard());
        assertThat(get(endpoint + "/" + shared + "/overview", user).path("memberPermissions").get(0).path("id").asText()).isEqualTo(shared);
        forbidden("/iam.role/grant/" + shared, Map.of("moduleAlias", "iam.user", "actionCode", "view"), user);
        post("/iam.role/" + shared + "/employment-grants", Map.of("employeePositionId", sales.second()), user);
        var copy = post(endpoint + "/" + shared + "/copy", Map.of("title", "My private standard"), user)
                .path("data").asText();
        assertThat(jdbcTemplate.queryForMap("select owner_scope_id, share_policy from iam_role where id = ?", copy))
                .containsEntry("owner_scope_id", home).containsEntry("share_policy", "private");
        assertThat(get("/iam.role/" + copy + "/employment-grants", user)).isEmpty();
        post("/iam.role/grant/" + shared, Map.of("moduleAlias", "iam.role", "actionCode", "rolePermissions",
                "dataScopePolicy", "organization"), admin);
        assertThat(get("/iam.role/shared?selectionKey=organization:" + home, user).findValuesAsText("id")).doesNotContain(shared);
        forbidden(endpoint + "/" + shared + "/copy", Map.of("title", "Unsafe"), user);
    }

    @Test
    void delegatedAdministratorsCanConfigureBusinessRolesButCannotDelegateRoleManagement() {
        var sales = delegatedSales("view", "create", "update", "enable", "rolePermissions",
                "accountRoleGrants", "employmentRoleGrants");
        var home = "o_" + tenant;
        var user = sales.user();
        var local = organizationRole(home, "Team member", "employment");
        var audit = Map.of("moduleAlias", "iam.user", "actionCode", "view", "dataScopePolicy", "all");
        var management = Map.of("moduleAlias", "iam.role", "actionCode", "employmentRoleGrants", "dataScopePolicy", "all");
        var configured = "/iam.role/" + local + "/permissions";
        var workspace = get(configured, user);
        var catalogue = find(workspace.path("matrix").path("modules"), "moduleAlias", "iam.role").path("actions");
        assertThat(catalogue.findValuesAsText("actionCode")).contains("view")
                .doesNotContain("rolePermissions", "employmentRoleGrants", "accountRoleGrants", "create", "update", "enable");
        var version = workspace.path("version").asInt();
        forbidden("/iam.role/grant/" + local, management, user);
        forbidden("/iam.role/grant/" + local + "/batch", Map.of("actions", List.of(audit, management)), user);
        forbidden("/iam.role/permissionMatrix/" + local + "/replace", Map.of("version", version, "actions",
                List.of(Map.of("moduleAlias", "iam.role", "actionCode", "disable", "granted", true,
                        "dataScopePolicy", "all"))), user);
        assertThat(get(configured).path("version").asInt()).isEqualTo(version);
        assertThat(userViewGranted(get(configured))).isFalse();

        post("/iam.role/grant/" + local, audit, user);
        assertThat(userViewGranted(get(configured, user))).isTrue();
        var copy = post("/iam.role/" + local + "/copy", Map.of("title", "Local copy"), user).path("data").asText();
        assertThat(userViewGranted(get("/iam.role/" + copy + "/permissions", user))).isTrue();
        var members = "/iam.role/" + local + "/employment-grants";
        var assignment = Map.of("employeePositionId", sales.second());
        post(members, assignment, user);
        var binding = get(members, user).get(0);
        post(members + "/" + binding.path("id").asText() + "/delete?grantVersion=" + binding.path("version").asInt(),
                Map.of(), user);
        assertThat(get(members)).isEmpty();

        var localHeaders = roleScopeHeaders(issueSuperAdminSessionToken(), "organization:" + home);
        var groupBody = Map.of("title", "Group", "roleKind", "group", "memberRoleIds", local, "enabled", true);
        var group = post("/iam.role/insert", groupBody, localHeaders).path("data").path("id").asText();
        post("/iam.role/grant/" + local, management, admin);
        forbidden("/iam.role/" + local + "/copy", Map.of("title", "Unauthorized"), user);
        forbidden("/iam.role/revoke/" + local, audit, user);
        forbidden(members, assignment, user);
        forbidden("/iam.role/" + group + "/employment-members",
                Map.of("version", 0, "changes", List.of(add(group, sales.second()))), user);
        for (String protectedId : List.of(local, group)) {
            var diagnosis = post("/iam.role/permissions/explain", Map.of("userId", account, "moduleAlias", "iam.role",
                    "actionCode", "employmentRoleGrants", "recordId", protectedId), admin);
            assertThat(diagnosis.path("recordResult").asText()).isEqualTo("OUTSIDE_SCOPE_OR_MISSING");
            assertThat(diagnosis.path("scopes")).singleElement().satisfies(scope -> {
                assertThat(scope.path("contributes").asBoolean()).isTrue();
                assertThat(scope.path("matched").asBoolean(true)).as("%s", diagnosis).isFalse();
            });
        }
        assertThat(get(members)).isEmpty();
        assertThat(get("/iam.role/" + group + "/employment-members")).isEmpty();

        var operator = roleScopeHeaders(issueActiveSessionToken(tenant, account, account), "organization:" + home);
        forbidden("/iam.role/insert", Map.of("title", "Unauthorized", "roleKind", "group", "memberRoleIds", local,
                "enabled", true), operator);
        post("/iam.role/disable/" + local, Map.of("version", get(configured).path("version").asInt()), localHeaders);
        var disabled = get("/iam.role/view/" + local, localHeaders);
        var enable = Map.of("version", disabled.path("version").asInt());
        forbidden("/iam.role/enable/" + local, enable, operator);
        assertThat(get("/iam.role/view/" + local, localHeaders).path("enabled").asBoolean()).isFalse();
        post("/iam.role/enable/" + local, enable, localHeaders);
        assertThat(jdbcTemplate.queryForObject("select count(*) from iam_role where tenant_id = ? and title = ?",
                Integer.class, tenant, "Unauthorized")).isZero();
        post("/iam.role/revoke/" + local, management, admin);
        post(members, assignment, user);
        var unprotected = post("/iam.role/permissions/explain", Map.of("userId", account, "moduleAlias", "iam.role",
                "actionCode", "employmentRoleGrants", "recordId", group), admin);
        assertThat(unprotected.path("recordResult").asText()).isEqualTo("MATCHED");
        assertThat(unprotected.path("scopes").get(0).path("matched").asBoolean()).isTrue();
    }

    @Test
    void roleCreationAndGroupsRespectTheOperatorsAuthorizedOrganizations() {
        var sales = delegatedSales("view", "create", "update", "rolePermissions", "employmentRoleGrants");
        var home = "o_" + tenant;
        var other = "elsewhere_" + tenant;
        insertOrganization(tenant, other, other, "Outside");
        var foreign = organizationRole(other, "Outside", "employment");
        var token = issueActiveSessionToken(tenant, account, account);
        var operator = roleScopeHeaders(token, "organization:" + home);
        var body = Map.of("title", "New role", "roleKind", "standard", "assignmentType", "employment", "enabled", true);
        forbidden("/iam.role/insert", body, roleScopeHeaders(token, "tenant:" + tenant));
        forbidden("/iam.role/insert", body, roleScopeHeaders(token, "organization:" + other));
        var created = post("/iam.role/insert", body, operator).path("data").path("id").asText();
        assertThat(get("/iam.role/scope-selection/descriptor", sales.user()).path("directSelections")
                .findValuesAsText("selectionKey")).containsExactly("organization:" + home);
        var choices = post("/iam.role/scope-selection/candidates",
                Map.of("level", "organization", "navigationKey", "tenant:" + tenant), sales.user());
        assertThat(choices.path("records").findValuesAsText("selectionKey")).containsExactly("organization:" + home);
        var groupBody = Map.of("title", "Unauthorized group", "roleKind", "group", "assignmentType", "employment",
                "memberRoleIds", foreign, "enabled", true);
        forbidden("/iam.role/insert", groupBody, operator);
        var group = post("/iam.role/insert", groupBody, roleScopeHeaders(issueSuperAdminSessionToken(),
                "organization:" + home)).path("data").path("id").asText();
        forbidden("/iam.role/" + group + "/permissions", null, operator);
        forbidden("/iam.role/" + group + "/employment-grants", Map.of("employeePositionId", sales.second()), operator);
        post("/iam.role/insert", Map.of("title", "Local team", "roleKind", "group", "assignmentType", "employment",
                "memberRoleIds", created, "enabled", true), operator);
        assertThat(jdbcTemplate.queryForList("select owner_scope_key from iam_role where tenant_id = ? and title = ?",
                String.class, tenant, "New role")).containsExactly("organization:" + home);
    }

    @Test
    void deletingADelegatedRoleChecksAllAffectedGroupsBeforeRemovingTheMember() {
        delegatedSales("view", "delete");
        String home = "o_" + tenant;
        var operator = roleScopeHeaders(issueActiveSessionToken(tenant, account, account), "organization:" + home);
        var homeAdmin = roleScopeHeaders(issueSuperAdminSessionToken(), "organization:" + home);
        var retained = organizationRole(home, "Retained", "employment");
        var removable = organizationRole(home, "Removable", "employment");
        var locked = organizationRole(home, "Shared with another group", "employment");
        var group = post("/iam.role/insert", Map.of("title", "Home team", "roleKind", "group",
                "memberRoleIds", String.join(",", retained, removable, locked), "enabled", true), homeAdmin)
                .path("data").path("id").asText();
        var other = "elsewhere_" + tenant;
        insertOrganization(tenant, other, other, "Outside");
        var foreignGroup = post("/iam.role/insert", Map.of("title", "Outside team", "roleKind", "group",
                "memberRoleIds", locked, "enabled", true), roleScopeHeaders(issueSuperAdminSessionToken(),
                "organization:" + other)).path("data").path("id").asText();

        var before = get("/iam.role/view/" + group, homeAdmin);
        var delete = "/iam.role/delete/";
        forbidden(delete + locked, Map.of("version", 0), operator);
        assertThat(get("/iam.role/view/" + group, homeAdmin)).isEqualTo(before);
        assertThat(jdbcTemplate.queryForObject("select member_role_ids from iam_role where id = ?", String.class, foreignGroup))
                .isEqualTo(locked);
        assertThat(get("/iam.role/view/" + locked, homeAdmin).path("version").asInt(-1)).isZero();

        post(delete + removable, Map.of("version", 0), operator);
        var updated = get("/iam.role/view/" + group, homeAdmin);
        assertThat(updated.path("memberRoleIds").asText().split(",")).containsExactlyInAnyOrder(retained, locked);
        assertThat(updated.path("version").asInt()).isEqualTo(before.path("version").asInt() + 1);
        assertThat(jdbcTemplate.queryForObject("select deleted from iam_role where id = ?", Boolean.class, removable)).isTrue();
    }

    @Test
    void membershipDelegationFiltersPeoplePositionsAndBindingsBeforePagingOrWriting() {
        var sales = delegatedSales("accountRoleGrants", "employmentRoleGrants");
        var user = sales.user();
        var home = "o_" + tenant;
        var outside = "outside_" + tenant;
        var person = "foreign_" + tenant;
        var remoteAccount = "remote_" + tenant;
        var unlinked = "unlinked_" + tenant;
        var remoteJob = "foreignJob_" + tenant;
        insertOrganization(tenant, outside, outside, "Separate business");
        insertDepartment(tenant, outside, outside, outside, "Outside department");
        insertUser(tenant, remoteAccount, remoteAccount);
        insertUser(tenant, unlinked, unlinked);
        insertEmployee(tenant, person, outside, outside, "E200", "Alice", false);
        insertEmployeeAccount(tenant, "outsideLink_" + tenant, person, remoteAccount, false);
        insertPosition(remoteJob, person, outside, outside, true);
        // A visible person does not make all their positions visible.
        jdbcTemplate.update("update iam_employee_position set organization_id = ?, department_id = ? where id = ?",
                outside, outside, sales.second());
        var accountRole = organizationRole(home, "Reception", "account");
        var employment = organizationRole(home, "Staff", "employment");
        var accounts = "/iam.role/" + accountRole + "/account-";
        var jobs = "/iam.role/" + employment + "/employment-";
        var firstPage = Map.of("page", Map.of("pageNum", 1, "pageSize", 1));
        var candidates = post(accounts + "role-candidates/query", firstPage, user);
        assertThat(candidates.path("total").asInt()).isEqualTo(1);
        assertThat(candidates.path("records").get(0).path("id").asText()).isEqualTo(account);
        var employees = post(jobs + "members/candidates", firstPage, user);
        assertThat(employees.path("total").asInt()).isEqualTo(1);
        var employee = employees.path("records").get(0);
        assertThat(employee.path("id").asText()).isEqualTo(sales.employee());
        assertThat(employee.path("positions").findValuesAsText("id")).containsExactly(sales.first());
        var legacy = post(jobs + "selector/query", Map.of(), user);
        assertThat(legacy.path("total").asInt()).isEqualTo(1);
        assertThat(legacy.toString()).contains(sales.first()).doesNotContain(sales.second(), remoteJob);

        forbidden(accounts + "grants", Map.of("userId", remoteAccount), user);
        forbidden(accounts + "grants", Map.of("userId", unlinked), user);
        forbidden(jobs + "grants", Map.of("employeePositionId", sales.second()), user);
        forbidden(jobs + "grants", Map.of("employeePositionId", remoteJob), user);
        forbidden(jobs + "members", Map.of("version", 0, "changes",
                List.of(add(employment, sales.first()), add(employment, remoteJob))), user);
        assertThat(get(jobs + "members")).isEmpty();
        assertThat(get(accounts + "members")).isEmpty();

        post(accounts + "grants", Map.of("userId", remoteAccount), admin);
        forbidden(jobs + "grants", Map.of("employeePositionId", remoteJob), admin);
        // A private role can have a historical binding after its holder transfers out.
        jdbcTemplate.update("""
                update iam_employee_position set organization_id = ?, department_id =
                  (select department_id from iam_employee_position where id = ?) where id = ?
                """, home, sales.first(), remoteJob);
        post(jobs + "grants", Map.of("employeePositionId", remoteJob), admin);
        jdbcTemplate.update("update iam_employee_position set organization_id = ?, department_id = ? where id = ?",
                outside, outside, remoteJob);
        var accountGrant = get(accounts + "grants").get(0);
        var jobGrant = get(jobs + "grants").get(0);
        for (var endpoint : List.of(accounts, jobs)) {
            var row = endpoint.equals(accounts) ? accountGrant : jobGrant;
            forbidden(endpoint + "grants/" + row.path("id").asText() + "/delete?grantVersion="
                    + row.path("version").asInt(), Map.of(), user);
            assertThat(get(endpoint + "members", user)).isEmpty();
            assertThat(get(endpoint + "grants", user)).isEmpty();
            assertThat(get(endpoint + "members/count", user).asInt()).isZero();
            assertThat(get(endpoint + "members/count").asInt()).isOne();
        }
        var original = get(jobs + "members").get(0);
        reject(jobs + "members", Map.of("version", 0, "changes", List.of(Map.of("roleId", employment,
                "subjectId", remoteJob, "updateGrantId", original.path("grantId").asText(),
                "grantVersion", original.path("grantVersion").asInt(), "reason", "Changed"))), user);
        assertThat(get(jobs + "members").get(0)).isEqualTo(original);

        post(accounts + "members", Map.of("version", 0, "changes", List.of(add(accountRole, account))), user);
        post(jobs + "members", Map.of("version", 0, "changes", List.of(add(employment, sales.first()))), user);
        for (var endpoint : List.of(accounts, jobs)) {
            assertThat(get(endpoint + "members/count", user).asInt()).isOne();
            assertThat(get(endpoint + "members/count").asInt()).isEqualTo(2);
            assertThat(get(endpoint + "members", user).toString()).contains(account).doesNotContain(remoteAccount);
            assertThat(get(endpoint + "grants", user)).hasSize(1);
        }
        forbidden("/iam.role/" + accountRole + "/permissions", null, user);
    }

    private Sales exportableSales() {
        var sales = salesWithTwoPositions(Map.of(EntityCapability.EXCHANGE, true));
        post("/iam.role/grant/" + sales.standard() + "/batch", Map.of("actions", List.of(
                Map.of("moduleAlias", sales.module(), "actionCode", "view", "dataScopePolicy", "all"),
                Map.of("moduleAlias", sales.module(), "actionCode", "export", "dataScopePolicy", "owner"))), admin);
        post("/iam.employee/" + sales.employee() + "/roles",
                Map.of("changes", List.of(add(sales.standard(), sales.first()))), admin);
        return sales;
    }

    @Test
    void selectedExportsRejectMixedScopesOnBothTransports() {
        var sales = exportableSales();
        var selected = Map.of("ids", List.of(sales.own(), sales.colleague()));
        var diagnosis = post("/iam.role/permissions/explain", Map.of("userId", account, "moduleAlias", sales.module(),
                "actionCode", "export", "recordId", sales.colleague()), admin);
        assertThat(diagnosis.path("recordResult").asText()).isEqualTo("OUTSIDE_SCOPE_OR_MISSING");
        assertThat(find(diagnosis.path("scopes"), "actionCode", "view").path("matched").asBoolean()).isTrue();
        assertThat(find(diagnosis.path("scopes"), "actionCode", "export").path("matched").asBoolean(true)).isFalse();
        for (var path : List.of("/exchange/files/export", "/export/selected")) {
            var endpoint = "/" + sales.module() + path;
            var allowed = restTemplate.exchange(endpoint, HttpMethod.POST,
                    new HttpEntity<>(Map.of("ids", List.of(sales.own())), sales.user()), byte[].class);
            assertThat(allowed.getStatusCode()).as("%s %s", path, allowed.getStatusCode().isError()
                    ? new String(allowed.getBody(), java.nio.charset.StandardCharsets.UTF_8) : "").isEqualTo(HttpStatus.OK);
            for (var body : List.of(selected, Map.of("ids", selected.get("ids"), "query",
                    Map.of("page", Map.of("pageNum", 1, "pageSize", 1))))) {
                var rejected = restTemplate.exchange(endpoint, HttpMethod.POST,
                        new HttpEntity<>(body, sales.user()), byte[].class);
                assertThat(rejected.getStatusCode()).as("%s %s", path, body).isEqualTo(HttpStatus.FORBIDDEN);
            }
        }
    }

    @Test
    void exportCannotMixTheAuthorizedOwnerWithContentWrittenAfterReassignment() throws Exception {
        var sales = exportableSales();
        var table = sales.module().replace('.', '_');
        var changed = new java.util.concurrent.atomic.AtomicBoolean();
        // A second connection commits the reassignment between selection and reopening the row.
        doAnswer(call -> {
            if (changed.compareAndSet(false, true)) {
                var update = java.util.concurrent.CompletableFuture.supplyAsync(() -> jdbcTemplate.update(
                        "update " + table + " set auth_user_id = ?, title = ? where id = ?",
                        "someone-else", "Restricted revision", sales.own()));
                assertThat(update.get(10, java.util.concurrent.TimeUnit.SECONDS)).isEqualTo(1);
            }
            return call.callRealMethod();
        }).when(receipts).document(org.mockito.ArgumentMatchers.eq(sales.module()),
                org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.any());
        var endpoint = "/" + sales.module() + "/exchange/files/export";
        var request = new HttpEntity<>(Map.of("ids", List.of(sales.own())), sales.user());
        var result = restTemplate.exchange(endpoint, HttpMethod.POST, request, byte[].class);
        assertThat(changed).isTrue();
        assertThat(result.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(workbookXml(result.getBody())).contains("east_" + tenant).doesNotContain("Restricted revision");
        var next = restTemplate.exchange(endpoint, HttpMethod.POST, request, byte[].class);
        assertThat(next.getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
    }

    private static String workbookXml(byte[] bytes) throws java.io.IOException {
        var xml = new StringBuilder();
        try (var zip = new java.util.zip.ZipInputStream(new java.io.ByteArrayInputStream(bytes))) {
            for (var entry = zip.getNextEntry(); entry != null; entry = zip.getNextEntry()) {
                if (entry.getName().endsWith(".xml")) xml.append(new String(zip.readAllBytes(), java.nio.charset.StandardCharsets.UTF_8));
            }
        }
        return xml.toString();
    }

    @Test
    void queryExportLimitsTheAuthorizedResultRatherThanTheVisibleList() throws Exception {
        var sales = exportableSales();
        var table = sales.module().replace('.', '_');
        jdbcTemplate.update("insert into " + table + " (id, tenant_id, title, auth_user_id, deleted) "
                + "select 'other_' || n, ?, 'Unauthorized contract', 'someone-else', false from generate_series(1,1000) n", tenant);
        assertThat(post("/" + sales.module() + "/query", Map.of(), sales.user()).path("total").asInt()).isGreaterThan(1000);
        var response = restTemplate.exchange("/" + sales.module() + "/exchange/files/export", HttpMethod.POST,
                new HttpEntity<>(Map.of("query", Map.of()), sales.user()), byte[].class);
        assertThat(response.getStatusCode()).as("%s", response.getStatusCode().isError()
                ? new String(response.getBody(), java.nio.charset.StandardCharsets.UTF_8) : "").isEqualTo(HttpStatus.OK);
        assertThat(workbookXml(response.getBody())).contains("east_" + tenant).doesNotContain("Unauthorized contract", "west_" + tenant);
        post("/iam.role/grant/" + sales.standard(), Map.of("moduleAlias", sales.module(),
                "actionCode", "export", "dataScopePolicy", "all"), admin);
        var endpoint = "/" + sales.module() + "/exchange/files/export";
        var tooMany = restTemplate.exchange(endpoint, HttpMethod.POST,
                new HttpEntity<>(Map.of("query", Map.of()), sales.user()), JsonNode.class);
        assertThat(tooMany.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(tooMany.getBody().path("message").asText()).contains("1000");
        var ids = java.util.stream.IntStream.rangeClosed(1, 101).mapToObj(i -> "other_" + i).toList();
        var selected = restTemplate.exchange(endpoint, HttpMethod.POST,
                new HttpEntity<>(Map.of("query", Map.of(), "ids", ids), sales.user()), byte[].class);
        assertThat(selected.getStatusCode()).as("server-side selection is independent of the client query limit")
                .isEqualTo(HttpStatus.OK);
    }

    private record Sales(String module, String employee, String first, String second, String own,
                         String colleague, String outside, HttpHeaders user, String standard) {}

    private Sales salesWithTwoPositions() {
        return salesWithTwoPositions(Map.of());
    }

    private Sales salesWithTwoPositions(Map<EntityCapability, Boolean> capabilities) {
        openTenant(this::insertActiveTenant);
        String app = "sales" + Long.toUnsignedString(System.nanoTime(), 36);
        String module = app + ".contract";
        installDynamicReferenceTarget(app, module, "contract", capabilities);
        openTenantApplication(tenant, app);

        String org = "o_" + tenant, employee = "e_" + tenant;
        String east = "east_" + tenant, west = "west_" + tenant, other = "other_" + tenant;
        String first = "p1_" + tenant, second = "p2_" + tenant;
        insertOrganization(tenant, org, org, "Sales");
        for (var department : List.of(east, west, other)) {
            insertDepartment(tenant, department, org, department, department);
        }
        insertEmployee(tenant, employee, org, east, "E100", "Jane", false);
        insertEmployeeAccount(tenant, "link_" + tenant, employee, account, false);
        insertPosition(first, employee, org, east, true);
        insertPosition(second, employee, org, west, false);
        String own = contract(module, org, east, account);
        String colleague = contract(module, org, west, "colleague");
        String outside = contract(module, org, other, "other");
        var user = bearerHeaders(issueActiveSessionToken(tenant, account, account));

        String standard = contractRole(module, "Regional sales", "department", "roleDefault");
        return new Sales(module, employee, first, second, own, colleague, outside, user, standard);
    }

    @Test
    void sharedGrantKeepsQueryScopedWhileViewAndUpdateFollowTheirOwnPublishedPolicies() {
        var sales = salesWithTwoPositions(Map.of(EntityCapability.EXCHANGE, true));
        String module = sales.module();
        String role = sales.standard();
        var user = sales.user();
        try (var actor = CurrentUserContext.use(CurrentUser.systemUser("publisher", "Publisher"));
             var scope = TenantContext.system("publish action overrides for one test module")) {
            assertThat(jdbcTemplate.update("""
                    update platform_module_action set data_auth_override = false
                    where module_alias = ? and action_code in ('view','update')
                    """, module)).isEqualTo(2);
            dynamicRuntimeRefreshService.refresh(module);
        }
        var editor = get("/iam.role/" + role + "/permissions");
        var actions = find(editor.path("matrix").path("modules"), "moduleAlias", module).path("actions");
        assertThat(find(actions, "actionCode", "view").path("dataAuth").asBoolean()).isTrue();
        assertThat(find(actions, "actionCode", "update").path("dataAuth").asBoolean(true)).isFalse();
        post("/iam.role/permissionMatrix/" + role + "/replace",
                Map.of("version", editor.path("version").asInt(), "actions", List.of(
                        Map.of("moduleAlias", module, "actionCode", "view", "granted", true, "dataScopePolicy", "owner"),
                        Map.of("moduleAlias", module, "actionCode", "update", "granted", true))), admin);
        String copy = post("/iam.role/" + role + "/copy", Map.of("title", "Published policies"), admin)
                .path("data").asText();
        var copied = find(get("/iam.role/" + copy + "/permissions").path("matrix").path("modules"),
                "moduleAlias", module).path("actions");
        assertThat(find(copied, "actionCode", "view").path("dataScopePolicy").asText()).isEqualTo("owner");
        assertThat(find(copied, "actionCode", "update").path("dataScopePolicy").asText()).isEqualTo("none");
        post("/iam.employee/" + sales.employee() + "/roles",
                Map.of("changes", List.of(add(copy, sales.first()))), admin);

        assertThat(post("/" + module + "/query", Map.of(), user).path("records").findValuesAsText("id"))
                .containsExactly(sales.own());
        String target = sales.colleague();
        assertThat(recordResult(module, "query", target)).isEqualTo("OUTSIDE_SCOPE_OR_MISSING");
        assertThat(recordResult(module, "view", target)).isEqualTo("MATCHED");
        assertThat(recordResult(module, "update", target)).isEqualTo("MATCHED");
        String view = "/" + module + "/view/" + target;
        var current = get(view, user);
        post("/" + module + "/update/" + target, Map.of("version", current.path("version").asInt(),
                "values", Map.of("title", "Updated outside the list")), user);
        assertThat(get(view, user).path("values").path("title").asText()).isEqualTo("Updated outside the list");
    }

    @Test
    void mergingEquivalentRolesPreservesBothDepartmentsAndOwnerOnlyUpdates() {
        var sales = salesWithTwoPositions();
        String module = sales.module(), employee = sales.employee(), standard = sales.standard();
        String first = sales.first(), second = sales.second(), own = sales.own();
        String colleague = sales.colleague(), outside = sales.outside();
        var user = sales.user();
        String duplicate = contractRole(module, "Legacy sales", "owner", "department");
        String path = "/iam.employee/" + employee + "/roles";
        post(path, Map.of("changes", List.of(add(standard, first), add(duplicate, first), add(duplicate, second))), admin);
        var before = get(path).path("assignments");
        assertThat(before).hasSize(3);
        assertContractAccess(module, user, own, colleague);

        // The same role on two jobs still supplies two departments.
        var changes = new ArrayList<Map<String, String>>();
        for (var row : before) {
            if (duplicate.equals(row.path("roleId").asText())) {
                changes.add(removeAssignment(row));
            }
        }
        changes.add(add(standard, second));
        post(path, Map.of("changes", changes), admin);
        var after = get(path).path("assignments");
        assertThat(after.findValuesAsText("roleId")).containsExactly(standard, standard);
        assertThat(after.valueStream().map(row -> row.path("subject").path("id").asText()))
                .containsExactlyInAnyOrder(first, second);
        assertThat(after.findValuesAsText("grantId")).contains(find(before, "roleId", standard).path("grantId").asText());
        assertContractAccess(module, user, own, colleague);
        assertThat(recordResult(module, "view", outside)).isEqualTo("OUTSIDE_SCOPE_OR_MISSING");

        var secondJob = after.valueStream().filter(row -> second.equals(row.path("subject").path("id").asText()))
                .findFirst().orElseThrow();
        post(path, Map.of("changes", List.of(removeAssignment(secondJob))), admin);
        assertThat(post("/" + module + "/query", Map.of(), user).path("records").findValuesAsText("id"))
                .containsExactly(own);
        assertThat(recordResult(module, "view", colleague)).isEqualTo("OUTSIDE_SCOPE_OR_MISSING");
    }

    private List<String> approvers(String roleId, String organization) {
        try (var scope = TenantContext.use(tenant)) {
            return workflowIdentities.resolve(new WorkflowParticipantRule("ROLE", List.of(roleId), null, null, 0, false),
                    account, organization);
        }
    }

    @Test
    void expiryRemovesOnlyTheDepartmentsFromTheGroupWithoutChangingSession() {
        var sales = salesWithTwoPositions();
        String id = sales.standard();
        String reverse = "/iam.employee/" + sales.employee() + "/roles";
        String members = "/iam.role/" + id + "/employment-members";
        var group = post("/iam.role/insert", Map.of("title", "Weekend team", "assignmentType", "employment",
                "roleKind", "group", "memberRoleIds", id, "enabled", true), selection).path("data");
        String groupId = group.path("id").asText();
        var until = Instant.now().plusSeconds(300).truncatedTo(ChronoUnit.MILLIS);
        post(reverse, Map.of("changes", List.of(add(id, sales.first()),
                Map.of("roleId", groupId, "subjectId", sales.second(), "expectedUserId", account,
                        "expiresAt", until.toString(), "reason", "Weekend cover"))), admin);
        doReturn(until.minusMillis(1)).when(grantTime).now();
        assertContractAccess(sales.module(), sales.user(), sales.own(), sales.colleague());
        String org = "o_" + tenant;
        assertThat(approvers(id, org)).containsExactly(account);
        assertThat(approvers(groupId, org)).containsExactly(account);
        assertThat(approvers(id, "another")).isEmpty();
        var inherited = find(get(members), "groupId", groupId);
        assertThat(inherited.path("expired").asBoolean(true)).isFalse();
        assertThat(Instant.parse(inherited.path("expiresAt").asText())).isEqualTo(until);
        var source = find(get("/iam.permission_query/overview/" + account).path("sources"),
                "grantId", inherited.path("grantId").asText());
        assertThat(Instant.parse(source.path("expiresAt").asText())).isEqualTo(until);
        assertThat(source.has("reason")).isFalse();

        doReturn(until).when(grantTime).now();
        assertThat(post("/" + sales.module() + "/query", Map.of(), sales.user()).path("records").findValuesAsText("id"))
                .containsExactly(sales.own());
        assertThat(recordResult(sales.module(), "view", sales.colleague())).isEqualTo("OUTSIDE_SCOPE_OR_MISSING");
        assertThat(get("/iam.permission_query/overview/" + account).path("sources").findValuesAsText("grantId"))
                .doesNotContain(inherited.path("grantId").asText());
        assertThat(get(members + "/count").asInt()).isEqualTo(2);
        assertThat(find(get(members), "groupId", groupId).path("expired").asBoolean()).isTrue();
        assertThat(approvers(id, org)).containsExactly(account);
        assertThat(approvers(groupId, org)).isEmpty();
        var renewal = Map.of("roleId", id, "subjectId", sales.second(), "expectedUserId", account,
                "updateGrantId", inherited.path("grantId").asText(), "grantVersion", inherited.path("grantVersion").asInt(),
                "expiresAt", until.plusSeconds(60).toString());
        reject(reverse, Map.of("changes", List.of(renewal)), admin);
        var direct = new java.util.HashMap<String, Object>(renewal);
        direct.put("roleId", groupId);
        post(reverse, Map.of("changes", List.of(direct)), admin);
        assertContractAccess(sales.module(), sales.user(), sales.own(), sales.colleague());
        reject(reverse, Map.of("changes", List.of(direct)), admin);

        var permanent = get(members).valueStream().filter(row -> !row.hasNonNull("groupId")).findFirst().orElseThrow();
        post(reverse, Map.of("changes", List.of(removeAssignment(permanent))), admin);
        String query = "/" + sales.module() + "/query";
        assertThat(post(query, Map.of(), sales.user()).path("records").findValuesAsText("id"))
                .containsExactly(sales.colleague());
        assertThat(approvers(id, org)).containsExactly(account);
        assertThat(approvers(groupId, org)).containsExactly(account);
        doReturn(until.plusSeconds(60)).when(grantTime).now();
        assertThat(approvers(id, org)).isEmpty();
        assertThat(approvers(groupId, org)).isEmpty();
        assertThat(recordResult(sales.module(), "view", sales.colleague())).isEqualTo("ACTION_DENIED");
        var denied = restTemplate.exchange(query, HttpMethod.POST, new HttpEntity<>(Map.of(), sales.user()), JsonNode.class);
        assertThat(denied.getStatusCode()).as("%s", denied.getBody()).isEqualTo(HttpStatus.FORBIDDEN);
    }

    @Test
    void accountDeadlineCanBeRenewedOrExplicitlyClearedAndStaleEditsRollBack() {
        openTenant(this::insertActiveTenant);
        var role = create("Holiday cover", "account", "standard");
        String id = role.path("id").asText();
        int version = role.path("version").asInt();
        String members = "/iam.role/" + id + "/account-members";
        String reverse = "/iam.user/" + account + "/roles";
        String sources = "/iam.permission_query/overview/" + account;
        var until = Instant.now().plusSeconds(300).truncatedTo(ChronoUnit.MILLIS);
        for (var invalid : List.of(" ", "2026-01-01", "invalid", Instant.EPOCH.toString())) {
            reject(reverse, Map.of("changes", List.of(Map.of("roleId", id, "subjectId", account,
                    "expiresAt", invalid))), admin);
        }
        reject(reverse, Map.of("changes", List.of(Map.of("roleId", id, "subjectId", account,
                "expiresAt", until.toString(), "permanent", true))), admin);
        post(members, Map.of("version", version, "changes", List.of(Map.of(
                "roleId", id, "subjectId", account, "expiresAt", until.toString(), "reason", "  Temporary  "))), admin);
        doReturn(until.minusMillis(1)).when(grantTime).now();
        var first = get(members).get(0);
        assertThat(first.path("reason").asText()).isEqualTo("Temporary");
        assertThat(first.path("grantVersion").isIntegralNumber()).isTrue();
        String grant = first.path("grantId").asText();
        String deletion = "/iam.role/" + id + "/account-grants/" + grant + "/delete";
        assertThat(get(sources).path("sources").findValuesAsText("grantId")).contains(grant);
        assertThat(get(sources).toString()).doesNotContain("Temporary");
        doReturn(until).when(grantTime).now();
        assertThat(get(sources).path("sources").findValuesAsText("grantId")).doesNotContain(grant);
        assertThat(get(reverse).path("assignments").get(0).path("expired").asBoolean()).isTrue();
        try (var ignored = TenantContext.use(tenant)) {
            assertThat(roleService.userIds(id)).doesNotContain(account);
        }
        reject(reverse, Map.of("changes", List.of(add(id, account))), admin);
        reject(reverse, Map.of("changes", List.of(Map.of("roleId", id, "subjectId", account,
                "updateGrantId", grant, "grantVersion", first.path("grantVersion").asInt()))), admin);
        reject(reverse, Map.of("changes", List.of(Map.of("roleId", id, "subjectId", account,
                "updateGrantId", grant, "grantVersion", first.path("grantVersion").asInt(),
                "expiresAt", until.toString(), "reason", "Temporary"))), admin);
        var renewal = Map.of("roleId", id, "subjectId", account, "updateGrantId", grant,
                "grantVersion", first.path("grantVersion").asInt(), "expiresAt", until.plusSeconds(660).toString(),
                "reason", "Extended");
        post(reverse, Map.of("changes", List.of(renewal)), admin);
        assertThat(get(sources).path("sources").findValuesAsText("grantId")).contains(grant);
        var renewed = get(members).get(0);
        int next = renewed.path("grantVersion").asInt();
        assertThat(next).isGreaterThan(first.path("grantVersion").asInt());
        assertThat(renewed.path("reason").asText()).isEqualTo("Extended");
        String another = "other_" + account;
        insertUser(tenant, another, another);
        reject(members, Map.of("version", version, "changes", List.of(add(id, another), removeAssignment(first))), admin);
        reject(members, Map.of("version", version, "changes", List.of(renewal)), admin);
        reject(deletion + "?grantVersion=" + first.path("grantVersion").asInt(), Map.of(), admin);
        reject(deletion, Map.of(), admin);
        assertThat(get(members)).hasSize(1);
        post(members, Map.of("version", version, "changes", List.of(Map.of("roleId", id, "subjectId", account,
                "updateGrantId", grant, "grantVersion", next, "permanent", true))), admin);
        var permanent = get(reverse).path("assignments").get(0);
        assertThat(permanent.path("expiresAt").asText(null)).isNull();
        assertThat(permanent.path("reason").asText(null)).isNull();
        doReturn(until.plusSeconds(700)).when(grantTime).now();
        assertThat(get(sources).path("sources").findValuesAsText("grantId")).contains(grant);
        post(deletion + "?grantVersion=" + permanent.path("grantVersion").asInt(), Map.of(), admin);
        assertThat(get(members)).isEmpty();
    }

    private void insertPosition(String id, String employee, String org, String department, boolean primary) {
        jdbcTemplate.update("""
                insert into iam_employee_position (id, tenant_id, employee_id, organization_id, department_id,
                     position_id, primary_position, enabled, deleted) values (?, ?, ?, ?, ?, ?, ?, true, false)
                """, id, tenant, employee, org, department, id, primary);
    }

    private String contract(String module, String org, String department, String owner) {
        try (var actor = CurrentUserContext.use(CurrentUser.systemUser("sales", "Sales"));
             var ignored = TenantContext.use(tenant)) {
            var record = dynamicRecordService.newRecord(module, "contract").setValue("title", department);
            record.setAuthUserId(owner);
            record.setAuthOrganizationId(org);
            record.setAuthDepartmentId(department);
            return dynamicRecordService.mainEntity(module).create(record);
        }
    }

    private String contractRole(String module, String title, String readDefault, String viewScope) {
        var role = create(title, "employment", "standard");
        String id = role.path("id").asText();
        post("/iam.role/permissionMatrix/" + id + "/replace", Map.of(
                "version", role.path("version").asInt(),
                "defaults", Map.of("read", readDefault, "update", "owner", "delete", "owner"),
                "actions", List.of(
                        Map.of("moduleAlias", module, "actionCode", "view", "granted", true, "dataScopePolicy", viewScope),
                        Map.of("moduleAlias", module, "actionCode", "update", "granted", true))), admin);
        return id;
    }

    private Map<String, String> removeAssignment(JsonNode row) {
        return Map.of("roleId", row.path("roleId").asText(), "subjectId", row.path("subject").path("id").asText(),
                "removeGrantId", row.path("grantId").asText(), "grantVersion", row.path("grantVersion").asText());
    }

    private void assertContractAccess(String module, HttpHeaders user, String own, String colleague) {
        assertThat(post("/" + module + "/query", Map.of(), user).path("records").findValuesAsText("id"))
                .containsExactlyInAnyOrder(own, colleague);
        assertThat(recordResult(module, "view", colleague)).isEqualTo("MATCHED");
        assertThat(recordResult(module, "update", own)).isEqualTo("MATCHED");
        assertThat(recordResult(module, "update", colleague)).isEqualTo("OUTSIDE_SCOPE_OR_MISSING");
    }

    private String recordResult(String module, String action, String record) {
        return post("/iam.role/permissions/explain", Map.of("userId", account,
                "moduleAlias", module, "actionCode", action, "recordId", record), admin).path("recordResult").asText();
    }

    private JsonNode create(String title, String type, String kind) {
        return post("/iam.role/insert", Map.of("title", title, "roleKind", kind, "assignmentType", type,
                "enabled", true), selection).path("data");
    }

    private Map<String, String> add(String roleId, String subjectId) {
        return Map.of("roleId", roleId, "subjectId", subjectId);
    }

    private JsonNode find(JsonNode records, String field, String value) {
        for (var record : records) if (value.equals(record.path(field).asText())) return record;
        throw new AssertionError(field + "=" + value + " unavailable in " + records);
    }

    private JsonNode get(String path) {
        return get(path, admin);
    }

    private JsonNode get(String path, HttpHeaders headers) {
        var response = restTemplate.exchange(path, HttpMethod.GET, new HttpEntity<>(headers), JsonNode.class);
        assertThat(response.getStatusCode().is2xxSuccessful()).as("%s %s", path, response.getBody()).isTrue();
        return response.getBody();
    }

    private JsonNode post(String path, Object body, HttpHeaders headers) {
        var response = restTemplate.exchange(path, HttpMethod.POST, new HttpEntity<>(body, headers), JsonNode.class);
        assertThat(response.getStatusCode().is2xxSuccessful()).as("%s %s", path, response.getBody()).isTrue();
        return response.getBody();
    }

    private void reject(String path, Object body, HttpHeaders headers) {
        var response = restTemplate.exchange(path, HttpMethod.POST, new HttpEntity<>(body, headers), JsonNode.class);
        assertThat(response.getStatusCode().is4xxClientError()).as("%s %s", path, response.getBody()).isTrue();
    }
}
