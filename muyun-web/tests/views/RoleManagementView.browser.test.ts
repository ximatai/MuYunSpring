import { flushPromises, mount } from '@vue/test-utils';
import { defineComponent, h } from 'vue';
import { expect, it } from 'vitest';
import { page, userEvent } from 'vitest/browser';
import { provideLanguageContext, createLanguageContext, provideModuleContextConfig } from '@muyun/web-core';
import PermissionQueryView from '@/views/PermissionQueryView.vue';
import RoleManagementView from '@/views/RoleManagementView.vue';
import { roleHttp } from './roleFixtures';
import '@/styles.css';
import '@muyun/vue-ui-antdv/styles.css';

async function mountPage(query = false) {
  const { http } = roleHttp();
  const language = createLanguageContext({ languageTag: 'zh-CN' });
  await page.viewport(1360, 820);
  const host = document.createElement('div');
  host.style.cssText =
    'display:grid;grid-template-rows:minmax(0,1fr);grid-template-columns:minmax(0,1fr);width:100vw;height:100vh;padding:16px;box-sizing:border-box;background:var(--muyun-surface-muted);';
  document.body.append(host);
  const app = mount(
    defineComponent({
      setup() {
        provideModuleContextConfig({ http });
        provideLanguageContext(language);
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
    const view = app.get('[data-module="sales.m3"] [data-action="view"] input').element as HTMLInputElement;
    await userEvent.click(view);
    expect(view.checked).toBe(true);
    await userEvent.click(app.get('[data-module="sales.m3"] .scope-link').element);
    await expect.element(page.getByText('调整数据范围')).toBeVisible();
    await page.getByRole('button', { name: /取\s*消/ }).click();
    await page.getByRole('button', { name: '数据范围', exact: true }).click();
    await expect.element(page.getByText('角色默认范围')).toBeVisible();
    await page.viewport(390, 790);
    await flushPromises();
    expect(visible('.role-page aside')).toBe(true);
    await userEvent.click(app.get('[data-role-id="sales"]').element);
    expect(visible('.role-page article')).toBe(true);
    await page.getByRole('button', { name: '功能权限', exact: true }).click();
    await flushPromises();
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
    await page.getByRole('button', { name: '角色成员', exact: true }).click();
    await expect.element(page.getByText('目录同步', { exact: true })).toBeVisible();
    checkWidth('.members');
    await page.getByRole('button', { name: '添加成员' }).click();
    await expect.element(page.getByText('销售部 / 渠道经理')).toBeVisible();
    await page.getByText('销售部 / 渠道经理').click();
    await expect.element(page.getByRole('button', { name: '加入草稿（1）' })).toBeEnabled();
    await page.getByRole('button', { name: '加入草稿（1）' }).click();
    await expect.element(page.getByText('待添加')).toBeVisible();
    await page.viewport(390, 790);
    await userEvent.click(app.get('[data-role-id="sales"]').element);
    checkWidth('.members');
    checkWidth('.members .list');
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
    await page.getByPlaceholder('输入要检查的记录 ID').fill('HT-2026-1020');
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
