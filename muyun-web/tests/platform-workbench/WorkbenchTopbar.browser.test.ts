import { mount, flushPromises } from '@vue/test-utils';
import { defineComponent, h, ref, type FunctionalComponent } from 'vue';
import { expect, it, vi } from 'vitest';
import { page, userEvent } from 'vitest/browser';
import WorkbenchPageTitle from '@/platform-workbench/WorkbenchPageTitle.vue';
import Workbench from '@/platform-workbench/Workbench.vue';
import WorkbenchNotifications from '@/platform-workbench/WorkbenchNotifications.vue';
import type { NotificationSectionPanelProps } from '@/platform-workbench/notificationSections';
import { UiModal, UiThemeProvider } from '@muyun/vue-ui-antdv';
import { uiThemeSkins } from '@/vue-ui-antdv/theme';
import AppWorkbenchShell from '@/consumer/AppWorkbenchShell.vue';
import { createRetainedReminderSection } from '@/platform-workbench/retainedReminderSection';
import type { WebBusinessNotification, WorkbenchStartupState } from '@muyun/web-contracts';
import type { AssistantTurnRequester, HttpRequestOptions } from '@muyun/web-core';
import '@/styles.css';

it.each(uiThemeSkins)('keeps global tools aligned and usable from desktop to phone in $id', async (skin) => {
  const wrapper = mount(UiThemeProvider, {
    attachTo: document.body,
    props: { theme: skin.theme, scope: 'global' },
    slots: {
      default: () =>
        h(Workbench, {
          assistantAvailable: true,
          assistantRequestTurn: (() => Promise.resolve()) as unknown as AssistantTurnRequester,
          currentUserEmployeeName: '一位姓名很长的职员用于检查文字省略',
          startup: {
            session: { currentUser: { userId: 'admin', username: 'admin', system: true } },
            menus: [],
            tabs: [{ key: 'applications', title: '应用管理' }],
            activeTabKey: 'applications',
          },
        }),
    },
    global: { stubs: { WorkbenchAssistantPanel: true, WorkbenchMenu: true } },
  });
  try {
    for (const width of [1004, 720, 520, 375, 320]) {
      await page.viewport(width, 804);
      await flushPromises();
      const header = wrapper.get('.app-topbar').element.getBoundingClientRect();
      const tools = wrapper.get('.topbar-actions').element.getBoundingClientRect();
      const identity = wrapper.get('.topbar-identity').element.getBoundingClientRect();
      expect(header.height).toBeLessThanOrEqual(56);
      expect(identity.right).toBeLessThanOrEqual(tools.left + 1);
      expect(tools.right).toBeLessThanOrEqual(width);
      const buttons = ['AI 助手', '账号菜单：admin'].map(
        (label) => wrapper.get(`button[aria-label="${label}"]`).element,
      );
      for (const button of buttons) {
        expect(button.getBoundingClientRect().height).toBe(36);
        expect(button.getBoundingClientRect().width).toBeGreaterThanOrEqual(36);
        expect(button.getBoundingClientRect().top).toBe(buttons[0]!.getBoundingClientRect().top);
      }
      const assistant = buttons[0]!.getBoundingClientRect();
      const icon = wrapper.get('.assistant-toggle svg').element.getBoundingClientRect();
      const label = wrapper.get('.assistant-label').element.getBoundingClientRect();
      if (width > 560) {
        expect(label.left - icon.right).toBeCloseTo(8, 0);
      } else {
        expect(label.width).toBe(0);
        expect(icon.left + icon.width / 2).toBeCloseTo(assistant.left + assistant.width / 2, 0);
      }
      expect(wrapper.get('.app-topbar').text()).toContain('应用管理');
      const title = wrapper.get('.workbench-page-refresh').element.getBoundingClientRect();
      expect(title.width).toBeGreaterThan(32);
      expect(title.right).toBeLessThanOrEqual(tools.left);
      expect(wrapper.findAll('.workbench-page-refresh')).toHaveLength(1);
      if (width <= 480)
        await expect
          .poll(() => getComputedStyle(wrapper.get('.workbench-page-refresh-icon').element).opacity)
          .toBe('1');
      expect(wrapper.get('.tab-strip').text()).toContain('应用管理');
      const account = wrapper.get('.user-button').element.getBoundingClientRect();
      const caret = wrapper.get('.user-caret').element.getBoundingClientRect();
      expect(Math.abs(caret.top + caret.height / 2 - (account.top + account.height / 2))).toBeLessThan(1);
      expect(caret.right).toBeLessThan(account.right);
      expect(caret.width).toBe(12);
      if (width > 480) {
        const userButton = wrapper.get('.user-button').element;
        const style = getComputedStyle(userButton);
        const innerHeight =
          account.height -
          parseFloat(style.paddingTop) -
          parseFloat(style.paddingBottom) -
          parseFloat(style.borderTopWidth) -
          parseFloat(style.borderBottomWidth);
        const metadata = wrapper.get('.user-meta').element.getBoundingClientRect();
        expect(metadata.height).toBeLessThanOrEqual(innerHeight);
        expect(
          Math.abs(metadata.top + metadata.height / 2 - (account.top + account.height / 2)),
        ).toBeLessThan(1);
        const name = wrapper.get('.user-meta small').element;
        expect(name.textContent).toContain('一位姓名很长的职员');
        expect(name.getBoundingClientRect().right).toBeLessThanOrEqual(caret.left);
        expect(name.scrollWidth).toBeGreaterThan(name.clientWidth);
      }
      expect(wrapper.find('.skin-button').exists()).toBe(false);
      expect(getComputedStyle(wrapper.get('.user-button').element).borderTopWidth).toBe('1px');
      expect(getComputedStyle(wrapper.get('.user-button').element).borderTopColor).not.toBe(
        'rgba(0, 0, 0, 0)',
      );
      expect(wrapper.find('button[aria-label="语言设置"]').exists()).toBe(false);
    }
  } finally {
    wrapper.unmount();
  }
});

