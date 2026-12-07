package net.ximatai.muyun.spring.iam.federation;

import net.ximatai.muyun.database.core.orm.Criteria;
import net.ximatai.muyun.database.core.orm.PageRequest;
import net.ximatai.muyun.database.core.orm.Sort;
import net.ximatai.muyun.spring.ability.EnableAbility;
import net.ximatai.muyun.spring.ability.OptimisticLockException;
import net.ximatai.muyun.spring.ability.SortAbility;
import net.ximatai.muyun.spring.ability.TenantActiveScopedService;
import net.ximatai.muyun.spring.ability.query.QueryAbility;
import net.ximatai.muyun.spring.ability.query.QueryDescriptor;
import net.ximatai.muyun.spring.ability.query.QueryDescriptors;
import net.ximatai.muyun.spring.ability.reference.ReferenceAbility;
import net.ximatai.muyun.spring.common.tenant.ActiveTenantVerifier;
import net.ximatai.muyun.spring.common.tenant.TenantContext;
import net.ximatai.muyun.spring.common.platform.RecordActionAvailabilityContributor;
import net.ximatai.muyun.spring.common.platform.RecordActionAvailabilityDecision;
import net.ximatai.muyun.spring.common.i18n.TextReference;
import net.ximatai.muyun.spring.platform.job.JobService;
import net.ximatai.muyun.spring.platform.job.JobSchedule;
import java.time.Instant;

import org.springframework.stereotype.Service;

