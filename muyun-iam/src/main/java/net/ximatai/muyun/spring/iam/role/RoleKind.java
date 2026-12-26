package net.ximatai.muyun.spring.iam.role;

import net.ximatai.muyun.spring.common.model.contract.CodeTitleEnum;

public enum RoleKind implements CodeTitleEnum {
    STANDARD("standard", "标准角色"),
    GROUP("group", "角色组");

    private final String code;
    private final String title;

    RoleKind(String code, String title) {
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
