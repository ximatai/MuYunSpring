package net.ximatai.muyun.spring.iam.web;

import net.ximatai.muyun.spring.iam.federation.ConditionalOnExternalIdentityFederation;
import net.ximatai.muyun.spring.iam.federation.ExternalIdentity;
import net.ximatai.muyun.spring.iam.federation.ExternalIdentityService;
import net.ximatai.muyun.spring.iam.federation.ExternalIdentityReclaimService;
import net.ximatai.muyun.spring.common.platform.CustomActionEndpoint;
import net.ximatai.muyun.spring.common.platform.PlatformActionLevel;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RequestBody;
import net.ximatai.muyun.spring.platform.module.PlatformStaticModule;
import net.ximatai.muyun.spring.platform.web.CrudWeb;
import net.ximatai.muyun.spring.platform.web.ModuleUiDefinition;
import net.ximatai.muyun.spring.platform.web.PageTemplates;
import net.ximatai.muyun.spring.platform.web.PlatformMenu;
import net.ximatai.muyun.spring.platform.web.PlatformMenuGroups;
import net.ximatai.muyun.spring.platform.web.StaticModuleUiContributor;
import net.ximatai.muyun.spring.platform.web.StaticModuleWebControllerAdapter;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Administrators review external identity bindings. The page is read-only because bindings are never created
 * here; removing one goes through the standard delete action.
 */
@RestController
@ConditionalOnExternalIdentityFederation
@PlatformStaticModule(application = net.ximatai.muyun.spring.iam.application.IamApplication.class,
        alias = ExternalIdentityService.MODULE_ALIAS, title = "外部身份绑定")
@PlatformMenu(parent = PlatformMenuGroups.IDENTITY, title = "外部身份绑定", order = 70)
@RequestMapping("/iam.external_identity")
public class ExternalIdentityWebController extends StaticModuleWebControllerAdapter<ExternalIdentityService>
        implements CrudWeb<ExternalIdentity, ExternalIdentityService>, StaticModuleUiContributor {
    private final ExternalIdentityReclaimService reclaim;

    public ExternalIdentityWebController(ExternalIdentityReclaimService reclaim) {
        this.reclaim = reclaim;
    }

    @GetMapping("/reclaim/candidates")
    @CustomActionEndpoint(value = "reclaimCandidates", title = "Reclaim candidates", level = PlatformActionLevel.LIST)
    public ExternalIdentityReclaimService.Candidates reclaimCandidates(
            @RequestParam(required = false) String providerId,
            @RequestParam(defaultValue = "1") int page, @RequestParam(defaultValue = "20") int size) {
        return webScope(() -> reclaim.candidates(providerId, page, size));
    }

    @PostMapping("/reclaim/preview")
    @CustomActionEndpoint(value = ExternalIdentityReclaimService.RECLAIM, title = "Review bulk reclaim", level = PlatformActionLevel.LIST)
    public ExternalIdentityReclaimService.Review reclaimPreview(@RequestBody ExternalIdentityReclaimService.PreviewRequest request) {
        return webScope(() -> reclaim.preview(request));
    }

    @GetMapping("/reclaim/{id}")
    @CustomActionEndpoint(value = "reclaimResult", title = "Reclaim review and results", level = PlatformActionLevel.LIST)
    public ExternalIdentityReclaimService.Review reclaimResult(@PathVariable String id) {
        return webScope(() -> reclaim.review(id));
    }

    @PostMapping("/reclaim/{id}/confirm")
    @CustomActionEndpoint(value = ExternalIdentityReclaimService.CONFIRM, title = "Confirm bulk reclaim", level = PlatformActionLevel.LIST)
    public String confirmReclaim(@PathVariable String id, @RequestBody(required = false) ExternalIdentityReclaimService.Confirmation request) {
        return webScope(() -> reclaim.confirm(id, request, false));
    }

    @PostMapping("/reclaim/{id}/confirmWithAbandonment")
    @CustomActionEndpoint(value = ExternalIdentityReclaimService.ABANDON, title = "Confirm reclaim with login abandonment", level = PlatformActionLevel.LIST)
    public String confirmReclaimWithAbandonment(@PathVariable String id, @RequestBody ExternalIdentityReclaimService.Confirmation request) {
        return webScope(() -> reclaim.confirm(id, request, true));
    }

    @Override
    public ModuleUiDefinition moduleUiDefinition() {
        return ModuleUiDefinition.builder(ExternalIdentityService.MODULE_ALIAS)
                .managedActions()
                .typedTextConfirmation("delete", "externalUserId")
                .pageAction("delete", net.ximatai.muyun.spring.platform.web.PageActionAnchor.DETAIL, "解除绑定")
                .page(PageTemplates.flatManagement(page -> page
                        .explorer(explorer -> explorer.title("外部身份绑定").titleField("externalUserId")
                                .secondaryField("providerTitle"))
                        .detail(detail -> detail.display(view -> view
                                .group("identity", "身份信息", "外部标识用于核对身份；解除绑定前请确认账号仍有其他登录方式。", group -> group
                                        .field("userId", field -> field.label("本地账号"))
                                        .field("providerId", field -> field.label("外部身份源"))
                                        .field("displayName", field -> field.label("外部显示名"))
                                        .field("externalUserId", field -> field.label("外部用户标识")))
                                .group("binding", "绑定与登录", null, group -> group
                                        .field("bindingSource", field -> field.label("绑定来源"))
                                        .field("boundAt", field -> field.label("绑定时间"))
                                        .field("lastAuthenticatedAt", field -> field.label("最近登录时间")))
                                .group("source", "来源核验", "来源状态与核验时间共同用于判断外部身份是否仍然有效。", group -> group
                                        .field("sourceStatus", field -> field.label("来源任职状态"))
                                        .field("sourceCheckedAt", field -> field.label("最近核验时间")))))))
                .build();
    }
}
