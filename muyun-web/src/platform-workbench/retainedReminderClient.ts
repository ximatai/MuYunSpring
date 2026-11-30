import type { HttpClient } from '@muyun/web-core';

export const retainedReminderModuleAlias = 'platform.retained_reminder';
const path = `/${retainedReminderModuleAlias}`;

export interface RetainedReminderTarget {
  moduleAlias: string;
  recordId: string;
}

export interface RetainedReminder {
  id: string;
  revision: number;
  title: string;
  content: string;
  active: boolean;
  updatedAt: string;
  readAt?: string | null;
  acknowledgementPending: boolean;
  acknowledgedAt?: string | null;
  target?: RetainedReminderTarget | null;
}

export interface RetainedReminderPage {
  items: RetainedReminder[];
  hasMore: boolean;
}

export function createRetainedReminderClient(http: HttpClient) {
  return {
    async count(signal: AbortSignal) {
      const result = await http.request<{ count: number }>({ path: `${path}/count`, signal });
      return result.count;
    },
    list(page: number, signal: AbortSignal) {
      return http.request<RetainedReminderPage>({ path: `${path}/inbox`, query: { page }, signal });
    },
    respond(item: RetainedReminder, action: 'read' | 'acknowledge', signal: AbortSignal) {
      return http.request<void>({
        path: `${path}/${encodeURIComponent(item.id)}/${action}`,
        method: 'POST',
        body: { revision: item.revision },
        signal,
      });
    },
  };
}

export type RetainedReminderClient = ReturnType<typeof createRetainedReminderClient>;
