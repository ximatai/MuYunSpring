package net.ximatai.muyun.spring.iam.federation;

import net.ximatai.muyun.database.core.orm.Criteria;
import net.ximatai.muyun.database.core.orm.PageRequest;
import net.ximatai.muyun.database.core.orm.Sort;
import net.ximatai.muyun.spring.ability.OptimisticLockException;
import net.ximatai.muyun.spring.common.exception.PlatformAccessDeniedException;
import net.ximatai.muyun.spring.common.exception.PlatformException;
import net.ximatai.muyun.spring.common.identity.CurrentUserContext;
import net.ximatai.muyun.spring.common.identity.TrustedExecutionIdentityResolver;
import net.ximatai.muyun.spring.common.platform.ActionExecutionContext;
import net.ximatai.muyun.spring.common.platform.ActionExecutionContextHolder;
import net.ximatai.muyun.spring.common.platform.ActionExecutionPolicyService;
import net.ximatai.muyun.spring.common.platform.PlatformAction;
import net.ximatai.muyun.spring.common.tenant.TenantContext;
import net.ximatai.muyun.spring.common.web.RequestTraceContext;
import net.ximatai.muyun.spring.iam.employee.EmployeeAccountService;
import net.ximatai.muyun.spring.iam.user.UserAccountService;
import net.ximatai.muyun.spring.platform.job.JobContext;
import net.ximatai.muyun.spring.platform.job.JobFailure;
import net.ximatai.muyun.spring.platform.job.JobResult;
import net.ximatai.muyun.spring.platform.job.JobService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.NestedExceptionUtils;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

import java.sql.SQLException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.*;

@Service
@ConditionalOnExternalIdentityFederation
public class ExternalIdentityReclaimService {
    private static final Logger log = LoggerFactory.getLogger(ExternalIdentityReclaimService.class);
    public static final String RECLAIM = "reclaim";
    public static final String CONFIRM = "confirmReclaim";
    public static final String ABANDON = "confirmReclaimWithAbandonment";
    public static final int MAX_ITEMS = 200;
    private static final PageRequest ALL_ITEMS = new PageRequest(0, MAX_ITEMS);
    private static final Duration PREVIEW_AGE = Duration.ofMinutes(30);
    private static final String MODULE = ExternalIdentityService.MODULE_ALIAS;

    private final ExternalIdentityService identities;
    private final UserAccountService accounts;
    private final EmployeeAccountService employeeAccounts;
    private final IdentityProviderService providers;
    private final ExternalLoginService logins;
    private final ExternalIdentityReclaimBatchDao batches;
    private final ExternalIdentityReclaimItemDao rows;
    private final DirectorySyncStore store;
    private final ObjectProvider<JobService> jobs;
    private final TrustedExecutionIdentityResolver operators;
    private final ActionExecutionPolicyService authorization;
    private final List<ExternalIdentityReclaimProtection> contributions;
    private final boolean protectionRequired;
    private final TransactionTemplate protectionRead;
    private final Clock clock;

    public ExternalIdentityReclaimService(ExternalIdentityService identities, UserAccountService accounts,
            EmployeeAccountService employeeAccounts, IdentityProviderService providers, ExternalLoginService logins,
            ExternalIdentityReclaimBatchDao batches, ExternalIdentityReclaimItemDao rows, DirectorySyncStore store,
            ObjectProvider<JobService> jobs, TrustedExecutionIdentityResolver operators,
            ActionExecutionPolicyService authorization, List<ExternalIdentityReclaimProtection> contributions,
            @Value("${muyun.iam.federation.reclaim.require-reference-protection:false}") boolean protectionRequired,
            PlatformTransactionManager transactions, Clock clock) {
        this.identities = identities;
        this.accounts = accounts;
        this.employeeAccounts = employeeAccounts;
        this.providers = providers;
        this.logins = logins;
        this.batches = batches;
        this.rows = rows;
        this.store = store;
        this.jobs = jobs;
        this.operators = operators;
        this.authorization = authorization;
        this.contributions = List.copyOf(contributions);
        this.protectionRequired = protectionRequired;
        this.protectionRead = new TransactionTemplate(transactions);
        this.protectionRead.setPropagationBehavior(TransactionDefinition.PROPAGATION_NESTED);
        this.clock = clock;
    }

