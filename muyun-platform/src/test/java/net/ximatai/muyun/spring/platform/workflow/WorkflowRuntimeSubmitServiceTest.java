package net.ximatai.muyun.spring.platform.workflow;

import net.ximatai.muyun.spring.common.exception.PlatformException;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

class WorkflowRuntimeSubmitServiceTest {
    @org.junit.jupiter.api.BeforeEach
    void installWorkflowMutationHost() { WorkflowTestMutationHost.install(); }
    @org.junit.jupiter.api.AfterEach
    void resetWorkflowMutationHost() { WorkflowTestMutationHost.reset(); }

    private final WorkflowSubmitDraftService draftService = mock(WorkflowSubmitDraftService.class);
    private final WorkflowInstanceService instanceService = mock(WorkflowInstanceService.class);
    private final WorkflowInstanceDao instanceDao = mock(WorkflowInstanceDao.class);
    private final WorkflowNodeInstanceDao nodeDao = mock(WorkflowNodeInstanceDao.class);
    private final WorkflowRouteInstanceDao routeDao = mock(WorkflowRouteInstanceDao.class);
    private final WorkflowTaskDao taskDao = mock(WorkflowTaskDao.class);
    private final WorkflowEventDao eventDao = mock(WorkflowEventDao.class);
    private final WorkflowArchiveService archives = mock(WorkflowArchiveService.class);
    private final WorkflowRuntimeSubmitService service = new WorkflowRuntimeSubmitService(
            draftService, instanceService, instanceDao, nodeDao, routeDao, taskDao, WorkflowTestSupport.taskWriter(taskDao), new WorkflowEventWriter(eventDao, mock(org.springframework.context.ApplicationEventPublisher.class)),
                    new WorkflowRuntimePluginDispatcher(List.of()), WorkflowTestSupport.provider(archives));

