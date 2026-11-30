package net.ximatai.muyun.spring.platform.notification.mail;

import lombok.Getter;
import lombok.Setter;
import net.ximatai.muyun.database.core.annotation.Column;
import net.ximatai.muyun.database.core.annotation.CompositeIndex;
import net.ximatai.muyun.database.core.annotation.Table;
import net.ximatai.muyun.database.core.builder.ColumnType;
import net.ximatai.muyun.spring.common.model.standard.StandardEntity;

@Getter
@Setter
@Table(name = "platform_internal_mail_reply", comment = "Internal mail thread reply")
@CompositeIndex(columns = {"tenant_id", "mail_id", "reply_number"}, unique = true)
public class InternalMailReply extends StandardEntity {
    @Column(name = "mail_id", type = ColumnType.VARCHAR, length = 32, nullable = false)
    private String mailId;

    @Column(name = "reply_number", type = ColumnType.INT, nullable = false)
    private int replyNumber;

    @Column(name = "body", type = ColumnType.TEXT, nullable = false)
    private String body;

    @Column(name = "body_format", type = ColumnType.VARCHAR, length = 32)
    private String bodyFormat;
}
