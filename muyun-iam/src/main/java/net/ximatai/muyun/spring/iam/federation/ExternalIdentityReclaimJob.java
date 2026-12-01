package net.ximatai.muyun.spring.iam.federation;

import net.ximatai.muyun.spring.platform.job.JobContext;
import net.ximatai.muyun.spring.platform.job.JobDefinition;
import net.ximatai.muyun.spring.platform.job.JobHandler;
import net.ximatai.muyun.spring.platform.job.JobResult;
import net.ximatai.muyun.spring.platform.job.JobScope;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;

import java.time.Duration;

@Component
@ConditionalOnExternalIdentityFederation
public class ExternalIdentityReclaimJob implements JobHandler {
    public static final String TYPE = "iam.external-identity-reclaim";
    private final ObjectProvider<ExternalIdentityReclaimService> service;

    public ExternalIdentityReclaimJob(ObjectProvider<ExternalIdentityReclaimService> service) {
        this.service = service;
    }

    @Override
    public JobDefinition definition() {
        return new JobDefinition(TYPE, "iam.job.type.externalIdentityReclaim", JobScope.TENANT, null,
                DirectorySyncJob.CHANNEL, Duration.ofMinutes(5), Duration.ofHours(1), 1, Duration.ZERO,
                input -> (String) input.get("providerId"), true, 1, false, null);
    }

    @Override
    public JobResult execute(JobContext context) {
        return service.getObject().execute(context);
    }
}
