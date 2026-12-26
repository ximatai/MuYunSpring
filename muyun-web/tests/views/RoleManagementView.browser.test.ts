import { flushPromises, mount } from '@vue/test-utils';
import { defineComponent, h, ref } from 'vue';
import { expect, it, vi } from 'vitest';
import { page, userEvent } from 'vitest/browser';
import {
  providePageLayout,
  providePlatformTimeZoneContext,
  provideLanguageContext,
  createLanguageContext,
  provideModuleContextConfig,
} from '@muyun/web-core';
import PermissionQueryView from '@/views/PermissionQueryView.vue';
import RoleManagementView from '@/views/RoleManagementView.vue';
import { UiThemeProvider, uiThemeSkins } from '@muyun/vue-ui-antdv';
import PermissionDiagnosis from '@/views/PermissionDiagnosis.vue';
import { explanation, overview, roleHttp, roles } from './roleFixtures';
import '@/styles.css';
import '@muyun/vue-ui-antdv/styles.css';

async function mountPage(query = false, respond?: Parameters<typeof roleHttp>[0]) {
  const { http } = roleHttp(respond);
  const language = createLanguageContext({ languageTag: 'zh-CN' });
  await page.viewport(1360, 820);
  const host = document.createElement('div');
  host.style.cssText =
    'display:grid;grid-template-rows:minmax(0,1fr);grid-template-columns:minmax(0,1fr);width:100vw;height:100vh;padding:16px;box-sizing:border-box;background:var(--muyun-page-bg);';
  document.body.append(host);
  const app = mount(
    defineComponent({
      setup() {
        provideModuleContextConfig({ http });
        provideLanguageContext(language);
        providePageLayout('workspace');
        providePlatformTimeZoneContext(ref('Asia/Shanghai'));
        return () => (query ? h(PermissionQueryView, { userId: 'user1' }) : h(RoleManagementView));
      },
    }),
    { attachTo: host },
  );
  const checkWidth = (selector: string) => {
    const element = app.get(selector).element as HTMLElement;
    expect(element.scrollWidth, selector).toBeLessThanOrEqual(element.clientWidth + 1);
  };
  const visible = (selector: string) => (app.get(selector).element as HTMLElement).offsetHeight > 0;
  await flushPromises();
  return { app, host, language, checkWidth, visible };
}
it('keeps the matrix, summary, scope editor and mobile role list reachable at real screen sizes', async () => {
  const { app, host, language, checkWidth, visible } = await mountPage();
  try {
    await expect.element(page.getByRole('button', { name: '核对并保存' })).toBeVisible();
    checkWidth('.role-layout');
    checkWidth('.scroll');
    expect(visible('.role-page aside')).toBe(true);
    expect(visible('.role-page article')).toBe(true);
    const access = page.getByRole('checkbox', { name: '回款记录 · 查看', exact: true });
    await expect.element(access).toBeVisible();
    const list = app.get('aside .list').element;
    expect(list.clientHeight).toBeGreaterThan(450);
    expect(app.get('aside .scope').element.clientHeight).toBeLessThan(50);
    expect(app.get('aside input').element.clientHeight).toBeLessThan(50);
    const heading = app.get('article h2').element.getBoundingClientRect();
    const selectedTab = app.get('[role="tab"][aria-selected="true"]').element;
    expect(Math.abs(heading.left - selectedTab.getBoundingClientRect().left)).toBeLessThan(2);
    host.style.setProperty('--muyun-primary', 'rgb(60, 110, 155)');
    expect(getComputedStyle(selectedTab).color).toBe('rgb(60, 110, 155)');
    host.style.removeProperty('--muyun-primary');
    expect(getComputedStyle(app.get('thead th').element).backgroundColor).not.toBe('rgba(0, 0, 0, 0)');
    const view = app.get('[data-module="sales.m3"] [data-action="view"] input').element as HTMLInputElement;
    await userEvent.click(view);
    expect(view.checked).toBe(true);
    await userEvent.click(app.get('[data-module="sales.m3"] .scope-link').element);
    await expect.element(page.getByText('调整数据范围')).toBeVisible();
    await page.getByRole('button', { name: /取\s*消/ }).click();
    await page.getByRole('tab', { name: '数据范围', exact: true }).click();
    await expect.element(page.getByText('角色默认范围')).toBeVisible();
    await userEvent.keyboard('{ArrowLeft}');
    await expect.element(page.getByRole('tab', { name: '功能权限' })).toHaveFocus();
    await userEvent.keyboard('{Tab}');
    expect(document.activeElement?.closest('[role="tablist"]')).toBeNull();
    expect(app.get('[role="tab"][aria-selected="true"]').text()).toBe('数据范围');
    await page.viewport(390, 790);
    await flushPromises();
    await expect.poll(() => visible('.role-page aside')).toBe(true);
    await userEvent.click(app.get('[data-role-id="sales"]').element);
    expect(visible('.role-page article')).toBe(true);
    await page.getByRole('tab', { name: '功能权限', exact: true }).click();
    await flushPromises();
    await expect
      .poll(() => app.get('[data-module="sales.m3"] [data-action="view"] label').text())
      .toBe('查看');
    await expect.element(access).toBeChecked();
    const more = app.get('[data-module="sales.m3"] .more button');
    expect(more.text()).toMatch(/更多\s*0\s*\/\s*3/);
    const moduleCheck = app.get('[data-module="sales.m3"] .module-check');
    expect(moduleCheck.element.getBoundingClientRect().right).toBeLessThanOrEqual(
      more.element.getBoundingClientRect().left,
    );
    checkWidth('.role-page article');
    checkWidth('.scroll');
    await expect.element(page.getByRole('button', { name: '核对并保存' })).toBeEnabled();
    const save = app.get('footer button:last-child').element.getBoundingClientRect();
    expect(save.bottom).toBeLessThanOrEqual(window.innerHeight);
    await page.getByRole('button', { name: '核对并保存' }).click();
    await expect.element(page.getByText('核对「销售负责人」的权限变更')).toBeVisible();
    await page.getByRole('button', { name: /取\s*消/ }).click();
    language.setLanguage('en');
    await flushPromises();
    checkWidth('.role-page article');
    checkWidth('.scroll');
    await page.viewport(1180, 760);
    await expect.element(page.getByRole('button', { name: 'Review and save' })).toBeVisible();
  } finally {
    app.unmount();
    host.remove();
  }
});