it('keeps long page titles inside the handset workspace without clipping menu actions or page content', async () => {
  const title = 'review_account_for_multi_position_sales · 权限查询';
  await page.viewport(390, 784);
  const wrapper = mount(Workbench, {
    attachTo: document.body,
    slots: {
      'topbar-actions': () =>
        h('button', { type: 'button', style: 'width:36px;height:36px', 'aria-label': '业务扩展示例' }),
    },
    props: {
      currentUserEmployeeName: '一位姓名很长的职员用于检查文字省略',
      notificationSections: [
        {
          key: 'empty',
          title: '告警',
          iconName: 'notification',
          countLabel: () => '待关注告警',
          loadCount: async () => 0,
          loadItems: async () => [],
        },
      ],
      assistantAvailable: true,
      assistantRequestTurn: (() => Promise.resolve()) as unknown as AssistantTurnRequester,
      startup: {
        session: { currentUser: { userId: 'admin', username: 'admin', system: true } },
        menus: [],
        tabs: [{ key: 'access', title }],
        activeTabKey: 'access',
      },
    },
    global: { stubs: { WorkbenchAssistantPanel: true, WorkbenchMenu: true } },
  });
  const rect = (selector: string) => wrapper.get(selector).element.getBoundingClientRect();
  try {
    for (const width of [390, 320, 480, 481, 560, 561, 720, 768]) {
      await page.viewport(width, 784);
      await flushPromises();
      for (const part of ['.app-topbar', '.tab-strip', '.app-content', '.topbar-actions', '.user-button']) {
        const box = rect(part);
        expect(box.left, part).toBeGreaterThanOrEqual(0);
        expect(box.right, part).toBeLessThanOrEqual(width + 1);
      }
      for (const name of ['消息通知', 'AI 助手', '业务扩展示例', '账号菜单：admin']) {
        const action = rect(`button[aria-label="${name}"]`);
        expect(action.width, name).toBeGreaterThanOrEqual(36);
        expect(action.right, name).toBeLessThanOrEqual(width + 1);
      }
      const label = wrapper.get('.workbench-page-title-label').element;
      const button = wrapper.get('.workbench-page-refresh');
      expect(button.attributes('aria-label')).toContain(title);
      expect(rect('.workbench-page-refresh-icon').right, String(width)).toBeLessThanOrEqual(
        rect('.topbar-actions').left,
      );
      expect(rect('.assistant-label').width === 0, String(width)).toBe(width <= 560);
      const mark = rect('.workbench-brand-mark');
      const menu = rect('.workbench-brand-identity');
      expect(mark.left).toBeGreaterThanOrEqual(menu.left);
      expect(mark.right).toBeLessThanOrEqual(menu.right);
      expect(menu.right).toBeLessThanOrEqual(rect('.workbench-page-refresh').left + 1);
      if (width <= 480) {
        expect(label.clientWidth).toBeGreaterThan(0);
        expect(label.scrollWidth).toBeGreaterThan(label.clientWidth);
        expect(getComputedStyle(label).textOverflow).toBe('ellipsis');
      }
    }
  } finally {
    wrapper.unmount();
  }
});

it('reserves refresh space and makes the same title action discoverable by keyboard and mouse', async () => {
  await page.viewport(1004, 804);
  const wrapper = mount(WorkbenchPageTitle, {
    attachTo: document.body,
    props: { title: '一个需要省略显示的非常长的业务页面标题' },
    attrs: { style: 'width:240px' },
  });
  try {
    const button = wrapper.get('button').element as HTMLButtonElement;
    const icon = wrapper.get('.workbench-page-refresh-icon').element;
    const label = wrapper.get('.workbench-page-title-label').element as HTMLElement;
    await page.elementLocator(document.body).hover();
    await expect.poll(() => getComputedStyle(icon).opacity).toBe('0');
    const before = button.getBoundingClientRect();
    expect(label.scrollWidth).toBeGreaterThan(label.clientWidth);
    await userEvent.keyboard('{Tab}');
    expect(document.activeElement).toBe(button);
    await expect.poll(() => getComputedStyle(icon).opacity).toBe('1');
    await userEvent.keyboard('{Enter}');
    expect(wrapper.emitted('refresh')).toHaveLength(1);
    await page.elementLocator(label).click();
    await page.elementLocator(icon).click();
    expect(wrapper.emitted('refresh')).toHaveLength(3);
    expect(button.getBoundingClientRect().width).toBe(before.width);
    expect(button.getBoundingClientRect().left).toBe(before.left);
  } finally {
    wrapper.unmount();
  }
});

it('opens language preferences through the account menu and closes the shared dialog', async () => {
  await page.viewport(1004, 804);
  const { default: WorkbenchGlobalTools } = await import('@/platform-workbench/WorkbenchGlobalTools.vue');
  const wrapper = mount(WorkbenchGlobalTools, {
    attachTo: document.body,
    global: { stubs: { transition: false, 'transition-group': false } },
    props: { currentUser: { userId: 'admin', system: true }, assistantAvailable: true, assistantOpen: false },
  });
  try {
    await page.elementLocator(wrapper.get('.user-button').element).click();
    await page.getByRole('menuitem', { name: '语言设置', exact: true }).click();
    await expect.element(page.getByRole('dialog')).toBeVisible();
    await expect.element(page.getByText('界面语言', { exact: true })).toBeVisible();
    await expect.element(page.getByText('业务阅读语言', { exact: true })).toBeVisible();
    await page.getByRole('button', { name: '完成', exact: true }).click();
    await expect
      .poll(() => wrapper.findComponent({ name: 'WorkbenchLanguageSettings' }).props('open'))
      .toBe(false);
    await expect.element(page.getByText('界面语言', { exact: true })).not.toBeVisible();
    await page.elementLocator(wrapper.get('.user-button').element).click();
    await expect.element(page.getByRole('menuitem', { name: '语言设置', exact: true })).toBeVisible();
    expect(wrapper.emitted('userCommand')).toBeUndefined();
  } finally {
    wrapper.unmount();
  }
});

