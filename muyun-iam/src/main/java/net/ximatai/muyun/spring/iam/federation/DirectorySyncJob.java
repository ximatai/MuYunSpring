package net.ximatai.muyun.spring.iam.federation;

import net.ximatai.muyun.database.core.orm.*;
import net.ximatai.muyun.spring.common.exception.PlatformAccessDeniedException;
import net.ximatai.muyun.spring.common.exception.PlatformException;
import net.ximatai.muyun.spring.common.tenant.ActiveTenantVerifier;
import net.ximatai.muyun.spring.platform.job.*;

import org.springframework.stereotype.Component;

import java.time.Duration;
import java.util.*;
import java.util.function.Supplier;

/** Paginated directory reader. Vendor calls precede short fenced page commits. */
@Component
@ConditionalOnExternalIdentityFederation
public class DirectorySyncJob implements JobHandler {
    private static final org.slf4j.Logger LOG = org.slf4j.LoggerFactory.getLogger(DirectorySyncJob.class);
    public static final String TYPE = "iam.directory-sync";
    public static final String CHANNEL = "directory-sync";
    private static final int PAGE_SIZE = 100;
    private static final int INITIALIZATION_OBSERVATION_LIMIT = 50000;
    private final DirectorySyncStore store;
    private final IdentityProviderService providers;
    private final DirectorySyncConfiguration configuration;
    private final DirectorySyncWriter writer;
    private final ActiveTenantVerifier tenants;

    public DirectorySyncJob(
            DirectorySyncStore store,
            IdentityProviderService providers,
            DirectorySyncConfiguration configuration,
            DirectorySyncWriter writer,
            ActiveTenantVerifier tenants) {
        this.store = Objects.requireNonNull(store, "store");
        this.providers = Objects.requireNonNull(providers, "providers");
        this.configuration = Objects.requireNonNull(configuration, "configuration");
        this.writer = Objects.requireNonNull(writer, "writer");
        this.tenants = Objects.requireNonNull(tenants, "tenants");
    }

    public JobDefinition definition() {
        return new JobDefinition(
                TYPE,
                "iam.job.type.directorySync",
                JobScope.TENANT,
                null,
                CHANNEL,
                Duration.ofMinutes(5),
                Duration.ofHours(1),
                3,
                Duration.ZERO,
                input -> (String) input.get("providerId"),
                true,
                3,
                true,
                null);
    }

    public boolean retryAutomatically(JobRun run) {
        return false;
    }

    public void lockBusiness(Map<String, Object> input) {
        store.lock(input);
    }

    public void planStateChanged(JobPlan plan) {
        store.planStateChanged(plan);
    }

    @Override
    public boolean managedScheduleCurrent(JobPlan plan, Map<String, Object> parameters) {
        return configuration.managedScheduleCurrent(plan, parameters);
    }

    @Override
    public void requirePlanChange(JobPlan plan) {
        if (configuration.scheduleOwner(plan) == null)
            throw new PlatformAccessDeniedException("Directory schedule policy unavailable");
    }

    public void stateChanged(JobRun run) {
        store.stateChanged(run);
    }

    @Override
    public Optional<String> manualRetryBlock(Map<String, Object> original, String originalRunId) {
        if (original.containsKey("initializationPreviewId") || Boolean.TRUE.equals(original.get("initializationPreview")))
            return Optional.of("DIRECTORY_INITIALIZATION_REQUIRES_FRESH_PREVIEW");
        return continuation(original, originalRunId).filter(run -> Boolean.TRUE.equals(run.getRetentionStarted()))
                .map(run -> "DIRECTORY_CONTINUATION_EXPIRED");
    }

    @Override
    public Map<String, Object> retryParameters(Map<String, Object> original, String originalRunId) {
        var copy = new LinkedHashMap<>(original);
        continuation(original, originalRunId).ifPresent(run -> copy.put("syncRunId", run.getId()));
        return Map.copyOf(copy);
    }

    private Optional<DirectorySyncRun> continuation(Map<String, Object> input, String jobRunId) {
        return store.runs.query(Criteria.of().eq("tenantId", input.get("tenantId")).eq("jobRunId", jobRunId),
                new PageRequest(0, 1)).stream().findFirst();
    }