it('shows the current assignments, separates positions and keeps the pending save visible on mobile', async () => {
  const { app, host, checkWidth } = await mountPage();
  try {
    await page.getByRole('tab', { name: '角色成员', exact: true }).click();
    await expect.element(page.getByText('目录同步', { exact: true })).toBeVisible();
    checkWidth('.members');
    await page.getByRole('button', { name: '添加成员' }).click();
    await expect.element(page.getByText('销售部 / 渠道经理')).toBeVisible();
    await page.getByText('销售部 / 渠道经理').click();
    await expect.element(page.getByRole('button', { name: '加入草稿（1）' })).toBeEnabled();
    await page.getByRole('button', { name: '加入草稿（1）' }).click();
    await expect.element(page.getByText('待添加')).toBeVisible();
    await page.viewport(390, 790);
    await expect.element(page.getByRole('button', { name: '新建角色组' })).toBeVisible();
    await userEvent.click(app.get('[data-role-id="sales"]').element);
    checkWidth('.members');
    checkWidth('.members .list');
    const terms = page.getByRole('button', { name: /长期有效 · 设置期限和事由.*渠道经理/ });
    await expect.element(terms).toBeVisible();
    await terms.click();
    await expect.element(page.getByText('指定截止时间', { exact: true })).toBeVisible();
    await page.getByRole('button', { name: /取\s*消/ }).click();
    const save = app.get('.members footer button:last-child').element as HTMLButtonElement;
    expect(save.getBoundingClientRect().bottom).toBeLessThanOrEqual(window.innerHeight);
    expect(save.disabled).toBe(false);
  } finally {
    app.unmount();
    host.remove();
  }
});
it('shows permission sources and a record check at desktop and phone widths', async () => {
  const { app, host, checkWidth, language } = await mountPage(true);
  try {
    await expect.element(page.getByText('角色与身份')).toBeVisible();
    checkWidth('.scroll');
    const view = app.findAll('.entry').find((row) => row.text().includes('查看'))!;
    await userEvent.click(view.get('button').element);
    await expect.element(page.getByText('功能权限通过')).toBeVisible();
    const link = page.getByPlaceholder('粘贴记录详情链接');
    await link.fill('同部门合同');
    for (const width of [1280, 760, 390, 320]) {
      await page.viewport(width, 790);
      await flushPromises();
      const field = app.get('.record-field').element.getBoundingClientRect();
      const hint = app.get('.fields [role=alert]').element.getBoundingClientRect();
      const button = app.get('.fields > button').element.getBoundingClientRect();
      expect(Math.abs(hint.left - field.left)).toBeLessThan(2);
      expect(hint.top).toBeGreaterThanOrEqual(field.bottom);
      expect(hint.top - field.bottom).toBeLessThanOrEqual(13);
      if (width <= 390) expect(button.top).toBeGreaterThanOrEqual(hint.bottom);
      else if (width === 1280) expect(Math.abs(button.bottom - field.bottom)).toBeLessThan(2);
      checkWidth('.fields');
    }
    await page.viewport(1280, 790);
    await link.fill('/sales/m0?mode=detail&recordId=HT-2026-1020');
    await userEvent.click(app.get('.fields button').element);
    await expect.element(page.getByText('命中记录', { exact: true })).toBeVisible();
    await page.viewport(390, 790);
    await flushPromises();
    checkWidth('.scroll');
    checkWidth('.fields');
    language.setLanguage('en');
    await flushPromises();
    checkWidth('.scroll');
    checkWidth('.fields');
    expect(app.text()).not.toContain('功能权限通过');
  } finally {
    app.unmount();
    host.remove();
  }
});