it.each(uiThemeSkins)(
  'retains visible account hover, keyboard focus and expanded feedback in $id',
  async (skin) => {
    await page.viewport(1004, 804);
    const { default: WorkbenchGlobalTools } = await import('@/platform-workbench/WorkbenchGlobalTools.vue');
    const wrapper = mount(UiThemeProvider, {
      attachTo: document.body,
      props: { theme: skin.theme, scope: 'global' },
      slots: {
        default: () =>
          h(WorkbenchGlobalTools, {
            currentUser: { userId: 'admin', username: 'admin', system: true },
            employeeName: '张三',
            assistantAvailable: true,
            assistantOpen: false,
          }),
      },
    });
    try {
      const button = wrapper.get('.user-button').element as HTMLButtonElement;
      await page.elementLocator(document.body).hover();
      const background = getComputedStyle(button).backgroundColor;
      await page.elementLocator(button).hover();
      expect(getComputedStyle(button).cursor).toBe('pointer');
      expect(getComputedStyle(button).backgroundColor).not.toBe(background);
      await page.elementLocator(document.body).hover();
      let focusColor: string | undefined;
      for (const selector of ['.assistant-toggle', '.user-button']) {
        await userEvent.keyboard('{Tab}');
        const tool = wrapper.get(selector).element;
        expect(document.activeElement).toBe(tool);
        expect(getComputedStyle(tool).outlineStyle).toBe('solid');
        expect(getComputedStyle(tool).outlineWidth).toBe('2px');
        expect(getComputedStyle(tool).outlineOffset).toBe('2px');
        focusColor ??= getComputedStyle(tool).outlineColor;
        expect(getComputedStyle(tool).outlineColor).toBe(focusColor);
      }
      expect(document.activeElement).toBe(button);
      expect(button.matches(':focus-visible')).toBe(true);
      expect(getComputedStyle(button).outlineStyle).toBe('solid');
      expect(getComputedStyle(button).outlineWidth).toBe('2px');
      await userEvent.keyboard('{Enter}');
      await expect.poll(() => button.getAttribute('aria-expanded')).toBe('true');
      expect(getComputedStyle(button).backgroundColor).not.toBe(background);
      expect(wrapper.get('.user-meta small').text()).toBe('张三');
      const menuItems = document.querySelectorAll('.muyun-ui-dropdown-overlay li.ant-dropdown-menu-item');
      expect(menuItems.length).toBeGreaterThanOrEqual(6);
      for (const item of menuItems) {
        expect(item.querySelector('.ui-dropdown-item-icon svg')).not.toBeNull();
        expect(item.querySelector('.ui-dropdown-item-icon')?.getAttribute('aria-hidden')).toBe('true');
      }
      await page.getByRole('menuitem', { name: '皮肤切换', exact: true }).click();
      expect(wrapper.findComponent(WorkbenchGlobalTools).emitted('userCommand')).toEqual([['themeSkin']]);
      await expect.poll(() => button.getAttribute('aria-expanded')).toBe('false');
    } finally {
      wrapper.unmount();
    }
  },
);

it('hosts a custom dropdown before the account on desktop and phone', async () => {
  const { default: AppWorkbenchShell } = await import('@/consumer/AppWorkbenchShell.vue');
  const { UiButton, UiDropdown } = await import('@muyun/vue-ui-antdv');
  const selected: string[] = [];
  const wrapper = mount(AppWorkbenchShell, {
    attachTo: document.body,
    props: {
      location: '/',
      startup: {
        session: { currentUser: { userId: 'admin', username: 'admin', system: true } },
        menus: [],
        tabs: [],
      },
    },
    slots: {
      'topbar-actions': ({ currentUser }) =>
        h(
          UiDropdown,
          {
            items: [{ key: 'report', title: '业务报表' }],
            onSelect: (key: string) => selected.push(key),
          },
          {
            default: ({ toggle, open }: { toggle: () => void; open: boolean }) =>
              h(UiButton, {
                ariaLabel: `业务入口：${currentUser?.username}`,
                'aria-haspopup': 'menu',
                'aria-expanded': open,
                iconOnly: true,
                iconName: 'app',
                style: { borderRadius: '50%', width: '36px', height: '36px' },
                onClick: (event: MouseEvent) => {
                  event.stopPropagation();
                  toggle();
                },
              }),
          },
        ),
    },
  });
  try {
    for (const width of [1004, 375, 320]) {
      await page.viewport(width, 804);
      await flushPromises();
      const button = wrapper.get('button[aria-label="业务入口：admin"]');
      const rect = button.element.getBoundingClientRect();
      const account = wrapper.get('.user-button').element.getBoundingClientRect();
      expect(rect.width).toBeGreaterThanOrEqual(32);
      expect(rect.right).toBeLessThanOrEqual(account.left);
      expect(account.right).toBeLessThanOrEqual(width);
      expect(Math.abs(rect.top + rect.height / 2 - (account.top + account.height / 2))).toBeLessThan(1);
      expect(getComputedStyle(button.element).borderRadius).toBe('50%');
      await page.elementLocator(button.element).click();
      await expect.element(page.getByRole('menuitem', { name: '业务报表', exact: true })).toBeVisible();
      await page.getByRole('menuitem', { name: '业务报表', exact: true }).click();
      await expect.poll(() => button.attributes('aria-expanded')).toBe('false');
      expect(wrapper.get('.user-button').attributes('aria-expanded')).toBe('false');
    }
    expect(selected).toEqual(['report', 'report', 'report']);
    expect(wrapper.emitted('userCommand')).toBeUndefined();
  } finally {
    wrapper.unmount();
  }
});

it('keeps the notification trigger and panel usable at phone width and restores focus on Escape', async () => {
  const wrapper = mount(Workbench, {
    attachTo: document.body,
    props: {
      startup: {
        session: { currentUser: { userId: 'admin', username: 'admin', system: true } },
        menus: [],
      },
      notificationSections: [
        {
          key: 'empty',
          title: '告警',
          iconName: 'notification',
          countLabel: () => '待关注告警',
          loadCount: async () => 0,
          loadItems: async () => [],
        },
      ],
    },
  });
  try {
    await page.viewport(320, 660);
    const button = wrapper.get('button[aria-label="消息通知"]');
    const bell = page.elementLocator(button.element);
    const rect = button.element.getBoundingClientRect();
    const account = wrapper.get('.user-button').element.getBoundingClientRect();
    expect(rect.right).toBeLessThanOrEqual(account.left);
    expect(rect.height).toBe(36);
    expect(button.find('.notification-trigger-count').exists()).toBe(false);

    await bell.click();
    const dialog = page.getByRole('dialog', { name: '消息通知' });
    await expect.element(dialog).toBeVisible();
    await expect.element(dialog.getByText('暂无事项')).toBeVisible();
    await expect.poll(() => dialog.element().getBoundingClientRect().left).toBeGreaterThanOrEqual(0);
    await expect.poll(() => dialog.element().getBoundingClientRect().right).toBeLessThanOrEqual(320);
    await expect.element(dialog).toHaveFocus();

    await userEvent.keyboard('{Escape}');
    await expect.element(dialog).not.toBeInTheDocument();
    await expect.element(bell).toHaveFocus();
  } finally {
    wrapper.unmount();
  }
});

