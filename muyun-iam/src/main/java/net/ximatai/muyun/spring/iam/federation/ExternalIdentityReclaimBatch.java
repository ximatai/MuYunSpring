package net.ximatai.muyun.spring.iam.federation;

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
@Table(name = "iam_external_identity_reclaim_batch", comment = "External identity reclaim review")
@CompositeIndex(columns = {"tenant_id", "operator_id", "created_at"})
@CompositeIndex(columns = {"confirmed_at", "job_run_id", "expires_at", "id"})
public class ExternalIdentityReclaimBatch extends StandardEntity {
    @Column(name = "provider_id", type = ColumnType.VARCHAR, length = 64, nullable = false, comment = "providerId")
    private String providerId;

    @Column(name = "operator_id", type = ColumnType.VARCHAR, length = 64, nullable = false, comment = "operatorId")
    private String operatorId;

    @Column(name = "operator_tenant_id", type = ColumnType.VARCHAR, length = 64, comment = "operatorTenantId")
    private String operatorTenantId;

    @Column(name = "operator_created_at", type = ColumnType.TIMESTAMP, nullable = false, comment = "operatorCreatedAt")
    private Instant operatorCreatedAt;

    @Column(name = "reason", type = ColumnType.VARCHAR, length = 500, nullable = false, comment = "reason")
    private String reason;

    @Column(name = "expires_at", type = ColumnType.TIMESTAMP, nullable = false, comment = "expiresAt")
    private Instant expiresAt;

    @Column(name = "confirmed_at", type = ColumnType.TIMESTAMP, comment = "confirmedAt")
    private Instant confirmedAt;

    @Column(name = "job_run_id", type = ColumnType.VARCHAR, length = 32, comment = "jobRunId")
    private String jobRunId;
}
