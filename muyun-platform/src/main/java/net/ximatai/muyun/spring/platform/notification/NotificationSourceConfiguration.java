package net.ximatai.muyun.spring.platform.notification;

import lombok.Getter;
import lombok.Setter;
import net.ximatai.muyun.database.core.annotation.Column;
import net.ximatai.muyun.database.core.annotation.Table;
import net.ximatai.muyun.database.core.builder.ColumnType;
import net.ximatai.muyun.spring.common.model.standard.StandardEntity;

@Getter
@Setter
@Table(name = "platform_notification_source_configuration", comment = "Tenant workbench notification source configuration")
public class NotificationSourceConfiguration extends StandardEntity {
    @Column(name = "settings", type = ColumnType.TEXT, nullable = false)
    private String settings;
}