it.each([
  [1280, 880, false],
  [320, 660, false],
  [320, 660, true],
] as const)('overlays the bell badge at %i × %i with preview=%s', async (width, height, preview) => {
  await page.viewport(width, height);
  const session = { currentUser: { userId: 'reader', system: false } };
  let emptyGeometry: number[] | undefined;
  for (const count of [0, 3, 24, 12345]) {
    const sections = [
      {
        key: 'mail',
        title: '站内信',
        iconName: 'mail' as const,
        countLabel: () => '未读',
        loadCount: async () => count,
        loadItems: async () => [],
      },
    ];
    const wrapper = mount(UiThemeProvider, {
      attachTo: document.body,
      props: { theme: uiThemeSkins[0]!.theme, scope: 'global' },
      slots: {
        default: () =>
          preview
            ? h(WorkbenchNotifications, { session, menus: [], sections, preview, connected: false })
            : h(Workbench, { startup: { session, menus: [] }, notificationSections: sections }),
      },
    });
    try {
      const bell = page.getByRole('button', {
        name: count ? `消息通知，共 ${count} 项` : '消息通知',
        exact: true,
      });
      await expect.element(bell).toBeVisible();
      const button = bell.element().getBoundingClientRect();
      const icon = bell.element().querySelector('svg')!.getBoundingClientRect();
      const badge = bell.element().querySelector('.notification-trigger-count');
      const neighbor = wrapper.element.querySelector('.user-button')?.getBoundingClientRect();
      const geometry = [button.left, button.width, icon.left, icon.top, neighbor?.left ?? 0];

      expect(icon.left + icon.width / 2).toBeCloseTo(button.left + button.width / 2, 1);
      expect(icon.top + icon.height / 2).toBeCloseTo(button.top + button.height / 2, 1);
      if (count === 0) {
        expect(badge).toBeNull();
        emptyGeometry = geometry;
      } else {
        expect(geometry).toEqual(emptyGeometry);
        expect(badge?.textContent?.trim()).toBe(count > 99 ? '99+' : String(count));
        expect(badge?.getAttribute('aria-hidden')).toBe('true');
        expect(getComputedStyle(badge!).position).toBe('absolute');
        const bounds = badge!.getBoundingClientRect();
        expect(bounds.top).toBeLessThan(icon.top);
        expect(bounds.bottom).toBeLessThan(icon.top + icon.height / 2);
        expect(bounds.right).toBeGreaterThan(icon.right);
        if (neighbor) expect(bounds.right).toBeLessThanOrEqual(neighbor.left);
      }
    } finally {
      wrapper.unmount();
    }
  }
});

it.each([
  { width: 1024, height: 768 },
  { width: 320, height: 320 },
])(
  'keeps the notification card in place across content states at $width × $height',
  async ({ width, height }) => {
    let finishLoading!: () => void;
    const pending = new Promise<void>((resolve) => {
      finishLoading = resolve;
    });
    const rows = Array.from({ length: 24 }, (_, index) => ({
      key: String(index),
      title: `巡检任务 ${index + 1}`,
    }));
    let workflowCount = rows.length;
    const wrapper = mount(Workbench, {
      attachTo: document.body,
      props: {
        startup: { session: { currentUser: { userId: 'reader', system: true } }, menus: [] },
        notificationSections: [
          {
            key: 'mail',
            title: '站内信',
            iconName: 'mail',
            countLabel: () => '未读',
            loadCount: async () => 0,
            loadItems: async () => {
              await pending;
              return [];
            },
          },
          {
            key: 'announcements',
            title: '公告待签',
            iconName: 'notification',
            countLabel: () => '待签',
            loadCount: async () => 1,
            loadItems: async () => [{ key: 'notice', title: '值班交接' }],
          },
          {
            key: 'reminders',
            title: '留存提醒',
            iconName: 'notification',
            countLabel: () => '待处理',
            loadCount: async () => {
              throw new Error('Count unavailable');
            },
            loadItems: async () => {
              throw new Error('Content unavailable');
            },
          },
          {
            key: 'workflow',
            title: '流程待办',
            iconName: 'check',
            countLabel: () => '待办',
            loadCount: async () => workflowCount,
            loadItems: async () => rows,
          },
        ],
      },
    });
    try {
      await page.viewport(width, height);
      const bell = page.getByRole('button', { name: '消息通知，共 25 项，部分数量暂不可用' });
      await bell.click();
      const dialog = page.getByRole('dialog', { name: '消息通知' });
      const rail = dialog.getByRole('group', { name: '消息通知' });
      const card = () => dialog.getByRole('region').element().parentElement!.getBoundingClientRect();
      const cardGeometry = () => {
        const { top, height } = card();
        return { top, height, titleTop: dialog.getByRole('heading').element().getBoundingClientRect().top };
      };
      await expect.element(dialog.getByRole('status').filter({ hasText: '正在加载' })).toBeVisible();
      await expect
        .poll(() => card().top)
        .toBeGreaterThanOrEqual(bell.element().getBoundingClientRect().bottom);
      const loadingGeometry = cardGeometry();

      finishLoading();
      await expect.element(dialog.getByText('暂无事项')).toBeVisible();
      await expect.poll(cardGeometry).toEqual(loadingGeometry);

      expect(card().bottom).toBeLessThanOrEqual(height);
      expect(rail.element().getBoundingClientRect().bottom).toBeLessThan(card().bottom);
      const tabs = rail.getByRole('button').elements();
      for (const [index, button] of tabs.entries()) {
        const bounds = button.getBoundingClientRect();
        const icon = button.querySelector('svg')!.getBoundingClientRect();
        const previous = tabs[index - 1];
        expect(bounds.right).toBeCloseTo(card().left, 1);
        expect(bounds.width).toBe(tabs[0]!.getBoundingClientRect().width);
        expect(icon.left + icon.width / 2).toBeCloseTo(bounds.left + bounds.width / 2, 1);
        expect(icon.top + icon.height / 2).toBeCloseTo(bounds.top + bounds.height / 2, 1);
        if (previous) {
          expect(bounds.top).toBe(previous.getBoundingClientRect().bottom);
          expect(getComputedStyle(previous).borderEndStartRadius).toBe('0px');
          expect(getComputedStyle(button).borderStartStartRadius).toBe('0px');
        }

        const badge = button.querySelector('.notification-section-count');
        expect(badge?.textContent?.trim()).toBe([undefined, '1', '!', '24'][index]);
        if (badge) {
          const count = badge.getBoundingClientRect();
          expect(count.left + count.width / 2).toBeGreaterThan(icon.right);
          expect(count.top).toBeGreaterThan(bounds.top);
          expect(count.bottom).toBeLessThanOrEqual(icon.top + 1);
          expect(count.right).toBeLessThan(bounds.right);
          expect(button.contains(document.elementFromPoint(count.right - 1, count.top + 5))).toBe(true);
        }
      }
      await expect
        .element(rail.getByRole('button', { name: '留存提醒' }))
        .toHaveAttribute('aria-description', '数量暂不可用');
      await expect
        .element(rail.getByRole('button', { name: '流程待办' }))
        .toHaveAttribute('aria-description', '待办 24');
      const workflow = rail.getByRole('button', { name: '流程待办' });
      const workflowIconOffset = () => {
        const button = workflow.element();
        const bounds = button.getBoundingClientRect();
        const icon = button.querySelector('svg')!.getBoundingClientRect();
        return { x: icon.left - bounds.left, y: icon.top - bounds.top };
      };
      const twoDigitIconOffset = workflowIconOffset();

      for (const [section, content] of [
        ['公告待签', '值班交接'],
        ['留存提醒', '暂时无法加载板块内容'],
        ['流程待办', '巡检任务 24'],
      ] as const) {
        await rail.getByRole('button', { name: section }).click();
        await expect.element(dialog.getByRole('heading', { name: section })).toBeVisible();
        await expect.element(dialog.getByText(content)).toBeInTheDocument();
        await expect.poll(cardGeometry).toEqual(loadingGeometry);
      }

      const content = dialog.getByRole('region', { name: '流程待办' }).element();
      expect(content.scrollHeight).toBeGreaterThan(content.clientHeight);
      content.scrollTop = content.scrollHeight;
      expect(content.scrollTop).toBeGreaterThan(0);
      expect(document.scrollingElement?.scrollTop).toBe(0);
      expect(cardGeometry()).toEqual(loadingGeometry);

      await rail.getByRole('button', { name: '站内信' }).click();
      await expect.element(dialog.getByText('暂无事项')).toBeVisible();
      await expect.poll(cardGeometry).toEqual(loadingGeometry);

      workflowCount = 123;
      await workflow.click();
      await expect.element(workflow.getByText('99+', { exact: true })).toBeVisible();
      await expect.element(workflow).toHaveAttribute('aria-description', '待办 123');
      expect(workflowIconOffset()).toEqual(twoDigitIconOffset);
      await expect.poll(cardGeometry).toEqual(loadingGeometry);
    } finally {
      wrapper.unmount();
    }
  },
);

