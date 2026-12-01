package net.ximatai.muyun.spring.iam.federation;

import net.ximatai.muyun.spring.iam.organization.OrganizationService;
import net.ximatai.muyun.spring.iam.position.PositionService;
import net.ximatai.muyun.spring.iam.role.*;
import net.ximatai.muyun.spring.platform.job.*;

import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;

import java.time.ZoneId;
import java.time.Instant;
import java.time.Duration;
import net.ximatai.muyun.database.core.orm.Criteria;
import net.ximatai.muyun.database.core.orm.PageRequest;
import net.ximatai.muyun.database.core.orm.Sort;
import net.ximatai.muyun.spring.common.exception.PlatformAccessDeniedException;
import java.util.*;
import java.util.Objects;
import java.util.stream.Collectors;

/** Manages immutable scope revisions and the policy-owned schedule. */
@Component
@ConditionalOnExternalIdentityFederation
public class DirectorySyncConfiguration {
    public record Root(String externalDepartmentId, String organizationId) {}

    private static final Duration INITIALIZATION_PREVIEW_AGE = Duration.ofMinutes(30);

    public record GrantedRoot(String id, List<String> ancestors) {}
    public record InitializationGrant(String authority, List<GrantedRoot> roots) {}
    public record InitializationOption(String id, String title) {}

    private final DirectorySyncStore store;
    private final IdentityProviderService providers;
    private final Map<String, ExternalDirectoryProtocol> protocols;
    private final OrganizationService organizations;
    private final PositionService positions;
    private final RoleService roles;
    private final ObjectProvider<JobService> jobs;
    private final JobRunDao jobRuns;

    public DirectorySyncConfiguration(
            DirectorySyncStore store,
            IdentityProviderService providers,
            List<ExternalDirectoryProtocol> protocols,
            OrganizationService organizations,
            PositionService positions,
            RoleService roles,
            ObjectProvider<JobService> jobs,
            JobRunDao jobRuns) {
        this.store = Objects.requireNonNull(store, "store");
        this.providers = Objects.requireNonNull(providers, "providers");
        this.protocols =
                protocols.stream()
                        .collect(
                                Collectors.toUnmodifiableMap(
                                        ExternalDirectoryProtocol::providerType, p -> p));
        this.organizations = Objects.requireNonNull(organizations, "organizations");
        this.positions = Objects.requireNonNull(positions, "positions");
        this.roles = Objects.requireNonNull(roles, "roles");
        this.jobs = Objects.requireNonNull(jobs, "jobs");
        this.jobRuns = Objects.requireNonNull(jobRuns, "jobRuns");
    }

    static List<Root> roots(String text) {
        return text == null || text.isBlank()
                ? List.of()
                : List.of(DirectorySyncStore.decode(text, Root[].class));
    }

    boolean supports(IdentityProviderDescriptor provider) {
        return protocols.containsKey(provider.providerType());
    }

    ExternalDirectoryProtocol protocol(IdentityProviderDescriptor provider) {
        var protocol = protocols.get(provider.providerType());
        if (protocol == null) throw new IllegalArgumentException("Directory protocol unavailable");
        return protocol;
    }

    /** Must run before entering the CRUD mutation transaction: vendor I/O never holds database locks. */
    public void prepare(TenantIdentityPolicy policy) {
        if (policy.getSyncRoots() == null && !Boolean.TRUE.equals(policy.getSyncEnabled())) return;
        var provider =
                providers.descriptorOf(providers.findUsable(policy.getProviderId()).orElseThrow());
        var protocol = protocol(provider);
        var requested = roots(policy.getSyncRoots());
        if (requested.size() > 100)
            throw new IllegalArgumentException("At most 100 directory roots");
        Map<String, Root> unique = new LinkedHashMap<>();
        Map<String, List<String>> details = new HashMap<>();
        for (var root : requested) {
            if (root.externalDepartmentId() == null || root.organizationId() == null)
                throw new IllegalArgumentException("Root and organization required");
            var previous = unique.putIfAbsent(root.externalDepartmentId(), root);
            if (previous != null && !previous.organizationId().equals(root.organizationId()))
                throw new IllegalArgumentException("Same root maps to different organizations");
            var ancestors = ancestors(protocol, provider, root.externalDepartmentId());
            details.put(root.externalDepartmentId(), ancestors);
            if (ancestors.isEmpty()
                    && !Boolean.TRUE.equals(policy.getSyncScopeConfirmed()))
                throw new IllegalArgumentException(
                        "Whole enterprise root requires explicit confirmation");
        }
        if (unique.isEmpty() && !Boolean.TRUE.equals(policy.getSyncScopeConfirmed()))
            throw new IllegalArgumentException("Empty scope requires explicit confirmation");
        List<Root> normalized =
                unique.values().stream()
                        .filter(
                                root ->
                                        details
                                                .get(root.externalDepartmentId())
                                                .stream()
                                                .noneMatch(unique::containsKey))
                        .sorted(Comparator.comparing(Root::externalDepartmentId))
                        .toList();
        policy.setSyncRoots(DirectorySyncStore.encode(normalized));
    }