it('keeps a filtered-out role out of reach until the administrator returns to its draft', async () => {
  const { app, host, visible, checkWidth } = await mountPage();
  try {
    const input = page.getByPlaceholder('搜索角色名称或说明');
    await userEvent.click(app.get('[data-module="sales.m3"] [data-action="view"] input').element);
    await input.fill('财务');
    await expect.element(page.getByText(/当前角色「销售负责人」不在搜索结果中/)).toBeVisible();
    expect(visible('article')).toBe(false);
    checkWidth('.role-layout');
    await page.getByRole('button', { name: '清除搜索并继续配置' }).click();
    expect(visible('article')).toBe(true);
    await expect.element(page.getByRole('button', { name: '核对并保存' })).toBeEnabled();
    await page.viewport(390, 790);
    await flushPromises();
    checkWidth('article');
    expect(visible('article')).toBe(true);
  } finally {
    app.unmount();
    host.remove();
  }
});

it('keeps the role assignment choice labeled, keyboard accessible and usable on a phone', async () => {
  const { app, host } = await mountPage();
  try {
    await page.viewport(390, 790);
    await page.getByRole('button', { name: /新建角色$/ }).click();
    const group = page.getByRole('radiogroup', { name: '分配方式' });
    await expect.element(group).toBeVisible();
    const employment = page.getByRole('radio', { name: /按任职分配/ });
    const account = page.getByRole('radio', { name: /按账号分配/ });
    await expect.element(employment).toBeChecked();
    await expect.element(page.getByText('创建后不能更改分配方式和管理范围。')).toBeVisible();
    (employment.element() as HTMLInputElement).focus();
    await userEvent.keyboard('{ArrowRight}');
    await expect.element(account).toBeChecked();
    const el = group.element();
    expect(el.scrollWidth).toBeLessThanOrEqual(el.clientWidth + 1);
    await page.getByRole('button', { name: /取\s*消/ }).click();
  } finally {
    app.unmount();
    host.remove();
  }
});

