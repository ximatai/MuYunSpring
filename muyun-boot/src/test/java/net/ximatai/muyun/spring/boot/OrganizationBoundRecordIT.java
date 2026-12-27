package net.ximatai.muyun.spring.boot;

import net.ximatai.muyun.spring.common.exception.PlatformAccessDeniedException;
import net.ximatai.muyun.spring.common.identity.CurrentUser;
import net.ximatai.muyun.spring.common.identity.CurrentUserContext;
import net.ximatai.muyun.spring.common.platform.EntityCapability;
import net.ximatai.muyun.spring.common.platform.PlatformAction;
import net.ximatai.muyun.spring.common.tenant.TenantContext;
import net.ximatai.muyun.spring.iam.role.DataScopePolicy;
import net.ximatai.muyun.spring.iam.organization.OrganizationModulePolicy;
import net.ximatai.muyun.spring.iam.role.TenantScopePolicy;
import net.ximatai.muyun.spring.iam.role.RoleKind;
import org.junit.jupiter.api.Test;
import com.fasterxml.jackson.databind.JsonNode;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;

import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class OrganizationBoundRecordIT extends ApplicationHttpFixture {
    @Test
    void allStaysWithinItsOwnEmploymentAndCreateCannotBorrowTheOtherOrganization() {
        String module = "orgbound.contract";
        installDynamicReferenceTarget("orgbound", module, "target", Map.of(EntityCapability.ORGANIZATION_BOUND, true));
        String tenant = insertActiveTenant("bound");
        openTenantApplication(tenant, "orgbound");
        insertUser(tenant, "operator", "operator");
        grantTenantScopedEmploymentAction(tenant, "operator", "east", module, PlatformAction.VIEW);
        insertOrganization(tenant, "rv_org_west", "west", "West");
        insertDepartment(tenant, "westDept", "rv_org_west", "westDept", "West");
        jdbcTemplate.update("""
                insert into iam_employee_position (id, tenant_id, employee_id, organization_id, department_id,
                    position_id, primary_position, enabled, deleted)
                values ('west', ?, 'rv_employee_east', 'rv_org_west', 'westDept', 'westJob', false, true, false)
                """, tenant);
        try (var ignored = TenantContext.use(tenant)) {
            roleService.insert(employmentRole("rv_act_role_west", tenant, "West", RoleKind.STANDARD));
            roleService.grantAction("rv_act_role_west", module, "create");
            roleService.grantEmploymentRole("rv_act_role_west", "west");
        }
        try (var ignored = TenantContext.use(tenant);
             var user = CurrentUserContext.use(CurrentUser.tenantUser("operator", "Operator", tenant, "rv_org_east"))) {
            var west = dynamicRecordService.newRecord(module, "target").setValue("title", "West");
            String westId = dynamicRecordService.create(module, "target", west);
            assertThat(west.getAuthOrganizationId()).isEqualTo("rv_org_west");
            assertThat(dynamicRecordService.select(module, "target", westId)).isNull();
            var other = dynamicRecordService.newRecord(module, "target").setValue("title", "Other owner");
            other.setAuthUserId("other-user");
            String otherId = dynamicRecordService.create(module, "target", other);
            var forged = dynamicRecordService.newRecord(module, "target").setValue("title", "Other");
            forged.setAuthOrganizationId("rv_org_east");
            assertThatThrownBy(() -> dynamicRecordService.create(module, "target", forged))
                    .isInstanceOf(PlatformAccessDeniedException.class);
            try (var admin = CurrentUserContext.use(CurrentUser.systemUser("admin", "Admin"))) {
                roleService.grantAction("rv_act_role_east", module, "create");
                roleService.grantAction("rv_act_role_west", module, "view", DataScopePolicy.OWNER,
                        TenantScopePolicy.CURRENT_TENANT);
                roleService.grantAction("rv_act_role_east", module, "update", DataScopePolicy.ALL,
                        TenantScopePolicy.CURRENT_TENANT);
            }
            assertThat(dynamicRecordService.select(module, "target", westId)).isNotNull();
            // East's ALL grant cannot widen West's OWNER grant.
            assertThat(dynamicRecordService.select(module, "target", otherId)).isNull();
            var east = dynamicRecordService.newRecord(module, "target").setValue("title", "East");
            assertThatThrownBy(() -> dynamicRecordService.create(module, "target", east))
                    .isInstanceOf(PlatformAccessDeniedException.class);
            east.setAuthOrganizationId("rv_org_east");
            String eastId = dynamicRecordService.create(module, "target", east);
            var saved = dynamicRecordService.select(module, "target", eastId);
            assertThat(saved.getAuthOrganizationId()).isEqualTo("rv_org_east");
            saved.setAuthOrganizationId("rv_org_west");
            assertThatThrownBy(() -> dynamicRecordService.update(module, "target", saved))
                    .isInstanceOf(PlatformAccessDeniedException.class);
            assertThat(dynamicRecordService.select(module, "target", eastId).getAuthOrganizationId()).isEqualTo("rv_org_east");
        }
        jdbcTemplate.update("update iam_user set password_status = 'NORMAL' where id = ?", "operator");
        var headers = bearerHeaders(issueActiveSessionToken(tenant, "operator", "operator"));
        var choices = restTemplate.exchange("/platform.module/" + module + "/context/create-organizations",
                HttpMethod.GET, new HttpEntity<>(headers), JsonNode.class);
        assertThat(choices.getStatusCode()).withFailMessage("choices: %s", choices.getBody()).isEqualTo(HttpStatus.OK);
        assertThat(choices.getBody()).extracting(node -> node.path("id").asText())
                .containsExactlyInAnyOrder("rv_org_east", "rv_org_west");
        insertOrganization(tenant, "westChild", "westChild", "West branch");
        jdbcTemplate.update("update iam_organization set parent_id = 'rv_org_west' where id = 'westChild'");
        var policy = applicationContext.getBean(OrganizationModulePolicy.class);
        try (var ignored = TenantContext.use(tenant);
             var user = CurrentUserContext.use(CurrentUser.tenantUser("operator", "Operator", tenant, "rv_org_east"))) {
            var block = new OrganizationModulePolicy.Change(module, true, -1);
            assertThatThrownBy(() -> policy.change("rv_org_west", block)).isInstanceOf(PlatformAccessDeniedException.class);
            try (var admin = CurrentUserContext.use(CurrentUser.systemUser("admin", "Admin"))) {
                var result = policy.change("rv_org_west", block);
                assertThat(result.affectedOrganizations()).isEqualTo(2);
                var inherited = policy.overview("westChild").modules().stream()
                        .filter(entry -> module.equals(entry.moduleAlias())).findFirst().orElseThrow();
                assertThat(inherited.restrictedAt()).isEqualTo("rv_org_west");
                assertThat(inherited.editable()).isFalse();
                assertThatThrownBy(() -> policy.change("westChild", new OrganizationModulePolicy.Change(module, false, -1)))
                        .isInstanceOf(PlatformAccessDeniedException.class);
                assertThatThrownBy(() -> policy.change("rv_org_west", block))
                        .isInstanceOf(net.ximatai.muyun.spring.ability.OptimisticLockException.class);
            }
            assertThat(roleService.effectiveActionGrantsWithContext("operator", module, "view"))
                    .extracting(grant -> grant.roleGrant().organizationId()).containsExactly("rv_org_east");
            assertThat(policy.blockedOrganizations(module)).contains("rv_org_west", "westChild");
            assertThat(policy.restrictionsBySource(module).get("westChild")).isEqualTo(
                    new OrganizationModulePolicy.Restriction("West branch", "West", null));
            headers.set("X-MuYun-Create-Organization", "rv_org_west");
            var revoked = restTemplate.exchange("/" + module + "/insert", HttpMethod.POST,
                    new HttpEntity<>(Map.of("title", "Revoked"), headers), JsonNode.class);
            assertThat(revoked.getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
            try (var admin = CurrentUserContext.use(CurrentUser.systemUser("admin", "Admin"))) {
                policy.change("rv_org_west", new OrganizationModulePolicy.Change(module, false, 0));
            }
            assertThat(roleService.effectiveActionGrantsWithContext("operator", module, "view")).hasSize(2);
        }
        headers.set("X-MuYun-Create-Organization", "outside");
        var body = Map.of("title", "From web");
        var denied = restTemplate.exchange("/" + module + "/insert", HttpMethod.POST, new HttpEntity<>(body, headers), JsonNode.class);
        assertThat(denied.getStatusCode()).withFailMessage("denied: %s", denied.getBody()).isEqualTo(HttpStatus.FORBIDDEN);
        headers.set("X-MuYun-Create-Organization", "rv_org_west");
        var created = restTemplate.exchange("/" + module + "/insert", HttpMethod.POST, new HttpEntity<>(body, headers), JsonNode.class);
        assertThat(created.getStatusCode()).withFailMessage("created: %s", created.getBody()).isEqualTo(HttpStatus.CREATED);
        assertThat(jdbcTemplate.queryForObject("select auth_organization_id from orgbound_target where title = ?",
                String.class, "From web")).isEqualTo("rv_org_west");
    }
}