    public record Source(String id, String title) {}
    public record Binding(String id, int version, String title, String externalUserId, String bindingSource) {}
    public record ReviewPointer(String id, String providerId, Instant createdAt, String jobRunId) {}
    public record Candidates(List<Source> sources, List<Binding> records, long total, List<ReviewPointer> recent) {}
    public record Selection(String id, Integer version) {}
    public record PreviewRequest(String providerId, List<Selection> bindings, String reason) {}
    public record Confirmation(List<String> abandonBindingIds) {}
    public record Row(String bindingId, Integer version, String userId, String decision, String reason,
                      boolean abandonmentApproved, String outcome, String outcomeReason, Instant processedAt) {}
    public record Review(String id, String providerId, String reason, Instant expiresAt, Instant confirmedAt,
                         String jobRunId, boolean canAbandon, List<Row> rows) {}

    private enum Decision { ELIGIBLE, EXCEPTION_REQUIRED, PROTECTED }
    private enum Outcome { RECLAIMED, ALREADY_RECLAIMED, PROTECTED, STALE, FAILED }
    private record Assessment(Decision decision, String reason) {}

    public Candidates candidates(String provider, int page, int size) {
        String tenant = currentTenant();
        require(RECLAIM, null);
        require(PlatformAction.QUERY.code(), null);
        if (page < 1 || size < 1 || size > 100) throw new IllegalArgumentException("Invalid reclaim candidate page");
        if (provider == null) {
            var sources = store.database.query("""
                    select distinct provider_id from iam_external_identity
                    where tenant_id = ? and deleted = false order by provider_id
                    """, tenant).stream().map(result -> (String) result.get("provider_id"))
                    .map(id -> new Source(id, providers.findUsable(id).map(IdentityProvider::getTitle).orElse(id))).toList();
            var actor = capture(tenant);
            Instant now = clock.instant();
            var recent = batches.query(Criteria.of().eq("tenantId", tenant).eq("operatorId", actor.userId())
                            .eq("operatorCreatedAt", actor.accountCreatedAt()).eq("deleted", false)
                            .andGroup(group -> group.isNotNull("confirmedAt").orGt("expiresAt", now)),
                            new PageRequest(0, 20), Sort.desc("createdAt")).stream()
                    .map(batch -> new ReviewPointer(batch.getId(), batch.getProviderId(), batch.getCreatedAt(), batch.getJobRunId()))
                    .toList();
            return new Candidates(sources, List.of(), 0, recent);
        }
        requireText(provider, 64);
        var result = identities.pageQuery(Criteria.of().eq("tenantId", tenant).eq("providerId", provider),
                PageRequest.of(page, size), Sort.desc("boundAt"), Sort.asc("id"));
        var list = result.getRecords().stream().map(binding -> new Binding(binding.getId(), binding.getVersion(),
                binding.getDisplayName(), binding.getExternalUserId(), binding.getBindingSource() == null ? null
                : binding.getBindingSource().getCode())).toList();
        return new Candidates(List.of(), list, result.getTotal(), List.of());
    }