it('keeps the same editor, pending changes and filter on a round trip through the compact navigator', async () => {
  const { app, host, visible, checkWidth } = await mountPage();
  try {
    await page.viewport(390, 790);
    const search = page.getByPlaceholder('搜索角色名称或说明');
    await search.fill('销售');
    await userEvent.click(app.get('[data-role-id="sales"]').element);
    await page.getByRole('checkbox', { name: '回款记录 · 查看', exact: true }).click();
    const editor = app.get('article').element;
    const scroll = app.get('.scroll').element;
    const previous = scroll.scrollTop;
    await page.getByRole('button', { name: '角色列表', exact: true }).click();
    await expect.element(search).toHaveValue('销售');
    expect(visible('article')).toBe(false);
    await userEvent.click(app.get('[data-role-id="sales"]').element);
    expect(app.get('article').element).toBe(editor);
    expect(scroll.scrollTop).toBe(previous);
    await expect.element(page.getByRole('button', { name: '核对并保存' })).toBeEnabled();
    await page.viewport(1140, 740);
    await expect.element(search).toBeVisible();
    expect(visible('article')).toBe(true);
    checkWidth('.role-layout');
  } finally {
    app.unmount();
    host.remove();
  }
});

it('keeps a retry reachable when an already saved role fails to reload on a phone', async () => {
  let writes = 0;
  let fail = false;
  const { app, host } = await mountPage(false, ({ path }) => {
    if (path.endsWith('/replace')) {
      writes++;
      fail = true;
    }
    if (path === '/iam.role/query' && fail) return Promise.reject(new Error('offline'));
  });
  try {
    await page.viewport(390, 790);
    await expect.element(page.getByRole('button', { name: '新建角色组' })).toBeVisible();
    await userEvent.click(app.get('[data-role-id="sales"]').element);
    await page.getByRole('checkbox', { name: '回款记录 · 查看', exact: true }).click();
    await page.getByRole('button', { name: '核对并保存' }).click();
    await page.getByRole('button', { name: /^保\s*存$|^确认变更并保存$/ }).click();
    const retry = page.getByRole('button', { name: '重新加载', exact: true });
    await expect.element(retry).toBeEnabled();
    fail = false;
    await retry.click();
    await expect.element(page.getByRole('tab', { name: '功能权限' })).toBeVisible();
    expect(writes).toBe(1);
  } finally {
    app.unmount();
    host.remove();
  }
});

it.each(uiThemeSkins)(
  'uses the readable verdict color and keeps evidence in body text in $id',
  ({ theme }) => {
    const result = explanation({
      userId: 'user1',
      moduleAlias: 'sales.m0',
      actionCode: 'view',
      recordId: 'outside',
    });
    result.recordResult = 'OUTSIDE_SCOPE_OR_MISSING';
    result.scopes.forEach((source) => {
      source.matched = false;
    });
    const wrapper = mount(UiThemeProvider, {
      attachTo: document.body,
      props: { theme },
      slots: { default: () => h(PermissionDiagnosis, { result, overview: overview() }) },
    });
    try {
      const panel = wrapper.get('.diagnosis.denied');
      const color = (value: string) => {
        const sample = document.createElement('span');
        sample.style.color = value;
        return sample.style.color;
      };
      expect(getComputedStyle(panel.element).backgroundColor).toBe(color(theme.danger.soft));
      expect(getComputedStyle(panel.get('strong').element).color).toBe(color(theme.danger.softText));
      expect(getComputedStyle(panel.get('div').element).color).toBe(color(theme.support.text));
    } finally {
      wrapper.unmount();
    }
  },
);

