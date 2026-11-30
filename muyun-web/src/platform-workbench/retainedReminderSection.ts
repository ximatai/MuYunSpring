import { defineAsyncComponent, h, type FunctionalComponent } from 'vue';
import type { HttpClient } from '@muyun/web-core';
import type { NotificationSection, NotificationSectionPanelProps } from './notificationSections';
import { createRetainedReminderClient, retainedReminderModuleAlias } from './retainedReminderClient';
import type { PageDescriptorResolveOptions } from './menuNavigation';

const RetainedReminderPanel = defineAsyncComponent(() => import('./RetainedReminderPanel.vue'));

export const retainedReminderSectionKey = `${retainedReminderModuleAlias}.pending`;

/** Pass the host route catalog when source records can open in registered business pages. */
export function createRetainedReminderSection(
  http: HttpClient,
  resolveOptions?: PageDescriptorResolveOptions,
): NotificationSection {
  const client = createRetainedReminderClient(http);
  const sectionPanel: FunctionalComponent<NotificationSectionPanelProps> = (props) =>
    h(RetainedReminderPanel, { ...props, client, resolveOptions });
  sectionPanel.props = ['context', 'refreshRevision', 'invalidate'];

  return {
    key: retainedReminderSectionKey,
    title: (language) => language.t('platform.reminders.title', '业务提醒'),
    iconName: 'notification',
    countLabel: (language) => language.t('platform.reminders.attention', '待关注'),
    isVisible: ({ currentUser }) => Boolean(!currentUser.system && currentUser.tenantId),
    loadCount: ({ signal }) => client.count(signal),
    component: sectionPanel,
  };
}