    public Review preview(PreviewRequest request) {
        String tenant = currentTenant();
        require(RECLAIM, null);
        var operator = capture(tenant);
        if (request == null) throw new IllegalArgumentException("Reclaim review requires input");
        String provider = requireText(request.providerId(), 64);
        String reason = requireText(request.reason(), 500);
        var selections = validateSelections(request.bindings());
        return identities.inAdmissionTransaction(() -> {
            identities.lockSource(tenant, provider);
            var batch = new ExternalIdentityReclaimBatch();
            batch.setTenantId(tenant);
            batch.setProviderId(provider);
            batch.setOperatorId(operator.userId());
            batch.setOperatorTenantId(operator.accountTenantId());
            batch.setOperatorCreatedAt(operator.accountCreatedAt());
            batch.setReason(reason);
            batch.setExpiresAt(clock.instant().plus(PREVIEW_AGE));
            DirectorySyncStore.insert(batches, batch);
            for (var selection : selections) {
                require(PlatformAction.DELETE.code(), selection.id());
                var binding = identities.selectActiveRaw(selection.id());
                if (!inBatch(batch, binding) || !Objects.equals(binding.getVersion(), selection.version()))
                    throw new IllegalArgumentException("One or more selected bindings are unavailable or changed");
                var assessment = assess(binding);
                var row = new ExternalIdentityReclaimItem();
                row.setTenantId(tenant);
                row.setBatchId(batch.getId());
                row.setBindingId(binding.getId());
                row.setBindingVersion(binding.getVersion());
                row.setBindingCreatedAt(binding.getCreatedAt());
                row.setUserId(binding.getUserId());
                row.setReviewDecision(assessment.decision().name());
                row.setReviewReason(assessment.reason());
                row.setAbandonmentApproved(false);
                DirectorySyncStore.insert(rows, row);
            }
            return view(batch);
        });
    }

    public Review review(String id) {
        require(RECLAIM, null);
        var selected = ownedBatch(id);
        return identities.inAdmissionTransaction(() -> {
            identities.lockSource(selected.getTenantId(), selected.getProviderId());
            return view(ownedBatch(id));
        });
    }

    public String confirm(String id, Confirmation request, boolean withAbandonment) {
        require(RECLAIM, null);
        require(CONFIRM, null);
        if (withAbandonment) require(ABANDON, null);
        var overrides = validateOverrides(request == null ? null : request.abandonBindingIds());
        if (withAbandonment != !overrides.isEmpty()) throw new IllegalArgumentException("Invalid abandonment confirmation");
        var selected = ownedBatch(id);
        return identities.inAdmissionTransaction(() -> {
            identities.lockSource(selected.getTenantId(), selected.getProviderId());
            var batch = ownedBatch(id);
            var items = items(batch);
            if (batch.getJobRunId() != null) {
                var accepted = items.stream().filter(item -> Boolean.TRUE.equals(item.getAbandonmentApproved()))
                        .map(ExternalIdentityReclaimItem::getBindingId).collect(java.util.stream.Collectors.toSet());
                if (!accepted.equals(overrides)) throw new IllegalArgumentException("Reclaim confirmation changed");
                return batch.getJobRunId();
            }
            var eligibleOverrides = items.stream().filter(item -> Decision.EXCEPTION_REQUIRED.name().equals(item.getReviewDecision()))
                    .map(ExternalIdentityReclaimItem::getBindingId).collect(java.util.stream.Collectors.toSet());
            if (!eligibleOverrides.containsAll(overrides))
                throw new IllegalArgumentException("Abandonment requires a reviewed eligible binding");
            for (var item : items) {
                String bindingId = item.getBindingId();
                require(PlatformAction.DELETE.code(), bindingId);
                boolean abandoned = overrides.contains(bindingId);
                item.setAbandonmentApproved(abandoned);
                // A row excluded at preview can never become eligible merely because its protection later disappears.
                if (Decision.PROTECTED.name().equals(item.getReviewDecision())
                        || Decision.EXCEPTION_REQUIRED.name().equals(item.getReviewDecision()) && !abandoned) {
                    record(item, Outcome.PROTECTED, item.getReviewReason());
                } else {
                    checkCurrent(batch, item);
                    DirectorySyncStore.save(rows, item);
                }
            }
            var job = jobs.getObject().enqueue(ExternalIdentityReclaimJob.TYPE, batch.getTenantId(),
                    Map.of("batchId", id, "tenantId", batch.getTenantId(), "providerId", batch.getProviderId()), id);
            batch.setJobRunId(job.getId());
            batch.setConfirmedAt(clock.instant());
            DirectorySyncStore.save(batches, batch);
            return job.getId();
        });
    }

