package net.ximatai.muyun.spring.iam.federation;

import net.ximatai.muyun.database.core.orm.Criteria;
import net.ximatai.muyun.database.core.orm.PageRequest;
import net.ximatai.muyun.database.core.orm.Sort;
import net.ximatai.muyun.spring.ability.EnableAbility;
import net.ximatai.muyun.spring.ability.SortAbility;
import net.ximatai.muyun.spring.ability.TenantActiveScopedService;
import net.ximatai.muyun.spring.ability.query.QueryAbility;
import net.ximatai.muyun.spring.ability.query.QueryDescriptor;
import net.ximatai.muyun.spring.ability.query.QueryDescriptors;
import net.ximatai.muyun.spring.ability.reference.ReferenceAbility;
import net.ximatai.muyun.spring.common.tenant.ActiveTenantVerifier;
import net.ximatai.muyun.spring.common.tenant.TenantContext;
import net.ximatai.muyun.spring.platform.job.JobService;

import org.springframework.stereotype.Service;

import net.ximatai.muyun.spring.common.exception.PlatformAccessDeniedException;
import net.ximatai.muyun.spring.common.identity.CurrentUserContext;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.function.Supplier;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

/** Tenant-level acceptance of identity providers. */
@Service
@ConditionalOnExternalIdentityFederation
public class TenantIdentityPolicyService extends TenantActiveScopedService<TenantIdentityPolicy> implements
        EnableAbility<TenantIdentityPolicy>,
        SortAbility<TenantIdentityPolicy>,
        ReferenceAbility<TenantIdentityPolicy>,
        QueryAbility<TenantIdentityPolicy> {
    public static final String MODULE_ALIAS = "iam.tenant_identity_policy";

    private final IdentityProviderService identityProviderService;
    private final DirectorySyncConfiguration directory;
    private final JobService jobs;

    public TenantIdentityPolicyService(
            TenantIdentityPolicyDao dao,
            ActiveTenantVerifier activeTenantVerifier,
            IdentityProviderService identityProviderService,
            DirectorySyncConfiguration directory,
            JobService jobs) {
        super(MODULE_ALIAS, TenantIdentityPolicy.class, dao, activeTenantVerifier);
        this.identityProviderService =
                Objects.requireNonNull(identityProviderService, "identityProviderService");
        this.directory = Objects.requireNonNull(directory);
        this.jobs = Objects.requireNonNull(jobs);
    }

    @Override
    public void normalizeBeforeMutation(TenantIdentityPolicy policy) {
        // The record title follows the provider so lists and references read naturally.
        policy.setTitle(identityProviderService.findUsable(policy.getProviderId())
                .map(IdentityProvider::getTitle)
                .orElse(policy.getProviderId()));
    }

    @Override
    public QueryDescriptor queryDescriptor() {
        return QueryDescriptors.fromModel(MODULE_ALIAS, TenantIdentityPolicy.class,
                List.of("id", "providerId", "loginEnabled", "bindingEnabled", "provisioningMode", "enabled",
                        "sortOrder", "createdAt", "updatedAt"),
                Sort.asc("sortOrder"));
    }

    @Override
    public void beforeInsert(TenantIdentityPolicy policy) {
        requireSupportedProvisioning(policy);
        directory.maintain(policy, null);
    }

    @Override
    public void beforeUpdate(TenantIdentityPolicy policy, TenantIdentityPolicy existing) {
        requireSupportedProvisioning(policy);
        directory.maintain(policy, existing);
    }

    @Override public String insert(TenantIdentityPolicy policy) {
        directory.prepare(policy);
        return super.insert(policy);
    }
    @Override public int update(TenantIdentityPolicy policy) {
        var retained = selectActiveRaw(policy.getId());
        if (!directory.requiresInitialization(policy, retained)
                && (retained == null
                    || !Objects.equals(retained.getSyncRoots(), policy.getSyncRoots())
                    || !Objects.equals(retained.getProviderId(), policy.getProviderId())
                    || !Objects.equals(retained.getSyncScopeConfirmed(), policy.getSyncScopeConfirmed())))
            directory.prepare(policy);
        return super.update(policy);
    }
    @Override public void beforeDelete(String id) {
        var policy = selectActiveRaw(id);
        if (policy != null) directory.deletePlan(policy);
    }
    public record InitializationState(String policyId, boolean initialized,
                                      List<DirectorySyncConfiguration.InitializationOption> departments,
                                      String scopeId, String jobId,
                                      DirectorySyncConfiguration.InitializationSelection selection) {}
    public record InitializationRequest(String providerId, String departmentId, String organizationId,
                                        String positionId, String roleId) {}

    public List<DirectorySyncConfiguration.InitializationOption> initializationProviders(String tenantId) {
        return inInitializationTenant(tenantId, () -> {
            try (var ignored = TenantContext.system("list initialization identity providers")) {
                return directory.initializationProviders();
            }
        });
    }

    public InitializationState initializationState(String tenantId, String providerId) {
        return inInitializationTenant(tenantId, () -> {
            var provider = directory.initializationProvider(providerId);
            var policy = initializationPolicy(tenantId, provider.id());
            if (policy == null) return new InitializationState(null, false, List.of(), null, null, null);
            if (policy.getSyncScopeId() != null)
                return new InitializationState(policy.getId(), true, List.of(), null,
                        directory.initializationReceipt(policy), null);
            if (!Boolean.TRUE.equals(policy.getEnabled()))
                throw new IllegalArgumentException("Directory initialization policy is disabled");
            var grant = policy.getInitializationGrant();
            var departments = directory.initializationDepartments(grant, provider);
            return inMutationTransaction(() -> {
                lockInitialization(tenantId, provider.id());
                var current = initializationPolicy(tenantId, provider.id());
                if (current == null || !Boolean.TRUE.equals(current.getEnabled())
                        || !Objects.equals(grant, current.getInitializationGrant()) || current.getSyncScopeId() != null)
                    throw new IllegalArgumentException("Directory initialization configuration changed");
                identityProviderService.requireDirectoryAuthority(tenantId, provider);
                var draft = directory.pendingInitialization(current);
                return new InitializationState(current.getId(), false, departments,
                        draft == null ? null : draft.getId(), draft == null ? null : draft.getInitializationJobId(),
                        draft == null ? null : directory.initializationSelection(draft, departments));
            });
        });
    }

    /** Explicit system administrator approval. Ordinary policy CRUD cannot change this grant. */
    public void grantInitializationRoots(String tenantId, String providerId, List<String> departmentIds) {
        inInitializationTenant(tenantId, () -> {
            var provider = directory.initializationProvider(providerId);
            var prepared = directory.prepareInitializationGrant(provider, departmentIds);
            var grant = prepared.roots().isEmpty() ? null : DirectorySyncStore.encode(prepared);
            return inMutationTransaction(() -> {
                lockInitialization(tenantId, provider.id());
                var policy = initializationPolicy(tenantId, provider.id());
                if (policy == null) {
                    if (grant == null) return null;
                    policy = new TenantIdentityPolicy();
                    policy.setProviderId(provider.id());
                    policy.setTenantId(tenantId);
                    policy.setLoginEnabled(false);
                    policy.setBindingEnabled(false);
                    insert(policy);
                }
                identityProviderService.requireDirectoryAuthority(tenantId, provider);
                if (Objects.equals(grant, policy.getInitializationGrant())) return null;
                requireAvailableInitialization(policy);
                if (directory.initializationInProgress(directory.pendingInitialization(policy)))
                    throw new IllegalArgumentException("Directory initialization is already running");
                policy.setInitializationGrant(grant);
                policy.setPendingSyncScopeId(null);
                directory.saveInitializationPolicy(policy);
                return null;
            });
        });
    }

    public String stageInitialization(String tenantId, InitializationRequest request) {
        return inInitializationTenant(tenantId, () -> {
            if (request == null || request.departmentId() == null || request.organizationId() == null
                    || request.positionId() == null || request.roleId() == null)
                throw new IllegalArgumentException("Initialization department, organization, position and role are required");
            var provider = directory.initializationProvider(request.providerId());
            var current = initializationPolicy(tenantId, provider.id());
            String grant = current == null ? null : current.getInitializationGrant();
            directory.requireGrantedRoot(grant, provider, request.departmentId());
            return inMutationTransaction(() -> {
                lockInitialization(tenantId, provider.id());
                var policy = initializationPolicy(tenantId, provider.id());
                requireAvailableInitialization(policy);
                if (!Objects.equals(grant, policy.getInitializationGrant()))
                    throw new IllegalArgumentException("Directory initialization authorization changed");
                identityProviderService.requireDirectoryAuthority(tenantId, provider);
                var root = new DirectorySyncConfiguration.Root(request.departmentId(), request.organizationId());
                directory.validateInitializationTargets(tenantId, root, request.positionId(), request.roleId());
                directory.stageInitialization(policy, root, request.positionId(), request.roleId());
                return policy.getId();
            });
        });
    }

    public DirectorySyncConfiguration.InitializationOptions initializationTargets(
            String tenantId, String target, String organizationId, String keyword, int page, int size) {
        return inInitializationTenant(tenantId,
                () -> directory.initializationTargets(tenantId, target, organizationId, keyword, page, size));
    }

    public void cancelInitialization(String tenantId, String policyId, String scopeId) {
        inInitializationTenant(tenantId, () -> inMutationTransaction(() -> {
            var policy = selectActiveRaw(policyId);
            if (policy == null) throw new IllegalArgumentException("Directory initialization unavailable");
            lockInitialization(tenantId, policy.getProviderId());
            policy = selectActiveRaw(policyId);
            requireAvailableInitialization(policy);
            var draft = directory.pendingInitialization(policy);
            if (draft == null || !Objects.equals(draft.getId(), scopeId))
                throw new IllegalArgumentException("Directory initialization proposal changed");
            if (directory.initializationInProgress(draft))
                throw new IllegalArgumentException("Cancel the initialization job before discarding the proposal");
            policy.setPendingSyncScopeId(null);
            directory.saveInitializationPolicy(policy);
            return null;
        }));
    }

    private <T> T inInitializationTenant(String tenantId, Supplier<T> action) {
        requireInitializationAdministrator();
        if (TenantContext.currentTenantId().filter(contextTenant -> !contextTenant.equals(tenantId)).isPresent())
            throw new PlatformAccessDeniedException("Initialization request does not match the target tenant");
        verifyActiveTenant(tenantId);
        try (var ignored = TenantContext.use(tenantId)) {
            return action.get();
        }
    }

    private static void requireInitializationAdministrator() {
        if (!CurrentUserContext.isSystem())
            throw new PlatformAccessDeniedException("Directory initialization requires a platform administrator");
    }

    private TenantIdentityPolicy initializationPolicy(String tenantId, String providerId) {
        return findOne(Criteria.of().eq("tenantId", tenantId).eq("providerId", providerId));
    }

    private void lockInitialization(String tenantId, String providerId) {
        directory.lock(tenantId, providerId);
    }

    private void requireAvailableInitialization(TenantIdentityPolicy policy) {
        if (policy == null || !Boolean.TRUE.equals(policy.getEnabled()) || policy.getSyncScopeId() != null
                || policy.getPendingSyncScopeId() != null && directory.pendingInitialization(policy) == null)
            throw new IllegalArgumentException("Directory initialization unavailable for this policy");
    }

    /** Shared trusted entry for both operator actions; jobs always run as tenant SYSTEM. */
    public String synchronize(String id, boolean preview) {
        return inMutationTransaction(() -> {
            var policy = selectActiveRaw(id);
            if (policy == null || !Boolean.TRUE.equals(policy.getEnabled())) throw new IllegalArgumentException("Directory policy unavailable");
            directory.lock(policy);
            policy = selectActiveRaw(id);
            if (policy == null || !Boolean.TRUE.equals(policy.getEnabled())) throw new IllegalArgumentException("Directory policy unavailable");
            if (preview) {
                if (directory.pendingInitialization(policy) != null) requireInitializationAdministrator();
                directory.startScopePreview(policy);
            } else if (policy.getSyncScopeId() == null) {
                throw new IllegalArgumentException("No active directory scope");
            }
            String mode = preview ? (policy.getPendingSyncScopeId() == null ? "PREVIEW" : "SCOPE_PREVIEW") : "SYNC";
            String scope = "SCOPE_PREVIEW".equals(mode) ? policy.getPendingSyncScopeId() : policy.getSyncScopeId();
            String deduplicationKey = policy.getId() + ":" + mode + ":" + scope;
            var input = new LinkedHashMap<>(DirectorySyncConfiguration.input(policy, mode));
            if (preview && directory.pendingInitialization(policy) != null) input.put("initializationPreview", true);
            return jobs.enqueue(DirectorySyncJob.TYPE, policy.getTenantId(), input, deduplicationKey).getId();
        });
    }

    /** Returns the reviewed immutable proposal and its persisted impact summary. */
    public Map<String, Object> scopeImpact(String id) {
        var policy = select(id);
        if (policy == null) throw new IllegalArgumentException("Directory policy unavailable");
        if (directory.pendingInitialization(policy) != null) requireInitializationAdministrator();
        return directory.impactReport(policy);
    }

    /** Confirmation is a separate permissioned management action bound to the reviewed revision. */
    public String confirmScope(String id, String scopeId, String reportRunId) {
        return inMutationTransaction(() -> {
            var policy = selectActiveRaw(id);
            if (policy == null || !Boolean.TRUE.equals(policy.getEnabled()))
                throw new IllegalArgumentException("Directory policy unavailable");
            // Acquire the topic lock before reading again: a save/preview may have won the race.
            directory.lock(policy);
            policy = selectActiveRaw(id);
            if (policy == null || !Boolean.TRUE.equals(policy.getEnabled())) throw new IllegalArgumentException("Directory policy unavailable");
            var initialization = directory.initializationForConfirmation(policy, scopeId);
            if (initialization != null) {
                requireInitializationAdministrator();
                if (!Objects.equals(reportRunId, initialization.getReportRunId()) || reportRunId == null)
                    throw new IllegalArgumentException("Directory initialization preview changed");
                if (initialization.getInitializationJobId() != null) return initialization.getInitializationJobId();
                var report = directory.initializationPreview(policy, initialization, reportRunId);
                var provider = directory.initializationProvider(policy.getProviderId());
                identityProviderService.requireDirectoryAuthority(policy.getTenantId(), provider);
                if (!Objects.equals(report.getAuthorityFingerprint(), provider.authorityFingerprint()))
                    throw new IllegalArgumentException("Directory provider changed after preview");
                verifyActiveTenant(policy.getTenantId());
                try (var ignored = TenantContext.use(policy.getTenantId())) {
                    directory.validateInitializationTargets(policy.getTenantId(),
                            DirectorySyncConfiguration.roots(initialization.getRoots()).getFirst(),
                            initialization.getPositionId(), initialization.getRoleId());
                }
                var input = new LinkedHashMap<>(DirectorySyncConfiguration.input(policy, "SYNC", scopeId));
                input.put("initializationPreviewId", reportRunId);
                String jobId = jobs.enqueue(DirectorySyncJob.TYPE, policy.getTenantId(), input,
                        policy.getId() + ":INITIALIZATION:" + scopeId).getId();
                directory.rememberInitializationJob(initialization, jobId);
                return jobId;
            }
            directory.confirmScope(policy, scopeId, reportRunId);
            DirectorySyncStore.save((TenantIdentityPolicyDao) getDao(), policy);
            // Confirmation authorizes applying the proposal, including an empty scope with no plan.
            return jobs.enqueue(DirectorySyncJob.TYPE, policy.getTenantId(),
                    DirectorySyncConfiguration.input(policy, "SYNC"),
                    policy.getId() + ":SYNC:" + policy.getSyncScopeId()).getId();
        });
    }

    /** Enabled policies of a tenant, read in that tenant's scope for the public sign-in entry. */
    public List<TenantIdentityPolicy> enabledPolicies(String tenantId) {
        try (TenantContext.Scope ignored = TenantContext.use(tenantId)) {
            return list(Criteria.of().eq("enabled", true), new PageRequest(0, 100));
        }
    }

    public Optional<TenantIdentityPolicy> enabledPolicy(String tenantId, String providerId) {
        try (TenantContext.Scope ignored = TenantContext.use(tenantId)) {
            return Optional.ofNullable(findOne(Criteria.of().eq("providerId", providerId).eq("enabled", true)));
        }
    }

    private static void requireSupportedProvisioning(TenantIdentityPolicy policy) {
        if (policy.getSyncExpression() == null || policy.getSyncExpression().isBlank())
            policy.setSyncExpression("0 0 0 * * *");
        if (policy.getSourceStatusMaxAgeSeconds() == null) policy.setSourceStatusMaxAgeSeconds(259200);
        if (policy.getSourceStatusMaxAgeSeconds() < 60 || policy.getSourceStatusMaxAgeSeconds() > 2592000)
            throw new IllegalArgumentException("Source status maximum age must be between 60 seconds and 30 days");
        if (policy.getAdmissionRoots() != null && !policy.getAdmissionRoots().isBlank()) {
            var roots = DirectorySyncStore.decode(policy.getAdmissionRoots(), String[].class);
            if (roots.length > 100 || java.util.Arrays.stream(roots).anyMatch(id -> id == null || id.isBlank()))
                throw new IllegalArgumentException("At most 100 nonempty admission roots");
        }
    }
}