it('switches icon sections from the keyboard and scrolls each side independently at 320px', async () => {
  const longTitle = '需要在窄屏上保持可操作的流程待办板块标题'.repeat(3);
  const longItem = 'InspectionReportForTheMaintenanceTeam'.repeat(4);
  const rows = Array.from({ length: 24 }, (_, index) => ({
    key: String(index),
    title: index === 0 ? longItem : `巡检任务 ${index + 1}`,
  }));
  const wrapper = mount(AppWorkbenchShell, {
    attachTo: document.body,
    props: {
      startup: { session: { currentUser: { userId: 'reader', system: true } }, menus: [] },
      location: '/',
      notificationSections: [
        {
          key: 'mail',
          title: '站内信',
          iconName: 'mail',
          countLabel: () => '未读',
          loadCount: async () => 1,
          loadItems: async () => [{ key: 'mail', title: '值班交接' }],
        },
        ...Array.from({ length: 14 }, (_, index) => ({
          key: `workflow-${index}`,
          title: index === 13 ? longTitle : `流程待办 ${index + 1}`,
          iconName: 'check' as const,
          route: index === 13 ? '/workflow/workbench' : undefined,
          countLabel: () => '待办',
          loadCount: async () => (index === 0 ? 123 : rows.length),
          loadItems: async () => rows,
        })),
      ],
    },
  });
  try {
    await page.viewport(320, 660);
    const bell = page.getByRole('button', { name: '消息通知，共 436 项' });
    await expect.element(bell).toBeVisible();
    await bell.hover();
    (bell.element() as HTMLButtonElement).focus();
    await userEvent.keyboard('{Enter}');
    const panel = page.getByRole('dialog', { name: '消息通知' });
    const mail = panel.getByRole('button', { name: '站内信' });
    const workflow = panel.getByRole('button', { name: '流程待办 1', exact: true });
    await expect.element(panel).toHaveFocus();
    await expect.element(panel.getByRole('heading', { name: '站内信' })).toBeVisible();
    await expect.element(mail).toHaveAttribute('aria-pressed', 'true');
    await userEvent.keyboard('{Tab}{Tab}');
    await expect.element(workflow).toHaveFocus();
    const focusStyle = getComputedStyle(workflow.element());
    expect(focusStyle.outlineStyle).toBe('solid');
    expect(focusStyle.outlineOffset).toBe('-3px');
    await expect.element(page.getByRole('tooltip').filter({ hasText: /^流程待办 1$/ })).toBeVisible();
    await userEvent.keyboard('{Enter}');
    await expect.element(workflow).toHaveAttribute('aria-pressed', 'true');
    await expect.element(mail).toHaveAttribute('aria-pressed', 'false');
    await expect.element(panel.getByText('值班交接')).not.toBeInTheDocument();

    const heading = panel.getByRole('heading', { name: '流程待办 1' });
    const content = panel.getByRole('region', { name: '流程待办 1' });
    const rail = panel.getByRole('group', { name: '消息通知' });
    await expect.element(content.getByText('巡检任务 24')).toBeInTheDocument();
    await expect.poll(() => panel.element().getBoundingClientRect().right).toBeLessThanOrEqual(320);
    expect(panel.element().getBoundingClientRect().left).toBeGreaterThanOrEqual(0);
    expect(getComputedStyle(rail.element()).backgroundColor).not.toBe('rgba(0, 0, 0, 0)');
    const workflowIcon = workflow.element().querySelector('svg')!.getBoundingClientRect();
    const workflowCount = workflow.getByText('99+', { exact: true }).element().getBoundingClientRect();
    const workflowButton = workflow.element().getBoundingClientRect();
    expect(workflowIcon.left + workflowIcon.width / 2).toBeCloseTo(
      workflowButton.left + workflowButton.width / 2,
      1,
    );
    expect(workflowCount.bottom).toBeLessThanOrEqual(workflowIcon.top + 1);
    expect(workflowCount.right).toBeLessThan(workflowButton.right);
    expect(content.element().scrollWidth).toBe(content.element().clientWidth);
    const wrappedItem = content.getByText(longItem, { exact: true }).element();
    expect(wrappedItem.getBoundingClientRect().height).toBeGreaterThan(
      parseFloat(getComputedStyle(wrappedItem).lineHeight),
    );
    const card = content.element().parentElement!;
    const cardEdge = card.getBoundingClientRect().left;
    for (const section of [mail, workflow]) {
      const { right, top, height } = section.element().getBoundingClientRect();
      expect(right).toBeCloseTo(cardEdge, 1);
      expect(section.element().contains(document.elementFromPoint(right - 1, top + height / 2))).toBe(true);
      expect(card.contains(document.elementFromPoint(cardEdge + 1, top + height / 2))).toBe(true);
    }
    expect(
      Number(getComputedStyle(heading.element().parentElement!).borderBottomWidth.replace('px', '')),
    ).toBe(1);
    const headerHeight = heading.element().parentElement!.getBoundingClientRect().height;
    const titleTop = heading.element().getBoundingClientRect().top;
    content.element().scrollTop = content.element().scrollHeight;
    rail.element().scrollTop = rail.element().scrollHeight;
    expect(content.element().scrollTop).toBeGreaterThan(0);
    expect(rail.element().scrollTop).toBeGreaterThan(0);
    expect(heading.element().getBoundingClientRect().top).toBe(titleTop);
    const last = rail.getByRole('button', { name: longTitle, exact: true });
    await last.click();
    await expect.element(last).toHaveAttribute('aria-pressed', 'true');
    const longHeading = panel.getByRole('heading', { name: longTitle, exact: true });
    await expect.element(longHeading).toBeVisible();
    expect(longHeading.element().scrollWidth).toBeGreaterThan(longHeading.element().clientWidth);
    await expect.element(panel.getByRole('button', { name: '查看全部' })).toBeVisible();
    expect(longHeading.element().parentElement!.getBoundingClientRect().height).toBe(headerHeight);
    await expect.poll(() => panel.getByRole('region', { name: longTitle }).element().scrollTop).toBe(0);

    await panel.getByRole('button', { name: '收起' }).click();
    await expect.element(panel).not.toBeInTheDocument();
    await expect.element(bell).toHaveFocus();
  } finally {
    wrapper.unmount();
  }
});

