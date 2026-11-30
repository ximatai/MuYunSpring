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
@Table(name = "platform_retained_reminder_ack", comment = "Retained reminder acknowledgement")
@CompositeIndex(columns = {"tenant_id", "recipient_id", "requirement_revision"}, unique = true)
public class RetainedReminderAcknowledgement extends StandardEntity {
    @Column(name = "recipient_id", type = ColumnType.VARCHAR, length = 32, comment = "recipientId", nullable = false)
    private String recipientId;

    @Column(name = "requirement_revision", type = ColumnType.INT, comment = "requirementRevision", nullable = false)
    private Integer requirementRevision;

    @Column(name = "read_revision", type = ColumnType.INT, comment = "readRevision", nullable = false)
    private Integer readRevision;

    @Column(name = "title", type = ColumnType.VARCHAR, length = 256, comment = "title", nullable = false)
    private String title;

    @Column(name = "content", type = ColumnType.TEXT, comment = "content", nullable = false)
    private String content;
}