    JobResult execute(JobContext context) {
        var batch = jobBatch(context);
        var items = items(batch);
        int processed = 0;
        for (var item : items) {
            if (item.getOutcome() == null) executeItem(context, batch, item);
            context.progress(++processed * 100 / items.size());
        }
        var statistics = new LinkedHashMap<String, Long>();
        for (Outcome outcome : Outcome.values()) statistics.put(outcome.name(), 0L);
        for (var item : items(batch)) statistics.compute(item.getOutcome(), (ignored, value) -> value + 1);
        boolean partial = statistics.get(Outcome.FAILED.name()) > 0
                || statistics.get(Outcome.STALE.name()) > 0 || statistics.get(Outcome.PROTECTED.name()) > 0;
        return new JobResult(partial ? "EXTERNAL_IDENTITY_RECLAIM_PARTIAL" : "EXTERNAL_IDENTITY_RECLAIM_COMPLETED",
                statistics, partial);
    }

    private void executeItem(JobContext context, ExternalIdentityReclaimBatch batch, ExternalIdentityReclaimItem selected) {
        String itemId = selected.getId();
        try {
            context.transaction(() -> identities.lockSource(batch.getTenantId(), batch.getProviderId()), () -> {
                var item = requireItem(batch, itemId);
                if (item.getOutcome() != null) return null;
                if (!reclaimAsOperator(batch, item)) record(item, Outcome.PROTECTED, "PERMISSION_WITHDRAWN");
                return null;
            });
        } catch (JobFailure control) {
            throw control;
        } catch (OptimisticLockException changed) {
            logRollback(context, batch, selected, changed);
            reportFailure(context, batch, itemId, Outcome.STALE, "BINDING_CHANGED");
        } catch (RuntimeException failed) {
            logRollback(context, batch, selected, failed);
            reportFailure(context, batch, itemId, Outcome.FAILED, "ROW_ROLLED_BACK");
        }
    }

    private static void logRollback(JobContext context, ExternalIdentityReclaimBatch batch,
                                    ExternalIdentityReclaimItem item, RuntimeException exception) {
        var cause = NestedExceptionUtils.getMostSpecificCause(exception);
        var frames = cause.getStackTrace();
        String sqlState = cause instanceof SQLException sql && sql.getSQLState() != null
                && sql.getSQLState().matches("[A-Z0-9]{5}") ? sql.getSQLState() : null;
        // Database and host exception messages may contain query parameters or personal data.
        log.warn("External identity reclaim row rolled back: batchId={}, bindingId={}, jobRunId={}, traceId={}, "
                        + "exception={}, cause={}, sqlState={}, location={}",
                batch.getId(), item.getBindingId(), context.runId(), RequestTraceContext.currentTraceId().orElse(null),
                exception.getClass().getName(), cause.getClass().getName(), sqlState, frames.length == 0 ? null : frames[0]);
    }

