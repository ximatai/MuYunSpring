package net.ximatai.muyun.spring.iam.web;

import net.ximatai.muyun.spring.common.platform.CustomActionEndpoint;
import net.ximatai.muyun.spring.common.platform.PlatformActionLevel;
import net.ximatai.muyun.spring.iam.application.IamApplication;
import net.ximatai.muyun.spring.iam.federation.ConditionalOnExternalIdentityFederation;
import net.ximatai.muyun.spring.iam.federation.TenantIdentityPolicy;
import net.ximatai.muyun.spring.iam.federation.TenantIdentityPolicyService;
import net.ximatai.muyun.spring.platform.module.PlatformStaticModule;
import net.ximatai.muyun.spring.platform.web.CrudWeb;
import net.ximatai.muyun.spring.platform.web.ModuleUiDefinition;
import net.ximatai.muyun.spring.platform.web.PageTemplates;
import net.ximatai.muyun.spring.platform.web.PlatformMenu;
import net.ximatai.muyun.spring.platform.web.PlatformMenuGroups;
import net.ximatai.muyun.spring.platform.web.StaticModuleUiContributor;
import net.ximatai.muyun.spring.platform.web.StaticModuleWebControllerAdapter;

import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.GetMapping;
import java.util.List;
import net.ximatai.muyun.spring.iam.federation.DirectorySyncConfiguration;
import net.ximatai.muyun.spring.iam.federation.DirectoryOrganizationImportService;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import java.util.Map;
import org.springframework.web.bind.annotation.RestController;

/** Tenant administrators choose which identity providers their users may sign in or bind with. */
@RestController
@ConditionalOnExternalIdentityFederation
@PlatformStaticModule(
        application = IamApplication.class,
        alias = TenantIdentityPolicyService.MODULE_ALIAS,
        title = "外部登录方式")