    /** Bounded, cycle-safe parent traversal; always called outside a mutation transaction. */
    static List<String> ancestors(ExternalDirectoryProtocol protocol,
            IdentityProviderDescriptor provider, String id) {
        var ancestors = new ArrayList<String>();
        var visited = new HashSet<String>();
        String current = id;
        while (current != null) {
            if (visited.size() >= 256 || !visited.add(current))
                throw new IllegalArgumentException("Invalid directory hierarchy: cycle or depth limit");
            var department = protocol.department(provider, current);
            if (!current.equals(department.id()))
                throw new IllegalArgumentException("DIRECTORY_DEPARTMENT_MISMATCH");
            current = department.parentId();
            if (current != null) ancestors.add(current);
        }
        return List.copyOf(ancestors);
    }

    List<InitializationOption> initializationProviders() {
        return providers.list(Criteria.of().eq("enabled", true), new PageRequest(0, Integer.MAX_VALUE),
                        Sort.asc("title")).stream()
                .filter(provider -> protocols.containsKey(provider.getProviderType()))
                .filter(provider -> provider.getExternalEnterpriseId() != null)
                .map(provider -> new InitializationOption(provider.getId(), provider.getTitle()))
                .toList();
    }

    IdentityProviderDescriptor initializationProvider(String providerId) {
        var provider = providers.descriptorOf(providers.findUsable(providerId)
                .orElseThrow(() -> new IllegalArgumentException("Directory provider unavailable")));
        if (!supports(provider) || provider.externalEnterpriseId() == null)
            throw new IllegalArgumentException("Directory provider unavailable");
        return provider;
    }

    InitializationGrant prepareInitializationGrant(IdentityProviderDescriptor provider, List<String> rootIds) {
        if (rootIds == null || rootIds.size() > 20)
            throw new IllegalArgumentException("At most 20 approved directory roots");
        var roots = new ArrayList<GrantedRoot>();
        for (String id : new LinkedHashSet<>(rootIds)) {
            if (id == null || id.isBlank() || id.length() > 128)
                throw new IllegalArgumentException("Invalid approved directory root");
            var parents = ancestors(protocol(provider), provider, id);
            if (parents.isEmpty()) throw new IllegalArgumentException("Choose a department below the enterprise root");
            roots.add(new GrantedRoot(id, parents));
        }
        roots.sort(Comparator.comparing(GrantedRoot::id));
        return new InitializationGrant(provider.authorityFingerprint(), List.copyOf(roots));
    }

    List<InitializationOption> initializationDepartments(String encoded, IdentityProviderDescriptor provider) {
        if (encoded == null) return List.of();
        var grant = DirectorySyncStore.decode(encoded, InitializationGrant.class);
        if (!Objects.equals(grant.authority(), provider.authorityFingerprint())) return List.of();
        var options = new ArrayList<InitializationOption>();
        for (var root : grant.roots()) {
            requireGrantedRoot(encoded, provider, root.id());
            options.add(new InitializationOption(root.id(), protocol(provider).department(provider, root.id()).title()));
        }
        return List.copyOf(options);
    }

    void requireGrantedRoot(String encoded, IdentityProviderDescriptor provider, String rootId) {
        if (encoded == null) throw new PlatformAccessDeniedException("No approved directory roots");
        var grant = DirectorySyncStore.decode(encoded, InitializationGrant.class);
        var root = grant.roots().stream().filter(entry -> entry.id().equals(rootId)).findFirst().orElse(null);
        if (root == null || !Objects.equals(grant.authority(), provider.authorityFingerprint()))
            throw new PlatformAccessDeniedException("Directory department is outside the approved initialization scope");
        if (!root.ancestors().equals(ancestors(protocol(provider), provider, rootId)))
            throw new PlatformAccessDeniedException("Approved directory department hierarchy changed");
    }

