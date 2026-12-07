package net.ximatai.muyun.spring.iam.federation;

import net.ximatai.muyun.database.core.orm.Criteria;
import net.ximatai.muyun.database.core.orm.PageRequest;
import net.ximatai.muyun.database.core.orm.Sort;
import net.ximatai.muyun.spring.ability.TreeAbility;
import net.ximatai.muyun.spring.ability.CrudAbility;
import net.ximatai.muyun.spring.ability.TransactionScopeSupport;
import net.ximatai.muyun.spring.common.model.contract.EntityContract;
import net.ximatai.muyun.spring.common.platform.*;
import net.ximatai.muyun.spring.common.identity.CurrentUserContext;
import net.ximatai.muyun.spring.common.tenant.TenantContext;
import net.ximatai.muyun.spring.ability.VersionedRecordMutation;
import net.ximatai.muyun.spring.iam.department.*;
import net.ximatai.muyun.spring.iam.employee.*;
import net.ximatai.muyun.spring.iam.role.RoleService;
import net.ximatai.muyun.spring.iam.user.*;
import net.ximatai.muyun.spring.platform.job.JobFailure;

import org.springframework.stereotype.Component;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Instant;
import java.util.*;
import java.util.Objects;

/** Directory ownership decisions and IAM mutations; no vendor calls or execution state machine. */
@Component
@ConditionalOnExternalIdentityFederation
final class DirectorySyncWriter {
    private final DirectorySyncStore store;
    private final DepartmentService departments;
    private final EmployeeService employees;
    private final EmployeePositionService positions;
    private final UserAccountService accounts;
    private final EmployeeAccountService employeeAccounts;
    private final ExternalIdentityService identities;
    private final RoleService roles;
    private final DirectorySyncConfiguration configuration;
    private final DirectorySourceLifecycle lifecycle;
    private final JoinApplicationDao applications;
    private final DirectoryOrganizationImportMappingDao organizationImports;

    DirectorySyncWriter(
            DirectorySyncStore store,
            DepartmentService departments,
            EmployeeService employees,
            EmployeePositionService positions,
            UserAccountService accounts,
            EmployeeAccountService employeeAccounts,
            ExternalIdentityService identities,
            RoleService roles,
            DirectorySyncConfiguration configuration,
            DirectorySourceLifecycle lifecycle, JoinApplicationDao applications,
            DirectoryOrganizationImportMappingDao organizationImports) {
        this.store = Objects.requireNonNull(store, "store");
        this.departments = Objects.requireNonNull(departments, "departments");
        this.employees = Objects.requireNonNull(employees, "employees");
        this.positions = Objects.requireNonNull(positions, "positions");
        this.accounts = Objects.requireNonNull(accounts, "accounts");
        this.employeeAccounts = Objects.requireNonNull(employeeAccounts, "employeeAccounts");
        this.identities = Objects.requireNonNull(identities, "identities");
        this.roles = Objects.requireNonNull(roles, "roles");
        this.configuration = Objects.requireNonNull(configuration, "configuration");
        this.lifecycle = Objects.requireNonNull(lifecycle, "lifecycle");
        this.applications = Objects.requireNonNull(applications);
        this.organizationImports = Objects.requireNonNull(organizationImports);
    }

    boolean departmentConflict(
            DirectorySyncRun run,
            DirectorySyncScope scope,
            DirectorySyncConfiguration.Root root,
            ExternalDirectoryProtocol.Department external) {
        requireSyncOwnedNode(run, scope, external);
        var mapping = store.mapping(run.getTenantId(), scope.getProviderId(), external.id());
        return mapping != null && departments.selectActiveRaw(mapping.getDepartmentId()) == null;
    }

