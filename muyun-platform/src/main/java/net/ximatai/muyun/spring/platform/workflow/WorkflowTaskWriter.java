package net.ximatai.muyun.spring.platform.workflow;

import net.ximatai.muyun.spring.platform.notification.BusinessNotificationNavigateAction;
import net.ximatai.muyun.spring.platform.notification.NotificationArrival;
import net.ximatai.muyun.spring.platform.notification.NotificationSectionChanges;
import org.springframework.stereotype.Service;

import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.Stream;

@Service
public class WorkflowTaskWriter {
    private static final String TODO_SECTION = "iam.workflow_workbench.todo";

    private final WorkflowTaskDao tasks;
    private final WorkflowTaskAssignmentPolicyService assignments;
    private final NotificationSectionChanges changes;

    public WorkflowTaskWriter(WorkflowTaskDao tasks, WorkflowTaskAssignmentPolicyService assignments,
                              NotificationSectionChanges changes) {
        this.tasks = Objects.requireNonNull(tasks, "tasks");
        this.assignments = Objects.requireNonNull(assignments, "assignments");
        this.changes = Objects.requireNonNull(changes, "changes");
    }

    void insert(WorkflowTask task) {
        tasks.insert(task);
        record(task, Set.of(), visibleUsers(task));
    }

    int updateByIdAndVersion(WorkflowTask task, Integer expectedVersion) {
        Set<String> before = task.getTenantId() == null ? Set.of() : visibleUsers(tasks.findById(task.getId()));
        int count = tasks.updateByIdAndVersion(task, expectedVersion);
        if (count > 0) record(task, before, visibleUsers(task));
        return count;
    }

    void delete(WorkflowTask task) {
        if (tasks.deleteById(task.getId()) > 0) record(task, visibleUsers(task), Set.of());
    }

    private Set<String> visibleUsers(WorkflowTask task) {
        if (!isTenantTodoKind(task) || task.getTaskStatus() != WorkflowTaskStatus.TODO) return Set.of();
        return Stream.of(task.getAssigneeId(), task.getDelegatedFromUserId())
                .filter(id -> id != null && !id.isBlank() && assignments.canSeeTodo(task, id))
                .collect(Collectors.toUnmodifiableSet());
    }

    private boolean isTenantTodoKind(WorkflowTask task) {
        return task != null && task.getTenantId() != null && task.getTaskKind() != null
                && WorkflowTaskKind.WORKBENCH_TODO_KINDS.contains(task.getTaskKind());
    }

    private void record(WorkflowTask task, Set<String> before, Set<String> after) {
        if (!before.equals(after)) {
            var arrival = new NotificationArrival(task.getId(), "platform.notification.arrival.workflow",
                    "有新的流程待办", "请在审批工作台查看办理详情", task.getCreatedAt(),
                    new BusinessNotificationNavigateAction("open", "查看详情", "iam.workflow_workbench",
                            null, "LIST", Map.of("tenantId", task.getTenantId()), true));
            changes.membershipChanged(task.getTenantId(), TODO_SECTION, task.getId(), before, after, arrival);
        }
    }
}