    void validateInitializationTargets(String tenantId, Root root, String positionId, String roleId) {
        var organization = organizations.requireEnabled(root.organizationId(), "Directory root organization unavailable");
        var position = positions.requireEnabled(positionId, "Default directory position required");
        var role = roles.requireEnabled(roleId, "Default directory role unavailable");
        boolean roleMatches = switch (role.getOwnerScopeType()) {
            case TENANT -> tenantId.equals(role.getOwnerScopeId());
            case ORGANIZATION -> root.organizationId().equals(role.getOwnerScopeId());
            case PLATFORM -> false;
        };
        if (!tenantId.equals(organization.getTenantId()) || !tenantId.equals(position.getTenantId())
                || !tenantId.equals(role.getTenantId()) || !ordinaryEmploymentRole(role) || !roleMatches)
            throw new PlatformAccessDeniedException("Initialization targets must be eligible within the selected tenant");
    }

    public record InitializationOptions(List<InitializationOption> records, long total) {}
    public record InitializationSelection(String department, String organization, String position, String role) {}

    InitializationSelection initializationSelection(DirectorySyncScope scope, List<InitializationOption> departments) {
        var root = roots(scope.getRoots()).getFirst();
        var organization = organizations.selectActiveRaw(root.organizationId());
        var position = positions.selectActiveRaw(scope.getPositionId());
        var role = roles.selectActiveRaw(scope.getRoleId());
        String department = departments.stream().filter(option -> option.id().equals(root.externalDepartmentId()))
                .map(InitializationOption::title).findFirst().orElse(root.externalDepartmentId());
        return new InitializationSelection(department,
                organization == null ? null : organization.getTitle(),
                position == null ? null : position.getTitle(),
                role == null ? null : role.getTitle());
    }

    String initializationReceipt(TenantIdentityPolicy policy) {
        if (policy.getSyncScopeId() == null) return null;
        var scope = store.scopes.findById(policy.getSyncScopeId());
        return isInitializing(scope) ? scope.getInitializationJobId() : null;
    }

    InitializationOptions initializationTargets(String tenantId, String target, String organizationId,
                                                String keyword, int page, int size) {
        if (page < 1 || size < 1 || size > 100 || keyword != null && keyword.length() > 128)
            throw new IllegalArgumentException("Invalid directory initialization candidate page");
        var criteria = Criteria.of().eq("tenantId", tenantId).eq("enabled", true);
        if (keyword != null && !keyword.isBlank()) {
            criteria.like("title", net.ximatai.muyun.spring.ability.query.QueryLikePattern.containsLiteral(keyword));
        }
        var pagination = PageRequest.of(page, size);
        var result = switch (target) {
            case "organization" -> organizations.pageQuery(criteria, pagination, Sort.asc("title"), Sort.asc("id"));
            case "position" -> positions.pageQuery(criteria, pagination, Sort.asc("title"), Sort.asc("id"));
            case "role" -> {
                var owner = Criteria.of().eq("ownerScopeType", RoleOwnerScopeType.TENANT);
                if (organizationId != null) {
                    owner.orGroup(Criteria.of().eq("ownerScopeType", RoleOwnerScopeType.ORGANIZATION)
                            .eq("ownerScopeId", organizationId).getRoot());
                }
                criteria.eq("assignmentType", RoleAssignmentType.EMPLOYMENT)
                        .eq("roleKind", RoleKind.STANDARD)
                        .eq("systemPurpose", RoleSystemPurpose.NONE)
                        .eq("systemManaged", false).andGroup(owner.getRoot());
                yield roles.pageQuery(criteria, pagination, Sort.asc("title"), Sort.asc("id"));
            }
            default -> throw new IllegalArgumentException("Unknown initialization candidate type");
        };
        return new InitializationOptions(result.getRecords().stream()
                .map(row -> new InitializationOption(row.getId(), row.getTitle())).toList(), result.getTotal());
    }

    DirectorySyncScope pendingInitialization(TenantIdentityPolicy policy) {
        var scope = policy.getPendingSyncScopeId() == null ? null : store.scopes.findById(policy.getPendingSyncScopeId());
        return isInitializing(scope) ? scope : null;
    }

    DirectorySyncScope initializationForConfirmation(TenantIdentityPolicy policy, String scopeId) {
        var pending = pendingInitialization(policy);
        if (pending != null && pending.getId().equals(scopeId)) return pending;
        if (scopeId != null && scopeId.equals(policy.getSyncScopeId())) {
            var active = store.scopes.findById(scopeId);
            if (isInitializing(active)) return active;
        }
        return null;
    }

    boolean initializationInProgress(DirectorySyncScope scope) {
        if (scope == null || scope.getInitializationJobId() == null) return false;
        var job = jobRuns.findById(scope.getInitializationJobId());
        return job != null && scope.getTenantId().equals(job.getTenantId())
                && Set.of("PENDING", "RUNNING", "RETRY").contains(job.getStatus());
    }

