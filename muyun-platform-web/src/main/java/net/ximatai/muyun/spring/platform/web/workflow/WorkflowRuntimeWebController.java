package net.ximatai.muyun.spring.platform.web.workflow;

import net.ximatai.muyun.spring.platform.workflow.WorkflowOpinionInput;

import com.fasterxml.jackson.databind.JsonNode;
import net.ximatai.muyun.database.core.orm.PageRequest;
import net.ximatai.muyun.spring.web.WebListResponse;
import net.ximatai.muyun.spring.common.exception.PlatformException;
import net.ximatai.muyun.spring.common.identity.CurrentUserContext;
import net.ximatai.muyun.spring.common.platform.CustomActionEndpoint;
import net.ximatai.muyun.spring.common.platform.PlatformActionLevel;
import net.ximatai.muyun.spring.platform.workflow.WorkflowEvent;
import net.ximatai.muyun.spring.platform.workflow.WorkflowAddSignSegment;
import net.ximatai.muyun.spring.platform.workflow.WorkflowInstanceActionFacade;
import net.ximatai.muyun.spring.platform.workflow.WorkflowInstanceActionRequest;
import net.ximatai.muyun.spring.platform.workflow.WorkflowInstanceActionResult;
import net.ximatai.muyun.spring.platform.workflow.WorkflowModuleTaskContinueResult;
import net.ximatai.muyun.spring.platform.workflow.WorkflowModuleTaskProcessBundle;
import net.ximatai.muyun.spring.platform.workflow.WorkflowModuleTaskRuntimeService;
import net.ximatai.muyun.spring.platform.workflow.WorkflowRejectResubmitMode;
import net.ximatai.muyun.spring.platform.workflow.WorkflowRuntimeReadFacade;
import net.ximatai.muyun.spring.platform.workflow.WorkflowRuntimeRenderBundle;
import net.ximatai.muyun.spring.platform.workflow.WorkflowTask;
import net.ximatai.muyun.spring.platform.workflow.WorkflowTaskActionFacade;
import net.ximatai.muyun.spring.platform.workflow.WorkflowTaskActionRequest;
import net.ximatai.muyun.spring.platform.workflow.WorkflowTaskActionResult;
import net.ximatai.muyun.spring.platform.workflow.WorkflowTaskAvailableAction;
import net.ximatai.muyun.spring.platform.workflow.WorkflowManualBranchCandidatePrecheckView;
import net.ximatai.muyun.spring.platform.workflow.WorkflowManualBranchCandidateView;
import net.ximatai.muyun.spring.platform.workflow.WorkflowManualRouteSelection;
import net.ximatai.muyun.spring.platform.workflow.WorkflowRuntimeAddSignExplanationView;
import net.ximatai.muyun.spring.platform.workflow.WorkflowSubmitFacade;
import net.ximatai.muyun.spring.platform.workflow.WorkflowSubmitPreviewView;
import net.ximatai.muyun.spring.platform.workflow.WorkflowSubmitReadFacade;
import net.ximatai.muyun.spring.platform.workflow.WorkflowSubmitRequest;
import net.ximatai.muyun.spring.platform.workflow.WorkflowSubmitResult;
import net.ximatai.muyun.spring.platform.workflow.WorkflowSubmitStatusView;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import net.ximatai.muyun.spring.web.BusinessMutation;

import java.util.List;

@RestController
@RequestMapping("/workflow/runtime")
public class WorkflowRuntimeWebController {
    private final WorkflowRuntimeReadFacade runtimeReadFacade;
    private final WorkflowTaskActionFacade taskActionFacade;
    private final WorkflowInstanceActionFacade instanceActionFacade;
    private final WorkflowModuleTaskRuntimeService moduleTaskRuntimeService;
    private final WorkflowSubmitFacade submitFacade;
    private final WorkflowSubmitReadFacade submitReadFacade;

    public WorkflowRuntimeWebController(WorkflowRuntimeReadFacade runtimeReadFacade,
                                        WorkflowTaskActionFacade taskActionFacade,
                                        WorkflowInstanceActionFacade instanceActionFacade,
                                        WorkflowModuleTaskRuntimeService moduleTaskRuntimeService,
                                        WorkflowSubmitFacade submitFacade,
                                        WorkflowSubmitReadFacade submitReadFacade) {
        this.runtimeReadFacade = runtimeReadFacade;
        this.taskActionFacade = taskActionFacade;
        this.instanceActionFacade = instanceActionFacade;
        this.moduleTaskRuntimeService = moduleTaskRuntimeService;
        this.submitFacade = submitFacade;
        this.submitReadFacade = submitReadFacade;
    }

