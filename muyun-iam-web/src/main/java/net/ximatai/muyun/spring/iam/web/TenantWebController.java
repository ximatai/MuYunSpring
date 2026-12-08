package net.ximatai.muyun.spring.iam.web;

import com.fasterxml.jackson.databind.JsonNode;
import net.ximatai.muyun.spring.web.StandardMutationKind;
import net.ximatai.muyun.spring.common.platform.ActionEndpoint;
import net.ximatai.muyun.spring.common.platform.PlatformAction;
import net.ximatai.muyun.spring.platform.web.StaticModuleOpenApi;
import net.ximatai.muyun.spring.platform.web.CrudWeb;
import net.ximatai.muyun.spring.web.SystemScope;
import net.ximatai.muyun.spring.web.CurrentTenantNavigatorReferenceWeb;
import net.ximatai.muyun.spring.platform.web.StaticModuleWebControllerAdapter;
import net.ximatai.muyun.spring.platform.web.PlatformMenu;
import net.ximatai.muyun.spring.platform.web.PlatformMenuGroups;
import net.ximatai.muyun.spring.platform.module.PlatformStaticModule;
import net.ximatai.muyun.spring.platform.web.ModuleUiDefinition;
import net.ximatai.muyun.spring.platform.web.PageTemplates;
import net.ximatai.muyun.spring.platform.web.StaticModuleUiContributor;
import net.ximatai.muyun.spring.iam.tenant.Tenant;
import net.ximatai.muyun.spring.iam.tenant.TenantService;
import net.ximatai.muyun.spring.web.StandardMutation;
import net.ximatai.muyun.spring.web.StandardMutationResultSupport;
import net.ximatai.muyun.spring.web.StaticStandardMutationSupport;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@PlatformStaticModule(application = net.ximatai.muyun.spring.iam.application.IamApplication.class,
        alias = "iam.tenant", title = "租户管理")
@StaticModuleOpenApi
@PlatformMenu(parent = PlatformMenuGroups.IDENTITY, order = 10)
@RequestMapping("/iam.tenant")
public class TenantWebController extends StaticModuleWebControllerAdapter<TenantService> implements
        CrudWeb<Tenant, TenantService>,
        CurrentTenantNavigatorReferenceWeb<Tenant, TenantService>,
        SystemScope<TenantService>,
        StaticModuleUiContributor {
    @Override
    public ModuleUiDefinition moduleUiDefinition() {
        return ModuleUiDefinition.builder(TenantService.MODULE_ALIAS)
                .typedTextConfirmation("delete", "alias")
                .page(PageTemplates.flatManagement(page -> page
                        .quickSearch("title")
                        .explorer(explorer -> explorer.title("租户列表").titleField("title").secondaryField("alias"))
                        .detail(detail -> detail.editor(form -> form
                        .title("租户档案")
                        .field("alias", field -> field.label("租户 alias"))
                        .field("title", field -> field.label("租户名称"))
                        .group("workbench_branding", "工作台品牌", "配置 Logo、主标题与副标题的展示方式。", branding -> branding
                                .field("workbenchBrandMode", field -> field.label("展示方式").columnSpan(2))
                                .field("workbenchTitle", field -> field.label("主标题"))
                                .field("workbenchSubtitle", field -> field.label("副标题（可选）"))
                                .field("lightLogoAssetId", field -> field.label("展示 Logo（默认）"))
                                .field("darkLogoAssetId", field -> field.label("展示 Logo（暗色模式）")))))
                        .traits(traits -> traits.operations(operations -> operations.standardCrud().recycleBin()))))
                .build();
    }

    @GetMapping("/{id}/workbench-theme")
    @ActionEndpoint(PlatformAction.UPDATE)
    public TenantService.WorkbenchThemeSettings workbenchTheme(@PathVariable String id) {
        return webScope(() -> {
            requireThemeUpdateScope(id);
            return service().readWorkbenchThemeSettings(id);
        });
    }

    @PostMapping("/{id}/workbench-theme")
    @ActionEndpoint(PlatformAction.UPDATE)
    @StandardMutation(StandardMutationKind.UPDATE)
    @Transactional
    public TenantService.WorkbenchThemeSettings saveWorkbenchTheme(@PathVariable String id,
                                                                    @RequestBody JsonNode request) {
        return webScope(() -> {
            requireThemeUpdateScope(id);
            JsonNode version = request.path("version");
            JsonNode policy = request.get("policy");
            var result = service().saveWorkbenchThemeSettings(id,
                    version.isIntegralNumber() && version.canConvertToInt() ? version.intValue() : null,
                    policy == null ? null : policy.toString());
            StandardMutationResultSupport.updated(this, id);
            return result;
        });
    }

    private void requireThemeUpdateScope(String id) {
        requireMenuEntryAction(PlatformAction.UPDATE);
        StaticStandardMutationSupport.requireDataScopeRecord(this, PlatformAction.UPDATE, id);
        if (hasActiveMenuEntryPolicy()) {
            requireMenuEntryRecord(PlatformAction.UPDATE, service().requireActiveTenant(id));
        }
    }

}
