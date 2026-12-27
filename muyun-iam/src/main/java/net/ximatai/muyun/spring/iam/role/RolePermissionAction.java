package net.ximatai.muyun.spring.iam.role;

import net.ximatai.muyun.spring.common.platform.PlatformAction;

public record RolePermissionAction(
        String moduleAlias,
        String actionCode,
        String permissionActionCode,
        String title,
        String titleKey,
        boolean actionAuth,
        boolean dataAuth,
        boolean granted,
        DataScopePolicy dataScopePolicy,
        TenantScopePolicy tenantScopePolicy,
        String scopeCondition,
        String referenceFieldId,
        String referenceActionCode,
        RoleScopeDefaults.Category defaultScopeCategory
) {
    public RolePermissionAction(String moduleAlias,
                                String actionCode,
                                String permissionActionCode,
                                String title,
                                boolean actionAuth,
                                boolean dataAuth,
                                boolean granted,
                                DataScopePolicy dataScopePolicy,
                                TenantScopePolicy tenantScopePolicy,
                                String scopeCondition,
                                String referenceFieldId,
                                String referenceActionCode) {
        this(moduleAlias, actionCode, permissionActionCode, title, null, actionAuth, dataAuth, granted,
                dataScopePolicy, tenantScopePolicy, scopeCondition, referenceFieldId, referenceActionCode,
                dataAuth ? RoleScopeDefaults.categoryFor(permissionActionCode) : null);
    }

    /** Shortcuts are limited to the standard entry points. Inheriting their permission never makes a custom action a shortcut. */
    public String getShortcut() {
        if (!actionCode.equals(permissionActionCode)) return null;
        return PlatformAction.fromCode(actionCode).map(action -> switch (action) {
            case MENU, VIEW -> "read";
            case CREATE, UPDATE -> "edit";
            default -> null;
        }).orElse(null);
    }

    public boolean isSensitive() {
        if (switch (permissionActionCode) {
            case "rolePermissions", "accountRoleGrants", "employmentRoleGrants", "manageRoles", "manageModuleAccess" -> true;
            default -> false;
        }) return true;
        return PlatformAction.fromCode(permissionActionCode).map(action -> switch (action) {
            case DELETE, BATCH_DELETE, EXPORT, IMPORT, MANAGE_PERMISSIONS, RECYCLE_BIN_PURGE, RECYCLE_BIN_RESTORE -> true;
            default -> false;
        }).orElse(false);
    }

    public static RolePermissionAction of(GrantableAction action, RoleAction grant) {
        boolean granted = grant != null && Boolean.TRUE.equals(grant.getEnabled());
        return new RolePermissionAction(
                action.moduleAlias(),
                action.actionCode(),
                action.permissionActionCode(),
                action.title(),
                action.titleKey(),
                action.actionAuth(),
                action.dataAuth(),
                granted,
                grant == null ? null : grant.getDataScopePolicy(),
                grant == null || grant.getTenantScopePolicy() == null
                        ? TenantScopePolicy.CURRENT_TENANT
                        : grant.getTenantScopePolicy(),
                grant == null ? null : grant.getScopeCondition(),
                grant == null ? null : grant.getReferenceFieldId(),
                grant == null ? null : grant.getReferenceActionCode(),
                action.dataAuth() ? RoleScopeDefaults.categoryFor(action.permissionActionCode()) : null
        );
    }
}
