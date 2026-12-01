package net.ximatai.muyun.spring.iam.federation;

import lombok.Getter;
import lombok.Setter;
import net.ximatai.muyun.database.core.annotation.Column;
import net.ximatai.muyun.database.core.annotation.Table;
import net.ximatai.muyun.database.core.builder.ColumnType;
import net.ximatai.muyun.spring.common.model.standard.StandardEntity;
import java.time.Instant;
import net.ximatai.muyun.spring.common.model.constraint.TenantUniqueConstraint;

@Getter
@Setter
@Table(name = "iam_external_identity_reclaim_item", comment = "External identity reclaim row audit")
@TenantUniqueConstraint(fields = {"batchId", "bindingId"})
public class ExternalIdentityReclaimItem extends StandardEntity {
    @Column(name = "batch_id", type = ColumnType.VARCHAR, length = 32, nullable = false, comment = "batchId")
    private String batchId;

    @Column(name = "binding_id", type = ColumnType.VARCHAR, length = 32, nullable = false, comment = "bindingId")
    private String bindingId;

    @Column(name = "binding_version", type = ColumnType.INT, nullable = false, comment = "bindingVersion")
    private Integer bindingVersion;

    @Column(name = "binding_created_at", type = ColumnType.TIMESTAMP, nullable = false, comment = "Reviewed binding creation time")
    private Instant bindingCreatedAt;

    @Column(name = "user_id", type = ColumnType.VARCHAR, length = 64, nullable = false, comment = "userId")
    private String userId;

    @Column(name = "review_decision", type = ColumnType.VARCHAR, length = 32, nullable = false, comment = "reviewDecision")
    private String reviewDecision;

    @Column(name = "review_reason", type = ColumnType.VARCHAR, length = 64, nullable = false, comment = "reviewReason")
    private String reviewReason;

    @Column(name = "abandonment_approved", type = ColumnType.BOOLEAN, nullable = false, comment = "abandonmentApproved")
    private Boolean abandonmentApproved;

    @Column(name = "outcome", type = ColumnType.VARCHAR, length = 32, comment = "outcome")
    private String outcome;

    @Column(name = "outcome_reason", type = ColumnType.VARCHAR, length = 64, comment = "outcomeReason")
    private String outcomeReason;

    @Column(name = "processed_at", type = ColumnType.TIMESTAMP, comment = "processedAt")
    private Instant processedAt;
}
