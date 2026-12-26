package net.ximatai.muyun.spring.iam.role;

public record EffectiveRoleGrant(
        String roleId,
        RoleAssignmentType sourceType,
        String sourceId,
        String organizationId,
        String departmentId,
        String employeePositionId,
        ManagementScopeType managementScopeType,
        String managementScopeId,
        String groupRoleId,
        RoleScopeDefaults defaults,
        String roleTenantId
) {
    public static EffectiveRoleGrant account(Role role,
                                             String userId,
                                             ManagementScopeType managementScopeType,
                                             String managementScopeId) {
        return new EffectiveRoleGrant(role.getId(), RoleAssignmentType.ACCOUNT, userId, null, null, null,
                managementScopeType, managementScopeId, null, RoleScopeDefaults.of(role), role.getTenantId());
    }

    public static EffectiveRoleGrant employment(Role role,
                                                String groupRoleId,
                                                String employeePositionId,
                                                String organizationId,
                                                String departmentId) {
        return new EffectiveRoleGrant(role.getId(), RoleAssignmentType.EMPLOYMENT, employeePositionId,
                organizationId, departmentId, employeePositionId, null, null, groupRoleId, RoleScopeDefaults.of(role), role.getTenantId());
    }
}
