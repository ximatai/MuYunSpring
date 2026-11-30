package net.ximatai.muyun.spring.platform.notification;

import net.ximatai.muyun.spring.common.util.PlatformNameRules;
import net.ximatai.muyun.spring.common.util.Preconditions;

/** A source record to open through ordinary module navigation and record authorization. */
public record RetainedReminderTarget(String moduleAlias, String recordId) {
    public RetainedReminderTarget {
        moduleAlias = PlatformNameRules.requireModuleAlias(moduleAlias);
        recordId = Preconditions.requireText(recordId, "target record ID");
        if (recordId.length() > 64) throw new IllegalArgumentException("target record ID is too long");
    }
}
