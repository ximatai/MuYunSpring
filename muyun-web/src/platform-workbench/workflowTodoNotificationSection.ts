import { hasEnabledModuleMenu } from './menuNavigation';
import {
  businessContentLabel,
  createWorkflowClient,
  presentationLabel,
  type HttpClient,
} from '@muyun/web-core';
import type { NotificationSection } from './notificationSections';

const workflowWorkbenchAlias = 'iam.workflow_workbench';
const workflowWorkbenchRoute = '/workflow/workbench';

/** The count is the unfiltered total of current-user workflow to-dos. */
export function createWorkflowTodoNotificationSection(http: HttpClient): NotificationSection {
  const client = createWorkflowClient(http);
  return {
    key: `${workflowWorkbenchAlias}.todo`,
    title: (language) => language.t('platform.workbench.notification.workflow-todo', '流程待办'),
    iconName: 'check',
    countLabel: (language) =>
      language.t('platform.screen.WorkflowWorkbenchView.my-pending-tasks', '待我办理'),
    route: workflowWorkbenchRoute,
    isVisible: ({ currentUser, menus }) =>
      Boolean(currentUser.tenantId) && hasEnabledModuleMenu(menus, workflowWorkbenchAlias),
    async loadCount({ signal }) {
      const { items } = await client.workbenchStats('todo', signal);
      const total = items.find((item) => item.code === 'ALL');
      if (!total) throw new Error('Workflow to-do total is missing from workbench statistics');
      return total.count;
    },
    async loadItems({ language, signal }) {
      const { records } = await client.workbenchPage('todo', 1, {}, '', 10, signal);
      return records.map(({ taskId, instanceId, business, nodeTitle, nodeTitleText, receivedAt }) => ({
        key: taskId ?? instanceId,
        title:
          business?.readable !== true
            ? language.t('platform.screen.WorkflowWorkbenchView.restricted-business-record', '受限业务记录')
            : (businessContentLabel(business.title ?? '', business.titleContentText, language) ??
                business.title) ||
              language.t('platform.screen.WorkflowWorkbenchView.untitled-business-record', '未命名业务'),
        occurredAt: receivedAt,
        description: presentationLabel(nodeTitle ?? '', nodeTitleText, language),
      }));
    },
  };
}
