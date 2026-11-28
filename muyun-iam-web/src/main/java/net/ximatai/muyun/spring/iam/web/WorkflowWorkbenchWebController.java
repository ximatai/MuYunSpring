package net.ximatai.muyun.spring.iam.web;

import net.ximatai.muyun.database.core.orm.PageRequest;
import net.ximatai.muyun.spring.common.exception.AuthenticationRequiredException;
import net.ximatai.muyun.spring.common.identity.CurrentUserContext;
import net.ximatai.muyun.spring.common.platform.ActionAccessMode;
import net.ximatai.muyun.spring.common.platform.CustomActionEndpoint;
import net.ximatai.muyun.spring.common.platform.PlatformActionLevel;
import net.ximatai.muyun.spring.platform.module.ModuleTitleCatalog;
import net.ximatai.muyun.spring.platform.module.PlatformStaticModule;
import net.ximatai.muyun.spring.platform.web.PlatformMenu;
import net.ximatai.muyun.spring.platform.web.PlatformMenuGroups;
import net.ximatai.muyun.spring.platform.web.PlatformStaticWebScope;
import net.ximatai.muyun.spring.platform.workflow.WorkflowAssignmentKind;
import net.ximatai.muyun.spring.platform.workflow.WorkflowInstanceStatus;
import net.ximatai.muyun.spring.platform.workflow.WorkflowNoticeReadStatus;
import net.ximatai.muyun.spring.platform.workflow.WorkflowOvertimeStatus;
import net.ximatai.muyun.spring.platform.workflow.WorkflowRuntimeReadFacade;
import net.ximatai.muyun.spring.platform.workflow.WorkflowTaskKind;
import net.ximatai.muyun.spring.platform.workflow.WorkflowTaskStatus;
import net.ximatai.muyun.spring.platform.workflow.WorkflowWorkbenchCard;
import net.ximatai.muyun.spring.platform.workflow.WorkflowWorkbenchQueryRequest;
import net.ximatai.muyun.spring.platform.workflow.WorkflowWorkbenchSort;
import net.ximatai.muyun.spring.platform.workflow.WorkflowWorkbenchStats;
import net.ximatai.muyun.spring.web.WebListResponse;
import net.ximatai.muyun.spring.web.WebPageRequest;
import net.ximatai.muyun.spring.web.WebPageResponse;
import org.springframework.web.bind.annotation.*;

import java.time.Instant;
import java.util.List;
import java.util.Map;

/** A discoverable user workbench; every card is restricted to the authenticated user's participation. */
@RestController
@PlatformStaticModule(application = net.ximatai.muyun.spring.iam.application.IamApplication.class,
        alias = WorkflowWorkbenchWebController.MODULE_ALIAS, title = "审批工作台", route = "/workflow/workbench")
@PlatformMenu(parent = PlatformMenuGroups.BUSINESS_SUPPORT, title = "审批工作台", order = 20, accessMode = ActionAccessMode.LOGIN_REQUIRED)
@PlatformStaticWebScope(PlatformStaticWebScope.Scope.CUSTOM)
@RequestMapping("/")
public class WorkflowWorkbenchWebController {
    public static final String MODULE_ALIAS = "iam.workflow_workbench";
    private static final String MODULE_PATH = "/" + MODULE_ALIAS;
    private static final String LEGACY_PATH = "/workflow/runtime/workbench";

    private final WorkflowRuntimeReadFacade runtime;

    public WorkflowWorkbenchWebController(WorkflowRuntimeReadFacade runtime) {
        this.runtime = runtime;
    }

    @PostMapping({MODULE_PATH + "/query", MODULE_PATH + "/{board}/query", LEGACY_PATH + "/{board}/query"})
    @CustomActionEndpoint(value = "query", title = "查看我的审批任务", level = PlatformActionLevel.LIST,
            accessMode = ActionAccessMode.LOGIN_REQUIRED, actionAuth = false, dataAuth = false)
    public WebListResponse<WorkflowWorkbenchCard> query(
            @PathVariable(required = false) String board,
            @RequestBody(required = false) WorkflowWorkbenchWebRequest request) {
        String userId = currentUserId();
        if (board == null) {
            return new WebListResponse<>(runtime.todoCards(userId, PageRequest.of(1, 30),
                    WorkflowWorkbenchQueryRequest.empty()));
        }
        var query = normalize(request);
        return new WebListResponse<>(runtime.workbenchCards(board, userId, page(query.page()), query.toQueryRequest()));
    }