    public static class Cursor {
        public String phase = "DEPARTMENTS";
        public int root;
        public String page;
        public String departmentRow;
        public String department;
        public String personRow;
        public boolean incompleteObservations;
        public String bindingRow;
        public String bindingPositionRow;
        public String processingBindingRow;
        public int initializationDepartmentOrder;
    }

    public static class Statistics {
        public long organizations, people, duplicates, conflicts, failedPages, unknownStatus;
        // Null means the run started before account outcomes were recorded.
        public Long accountsCreated, accountsReused, peopleSkipped;
        public List<String> failures = new ArrayList<>();

        static Statistics start() {
            var stats = new Statistics();
            stats.accountsCreated = 0L;
            stats.accountsReused = 0L;
            stats.peopleSkipped = 0L;
            return stats;
        }

        void record(DirectorySyncWriter.PersonOutcome outcome) {
            switch (outcome) {
                case CREATED -> { if (accountsCreated != null) accountsCreated++; }
                case REUSED -> { if (accountsReused != null) accountsReused++; }
                case CONFLICT -> conflicts++;
                case SKIPPED -> { if (peopleSkipped != null) peopleSkipped++; }
            }
        }

        Map<String, Long> summary(boolean preview) {
            var result = new LinkedHashMap<String, Long>();
            result.put("organizations", organizations);
            result.put("people", people);
            result.put("duplicates", duplicates);
            result.put("unknownStatus", unknownStatus);
            result.put("conflicts", conflicts);
            result.put("failedPages", failedPages);
            if (accountsCreated != null) result.put(preview ? "expectedAccountsCreated" : "accountsCreated", accountsCreated);
            if (accountsReused != null) result.put(preview ? "expectedAccountsReused" : "accountsReused", accountsReused);
            if (peopleSkipped != null) result.put("peopleSkipped", peopleSkipped);
            return result;
        }
    }

