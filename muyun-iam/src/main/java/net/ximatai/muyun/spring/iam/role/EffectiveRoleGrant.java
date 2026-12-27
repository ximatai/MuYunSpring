package net.ximatai.muyun.spring.iam.role;

import java.time.Instant;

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
        String roleTenantId,
        String grantId,
        String source,
        Instant expiresAt,
        Integer roleVersion
) {
    EffectiveRoleGrant from(RoleGrant grant) {
        return new EffectiveRoleGrant(roleId, sourceType, sourceId, organizationId, departmentId,
                employeePositionId, managementScopeType, managementScopeId, groupRoleId, defaults, roleTenantId,
                grant.getId(), grant instanceof EmploymentRoleGrant job ? job.getSource() : "manual", grant.getExpiresAt(), roleVersion);
    }

    public static EffectiveRoleGrant account(Role role,
                                             String userId,
                                             ManagementScopeType managementScopeType,
                                             String managementScopeId) {
        return new EffectiveRoleGrant(role.getId(), RoleAssignmentType.ACCOUNT, userId, null, null, null,
                managementScopeType, managementScopeId, null, RoleScopeDefaults.of(role), role.getTenantId(), null, null, null, role.getVersion());
    }

    public static EffectiveRoleGrant employment(Role role,
                                                String groupRoleId,
                                                String employeePositionId,
                                                String organizationId,
                                                String departmentId) {
        return new EffectiveRoleGrant(role.getId(), RoleAssignmentType.EMPLOYMENT, employeePositionId,
                organizationId, departmentId, employeePositionId, null, null, groupRoleId, RoleScopeDefaults.of(role), role.getTenantId(), null, null, null, role.getVersion());
    }
}