    void stageInitialization(TenantIdentityPolicy policy, Root root, String positionId, String roleId) {
        var old = pendingInitialization(policy);
        if (initializationInProgress(old))
            throw new IllegalArgumentException("Directory initialization is already running");
        var scope = new DirectorySyncScope();
        scope.setTenantId(policy.getTenantId());
        scope.setPolicyId(policy.getId());
        scope.setProviderId(policy.getProviderId());
        scope.setRoots(DirectorySyncStore.encode(List.of(root)));
        scope.setPositionId(positionId);
        scope.setRoleId(roleId);
        scope.setInitializationGrant(policy.getInitializationGrant());
        DirectorySyncStore.insert(store.scopes, scope);
        policy.setPendingSyncScopeId(scope.getId());
        saveInitializationPolicy(policy);
    }

    void saveInitializationPolicy(TenantIdentityPolicy policy) {
        store.savePolicy(policy);
    }

    void rememberInitializationJob(DirectorySyncScope scope, String jobId) {
        scope.setInitializationJobId(jobId);
        DirectorySyncStore.save(store.scopes, scope);
    }

    private static boolean isInitializing(DirectorySyncScope scope) {
        return scope != null && scope.getInitializationGrant() != null;
    }

    void maintain(TenantIdentityPolicy policy, TenantIdentityPolicy old) {
        if (policy.getSyncZoneId() != null && policy.getSyncZoneId().isBlank()) {
            policy.setSyncZoneId(null);
        }
        if (policy.getSyncZoneId() != null) ZoneId.of(policy.getSyncZoneId());
        store.lock(Map.of("tenantId", policy.getTenantId(), "providerId", policy.getProviderId()));
        if (old != null && !Objects.equals(old.getProviderId(), policy.getProviderId()))
            throw new IllegalArgumentException("Policy provider cannot change");
        policy.setInitializationGrant(old == null ? null : old.getInitializationGrant());
        policy.setSyncPlanId(old == null ? null : old.getSyncPlanId());
        policy.setSyncScopeId(old == null ? null : old.getSyncScopeId());
        policy.setPendingSyncScopeId(old == null ? null : old.getPendingSyncScopeId());
        if (old != null && old.getSyncScopeId() != null && policy.getSyncRoots() == null)
            throw new IllegalArgumentException("Use an explicitly confirmed empty scope to remove roots");
        if (requiresInitialization(policy, old)) return;
        var roots = roots(policy.getSyncRoots());
        if (old != null
                && (!Boolean.TRUE.equals(policy.getEnabled())
                        || !Boolean.TRUE.equals(policy.getSyncEnabled()))
                && Objects.equals(old.getSyncRoots(), policy.getSyncRoots())
                && Objects.equals(old.getSyncPositionId(), policy.getSyncPositionId())
                && Objects.equals(old.getSyncRoleId(), policy.getSyncRoleId())) {
            registerPlan(policy);
            return;
        }
        if (policy.getSyncRoots() != null) {
            roots.forEach(
                    root ->
                            organizations.requireEnabled(
                                    root.organizationId(),
                                    "Directory root organization unavailable"));
            positions.requireEnabled(
                    policy.getSyncPositionId(), "Default directory position required");
            if (policy.getSyncRoleId() != null) validateRole(policy.getSyncRoleId());
            var active = policy.getSyncScopeId() == null ? null : store.scopes.findById(policy.getSyncScopeId());
            boolean changed = active == null || !matches(active, policy);
            policy.setPendingSyncScopeId(old == null ? null : old.getPendingSyncScopeId());
            if (changed) {
                var pending = policy.getPendingSyncScopeId() == null ? null : store.scopes.findById(policy.getPendingSyncScopeId());
                if (pending == null || !matches(pending, policy)) {
                    var scope = new DirectorySyncScope();
                    scope.setTenantId(policy.getTenantId());
                    scope.setPolicyId(policy.getId());
                    scope.setProviderId(policy.getProviderId());
                    scope.setRoots(policy.getSyncRoots());
                    scope.setPositionId(policy.getSyncPositionId());
                    scope.setRoleId(policy.getSyncRoleId());
                    scope.setBaseScopeId(policy.getSyncScopeId());
                    DirectorySyncStore.insert(store.scopes, scope);
                    if (active != null && !Objects.equals(active.getRoots(), scope.getRoots()))
                        policy.setPendingSyncScopeId(scope.getId());
                    else {
                        policy.setSyncScopeId(scope.getId());
                        policy.setPendingSyncScopeId(null);
                    }
                }
            } else policy.setPendingSyncScopeId(null);
        }
        registerPlan(policy);
    }