    public JobResult execute(JobContext context) {
        var scope = context.transaction(
                () -> lockBusiness(context.parameters()), () -> requireCurrentScope(context));
        var provider =
                providers.descriptorOf(
                        providers
                                .findUsable(scope.getProviderId())
                                .orElseThrow(
                                        () ->
                                                new JobFailure(
                                                        "DIRECTORY_PROVIDER_UNAVAILABLE", false)));
        if (provider.externalEnterpriseId() == null)
            throw new JobFailure("DIRECTORY_ENTERPRISE_REQUIRED", false);
        var protocol = configuration.protocol(provider);
        var roots = DirectorySyncConfiguration.roots(scope.getRoots());
        String approvedPreviewId = (String) context.parameters().get("initializationPreviewId");
        boolean applyingInitialization = approvedPreviewId != null;
        boolean previewingInitialization = scope.getInitializationGrant() != null
                && "SCOPE_PREVIEW".equals(context.parameters().get("mode"));
        boolean initializing = applyingInitialization || previewingInitialization;
        var imported = DirectoryImportedPlacements.targets(scope).stream().collect(java.util.stream.Collectors.toMap(
                DirectoryImportedPlacements.Target::externalId, java.util.function.Function.identity()));
        boolean usingImported = scope.getImportedPlacements() != null;
        if (initializing || usingImported) {
            for (var root : roots) {
                directoryInitializationTargets(scope, root);
                configuration.requireGrantedRoot(scope.getInitializationGrant(), provider, root.externalDepartmentId());
            }
        }
        DirectorySyncRun initial =
                context.transaction(
                        () -> lockBusiness(context.parameters()),
                        () -> {
                            requireCurrentScope(context);
                            providers.requireDirectoryAuthority(context.tenantId(), provider);
                            var rows =
                                    store.runs.query(
                                            Criteria.of()
                                                    .eq("tenantId", context.tenantId())
                                                    .eq("jobRunId", context.runId()),
                                            new PageRequest(0, 1));
                            if (!rows.isEmpty()) return rows.getFirst();
                            if (context.parameters().get("syncRunId")
                                    instanceof String continuation) {
                                var retained = store.runs.findById(continuation);
                                if (retained == null
                                        || Boolean.TRUE.equals(retained.getRetentionStarted())
                                        || !Objects.equals(
                                                retained.getTenantId(), context.tenantId())
                                        || !scope.getId().equals(retained.getScopeId())
                                        || !Objects.equals(retained.getMode(), context.parameters().get("mode")))
                                    throw new JobFailure("DIRECTORY_CONTINUATION_INVALID", false);
                                retained.setJobRunId(context.runId());
                                retained.setStatus("RUNNING");
                                DirectorySyncStore.save(store.runs, retained);
                                return retained;
                            }
                            var row = new DirectorySyncRun();
                            row.setAuthorityFingerprint(provider.authorityFingerprint());
                            row.setJobRunId(context.runId());
                            row.setTenantId(context.tenantId());
                            row.setPolicyId(scope.getPolicyId());
                            row.setScopeId(scope.getId());
                            row.setMode((String) context.parameters().get("mode"));
                            row.setStatus("RUNNING");
                            row.setCursor(DirectorySyncStore.encode(new Cursor()));
                            row.setStatistics(DirectorySyncStore.encode(Statistics.start()));
                            row.setCompleted(false);
                            DirectorySyncStore.insert(store.runs, row);
                            return row;
                        });
        boolean peopleProgressReported = false;
        while (true) {
            var run = reload(initial);
            if (!Objects.equals(run.getAuthorityFingerprint(), provider.authorityFingerprint()))
                throw new JobFailure("DIRECTORY_AUTHORITY_CHANGED", false);
            context.checkCancelled();
            var cursor = DirectorySyncStore.decode(run.getCursor(), Cursor.class);
            var stats = DirectorySyncStore.decode(run.getStatistics(), Statistics.class);
            if ("FINISHED".equals(cursor.phase)) {
                context.progress(100);
                boolean blockingConflict = stats.conflicts > 0 && !(usingImported && previewingInitialization);
                return new JobResult(
                        stats.failedPages > 0 || blockingConflict
                                ? "DIRECTORY_PARTIAL"
                                : stats.unknownStatus > 0 ? "DIRECTORY_UNKNOWN_STATUS" : "DIRECTORY_COMPLETED",
                        stats.summary(!"SYNC".equals(run.getMode())),
                        stats.failedPages > 0 || blockingConflict || stats.unknownStatus > 0);
            }
            if ("WRITING_INITIAL_DEPARTMENTS".equals(cursor.phase)) {
                var query = Criteria.of().eq("tenantId", run.getTenantId()).eq("runId", run.getId())
                        .gt("initializationOrder", cursor.initializationDepartmentOrder);
                var batch = store.departments.query(query, new PageRequest(0, PAGE_SIZE), Sort.asc("initializationOrder"));
                commit(context, run, cursor, stats, () -> {
                    providers.requireDirectoryAuthority(context.tenantId(), provider);
                    directoryInitializationTargets(scope, roots.getFirst());
                    if (batch.isEmpty()) cursor.phase = "WRITING_PEOPLE";
                    for (var row : batch) {
                        var observation = DirectorySyncStore.decode(row.getInitializationObservation(), ExternalDirectoryProtocol.Department.class);
                        writer.department(run, scope, roots.getFirst(), observation);
                        cursor.initializationDepartmentOrder = row.getInitializationOrder();
                    }
                });
                continue;
            }
            if ("WRITING_PEOPLE".equals(cursor.phase)) {
                var query = Criteria.of().eq("tenantId", run.getTenantId()).eq("runId", run.getId());
                if (cursor.personRow != null) query.gt("id", cursor.personRow);
                var batch = store.seen.query(query, new PageRequest(0, 1), Sort.asc("id"));
                if (batch.isEmpty()) {
                    run.setCompleted(stats.failedPages == 0
                            && (stats.conflicts == 0 || usingImported && previewingInitialization)
                            && (!usingImported || stats.unknownStatus == 0));
                    cursor.phase = Boolean.TRUE.equals(run.getCompleted()) && "SYNC".equals(run.getMode())
                            && !applyingInitialization ? "FINALIZING" : "FINISHED";
                    commit(context, run, cursor, stats, () -> {
                        if (applyingInitialization && Boolean.TRUE.equals(run.getCompleted())) {
                            providers.requireDirectoryAuthority(context.tenantId(), provider);
                            for (var root : roots) directoryInitializationTargets(scope, root);
                            configuration.completeInitialization(scope);
                        }
                        configuration.completeScopePreview(run);
                    });
                } else {
                    // One person is the atomic IAM aggregate; the durable keyset cursor fences replay.
                    var seen = batch.getFirst();
                    try {
                        commit(context, run, cursor, stats, () -> {
                            providers.requireDirectoryAuthority(context.tenantId(), provider);
                            var person = DirectorySyncStore.decode(seen.getPerson(), ExternalDirectoryProtocol.Person.class)
                                    .withMemberships(seen.getPrimaryDepartmentId(),
                                            observedMemberships(seen, initializing));
                            var resolved = usingImported ? person : writer.resolvePrimary(run, provider, person);
                            seen.setPrimaryDepartmentId(resolved.primaryDepartmentId());
                            seen.setPrimaryDepartmentSource(person.primaryDepartmentId() != null
                                    && person.primaryDepartmentId().equals(resolved.primaryDepartmentId()) ? "vendor" : "inferred");
                            // Partial membership collection cannot authorize active placement changes.
                            // Confirmed inactive observations still revoke the source and its sessions in ordinary sync.
                            if (usingImported) {
                                var reviewed = applyingInitialization
                                        ? reviewedInitializationOutcome(run, approvedPreviewId, seen.getExternalUserId()) : null;
                                if (reviewed == null || reviewed == DirectorySyncWriter.PersonOutcome.CREATED
                                        || reviewed == DirectorySyncWriter.PersonOutcome.REUSED) {
                                    boolean confirmedInactive = !initializing && "SYNC".equals(run.getMode())
                                            && ("disabled".equals(resolved.status()) || "departed".equals(resolved.status()));
                                    if (!cursor.incompleteObservations || confirmedInactive) {
                                        var outcome = writer.importedPerson(run, scope, provider, resolved, imported, reviewed);
                                        if (previewingInitialization) {
                                            seen.setInitializationOutcome(outcome.name());
                                            seen.setInitializationReason(writer.importedReviewReason(provider, resolved, imported, outcome));
                                        }
                                        stats.record(outcome);
                                    }
                                } else {
                                    stats.record(DirectorySyncWriter.PersonOutcome.SKIPPED);
                                }
                            } else if (applyingInitialization) {
                                directoryInitializationTargets(scope, roots.getFirst());
                                var reviewed = reviewedInitializationOutcome(run, approvedPreviewId, seen.getExternalUserId());
                                stats.record(reviewed == DirectorySyncWriter.PersonOutcome.SKIPPED
                                        ? reviewed
                                        : writer.applyInitialization(run, scope, provider, resolved,
                                                seen.getPrimaryDepartmentSource(), reviewed));
                            } else if (!cursor.incompleteObservations || !"active".equals(person.status())) {
                                var outcome = previewingInitialization && !"active".equals(person.status())
                                        ? DirectorySyncWriter.PersonOutcome.SKIPPED
                                        : writer.person(run, scope, provider, resolved, seen.getPrimaryDepartmentSource());
                                if (previewingInitialization) seen.setInitializationOutcome(outcome.name());
                                stats.record(outcome);
                            }
                            DirectorySyncStore.save(store.seen, seen);
                            cursor.personRow = seen.getId();
                        });
                    } catch (JobFailure failure) {
                        throw failure;
                    } catch (RuntimeException failure) {
                        var recovered = reload(run);
                        var recoveredCursor = DirectorySyncStore.decode(recovered.getCursor(), Cursor.class);
                        var recoveredStats = DirectorySyncStore.decode(recovered.getStatistics(), Statistics.class);
                        failure(recoveredStats, "person-write", seen.getExternalUserId(), seen.getId());
                        recoveredCursor.personRow = seen.getId();
                        commit(context, recovered, recoveredCursor, recoveredStats, () -> {});
                    }
                }
                continue;
            }
            if ("FINALIZING".equals(cursor.phase)) {
                commit(context, run, cursor, stats, () -> {
                    if (!configuration.canFinalize(scope)) {
                        cursor.phase = "FINISHED";
                        return;
                    }
                    providers.requireDirectoryAuthority(context.tenantId(), provider);
                    writer.finalizeMissing(run, scope, cursor);
                });
                continue;
            }
            if ("PEOPLE".equals(cursor.phase) && !peopleProgressReported) {
                context.progress(50);
                peopleProgressReported = true;
                // Progress mirrors job state into the topic row; reload its optimistic version.
                continue;
            }
            if ("DEPARTMENTS".equals(cursor.phase)) {
                if (cursor.root >= roots.size()) {
                    cursor.phase = "PEOPLE";
                    cursor.page = null;
                    commit(context, run, cursor, stats, () -> {});
                    continue;
                }
                var root = roots.get(cursor.root);
                ExternalDirectoryProtocol.Page<ExternalDirectoryProtocol.Department> page;
                try {
                    page =
                            read(
                                    () ->
                                            protocol.departments(
                                                    provider,
                                                    root.externalDepartmentId(),
                                                    cursor.page,
                                                    PAGE_SIZE));
                    for (var department : page.items()) {
                        var ancestors = read(() -> DirectorySyncConfiguration.ancestors(protocol, provider, department.id()));
                        if (!department.id().equals(root.externalDepartmentId())
                                && !ancestors.contains(root.externalDepartmentId()))
                            throw new IllegalArgumentException("OUTSIDE_DIRECTORY_SCOPE");
                        var detail = read(() -> protocol.department(provider, department.id()));
                        if (!Objects.equals(detail.parentId(), department.parentId()))
                            throw new IllegalArgumentException("DIRECTORY_DEPARTMENT_MISMATCH");
                    }
                } catch (JobFailure failure) {
                    throw failure;
                } catch (RuntimeException failure) {
                    failure(stats, failure instanceof ExternalDirectoryProtocol.ReadLimitExceededException
                            ? "departments-limit-select-narrower-roots" : "departments",
                            root.externalDepartmentId(), cursor.page);
                    cursor.root++;
                    cursor.page = null;
                    commit(context, run, cursor, stats, () -> {});
                    continue;
                }
                String next = page.nextCursor();
                if (next != null && next.equals(cursor.page))
                    throw new JobFailure("DIRECTORY_CURSOR_NOT_ADVANCING", false);
                Cursor after =
                        DirectorySyncStore.decode(DirectorySyncStore.encode(cursor), Cursor.class);
                after.page = next;
                if (next == null) after.root++;
                try {
                    commit(
                            context,
                            run,
                            after,
                            stats,
                            () -> {
                                providers.requireDirectoryAuthority(context.tenantId(), provider);
                                for (var department : page.items()) {
                                    if (!store.departments
                                            .query(
                                                    Criteria.of()
                                                            .eq("tenantId", run.getTenantId())
                                                            .eq("runId", run.getId())
                                                            .eq(
                                                                    "externalDepartmentId",
                                                                    department.id()),
                                                    new PageRequest(0, 1))
                                            .isEmpty()) continue;
                                    var seen = new DirectorySyncDepartment();
                                    seen.setRunId(run.getId());
                                    seen.setTenantId(run.getTenantId());
                                    seen.setExternalDepartmentId(department.id());
                                    seen.setRootId(root.externalDepartmentId());
                                    seen.setOrganizationId(root.organizationId());
                                    if (initializing) {
                                        if (stats.organizations >= INITIALIZATION_OBSERVATION_LIMIT)
                                            throw new JobFailure("DIRECTORY_INITIALIZATION_LIMIT", false);
                                        seen.setInitializationObservation(DirectorySyncStore.encode(department));
                                        seen.setInitializationOrder(Math.toIntExact(stats.organizations + 1));
                                    }
                                    DirectorySyncStore.insert(store.departments, seen);
                                    if (usingImported) {
                                        var placement = imported.get(department.id());
                                        if (placement != null) configuration.importedPlacements.validate(scope, placement);
                                    } else if (initializing || !"SYNC".equals(run.getMode())) {
                                        if (writer.departmentConflict(run, scope, root, department))
                                            stats.conflicts++;
                                    } else writer.department(run, scope, root, department);
                                    stats.organizations++;
                                }
                            });
                } catch (JobFailure failure) {
                    throw failure;
                } catch (RuntimeException failure) {
                    // Exception messages and causes may contain vendor data; log code locations only.
                    LOG.warn("Directory department page commit failed: type={}, frames={}",
                            failure.getClass().getName(), Arrays.stream(failure.getStackTrace()).limit(8).toList());
                    var recovered = reload(run);
                    var recoveredCursor =
                            DirectorySyncStore.decode(recovered.getCursor(), Cursor.class);
                    var recoveredStats =
                            DirectorySyncStore.decode(recovered.getStatistics(), Statistics.class);
                    failure(
                            recoveredStats,
                            "department-write",
                            root.externalDepartmentId(),
                            recoveredCursor.page);
                    recoveredCursor.root++;
                    recoveredCursor.page = null;
                    commit(context, recovered, recoveredCursor, recoveredStats, () -> {});
                }
            } else {
                if (cursor.department == null) {
                    Criteria query =
                            Criteria.of()
                                    .eq("tenantId", run.getTenantId())
                                    .eq("runId", run.getId());
                    if (cursor.departmentRow != null) query.gt("id", cursor.departmentRow);
                    var next =
                            store.departments.query(query, new PageRequest(0, 1), Sort.asc("id"));
                    if (next.isEmpty()) {
                        cursor.phase = "WRITING_PEOPLE";
                        cursor.incompleteObservations = stats.failedPages > 0;
                        if (initializing || usingImported) {
                            // External requests run outside the transaction. Recheck the configured grant in commit.
                            for (var root : roots)
                                configuration.requireGrantedRoot(scope.getInitializationGrant(), provider, root.externalDepartmentId());
                        }
                        commit(context, run, cursor, stats, () -> {
                            if (usingImported && !cursor.incompleteObservations) {
                                for (String externalId : imported.keySet()) {
                                    if (store.departments.query(Criteria.of().eq("tenantId", run.getTenantId())
                                            .eq("runId", run.getId()).eq("externalDepartmentId", externalId),
                                            new PageRequest(0, 1)).isEmpty())
                                        throw new JobFailure("DIRECTORY_IMPORTED_DEPARTMENT_NOT_OBSERVED", false);
                                }
                            }
                            if (initializing) finishInitializationObservations(context, run, cursor, stats,
                                    scope, provider, approvedPreviewId, roots);
                        });
                        continue;
                    }
                    cursor.departmentRow = next.getFirst().getId();
                    cursor.department = next.getFirst().getExternalDepartmentId();
                    cursor.page = null;
                    commit(context, run, cursor, stats, () -> {});
                    continue;
                }
                ExternalDirectoryProtocol.Page<ExternalDirectoryProtocol.Person> page;
                try {
                    page =
                            read(
                                    () ->
                                            protocol.departmentPeople(
                                                    provider,
                                                    cursor.department,
                                                    cursor.page,
                                                    PAGE_SIZE));
                } catch (JobFailure failure) {
                    throw failure;
                } catch (RuntimeException failure) {
                    failure(stats, failure instanceof ExternalDirectoryProtocol.ReadLimitExceededException
                            ? "people-limit-select-narrower-roots" : "people", cursor.department, cursor.page);
                    cursor.department = null;
                    cursor.page = null;
                    commit(context, run, cursor, stats, () -> {});
                    continue;
                }
                if (page.nextCursor() != null && page.nextCursor().equals(cursor.page))
                    throw new JobFailure("DIRECTORY_CURSOR_NOT_ADVANCING", false);
                Cursor after =
                        DirectorySyncStore.decode(DirectorySyncStore.encode(cursor), Cursor.class);
                after.page = page.nextCursor();
                if (after.page == null) after.department = null;
                var currentRun = run;
                var currentStats = stats;
                try {
                    commit(
                            context,
                            run,
                            after,
                            stats,
                            () -> {
                                providers.requireDirectoryAuthority(context.tenantId(), provider);
                                for (var person : page.items()) {
                                    if (person.id() == null || person.id().isBlank() || person.title() == null
                                            || !Set.of("active", "disabled", "departed", "unknown").contains(person.status()))
                                        throw new IllegalArgumentException("DIRECTORY_INVALID_PERSON");
                                    var rows = store.seen.query(Criteria.of()
                                            .eq("tenantId", currentRun.getTenantId()).eq("runId", currentRun.getId())
                                            .eq("externalUserId", person.id()), new PageRequest(0, 1));
                                    boolean fresh = rows.isEmpty();
                                    var seen = fresh ? new DirectorySyncSeen() : rows.getFirst();
                                    var memberships = new LinkedHashSet<String>();
                                    if (!fresh) {
                                        memberships.addAll(List.of(DirectorySyncStore.decode(seen.getDepartmentIds(), String[].class)));
                                        if (!Objects.equals(seen.getSourceStatus(), person.status())
                                                || seen.getPrimaryDepartmentId() != null && person.primaryDepartmentId() != null
                                                && !seen.getPrimaryDepartmentId().equals(person.primaryDepartmentId()))
                                            throw new IllegalArgumentException("DIRECTORY_INCONSISTENT_PERSON");
                                        currentStats.duplicates++;
                                    } else {
                                        if (initializing && currentStats.people >= INITIALIZATION_OBSERVATION_LIMIT)
                                            throw new JobFailure("DIRECTORY_INITIALIZATION_LIMIT", false);
                                        seen.setTenantId(currentRun.getTenantId());
                                        seen.setRunId(currentRun.getId());
                                        seen.setExternalUserId(person.id());
                                        seen.setPerson(DirectorySyncStore.encode(person.withMemberships(null, List.of())));
                                        seen.setSourceStatus(person.status());
                                        currentStats.people++;
                                        if ("unknown".equals(person.status())) currentStats.unknownStatus++;
                                    }
                                    // The page department is authoritative even when the vendor omits all memberships.
                                    memberships.add(cursor.department);
                                    memberships.addAll(person.departmentIds());
                                    seen.setDepartmentIds(DirectorySyncStore.encode(memberships));
                                    if (person.primaryDepartmentId() != null) seen.setPrimaryDepartmentId(person.primaryDepartmentId());
                                    if (fresh) DirectorySyncStore.insert(store.seen, seen);
                                    else DirectorySyncStore.save(store.seen, seen);
                                }
                            });
                } catch (JobFailure failure) {
                    throw failure;
                } catch (RuntimeException failure) {
                    var recovered = reload(run);
                    var recoveredCursor =
                            DirectorySyncStore.decode(recovered.getCursor(), Cursor.class);
                    var recoveredStats =
                            DirectorySyncStore.decode(recovered.getStatistics(), Statistics.class);
                    failure(
                            recoveredStats,
                            "people-write",
                            recoveredCursor.department,
                            recoveredCursor.page);
                    recoveredCursor.department = null;
                    recoveredCursor.page = null;
                    commit(context, recovered, recoveredCursor, recoveredStats, () -> {});
                }
            }
        }
    }

