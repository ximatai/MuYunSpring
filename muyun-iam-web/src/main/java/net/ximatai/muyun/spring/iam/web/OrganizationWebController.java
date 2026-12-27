package net.ximatai.muyun.spring.iam.web;

import net.ximatai.muyun.spring.common.platform.CustomActionEndpoint;
import net.ximatai.muyun.spring.common.platform.PlatformActionLevel;
import net.ximatai.muyun.spring.iam.organization.OrganizationModulePolicy;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import jakarta.servlet.http.HttpServletRequest;
import net.ximatai.muyun.database.core.orm.Criteria;
import net.ximatai.muyun.spring.platform.web.StaticModuleOpenApi;
import net.ximatai.muyun.spring.platform.web.CrudWeb;
import net.ximatai.muyun.spring.platform.web.ModuleUiDefinition;
import net.ximatai.muyun.spring.platform.web.PageTemplates;
import net.ximatai.muyun.spring.web.TreeScope;
import net.ximatai.muyun.spring.web.MutationTenantScopeResolver;
import net.ximatai.muyun.spring.web.ScopedTreeWebProjectionPolicy;
import net.ximatai.muyun.spring.platform.web.StaticModuleUiContributor;
import net.ximatai.muyun.spring.web.TreeWebQuerySupport;
import net.ximatai.muyun.spring.web.WebSupport;
import net.ximatai.muyun.spring.web.NavigatorReferenceWeb;
import net.ximatai.muyun.spring.web.NavigatorReferenceTreeWeb;
import net.ximatai.muyun.spring.platform.module.PlatformStaticModule;
import net.ximatai.muyun.spring.platform.web.PlatformMenu;
import net.ximatai.muyun.spring.platform.web.PlatformMenuGroups;
import net.ximatai.muyun.spring.common.exception.PlatformException;
import net.ximatai.muyun.spring.common.schema.StandardEntitySchema;
import net.ximatai.muyun.spring.common.tenant.TenantContext;
import net.ximatai.muyun.spring.iam.organization.Organization;
import net.ximatai.muyun.spring.iam.organization.OrganizationService;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.Optional;

@RestController
@PlatformStaticModule(application = net.ximatai.muyun.spring.iam.application.IamApplication.class, alias = "iam.organization", title = "机构管理")
@StaticModuleOpenApi
@PlatformMenu(parent = PlatformMenuGroups.IDENTITY, order = 20)
@RequestMapping("/iam.organization")
public class OrganizationWebController extends WebSupport<OrganizationService> implements
        CrudWeb<Organization, OrganizationService>,
        NavigatorReferenceWeb<Organization, OrganizationService>,
        NavigatorReferenceTreeWeb<Organization, OrganizationService>,
        ScopedTreeWebProjectionPolicy<Organization, OrganizationService>,
        MutationTenantScopeResolver<Organization>,
        StaticModuleUiContributor {
    @Autowired
    private OrganizationModulePolicy modulePolicy;

    @GetMapping("/{id}/module-access")
    @CustomActionEndpoint(value = "manageModuleAccess", title = "模块开放",
            level = PlatformActionLevel.RECORD, dataAuth = true)
    public OrganizationModulePolicy.Overview moduleAccess(
            @PathVariable String id) {
        return modulePolicy.overview(id);
    }

    @PostMapping("/{id}/module-access")
    @CustomActionEndpoint(value = "manageModuleAccess", title = "模块开放",
            level = PlatformActionLevel.RECORD, dataAuth = true)
    public OrganizationModulePolicy.Overview changeModuleAccess(
            @PathVariable String id,
            @RequestBody OrganizationModulePolicy.Change change) {
        return modulePolicy.change(id, change);
    }

    @Override
    public ModuleUiDefinition moduleUiDefinition() {
        return ModuleUiDefinition.builder(OrganizationService.MODULE_ALIAS)
                .page(PageTemplates.treeManagement(page -> page
                        .detail(detail -> detail
                                .emptyDescription("请选择机构，或新建根机构")
                                .editor(form -> form
                                        .title("机构档案")
                                        .field("title", field -> field.label("机构名称").required())
                                        .field("code", field -> field.label("机构编码").required())
                                        .field("organizationType", field -> field.label("机构类型"))
                                        .field("parentId", field -> field.label("上级机构").recordPicker())
                                        .field("managerEmployeeId", field -> field.label("机构负责人").recordPicker())
                        .field("enabled", field -> field.label("启用状态").enabledStatus())))
                        .traits(traits -> traits.operations(operations -> operations.standardCrud().enabledLifecycle()))))
                .build();
    }

    @Override
    public TreeScope treeScope(HttpServletRequest request) {
        String tenantId = resolveTreeTenantId(TreeWebQuerySupport.externalQueryText(request, "tenantId"));
        if (tenantId == null) {
            return TreeScope.none();
        }
        return TreeScope.tenant(Criteria.of().eq(StandardEntitySchema.TENANT_ID_FIELD, tenantId), tenantId);
    }

    @Override
    public Optional<String> tenantIdForCreate(Organization record) {
        return tenantIdOf(record);
    }

    @Override
    public Optional<String> tenantIdForUpdate(String id, Organization record) {
        Organization existing = service().select(id);
        return tenantIdOf(existing == null ? record : existing);
    }

    @Override
    public Optional<String> tenantIdForExistingRecord(String id) {
        return tenantIdOf(service().select(id));
    }

    private String resolveTreeTenantId(String requestedTenantId) {
        String normalized = requestedTenantId == null || requestedTenantId.isBlank()
                ? null
                : requestedTenantId.trim();
        if (TenantContext.isSystem()) {
            return normalized;
        }
        String currentTenantId = TenantContext.currentTenantId()
                .orElseThrow(() -> new PlatformException("iam.organization tree requires tenant context"));
        if (normalized != null && !currentTenantId.equals(normalized)) {
            throw new PlatformException("organization tree tenantId must match current tenant");
        }
        return currentTenantId;
    }

    private Optional<String> tenantIdOf(Organization organization) {
        return Optional.ofNullable(organization == null ? null : organization.getTenantId())
                .filter(value -> !value.isBlank());
    }
}
