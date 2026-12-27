package net.ximatai.muyun.spring.iam.role;

import net.ximatai.muyun.spring.common.model.contract.CodeTitleEnum;

/** Only self-contained record scopes are valid on a role. */
public enum RoleDefaultScope implements CodeTitleEnum {
    OWNER(DataScopePolicy.OWNER),
    ASSIGNEE(DataScopePolicy.ASSIGNEE),
    MEMBER(DataScopePolicy.MEMBER),
    ALL(DataScopePolicy.ALL),
    ORGANIZATION(DataScopePolicy.ORGANIZATION),
    ORGANIZATION_AND_CHILDREN(DataScopePolicy.ORGANIZATION_AND_CHILDREN),
    DEPARTMENT(DataScopePolicy.DEPARTMENT),
    DEPARTMENT_AND_CHILDREN(DataScopePolicy.DEPARTMENT_AND_CHILDREN);

    private final DataScopePolicy policy;

    RoleDefaultScope(DataScopePolicy policy) {
        this.policy = policy;
    }

    public DataScopePolicy policy() {
        return policy;
    }

    static boolean accepts(DataScopePolicy policy) {
        for (RoleDefaultScope scope : values()) {
            if (scope.policy == policy) return true;
        }
        return false;
    }

    @Override
    public String getCode() {
        return policy.getCode();
    }

    @Override
    public String getTitle() {
        return policy.getTitle();
    }
}