    @GetMapping("/instance/{instanceId}/bundle")
    public WorkflowRuntimeRenderBundle renderBundle(@PathVariable String instanceId) {
        return runtimeReadFacade.renderBundle(instanceId);
    }

    @GetMapping("/instance/{instanceId}/manual-branches")
    public WebListResponse<WorkflowManualBranchCandidateView> manualBranchCandidates(@PathVariable String instanceId) {
        return new WebListResponse<>(runtimeReadFacade.manualBranchCandidates(instanceId));
    }

    @GetMapping("/record/{moduleAlias}/{recordId}/instances")
    public net.ximatai.muyun.spring.web.WebPageResponse<net.ximatai.muyun.spring.platform.workflow.WorkflowRecordInstanceView>
            recordInstances(@PathVariable String moduleAlias, @PathVariable String recordId,
                            @RequestParam(defaultValue = "1") int page, @RequestParam(defaultValue = "20") int size) {
        return net.ximatai.muyun.spring.web.WebPageResponse.from(runtimeReadFacade.recordInstances(
                moduleAlias, recordId, PageRequest.of(page, size)));
    }

    @PostMapping("/instance/{instanceId}/manual-branches")
    public WebListResponse<WorkflowManualBranchCandidateView> planManualBranchCandidates(@PathVariable String instanceId,
            @RequestBody WorkflowManualBranchPlanWebRequest request) {
        if (request == null) throw new PlatformException("workflow manual branch plan request must not be null");
        return new WebListResponse<>(runtimeReadFacade.manualBranchCandidates(instanceId, request.taskId(),
                request.manualRouteSelections(), currentOperatorId()));
    }

    @GetMapping("/instance/{instanceId}/manual-branch-candidate-prechecks")
    public WebListResponse<WorkflowManualBranchCandidatePrecheckView> manualBranchCandidatePrechecks(
            @PathVariable String instanceId,
            @RequestParam(required = false) String operatorId) {
        return new WebListResponse<>(runtimeReadFacade.manualBranchCandidatePrechecks(instanceId,
                currentOperatorId()));
    }

    @GetMapping("/instance/{instanceId}/tasks")
    public WebListResponse<WorkflowTask> instanceTasks(@PathVariable String instanceId) {
        return new WebListResponse<>(runtimeReadFacade.instanceTasks(instanceId));
    }

    @GetMapping("/instance/{instanceId}/events")
    public WebListResponse<WorkflowEvent> instanceEvents(@PathVariable String instanceId) {
        return new WebListResponse<>(runtimeReadFacade.instanceEvents(instanceId));
    }

    @GetMapping("/instance/{instanceId}/add-sign-explanations")
    public WebListResponse<WorkflowRuntimeAddSignExplanationView> addSignExplanations(
            @PathVariable String instanceId) {
        return new WebListResponse<>(runtimeReadFacade.addSignExplanations(instanceId));
    }

    @PostMapping("/record/{moduleAlias}/{recordId}/submit/status")
    public WorkflowSubmitStatusView submitStatus(@PathVariable String moduleAlias,
                                                 @PathVariable String recordId,
                                                 @RequestBody(required = false) WorkflowSubmitWebRequest request) {
        return submitReadFacade.status(submitRequest(moduleAlias, recordId, request, false));
    }

    @PostMapping("/record/{moduleAlias}/{recordId}/submit/manual-branches")
    public WebListResponse<WorkflowManualBranchCandidateView> submitManualBranches(@PathVariable String moduleAlias,
            @PathVariable String recordId, @RequestBody(required = false) WorkflowSubmitWebRequest request) {
        return new WebListResponse<>(submitReadFacade.manualBranches(submitRequest(moduleAlias, recordId, request, false)));
    }

    @PostMapping("/record/{moduleAlias}/{recordId}/submit/preview")
    public WorkflowSubmitPreviewView submitPreview(@PathVariable String moduleAlias,
                                                   @PathVariable String recordId,
                                                   @RequestBody(required = false) WorkflowSubmitWebRequest request) {
        return submitReadFacade.preview(submitRequest(moduleAlias, recordId, request, true));
    }

    @CustomActionEndpoint(value = "submitApproval", title = "Submit Approval",
            level = PlatformActionLevel.RECORD, dataAuth = true, recordIdPathVariable = "recordId")
    @PostMapping("/record/{moduleAlias}/{recordId}/actions/submitApproval")
    @BusinessMutation(actionContextRequired = false)
    public WorkflowSubmitResult submitApproval(@PathVariable String moduleAlias,
                                               @PathVariable String recordId,
                                               @RequestBody(required = false) WorkflowSubmitWebRequest request) {
        return WorkflowOpinionInput.withLanguage(request == null ? null : request.reasonSourceLanguage(), () -> {
            return submitFacade.submit(submitRequest(moduleAlias, recordId, request, true));
        });
    }