    void department(
            DirectorySyncRun run,
            DirectorySyncScope scope,
            DirectorySyncConfiguration.Root root,
            ExternalDirectoryProtocol.Department external) {
        requireSyncOwnedNode(run, scope, external);
        var map = store.mapping(run.getTenantId(), scope.getProviderId(), external.id());
        boolean fresh = map == null;
        if (fresh) {
            map = new DirectoryDepartmentMapping();
            map.setTenantId(run.getTenantId());
            map.setProviderId(scope.getProviderId());
            map.setExternalDepartmentId(external.id());
        }
        // A cross-organization mapping is only reachable through a confirmed scope revision.
        // Keep the old department as history and point the source mapping at a new local department.
        boolean replacement = !fresh && !root.organizationId().equals(map.getOrganizationId());
        var department =
                fresh || replacement ? new Department() : departments.selectActiveRaw(map.getDepartmentId());
        if (department == null) throw new IllegalArgumentException("MAPPED_DEPARTMENT_UNAVAILABLE");
        department.setOrganizationId(root.organizationId());
        department.setTitle(external.title());
        if (fresh || replacement) department.setCode("ext_" + digest(scope.getProviderId() + ":" + external.id()
                + (replacement ? ":" + scope.getId() : "")));
        String parent = TreeAbility.ROOT_ID;
        if (!external.id().equals(root.externalDepartmentId())) {
            var parentMap =
                    store.mapping(run.getTenantId(), scope.getProviderId(), external.parentId());
            if (parentMap == null) throw new IllegalArgumentException("PARENT_MAPPING_MISSING");
            parent = parentMap.getDepartmentId();
        }
        department.setParentId(parent);
        if (fresh || replacement) departments.insert(department);
        else updateOwned(run, departments, department);
        map.setRootId(root.externalDepartmentId());
        map.setOrganizationId(root.organizationId());
        map.setDepartmentId(department.getId());
        map.setParentExternalId(external.parentId());
        map.setLastRunId(run.getId());
        map.setLastSeenAt(Instant.now());
        if (fresh) DirectorySyncStore.insert(store.mappings, map);
        else DirectorySyncStore.save(store.mappings, map);
    }

    private void requireSyncOwnedNode(DirectorySyncRun run, DirectorySyncScope scope,
            ExternalDirectoryProtocol.Department external) {
        var key = Criteria.of().eq("tenantId", run.getTenantId()).eq("providerId", scope.getProviderId())
                .eq("externalDepartmentId", external.id());
        if (!organizationImports.query(key, new PageRequest(0, 1)).isEmpty())
            throw new JobFailure("DIRECTORY_ORGANIZATION_IMPORT_OVERLAP", false);
    }

    /**
     * A fenced directory mutation is authorized by the source mapping/binding above, not a human's
     * data grants or the generic scheduled-action whitelist. Keep the normal service update path;
     * never grant a whole job or a tenant a reusable permission bypass.
     */
    private <T extends EntityContract> void updateOwned(DirectorySyncRun run, CrudAbility<T> service, T entity) {
        if (!(service == departments || service == employees || service == accounts)
                || !"SYNC".equals(run.getMode())
                || !TenantContext.isTenantSystem()
                || !TransactionScopeSupport.isTransactionActive()
                || !TenantContext.backgroundJobType().filter(DirectorySyncJob.TYPE::equals).isPresent()
                || TenantContext.tenantFilterBypassed()
                || !TenantContext.currentTenantId().filter(run.getTenantId()::equals).isPresent()
                || !Objects.equals(run.getTenantId(), entity.getTenantId())) {
            throw new IllegalStateException("Directory mutation requires its fenced tenant job transaction");
        }
        var policy = new ActionExecutionPolicy("directorySync", PlatformActionLevel.RECORD,
                ActionAccessMode.AUTH_REQUIRED, false, false, ActionDefaultGrantPolicy.NONE, null);
        try (var action = ActionExecutionContextHolder.use(ActionExecutionContext.ofPolicy(
                service.getModuleAlias(), policy, Set.of(entity.getId()), CurrentUserContext.currentUser()))) {
            if (service.update(entity) != 1) throw new IllegalStateException("Directory record is no longer available");
        }
    }

