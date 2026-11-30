import { describe, expect, it, vi } from 'vitest';
import { createLanguageContext, type HttpClient, type HttpRequestOptions } from '@muyun/web-core';
import type { NotificationSectionRequest } from '@/platform-workbench/notificationSections';
import { createWorkflowTodoNotificationSection } from '@/platform-workbench/workflowTodoNotificationSection';

describe('workflow to-do notification section', () => {
  it('uses an authorized menu and existing statistics and page endpoints from the signed-in context', async () => {
    const requests: HttpRequestOptions[] = [];
    const request = vi.fn(async (options: HttpRequestOptions) => {
      requests.push(options);
      return options.path.endsWith('/stats')
        ? {
            items: [
              { code: 'ALL', count: 3 },
              { code: 'ONTIME', count: 2 },
            ],
          }
        : {
            records: [
              {
                instanceId: 'one',
                taskId: 'task-1',
                nodeTitle: '复核',
                receivedAt: '2026-11-28T01:40:00Z',
                business: { readable: true, title: '质检单 A' },
              },
              { instanceId: 'two', taskId: 'task-2', business: { readable: false, title: '限制字段' } },
            ],
          };
    }) as HttpClient['request'];

    const section = createWorkflowTodoNotificationSection({ request });
    const context: NotificationSectionRequest = {
      currentUser: { userId: 'alice', tenantId: 'tenant-a', system: false },
      menus: [
        {
          record: {
            id: 'workflow',
            title: '审批工作台',
            schemeId: 'test',
            moduleAlias: 'iam.workflow_workbench',
          },
          children: [],
        },
      ],
      language: createLanguageContext(),
      signal: new AbortController().signal,
    };

    expect(section.key).toBe('iam.workflow_workbench.todo');
    expect(section.isVisible?.(context)).toBe(true);
    expect(section.isVisible?.({ ...context, menus: [] })).toBe(false);
    expect(section.isVisible?.({ ...context, currentUser: { userId: 'root', system: true } })).toBe(false);
    expect(await section.loadCount(context)).toBe(3);
    expect(requests.map(({ path }) => path)).toEqual(['/iam.workflow_workbench/todo/stats']);
    expect(await section.loadItems?.(context)).toEqual([
      { key: 'task-1', title: '质检单 A', description: '复核', occurredAt: '2026-11-28T01:40:00Z' },
      { key: 'task-2', title: '受限业务记录', description: '' },
    ]);
    expect(requests[1]).toMatchObject({
      path: '/iam.workflow_workbench/todo/page',
      method: 'POST',
      body: { query: { page: { pageNum: 1, pageSize: 10 } }, keyword: '' },
      signal: context.signal,
    });
  });
});