    private boolean reclaimAsOperator(ExternalIdentityReclaimBatch batch, ExternalIdentityReclaimItem item) {
        var operator = operators.resolve(operatorOf(batch), MODULE, RECLAIM).orElse(null);
        if (operator == null || operator.actingContext() != null) return false;
        try (var actor = CurrentUserContext.use(operator.user()); var tenant = TenantContext.use(batch.getTenantId())) {
            ActionExecutionContext delete;
            try {
                require(RECLAIM, null);
                require(CONFIRM, null);
                if (Boolean.TRUE.equals(item.getAbandonmentApproved())) require(ABANDON, null);
                delete = require(PlatformAction.DELETE.code(), item.getBindingId());
            } catch (PlatformAccessDeniedException revoked) {
                return false;
            }
            lockAccount(batch.getTenantId(), item.getUserId());
            var binding = checkCurrent(batch, item);
            if (binding == null) {
                DirectorySyncStore.save(rows, item);
                return true;
            }
            try (var action = ActionExecutionContextHolder.use(delete)) {
                if (identities.delete(binding.getId(), item.getBindingVersion()) != 1)
                    throw new OptimisticLockException("External identity binding changed");
            }
            record(item, Outcome.RECLAIMED,
                    Boolean.TRUE.equals(item.getAbandonmentApproved()) ? "ABANDONMENT_APPROVED" : "UNBOUND");
            return true;
        }
    }

    private void reportFailure(JobContext context, ExternalIdentityReclaimBatch batch, String itemId, Outcome outcome, String reason) {
        context.transaction(() -> identities.lockSource(batch.getTenantId(), batch.getProviderId()), () -> {
            var item = requireItem(batch, itemId);
            if (item.getOutcome() == null) record(item, outcome, reason);
            return null;
        });
    }

    /** The source lock serializes federation writes. The account row fences password/session admission
     * and other reclaim batches for the same local account. Follow federation's employee-before-account order. */
    private void lockAccount(String tenant, String userId) {
        store.database.query("""
                select e.id from iam_employee e join iam_employee_account a on a.employee_id = e.id and a.tenant_id = e.tenant_id
                where a.tenant_id = ? and a.user_id = ? and a.deleted = false for update of e
                """, tenant, userId);
        store.database.query("select id from iam_user where tenant_id = ? and id = ? for update", tenant, userId);
    }

    private ExternalIdentity checkCurrent(ExternalIdentityReclaimBatch batch, ExternalIdentityReclaimItem item) {
        var binding = identities.selectActiveRaw(item.getBindingId());
        if (binding == null) {
            setOutcome(item, Outcome.ALREADY_RECLAIMED, "BINDING_GONE");
        } else if (!inBatch(batch, binding) || !item.getUserId().equals(binding.getUserId())
                || !Objects.equals(item.getBindingCreatedAt(), binding.getCreatedAt())) {
            setOutcome(item, Outcome.STALE, "BINDING_CHANGED");
        } else {
            var assessment = assess(binding);
            if (assessment.decision() == Decision.PROTECTED
                    || assessment.decision() == Decision.EXCEPTION_REQUIRED && !Boolean.TRUE.equals(item.getAbandonmentApproved())) {
                setOutcome(item, Outcome.PROTECTED, assessment.reason());
            } else if (!Objects.equals(item.getBindingVersion(), binding.getVersion())) {
                setOutcome(item, Outcome.STALE, "BINDING_CHANGED");
            } else {
                return binding;
            }
        }
        return null;
    }

    private Assessment assess(ExternalIdentity binding) {
        String tenant = binding.getTenantId();
        var account = accounts.selectActiveRaw(binding.getUserId());
        if (account == null || !tenant.equals(account.getTenantId())) return protectedBy("ACCOUNT_UNAVAILABLE");
        Instant now = clock.instant();
        if (!store.database.query("""
                select 1 from iam_user_session where tenant_id = ? and user_id = ? and deleted = false
                  and revoked_at is null and expires_at > ? and max_expires_at > ? limit 1
                """, tenant, binding.getUserId(), now, now).isEmpty()) return protectedBy("ACTIVE_SESSION");
        String reference = referenceProtection(binding);
        if (reference != null) return protectedBy(reference);
        if (binding.getLastAuthenticatedAt() != null || account.getLastLoginAt() != null)
            return protectedBy("LOGIN_HISTORY");
        boolean alternative = Boolean.TRUE.equals(account.getEnabled())
                && (accounts.hasLocalPassword(account) || identities.bindingsOfUser(binding.getUserId()).stream()
                    .filter(other -> !binding.getId().equals(other.getId()))
                    .anyMatch(other -> logins.isAvailableForSignIn(other, now)));
        if (alternative) return new Assessment(Decision.ELIGIBLE, "ALTERNATIVE_SIGN_IN");
        return binding.getBindingSource() == ExternalIdentityBindingSource.DIRECTORY_SYNC
                ? new Assessment(Decision.EXCEPTION_REQUIRED, "LAST_SIGN_IN_METHOD") : protectedBy("LAST_SIGN_IN_METHOD");
    }

