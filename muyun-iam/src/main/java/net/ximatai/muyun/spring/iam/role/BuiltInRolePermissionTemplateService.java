package net.ximatai.muyun.spring.iam.role;

import net.ximatai.muyun.spring.iam.department.DepartmentService;
import net.ximatai.muyun.spring.iam.employee.EmployeeService;
import net.ximatai.muyun.spring.iam.organization.OrganizationService;
import net.ximatai.muyun.spring.iam.user.UserAccountService;
import org.springframework.stereotype.Service;

import java.util.List;
import java.util.Objects;
import java.util.Set;

@Service
public class BuiltInRolePermissionTemplateService {
    public static final String ORGANIZATION_ADMIN_TEMPLATE_ALIAS = "organization.admin";
    public static final List<String> ORGANIZATION_ADMIN_MODULE_ALIASES = List.of(
            OrganizationService.MODULE_ALIAS,
            DepartmentService.MODULE_ALIAS,
            EmployeeService.MODULE_ALIAS,
            UserAccountService.MODULE_ALIAS
    );
    private static final Set<String> ORGANIZATION_ADMIN_EXCLUDED_ACTIONS = Set.of(
            GrantableAction.permissionKey(EmployeeService.MODULE_ALIAS, "employeeAccounts")
    );

    private final RoleService roleService;
    private final RoleGrantableActionResolver grantableActionResolver;

    public BuiltInRolePermissionTemplateService(RoleService roleService,
                                                RoleGrantableActionResolver grantableActionResolver) {
        this.roleService = Objects.requireNonNull(roleService, "roleService must not be null");
        this.grantableActionResolver = Objects.requireNonNull(grantableActionResolver,
                "grantableActionResolver must not be null");
    }

    public int applyOrganizationAdminTemplate(String roleId) {
        return applyTemplate(roleId, ORGANIZATION_ADMIN_MODULE_ALIASES, DataScopePolicy.ALL,
                ORGANIZATION_ADMIN_EXCLUDED_ACTIONS);
    }

    private int applyTemplate(String roleId,
                              List<String> moduleAliases,
                              DataScopePolicy dataScopePolicy,
                              Set<String> excludedActions) {
        var commands = grantableActionResolver.resolve(moduleAliases).stream()
                .filter(action -> !excludedActions.contains(action.permissionKey()))
                .map(action -> new RoleService.ActionGrantCommand(action.moduleAlias(), action.actionCode(),
                        action.dataAuth() ? dataScopePolicy : DataScopePolicy.NONE,
                        TenantScopePolicy.CURRENT_TENANT, null, null, null))
                .toList();
        return roleService.grantActions(roleId, commands);
    }
}