    private void finishInitializationObservations(JobContext context, DirectorySyncRun run, Cursor cursor,
            Statistics stats, DirectorySyncScope scope, IdentityProviderDescriptor provider, String approvedPreviewId,
            List<DirectorySyncConfiguration.Root> roots) {
        providers.requireDirectoryAuthority(context.tenantId(), provider);
        for (var root : roots) directoryInitializationTargets(scope, root);
        boolean importedPreview = approvedPreviewId == null && scope.getImportedPlacements() != null;
        if (stats.failedPages > 0 || stats.conflicts > 0 || stats.unknownStatus > 0 && !importedPreview) {
            cursor.phase = "FINISHED";
            return;
        }
        for (var root : roots) {
            var selectedRoot = Criteria.of().eq("tenantId", run.getTenantId()).eq("runId", run.getId())
                    .eq("externalDepartmentId", root.externalDepartmentId());
            if (store.departments.query(selectedRoot, new PageRequest(0, 1)).isEmpty())
                throw new JobFailure("DIRECTORY_INITIALIZATION_ROOT_NOT_OBSERVED", false);
        }
        // Keep dry-run counts for complete reads with unresolved statuses without producing approval evidence.
        if (stats.unknownStatus > 0) return;
        String fingerprint = store.initializationFingerprint(run);
        if (approvedPreviewId == null) {
            run.setObservationFingerprint(fingerprint);
            return;
        }
        var approved = store.runs.findById(approvedPreviewId);
        if (approved == null || Boolean.TRUE.equals(approved.getRetentionStarted())
                || !run.getTenantId().equals(approved.getTenantId()) || !scope.getId().equals(approved.getScopeId())
                || !provider.authorityFingerprint().equals(approved.getAuthorityFingerprint())
                || !fingerprint.equals(approved.getObservationFingerprint()))
            throw new JobFailure("DIRECTORY_INITIALIZATION_OBSERVATIONS_CHANGED", false);
        run.setObservationFingerprint(fingerprint);
        cursor.phase = scope.getImportedPlacements() != null ? "WRITING_PEOPLE" : "WRITING_INITIAL_DEPARTMENTS";
    }