    /** Preserve an existing source primary while it remains in the current observed memberships. */
    ExternalDirectoryProtocol.Person resolvePrimary(DirectorySyncRun run,
            IdentityProviderDescriptor provider, ExternalDirectoryProtocol.Person person) {
        var scoped = new ArrayList<String>();
        for (String id : person.departmentIds()) {
            if (!store.departments.query(Criteria.of().eq("tenantId", run.getTenantId())
                    .eq("runId", run.getId()).eq("externalDepartmentId", id), new PageRequest(0, 1)).isEmpty())
                scoped.add(id);
        }
        person = person.withMemberships(person.primaryDepartmentId(), scoped);
        if (person.primaryDepartmentId() != null) {
            return scoped.contains(person.primaryDepartmentId()) ? person
                    : person.withMemberships(scoped.isEmpty() ? null : scoped.getFirst(), scoped);
        }
        var binding = identities.findByExternalIdentity(provider.identityNamespace(),
                provider.externalEnterpriseId(), person.id()).orElse(null);
        if (binding != null) {
            var link = employeeAccounts.accountOfUser(binding.getUserId());
            if (link != null) {
                var retained = positions.listRaw(Criteria.of().eq("employeeId", link.getEmployeeId())
                        .eq("source", "directory").eq("sourceProviderId", provider.id())
                        .eq("primaryPosition", true), new PageRequest(0, 1));
                if (!retained.isEmpty() && person.departmentIds().contains(retained.getFirst().getExternalDepartmentId()))
                    return person.withMemberships(retained.getFirst().getExternalDepartmentId(), person.departmentIds());
            }
        }
        return person.withMemberships(person.departmentIds().isEmpty() ? null : person.departmentIds().getFirst(), person.departmentIds());
    }

    enum PersonOutcome { CREATED, REUSED, CONFLICT, SKIPPED }

    /** Classifies the account outcome at the same point as the fenced person write. */
    PersonOutcome person(
            DirectorySyncRun run,
            DirectorySyncScope scope,
            IdentityProviderDescriptor provider,
            ExternalDirectoryProtocol.Person person, String primarySource) {
        return person(run, scope, provider, person, primarySource, null, null);
    }

    PersonOutcome applyInitialization(DirectorySyncRun run, DirectorySyncScope scope, IdentityProviderDescriptor provider,
            ExternalDirectoryProtocol.Person person, String primarySource, PersonOutcome reviewed) {
        return person(run, scope, provider, person, primarySource, null, reviewed);
    }

    PersonOutcome importedPerson(DirectorySyncRun run, DirectorySyncScope scope, IdentityProviderDescriptor provider,
            ExternalDirectoryProtocol.Person person, Map<String, DirectoryImportedPlacements.Target> targets, PersonOutcome reviewed) {
        if (!"active".equals(person.status())) {
            return "SYNC".equals(run.getMode()) && reviewed == null
                    ? person(run, scope, provider, person, "vendor", List.of(), null) : PersonOutcome.SKIPPED;
        }
        var primary = targets.get(Objects.toString(person.primaryDepartmentId(), ""));
        if (primary == null || primary.departmentId() == null || !person.departmentIds().contains(primary.externalId()))
            return reviewed == null ? PersonOutcome.SKIPPED : PersonOutcome.CONFLICT;
        configuration.validateImportedRole(run.getTenantId(), scope.getRoleId());
        var memberships = new ArrayList<DirectoryDepartmentMapping>();
        var orderedIds = new LinkedHashSet<String>();
        orderedIds.add(primary.externalId());
        orderedIds.addAll(person.departmentIds());
        var localDepartments = new HashSet<String>();
        for (String id : orderedIds) {
            var target = targets.get(id);
            if (target == null || target.departmentId() == null
                    || target.direct() && !id.equals(primary.externalId())
                    || !localDepartments.add(target.departmentId())) continue;
            configuration.importedPlacements.validate(scope, target);
            var observed = store.departments.query(Criteria.of().eq("tenantId", run.getTenantId())
                    .eq("runId", run.getId()).eq("externalDepartmentId", id), new PageRequest(0, 1));
            if (observed.isEmpty()) {
                if (id.equals(primary.externalId())) return reviewed == null ? PersonOutcome.SKIPPED : PersonOutcome.CONFLICT;
                continue;
            }
            var membership = new DirectoryDepartmentMapping();
            membership.setExternalDepartmentId(id);
            membership.setDepartmentId(target.departmentId());
            membership.setOrganizationId(target.organizationId());
            memberships.add(membership);
        }
        return person(run, scope, provider, person, "vendor", memberships, reviewed);
    }