it.each([false, true])(
  'reveals a newly created role on a later page in a folded group (compact %s)',
  async (compact) => {
    let inserted = false;
    const { app, host } = await mountPage(false, (req) => {
      if (req.path === '/iam.role/insert') {
        inserted = true;
        return { data: roles[1], changeSetId: 'create-role' };
      }
      if (req.path !== '/iam.role/query') return;
      const { pageNum, pageSize } = (req.body as { page: { pageNum: number; pageSize: number } }).page;
      const records =
        pageNum === 1
          ? Array.from({ length: 100 }, (_, i) =>
              i === 0 ? roles[0]! : { ...roles[0]!, id: 'area-' + i, title: '区域经理 ' + i },
            )
          : [roles[1]!];
      return {
        records,
        pageNum,
        pageSize,
        pages: inserted ? 2 : 1,
        total: inserted ? 101 : 100,
        totalKnown: true,
      };
    });
    try {
      if (compact) await page.viewport(390, 790);
      await userEvent.click(app.get('.list-group').element);
      await page.getByRole('button', { name: /新建角色$/ }).click();
      await page.getByRole('dialog').getByRole('textbox').first().fill('销售顾问');
      await page.getByRole('button', { name: '创建并配置', exact: true }).click();
      const revealed = () => {
        const list = app.get('aside .list').element;
        const row = app.get('[data-role-id="consultant"][aria-current="true"]').element;
        const view = list.getBoundingClientRect();
        const bounds = row.getBoundingClientRect();
        expect(list.scrollTop).toBeGreaterThan(0);
        expect(bounds.height).toBeGreaterThan(0);
        expect(bounds.top).toBeGreaterThanOrEqual(view.top - 1);
        expect(bounds.bottom).toBeLessThanOrEqual(view.bottom + 1);
        expect(document.scrollingElement?.scrollTop).toBe(0);
      };
      await expect.element(page.getByRole('tab', { name: '功能权限', exact: true })).toBeVisible();
      if (compact) await page.getByRole('button', { name: '角色列表', exact: true }).click();
      await vi.waitFor(revealed);
    } finally {
      app.unmount();
      host.remove();
    }
  },
);

it('edits a job deadline on a phone, keeps the zone visible and sends one explicit UTC instant', async () => {
  let body: unknown;
  const { app, host, checkWidth } = await mountPage(false, (req) => {
    if (req.path.endsWith('/employment-members') && req.method === 'POST') {
      body = req.body;
      return 1;
    }
  });
  try {
    await page.getByRole('tab', { name: '角色成员', exact: true }).click();
    const edit = page.getByRole('button', { name: /设置「张三.*授权期限/ });
    await expect.element(edit).toBeVisible();
    await page.viewport(390, 790);
    await userEvent.click(app.get('[data-role-id="sales"]').element);
    await edit.click();
    await page.getByText('指定截止时间', { exact: true }).click();
    await expect.element(page.getByText(/截止时间 .*Asia\/Shanghai/)).toBeVisible();
    const input = page.getByRole('textbox', { name: '截止时间', exact: true });
    await input.click();
    await expect.element(page.getByText('此刻', { exact: true })).not.toBeInTheDocument();
    await input.fill('2099-07-01 14:30:00');
    await userEvent.keyboard('{Enter}');
    const apply = page.getByRole('button', { name: '应用到草稿' });
    await expect.element(apply).toBeEnabled();
    await apply.click();
    await expect.element(page.getByText('待调整', { exact: true })).toBeVisible();
    checkWidth('.members');
    checkWidth('.members .list');
    await page.getByRole('button', { name: '保存成员变更', exact: true }).click();
    await expect.element(page.getByText(/长期有效 → 至 2099-07-01/)).toBeVisible();
    await page.getByRole('button', { name: /^保\s*存$/ }).click();
    await expect
      .poll(() => body)
      .toMatchObject({
        changes: [
          {
            roleId: 'sales',
            subjectId: 'pos1',
            expectedUserId: 'user1',
            updateGrantId: 'grant1',
            grantVersion: 0,
            expiresAt: '2099-07-01T06:30:00.000Z',
          },
        ],
      });
  } finally {
    app.unmount();
    host.remove();
  }
});