it('lets standard modals opened from notification and global actions own clicks and focus', async () => {
  const modalOpen = ref(false);
  const globalModalOpen = ref(false);
  let confirmed = 0;
  const Section: FunctionalComponent<NotificationSectionPanelProps> = () =>
    h('div', { style: { minHeight: '270px' } }, [
      h('button', { type: 'button', onClick: () => (modalOpen.value = true) }, '打开板块操作'),
      h(
        UiModal,
        {
          title: '板块操作',
          open: modalOpen.value,
          width: 420,
          confirmText: '执行板块操作',
          onConfirm: () => {
            confirmed++;
            modalOpen.value = false;
          },
          onCancel: () => (modalOpen.value = false),
        },
        { default: () => h('input', { 'aria-label': '办理说明' }) },
      ),
    ]);
  Section.props = ['context', 'refreshRevision', 'invalidate'];
  const wrapper = mount(Workbench, {
    attachTo: document.body,
    global: { stubs: { transition: false, transitionGroup: false } },
    slots: {
      'topbar-actions': () => [
        h('button', { type: 'button', onClick: () => (globalModalOpen.value = true) }, '打开全局操作'),
        h(
          UiModal,
          {
            title: '全局操作',
            open: globalModalOpen.value,
            onCancel: () => (globalModalOpen.value = false),
          },
          { default: () => h('input', { 'aria-label': '全局处理说明' }) },
        ),
      ],
    },
    props: {
      startup: {
        session: { currentUser: { userId: 'admin', system: true } },
        menus: [],
      },
      notificationSections: [
        {
          key: 'fixture',
          title: '告警',
          iconName: 'notification',
          countLabel: () => '待关注告警',
          loadCount: async () => 0,
          component: Section,
        },
      ],
    },
  });
  try {
    await page.viewport(520, 480);
    const bell = page.getByRole('button', { name: '消息通知', exact: true });
    const panel = page.getByRole('dialog', { name: '消息通知', exact: true });
    const openOperation = panel.getByRole('button', { name: '打开板块操作' });
    const modal = page.getByRole('dialog', { name: '板块操作', exact: true });
    await bell.click();
    await openOperation.click();
    const confirm = modal.getByRole('button', { name: '执行板块操作' });
    await expect.element(confirm).toBeVisible();
    await expect
      .poll(
        () => {
          const button = confirm.element();
          const { x, y, width, height } = button.getBoundingClientRect();
          return button.contains(document.elementFromPoint(x + width / 2, y + height / 2));
        },
        { timeout: 1500 },
      )
      .toBe(true);
    await confirm.click();
    expect(confirmed).toBe(1);
    await expect.element(modal).not.toBeInTheDocument();
    await expect.element(panel).toBeVisible();

    await openOperation.click();
    const input = modal.getByRole('textbox', { name: '办理说明' });
    await input.fill('本次操作');
    await userEvent.keyboard('{Escape}');
    await expect.element(modal).not.toBeInTheDocument();
    await expect.element(openOperation).toHaveFocus();
    expect(confirmed).toBe(1);

    await userEvent.keyboard('{Escape}');
    await expect.element(panel).not.toBeInTheDocument();
    await expect.element(bell).toHaveFocus();

    await bell.click();
    await expect.element(panel).toBeVisible();
    const globalAction = page.getByRole('button', { name: '打开全局操作' });
    await globalAction.click();
    const globalModal = page.getByRole('dialog', { name: '全局操作' });
    const globalInput = globalModal.getByRole('textbox', { name: '全局处理说明' });
    await globalInput.click();
    await expect.element(globalInput).toHaveFocus();
    await userEvent.keyboard('{Escape}');
    await expect.element(globalModal).not.toBeInTheDocument();
    await expect.element(globalAction).toHaveFocus();
  } finally {
    wrapper.unmount();
  }
});

