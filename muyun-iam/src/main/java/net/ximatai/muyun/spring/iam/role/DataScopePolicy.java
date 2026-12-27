package net.ximatai.muyun.spring.iam.role;

import net.ximatai.muyun.spring.common.model.contract.CodeTitleEnum;

public enum DataScopePolicy implements CodeTitleEnum {
    NONE("none", "无数据权限"),
    ROLE_DEFAULT("roleDefault", "使用角色默认范围"),
    ALL("all", "全部数据（当前租户）"),
    OWNER("owner", "本人归属"),
    ASSIGNEE("assignee", "负责人"),
    MEMBER("member", "相关人"),
    ORGANIZATION("organization", "本机构"),
    ORGANIZATION_AND_CHILDREN("organizationAndChildren", "本机构及下级"),
    DEPARTMENT("department", "本部门"),
    DEPARTMENT_AND_CHILDREN("departmentAndChildren", "本部门及下级"),
    CUSTOM("custom", "自定义条件"),
    REFERENCE_DEPENDENCY("referenceDependency", "引用依赖");

    public boolean supportedBy(RoleAssignmentType type) {
        return switch (this) {
            case ORGANIZATION, ORGANIZATION_AND_CHILDREN, DEPARTMENT, DEPARTMENT_AND_CHILDREN,
                    REFERENCE_DEPENDENCY -> type == RoleAssignmentType.EMPLOYMENT;
            case OWNER, ASSIGNEE, MEMBER, ALL, ROLE_DEFAULT -> true;
            case NONE, CUSTOM -> false;
        };
    }

    private final String code;
    private final String title;

    DataScopePolicy(String code, String title) {
        this.code = code;
        this.title = title;
    }

    @Override
    public String getCode() {
        return code;
    }

    @Override
    public String getTitle() {
        return title;
    }
}
