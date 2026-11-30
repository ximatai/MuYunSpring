package net.ximatai.muyun.spring.platform.notification.mail;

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
@Table(name = "platform_internal_mail", comment = "Internal mail thread")
@CompositeIndex(columns = {"tenant_id", "activity_at"})
public class InternalMail extends StandardEntity {
    @Column(name = "subject", type = ColumnType.VARCHAR, length = 200, nullable = false)
    private String subject;

    @Column(name = "body", type = ColumnType.TEXT, nullable = false)
    private String body;

    @Column(name = "body_format", type = ColumnType.VARCHAR, length = 32)
    private String bodyFormat;

    @Column(name = "receipt_mode", type = ColumnType.VARCHAR, length = 16, nullable = false)
    private String receiptMode;

    @Column(name = "replies_allowed", type = ColumnType.BOOLEAN, nullable = false)
    private boolean repliesAllowed;

    @Column(name = "activity_at", type = ColumnType.TIMESTAMP, nullable = false)
    private Instant activityAt;

    @Column(name = "last_reply_number", type = ColumnType.INT, nullable = false)
    private int lastReplyNumber;

    @Column(name = "recalled_at", type = ColumnType.TIMESTAMP)
    private Instant recalledAt;

    @Column(name = "sent_removed_at", type = ColumnType.TIMESTAMP)
    private Instant sentRemovedAt;
}