it('opens a reminder source and a whole summary row from the narrow bell without acknowledging it', async () => {
  const paths: string[] = [];
  const reminders = createRetainedReminderSection({
    async request<T>({ path }: HttpRequestOptions) {
      paths.push(path);
      if (path.endsWith('/count')) return { count: 1 } as T;
      if (path.endsWith('/inbox'))
        return {
          items: [
            {
              id: 'reminder',
              title: '设备提醒',
              content: '需要核实',
              revision: 1,
              active: true,
              updatedAt: '2026-11-30T01:00:00Z',
              acknowledgementPending: true,
              target: { moduleAlias: 'monitoring.sensor', recordId: 'sensor-42' },
            },
          ],
          hasMore: false,
        } as T;
      throw new Error(path);
    },
  });
  const startup = ref<WorkbenchStartupState>({
    session: { currentUser: { userId: 'reader', tenantId: 'site', system: false } },
    menus: [],
  });
  const location = ref('/');
  const wrapper = mount(
    defineComponent({
      setup: () => () =>
        h(AppWorkbenchShell, {
          startup: startup.value,
          location: location.value,
          'onUpdate:startup': (next) => {
            startup.value = next;
          },
          onNavigate: (next) => {
            location.value = next.url;
          },
          notificationSections: [
            reminders,
            {
              key: 'summary',
              title: '摘要',
              iconName: 'notification',
              countLabel: () => '条目',
              loadCount: async () => 1,
              loadItems: async () => [
                { key: 'mail', title: '巡查交接', description: '值班组', route: '/site/handover' },
              ],
            },
          ],
          resolveOptions: { businessRoutePrefixes: ['/site/'] },
        }),
    }),
    { attachTo: document.body },
  );
  try {
    await page.viewport(375, 667);
    const bell = page.getByRole('button', { name: '消息通知，共 2 项' });
    const panel = page.getByRole('dialog', { name: '消息通知' });
    let sourceInstanceKey: string | undefined;
    for (let visit = 0; visit < 2; visit++) {
      await bell.click();
      await expect.element(panel.getByText('待知悉')).toBeVisible();
      await expect.element(panel.getByText('未读', { exact: true })).toBeVisible();
      await panel.getByRole('button', { name: '打开来源记录' }).click();
      await expect.element(panel).not.toBeInTheDocument();
      await expect.element(bell).toHaveFocus();
      const sourceTabs = startup.value.tabs?.filter(
        (tab) => tab.pageDescriptor?.params?.recordId === 'sensor-42',
      );
      expect(sourceTabs).toHaveLength(1);
      const source = sourceTabs![0]!;
      expect(source.instanceKey).toBeTruthy();
      sourceInstanceKey ??= source.instanceKey;
      expect(source.instanceKey).toBe(sourceInstanceKey);
      expect(startup.value.activeTabKey).toBe(source.key);
    }
    expect(paths.every((path) => path.endsWith('/count') || path.endsWith('/inbox'))).toBe(true);
    await bell.click();
    await panel.getByRole('button', { name: /摘要/ }).click();
    const row = panel.getByRole('button', { name: '巡查交接' });
    await expect.element(row).toBeVisible();
    expect(row.element().contains(panel.getByText('值班组').element())).toBe(true);
    await userEvent.keyboard('{Tab}{Tab}{Tab}');
    await expect.element(row).toHaveFocus();
    await panel.getByText('值班组').click();
    await expect.element(panel).not.toBeInTheDocument();
    await expect.element(bell).toHaveFocus();
    expect(location.value).toBe('/site/handover');
    location.value = '/site/inspection';
    await expect
      .poll(() => startup.value.tabs?.find((tab) => tab.key === startup.value.activeTabKey)?.fullPath)
      .toBe('/site/inspection');
  } finally {
    wrapper.unmount();
  }
});

it.each([
  [1280, 880],
  [320, 660],
])('shares receipt time between floating card and instant list at %ipx', async (width, height) => {
  await page.viewport(width, height);
  const stored: WebBusinessNotification = {
    id: 'platform.internal_mail:mail-1',
    code: 'mail',
    sectionKey: 'platform.internal_mail',
    title: '收到新站内信',
    content: '请在站内信中查看详情',
    dismissible: true,
    actions: [],
  };
  const temporary: WebBusinessNotification = {
    id: 'temporary',
    code: 'monitor',
    title: '门禁监测提醒',
    content: '请查看设备状态',
    dismissible: true,
    actions: [
      {
        key: 'open',
        kind: 'navigate',
        label: '打开设备',
        moduleAlias: 'business.device',
        dismissOnSuccess: true,
      },
    ],
  };
  const recovered = {
    ...temporary,
    id: 'recovered',
    title: '重连校准的业务提醒',
    content: '请在巡检系统中确认',
    occurredAt: '2026-11-30T04:15:00Z',
    dismissible: false,
    actions: [],
  };
  const all = ref([stored, recovered, temporary]);
  const liveIds = ref([stored.id, temporary.id]);
  const executeAction = vi.fn(async () => true);
  const dismiss = vi.fn((id: string) => {
    all.value = all.value.filter((notice) => notice.id !== id);
  });
  const startup: WorkbenchStartupState = {
    session: {
      currentUser: { userId: 'reader', tenantId: 'tenant', system: false, timeZone: 'Asia/Shanghai' },
    },
    menus: [],
    tabs: [{ key: 'dashboard', title: '工作台' }],
    activeTabKey: 'dashboard',
  };
  const sections = [
    {
      key: 'platform.internal_mail',
      title: '站内信',
      iconName: 'mail' as const,
      countLabel: () => '未读',
      loadCount: async () => 1,
      loadItems: async () => [{ key: 'mail-1', title: '保存在收件箱的站内信' }],
    },
  ];
  const wrapper = mount(UiThemeProvider, {
    attachTo: document.body,
    props: { theme: uiThemeSkins[0]!.theme, scope: 'global' },
    slots: {
      default: () =>
        h(AppWorkbenchShell, {
          location: '/',
          startup,
          notificationSections: sections,
          businessNotifications: {
            notifications: all.value,
            liveNotifications: all.value.filter((notice) => liveIds.value.includes(notice.id)),
            executeAction,
            dismiss,
          },
        }),
    },
  });
  try {
    const bell = page.getByRole('button', { name: '消息通知，共 3 项' });
    await expect.element(bell).toBeVisible();
    const arrival = page.getByRole('heading', { name: temporary.title });
    await expect.element(arrival).toBeVisible();
    const card = arrival.element().closest('article')!;
    const arrivalTime = card.querySelector('time')!;
    expect(arrivalTime.title).toContain('接收时间');
    expect(arrivalTime.title).toContain('Asia/Shanghai');
    expect(arrivalTime.textContent).not.toContain('接收时间');
    const firstReceipt = arrivalTime.dateTime;
    const receiptText = arrivalTime.textContent?.trim();
    expect(Date.parse(firstReceipt)).toBeGreaterThan(0);
    if (width === 320) {
      const heading = arrival.element().getBoundingClientRect();
      const time = arrivalTime.getBoundingClientRect();
      expect(time.top).toBeGreaterThanOrEqual(heading.bottom);
      expect(time.left).toBeCloseTo(heading.left, 1);
    }
    expect(document.querySelector('.business-notification-bell')).toBeNull();
    await expect.element(page.getByRole('heading', { name: recovered.title })).not.toBeInTheDocument();
    await expect
      .poll(() => card.getAnimations({ subtree: true }).every((item) => item.playState !== 'running'))
      .toBe(true);
    await page.screenshot({
      element: card,
      path: `../../test-results/notification-arrival-card-${width}.png`,
    });

    all.value = all.value.map((notice) => (notice.id === temporary.id ? { ...temporary } : notice));
    await flushPromises();
    expect(card.querySelector('time')?.dateTime).toBe(firstReceipt);

    const pointerNotice = { ...stored, id: 'pointer', title: '鼠标收起测试提醒' };
    all.value = [...all.value, pointerNotice];
    liveIds.value = [...liveIds.value, pointerNotice.id];
    const pointerCard = page.getByRole('heading', { name: pointerNotice.title });
    await pointerCard.hover();
    (bell.element() as HTMLButtonElement).focus();
    await page.getByRole('button', { name: '收起提醒' }).click();
    await expect.element(pointerCard).not.toBeInTheDocument();
    expect(arrival.element().closest('article')?.contains(document.activeElement)).toBe(false);

    await arrival.hover();
    const firstShelve = page.getByRole('button', { name: '收起提醒' });
    (firstShelve.element() as HTMLButtonElement).focus();
    await userEvent.keyboard('{Enter}');
    const nextCard = page.getByRole('heading', { name: stored.title });
    await expect.element(nextCard).toBeVisible();
    await expect
      .poll(() => nextCard.element().closest('article')?.contains(document.activeElement))
      .toBe(true);
    await userEvent.keyboard('{Escape}');
    await expect.element(nextCard).not.toBeInTheDocument();
    await expect.element(bell).toHaveFocus();
    expect(dismiss).not.toHaveBeenCalled();
    liveIds.value = [];

    await bell.click();
    await expect.element(page.getByText('保存在收件箱的站内信')).toBeVisible();
    await page.getByRole('button', { name: '即时提醒', exact: true }).click();
    const immediate = page.getByRole('region', { name: '即时提醒' });
    const door = immediate.getByText(temporary.title);
    const known = immediate.getByText(recovered.title);
    await expect.element(door).toBeVisible();
    await expect.element(known).toBeVisible();
    const listTime = door.element().closest('li')?.querySelector('time');
    expect(listTime?.dateTime).toBe(firstReceipt);
    expect(listTime?.textContent?.trim()).toBe(receiptText);
    expect(listTime?.title).toBe(arrivalTime.title);
    const knownTime = known.element().closest('li')?.querySelector('time');
    expect(knownTime?.textContent?.trim()).toBe('2026-11-30 12:15:00');
    expect(knownTime?.title).toContain('发生时间');
    expect(immediate.element().textContent).not.toContain('本次会话');
    await expect.element(page.getByText(stored.title)).not.toBeInTheDocument();
    await expect
      .element(page.getByRole('button', { name: '移除提醒：重连校准的业务提醒' }))
      .not.toBeInTheDocument();
    await expect.element(page.getByRole('button', { name: '移除提醒：门禁监测提醒' })).toBeVisible();
    await expect.poll(() => immediate.element().scrollWidth).toBe(immediate.element().clientWidth);
    await known.hover();
    await expect.element(page.getByRole('tooltip').filter({ hasText: /^即时提醒$/ })).not.toBeInTheDocument();
    await page.screenshot({ path: `../../test-results/topbar-immediate-notifications-${width}.png` });
    await page.getByRole('button', { name: '打开设备' }).click();
    expect(executeAction).toHaveBeenCalledOnce();
    expect(dismiss).toHaveBeenCalledExactlyOnceWith(temporary.id);
    await expect.element(page.getByRole('button', { name: '消息通知，共 2 项' })).toBeVisible();
  } finally {
    wrapper.unmount();
  }
});

