package net.ximatai.muyun.spring.iam.role;

import net.ximatai.muyun.spring.common.identity.CurrentUser;
import net.ximatai.muyun.spring.common.platform.ActionExecutionPolicy;
import net.ximatai.muyun.spring.common.platform.PlatformAction;
import net.ximatai.muyun.spring.common.util.PlatformNameRules;
import net.ximatai.muyun.spring.iam.tenant.TenantApplicationService;
import net.ximatai.muyun.spring.iam.tenant.TenantService;
import net.ximatai.muyun.spring.iam.employee.EmployeeService;
import net.ximatai.muyun.spring.iam.user.UserAccountService;
import org.springframework.stereotype.Service;

import java.util.Objects;
import java.util.Set;

/**
 * Narrow policy for the platform-managed tenant-admin implicit grant.
 *
 * <p>It deliberately does not become a second role model or a generic module-scope framework.
 * The existing action catalog remains the source of grantable actions; the policy only centralizes
 * the additional eligibility boundary required by this privileged identity.</p>
 */
@Service
public class TenantAdminImplicitGrantPolicy {
    private static final Set<String> SYSTEM_TENANT_MODULES = Set.of(TenantService.MODULE_ALIAS);

    private final RoleService roleService;
    private final TenantApplicationService tenantApplicationService;
    private final RoleGrantableActionResolver grantableActionResolver;

    public TenantAdminImplicitGrantPolicy(RoleService roleService,
                                          TenantApplicationService tenantApplicationService,
                                          RoleGrantableActionResolver grantableActionResolver) {
        this.roleService = Objects.requireNonNull(roleService, "roleService must not be null");
        this.tenantApplicationService = Objects.requireNonNull(tenantApplicationService,
                "tenantApplicationService must not be null");
        this.grantableActionResolver = Objects.requireNonNull(grantableActionResolver,
                "grantableActionResolver must not be null");
    }

    /** Inspection and reverse assignment expose a complete identity. An ordinary role cannot delegate them. */
    static boolean administratorOnly(String module, String action, String permission) {
        return reserved(module, action) || reserved(module, permission);
    }

    private static boolean reserved(String module, String permission) {
        return RolePermissionExplanationService.MODULE_ALIAS.equals(module)
                || (RoleService.MODULE_ALIAS.equals(module) && "explainPermissions".equals(permission))
                || ("manageRoles".equals(permission)
                    && (UserAccountService.MODULE_ALIAS.equals(module) || EmployeeService.MODULE_ALIAS.equals(module)));
    }

    public boolean grants(CurrentUser user, String moduleAlias, String actionCode, String permissionActionCode) {
        if (user == null || user.system() || user.tenantId() == null || user.tenantId().isBlank()
                || moduleAlias == null || moduleAlias.isBlank() || actionCode == null || actionCode.isBlank()) {
            return false;
        }
        if (!roleService.hasTenantAdministratorAccess(user.userId(), user.tenantId())) {
            return false;
        }
        String applicationAlias;
        try {
            applicationAlias = PlatformNameRules.applicationAliasOfModuleAlias(moduleAlias);
        } catch (IllegalArgumentException exception) {
            return false;
        }
        boolean currentTenantReference = TenantService.MODULE_ALIAS.equals(moduleAlias)
                && PlatformAction.REFERENCE.code().equals(actionCode);
        if (!tenantApplicationService.isModuleAvailable(user.tenantId(), moduleAlias)
                || (SYSTEM_TENANT_MODULES.contains(moduleAlias) && !currentTenantReference)) {
            return false;
        }
        return grantableActionResolver.availableActions(moduleAlias).stream()
                .anyMatch(action -> actionCode.equals(action.actionCode())
                        || (permissionActionCode != null && permissionActionCode.equals(action.permissionActionCode())));
    }

    /**
     * Resolves the grantable action from the execution policy. Reference remains
     * an explicit platform action; all other actions retain the established
     * inherited-view permission compatibility.
     */
    public boolean grants(CurrentUser user, String moduleAlias, ActionExecutionPolicy policy) {
        if (policy == null) return false;
        if (!PlatformAction.REFERENCE.code().equals(policy.actionCode())) {
            return grants(user, moduleAlias, policy.permissionActionCode());
        }
        return grants(user, moduleAlias, policy.actionCode(), policy.permissionActionCode());
    }

    /** Compatibility entry point for callers that do not need inherited-action distinction. */
    public boolean grants(CurrentUser user, String moduleAlias, String actionCode) {
        return grants(user, moduleAlias, actionCode, actionCode);
    }
}
