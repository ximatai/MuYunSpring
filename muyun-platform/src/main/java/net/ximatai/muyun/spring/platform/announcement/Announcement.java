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
@Table(name = "platform_announcement", comment = "Announcement and its editable draft")
@CompositeIndex(columns = {"tenant_id", "updated_at"})
public class Announcement extends StandardEntity {
    @Column(name = "title", type = ColumnType.VARCHAR, length = 180, nullable = false)
    private String title;
    @Column(name = "draft_text", type = ColumnType.TEXT, nullable = false)
    private String draftText;
    @Column(name = "current_version_id", type = ColumnType.VARCHAR, length = 32)
    private String currentVersionId;
    @Column(name = "current_version_number", type = ColumnType.INT, nullable = false)
    private Integer currentVersionNumber = 0;
    @Column(name = "draft_pending", type = ColumnType.BOOLEAN, nullable = false)
    private Boolean draftPending = true;
}