    @PostMapping("/instance/{instanceId}/actions")
    public WebListResponse<WorkflowTaskAvailableAction> instanceAvailableActions(
            @PathVariable String instanceId,
            @RequestBody(required = false) WorkflowOperatorWebRequest request) {
        return new WebListResponse<>(runtimeReadFacade.instanceAvailableActions(instanceId,
                currentOperatorIdOrNull()));
    }

    @PostMapping("/instance/{instanceId}/actions/{actionCode}")
    @BusinessMutation(actionContextRequired = false)
    public WorkflowInstanceActionResult executeInstanceAction(
            @PathVariable String instanceId,
            @PathVariable String actionCode,
            @RequestBody(required = false) WorkflowInstanceActionWebRequest request) {
        return WorkflowOpinionInput.withLanguage(request == null ? null : request.reasonSourceLanguage(), () -> {
            return instanceActionFacade.execute(actionCode, new WorkflowInstanceActionRequest(instanceId,
                    currentOperatorId(),
                    request == null ? null : request.reason(),
                    null));
        });
    }

    @PostMapping("/task/{taskId}/actions/{actionCode}")
    @BusinessMutation(actionContextRequired = false)
    public WorkflowTaskActionResult executeTaskAction(
            @PathVariable String taskId,
            @PathVariable String actionCode,
            @RequestBody(required = false) WorkflowTaskActionWebRequest request) {
        return WorkflowOpinionInput.withLanguage(request == null ? null : request.reasonSourceLanguage(), () -> {
            WorkflowTaskActionRequest actionRequest = WorkflowTaskActionRequest.builder(taskId, currentOperatorId())
                    .targetAssigneeId(request == null ? null : request.targetAssigneeId())
                    .addSignSegment(request == null ? null : request.addSignSegment())
                    .rejectResubmitMode(rejectResubmitMode(request == null ? null : request.rejectResubmitMode()))
                    .reason(request == null ? null : request.reason())
                    .selectedRoute(request == null ? null : request.selectedRouteKeyOrDirectLinkKey(),
                            request == null ? null : request.selectedReason())
                    .manualRouteSelections(request == null ? null : request.manualRouteSelections())
                    .designerSnapshot(request == null ? null : jsonText(request.semanticJson()),
                            request == null ? null : jsonText(request.layoutJson()))
                    .build();
            return taskActionFacade.execute(actionCode, actionRequest);
        });
    }

    @PostMapping("/task/{taskId}/read")
    @BusinessMutation(actionContextRequired = false)
    public WorkflowTaskActionResult readNoticeTask(
            @PathVariable String taskId,
            @RequestBody(required = false) WorkflowTaskActionWebRequest request) {
        return WorkflowOpinionInput.withLanguage(request == null ? null : request.reasonSourceLanguage(), () -> {
            return taskActionFacade.execute("read", WorkflowTaskActionRequest.builder(taskId, currentOperatorId())
                    .reason(request == null ? null : request.reason())
                    .build());
        });
    }

    @GetMapping("/instance/{instanceId}/tasks/view")
    public WebListResponse<net.ximatai.muyun.spring.platform.workflow.WorkflowHistoryTaskView> taskViews(@PathVariable String instanceId) {
        return new WebListResponse<>(runtimeReadFacade.instanceTaskViews(instanceId));
    }

    @GetMapping("/instance/{instanceId}/events/view")
    public WebListResponse<net.ximatai.muyun.spring.platform.workflow.WorkflowHistoryEventView> eventViews(@PathVariable String instanceId) {
        return new WebListResponse<>(runtimeReadFacade.instanceEventViews(instanceId));
    }

    @GetMapping("/task/{taskId}/module-task/prepare")
    public WorkflowModuleTaskProcessBundle prepareModuleTask(@PathVariable String taskId) {
        return moduleTaskRuntimeService.prepare(taskId, currentOperatorId());
    }