    boolean requiresInitialization(TenantIdentityPolicy policy, TenantIdentityPolicy old) {
        if (old == null || old.getSyncScopeId() != null || old.getInitializationGrant() == null) return false;
        if (!Objects.equals(old.getSyncRoots(), policy.getSyncRoots())
                || !Objects.equals(old.getSyncPositionId(), policy.getSyncPositionId())
                || !Objects.equals(old.getSyncRoleId(), policy.getSyncRoleId())
                || Boolean.TRUE.equals(policy.getSyncEnabled()))
            throw new IllegalArgumentException("Use directory initialization for the first approved scope");
        return true;
    }

    private boolean matches(DirectorySyncScope scope, TenantIdentityPolicy policy) {
        return Objects.equals(scope.getRoots(), policy.getSyncRoots())
                && Objects.equals(scope.getPositionId(), policy.getSyncPositionId())
                && Objects.equals(scope.getRoleId(), policy.getSyncRoleId());
    }

    private void registerPlan(TenantIdentityPolicy policy) {
        var active = policy.getSyncScopeId() == null ? null : store.scopes.findById(policy.getSyncScopeId());
        if (active == null || roots(active.getRoots()).isEmpty()) {
            deletePlan(policy);
            return;
        }
        boolean enabled = Boolean.TRUE.equals(policy.getEnabled()) && Boolean.TRUE.equals(policy.getSyncEnabled());
        if (!enabled && policy.getSyncPlanId() == null) return;
        var plan = new JobPlan();
        plan.setId(policy.getSyncPlanId());
        plan.setTenantId(policy.getTenantId());
        plan.setObjectKey(policy.getId());
        plan.setJobType(DirectorySyncJob.TYPE);
        plan.setIdentityMode("SYSTEM");
        plan.setEnabled(enabled);
        JobSchedule.cron(policy.getSyncExpression(), policy.getSyncZoneId()).apply(plan);
        policy.setSyncPlanId(
                jobs.getObject()
                        .registerManaged(
                                TenantIdentityPolicyService.MODULE_ALIAS,
                                plan,
                                input(policy, "SYNC"))
                        .getId());
    }

    TenantIdentityPolicy scheduleOwner(JobPlan plan) {
        var policy = store.policy(plan.getObjectKey());
        return TenantIdentityPolicyService.MODULE_ALIAS.equals(plan.getManagedBy())
                && policy != null && !Boolean.TRUE.equals(policy.getDeleted()) && Boolean.TRUE.equals(policy.getEnabled())
                && Objects.equals(policy.getTenantId(), plan.getTenantId())
                && Objects.equals(policy.getSyncPlanId(), plan.getId()) ? policy : null;
    }

    boolean managedScheduleCurrent(JobPlan plan, Map<String, Object> input) {
        var policy = scheduleOwner(plan);
        if (policy == null || !Boolean.TRUE.equals(policy.getSyncEnabled()) || !"SYNC".equals(input.get("mode")))
            return false;
        var scope = currentScope(policy, plan.getTenantId(), input);
        return scope != null && !roots(scope.getRoots()).isEmpty();
    }

    DirectorySyncScope requireCurrentScope(JobContext context) {
        var input = context.parameters();
        var policy = input.get("policyId") instanceof String id ? store.policy(id) : null;
        if (policy == null || Boolean.TRUE.equals(policy.getDeleted()) || !Boolean.TRUE.equals(policy.getEnabled())
                || !Objects.equals(policy.getTenantId(), context.tenantId()))
            throw new JobFailure("DIRECTORY_POLICY_UNAVAILABLE", false);
        var scope = currentScope(policy, context.tenantId(), input);
        if (scope == null || input.containsKey("initializationPreviewId")
                && !context.runId().equals(scope.getInitializationJobId()))
            throw new JobFailure("DIRECTORY_SCOPE_CHANGED", false);
        if ("SCHEDULE".equals(context.triggerType())
                && (!Boolean.TRUE.equals(policy.getSyncEnabled())
                    || !"SYNC".equals(input.get("mode"))
                    || roots(scope.getRoots()).isEmpty()
                    || !context.isCurrentSchedule(policy.getSyncPlanId())))
            throw new JobFailure("DIRECTORY_SCHEDULE_CHANGED", false);
        return scope;
    }