    @PostMapping({MODULE_PATH + "/{board}/page", LEGACY_PATH + "/{board}/page"})
    @CustomActionEndpoint(value = "page", title = "分页查看我的审批任务", level = PlatformActionLevel.LIST,
            accessMode = ActionAccessMode.LOGIN_REQUIRED, actionAuth = false, dataAuth = false)
    public WebPageResponse<WorkflowWorkbenchCard> page(
            @PathVariable String board, @RequestBody(required = false) WorkflowWorkbenchPageWebRequest request) {
        var query = normalize(request == null ? null : request.query());
        var result = runtime.workbenchPage(board, currentUserId(), page(query.page()), query.toQueryRequest(),
                request == null ? null : request.keyword());
        return WebPageResponse.from(result.page(),
                Map.of("modules", result.modules(), "moduleTitles", result.moduleTitles()));
    }

    @PostMapping({MODULE_PATH + "/{board}/stats", LEGACY_PATH + "/{board}/stats"})
    @CustomActionEndpoint(value = "stats", title = "统计我的审批任务", level = PlatformActionLevel.LIST,
            accessMode = ActionAccessMode.LOGIN_REQUIRED, actionAuth = false, dataAuth = false)
    public WorkflowWorkbenchStats stats(@PathVariable String board,
                                       @RequestBody(required = false) WorkflowWorkbenchWebRequest request) {
        return runtime.workbenchStats(board, currentUserId(), normalize(request).toQueryRequest());
    }

    @GetMapping({MODULE_PATH + "/modules", LEGACY_PATH + "/modules"})
    @CustomActionEndpoint(value = "modules", title = "查看审批工作台模块", level = PlatformActionLevel.LIST,
            accessMode = ActionAccessMode.LOGIN_REQUIRED, actionAuth = false, dataAuth = false)
    public ModuleTitleCatalog modules() {
        return runtime.workbenchModuleTitles();
    }

    @PostMapping(MODULE_PATH + "/{board}/submitters/query")
    @CustomActionEndpoint(value = "submitterCandidates", title = "查看本人事项的发起人", level = PlatformActionLevel.LIST,
            accessMode = ActionAccessMode.LOGIN_REQUIRED, actionAuth = false, dataAuth = false)
    public WebPageResponse<WorkflowRuntimeReadFacade.WorkbenchSubmitter> submitters(
            @PathVariable String board, @RequestBody(required = false) SubmitterRequest request) {
        return WebPageResponse.from(runtime.workbenchSubmitters(board, currentUserId(),
                page(request == null ? null : request.page()), request == null ? null : request.keyword(),
                request == null ? null : request.selectedIds()));
    }

    private static WorkflowWorkbenchWebRequest normalize(WorkflowWorkbenchWebRequest request) {
        return request == null ? WorkflowWorkbenchWebRequest.empty() : request;
    }

    private static PageRequest page(WebPageRequest request) {
        var normalized = request == null ? WebPageRequest.DEFAULT : request;
        return PageRequest.of(normalized.pageNum(), normalized.pageSize());
    }

    private String currentUserId() {
        return CurrentUserContext.currentUser()
                .orElseThrow(() -> new AuthenticationRequiredException("authenticated user is required")).userId();
    }

    record SubmitterRequest(WebPageRequest page, String keyword, List<String> selectedIds) {}
}

record WorkflowWorkbenchWebRequest(
        String operatorId,
        WebPageRequest page,
        String moduleAlias,
        String recordId,
        String definitionId,
        String workflowVersionId,
        String definitionVersionId,
        WorkflowInstanceStatus instanceStatus,
        String nodeKey,
        WorkflowTaskKind taskKind,
        WorkflowTaskStatus taskStatus,
        WorkflowAssignmentKind assignmentKind,
        WorkflowOvertimeStatus overtimeStatus,
        WorkflowNoticeReadStatus readStatus,
        Instant startedFrom,
        Instant startedTo,
        Instant receivedFrom,
        Instant receivedTo,
        Instant completedFrom,
        Instant completedTo,
        Instant lastOperatedFrom,
        Instant lastOperatedTo,
        Instant dueFrom,
        Instant dueTo,
        Boolean addedByAddSign,
        String addSignSourceNodeKey,
        String submitterUserId,
        List<WorkflowWorkbenchSort> sorts) {
    static WorkflowWorkbenchWebRequest empty() {
        return new WorkflowWorkbenchWebRequest(null, WebPageRequest.DEFAULT, null, null, null, null, null,
                null, null, null, null, null, null, null, null, null, null, null, null, null, null, null, null, null,
                null, null, null, List.of());
    }

    WorkflowWorkbenchQueryRequest toQueryRequest() {
        return new WorkflowWorkbenchQueryRequest(moduleAlias, recordId, definitionId, workflowVersionId,
                definitionVersionId, instanceStatus, nodeKey, taskKind, taskStatus, assignmentKind, overtimeStatus,
                readStatus, startedFrom, startedTo, receivedFrom, receivedTo, completedFrom, completedTo,
                lastOperatedFrom, lastOperatedTo, dueFrom, dueTo, addedByAddSign, addSignSourceNodeKey,
                submitterUserId, sorts);
    }
}

record WorkflowWorkbenchPageWebRequest(WorkflowWorkbenchWebRequest query, String keyword) {}
