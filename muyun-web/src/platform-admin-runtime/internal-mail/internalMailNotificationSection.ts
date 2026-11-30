import type { HttpClient } from '@muyun/web-core';
import type { NotificationSection } from '@muyun/platform-workbench';
import { createInternalMailClient, internalMailKey } from './internalMailClient';
import { internalMailRoute, linkedMailQueryKey, linkedMailBoxQueryKey } from './internalMailRoute';

export function createInternalMailNotificationSection(http: HttpClient): NotificationSection {
  const client = createInternalMailClient(http);
  return {
    key: internalMailKey,
    title: (language) => language.t('platform.workbench.internal-mail.title', '站内信'),
    countLabel: (language) => language.t('platform.workbench.internal-mail.unread-threads', '未读会话'),
    iconName: 'mail',
    route: internalMailRoute.route,
    isVisible: ({ currentUser }) => Boolean(currentUser.tenantId),
    loadCount: ({ signal }) => client.count(signal),
    async loadItems({ signal, language }) {
      const { records } = await client.preview(signal);
      return records.map(({ id, subject, sender, box, activityAt }) => ({
        key: id,
        title: subject,
        occurredAt: activityAt,
        description:
          box === 'SENT'
            ? language.t('platform.workbench.internal-mail.new-reply', '收到新回复')
            : sender.username,
        route: `${internalMailRoute.route}?${new URLSearchParams({
          [linkedMailQueryKey]: id,
          [linkedMailBoxQueryKey]: box === 'SENT' ? 'sent' : 'inbox',
        })}`,
      }));
    },
  };
}