    String importedReviewReason(IdentityProviderDescriptor provider, ExternalDirectoryProtocol.Person person,
            Map<String, DirectoryImportedPlacements.Target> targets, PersonOutcome outcome) {
        if (outcome == PersonOutcome.CONFLICT) {
            var binding = identities.findByExternalIdentity(provider.identityNamespace(),
                    provider.externalEnterpriseId(), person.id()).orElse(null);
            if (binding != null && (binding.getBindingSource() != ExternalIdentityBindingSource.DIRECTORY_SYNC
                    || !provider.id().equals(binding.getProviderId()))) return "OTHER_BINDING";
            if (binding != null) {
                var account = employeeAccounts.accountOfUser(binding.getUserId());
                if (account != null && manualPrimaryConflict(account.getEmployeeId())) return "MANUAL_PRIMARY";
            }
            return "ACCOUNT_CONFLICT";
        }
        if (!"active".equals(person.status())) return "NOT_ACTIVE";
        var primary = targets.get(Objects.toString(person.primaryDepartmentId(), ""));
        if (primary != null && primary.departmentId() == null) return "DIRECT_UNASSIGNED";
        if (person.primaryDepartmentId() == null) return "PRIMARY_UNKNOWN";
        if (primary == null) return "PRIMARY_NOT_IMPORTED";
        if (outcome == PersonOutcome.SKIPPED) return "PLACEMENT_UNAVAILABLE";
        if (primary.direct()) return "DIRECT_ASSIGNED";
        return outcome == PersonOutcome.REUSED ? "SAME_SOURCE_BINDING" : "IMPORTED_PRIMARY";
    }

    /** On-demand admission uses the same IAM aggregate writer with already verified memberships. */
    ExternalIdentity provision(TenantIdentityPolicy policy, IdentityProviderDescriptor provider,
            ExternalDirectoryProtocol.Person person, List<DirectoryDepartmentMapping> memberships, String primarySource) {
        if (!"active".equals(person.status()) || memberships.isEmpty())
            throw new IllegalArgumentException("Provisioning requires active admitted source memberships");
        if (identities.findByExternalIdentity(provider.identityNamespace(), provider.externalEnterpriseId(), person.id()).isPresent())
            throw new IllegalStateException("Provisioning requires an unbound identity");
        var scope = store.scopes.findById(policy.getSyncScopeId());
        if (scope == null || !Objects.equals(scope.getTenantId(), policy.getTenantId())
                || !Objects.equals(scope.getPolicyId(), policy.getId())
                || !Objects.equals(scope.getProviderId(), provider.id()))
            throw new IllegalStateException("Active provisioning scope unavailable");
        if (person(null, scope, provider, person, primarySource, memberships, null) != PersonOutcome.CREATED)
            throw new IllegalStateException("Provisioning conflict");
        return identities.findByExternalIdentity(provider.identityNamespace(), provider.externalEnterpriseId(), person.id()).orElseThrow();
    }