    private static List<String> observedMemberships(DirectorySyncSeen seen, boolean initializing) {
        var ids = List.of(DirectorySyncStore.decode(seen.getDepartmentIds(), String[].class));
        return initializing ? ids.stream().sorted().toList() : ids;
    }

    private DirectorySyncWriter.PersonOutcome reviewedInitializationOutcome(
            DirectorySyncRun run, String approvedPreviewId, String externalUserId) {
        var rows = store.seen.query(Criteria.of().eq("tenantId", run.getTenantId()).eq("runId", approvedPreviewId)
                .eq("externalUserId", externalUserId), new PageRequest(0, 1));
        if (rows.isEmpty() || rows.getFirst().getInitializationOutcome() == null)
            throw new JobFailure("DIRECTORY_INITIALIZATION_OBSERVATIONS_CHANGED", false);
        return DirectorySyncWriter.PersonOutcome.valueOf(rows.getFirst().getInitializationOutcome());
    }

    private void directoryInitializationTargets(DirectorySyncScope scope, DirectorySyncConfiguration.Root root) {
        configuration.validateInitializationTargets(scope.getTenantId(), root, scope.getPositionId(), scope.getRoleId());
    }

    private static <T> T read(Supplier<T> request) {
        for (int attempt = 0; ; attempt++) {
            try {
                return request.get();
            } catch (IllegalArgumentException | JobFailure permanent) {
                throw permanent;
            } catch (RuntimeException unavailable) {
                if (attempt == 2) throw unavailable;
                try {
                    Thread.sleep(50L << attempt);
                } catch (InterruptedException interrupted) {
                    Thread.currentThread().interrupt();
                    throw new JobFailure("DIRECTORY_READ_INTERRUPTED", false);
                }
            }
        }
    }