    @Test
    void constructionRequiresArchiveProviderWithoutResolvingItEarly() {
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> new WorkflowRuntimeSubmitService(draftService,
                instanceService, instanceDao, nodeDao, routeDao, taskDao, WorkflowTestSupport.taskWriter(taskDao), new WorkflowEventWriter(eventDao, mock(org.springframework.context.ApplicationEventPublisher.class)),
                new WorkflowRuntimePluginDispatcher(List.of()), null))
                .isInstanceOf(NullPointerException.class).hasMessage("archives");
        @SuppressWarnings("unchecked") var provider = (org.springframework.beans.factory.ObjectProvider<WorkflowArchiveService>)
                mock(org.springframework.beans.factory.ObjectProvider.class);
        new WorkflowRuntimeSubmitService(draftService, instanceService, instanceDao, nodeDao, routeDao, taskDao, WorkflowTestSupport.taskWriter(taskDao),
                new WorkflowEventWriter(eventDao, mock(org.springframework.context.ApplicationEventPublisher.class)), new WorkflowRuntimePluginDispatcher(List.of()), provider);
        verifyNoInteractions(provider);
    }

    @Test
    void typedSubmissionRetainsOpinionLanguageAndPassesItToPlugins() {
        var definition = new WorkflowDefinition();
        var version = new WorkflowVersion();
        var selection = new WorkflowDefinitionSelection(definition, version, List.of(), List.of());
        var now = Instant.parse("2026-06-05T01:00:00Z");
        var request = WorkflowSubmitRequest.approval("sales.contract", "record-1")
                .withReason("Bitte nicht versenden.").withOperator("user-1").withAuthOrgId("org-1")
                .withOperatedAt(now).withManualRouteSelections(List.of());
        var draft = draft();
        draft.events().getFirst().setEventType(WorkflowEventType.INSTANCE_STARTED);
        when(draftService.build(definition, version, List.of(), List.of(), "record-1", "org-1", "user-1",
                now, null, null, List.of())).thenReturn(draft);
        var plugin = new RecordingPlugin();
        var runtime = new WorkflowRuntimeSubmitService(draftService, instanceService, instanceDao, nodeDao,
                routeDao, taskDao, WorkflowTestSupport.taskWriter(taskDao), new WorkflowEventWriter(eventDao, mock(org.springframework.context.ApplicationEventPublisher.class)),
                new WorkflowRuntimePluginDispatcher(List.of(plugin)), WorkflowTestSupport.provider(archives));
        WorkflowOpinionInput.withLanguage("de", () -> runtime.submit(selection, request));
        var event = draft.events().getFirst();
        assertThat(event.getReason()).isEqualTo("Bitte nicht versenden.");
        assertThat(event.getReasonSourceLanguage()).isEqualTo("de");
        assertThat(plugin.contexts()).hasSize(2)
                .allSatisfy(context -> assertThat(context.reason()).isEqualTo(request.reason()));
        verify(eventDao).insert(event);
    }

    @Test
    void restartUsesArchiveProviderSuppliedThroughTheNormalConstructor() {
        var draft = draft();
        draft.instance().setApprovalEnabled(true); draft.instance().setStartedBy("user-1");
        var previous = new WorkflowInstance(); previous.setId("previous"); previous.setModuleAlias(draft.instance().getModuleAlias());
        previous.setRecordId(draft.instance().getRecordId()); previous.setStartedBy("user-1");
        previous.setInstanceStatus(WorkflowInstanceStatus.REJECTED); previous.setApprovalStatus(WorkflowApprovalStatus.REJECTED);
        previous.setRejectResubmitMode(WorkflowRejectResubmitMode.RESTART);
        var resubmit = new WorkflowTask(); resubmit.setId("resubmit"); resubmit.setAssigneeId("user-1");
        resubmit.setInstanceId("previous"); resubmit.setTaskKind(WorkflowTaskKind.RESUBMIT); resubmit.setTaskStatus(WorkflowTaskStatus.TODO); resubmit.setVersion(0);
        when(instanceDao.query(org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.any())).thenReturn(List.of(previous));
        when(instanceDao.findById("previous")).thenReturn(previous);
        when(taskDao.query(org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.any())).thenReturn(List.of(resubmit), List.of());
        when(taskDao.updateByIdAndVersion(resubmit, 0)).thenReturn(1);
        Instant now = Instant.parse("2026-06-05T01:00:00Z");
        draft.events().getFirst().setEventType(WorkflowEventType.INSTANCE_STARTED);
        draft.events().getFirst().setReason("已补充复测，请复核。");

        WorkflowOpinionInput.withLanguage("zh-CN", () -> { service.persist(draft, now); return null; });

        verify(archives).archiveCurrentInstance(previous, WorkflowArchiveReason.RESTARTED, now);
        assertThat(draft.instance().getPreviousInstanceId()).isEqualTo("previous");
        assertThat(resubmit.getTaskStatus()).isEqualTo(WorkflowTaskStatus.DONE);
        var captured = org.mockito.ArgumentCaptor.forClass(WorkflowEvent.class);
        verify(eventDao, org.mockito.Mockito.times(2)).insert(captured.capture());
        var restartEvent = captured.getAllValues().stream()
                .filter(event -> event.getEventType() == WorkflowEventType.TASK_RESUBMITTED).findFirst().orElseThrow();
        assertThat(restartEvent.getMessage()).isEqualTo("重新发起审批");
        assertThat(restartEvent.getReason()).isEqualTo("已补充复测，请复核。");
        assertThat(restartEvent.getReasonSourceLanguage()).isEqualTo("zh-CN");
        assertThat(previous.getLastActionReason()).isEqualTo("已补充复测，请复核。");
    }

    @Test
    void shouldPersistSubmitDraftInStableOrder() {
        WorkflowSubmitDraft draft = draft();

        service.persist(draft, Instant.parse("2026-06-05T01:00:00Z"));

        verify(instanceDao).insert(draft.instance());
        verify(instanceService).beforeInsert(draft.instance());
        verify(nodeDao).insert(draft.nodes().get(0));
        verify(routeDao).insert(draft.routes().get(0));
        verify(taskDao).insert(draft.tasks().get(0));
        verify(eventDao).insert(draft.events().get(0));
        assertThat(draft.instance().getCreatedAt()).isEqualTo(Instant.parse("2026-06-05T01:00:00Z"));
        assertThat(draft.tasks().get(0).getVersion()).isZero();
    }

    @Test
    void shouldBuildAndPersistSubmitDraft() {
        WorkflowDefinition definition = new WorkflowDefinition();
        WorkflowVersion version = new WorkflowVersion();
        WorkflowSubmitDraft draft = draft();
        when(draftService.build(definition, version, List.of(), List.of(), "record-1", null, "user-1",
                Instant.parse("2026-06-05T01:00:00Z"), null, null, List.of())).thenReturn(draft);

        WorkflowSubmitDraft result = service.submit(definition, version, List.of(), List.of(),
                "record-1", "user-1", Instant.parse("2026-06-05T01:00:00Z"));

        assertThat(result).isEqualTo(draft);
        verify(draftService).build(definition, version, List.of(), List.of(), "record-1", null, "user-1",
                Instant.parse("2026-06-05T01:00:00Z"), null, null, List.of());
        verify(instanceDao).insert(draft.instance());
        verify(instanceService).beforeInsert(draft.instance());
        verifyNoMoreInteractions(draftService);
    }

    @Test
    void shouldPassSelectedRouteToSubmitDraftBuild() {
        WorkflowDefinition definition = new WorkflowDefinition();
        WorkflowVersion version = new WorkflowVersion();
        WorkflowSubmitDraft draft = draft();
        when(draftService.build(definition, version, List.of(), List.of(), "record-1", null, "user-1",
                Instant.parse("2026-06-05T01:00:00Z"), "leftRoute", "choose left", List.of())).thenReturn(draft);

        service.submit(definition, version, List.of(), List.of(), "record-1", "user-1",
                Instant.parse("2026-06-05T01:00:00Z"), "leftRoute", "choose left");

        verify(draftService).build(definition, version, List.of(), List.of(), "record-1", null, "user-1",
                Instant.parse("2026-06-05T01:00:00Z"), "leftRoute", "choose left", List.of());
    }

    @Test
    void shouldDispatchSubmitPluginsBeforeAndAfterPersist() {
        RecordingPlugin plugin = new RecordingPlugin();
        WorkflowRuntimeSubmitService pluginService = new WorkflowRuntimeSubmitService(
                draftService, instanceService, instanceDao, nodeDao, routeDao, taskDao, WorkflowTestSupport.taskWriter(taskDao), new WorkflowEventWriter(eventDao, mock(org.springframework.context.ApplicationEventPublisher.class)),
                new WorkflowRuntimePluginDispatcher(List.of(plugin)), WorkflowTestSupport.provider(mock(WorkflowArchiveService.class)));
        WorkflowDefinition definition = new WorkflowDefinition();
        WorkflowVersion version = new WorkflowVersion();
        WorkflowSubmitDraft draft = draft();
        when(draftService.build(definition, version, List.of(), List.of(), "record-1", null, "user-1",
                Instant.parse("2026-06-05T01:00:00Z"), null, null, List.of())).thenReturn(draft);

        pluginService.submit(definition, version, List.of(), List.of(),
                "record-1", "user-1", Instant.parse("2026-06-05T01:00:00Z"));

        assertThat(plugin.events()).containsExactly(WorkflowRuntimePluginEventType.BEFORE_SUBMIT,
                WorkflowRuntimePluginEventType.AFTER_SUBMIT);
        assertThat(plugin.contexts().getFirst().moduleAlias()).isEqualTo("sales.contract");
        assertThat(plugin.contexts().getFirst().recordId()).isEqualTo("record-1");
        assertThat(plugin.contexts().getFirst().instanceId()).isEqualTo("instance-1");
        assertThat(plugin.contexts().getFirst().nodeKey()).isEqualTo("approve");
        assertThat(plugin.contexts().getFirst().taskId()).isEqualTo("task-1");
        assertThat(plugin.contexts().getFirst().operatorId()).isEqualTo("user-1");
    }

    @Test
    void shouldBlockSubmitWhenBeforePluginFails() {
        WorkflowRuntimePlugin blocker = new WorkflowRuntimePlugin() {
            @Override
            public String pluginKey() {
                return "blocker";
            }

            @Override
            public void handle(WorkflowRuntimePluginContext context) {
                if (context.eventType() == WorkflowRuntimePluginEventType.BEFORE_SUBMIT) {
                    throw new PlatformException("blocked by plugin");
                }
            }
        };
        WorkflowRuntimeSubmitService pluginService = new WorkflowRuntimeSubmitService(
                draftService, instanceService, instanceDao, nodeDao, routeDao, taskDao, WorkflowTestSupport.taskWriter(taskDao), new WorkflowEventWriter(eventDao, mock(org.springframework.context.ApplicationEventPublisher.class)),
                new WorkflowRuntimePluginDispatcher(List.of(blocker)), WorkflowTestSupport.provider(mock(WorkflowArchiveService.class)));
        WorkflowDefinition definition = new WorkflowDefinition();
        WorkflowVersion version = new WorkflowVersion();
        WorkflowSubmitDraft draft = draft();
        when(draftService.build(definition, version, List.of(), List.of(), "record-1", null, "user-1",
                Instant.parse("2026-06-05T01:00:00Z"), null, null, List.of())).thenReturn(draft);

        org.assertj.core.api.Assertions.assertThatThrownBy(() -> pluginService.submit(definition, version,
                        List.of(), List.of(), "record-1", "user-1", Instant.parse("2026-06-05T01:00:00Z")))
                .isInstanceOf(PlatformException.class)
                .hasMessageContaining("blocked by plugin");

        verifyNoInteractions(instanceDao, nodeDao, routeDao, taskDao, eventDao);
    }

    @Test
    void shouldStopPersistingWhenInstanceValidationFails() {
        WorkflowSubmitDraft draft = draft();
        doThrow(new PlatformException("approval workflow already running for record: record-1"))
                .when(instanceService).beforeInsert(draft.instance());

        org.assertj.core.api.Assertions.assertThatThrownBy(() -> service.persist(draft,
                        Instant.parse("2026-06-05T01:00:00Z")))
                .isInstanceOf(PlatformException.class)
                .hasMessageContaining("approval workflow already running");

        verify(instanceService).beforeInsert(draft.instance());
        verifyNoInteractions(instanceDao, nodeDao, routeDao, taskDao, eventDao);
    }

    private WorkflowSubmitDraft draft() {
        WorkflowInstance instance = new WorkflowInstance();
        instance.setId("instance-1");
        instance.setModuleAlias("sales.contract");
        instance.setRecordId("record-1");
        WorkflowNodeInstance node = new WorkflowNodeInstance();
        node.setId("node-1");
        node.setNodeKey("approve");
        WorkflowRouteInstance route = new WorkflowRouteInstance();
        route.setId("route-1");
        WorkflowTask task = new WorkflowTask();
        task.setId("task-1");
        task.setNodeInstanceId("node-1");
        WorkflowEvent event = new WorkflowEvent();
        event.setId("event-1");
        return new WorkflowSubmitDraft(instance, List.of(node), List.of(route), List.of(task), List.of(event),
                new WorkflowActivationResult(List.of(), List.of(), List.of(), List.of(), List.of(), List.of(), false));
    }

    private static final class RecordingPlugin implements WorkflowRuntimePlugin {
        private final List<WorkflowRuntimePluginContext> contexts = new ArrayList<>();

        @Override
        public String pluginKey() {
            return "recording";
        }

        @Override
        public void handle(WorkflowRuntimePluginContext context) {
            contexts.add(context);
        }

        List<WorkflowRuntimePluginContext> contexts() {
            return contexts;
        }

        List<WorkflowRuntimePluginEventType> events() {
            return contexts.stream().map(WorkflowRuntimePluginContext::eventType).toList();
        }
    }
}