    private PersonOutcome person(DirectorySyncRun run, DirectorySyncScope scope, IdentityProviderDescriptor provider,
            ExternalDirectoryProtocol.Person person, String primarySource, List<DirectoryDepartmentMapping> admitted,
            PersonOutcome reviewed) {
        String tenantId = run == null ? TenantContext.currentTenantId().orElseThrow() : run.getTenantId();
        String runId = run == null ? null : run.getId();
        String mode = run == null ? "SYNC" : run.getMode();
        // An unknown observation proves presence, but authorizes no IAM or employment mutation.
        if ("unknown".equals(person.status())) return PersonOutcome.SKIPPED;
        var binding =
                identities
                        .findByExternalIdentity(
                                provider.identityNamespace(),
                                provider.externalEnterpriseId(),
                                person.id())
                        .orElse(null);
        if (scope.getImportedPlacements() != null && binding == null && !"active".equals(person.status()))
            return PersonOutcome.SKIPPED;
        if (reviewed != null && (reviewed == PersonOutcome.CREATED) != (binding == null))
            return PersonOutcome.CONFLICT;
        if (run == null && binding != null) return PersonOutcome.CONFLICT;
        if (binding == null && run != null && !applications.query(Criteria.of()
                .eq("tenantId", tenantId).eq("providerId", provider.id())
                .eq("externalEnterpriseId", provider.externalEnterpriseId()).eq("externalUserId", person.id())
                .in("status", List.of("pending", "rejected")), new PageRequest(0, 1)).isEmpty()) return PersonOutcome.SKIPPED;
        if (binding == null && identities.isAutoRebindBlocked(provider.id(), person.id())) return PersonOutcome.CONFLICT;
        if (binding != null
                && (binding.getBindingSource() != ExternalIdentityBindingSource.DIRECTORY_SYNC
                        || !scope.getProviderId().equals(binding.getProviderId()))) return PersonOutcome.CONFLICT;
        if (binding != null && !"active".equals(person.status())) {
            if (!"SYNC".equals(mode)) return PersonOutcome.SKIPPED;
            binding.setSourceStatus(person.status());
            binding.setSourceCheckedAt(Instant.now());
            binding.setLastSyncRunId(runId);
            identities.update(binding);
            lifecycle.invalidate(binding, person.status(), runId);
            return PersonOutcome.SKIPPED;
        }
        String username = username(scope, person);
        if (!"SYNC".equals(mode)) {
            // Observations include the proposed organization even before local departments exist.
            var primary = store.departments.query(Criteria.of().eq("tenantId", tenantId)
                    .eq("runId", runId).eq("externalDepartmentId", person.primaryDepartmentId()),
                    new PageRequest(0, 1));
            if (primary.isEmpty()) return PersonOutcome.CONFLICT;
            if (binding == null)
                return accountAvailable(scope, person, username, admitted == null
                        ? primary.getFirst().getOrganizationId() : admitted.getFirst().getOrganizationId())
                        ? PersonOutcome.CREATED : PersonOutcome.CONFLICT;
            var accountLink = employeeAccounts.accountOfUser(binding.getUserId());
            if (accountLink == null || accounts.selectActiveRaw(binding.getUserId()) == null)
                return PersonOutcome.CONFLICT;
            var retainedEmployee = employees.selectActiveRaw(accountLink.getEmployeeId());
            return retainedEmployee == null || manualPrimaryConflict(retainedEmployee.getId())
                    || scope.getImportedPlacements() != null && !enabledImportedAccount(binding, retainedEmployee)
                    ? PersonOutcome.CONFLICT : PersonOutcome.REUSED;
        }
        var memberships = new ArrayList<DirectoryDepartmentMapping>();
        for (String id : admitted == null ? new LinkedHashSet<>(person.departmentIds()) : Set.<String>of()) {
            var observed =
                    store.departments.query(
                            Criteria.of()
                                    .eq("tenantId", tenantId)
                                    .eq("runId", runId)
                                    .eq("externalDepartmentId", id),
                            new PageRequest(0, 1));
            if (observed.isEmpty()) continue;
            var map = store.mapping(tenantId, scope.getProviderId(), id);
            if (map != null) memberships.add(map);
        }
        if (admitted != null) {
            memberships.clear();
            memberships.addAll(admitted);
        }
        if (memberships.isEmpty()) return PersonOutcome.CONFLICT;
        var primary =
                memberships.stream()
                        .filter(
                                m ->
                                        m.getExternalDepartmentId()
                                                .equals(person.primaryDepartmentId()))
                        .findFirst()
                        .orElse(memberships.getFirst());
        Employee employee;
        boolean creating = binding == null;
        if (creating) {
            if (!accountAvailable(scope, person, username, primary.getOrganizationId()))
                return PersonOutcome.CONFLICT;
            employee = new Employee();
            employee.setTitle(person.title());
            employee.setEmployeeNo(employeeNo(scope, person));
            employee.setOrganizationId(primary.getOrganizationId());
            employee.setDepartmentId(primary.getDepartmentId());
            employee.setMobile(person.mobile());
            employee.setEmail(person.email());
            employees.insert(employee);
            var account = new UserAccount();
            account.setUsername(username);
            account.setTitle(person.title());
            account.setPasswordStatus(PasswordStatus.NONE);
            accounts.insert(account);
            var link = new EmployeeAccount();
            link.setEmployeeId(employee.getId());
            link.setUserId(account.getId());
            employeeAccounts.insert(link);
            binding = new ExternalIdentity();
            binding.setUserId(account.getId());
            binding.setProviderId(provider.id());
            binding.setIdentityNamespace(provider.identityNamespace());
            binding.setExternalEnterpriseId(provider.externalEnterpriseId());
            binding.setExternalUserId(person.id());
            binding.setBoundAt(Instant.now());
            binding.setBindingSource(ExternalIdentityBindingSource.DIRECTORY_SYNC);
            binding.setDisplayName(person.title());
            binding.setSourceStatus(person.status());
            binding.setSourceCheckedAt(Instant.now());
            binding.setLastSyncRunId(runId);
            if (reviewed != null && scope.getImportedPlacements() != null)
                binding.setDirectoryActivationScopeId(scope.getId());
            identities.insert(binding);
        } else {
            var accountLink = employeeAccounts.accountOfUser(binding.getUserId());
            if (accountLink == null || accounts.selectActiveRaw(binding.getUserId()) == null)
                return PersonOutcome.CONFLICT;
            // Match aggregate writes: lock the employee row before its child partition.
            store.database.query("select id from iam_employee where tenant_id=? and id=? for update",
                    tenantId, accountLink.getEmployeeId());
            positions.lockParentMutation(accountLink.getEmployeeId());
            employee = employees.selectActiveRaw(accountLink.getEmployeeId());
            if (employee == null || manualPrimaryConflict(employee.getId())
                    || scope.getImportedPlacements() != null && !enabledImportedAccount(binding, employee))
                return PersonOutcome.CONFLICT;
            // Retire old primaries before moving the employee and creating the new primary.
            employee.setOrganizationId(primary.getOrganizationId());
            employee.setDepartmentId(primary.getDepartmentId());
            employee.setTitle(person.title());
            employee.setEmployeeNo(employeeNo(scope, person));
            employee.setMobile(person.mobile());
            employee.setEmail(person.email());
            updateOwned(run, employees, employee);
            var account = accounts.selectActiveRaw(binding.getUserId());
            account.setTitle(person.title());
            updateOwned(run, accounts, account);
            binding.setDisplayName(person.title());
            binding.setSourceStatus(person.status());
            binding.setSourceCheckedAt(Instant.now());
            binding.setLastSyncRunId(runId);
            if (binding.getDirectoryActivationScopeId() != null
                    && (reviewed == null || awaitingDirectoryActivation(binding))) {
                binding.setDirectoryActivationScopeId(reviewed == null ? null : scope.getId());
            }
            identities.update(binding);
        }
        if (!"active".equals(person.status())) {
            lifecycle.invalidate(binding, person.status(), runId);
            return creating ? PersonOutcome.CREATED : PersonOutcome.REUSED;
        }
        // Only source-owned positions participate. Local enablement is never restored.
        var retainedPositions = positions.listRaw(Criteria.of().eq("employeeId", employee.getId())
                .eq("source", "directory").eq("sourceProviderId", provider.id()),
                new PageRequest(0, Integer.MAX_VALUE));
        for (var old : retainedPositions) {
            boolean present = memberships.stream().anyMatch(m ->
                    m.getDepartmentId().equals(old.getDepartmentId())
                            && scope.getPositionId().equals(old.getPositionId()));
            boolean primaryNow = present && primary.getDepartmentId().equals(old.getDepartmentId());
            if (!present || Boolean.TRUE.equals(old.getPrimaryPosition()) && !primaryNow) {
                lifecycle.retire(old, present ? "active" : "retired", runId);
            }
        }
        for (var membership : memberships) {
            var position =
                    positions
                            .listRaw(
                                    Criteria.of()
                                            .eq("employeeId", employee.getId())
                                            .eq("source", "directory")
                                            .eq("sourceProviderId", provider.id())
                                            .eq("departmentId", membership.getDepartmentId())
                                            .eq("positionId", scope.getPositionId()),
                                    new PageRequest(0, 1))
                            .stream()
                            .findFirst()
                            .orElse(null);
            boolean fresh = position == null;
            if (fresh) {
                position = new EmployeePosition();
                position.setEmployeeId(employee.getId());
                position.setSource("directory");
                position.setSourceProviderId(provider.id());
                position.setExternalDepartmentId(membership.getExternalDepartmentId());
                position.setOrganizationId(membership.getOrganizationId());
                position.setDepartmentId(membership.getDepartmentId());
                position.setPositionId(scope.getPositionId());
                position.setPrimaryPosition(membership == primary);
            }
            position.setPrimaryDepartmentSource(membership == primary ? primarySource : null);
            position.setSourceStatus(person.status());
            position.setLastSyncRunId(runId);
            if (fresh) {
                // Enabled reference validation must not restore a disabled employee or create
                // grants beneath it.
                if (!Boolean.TRUE.equals(employee.getEnabled())) continue;
                positions.insert(position);
            } else {
                var retained = position;
                VersionedRecordMutation.update(
                        positions.getDao(),
                        () -> positions.selectActiveRaw(retained.getId()),
                        row -> {
                            row.setSourceStatus(person.status());
                            row.setPrimaryPosition(membership == primary);
                            row.setPrimaryDepartmentSource(membership == primary ? primarySource : null);
                            row.setLastSyncRunId(runId);
                        });
            }
            roles.retainDirectoryEmploymentRole(position.getId(), provider.id(),
                    membership == primary ? scope.getRoleId() : null);
            // The retained object may have changed primary status in the internal mutation above.
            position.setPrimaryPosition(membership == primary);
            if (scope.getRoleId() != null
                    && Boolean.TRUE.equals(position.getPrimaryPosition())
                    && Boolean.TRUE.equals(position.getEnabled())
                    && Boolean.TRUE.equals(employee.getEnabled())) {
                configuration.validateRole(scope.getRoleId());
                roles.ensureDirectoryEmploymentRole(scope.getRoleId(), position.getId(), provider.id());
            }
        }
        return creating ? PersonOutcome.CREATED : PersonOutcome.REUSED;
    }

