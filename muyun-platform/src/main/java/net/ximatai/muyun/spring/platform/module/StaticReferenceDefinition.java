package net.ximatai.muyun.spring.platform.module;

import net.ximatai.muyun.spring.common.util.PlatformNameRules;

public record StaticReferenceDefinition(String code,
                                        String sourceField,
                                        String targetModuleAlias,
                                        boolean requireEnabled) {
    public StaticReferenceDefinition(String code, String sourceField, String targetModuleAlias) {
        this(code, sourceField, targetModuleAlias, false);
    }

    public StaticReferenceDefinition {
        code = PlatformNameRules.requireIdentifier(code, "referenceCode");
        sourceField = PlatformNameRules.requireFieldName(sourceField, "referenceSourceField");
        targetModuleAlias = PlatformNameRules.requireModuleAlias(targetModuleAlias);
    }
}