    private DirectorySyncScope currentScope(TenantIdentityPolicy policy, String tenantId, Map<String, Object> input) {
        if (tenantId == null || !tenantId.equals(input.get("tenantId"))
                || !Objects.equals(policy.getId(), input.get("policyId"))
                || !Objects.equals(policy.getProviderId(), input.get("providerId"))
                || !(input.get("scopeId") instanceof String scopeId)
                || !(input.get("mode") instanceof String mode)) return null;
        String current = switch (mode) {
            case "SYNC", "PREVIEW" -> policy.getSyncScopeId();
            case "SCOPE_PREVIEW" -> policy.getPendingSyncScopeId();
            default -> null;
        };
        boolean initializing = input.get("initializationPreviewId") instanceof String;
        if (initializing && "SYNC".equals(mode)) current = policy.getPendingSyncScopeId();
        if (!scopeId.equals(current)) return null;
        var scope = store.scopes.findById(scopeId);
        if (initializing && (!isInitializing(scope) || scope.getInitializationJobId() == null
                || !Objects.equals(input.get("initializationPreviewId"), scope.getReportRunId()))) return null;
        if (isInitializing(scope) && (initializing || "SCOPE_PREVIEW".equals(mode))
                && (!Objects.equals(scope.getInitializationGrant(), policy.getInitializationGrant())
                    || policy.getSyncScopeId() != null)) return null;
        return scope != null && !Boolean.TRUE.equals(scope.getDeleted()) && tenantId.equals(scope.getTenantId())
                && policy.getId().equals(scope.getPolicyId())
                && policy.getProviderId().equals(scope.getProviderId())
                && (!"SCOPE_PREVIEW".equals(mode) || Objects.equals(scope.getBaseScopeId(), policy.getSyncScopeId()))
                ? scope : null;
    }

    /** Missing detection is safe only for the active, fully confirmed revision. */
    boolean canFinalize(DirectorySyncScope scope) {
        var policy = storePolicy(scope);
        return policy != null && Boolean.TRUE.equals(policy.getEnabled())
                && Objects.equals(policy.getSyncScopeId(), scope.getId())
                && policy.getPendingSyncScopeId() == null;
    }

    private TenantIdentityPolicy storePolicy(DirectorySyncScope scope) {
        if (scope == null) return null;
        var policy = store.policy(scope.getPolicyId());
        return policy != null && Objects.equals(scope.getTenantId(), policy.getTenantId()) ? policy : null;
    }

    /** Called by the existing preview job in its fenced final transaction. */
    void completeScopePreview(DirectorySyncRun run) {
        if (!"SCOPE_PREVIEW".equals(run.getMode()) || !Boolean.TRUE.equals(run.getCompleted())) return;
        var scope = store.scopes.findById(run.getScopeId());
        var policy = storePolicy(scope);
        if (policy == null || !Objects.equals(policy.getPendingSyncScopeId(), scope.getId())
                || !Objects.equals(policy.getSyncScopeId(), scope.getBaseScopeId())) return;
        if (isInitializing(scope)) {
            if (run.getObservationFingerprint() == null) return;
            scope.setImpactReport("{}");
        } else {
            scope.setImpactReport(DirectorySyncStore.encode(impact(run, scope)));
        }
        scope.setReportRunId(run.getId());
        DirectorySyncStore.save(store.scopes, scope);
    }

    void startScopePreview(TenantIdentityPolicy policy) {
        if (policy.getPendingSyncScopeId() == null) return;
        var scope = store.scopes.findById(policy.getPendingSyncScopeId());
        if (scope.getInitializationJobId() != null)
            throw new IllegalArgumentException("Initialization has already been confirmed");
        scope.setImpactReport(null);
        scope.setReportRunId(null);
        DirectorySyncStore.save(store.scopes, scope);
    }

    Map<String, Object> impactReport(TenantIdentityPolicy policy) {
        var pending = policy.getPendingSyncScopeId() == null ? null : store.scopes.findById(policy.getPendingSyncScopeId());
        if (pending == null || pending.getImpactReport() == null) return Map.of();
        var result = new LinkedHashMap<String, Object>();
        result.put("scopeId", pending.getId());
        if (pending.getBaseScopeId() != null) result.put("baseScopeId", pending.getBaseScopeId());
        result.put("runId", pending.getReportRunId());
        result.put("counts", DirectorySyncStore.decode(pending.getImpactReport(), Map.class));
        if (isInitializing(pending)) {
            var report = store.runs.findById(pending.getReportRunId());
            if (report == null || !"SUCCEEDED".equals(report.getStatus()) || Boolean.TRUE.equals(report.getRetentionStarted())
                    || report.getUpdatedAt().isBefore(Instant.now().minus(INITIALIZATION_PREVIEW_AGE))) return Map.of();
            var statistics = DirectorySyncStore.decode(report.getStatistics(), DirectorySyncJob.Statistics.class);
            result.put("statistics", statistics.summary(true));
        }
        return result;
    }

    void lock(TenantIdentityPolicy policy) {
        lock(policy.getTenantId(), policy.getProviderId());
    }