    private boolean enabledImportedAccount(ExternalIdentity binding, Employee employee) {
        var account = accounts.selectActiveRaw(binding.getUserId());
        return account != null && Boolean.TRUE.equals(account.getEnabled()) && Boolean.TRUE.equals(employee.getEnabled());
    }

    private boolean accountAvailable(DirectorySyncScope scope, ExternalDirectoryProtocol.Person person,
            String username, String organizationId) {
        return usernameAvailable(username) && employees.listRaw(
                Criteria.of().eq("organizationId", organizationId).eq("employeeNo", employeeNo(scope, person)),
                new PageRequest(0, 1)).isEmpty();
    }

    private boolean awaitingDirectoryActivation(ExternalIdentity binding) {
        if (binding.getDirectoryActivationScopeId() == null) return false;
        var proposal = store.scopes.findById(binding.getDirectoryActivationScopeId());
        return proposal == null || proposal.getActivatedAt() == null
                || !Objects.equals(binding.getTenantId(), proposal.getTenantId())
                || !Objects.equals(binding.getProviderId(), proposal.getProviderId());
    }

    /** One stable keyset page per fenced transaction. The cursor commits with source retirement. */
    void finalizeMissing(DirectorySyncRun run, DirectorySyncScope scope, DirectorySyncJob.Cursor cursor) {
        var query = Criteria.of().eq("providerId", scope.getProviderId())
                .eq("bindingSource", ExternalIdentityBindingSource.DIRECTORY_SYNC);
        if (cursor.bindingRow != null) query.gt("id", cursor.bindingRow);
        var batch = identities.listRaw(query, new PageRequest(0, 1), Sort.asc("id"));
        if (batch.isEmpty()) {
            cursor.phase = "FINISHED";
            return;
        }
        var binding = batch.getFirst();
        if (!Objects.equals(cursor.processingBindingRow, binding.getId())) {
            cursor.processingBindingRow = binding.getId();
            cursor.bindingPositionRow = null;
        }
        if (store.seen.query(Criteria.of().eq("tenantId", run.getTenantId())
                .eq("runId", run.getId()).eq("externalUserId", binding.getExternalUserId()),
                new PageRequest(0, 1)).isEmpty() && !awaitingDirectoryActivation(binding)) {
            if (!"missing".equals(binding.getSourceStatus())) {
                binding.setSourceStatus("missing");
                binding.setSourceCheckedAt(Instant.now());
                identities.update(binding);
            }
            lifecycle.revoke(binding, "missing");
            cursor.bindingPositionRow = lifecycle.retireBatch(binding, "missing", run.getId(), cursor.bindingPositionRow);
            if (cursor.bindingPositionRow != null) return;
        }
        cursor.bindingRow = binding.getId();
        cursor.processingBindingRow = null;
        cursor.bindingPositionRow = null;
    }