@PlatformMenu(parent = PlatformMenuGroups.SETTINGS, title = "外部登录方式", order = 31)
@RequestMapping("/iam.tenant_identity_policy")
public class TenantIdentityPolicyWebController
        extends StaticModuleWebControllerAdapter<TenantIdentityPolicyService>
        implements CrudWeb<TenantIdentityPolicy, TenantIdentityPolicyService>,
                StaticModuleUiContributor {
    private final DirectoryOrganizationImportService organizationImport;

    public TenantIdentityPolicyWebController(DirectoryOrganizationImportService organizationImport) {
        this.organizationImport = organizationImport;
    }

    @PostMapping("/initialization/{tenantId}/organization-root")
    @CustomActionEndpoint(value = "verifyOrganizationImportRoot", title = "Verify organization import root", level = PlatformActionLevel.LIST)
    public Object verifyOrganizationImportRoot(@PathVariable String tenantId,
            @RequestBody DirectoryOrganizationImportService.Source source) {
        return organizationImport.verifyRoot(tenantId, source);
    }

    @PostMapping("/initialization/{tenantId}/organization-browse")
    @CustomActionEndpoint(value = "browseOrganizationSources", title = "Browse permitted organization branches", level = PlatformActionLevel.LIST)
    public DirectoryOrganizationImportService.Browse browseOrganizationSources(@PathVariable String tenantId,
            @RequestBody DirectoryOrganizationImportService.Source source) {
        return organizationImport.browse(tenantId, source);
    }

    @PostMapping("/initialization/{tenantId}/organization-discovery")
    @CustomActionEndpoint(value = "discoverOrganizationSources", title = "Browse the external application directory", level = PlatformActionLevel.LIST)
    public DirectoryOrganizationImportService.Discovery discoverOrganizationSources(@PathVariable String tenantId,
            @RequestBody DirectoryOrganizationImportService.Source source) {
        return organizationImport.discover(tenantId, source);
    }

    @PostMapping("/initialization/{tenantId}/organization-tree")
    @CustomActionEndpoint(value = "readOrganizationImportTree", title = "Read approved organization tree", level = PlatformActionLevel.LIST)
    public DirectoryOrganizationImportService.Tree readOrganizationImportTree(@PathVariable String tenantId,
            @RequestBody DirectoryOrganizationImportService.Source source) {
        return organizationImport.tree(tenantId, source);
    }

    @PostMapping("/initialization/{tenantId}/organization-preview")
    @CustomActionEndpoint(value = "previewOrganizationImport", title = "Preview organization import", level = PlatformActionLevel.LIST)
    public DirectoryOrganizationImportService.Preview previewOrganizationImport(@PathVariable String tenantId,
            @RequestBody DirectoryOrganizationImportService.Selection selection) {
        return organizationImport.preview(tenantId, selection);
    }

    public record OrganizationImportConfirmation(DirectoryOrganizationImportService.Selection selection, String fingerprint) {}

    public record ImportedSource(String providerId, String rootId, java.util.List<String> additionalRootIds) {}

    @PostMapping("/initialization/{tenantId}/imported-options")
    @CustomActionEndpoint(value = "importedInitializationOptions", title = "Imported personnel placement options", level = PlatformActionLevel.LIST)
    public Object importedInitializationOptions(@PathVariable String tenantId, @RequestBody ImportedSource request) {
        return service().importedInitializationOptions(tenantId, request.providerId(), request.rootId(), request.additionalRootIds());
    }

    @PostMapping("/initialization/{tenantId}/stage-imported")
    @CustomActionEndpoint(value = "stageImportedInitialization", title = "Stage imported personnel initialization", level = PlatformActionLevel.LIST)
    public String stageImportedInitialization(@PathVariable String tenantId,
            @RequestParam(name = "expectedScopeId", required = false) String expectedScopeId,
            @RequestParam(name = "startPreview", defaultValue = "false") boolean startPreview,
            @RequestBody TenantIdentityPolicyService.ImportedInitializationRequest request) {
        return service().stageImportedInitialization(tenantId, request, expectedScopeId, startPreview);
    }

    @PostMapping("/initialization/{tenantId}/imported-people")
    @CustomActionEndpoint(value = "importedInitializationPeople", title = "Review imported personnel initialization", level = PlatformActionLevel.LIST)
    public DirectorySyncConfiguration.ImportedPeoplePage importedPeople(@PathVariable String tenantId,
            @RequestBody TenantIdentityPolicyService.ImportedPeopleRequest request) {
        return service().importedPeople(tenantId, request);
    }

    @PostMapping("/initialization/{tenantId}/organization-import")
    @CustomActionEndpoint(value = "confirmOrganizationImport", title = "Confirm organization import", level = PlatformActionLevel.LIST)
    public DirectoryOrganizationImportService.Result confirmOrganizationImport(@PathVariable String tenantId,
            @RequestBody OrganizationImportConfirmation request) {
        return organizationImport.apply(tenantId, request.selection(), request.fingerprint());
    }

    @PostMapping("/{id}/preview")
    @CustomActionEndpoint(
            value = "preview",
            title = "预览通讯录",
            level = PlatformActionLevel.RECORD)
    public String preview(@PathVariable String id,
            @RequestParam(name = "expectedScopeId", required = false) String expectedScopeId) {
        return webScope(() -> service().synchronize(id, true, expectedScopeId));
    }

    @GetMapping("/{id}/imported-settings")
    @CustomActionEndpoint(value = "viewImportedSettings", title = "查看组织映射策略", level = PlatformActionLevel.RECORD)
    public DirectorySyncConfiguration.ImportedPolicySettings importedSettings(@PathVariable String id) {
        return webScope(() -> service().importedSettings(id));
    }

    @PostMapping("/{id}/imported-settings")
    @CustomActionEndpoint(value = "updateImportedSettings", title = "保存组织映射策略", level = PlatformActionLevel.RECORD)
    public DirectorySyncConfiguration.ImportedPolicySettings updateImportedSettings(@PathVariable String id,
            @RequestBody TenantIdentityPolicyService.ImportedSettingsChange request) {
        return webScope(() -> service().updateImportedSettings(id, request));
    }

    public record ScheduleCandidate(String expression) {}

    @PostMapping("/{id}/imported-settings/next-run")
    @CustomActionEndpoint(value = "previewImportedSchedule", title = "预览组织映射同步计划", level = PlatformActionLevel.RECORD)
    public Map<String, java.time.Instant> previewImportedSchedule(@PathVariable String id, @RequestBody ScheduleCandidate request) {
        return webScope(() -> service().previewImportedSchedule(id, request.expression()));
    }

    @PostMapping("/{id}/synchronize")
    @CustomActionEndpoint(
            value = "synchronize",
            title = "立即同步",
            level = PlatformActionLevel.RECORD)
    public String synchronize(@PathVariable String id) {
        return webScope(() -> service().synchronize(id, false));
    }
    @PostMapping("/{id}/scopeImpact")
    @CustomActionEndpoint(value = "scopeImpact", title = "查看范围变更影响", level = PlatformActionLevel.RECORD)
    public Map<String, Object> scopeImpact(@PathVariable String id) {
        return webScope(() -> service().scopeImpact(id));
    }

    public record ScopeConfirmation(String scopeId, String runId) {}

    @PostMapping("/{id}/confirmScope")
    @CustomActionEndpoint(value = "confirmScope", title = "确认范围变更", level = PlatformActionLevel.RECORD)
    public String confirmScope(@PathVariable String id, @RequestBody ScopeConfirmation request) {
        return webScope(() -> service().confirmScope(id, request.scopeId(), request.runId()));
    }

    @GetMapping("/initialization/{tenantId}/providers")
    @CustomActionEndpoint(value = "initializationProviders", title = "Directory initialization providers", level = PlatformActionLevel.LIST)
    public List<DirectorySyncConfiguration.InitializationOption> initializationProviders(@PathVariable String tenantId) {
        return service().initializationProviders(tenantId);
    }

    public record InitializationSource(String providerId) {}
    public record InitializationGrant(String providerId, List<String> departmentIds, Boolean append) {}
    public record InitializationTargets(String target, String organizationId, String keyword, int page, int size) {}
    public record InitializationCancellation(String policyId, String scopeId) {}

    @PostMapping("/initialization/{tenantId}/state")
    @CustomActionEndpoint(value = "initializationState", title = "Directory initialization proposal", level = PlatformActionLevel.LIST)
    public TenantIdentityPolicyService.InitializationState initializationState(@PathVariable String tenantId,
            @RequestBody InitializationSource request) {
        return service().initializationState(tenantId, request.providerId());
    }

    @PostMapping("/initialization/{tenantId}/grant")
    @CustomActionEndpoint(value = "grantInitializationRoots", title = "Approve directory roots", level = PlatformActionLevel.LIST)
    public void grantInitializationRoots(@PathVariable String tenantId, @RequestBody InitializationGrant request) {
        if (Boolean.TRUE.equals(request.append())) {
            service().grantInitializationRoots(tenantId, request.providerId(), request.departmentIds(), true);
        } else {
            service().grantInitializationRoots(tenantId, request.providerId(), request.departmentIds());
        }
    }

    @PostMapping("/initialization/{tenantId}/targets")
    @CustomActionEndpoint(value = "initializationTargets", title = "Directory initialization targets", level = PlatformActionLevel.LIST)
    public DirectorySyncConfiguration.InitializationOptions initializationTargets(@PathVariable String tenantId,
            @RequestBody InitializationTargets request) {
        return service().initializationTargets(tenantId, request.target(), request.organizationId(),
                request.keyword(), request.page(), request.size());
    }

    @PostMapping("/initialization/{tenantId}/stage")
    @CustomActionEndpoint(value = "stageInitialization", title = "Stage directory initialization", level = PlatformActionLevel.LIST)
    public String stageInitialization(@PathVariable String tenantId,
            @RequestBody TenantIdentityPolicyService.InitializationRequest request) {
        return service().stageInitialization(tenantId, request);
    }

    @PostMapping("/initialization/{tenantId}/cancel")
    @CustomActionEndpoint(value = "cancelInitialization", title = "Discard directory initialization proposal", level = PlatformActionLevel.LIST)
    public void cancelInitialization(@PathVariable String tenantId, @RequestBody InitializationCancellation request) {
        service().cancelInitialization(tenantId, request.policyId(), request.scopeId());
    }

    @Override
    public ModuleUiDefinition moduleUiDefinition() {
        return ModuleUiDefinition.builder(TenantIdentityPolicyService.MODULE_ALIAS)
                .page(PageTemplates.flatManagement(page -> page
                        .explorer(explorer -> explorer.title("外部登录方式").titleField("providerTitle"))
                        .detail(detail -> detail.editor(form -> form.title("外部登录方式")
                                .group("sign_in", "登录与绑定", "状态有效期为 1 分钟至 30 天；超期需重新核验来源状态。登录与绑定不授予业务数据权限。", group -> group
                                        .field("providerId", field -> field.label("外部身份源").required())
                                        .field("sourceStatusMaxAgeSeconds", field -> field.label("来源状态有效期").uiType("duration_seconds"))
                                        .field("loginEnabled", field -> field.label("允许扫码登录"))
                                        .field("bindingEnabled", field -> field.label("允许账号绑定")))
                                .group("admission", "未绑定身份的接入规则", "仅在允许开户时使用准入部门范围；不自动开户时不会新增账号。", group -> group
                                        .field("provisioningMode", field -> field.label("未绑定时处理").select())
                                        .field("admissionRoots", field -> field.label("准入部门子树（JSON）").uiType("textarea").columnSpan(2)))
                                .group("directory", "通讯录同步范围", "同步到所选机构、岗位与任职角色；角色的数据权限需单独配置。", group -> group
                                        .field("syncRoots", field -> field.label("同步根映射（JSON）").uiType("textarea").columnSpan(2))
                                        .field("syncPositionId", field -> field.label("同步默认岗位"))
                                        .field("syncRoleId", field -> field.label("同步默认任职角色"))
                                        .field("syncScopeConfirmed", field -> field.label("确认空范围或全企业根").columnSpan(2)))
                                .group("schedule", "定时同步", "按所选时区执行；关闭后仍可手动同步。", group -> group
                                        .field("syncExpression", field -> field.label("同步计划（Cron）").uiType("cron"))
                                        .field("syncZoneId", field -> field.label("同步时区").uiType("dictionary_dropdown"))
                                        .field("syncEnabled", field -> field.label("启用定时同步").columnSpan(2)))
                                .field("enabled", field -> field.label("启用状态").enabledStatus())))
                        .traits(traits -> traits.operations(operations -> operations.standardCrud().enabledLifecycle()))))
                .build();
    }
}
