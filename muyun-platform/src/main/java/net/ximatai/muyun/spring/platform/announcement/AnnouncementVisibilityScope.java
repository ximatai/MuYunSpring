package net.ximatai.muyun.spring.platform.announcement;

import lombok.Getter;
import lombok.Setter;
import net.ximatai.muyun.database.core.annotation.Column;
import net.ximatai.muyun.database.core.annotation.CompositeIndex;
import net.ximatai.muyun.database.core.annotation.Table;
import net.ximatai.muyun.database.core.builder.ColumnType;
import net.ximatai.muyun.spring.common.model.standard.StandardEntity;

@Getter
@Setter
@Table(name = AnnouncementVisibilityScope.TABLE_NAME, comment = "Version-specific announcement visibility selectors")
@CompositeIndex(columns = {"tenant_id", "scope_kind", "scope_id", "announcement_version_id"}, unique = true)
public class AnnouncementVisibilityScope extends StandardEntity {
    static final String TABLE_NAME = "platform_announcement_visibility_scope";

    @Column(name = "announcement_version_id", type = ColumnType.VARCHAR, length = 32, nullable = false)
    private String announcementVersionId;
    @Column(name = "scope_kind", type = ColumnType.VARCHAR, length = 32, nullable = false)
    private String scopeKind;
    @Column(name = "scope_id", type = ColumnType.VARCHAR, length = 64, nullable = false)
    private String scopeId;

    enum Kind { TENANT, ORGANIZATION, DEPARTMENT, POSITION, USER }
}
