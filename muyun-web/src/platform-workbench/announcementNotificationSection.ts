import { defineAsyncComponent, defineComponent, h, type PropType } from 'vue';
import { hasEnabledModuleMenu } from './menuNavigation';
import type { HttpClient } from '@muyun/web-core';
import {
  announcementBoardAlias,
  announcementBoardRoute,
  announcementSectionKey,
  createAnnouncementClient,
} from './announcement/announcementClient';
import type { NotificationSection, NotificationSectionPanelProps } from './notificationSections';

const PendingAnnouncements = defineAsyncComponent(() => import('./announcement/AnnouncementBoard.vue'));

export function createAnnouncementNotificationSection(http: HttpClient): NotificationSection {
  const client = createAnnouncementClient(http);
  const component = defineComponent({
    props: {
      context: { type: Object as PropType<NotificationSectionPanelProps['context']>, required: true },
      refreshRevision: { type: Number, required: true },
      invalidate: { type: Function as PropType<NotificationSectionPanelProps['invalidate']>, required: true },
    },
    setup: (props) => () =>
      h(PendingAnnouncements, {
        client,
        compact: true,
        timeZone: props.context.currentUser.timeZone,
        refreshRevision: props.refreshRevision,
        onInvalidate: props.invalidate,
      }),
  });
  return {
    key: announcementSectionKey,
    title: (language) => language.t('platform.announcement.board', '公告栏'),
    iconName: 'announcement',
    countLabel: (language) => language.t('platform.announcement.pending', '待签公告'),
    isVisible: ({ currentUser, menus }) =>
      Boolean(currentUser.tenantId) && hasEnabledModuleMenu(menus, announcementBoardAlias),
    route: announcementBoardRoute,
    component,
    async loadCount({ signal }) {
      const { count, evaluatedAt, nextExpiresAt } = await client.count(signal);
      if (!nextExpiresAt) return count;
      const remaining = Date.parse(nextExpiresAt) - Date.parse(evaluatedAt);
      return remaining >= 0 ? { count, refreshAfterMs: Math.max(1, remaining) } : count;
    },
  };
}
