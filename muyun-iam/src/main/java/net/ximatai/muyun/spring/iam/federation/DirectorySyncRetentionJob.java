package net.ximatai.muyun.spring.iam.federation;

import net.ximatai.muyun.database.core.IDatabaseOperations;
import net.ximatai.muyun.spring.platform.job.JobContext;
import net.ximatai.muyun.spring.platform.job.JobDefinition;
import net.ximatai.muyun.spring.platform.job.JobHandler;
import net.ximatai.muyun.spring.platform.job.JobResult;
import net.ximatai.muyun.spring.platform.job.JobSchedule;
import net.ximatai.muyun.spring.platform.job.JobScope;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.time.Duration;
import java.util.Map;
import java.util.Objects;

/** Bounded federation retention for directory facts and unconfirmed reclaim previews. */
@Component
@ConditionalOnExternalIdentityFederation
public class DirectorySyncRetentionJob implements JobHandler {
    public static final String TYPE = "iam.directory-sync-retention";
    private static final int BATCH_SIZE = 200;
    private static final int MAX_BATCHES = 10;
    private final IDatabaseOperations<?> database;
    private final DirectorySyncStore store;
    private final Clock clock;

    private static final String EXPIRED_RECLAIM_PREVIEWS = """
            from iam_external_identity_reclaim_batch
            where confirmed_at is null and job_run_id is null and expires_at <= ?
            """;

    // Scopes survive policy deletion and identify the provider of historical rounds.
    // Queued manual retries still reference the old topic run until execution starts.
    private static final String ELIGIBLE = """
            from iam_directory_sync_run r
            join iam_directory_sync_scope s on s.id = r.scope_id and s.tenant_id = r.tenant_id
            where r.status in ('SUCCEEDED','PARTIAL','FAILED','CANCELLED')
              and r.updated_at < clock_timestamp() - interval '30 days'
              and not exists (
                select 1 from platform_job_run j
                where j.job_type = 'iam.directory-sync' and j.tenant_id = r.tenant_id
                  and j.status in ('PENDING','RETRY','RUNNING')
                  and (j.id = r.job_run_id or j.parameters_json::jsonb ->> 'syncRunId' = r.id
                       or j.parameters_json::jsonb ->> 'initializationPreviewId' = r.id))
              and (not exists (
                select 1 from iam_directory_sync_run c
                join iam_directory_sync_scope cs on cs.id = c.scope_id and cs.tenant_id = c.tenant_id
                where c.tenant_id = r.tenant_id and cs.provider_id = s.provider_id
                  and c.mode = 'SYNC' and c.completed = true and c.status = 'SUCCEEDED')
                or (r.created_at, r.id) < (
                select c.created_at, c.id from iam_directory_sync_run c
                join iam_directory_sync_scope cs on cs.id = c.scope_id and cs.tenant_id = c.tenant_id
                where c.tenant_id = r.tenant_id and cs.provider_id = s.provider_id
                  and c.mode = 'SYNC' and c.completed = true and c.status = 'SUCCEEDED'
                order by c.updated_at desc, c.created_at desc, c.id desc limit 1))
            """;

    public DirectorySyncRetentionJob(IDatabaseOperations<?> database, DirectorySyncStore store, Clock clock) {
        this.database = Objects.requireNonNull(database, "database");
        this.store = Objects.requireNonNull(store, "store");
        this.clock = Objects.requireNonNull(clock, "clock");
    }

    @Override
    public JobDefinition definition() {
        return new JobDefinition(TYPE, "iam.job.type.directorySyncRetention", JobScope.PLATFORM,
                JobSchedule.fixedDelay(Duration.ofHours(1), Duration.ofMinutes(1)), "default",
                null, Duration.ofMinutes(5), 1, Duration.ZERO, input -> "default", true, 3, true, null);
    }

    @Override
    public JobResult execute(JobContext context) {
        var previews = cleanReclaimPreviews(context);
        long deleted = 0;
        for (int batch = 0; batch < MAX_BATCHES; batch++) {
            var candidates = database.query("select r.id, r.tenant_id, s.provider_id " + ELIGIBLE
                    + " order by r.updated_at, r.id limit 1");
            if (candidates.isEmpty()) {
                return result(deleted, previews, false);
            }
            var candidate = candidates.getFirst();
            String id = (String) candidate.get("id");
            Map<String, Object> lock = Map.of("tenantId", candidate.get("tenant_id"),
                    "providerId", candidate.get("provider_id"));
            deleted += context.transaction(() -> store.lock(lock), () -> {
                // Recheck after the topic lock: completion, retry or takeover may have won the race.
                if (database.query("select r.id " + ELIGIBLE + " and r.id = ?", id).isEmpty()) return 0;
                database.execute("update iam_directory_sync_run set retention_started = true where id = ?", id);
                int count = deleteChildren("iam_directory_sync_seen", id);
                count += deleteChildren("iam_directory_sync_department", id);
                count += database.execute("""
                        delete from iam_directory_sync_run where id = ?
                          and not exists (select 1 from iam_directory_sync_seen where run_id = ?)
                          and not exists (select 1 from iam_directory_sync_department where run_id = ?)
                        """, id, id, id);
                return count;
            });
        }
        return result(deleted, previews, true);
    }

    private record PreviewCleanup(long deleted, boolean more) {}

    private PreviewCleanup cleanReclaimPreviews(JobContext context) {
        var cutoff = clock.instant();
        var candidates = database.query("select id, tenant_id, provider_id " + EXPIRED_RECLAIM_PREVIEWS
                + " order by expires_at, id limit ?", cutoff, MAX_BATCHES + 1);
        long deleted = 0;
        for (var candidate : candidates.stream().limit(MAX_BATCHES).toList()) {
            Object id = candidate.get("id");
            Object tenant = candidate.get("tenant_id");
            Object provider = candidate.get("provider_id");
            var lock = Map.of("tenantId", tenant, "providerId", provider);
            deleted += context.transaction(() -> store.lock(lock), () -> {
                if (database.query("select id " + EXPIRED_RECLAIM_PREVIEWS
                        + " and id = ? and tenant_id = ? and provider_id = ?", cutoff, id, tenant, provider).isEmpty()) {
                    return 0;
                }
                database.execute("delete from iam_external_identity_reclaim_item where batch_id = ? and tenant_id = ?",
                        id, tenant);
                return database.execute("delete from iam_external_identity_reclaim_batch where id = ? and tenant_id = ?",
                        id, tenant);
            });
        }
        return new PreviewCleanup(deleted, candidates.size() > MAX_BATCHES);
    }

    private static JobResult result(long deleted, PreviewCleanup previews, boolean moreDirectoryFacts) {
        var statistics = Map.of("deleted", deleted, "reclaimPreviewsDeleted", previews.deleted());
        return moreDirectoryFacts || previews.more()
                ? JobResult.partial("BATCH_LIMIT_REACHED", statistics)
                : JobResult.success("DIRECTORY_FACTS_CLEANED", statistics);
    }

    private int deleteChildren(String table, String runId) {
        return database.execute("delete from " + table + " where id in (select id from " + table
                + " where run_id = ? order by id limit " + BATCH_SIZE + ")", runId);
    }
}
