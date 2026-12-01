import type { LanguageContext } from '@muyun/web-core';
import type {
  NotificationSection,
  NotificationSectionItem,
} from '../platform-workbench/notificationSections';

export function previewNotificationSource(
  section: Pick<NotificationSection, 'key' | 'route' | 'fullEntryMenu'> &
    Partial<Pick<NotificationSection, 'countLabel'>>,
  title: NotificationSection['title'],
  iconName: NotificationSection['iconName'],
  language: LanguageContext,
  choice?: { countLabel?: string; displayLabel?: string; staticItems?: boolean },
): NotificationSection {
  const t = (key: string, fallback: string) =>
    language.t(`platform.notification-sources.preview.${key}`, fallback);
  const samples: Record<string, readonly [string, string][]> = {
    'platform.internal_mail': [
      [t('mail-review', '请查阅十一月巡检报告'), t('sender', '运维组')],
      [t('mail-reply', '关于本周值班安排的回复'), t('new-reply', '收到新回复')],
    ],
    'platform.announcement_board.pending': [
      [t('winter-safety', '冬季施工现场安全巡查要求'), t('pending-signature', '待签收')],
      [t('maintenance', '十二月设备维护安排'), t('pending-signature', '待签收')],
    ],
    'iam.workflow_workbench.todo': [
      [t('workflow-approval', '设备维护申请'), t('workflow-stage', '部门审批')],
      [t('workflow-review', '安全培训计划'), t('workflow-stage', '部门审批')],
      [t('workflow-schedule', '十二月巡检计划'), t('workflow-stage', '部门审批')],
    ],
    'platform.retained_reminder.pending': [
      [t('reminder-deadline', '明天到期的巡检任务'), t('pending-attention', '待关注')],
    ],
  };
  const rows: NotificationSectionItem[] = (
    samples[section.key] ?? [[t('business-item', '一项需要关注的业务事项'), t('pending-attention', '待关注')]]
  ).map(([sampleTitle, description], index) => ({
    key: String(index),
    title: sampleTitle,
    description: [description, choice?.displayLabel].filter(Boolean).join(' · '),
    occurredAt: `2026-11-${String(28 - index).padStart(2, '0')}T01:40:00Z`,
    route: choice?.staticItems ? undefined : '/preview',
  }));
  const countLabel = choice?.countLabel;
  return {
    key: section.key,
    title,
    iconName,
    countLabel: countLabel ? () => countLabel : (section.countLabel ?? (() => '')),
    route: section.route,
    fullEntryMenu: section.fullEntryMenu,
    loadCount: async () => rows.length,
    loadItems: async () => rows,
  };
}
