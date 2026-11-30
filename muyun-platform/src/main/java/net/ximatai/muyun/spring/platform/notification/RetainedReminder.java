package net.ximatai.muyun.spring.platform.notification;

import lombok.Getter;
import lombok.Setter;
import net.ximatai.muyun.database.core.annotation.Column;
import net.ximatai.muyun.database.core.annotation.CompositeIndex;
import net.ximatai.muyun.database.core.annotation.Table;
import net.ximatai.muyun.database.core.builder.ColumnType;
import net.ximatai.muyun.spring.common.model.standard.StandardEntity;

@Getter
@Setter
@Table(name = "platform_retained_reminder", comment = "Retained business reminder")
@CompositeIndex(columns = {"tenant_id", "source_type", "source_id"}, unique = true)
public class RetainedReminder extends StandardEntity {
    @Column(name = "source_type", type = ColumnType.VARCHAR, length = 96, comment = "sourceType", nullable = false)
    private String sourceType;

    @Column(name = "source_id", type = ColumnType.VARCHAR, length = 192, comment = "sourceId", nullable = false)
    private String sourceId;

    @Column(name = "revision", type = ColumnType.INT, comment = "revision", nullable = false)
    private Integer revision;

    @Column(name = "title", type = ColumnType.VARCHAR, length = 256, comment = "title", nullable = false)
    private String title;

    @Column(name = "content", type = ColumnType.TEXT, comment = "content", nullable = false)
    private String content;

    @Column(name = "target_module_alias", type = ColumnType.VARCHAR, length = 128, comment = "targetModuleAlias")
    private String targetModuleAlias;

    @Column(name = "target_record_id", type = ColumnType.VARCHAR, length = 64, comment = "targetRecordId")
    private String targetRecordId;

    @Column(name = "active", type = ColumnType.BOOLEAN, comment = "active", nullable = false)
    private Boolean active;

    @Column(name = "acknowledgement_revision", type = ColumnType.INT, comment = "acknowledgementRevision")
    private Integer acknowledgementRevision;
}
