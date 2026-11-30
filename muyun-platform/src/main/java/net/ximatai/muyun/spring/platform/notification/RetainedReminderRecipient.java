package net.ximatai.muyun.spring.platform.notification;

import lombok.Getter;
import lombok.Setter;
import net.ximatai.muyun.database.core.annotation.Column;
import net.ximatai.muyun.database.core.annotation.CompositeIndex;
import net.ximatai.muyun.database.core.annotation.Table;
import net.ximatai.muyun.database.core.builder.ColumnType;
import net.ximatai.muyun.spring.common.model.standard.StandardEntity;

import java.time.Instant;

@Getter
@Setter
@Table(name = "platform_retained_reminder_recipient", comment = "Retained reminder recipient")
@CompositeIndex(columns = {"tenant_id", "reminder_id", "user_id"}, unique = true)
@CompositeIndex(columns = {"tenant_id", "user_id", "reminder_id"})
public class RetainedReminderRecipient extends StandardEntity {
    @Column(name = "reminder_id", type = ColumnType.VARCHAR, length = 32, comment = "reminderId", nullable = false)
    private String reminderId;

    @Column(name = "user_id", type = ColumnType.VARCHAR, length = 32, comment = "userId", nullable = false)
    private String userId;

    @Column(name = "read_at", type = ColumnType.TIMESTAMP, comment = "readAt")
    private Instant readAt;

    @Column(name = "acknowledgement_revision", type = ColumnType.INT, comment = "acknowledgementRevision")
    private Integer acknowledgementRevision;

    @Column(name = "acknowledged_at", type = ColumnType.TIMESTAMP, comment = "acknowledgedAt")
    private Instant acknowledgedAt;
}
