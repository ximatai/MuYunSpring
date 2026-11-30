package net.ximatai.muyun.spring.platform.notification;

import net.ximatai.muyun.database.core.orm.PageRequest;
import net.ximatai.muyun.database.core.orm.PageResult;

import java.util.List;
import java.util.Map;

/** Tenant-relative labels for composing an audience and displaying its recorded participants. */
public interface NotificationAudienceDirectory {
    PageResult<Candidate> search(String tenantId, Dimension dimension, String keyword, PageRequest page);
    List<Candidate> resolve(String tenantId, Dimension dimension, List<String> ids);
    Map<String, String> accountLabels(String tenantId, List<String> ids);

    enum Dimension { ORGANIZATIONS, DEPARTMENTS, POSITIONS, USERS }

    record Candidate(String id, String title, boolean disabled) {}
}
