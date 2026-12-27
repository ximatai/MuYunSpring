package net.ximatai.muyun.spring.iam.role;

import net.ximatai.muyun.spring.common.platform.ActionDefaultGrantPolicy;

import java.util.List;

/** Only authorization facts are returned. No caller-supplied criteria, record contents or generated SQL. */
public record RolePermissionExplanation(
        String userId, String moduleAlias, String actionCode, String permissionActionCode,
        boolean actionAllowed, String decision, List<EffectiveRoleGrant> roles, List<String> actionRoleIds,
        List<Scope> scopes, RecordResult recordResult, List<BlockedSource> blockedSources
) {
    public RolePermissionExplanation {
        roles = List.copyOf(roles);
        actionRoleIds = List.copyOf(actionRoleIds);
        scopes = List.copyOf(scopes);
        blockedSources = List.copyOf(blockedSources);
    }

    public record BlockedSource(String grantId, String roleId, String source, String restrictedAt, String issuer) {}

    public enum RecordResult {
        NOT_REQUESTED, ACTION_DENIED, MATCHED, OUTSIDE_SCOPE_OR_MISSING, UNSUPPORTED
    }

    public record Scope(String actionCode, String roleId, String groupRoleId, String sourceId, String grantId,
                        ActionDefaultGrantPolicy defaultGrant, DataScopePolicy configured,
                        DataScopePolicy effective, boolean contributes, RoleDataScopeCriteriaService.ScopeIssue issue,
                        Boolean matched) {}
}