import net.ximatai.muyun.spring.common.exception.PlatformAccessDeniedException;
import net.ximatai.muyun.spring.common.identity.CurrentUserContext;
import java.util.LinkedHashMap;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashSet;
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
        QueryAbility<TenantIdentityPolicy>, RecordActionAvailabilityContributor {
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

    public record ImportedSettingsChange(Integer version, Boolean loginEnabled, Boolean syncEnabled, String expression) {}

    public DirectorySyncConfiguration.ImportedPolicySettings importedSettings(String id) {
        var policy = select(id);
        var scope = requireImportedPolicy(policy);
        return directory.importedPolicySettings(policy, scope);
    }

    public DirectorySyncConfiguration.ImportedPolicySettings updateImportedSettings(String id, ImportedSettingsChange change) {
        var policy = select(id);
        requireImportedPolicy(policy);
        if (change == null || change.version() == null || change.loginEnabled() == null || change.syncEnabled() == null)
            throw new IllegalArgumentException("Version, sign-in and schedule settings are required");
        if (!Objects.equals(policy.getVersion(), change.version()))
            throw new OptimisticLockException("Directory policy changed");
        policy.setLoginEnabled(change.loginEnabled());
        policy.setSyncEnabled(change.syncEnabled());
        policy.setSyncExpression(change.expression());
        if (change.syncEnabled() || change.expression() != null && !change.expression().isBlank())
            JobSchedule.cron(policy.getSyncExpression(), policy.getSyncZoneId());
        update(policy);
        return importedSettings(id);
    }

    public Map<String, Instant> previewImportedSchedule(String id, String expression) {
        var policy = select(id);
        requireImportedPolicy(policy);
        return Map.of("nextRun", JobSchedule.cron(expression, policy.getSyncZoneId()).next(Instant.now()));
    }

    private DirectorySyncScope requireImportedPolicy(TenantIdentityPolicy policy) {
        var scope = policy == null ? null : directory.activeImportedInitialization(policy);
        if (scope == null || !Boolean.TRUE.equals(policy.getEnabled()))
            throw new PlatformAccessDeniedException("Imported directory policy is unavailable");
        return scope;
    }

    @Override
    public Optional<RecordActionAvailabilityDecision> availability(String moduleAlias, String actionCode, String recordId) {
        if (!MODULE_ALIAS.equals(moduleAlias) || !"viewImportedSettings".equals(actionCode)) return Optional.empty();
        var policy = selectActiveRaw(recordId);
        if (policy != null && Boolean.TRUE.equals(policy.getEnabled())
                && directory.activeImportedInitialization(policy) != null) return Optional.empty();
        return Optional.of(RecordActionAvailabilityDecision.unavailableText(TextReference.code(
                "platform.imported-policy.no-scope", "当前身份源尚未确认组织映射开户方案。")));
    }
    public record InitializationState(String policyId, boolean initialized,
                                      List<DirectorySyncConfiguration.InitializationOption> departments,
                                      String scopeId, String jobId,
                                      DirectorySyncConfiguration.InitializationSelection selection,
                                      boolean imported, ImportedInitializationRequest importedRequest, boolean discardable,
                                      String completedJobId, List<String> activeRootIds, String previewJobId) {}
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
            if (policy == null) return new InitializationState(null, false, List.of(), null, null, null, false, null, false, null, List.of(), null);
            var activeImported = directory.activeImportedInitialization(policy);
            if (policy.getSyncScopeId() != null && activeImported == null)
                return new InitializationState(policy.getId(), true, List.of(), null,
                        directory.initializationReceipt(policy), null, false, null, false, null, List.of(), null);
            if (!Boolean.TRUE.equals(policy.getEnabled()))
                throw new IllegalArgumentException("Directory initialization policy is disabled");
            var grant = policy.getInitializationGrant();
            var departments = directory.initializationDepartments(grant, provider);
            return inMutationTransaction(() -> {
                lockInitialization(tenantId, provider.id());
                var current = initializationPolicy(tenantId, provider.id());
                if (current == null || !Boolean.TRUE.equals(current.getEnabled())
                        || !Objects.equals(grant, current.getInitializationGrant())
                        || !Objects.equals(policy.getSyncScopeId(), current.getSyncScopeId()))
                    throw new IllegalArgumentException("Directory initialization configuration changed");
                identityProviderService.requireDirectoryAuthority(tenantId, provider);
                var draft = directory.pendingInitialization(current);
                var selection = draft == null ? activeImported : draft;
                var importedRequest = selection == null ? null : importedRequest(selection);
                return new InitializationState(current.getId(), current.getSyncScopeId() != null, departments,
                        draft == null ? null : draft.getId(), draft == null ? null : draft.getInitializationJobId(),
                        selection == null ? null : directory.initializationSelection(selection, departments),
                        importedRequest != null, importedRequest, draft != null && !directory.initializationInProgress(draft),
                        activeImported == null ? null : activeImported.getInitializationJobId(),
                        activeImported == null ? List.of() : DirectorySyncConfiguration.roots(activeImported.getRoots()).stream()
                                .map(DirectorySyncConfiguration.Root::externalDepartmentId).toList(),
                        draft == null ? null : draft.getInitializationPreviewJobId());
            });
        });
    }

    /** Explicit system administrator approval. Ordinary policy CRUD cannot change this grant. */
    public void grantInitializationRoots(String tenantId, String providerId, List<String> departmentIds) {
        grantInitializationRoots(tenantId, providerId, departmentIds, false);
    }

    public void grantInitializationRoots(String tenantId, String providerId, List<String> departmentIds, boolean append) {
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
                if (append && grant == null) return null;
                String next = grant;
                if (append && grant != null && policy.getInitializationGrant() != null) {
                    var existing = DirectorySyncStore.decode(policy.getInitializationGrant(), DirectorySyncConfiguration.InitializationGrant.class);
                    if (!Objects.equals(existing.authority(), prepared.authority()))
                        throw new IllegalArgumentException("Existing directory grants need review");
                    var roots = new java.util.TreeMap<String, DirectorySyncConfiguration.GrantedRoot>();
                    existing.roots().forEach(root -> roots.put(root.id(), root));
                    for (var root : prepared.roots()) {
                        var prior = roots.putIfAbsent(root.id(), root);
                        if (prior != null && !prior.equals(root))
                            throw new IllegalArgumentException("Existing directory grants need review");
                    }
                    if (roots.size() > 20) throw new IllegalArgumentException("At most 20 approved directory roots");
                    next = DirectorySyncStore.encode(new DirectorySyncConfiguration.InitializationGrant(
                            prepared.authority(), List.copyOf(roots.values())));
                }
                if (Objects.equals(next, policy.getInitializationGrant())) return null;
                if (!append) requireAvailableInitialization(policy);
                else if (!Boolean.TRUE.equals(policy.getEnabled()))
                    throw new IllegalArgumentException("Directory policy unavailable");
                if (directory.initializationInProgress(directory.pendingInitialization(policy)))
                    throw new IllegalArgumentException("Directory initialization is already running");
                policy.setInitializationGrant(next);
                if (!append) policy.setPendingSyncScopeId(null);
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

    public record ImportedInitializationRequest(String providerId, String departmentId, String positionId,
                                                String roleId, Map<String, String> receivingDepartments,
                                                List<String> additionalRootIds) {
        public ImportedInitializationRequest(String providerId, String departmentId, String positionId,
                String roleId, Map<String, String> receivingDepartments) {
            this(providerId, departmentId, positionId, roleId, receivingDepartments, List.of());
        }
    }

    private ImportedInitializationRequest importedRequest(DirectorySyncScope scope) {
        if (scope.getImportedPlacements() == null) return null;
        var receiving = new LinkedHashMap<String, String>();
        for (var target : DirectoryImportedPlacements.targets(scope))
            if (target.direct() && target.departmentId() != null) receiving.put(target.organizationId(), target.departmentId());
        return new ImportedInitializationRequest(scope.getProviderId(),
                DirectorySyncConfiguration.roots(scope.getRoots()).getFirst().externalDepartmentId(),
                scope.getPositionId(), scope.getRoleId(), receiving, DirectorySyncConfiguration.roots(scope.getRoots()).stream()
                        .skip(1).map(DirectorySyncConfiguration.Root::externalDepartmentId).toList());
    }
    public record ImportedPeopleRequest(String policyId, String scopeId, String runId, String outcome,
                                        String reason, List<String> primaryIds, String keyword, int page, int size) {}

    public DirectorySyncConfiguration.ImportedPeoplePage importedPeople(String tenantId, ImportedPeopleRequest request) {
        return inInitializationTenant(tenantId, () -> {
            var policy = selectActiveRaw(request.policyId());
            if (policy == null || !tenantId.equals(policy.getTenantId()) || !Boolean.TRUE.equals(policy.getEnabled()))
                throw new PlatformAccessDeniedException("Imported personnel preview is unavailable");
            return directory.importedPeople(policy, request.scopeId(), request.runId(), request.outcome(),
                    request.reason(), request.primaryIds(), request.keyword(), request.page(), request.size());
        });
    }

    public DirectoryImportedPlacements.Options importedInitializationOptions(String tenantId, String providerId, String root,
            List<String> additionalRootIds) {
        return withImportedInitialization(tenantId, providerId, root, additionalRootIds,
                (policy, trees, options) -> options);
    }

    public String stageImportedInitialization(String tenantId, ImportedInitializationRequest request) {
        return stageImportedInitialization(tenantId, request, null);
    }

    public String stageImportedInitialization(String tenantId, ImportedInitializationRequest request, String expectedScopeId) {
        return stageImportedInitialization(tenantId, request, expectedScopeId, false);
    }

    public String stageImportedInitialization(String tenantId, ImportedInitializationRequest request, String expectedScopeId,
            boolean startPreview) {
        if (startPreview && expectedScopeId == null)
            throw new IllegalArgumentException("Expected directory initialization proposal is required");
        if (request == null || request.positionId() == null || request.roleId() == null)
            throw new IllegalArgumentException("Default position and role are required");
        return withImportedInitialization(tenantId, request.providerId(), request.departmentId(), request.additionalRootIds(),
                (policy, trees, options) -> {
            if (expectedScopeId != null && !Objects.equals(expectedScopeId.isEmpty() ? null : expectedScopeId,
                    policy.getPendingSyncScopeId()))
                throw new OptimisticLockException("Directory initialization proposal changed");
            var active = directory.activeImportedInitialization(policy);
            if (active == null) requireAvailableInitialization(policy);
            if (policy.getProvisioningMode() != ProvisioningMode.DISABLED)
                throw new IllegalArgumentException("Disable on-demand admission before initializing imported personnel");
            var targets = directory.importedPlacements.proposal(options, request.receivingDepartments());
            var targeted = targets.stream().collect(java.util.stream.Collectors.toMap(
                    DirectoryImportedPlacements.Target::externalId, java.util.function.Function.identity()));
            var roots = trees.entrySet().stream().map(entry -> {
                var first = entry.getValue().stream().map(node -> targeted.get(node.id()))
                        .filter(Objects::nonNull).findFirst().orElseThrow(() ->
                                new IllegalArgumentException("Import an organization or department in every selected directory root"));
                return new DirectorySyncConfiguration.Root(entry.getKey(), first.organizationId());
            }).toList();
            if (active != null && roots.size() > DirectorySyncConfiguration.roots(active.getRoots()).size()
                    && (!roots.containsAll(DirectorySyncConfiguration.roots(active.getRoots()))
                        || !Objects.equals(active.getPositionId(), request.positionId())
                        || !Objects.equals(active.getRoleId(), request.roleId())
                        || !DirectoryImportedPlacements.preservesTargets(targets, DirectoryImportedPlacements.targets(active))))
                throw new IllegalArgumentException("Adding directory roots must preserve existing placements, position and role");
            directory.validateImportedRole(tenantId, request.roleId());
            for (var root : roots)
                directory.validateInitializationTargets(tenantId, root, request.positionId(), request.roleId());
            directory.stageInitialization(policy, roots, request.positionId(), request.roleId(), targets);
            return startPreview ? enqueueDirectoryJob(policy, true) : policy.getId();
        });
    }

    @FunctionalInterface
    private interface ImportedInitializationAction<T> {
        T apply(TenantIdentityPolicy policy, Map<String, List<ExternalDirectoryProtocol.Department>> trees,
                DirectoryImportedPlacements.Options options);
    }

    private <T> T withImportedInitialization(String tenantId, String providerId, String root, List<String> additionalRootIds,
            ImportedInitializationAction<T> action) {
        if (providerId == null || root == null) throw new IllegalArgumentException("Directory source and root are required");
        return inInitializationTenant(tenantId, () -> {
            var provider = directory.initializationProvider(providerId);
            var current = initializationPolicy(tenantId, provider.id());
            String grant = current == null ? null : current.getInitializationGrant();
            String baseScopeId = current == null ? null : current.getSyncScopeId();
            var active = current == null ? null : directory.activeImportedInitialization(current);
            var roots = new LinkedHashSet<String>();
            if (active == null) roots.add(root);
            else {
                for (var approved : DirectorySyncConfiguration.roots(active.getRoots())) roots.add(approved.externalDepartmentId());
                if (!root.equals(roots.getFirst()))
                    throw new IllegalArgumentException("Imported personnel revisions must keep their approved directory roots");
            }
            if (additionalRootIds != null) roots.addAll(additionalRootIds);
            if (roots.size() > 100 || roots.stream().anyMatch(id -> id == null || id.isBlank()))
                throw new IllegalArgumentException("Invalid imported personnel directory roots");
            var trees = new LinkedHashMap<String, List<ExternalDirectoryProtocol.Department>>();
            var departments = new ArrayList<ExternalDirectoryProtocol.Department>();
            var observedIds = new HashSet<String>();
            for (var id : roots) {
                String parent = directory.requireGrantedRoot(grant, provider, id);
                var tree = directory.readImportTree(provider, id, 1000);
                if (!Objects.equals(parent, tree.getFirst().parentId()))
                    throw new PlatformAccessDeniedException("Approved directory department hierarchy changed");
                for (var node : tree) {
                    if (!observedIds.add(node.id()))
                        throw new IllegalArgumentException("Imported personnel directory roots overlap");
                    if (observedIds.size() > 1000)
                        throw new IllegalArgumentException("Too many departments across the selected directory roots");
                    departments.add(node);
                }
                trees.put(id, tree);
            }
            return inMutationTransaction(() -> {
                lockInitialization(tenantId, provider.id());
                var policy = initializationPolicy(tenantId, provider.id());
                if (policy == null || !Boolean.TRUE.equals(policy.getEnabled())
                        || !Objects.equals(grant, policy.getInitializationGrant())
                        || !Objects.equals(baseScopeId, policy.getSyncScopeId()))
                    throw new PlatformAccessDeniedException("Directory initialization authorization changed");
                identityProviderService.requireDirectoryAuthority(tenantId, provider);
                return action.apply(policy, trees, directory.importedPlacements.options(tenantId, provider.id(), departments));
            });
        });
    }

    public void cancelInitialization(String tenantId, String policyId, String scopeId) {
        inInitializationTenant(tenantId, () -> inMutationTransaction(() -> {
            var policy = selectActiveRaw(policyId);
            if (policy == null) throw new IllegalArgumentException("Directory initialization unavailable");
            lockInitialization(tenantId, policy.getProviderId());
            policy = selectActiveRaw(policyId);
            if (policy == null || !tenantId.equals(policy.getTenantId()) || !Boolean.TRUE.equals(policy.getEnabled()))
                throw new PlatformAccessDeniedException("Directory initialization unavailable");
            var draft = directory.pendingInitialization(policy);
            if (draft == null || draft.getImportedPlacements() == null) requireAvailableInitialization(policy);
            if (draft == null || !Objects.equals(draft.getId(), scopeId))
                throw new IllegalArgumentException("Directory initialization proposal changed");
            if (directory.initializationInProgress(draft))
                throw new IllegalArgumentException("Cancel the initialization job before discarding the proposal");
            policy.setPendingSyncScopeId(null);
            directory.saveInitializationPolicy(policy);
            return null;
        }));
    }

    <T> T inInitializationTenant(String tenantId, Supplier<T> action) {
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

    TenantIdentityPolicy initializationPolicy(String tenantId, String providerId) {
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
        return synchronize(id, preview, null);
    }

    public String synchronize(String id, boolean preview, String expectedScopeId) {
        return inMutationTransaction(() -> {
            var policy = selectActiveRaw(id);
            if (policy == null || !Boolean.TRUE.equals(policy.getEnabled())) throw new IllegalArgumentException("Directory policy unavailable");
            directory.lock(policy);
            policy = selectActiveRaw(id);
            if (policy == null || !Boolean.TRUE.equals(policy.getEnabled())) throw new IllegalArgumentException("Directory policy unavailable");
            if (expectedScopeId != null && !Objects.equals(expectedScopeId, policy.getPendingSyncScopeId()))
                throw new OptimisticLockException("Directory initialization proposal changed");
            return enqueueDirectoryJob(policy, preview);
        });
    }

    private String enqueueDirectoryJob(TenantIdentityPolicy policy, boolean preview) {
        var pending = preview ? directory.pendingScope(policy) : null;
        boolean initializationPreview = DirectorySyncConfiguration.isInitializing(pending);
        if (initializationPreview) requireInitializationAdministrator();
        if (pending != null && pending.getInitializationJobId() != null)
            throw new IllegalArgumentException("Initialization has already been confirmed");
        if (preview && policy.getPendingSyncScopeId() != null && pending == null)
            throw new IllegalArgumentException("Directory sync proposal unavailable");
        if (!preview && policy.getSyncScopeId() == null) {
            throw new IllegalArgumentException("No active directory scope");
        }
        String mode = preview ? (policy.getPendingSyncScopeId() == null ? "PREVIEW" : "SCOPE_PREVIEW") : "SYNC";
        String scope = "SCOPE_PREVIEW".equals(mode) ? policy.getPendingSyncScopeId() : policy.getSyncScopeId();
        String deduplicationKey = policy.getId() + ":" + mode + ":" + scope;
        var input = new LinkedHashMap<>(DirectorySyncConfiguration.input(policy, mode));
        if (initializationPreview) input.put("initializationPreview", true);
        String jobId = jobs.enqueue(DirectorySyncJob.TYPE, policy.getTenantId(), input, deduplicationKey).getId();
        if (pending != null) directory.recordScopePreview(pending, jobId);
        return jobId;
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
                    for (var root : DirectorySyncConfiguration.roots(initialization.getRoots()))
                        directory.validateInitializationTargets(policy.getTenantId(), root,
                                initialization.getPositionId(), initialization.getRoleId());
                    if (initialization.getImportedPlacements() != null) {
                        directory.validateImportedRole(policy.getTenantId(), initialization.getRoleId());
                        for (var target : DirectoryImportedPlacements.targets(initialization))
                            directory.importedPlacements.validate(initialization, target);
                        var stats = DirectorySyncStore.decode(report.getStatistics(), DirectorySyncJob.Statistics.class);
                        if (stats.accountsCreated + stats.accountsReused == 0)
                            throw new IllegalArgumentException("No eligible personnel in the approved preview");
                    }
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