    void lock(String tenantId, String providerId) {
        store.lock(Map.of("tenantId", tenantId, "providerId", providerId));
    }

    void confirmScope(TenantIdentityPolicy policy, String expectedScopeId, String expectedRunId) {
        store.lock(Map.of("tenantId", policy.getTenantId(), "providerId", policy.getProviderId()));
        if (expectedScopeId == null || expectedRunId == null
                || !Objects.equals(expectedScopeId, policy.getPendingSyncScopeId()))
            throw new IllegalArgumentException("Scope proposal changed; preview the current proposal");
        var pending = store.scopes.findById(expectedScopeId);
        var report = pending == null || pending.getReportRunId() == null ? null : store.runs.findById(pending.getReportRunId());
        if (pending == null || !Objects.equals(expectedRunId, pending.getReportRunId())
                || !Objects.equals(pending.getBaseScopeId(), policy.getSyncScopeId())
                || pending.getImpactReport() == null || report == null
                || !Boolean.TRUE.equals(report.getCompleted()) || !"SUCCEEDED".equals(report.getStatus())
                || Boolean.TRUE.equals(report.getRetentionStarted())
                || !Objects.equals(pending.getImpactReport(), DirectorySyncStore.encode(impact(report, pending))))
            throw new IllegalArgumentException("Complete a fresh successful scope preview before confirmation");
        if (isInitializing(pending)) throw new IllegalArgumentException("Use the initialization confirmation");
        policy.setSyncScopeId(pending.getId());
        policy.setPendingSyncScopeId(null);
        registerPlan(policy);
    }

    DirectorySyncRun initializationPreview(TenantIdentityPolicy policy, DirectorySyncScope scope, String runId) {
        var report = runId == null ? null : store.runs.findById(runId);
        if (!isInitializing(scope) || report == null || !Objects.equals(runId, scope.getReportRunId())
                || !Objects.equals(scope.getInitializationGrant(), policy.getInitializationGrant())
                || !Objects.equals(report.getTenantId(), policy.getTenantId())
                || !Objects.equals(report.getPolicyId(), policy.getId())
                || !Objects.equals(report.getScopeId(), scope.getId())
                || !"SCOPE_PREVIEW".equals(report.getMode())
                || !"SUCCEEDED".equals(report.getStatus()) || !Boolean.TRUE.equals(report.getCompleted())
                || Boolean.TRUE.equals(report.getRetentionStarted()) || report.getObservationFingerprint() == null
                || report.getUpdatedAt().isBefore(Instant.now().minus(INITIALIZATION_PREVIEW_AGE)))
            throw new IllegalArgumentException("Complete a fresh successful initialization preview before confirmation");
        return report;
    }

    void completeInitialization(DirectorySyncScope scope) {
        var policy = storePolicy(scope);
        policy.setSyncRoots(scope.getRoots());
        policy.setSyncPositionId(scope.getPositionId());
        policy.setSyncRoleId(scope.getRoleId());
        policy.setSyncScopeId(scope.getId());
        policy.setPendingSyncScopeId(null);
        store.savePolicy(policy);
    }

