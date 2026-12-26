package net.ximatai.muyun.spring.boot;

import com.fasterxml.jackson.databind.JsonNode;
import net.ximatai.muyun.spring.common.identity.CurrentUser;
import net.ximatai.muyun.spring.common.identity.CurrentUserContext;
import net.ximatai.muyun.spring.common.tenant.TenantContext;
import net.ximatai.muyun.spring.iam.role.DefaultTenantRoleProvisioner;
import net.ximatai.muyun.spring.web.CurrentUserWebFilter;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.UnaryOperator;

import static org.assertj.core.api.Assertions.assertThat;

class RoleManagementWebIT extends ApplicationHttpFixture {
    @Autowired
    private DefaultTenantRoleProvisioner provisioner;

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
    void systemOperatorOpensPublishedMenusAndManagesSelectedTenantWithoutChangingLoginContext() {
        openTenant(this::insertActiveTenant);
        admin.remove(CurrentUserWebFilter.TENANT_HEADER);
        selection.remove(CurrentUserWebFilter.TENANT_HEADER);
        var menus = get("/platform.menu/mine");
        assertThat(menus.toString()).contains("iam.role", "/iam/role", "iam.permission_query", "/iam/permissions");
        var role = create("Project", "employment", "standard");
        String id = role.path("id").asText();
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
        reject("/iam.role/" + id + "/employment-grants/" + directory.path("grantId").asText() + "/delete",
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
    void mergingEquivalentRolesPreservesBothDepartmentsAndOwnerOnlyUpdates() {
        openTenant(this::insertActiveTenant);
        String app = "sales" + Long.toUnsignedString(System.nanoTime(), 36);
        String module = app + ".contract";
        installDynamicReferenceTarget(app, module, "contract");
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
                "removeGrantId", row.path("grantId").asText());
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
