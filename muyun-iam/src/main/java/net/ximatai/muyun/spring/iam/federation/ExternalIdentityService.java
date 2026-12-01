package net.ximatai.muyun.spring.iam.federation;

import net.ximatai.muyun.database.core.orm.Criteria;
import net.ximatai.muyun.database.core.orm.PageRequest;
import net.ximatai.muyun.database.core.orm.Sort;
import net.ximatai.muyun.spring.ability.DisablePlatformOperations;
import net.ximatai.muyun.spring.ability.TenantActiveScopedService;
import net.ximatai.muyun.spring.ability.VersionedRecordMutation;
import net.ximatai.muyun.spring.ability.query.QueryAbility;
import net.ximatai.muyun.spring.ability.query.QueryDescriptor;
import net.ximatai.muyun.spring.ability.query.QueryDescriptors;
import net.ximatai.muyun.spring.common.platform.PlatformAction;
import net.ximatai.muyun.spring.common.tenant.ActiveTenantVerifier;
import net.ximatai.muyun.spring.common.tenant.TenantContext;
import net.ximatai.muyun.spring.iam.user.UserSessionRevocationService;

import org.springframework.stereotype.Service;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.function.Supplier;

/**
 * Bindings between external identities and local accounts. Bindings are only created by verified
 * federation flows, never through the generic create or update entries; administrators may remove them.
 */
@Service
@ConditionalOnExternalIdentityFederation
@DisablePlatformOperations({PlatformAction.CREATE, PlatformAction.UPDATE, PlatformAction.BATCH_DELETE})
public class ExternalIdentityService extends TenantActiveScopedService<ExternalIdentity> implements
        QueryAbility<ExternalIdentity> {
    public static final String MODULE_ALIAS = "iam.external_identity";
    private static final PageRequest ALL = new PageRequest(0, Integer.MAX_VALUE);

    private final UserSessionRevocationService revocations;
    private final DirectoryRebindBlockDao rebindBlocks;
    private final DirectorySyncStore directory;
    private final DirectorySourceLifecycle sourceLifecycle;

    public ExternalIdentityService(ExternalIdentityDao dao, ActiveTenantVerifier activeTenantVerifier,
                                   UserSessionRevocationService revocations, DirectoryRebindBlockDao rebindBlocks,
                                   DirectorySyncStore directory, DirectorySourceLifecycle sourceLifecycle) {
        super(MODULE_ALIAS, ExternalIdentity.class, dao, activeTenantVerifier);
        this.revocations = Objects.requireNonNull(revocations, "revocations");
        this.rebindBlocks = Objects.requireNonNull(rebindBlocks, "rebindBlocks");
        this.directory = Objects.requireNonNull(directory, "directory");
        this.sourceLifecycle = Objects.requireNonNull(sourceLifecycle, "sourceLifecycle");
    }

    @Override
    public QueryDescriptor queryDescriptor() {
        return QueryDescriptors.fromModel(MODULE_ALIAS, ExternalIdentity.class,
                List.of("id", "userId", "providerId", "externalUserId", "displayName", "bindingSource", "boundAt",
                        "lastAuthenticatedAt", "createdAt"),
                Sort.desc("boundAt"));
    }

    /** Looks up the binding of an external identity in the current tenant scope. */
    Optional<ExternalIdentity> findByExternalIdentity(String identityNamespace, String externalEnterpriseId,
                                                      String externalUserId) {
        return Optional.ofNullable(findOne(Criteria.of()
                .eq("identityNamespace", identityNamespace)
                .eq("externalEnterpriseId", externalEnterpriseId)
                .eq("externalUserId", externalUserId)));
    }

    <R> R inAdmissionTransaction(Supplier<R> work) {
        return inMutationTransaction(work);
    }

    /** Stamps a successful sign-in through the binding; internal state, not a business edit. */
    void recordAuthentication(String identityId, Instant at) {
        VersionedRecordMutation.update(getDao(), () -> selectActiveRaw(identityId),
                binding -> binding.setLastAuthenticatedAt(at));
    }

    void lockSource(String tenantId, String providerId) {
        directory.lock(Map.of("tenantId", tenantId, "providerId", providerId));
    }

    /** Same tenant/source lock as synchronization, before CRUD takes the binding row lock. */
    @Override
    public void beforeDelete(String id) {
        var binding = selectActiveRaw(id);
        if (binding != null) {
            lockSource(binding.getTenantId(), binding.getProviderId());
        }
    }

    @Override
    public void afterDelete(String id, ExternalIdentity binding, int deleted) {
        if (deleted < 1 || binding == null) return;
        if (!isAutoRebindBlocked(binding.getProviderId(), binding.getExternalUserId())) {
            var block = new DirectoryRebindBlock();
            block.setTenantId(binding.getTenantId());
            block.setProviderId(binding.getProviderId());
            block.setExternalUserId(binding.getExternalUserId());
            if (binding.getBindingSource() == ExternalIdentityBindingSource.DIRECTORY_SYNC)
                block.setDirectoryUserId(binding.getUserId());
            DirectorySyncStore.insert(rebindBlocks, block);
        }
        if (binding.getBindingSource() == ExternalIdentityBindingSource.DIRECTORY_SYNC)
            sourceLifecycle.invalidate(binding, "unbound", null);
        else revocations.revokeUserSessions(binding.getUserId(), "external identity unbound");
    }

    public boolean isAutoRebindBlocked(String providerId, String externalUserId) {
        return !rebindBlocks.query(Criteria.of().eq("tenantId", TenantContext.currentTenantId().orElseThrow())
                .eq("providerId", providerId).eq("externalUserId", externalUserId), new PageRequest(0, 1)).isEmpty();
    }

    /** Only the original account may resume ownership of previously synchronized employment. */
    boolean resumesDirectoryManagement(String providerId, String externalUserId, String userId) {
        return rebindBlocks.query(Criteria.of().eq("tenantId", TenantContext.currentTenantId().orElseThrow())
                .eq("providerId", providerId).eq("externalUserId", externalUserId)
                .eq("directoryUserId", userId), new PageRequest(0, 1)).size() == 1;
    }

    /** A verified explicit bind restores consent to subsequent directory management. Caller owns the source lock. */
    void clearAutoRebindBlock(String providerId, String externalUserId) {
        rebindBlocks.query(Criteria.of()
                        .eq("tenantId", TenantContext.currentTenantId().orElseThrow())
                        .eq("providerId", providerId).eq("externalUserId", externalUserId), new PageRequest(0, 1))
                .forEach(block -> rebindBlocks.deleteById(block.getId()));
    }

    /** Bindings of one account in the current tenant scope. */
    public List<ExternalIdentity> bindingsOfUser(String userId) {
        return list(Criteria.of().eq("userId", userId), ALL);
    }
}
