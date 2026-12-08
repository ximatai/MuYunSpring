package net.ximatai.muyun.spring.iam.tenant;

import net.ximatai.muyun.spring.ability.AbstractAbilityService;
import net.ximatai.muyun.spring.ability.EnableAbility;
import net.ximatai.muyun.spring.ability.GlobalScopedAbility;
import net.ximatai.muyun.spring.ability.OptimisticLockException;
import net.ximatai.muyun.spring.ability.RecycleBinAbility;
import net.ximatai.muyun.spring.ability.SortAbility;
import net.ximatai.muyun.spring.ability.SystemManagedAbility;
import net.ximatai.muyun.spring.ability.child.ChildRelation;
import net.ximatai.muyun.spring.ability.child.ChildrenAbility;
import net.ximatai.muyun.spring.ability.deletion.DeletionRecoveryAbility;
import net.ximatai.muyun.spring.ability.reference.ReferenceAbility;
import net.ximatai.muyun.spring.ability.query.QueryAbility;
import net.ximatai.muyun.spring.ability.query.QueryDescriptor;
import net.ximatai.muyun.spring.ability.query.QueryDescriptors;
import net.ximatai.muyun.database.core.orm.Sort;
import net.ximatai.muyun.spring.common.tenant.ActiveTenantVerifier;
import net.ximatai.muyun.spring.common.tenant.TenantCreationProvisioner;
import net.ximatai.muyun.spring.common.exception.PlatformErrorCodes;
import net.ximatai.muyun.spring.common.exception.PlatformErrors;
import net.ximatai.muyun.spring.common.exception.PlatformAccessDeniedException;
import net.ximatai.muyun.spring.common.identity.CurrentUserContext;
import net.ximatai.muyun.spring.common.model.contract.EntityContract;
import net.ximatai.muyun.spring.common.util.PlatformNameRules;
import net.ximatai.muyun.spring.platform.attachment.ManagedFileAssetService;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Service;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

