package net.ximatai.muyun.spring.boot;

import net.ximatai.muyun.spring.common.platform.PlatformAction;
import net.ximatai.muyun.spring.common.tenant.TenantContext;
import net.ximatai.muyun.spring.iam.role.DefaultOrganizationRoleProvisioner;
import net.ximatai.muyun.spring.iam.role.RoleKind;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.RowCallbackHandler;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;

import static org.assertj.core.api.Assertions.assertThat;

class OrganizationPermissionInventoryIT extends ApplicationHttpFixture {
    @Test
    void inventoryRetainsBothPathsToTheSameRoleAndUsesItsReadDefault() throws Exception {
        String tenant = insertActiveTenant("inventory");
        insertUser(tenant, "inventoryUser", "inventoryUser");
        grantTenantScopedEmploymentAction(tenant, "inventoryUser", "inventory", PlatformAction.VIEW);
        String role = "rv_act_role_inventory";
        String group = "inventoryGroup";
        try (var ignored = TenantContext.use(tenant)) {
            var definition = employmentRole(group, tenant, "Group", RoleKind.GROUP);
            definition.setMemberRoleIds(role);
            roleService.insert(definition);
            roleService.grantEmploymentRole(group, "rv_employment_inventory");
        }
        var admin = applicationContext.getBean(DefaultOrganizationRoleProvisioner.class)
                .grantOrganizationAdminRoleToUser(tenant, "rv_org_inventory", "inventoryUser");
        installDynamicReferenceTarget("inventory", "inventory.contract", "target");

        var assigned = new ArrayList<String>();
        var results = new ArrayList<String>();
        readInventory(rows -> {
            switch (rows.getString("finding")) {
                case "dynamic_model" -> {
                    if ("inventory.contract".equals(rows.getString("module_alias"))) {
                        assertThat(rows.getBoolean("organization_column_visible")).isTrue();
                        results.add("model");
                    }
                }
                case "action" -> {
                    if ("inventory.contract".equals(rows.getString("module_alias"))
                            && "view".equals(rows.getString("action_code"))) {
                        assertThat(rows.getBoolean("data_auth")).isTrue();
                        results.add("action");
                    }
                }
                case "assignment" -> {
                    if (admin.getId().equals(rows.getString("role_id"))) {
                        assertThat(rows.getString("management_scope_type")).isEqualTo("organization");
                        assertThat(rows.getString("management_scope_id")).isEqualTo("rv_org_inventory");
                        results.add("admin");
                    }
                    if (role.equals(rows.getString("role_id")) && "view".equals(rows.getString("permission_code"))) {
                        assertThat(rows.getString("organization_id")).isEqualTo("rv_org_inventory");
                        assertThat(rows.getString("configured_scope")).isEqualTo("all");
                        assigned.add(rows.getString("assigned_role_id"));
                    }
                }
                default -> throw new AssertionError(rows.getString("finding"));
            }
        });
        assertThat(results).contains("model", "action", "admin");
        assertThat(assigned).containsExactlyInAnyOrder(role, group);
    }

    private void readInventory(RowCallbackHandler handler) throws Exception {
        String sql = Files.readString(Path.of("../scripts/migrations/organization-permission-inventory-postgresql.sql"));
        try (var connection = jdbcTemplate.getDataSource().getConnection();
             var statement = connection.createStatement()) {
            boolean result = statement.execute(sql);
            while (result || statement.getUpdateCount() != -1) {
                if (result) {
                    try (var rows = statement.getResultSet()) {
                        while (rows.next()) handler.processRow(rows);
                    }
                }
                result = statement.getMoreResults();
            }
        }
    }
}