    private Map<String, Long> impact(DirectorySyncRun run, DirectorySyncScope scope) {
        // Aggregate in PostgreSQL rather than loading an unbounded directory into JVM memory.
        // Only this tenant/provider's source facts participate; manual employment/grants are excluded.
        var result = store.database.query("""
                with observed as (
                    select external_department_id, organization_id, root_id from iam_directory_sync_department
                    where tenant_id = ? and run_id = ? and deleted = false
                ), managed as (
                    select m.external_department_id, m.organization_id, m.root_id from iam_directory_department_mapping m
                    join iam_directory_sync_scope s on s.id = ? and s.tenant_id = m.tenant_id
                    cross join lateral jsonb_to_recordset(s.roots::jsonb)
                      as root("externalDepartmentId" text, "organizationId" text)
                    where m.tenant_id = ? and m.provider_id = ? and m.deleted = false
                      and m.root_id = root."externalDepartmentId" and m.organization_id = root."organizationId"
                ), changed_departments as (
                    select coalesce(m.external_department_id, n.external_department_id) as external_department_id
                    from managed m full join observed n using (external_department_id)
                    where m.organization_id is distinct from n.organization_id
                       or m.root_id is distinct from n.root_id
                ), placements as (
                    select seen.external_user_id, a.employee_id, d.external_department_id, d.organization_id,
                      first_value(d.external_department_id) over (partition by seen.external_user_id
                        order by case when d.external_department_id = seen.primary_department_id then 0 else 1 end,
                        membership.ordinality) as primary_department_id
                    from iam_directory_sync_seen seen
                    cross join lateral jsonb_array_elements_text(coalesce(seen.department_ids, '[]')::jsonb) with ordinality membership(id, ordinality)
                    join observed d on d.external_department_id = membership.id
                    left join iam_external_identity i on i.tenant_id = seen.tenant_id
                      and i.external_user_id = seen.external_user_id and i.provider_id = ?
                      and i.deleted = false
                    left join iam_employee_account a on a.tenant_id = seen.tenant_id and a.user_id = i.user_id and a.deleted = false
                    where seen.tenant_id = ? and seen.run_id = ? and seen.source_status = 'active' and seen.deleted = false
                ), owned as (
                    select p.* from iam_employee_position p where p.tenant_id = ?
                      and p.source = 'directory' and p.source_provider_id = ? and p.source_status = 'active' and p.deleted = false
                ), retiring as (
                    select p.* from owned p where not exists (
                        select 1 from placements n where n.employee_id = p.employee_id
                          and n.external_department_id = p.external_department_id
                          and n.organization_id = p.organization_id and p.position_id = ?)
                ), retiring_grants as (
                    select g.id, p.employee_id from iam_employment_role_grant g join owned p on p.id = g.employee_position_id
                    where g.tenant_id = ? and g.source = 'directory' and g.source_provider_id = ? and g.deleted = false
                      and (exists (select 1 from retiring r where r.id = p.id) or g.role_id is distinct from ?
                        or not exists (select 1 from placements n where n.employee_id = p.employee_id
                          and n.primary_department_id = p.external_department_id))
                ), changed_people as (
                    select 'employee:' || employee_id as person from retiring
                    union
                    select 'employee:' || employee_id from retiring_grants
                    union
                    select coalesce('employee:' || n.employee_id, 'external:' || n.external_user_id)
                    from placements n join changed_departments d using (external_department_id)
                    union
                    select coalesce('employee:' || n.employee_id, 'external:' || n.external_user_id)
                    from placements n where not exists (
                        select 1 from owned p where p.employee_id = n.employee_id
                          and p.external_department_id = n.external_department_id
                          and p.organization_id = n.organization_id and p.position_id = ?)
                )
                select
                    (select count(*) from changed_departments) as departments,
                    (select count(*) from changed_people) as people,
                    (select count(*) from retiring) as positions,
                    (select count(*) from retiring_grants) as grants
                """, run.getTenantId(), run.getId(), scope.getBaseScopeId(), run.getTenantId(), scope.getProviderId(),
                scope.getProviderId(), run.getTenantId(), run.getId(), run.getTenantId(), scope.getProviderId(),
                scope.getPositionId(), run.getTenantId(), scope.getProviderId(), scope.getRoleId(), scope.getPositionId()).getFirst();
        var counts = new LinkedHashMap<String, Long>();
        for (String key : List.of("departments", "people", "positions", "grants"))
            counts.put(key, ((Number) result.get(key)).longValue());
        return counts;
    }

    void validateRole(String id) {
        var role = roles.requireEnabled(id, "Default directory role unavailable");
        if (!ordinaryEmploymentRole(role))
            throw new IllegalArgumentException(
                    "Default directory role must be a non-management standard employment role");
    }

    private static boolean ordinaryEmploymentRole(Role role) {
        return role.getAssignmentType() == RoleAssignmentType.EMPLOYMENT
                && role.getRoleKind() == RoleKind.STANDARD
                && role.getSystemPurpose() == RoleSystemPurpose.NONE
                && !Boolean.TRUE.equals(role.getSystemManaged());
    }

    void deletePlan(TenantIdentityPolicy policy) {
        store.lock(Map.of("tenantId", policy.getTenantId(), "providerId", policy.getProviderId()));
        if (policy.getSyncPlanId() != null)
            jobs.getObject()
                    .deleteManaged(
                            TenantIdentityPolicyService.MODULE_ALIAS,
                            policy.getSyncPlanId(),
                            policy.getTenantId());
        policy.setSyncPlanId(null);
    }

    static Map<String, Object> input(TenantIdentityPolicy policy, String mode) {
        String scopeId = "SCOPE_PREVIEW".equals(mode) ? policy.getPendingSyncScopeId() : policy.getSyncScopeId();
        return input(policy, mode, scopeId);
    }

    static Map<String, Object> input(TenantIdentityPolicy policy, String mode, String scopeId) {
        if (scopeId == null) throw new IllegalArgumentException("Directory scope unavailable");
        return Map.of(
                "policyId",
                policy.getId(),
                "scopeId",
                scopeId,
                "providerId",
                policy.getProviderId(),
                "tenantId",
                policy.getTenantId(),
                "mode",
                mode);
    }
}