@Service
public class TenantService extends AbstractAbilityService<Tenant> implements
        SystemManagedAbility<Tenant>,
        GlobalScopedAbility<Tenant>,
        RecycleBinAbility<Tenant>,
        DeletionRecoveryAbility<Tenant>,
        EnableAbility<Tenant>,
        SortAbility<Tenant>,
        ReferenceAbility<Tenant>,
        QueryAbility<Tenant>,
        ChildrenAbility<Tenant>,
        ActiveTenantVerifier {

    public static final String MODULE_ALIAS = "iam.tenant";
    private final ObjectProvider<TenantCreationProvisioner> creationProvisioners;
    private final TenantApplicationService tenantApplicationService;
    private final ManagedFileAssetService managedFileAssetService;

    public TenantService(TenantDao tenantDao,
                         ObjectProvider<TenantCreationProvisioner> creationProvisioners,
                         TenantApplicationService tenantApplicationService,
                         ManagedFileAssetService managedFileAssetService) {
        super(MODULE_ALIAS, Tenant.class, tenantDao);
        this.creationProvisioners = Objects.requireNonNull(creationProvisioners, "creationProvisioners");
        this.tenantApplicationService = Objects.requireNonNull(tenantApplicationService, "tenantApplicationService");
        this.managedFileAssetService = Objects.requireNonNull(managedFileAssetService, "managedFileAssetService");
    }

    @Override
    public QueryDescriptor queryDescriptor() {
        return QueryDescriptors.fromModel(MODULE_ALIAS, Tenant.class,
                List.of("id", "title", "enabled", "sortOrder", "createdAt", "updatedAt"),
                Sort.asc("sortOrder"),
                Sort.asc("title"));
    }

    @Override
    public void normalizeBeforeMutation(Tenant tenant) {
        tenant.setAlias(requireTenantAlias(tenant.getAlias()));
        tenant.setTenantId(null);
        if (tenant.getWorkbenchBrandMode() == null) {
            tenant.setWorkbenchBrandMode(TenantWorkbenchBrandMode.LOGO_WITH_TITLE);
        }
        validateWorkbenchBranding(tenant);
    }

    @Override
    public void beforeInsert(Tenant tenant) {
        retainOrChangeWorkbenchTheme(tenant, null);
        Tenant existing = selectIgnoreSoftDelete(tenant.getId());
        if (existing != null && Boolean.TRUE.equals(existing.getDeleted())) {
            Map<String, Object> details = new LinkedHashMap<>();
            details.put("resourceModuleAlias", MODULE_ALIAS);
            details.put("resourceRecordId", existing.getId());
            if (existing.getDeletedAt() != null) {
                details.put("deletedAt", existing.getDeletedAt());
            }
            details.put("recoveryAvailable", Boolean.TRUE);
            throw PlatformErrors.conflict(PlatformErrorCodes.RESOURCE_SOFT_DELETED_CONFLICT,
                    "Tenant alias is retained by a soft-deleted tenant; restore it from the recycle bin before creating it again",
                    details);
        }
    }

    @Override
    public void beforeUpdate(Tenant tenant, Tenant existing) {
        retainOrChangeWorkbenchTheme(tenant, existing == null ? null : existing.getWorkbenchThemePolicy());
    }

    private void retainOrChangeWorkbenchTheme(Tenant tenant, String previous) {
        String submitted = tenant.getWorkbenchThemePolicy();
        // Tenant profile updates preserve this field. Only the theme action submits a JSON null to clear it.
        if (submitted == null || Objects.equals(submitted, previous)) {
            tenant.setWorkbenchThemePolicy(previous);
            return;
        }
        if (CurrentUserContext.currentUser().filter(user -> !user.system()).isPresent()) {
            throw new PlatformAccessDeniedException("Workbench theme management requires platform administrator");
        }
        tenant.setWorkbenchThemePolicy(
                TenantWorkbenchThemePolicy.serialize(TenantWorkbenchThemePolicy.parse(submitted)));
    }

    /** Versioned configuration for the platform administrator editing a target tenant. */
    public WorkbenchThemeSettings readWorkbenchThemeSettings(String tenantId) {
        requireWorkbenchThemeAdministrator();
        return themeSettings(requireActiveTenant(tenantId));
    }

    /** Writes only theme configuration through the standard tenant mutation lifecycle. */
    public WorkbenchThemeSettings saveWorkbenchThemeSettings(String tenantId, Integer version, String policy) {
        requireWorkbenchThemeAdministrator();
        if (version == null || version < 0 || policy == null) {
            throw PlatformErrors.badRequest(PlatformErrorCodes.VALIDATION_FAILED,
                    "Workbench theme version and policy are required");
        }
        return inMutationTransaction(() -> {
            Tenant draft = requireActiveTenant(tenantId);
            if (!version.equals(draft.getVersion())) {
                throw new OptimisticLockException("record version conflict: " + tenantId);
            }
            draft.setWorkbenchThemePolicy(policy);
            if (update(draft) != 1) {
                throw new OptimisticLockException("record version conflict: " + tenantId);
            }
            return themeSettings(draft);
        });
    }

    private void requireWorkbenchThemeAdministrator() {
        if (CurrentUserContext.currentUser().filter(user -> user.system() && !user.passwordChangeRequired()).isEmpty()) {
            throw new PlatformAccessDeniedException("Workbench theme management requires platform administrator");
        }
    }

    private WorkbenchThemeSettings themeSettings(Tenant tenant) {
        return new WorkbenchThemeSettings(tenant.getVersion(),
                TenantWorkbenchThemePolicy.parse(tenant.getWorkbenchThemePolicy()));
    }

    public record WorkbenchThemeSettings(Integer version, TenantWorkbenchThemePolicy policy) {}

    /** Workbench settings for the authenticated tenant, independent of execution tenant selection. */
    public TenantWorkbenchThemePolicy workbenchThemePolicy(String authenticatedTenantId) {
        Tenant tenant = selectIgnoreSoftDelete(requireTenantAlias(authenticatedTenantId));
        return tenant == null || Boolean.TRUE.equals(tenant.getDeleted()) || !Boolean.TRUE.equals(tenant.getEnabled())
                ? null : TenantWorkbenchThemePolicy.parse(tenant.getWorkbenchThemePolicy());
    }

    @Override
    public void afterInsert(String id, Tenant tenant) {
        notifyTenantCreated(id);
    }

    /** Replays idempotent initialization for an active tenant in a system mutation transaction. */
    public void provisionTenant(String tenantId) {
        inMutationTransaction(() -> {
            requireSystemMutationContext();
            Tenant tenant = requireActiveTenant(tenantId);
            notifyTenantCreated(tenant.getId());
            return null;
        });
    }

    private void notifyTenantCreated(String tenantId) {
        creationProvisioners.orderedStream().forEach(provisioner -> provisioner.afterTenantCreated(tenantId));
    }

    public Tenant requireActiveTenant(String tenantAlias) {
        String alias = requireTenantAlias(tenantAlias);
        return requireEnabled(alias, "Tenant is not active: " + alias);
    }

    /** Returns the small, session-scoped branding projection used by the workbench shell. */
    public TenantBranding branding(String tenantAlias) {
        Tenant tenant = selectIgnoreSoftDelete(requireTenantAlias(tenantAlias));
        if (tenant == null) return TenantBranding.empty();
        return branding(tenant, tenant.getWorkbenchTitle());
    }

    public TenantBranding loginBranding(String tenantAlias) {
        Tenant tenant = requireActiveTenant(tenantAlias);
        String title = tenant.getWorkbenchTitle();
        return branding(tenant, title == null || title.isBlank() ? tenant.getTitle() : title);
    }

    private TenantBranding branding(Tenant tenant, String title) {
        return new TenantBranding(contentOf(tenant.getId(), tenant.getLightLogoAssetId()),
                contentOf(tenant.getId(), tenant.getDarkLogoAssetId()), tenant.getWorkbenchBrandMode() == null
                ? TenantWorkbenchBrandMode.LOGO_WITH_TITLE.getCode() : tenant.getWorkbenchBrandMode().getCode(),
                title, tenant.getWorkbenchSubtitle());
    }

    @Override
    public void beforeRecycleBinQuery() {
        requireSystemMutationContext();
    }

    @Override
    public void beforeRecycleBinRestore() {
        requireSystemMutationContext();
    }

    @Override
    public void verifyActiveTenant(String tenantId) {
        requireActiveTenant(tenantId);
    }

    @Override
    public List<ChildRelation<? extends EntityContract, Tenant>> childRelations() {
        return List.of(childRelation(tenantApplicationService));
    }

    /** The tenant explicitly owns its application child relation. */
    @Override
    public boolean usesAutomaticChildRelations() {
        return false;
    }

    private String requireTenantAlias(String alias) {
        return PlatformNameRules.requireIdentifier(alias, "tenantAlias");
    }

    private String contentOf(String tenantId, String assetId) {
        return assetId == null || assetId.isBlank() ? null : managedFileAssetService.readInlineContent(tenantId, assetId);
    }

    private void validateWorkbenchBranding(Tenant tenant) {
        if (tenant.getWorkbenchBrandMode() != TenantWorkbenchBrandMode.LOGO_WITH_TITLE) {
            return;
        }
        requireSquareLogo(tenant.getId(), tenant.getLightLogoAssetId(), "展示 Logo（默认）");
        requireSquareLogo(tenant.getId(), tenant.getDarkLogoAssetId(), "展示 Logo（暗色模式）");
    }

    private void requireSquareLogo(String tenantId, String assetId, String fieldLabel) {
        if (assetId == null || assetId.isBlank()) return;
        var metadata = managedFileAssetService.readReferenceMetadata(tenantId, assetId);
        if (metadata.imageWidth() == null || metadata.imageHeight() == null) {
            throw PlatformErrors.badRequest(PlatformErrorCodes.VALIDATION_FAILED, fieldLabel + "缺少图片尺寸信息");
        }
        double ratio = (double) metadata.imageWidth() / metadata.imageHeight();
        if (ratio < 0.9 || ratio > 1.1) {
            throw PlatformErrors.badRequest(PlatformErrorCodes.VALIDATION_FAILED,
                    fieldLabel + "在“Logo + 标题”模式下必须为正方形图片");
        }
    }
}
