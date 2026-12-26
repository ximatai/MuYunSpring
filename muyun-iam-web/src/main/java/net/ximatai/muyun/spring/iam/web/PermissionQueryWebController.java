package net.ximatai.muyun.spring.iam.web;

import net.ximatai.muyun.database.core.orm.PageRequest;
import net.ximatai.muyun.spring.common.platform.CustomActionEndpoint;
import net.ximatai.muyun.spring.common.platform.PlatformActionLevel;
import net.ximatai.muyun.spring.iam.application.IamApplication;
import net.ximatai.muyun.spring.iam.role.RoleMemberDirectory;
import net.ximatai.muyun.spring.iam.role.RolePermissionExplanationService;
import net.ximatai.muyun.spring.iam.role.RoleWorkspaceService;
import net.ximatai.muyun.spring.platform.module.PlatformStaticModule;
import net.ximatai.muyun.spring.platform.web.PlatformMenu;
import net.ximatai.muyun.spring.platform.web.StaticModuleTenantScopePolicy;
import net.ximatai.muyun.spring.platform.web.PlatformMenuGroups;
import net.ximatai.muyun.spring.web.WebPageRequest;
import net.ximatai.muyun.spring.web.WebPageResponse;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** Administrator-only account lookup. Actual authorization decisions remain with the role explanation service. */
@RestController
@PlatformStaticModule(application = IamApplication.class, alias = RolePermissionExplanationService.MODULE_ALIAS,
        title = "权限查询", route = "/iam/permissions")
@StaticModuleTenantScopePolicy
@PlatformMenu(parent = PlatformMenuGroups.IDENTITY, order = 71)
@RequestMapping("/" + RolePermissionExplanationService.MODULE_ALIAS)
public class PermissionQueryWebController {
    private final RoleWorkspaceService workspace;
    private final RoleMemberDirectory memberDirectory;

    public PermissionQueryWebController(RoleWorkspaceService workspace, RoleMemberDirectory memberDirectory) {
        this.workspace = workspace;
        this.memberDirectory = memberDirectory;
    }

    @PostMapping("/accounts")
    @CustomActionEndpoint(value = "inspectAccount", title = "查询账号权限", level = PlatformActionLevel.LIST)
    public WebPageResponse<RoleMemberDirectory.Account> inspectionAccounts(@RequestBody InspectionAccountsRequest request) {
        var page = request.page() == null ? WebPageRequest.DEFAULT : request.page();
        var result = memberDirectory.inspectionAccounts(request.keyword(),
                PageRequest.of(page.pageNum(), page.pageSize()));
        return new WebPageResponse<>(result.getRecords(), result.getTotal(), result.getPageNum(),
                result.getPageSize(), result.getPages(), result.isTotalKnown(), null);
    }

    public record InspectionAccountsRequest(String keyword, WebPageRequest page) {}

    @GetMapping("/overview/{userId}")
    @CustomActionEndpoint(value = "inspectAccount", title = "查询账号权限", level = PlatformActionLevel.LIST)
    public RoleWorkspaceService.Overview overview(@PathVariable String userId) {
        return workspace.overview(userId);
    }
}
