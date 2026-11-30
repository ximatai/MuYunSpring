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
@Table(name = "platform_internal_mail_member", comment = "Internal mail participant and receipt facts")
@CompositeIndex(columns = {"tenant_id", "mail_id", "user_id"}, unique = true)
@CompositeIndex(columns = {"tenant_id", "user_id", "mail_id"})
public class InternalMailMember extends StandardEntity {
    @Column(name = "mail_id", type = ColumnType.VARCHAR, length = 32, nullable = false)
    private String mailId;

    @Column(name = "user_id", type = ColumnType.VARCHAR, length = 64, nullable = false)
    private String userId;

    @Column(name = "recipient", type = ColumnType.BOOLEAN, nullable = false)
    private boolean recipient;

    @Column(name = "read_at", type = ColumnType.TIMESTAMP)
    private Instant readAt;

    @Column(name = "acknowledged_at", type = ColumnType.TIMESTAMP)
    private Instant acknowledgedAt;

    @Column(name = "inbox_removed_at", type = ColumnType.TIMESTAMP)
    private Instant inboxRemovedAt;

    @Column(name = "seen_reply_number", type = ColumnType.INT, nullable = false)
    private int seenReplyNumber;
}