    private DirectorySyncRun reload(DirectorySyncRun run) {
        return store.runs.findById(run.getId());
    }

    private static void failure(Statistics stats, String phase, String id, String cursor) {
        stats.failedPages++;
        // Store only page references, never provider messages, credentials or response bodies.
        if (stats.failures.size() < 100)
            stats.failures.add(phase + ":" + id + ":" + (cursor == null ? "0" : cursor));
    }

    private void commit(
            JobContext context,
            DirectorySyncRun run,
            Cursor cursor,
            Statistics stats,
            Runnable writes) {
        context.transaction(
                () -> lockBusiness(context.parameters()),
                () -> {
                    requireCurrentScope(context);
                    writes.run();
                    run.setCursor(DirectorySyncStore.encode(cursor));
                    run.setStatistics(DirectorySyncStore.encode(stats));
                    run.setFailedPages(DirectorySyncStore.encode(stats.failures));
                    DirectorySyncStore.save(store.runs, run);
                    return null;
                });
    }

    private DirectorySyncScope requireCurrentScope(JobContext context) {
        if (context.tenantId() == null) throw new JobFailure("DIRECTORY_TENANT_UNAVAILABLE", false);
        try {
            tenants.verifyActiveTenant(context.tenantId());
        } catch (PlatformException unavailable) {
            throw new JobFailure("DIRECTORY_TENANT_UNAVAILABLE", false);
        }
        return configuration.requireCurrentScope(context);
    }
}
