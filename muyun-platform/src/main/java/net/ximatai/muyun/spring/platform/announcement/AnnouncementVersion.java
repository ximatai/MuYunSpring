package net.ximatai.muyun.spring.platform.announcement;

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
@Table(name = "platform_announcement_version", comment = "Published announcement version")
@CompositeIndex(columns = {"tenant_id", "announcement_id", "version_number"}, unique = true)
@CompositeIndex(columns = {"tenant_id", "superseded_at", "withdrawn_at", "published_at"})
@CompositeIndex(columns = {"tenant_id", "superseded_at", "withdrawn_at", "expires_at"})
public class AnnouncementVersion extends StandardEntity {
    @Column(name = "announcement_id", type = ColumnType.VARCHAR, length = 32, nullable = false)
    private String announcementId;
    @Column(name = "version_number", type = ColumnType.INT, nullable = false)
    private Integer versionNumber;
    @Column(name = "title", type = ColumnType.VARCHAR, length = 180, nullable = false)
    private String title;
    @Column(name = "published_at", type = ColumnType.TIMESTAMP, nullable = false)
    private Instant publishedAt;
    @Column(name = "expires_at", type = ColumnType.TIMESTAMP)
    private Instant expiresAt;
    @Column(name = "superseded_at", type = ColumnType.TIMESTAMP)
    private Instant supersededAt;
    @Column(name = "withdrawn_at", type = ColumnType.TIMESTAMP)
    private Instant withdrawnAt;
    @Column(name = "withdrawn_by", type = ColumnType.VARCHAR, length = 64)
    private String withdrawnBy;
    @Column(name = "withdrawal_reason", type = ColumnType.TEXT)
    private String withdrawalReason;
}
