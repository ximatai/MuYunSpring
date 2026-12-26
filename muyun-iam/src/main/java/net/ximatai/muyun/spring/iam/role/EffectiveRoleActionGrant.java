package net.ximatai.muyun.spring.iam.role;

import java.util.Objects;

public record EffectiveRoleActionGrant(
        RoleAction actionGrant,
        EffectiveRoleGrant roleGrant
) {
    public DataScopePolicy effectiveScope(String permissionActionCode) {
        DataScopePolicy configured = actionGrant.getDataScopePolicy();
        if (configured != DataScopePolicy.ROLE_DEFAULT) {
            return configured == null ? DataScopePolicy.NONE : configured;
        }
        return roleGrant == null || roleGrant.defaults() == null
                ? DataScopePolicy.NONE : roleGrant.defaults().resolve(permissionActionCode);
    }

    public EffectiveRoleActionGrant {
        actionGrant = Objects.requireNonNull(actionGrant, "actionGrant must not be null");
    }
}