it.each([false, true])(
  'restores keyboard focus when the last instant reminder disappears (other section: %s)',
  async (otherSection) => {
    await page.viewport(1280, 880);
    const notices = ref<WebBusinessNotification[]>([]);
    const dismiss = vi.fn((id: string) => {
      notices.value = notices.value.filter((notice) => notice.id !== id);
    });
    const startup: WorkbenchStartupState = {
      session: { currentUser: { userId: 'reader', tenantId: 'tenant', system: false } },
      menus: [],
      tabs: [{ key: 'dashboard', title: '工作台' }],
      activeTabKey: 'dashboard',
    };
    const sections = otherSection
      ? [
          {
            key: 'mail',
            title: '站内信',
            iconName: 'mail' as const,
            countLabel: () => '未读',
            loadCount: async () => 2,
            loadItems: async () => [{ key: 'saved', title: '原有站内信' }],
          },
        ]
      : [];
    const wrapper = mount(UiThemeProvider, {
      attachTo: document.body,
      props: { theme: uiThemeSkins[0]!.theme, scope: 'global' },
      slots: {
        default: () =>
          h(Workbench, {
            startup,
            notificationSections: sections,
            businessNotifications: {
              notifications: notices.value,
              liveNotifications: notices.value,
              executeAction: () => false,
              dismiss,
            },
          }),
      },
    });
    try {
      const existingBell = page.getByRole('button', { name: '消息通知，共 2 项' });
      const mail = page.getByRole('button', { name: '站内信', exact: true });
      const instant = page.getByRole('button', { name: '即时提醒', exact: true });
      if (otherSection) {
        await existingBell.click();
        await expect.element(mail).toHaveAttribute('aria-pressed', 'true');
        await expect.element(instant).not.toBeInTheDocument();
      } else {
        expect(wrapper.find('.notification-trigger-button').exists()).toBe(false);
      }

      notices.value = [
        {
          id: 'door',
          code: 'monitor',
          title: '门禁监测提醒',
          content: '请查看设备状态',
          dismissible: true,
          actions: [],
        },
      ];
      const bell = page.getByRole('button', {
        name: otherSection ? '消息通知，共 3 项' : '消息通知，共 1 项',
      });
      await expect.element(bell).toBeVisible();
      if (otherSection) await expect.element(mail).toHaveAttribute('aria-pressed', 'true');
      const card = page.getByRole('heading', { name: '门禁监测提醒' });
      await card.hover();
      await page.getByRole('button', { name: '收起提醒' }).click();
      await expect.element(card).not.toBeInTheDocument();
      expect(dismiss).not.toHaveBeenCalled();

      await expect.element(bell).toHaveAttribute('aria-expanded', 'false');
      await bell.click();
      if (otherSection) await instant.click();
      await expect.element(instant).toHaveAttribute('aria-pressed', 'true');
      const remove = page.getByRole('button', { name: '移除提醒：门禁监测提醒' });
      await expect.element(remove).toBeVisible();
      (remove.element() as HTMLButtonElement).focus();

      if (otherSection) {
        await page.screenshot({ path: '../../test-results/topbar-immediate-notifications-revised.png' });
        notices.value = [{ ...notices.value[0]!, expiresAt: new Date(Date.now() + 600).toISOString() }];
        await expect.element(instant).not.toBeInTheDocument();
        await expect.element(existingBell).toBeVisible();
        await expect.element(mail).toHaveAttribute('aria-pressed', 'true');
        await expect.element(mail).toHaveFocus();
        await expect.element(page.getByText('原有站内信')).toBeVisible();
        expect(dismiss).not.toHaveBeenCalled();
      } else {
        await userEvent.keyboard('{Enter}');
        await expect.element(bell).not.toBeInTheDocument();
        await expect.element(page.getByRole('dialog', { name: '消息通知' })).not.toBeInTheDocument();
        await expect.element(page.getByRole('button', { name: '账号菜单：reader' })).toHaveFocus();
        expect(dismiss).toHaveBeenCalledExactlyOnceWith('door');
      }
    } finally {
      wrapper.unmount();
    }
  },
);