    private String referenceProtection(ExternalIdentity binding) {
        if (contributions.isEmpty()) return protectionRequired ? "REFERENCE_CHECK_UNAVAILABLE" : null;
        var subject = new ExternalIdentityReclaimProtection.Subject(binding.getTenantId(), binding.getProviderId(),
                binding.getId(), binding.getUserId(), employeeAccounts.employeeIdOfUser(binding.getUserId()));
        for (var contribution : contributions) {
            ExternalIdentityReclaimProtection.Decision decision;
            try {
                // A failed host query must not poison the transaction that records the protected outcome.
                decision = protectionRead.execute(status -> contribution.evaluate(subject));
            } catch (RuntimeException unavailable) {
                return "REFERENCE_CHECK_UNAVAILABLE";
            }
            if (decision == ExternalIdentityReclaimProtection.Decision.PROTECT) return "BUSINESS_REFERENCE";
            if (decision != ExternalIdentityReclaimProtection.Decision.ALLOW) return "REFERENCE_CHECK_UNAVAILABLE";
        }
        return null;
    }

    private static Assessment protectedBy(String reason) { return new Assessment(Decision.PROTECTED, reason); }

    private ActionExecutionContext require(String code, String bindingId) {
        var action = ActionExecutionContext.ofActionCode(MODULE, code,
                bindingId == null ? Set.of() : Set.of(bindingId), CurrentUserContext.currentUser());
        return action.withAuthorizationResult(authorization.authorize(action));
    }

    private TrustedExecutionIdentityResolver.Reference capture(String tenant) {
        var reference = operators.capture(MODULE, RECLAIM).orElseThrow(ExternalIdentityReclaimService::denied);
        if (reference.delegation() != null || reference.accountTenantId() != null && !tenant.equals(reference.accountTenantId()))
            throw denied();
        return reference;
    }

    private static TrustedExecutionIdentityResolver.Reference operatorOf(ExternalIdentityReclaimBatch batch) {
        return new TrustedExecutionIdentityResolver.Reference(batch.getOperatorId(), batch.getOperatorTenantId(),
                batch.getOperatorCreatedAt(), null);
    }

    private String currentTenant() {
        String tenant = TenantContext.currentTenantId().orElseThrow(ExternalIdentityReclaimService::denied);
        identities.verifyActiveTenant(tenant);
        return tenant;
    }

    private ExternalIdentityReclaimBatch ownedBatch(String id) {
        String tenant = currentTenant();
        var operator = capture(tenant);
        var batch = batches.findById(requireText(id, 32));
        if (batch == null || !tenant.equals(batch.getTenantId()) || Boolean.TRUE.equals(batch.getDeleted())
                || !operatorOf(batch).equals(operator)
                || batch.getConfirmedAt() == null && !clock.instant().isBefore(batch.getExpiresAt())) {
            throw new PlatformException("RECLAIM_PREVIEW_UNAVAILABLE", 410,
                    "The reclaim preview has expired or is unavailable. Select the bindings and preview again.");
        }
        return batch;
    }

