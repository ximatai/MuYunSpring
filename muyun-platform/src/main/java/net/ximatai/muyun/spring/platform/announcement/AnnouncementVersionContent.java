package net.ximatai.muyun.spring.platform.announcement;

import lombok.Getter;
import lombok.Setter;
import net.ximatai.muyun.database.core.annotation.Column;
import net.ximatai.muyun.database.core.annotation.Table;
import net.ximatai.muyun.database.core.builder.ColumnType;
import net.ximatai.muyun.spring.common.model.standard.StandardEntity;

@Getter
@Setter
@Table(name = "platform_announcement_version_content", comment = "Immutable authored announcement content keyed by version id")
public class AnnouncementVersionContent extends StandardEntity {
    @Column(name = "content_text", type = ColumnType.TEXT, nullable = false)
    private String contentText;
}