    private boolean manualPrimaryConflict(String employeeId) {
        return !positions.listRaw(Criteria.of().eq("employeeId", employeeId).eq("source", "manual")
                .eq("primaryPosition", true).eq("enabled", true), new PageRequest(0, 1)).isEmpty();
    }

    private String username(DirectorySyncScope scope, ExternalDirectoryProtocol.Person person) {
        String number = person.employeeNo();
        // Employee numbers are only unique within an organization. Check the entire tenant before
        // selecting a username.
        if (number != null
                && !number.isBlank()
                && number.length() <= 64
                && employees
                        .listRaw(Criteria.of().eq("employeeNo", number), new PageRequest(0, 2))
                        .isEmpty()
                && usernameAvailable(number)) return number;
        return "ext_" + digest(scope.getProviderId() + ":" + person.id());
    }

    private String employeeNo(DirectorySyncScope scope, ExternalDirectoryProtocol.Person person) {
        return person.employeeNo() == null || person.employeeNo().isBlank()
                ? "ext_" + digest(scope.getProviderId() + ":" + person.id())
                : person.employeeNo();
    }

    private boolean usernameAvailable(String name) {
        return accounts.listRaw(Criteria.of().eq("username", name), new PageRequest(0, 1))
                .isEmpty();
    }

    static String digest(String text) {
        try {
            return HexFormat.of()
                    .formatHex(
                            MessageDigest.getInstance("SHA-256")
                                    .digest(text.getBytes(StandardCharsets.UTF_8)))
                    .substring(0, 32);
        } catch (Exception impossible) {
            throw new IllegalStateException(impossible);
        }
    }
}
