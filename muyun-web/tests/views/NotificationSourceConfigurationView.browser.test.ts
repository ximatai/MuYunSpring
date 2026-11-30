import { mount } from '@vue/test-utils';
import { defineComponent, h, ref, type FunctionalComponent } from 'vue';
import { expect, it, vi } from 'vitest';
import { page } from 'vitest/browser';
import { AppError, providePlatformTimeZoneContext, type HttpRequestOptions } from '@muyun/web-core';
import { UiSidePanelHost } from '@muyun/vue-ui-antdv';
import NotificationSourceConfigurationView from '@/views/NotificationSourceConfigurationView.vue';
import type {
  NotificationSection,
  NotificationSectionPanelProps,
} from '@/platform-workbench/notificationSections';
import WorkbenchNotifications from '@/platform-workbench/WorkbenchNotifications.vue';
import {
  provideNotificationSourceConfiguration,
  type NotificationSourceManagement,
  type NotificationSourceSave,
} from '@/platform-workbench/notificationSourceConfiguration';
import '@/styles.css';

it('previews ordered drafts safely, applies and cancels drawer edits, and keeps a conflicting draft', async () => {
  const mail = 'platform.internal_mail';
  const announcement = 'platform.announcement_board.pending';
  const workflow = 'iam.workflow_workbench.todo';
  const reminders = 'platform.retained_reminder.pending';
  const business = 'business.safety_alert';
  const withdrawn = 'business.withdrawn';
  const reduced = 'business.reduced';
  const initialOrder = [mail, announcement, workflow, reminders, business, withdrawn, reduced];
  const loadCount = vi.fn(async () => 0);
  const loadItems = vi.fn(async () => []);
  const loadUrgent = vi.fn(async () => 2);
  const showRuntime = ref(false);
  const mapPanel: FunctionalComponent<NotificationSectionPanelProps> = () => 'Live map';
  mapPanel.props = ['context', 'refreshRevision', 'invalidate'];
  const source = (
    key: string,
    title: string,
    iconName: NotificationSection['iconName'],
  ): NotificationSection => ({ key, title, iconName, loadCount, loadItems, countLabel: () => '待关注' });
  const sections = [
    source(mail, '站内信', 'mail'),
    source(announcement, '公告栏', 'announcement'),
    source(workflow, '流程待办', 'check'),
    source(reminders, '业务提醒', 'notification'),
    {
      ...source(business, '安全帽告警', 'safety'),
      configuration: {
        counts: { pending: { loadCount }, urgent: { loadCount: loadUrgent } },
        displays: { alerts: { loadItems }, map: { component: mapPanel } },
      },
    },
  ];
  const businessSource = sections.at(-1)!;
  sections.push(
    { ...businessSource, key: withdrawn, title: '撤回授权来源' },
    { ...businessSource, key: reduced, title: '选项缩减来源' },
  );
  let settings: NotificationSourceManagement = {
    version: 0,
    order: initialOrder,
    business: {
      [business]: { enabled: true, title: null, icon: null, countTarget: 'pending', displayTarget: 'alerts' },
    },
    choices: [
      {
        key: business,
        counts: [
          { id: 'pending', label: '待处置告警' },
          { id: 'urgent', label: '高优先级告警' },
        ],
        displays: [
          { id: 'alerts', label: '当前告警', mode: 'LIST' },
          { id: 'map', label: '安全巡检看板', mode: 'COMPONENT' },
        ],
      },
    ],
  };
  const baseSetting = settings.business[business]!;
  settings.business[withdrawn] = { ...baseSetting, enabled: false };
  settings.business[reduced] = { ...baseSetting, countTarget: 'urgent', enabled: false };
  const businessChoices = settings.choices[0]!;
  settings.choices.push({ ...businessChoices, key: withdrawn }, { ...businessChoices, key: reduced });
  const writes: NotificationSourceSave[] = [];
  let failNext = true;
  async function request<T>({ path, method, body }: HttpRequestOptions): Promise<T> {
    if (method === 'PUT') {
      const save = JSON.parse(JSON.stringify(body)) as NotificationSourceSave;
      writes.push(save);
      if (failNext) {
        settings = {
          ...settings,
          version: 1,
          order: settings.order.filter((key) => key !== withdrawn),
          business: {
            [business]: baseSetting,
            [reduced]: { ...baseSetting, countTarget: null, displayTarget: null, enabled: false },
          },
          choices: [
            businessChoices,
            {
              ...businessChoices,
              key: reduced,
              counts: businessChoices.counts.filter(({ id }) => id !== 'urgent'),
            },
          ],
        };
        failNext = false;
        throw new AppError('Concurrent edit', { status: 409 });
      }
      settings = { ...settings, ...save, business: { ...settings.business, ...save.business }, version: 2 };
      return { changeSetId: 'configuration-save', data: settings } as T;
    }
    if (path.includes('notification_source_configuration')) return settings as T;
    throw new Error(path);
  }
  const shell = defineComponent({
    setup() {
      providePlatformTimeZoneContext(ref('Asia/Shanghai'));
      const session = {
        currentUser: { userId: 'manager', username: '林岚', tenantId: 'site', system: false },
      };
      const configuration = provideNotificationSourceConfiguration({
        http: () => ({ request }),
        sections: () => sections,
        session: () => session,
        sessionScope: () => undefined,
      });
      return () =>
        h(
          UiSidePanelHost,
          {
            style: 'height: 100vh; overflow: auto; background: var(--muyun-selected)',
          },
          () =>
            showRuntime.value
              ? h(WorkbenchNotifications, {
                  session,
                  menus: [],
                  sections: configuration.displayed.value,
                  connected: false,
                })
              : h(NotificationSourceConfigurationView),
        );
    },
  });

  await page.viewport(1536, 920);
  const wrapper = mount(shell, { attachTo: document.body });
  try {
    const saveButton = page.getByRole('button', { name: '保存配置', exact: true });
    const preview = page.getByRole('region', { name: /面板预览/ });
    const previewTabs = preview.getByRole('group', { name: '消息通知' });
    const row = page.getByRole('row').filter({ hasText: '安全帽告警' });
    await expect.element(preview.getByText('2026-11-28 09:40')).toBeVisible();
    await expect.element(saveButton).toBeDisabled();
    await expect
      .element(page.getByRole('row').filter({ hasText: '站内信' }).getByText('平台管理'))
      .toBeVisible();
    expect(page.getByRole('switch').elements()).toHaveLength(3);
    await page.screenshot({ path: '../../test-results/notification-sources-desktop.png' });

    // Moving a grip updates table order and the same notification layout.
    const transfer = new DataTransfer();
    const grip = row.getByRole('button', { name: '调整 安全帽告警 的顺序' }).element();
    const firstRow = page.getByRole('row').filter({ hasText: '站内信' }).element();
    grip.dispatchEvent(new DragEvent('dragstart', { bubbles: true, dataTransfer: transfer }));
    firstRow.dispatchEvent(new DragEvent('dragover', { bubbles: true, dataTransfer: transfer }));
    firstRow.dispatchEvent(new DragEvent('drop', { bubbles: true, dataTransfer: transfer }));
    await expect
      .poll(() => previewTabs.getByRole('button').elements()[0]?.getAttribute('aria-label'))
      .toBe('安全帽告警');

    await row.getByRole('button', { name: '编辑 安全帽告警' }).click();
    const title = page.getByRole('textbox', { name: '显示名称' });
    await expect.element(title).toBeVisible();
    await page.screenshot({ path: '../../test-results/notification-sources-drawer.png' });
    await title.fill('应保留原名');
    await page.getByRole('button', { name: /^取\s*消$/ }).click();
    await expect.element(row.getByText('安全帽告警')).toBeVisible();

    await row.getByRole('button', { name: '编辑 安全帽告警' }).click();
    await title.fill('现场巡检告警');
    await page.getByText('待处置告警', { exact: true }).click();
    await page.getByText('高优先级告警', { exact: true }).click();
    await page.getByText('标准列表 · 当前告警', { exact: true }).click();
    await page.getByText('宿主组件 · 安全巡检看板', { exact: true }).click();
    await page.getByRole('button', { name: /^应\s*用$/ }).click();
    await previewTabs.getByRole('button', { name: '现场巡检告警' }).click();
    await expect.element(preview.getByText('高优先级告警', { exact: true })).toBeVisible();
    await expect.element(preview.getByText(/宿主组件 · 安全巡检看板/)).toBeVisible();
    await expect.element(page.getByText('Live map')).not.toBeInTheDocument();
    expect(writes).toHaveLength(0);
    const enabled = page.getByRole('switch', { name: '启用 现场巡检告警' });
    await enabled.click();
    await expect.element(previewTabs.getByRole('button', { name: '现场巡检告警' })).not.toBeInTheDocument();
    await enabled.click();

    await page.getByRole('switch', { name: '启用 撤回授权来源' }).click();
    await page.getByRole('switch', { name: '启用 选项缩减来源' }).click();
    await saveButton.click();
    await expect.element(page.getByText(/草稿已保留/)).toBeVisible();
    await expect.element(previewTabs.getByRole('button', { name: '现场巡检告警' })).toBeVisible();
    await page.getByRole('button', { name: '保留草稿并加载新版本' }).click();
    const removedDrafts = page.getByText(/2 项草稿因来源或选项不可用已移除/).query() !== null;
    await expect.element(page.getByRole('row').filter({ hasText: '撤回授权来源' })).not.toBeInTheDocument();
    await saveButton.click();
    await expect.element(page.getByText('配置已保存')).toBeVisible();
    expect(writes.map(({ version }) => version)).toEqual([0, 1]);
    expect(writes[1]?.order[0]).toBe(business);
    expect(Object.keys(writes[0]!.business)).toEqual([business, withdrawn, reduced]);
    expect(Object.keys(writes[1]!.business)).toEqual([business]);
    expect(removedDrafts).toBe(true);
    expect(writes[1]?.order).not.toContain(withdrawn);
    expect(writes[1]?.business[business]?.title).toBe('现场巡检告警');
    expect(writes[1]?.business[business]?.countTarget).toBe('urgent');
    expect(writes[1]?.business[business]?.displayTarget).toBe('map');
    expect(loadCount).not.toHaveBeenCalled();
    expect(loadUrgent).not.toHaveBeenCalled();
    expect(loadItems).not.toHaveBeenCalled();

    await page.viewport(390, 890);
    expect(document.querySelector('main')!.scrollWidth).toBeLessThanOrEqual(390);
    await page.screenshot({ path: '../../test-results/notification-sources-mobile.png' });

    showRuntime.value = true;
    await page.getByRole('button', { name: '消息通知，共 2 项' }).click();
    await expect.element(page.getByRole('heading', { name: '现场巡检告警' })).toBeVisible();
    await expect.element(page.getByText('Live map')).toBeVisible();
    expect(loadUrgent).toHaveBeenCalled();
    expect(loadItems).not.toHaveBeenCalled();
  } finally {
    wrapper.unmount();
  }
});