    private ExternalIdentityReclaimBatch jobBatch(JobContext context) {
        var batch = batches.findById((String) context.parameters().get("batchId"));
        if (!"QUEUE".equals(context.triggerType()) || batch == null || Boolean.TRUE.equals(batch.getDeleted())
                || !context.runId().equals(batch.getJobRunId()) || !Objects.equals(context.tenantId(), batch.getTenantId())
                || !Objects.equals(context.parameters().get("providerId"), batch.getProviderId())
                || !Objects.equals(context.parameters().get("tenantId"), batch.getTenantId()))
            throw new JobFailure("RECLAIM_BATCH_UNAVAILABLE", false);
        return batch;
    }

    private static boolean inBatch(ExternalIdentityReclaimBatch batch, ExternalIdentity binding) {
        return binding != null && batch.getTenantId().equals(binding.getTenantId())
                && batch.getProviderId().equals(binding.getProviderId());
    }

    private List<ExternalIdentityReclaimItem> items(ExternalIdentityReclaimBatch batch) {
        return rows.query(Criteria.of().eq("tenantId", batch.getTenantId()).eq("batchId", batch.getId())
                .eq("deleted", false), ALL_ITEMS, Sort.asc("bindingId"));
    }

    private ExternalIdentityReclaimItem requireItem(ExternalIdentityReclaimBatch batch, String id) {
        var item = rows.findById(id);
        if (item == null || !batch.getId().equals(item.getBatchId()) || !batch.getTenantId().equals(item.getTenantId()))
            throw new JobFailure("RECLAIM_ITEM_UNAVAILABLE", false);
        return item;
    }

    private Review view(ExternalIdentityReclaimBatch batch) {
        boolean canAbandon;
        try { require(ABANDON, null); canAbandon = true; }
        catch (PlatformAccessDeniedException denied) { canAbandon = false; }
        return new Review(batch.getId(), batch.getProviderId(), batch.getReason(), batch.getExpiresAt(), batch.getConfirmedAt(),
                batch.getJobRunId(), canAbandon, items(batch).stream()
                .map(item -> new Row(item.getBindingId(), item.getBindingVersion(), item.getUserId(),
                        item.getReviewDecision(), item.getReviewReason(), Boolean.TRUE.equals(item.getAbandonmentApproved()),
                        item.getOutcome(), item.getOutcomeReason(), item.getProcessedAt())).toList());
    }

    private void record(ExternalIdentityReclaimItem item, Outcome outcome, String reason) {
        setOutcome(item, outcome, reason);
        DirectorySyncStore.save(rows, item);
    }

    private void setOutcome(ExternalIdentityReclaimItem item, Outcome outcome, String reason) {
        item.setOutcome(outcome.name());
        item.setOutcomeReason(reason);
        item.setProcessedAt(clock.instant());
    }

    private static List<Selection> validateSelections(List<Selection> items) {
        if (items == null || items.isEmpty() || items.size() > MAX_ITEMS)
            throw new IllegalArgumentException("Select between 1 and " + MAX_ITEMS + " bindings");
        var ids = new HashSet<String>();
        for (var item : items) {
            if (item == null || item.version() == null || item.version() < 0 || !ids.add(requireText(item.id(), 32)))
                throw new IllegalArgumentException("Invalid or duplicate binding selection");
        }
        return items;
    }

    private static Set<String> validateOverrides(List<String> ids) {
        if (ids == null || ids.isEmpty()) return Set.of();
        if (ids.size() > MAX_ITEMS) throw new IllegalArgumentException("Invalid abandonment selection");
        var unique = new HashSet<String>();
        for (String id : ids) {
            if (!unique.add(requireText(id, 32))) throw new IllegalArgumentException("Duplicate abandonment selection");
        }
        return Set.copyOf(unique);
    }

    private static String requireText(String value, int length) {
        if (value == null || value.isBlank() || value.length() > length)
            throw new IllegalArgumentException("Required reclaim input is missing or too long");
        return value.trim();
    }

    private static PlatformAccessDeniedException denied() {
        return new PlatformAccessDeniedException("External identity reclaim is unavailable to the current operator");
    }
}