    @PostMapping("/task/{taskId}/module-task/check-and-continue")
    @BusinessMutation(actionContextRequired = false)
    public WorkflowModuleTaskContinueResult checkAndContinueModuleTask(
            @PathVariable String taskId,
            @RequestBody(required = false) WorkflowModuleTaskContinueWebRequest request) {
        return WorkflowOpinionInput.withLanguage(request == null ? null : request.reasonSourceLanguage(), () -> {
            String operatorId = currentOperatorId();
            if (request != null && request.manualRouteSelections() != null && !request.manualRouteSelections().isEmpty()) {
                return moduleTaskRuntimeService.checkAndContinue(taskId, operatorId, request.reason(),
                        request.selectedRouteKeyOrDirectLinkKey(), request.selectedReason(),
                        request.manualRouteSelections());
            }
            return moduleTaskRuntimeService.checkAndContinue(taskId, operatorId,
                    request == null ? null : request.reason(),
                    request == null ? null : request.selectedRouteKeyOrDirectLinkKey(),
                    request == null ? null : request.selectedReason());
        });
    }

    private String currentOperatorIdOrNull() {
        return CurrentUserContext.currentUser()
                .map(user -> user.userId())
                .filter(userId -> !userId.isBlank())
                .orElse(null);
    }

    private String currentOperatorId() {
        return CurrentUserContext.currentUser()
                .map(user -> user.userId())
                .filter(userId -> !userId.isBlank())
                .orElseThrow(() -> new PlatformException("workflow operator id must not be blank"));
    }

    private WorkflowRejectResubmitMode rejectResubmitMode(String value) {
        if (value == null || value.isBlank()) {
            return null;
        }
        for (WorkflowRejectResubmitMode mode : WorkflowRejectResubmitMode.values()) {
            if (mode.name().equalsIgnoreCase(value) || mode.getCode().equals(value)) {
                return mode;
            }
        }
        throw new PlatformException("unsupported workflow reject resubmit mode: " + value);
    }

    private WorkflowSubmitRequest submitRequest(String moduleAlias,
                                                String recordId,
                                                WorkflowSubmitWebRequest request,
                                                boolean requireOperator) {
        WorkflowSubmitWebRequest normalized = request == null ? WorkflowSubmitWebRequest.empty() : request;
        return WorkflowSubmitRequest.approval(moduleAlias, recordId)
                .withAuthOrgId(CurrentUserContext.currentUser().map(user -> user.organizationId()).orElse(null))
                .withOperator(requireOperator ? currentOperatorId() : currentOperatorIdOrNull())
                .withSelectedRoute(normalized.selectedRouteKeyOrDirectLinkKey(), normalized.selectedReason())
                .withManualRouteSelections(normalized.manualRouteSelections())
                .withReason(normalized.reason());
    }

    private String jsonText(JsonNode node) {
        if (node == null || node.isNull()) {
            return null;
        }
        return node.isTextual() ? node.asText() : node.toString();
    }

}

record WorkflowOperatorWebRequest(String operatorId) {
}

record WorkflowInstanceActionWebRequest(String operatorId, String reason, String reasonSourceLanguage) {
}

record WorkflowTaskActionWebRequest(String operatorId,
                                    String targetAssigneeId,
                                    WorkflowAddSignSegment addSignSegment,
                                    String rejectResubmitMode,
                                    String reason,
                                    String selectedRouteKey,
                                    String selectedDirectLinkKey,
                                    String selectedReason,
                                    List<WorkflowManualRouteSelection> manualRouteSelections,
                                    JsonNode semanticJson,
                                    JsonNode layoutJson, String reasonSourceLanguage) {
    String selectedRouteKeyOrDirectLinkKey() {
        return selectedRouteKey == null || selectedRouteKey.isBlank() ? selectedDirectLinkKey : selectedRouteKey;
    }
}

record WorkflowSubmitWebRequest(String operatorId,
                                String authOrgId,
                                String selectedRouteKey,
                                String selectedDirectLinkKey,
                                String selectedReason,
                                List<WorkflowManualRouteSelection> manualRouteSelections, String reasonSourceLanguage,
                                String reason) {
    static WorkflowSubmitWebRequest empty() {
        return new WorkflowSubmitWebRequest(null, null, null, null, null, List.of(), null, null);
    }

    String selectedRouteKeyOrDirectLinkKey() {
        return selectedRouteKey == null || selectedRouteKey.isBlank() ? selectedDirectLinkKey : selectedRouteKey;
    }
}

record WorkflowModuleTaskContinueWebRequest(String operatorId,
                                            String reason, String reasonSourceLanguage,
                                            String selectedRouteKey,
                                            String selectedDirectLinkKey,
                                            String selectedReason,
                                            List<WorkflowManualRouteSelection> manualRouteSelections) {
    String selectedRouteKeyOrDirectLinkKey() {
        return selectedRouteKey == null || selectedRouteKey.isBlank() ? selectedDirectLinkKey : selectedRouteKey;
    }
}


record WorkflowManualBranchPlanWebRequest(String taskId, List<WorkflowManualRouteSelection> manualRouteSelections) { }
