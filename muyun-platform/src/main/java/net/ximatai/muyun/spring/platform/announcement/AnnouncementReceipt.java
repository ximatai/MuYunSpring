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
@Table(name = AnnouncementReceipt.TABLE_NAME, comment = "Version-specific announcement readership and signatures")
@CompositeIndex(columns = {"tenant_id", "announcement_version_id", "user_id"}, unique = true)
@CompositeIndex(columns = {"tenant_id", "user_id", "signature_required", "signed_at"})
public class AnnouncementReceipt extends StandardEntity {
    static final String TABLE_NAME = "platform_announcement_receipt";

    @Column(name = "announcement_version_id", type = ColumnType.VARCHAR, length = 32, nullable = false)
    private String announcementVersionId;
    @Column(name = "user_id", type = ColumnType.VARCHAR, length = 64, nullable = false)
    private String userId;
    @Column(name = "signature_required", type = ColumnType.BOOLEAN, nullable = false)
    private Boolean signatureRequired;
    @Column(name = "read_at", type = ColumnType.TIMESTAMP)
    private Instant readAt;
    @Column(name = "signed_at", type = ColumnType.TIMESTAMP)
    private Instant signedAt;
}
