import { mount } from '@vue/test-utils';
import { h } from 'vue';
import { expect, it } from 'vitest';
import { page } from 'vitest/browser';
import type { HttpClient, HttpRequestOptions } from '@muyun/web-core';
import type { ModulePageDrawer, ModulePageDrawerContext } from '@muyun/dynamic-page-runtime';
import { RecordDetailDrawer } from '@muyun/platform-components';
import { UiThemeProvider } from '@muyun/vue-ui-antdv';
import { tenantModulePageEnhancement } from '@/platform-admin-runtime/tenantModulePageEnhancement';
import '@/styles.css';
import '@muyun/vue-ui-antdv/styles.css';

it.each(['mapped', 'single'] as const)(
  'uses persisted authorization in the tenant action (%s)',
  async (mode) => {
    await page.viewport(1154, 774);
    const tenant = { id: 'tenant-provisioning', enabled: true };
    const root = { id: 'pilot', title: '试点部门' };
    const nodes = [{ ...root, parentId: 'enterprise' }];
    const active = [
      { id: 'active-first', title: '数据与本体部' },
      { id: 'active-second', title: '技术管理部' },
    ];
    const calls: HttpRequestOptions[] = [];
    let approved = false;
    let initialized = false;
    let mapped = false;
    const http: HttpClient = {
      async request(options) {
        calls.push(options);
        switch (options.path.split('/').at(-1)) {
          case 'providers':
            return [{ id: 'welink', title: 'WeLink' }] as never;
          case 'state':
            return {
              initialized,
              imported: initialized,
              departments: initialized ? [...active, root] : approved ? [root] : [],
              activeRootIds: initialized ? active.map(({ id }) => id) : [],
              completedJobId: initialized ? 'completed-job' : undefined,
              importedRequest: initialized
                ? {
                    departmentId: active[0]!.id,
                    positionId: 'position',
                    roleId: 'role',
                    receivingDepartments: {},
                  }
                : undefined,
            } as never;
          case 'organization-root':
            return [
              { id: 'enterprise', title: '试点企业' },
              active.find(({ id }) => id === (options.body as { rootId: string }).rootId) ?? root,
            ] as never;
          case 'grant':
            approved = true;
            return {} as never;
          case 'organization-tree':
            return {
              nodes,
              mappings: mapped ? { pilot: { kind: 'DEPARTMENT', targetTitle: '试点部门' } } : {},
            } as never;
          case 'targets':
            return { records: [], total: 0 } as never;
          case 'imported-options':
            return { targets: [], receivingDepartments: [] } as never;
          default:
            throw new Error(`Unexpected request ${options.path}`);
        }
      },
    };
    const action = tenantModulePageEnhancement.detail!.actions!.find(
      (entry) => entry.key === 'tenant-directory-provisioning',
    )!;
    const actionState = (system: boolean, canUpdate = true) =>
      ({
        module: { can: () => canUpdate },
        currentUser: { system },
      }) as unknown as Parameters<NonNullable<typeof action.state>>[1];
    expect(action.state?.(tenant, actionState(false))).toEqual({ visible: false });
    expect(action.state?.(tenant, actionState(true, false))).toEqual({ visible: false });
    expect(action.state?.(tenant, actionState(true))).toEqual({ visible: true });
    const drawers: ModulePageDrawer[] = [];
    await action.run({
      record: tenant,
      openPage() {},
      openDrawer: (drawer: ModulePageDrawer) => drawers.push(drawer),
    } as never);
    const context = {
      record: tenant,
      module: { http },
      setOperation() {},
      setBeforeClose() {},
      setTitleActions() {},
      setSubtitle() {},
      setCloseBlocked() {},
    } as unknown as ModulePageDrawerContext;
    const drawer = drawers[0]!;
    const wrapper = mount(
      {
        render: () =>
          h(UiThemeProvider, {}, () =>
            h(
              RecordDetailDrawer,
              { open: true, title: drawer.title, renderMode: 'inline', width: 'wide' },
              () => h(drawer.component, { context }),
            ),
          ),
      },
      { attachTo: document.body, global: { stubs: { transition: false } } },
    );
    const button = (name: string | RegExp) => page.getByRole('button', { name });
    try {
      await button('选择目录范围').click();
      await expect.element(page.getByText('开户后的组织归属', { exact: true })).toBeVisible();
      if (mode === 'single') await page.getByText('统一归入一个机构', { exact: true }).click();
      await page.getByRole('textbox', { name: '导入起点' }).fill('pilot');
      await button('核对部门').click();
      await button('使用此目录范围').click();
      expect(approved).toBe(false);
      await button('返回修改范围').click();
      await button('使用此目录范围').click();
      expect(approved).toBe(false);
      const stepList = wrapper.get('.provisioning-steps');
      expect(stepList.find('[aria-current="step"]').text()).toContain('确认目录授权');
      expect(stepList.find('button').exists()).toBe(false);
      const overview = button('返回实施总览');
      expect(overview.element().closest('.drawer-operation-bar')).not.toBeNull();
      await button('确认授权').click();
      await expect.poll(() => calls.filter(({ path }) => path.endsWith('/grant')).length).toBe(1);
      expect(calls.find(({ path }) => path.endsWith('/grant'))?.body).toEqual({
        providerId: 'welink',
        departmentIds: ['pilot'],
        append: true,
      });
      if (mode === 'single') {
        await expect.element(page.getByRole('combobox', { name: '已授权部门子树' })).toBeDisabled();
        await expect.element(button('授权部门子树')).not.toBeInTheDocument();
        expect(calls.some(({ path }) => path.endsWith('/organization-tree'))).toBe(false);
        return;
      }
      await expect.element(button('预览导入结果')).toBeVisible();
      initialized = true;
      await button('返回实施总览').click();
      const picker = page.getByRole('combobox', { name: '选择一个已授权范围' });
      await expect.element(picker).toBeVisible();
      await expect.element(page.getByText('技术管理部', { exact: true })).toBeVisible();
      await expect.element(page.getByRole('combobox', { name: '外部身份源' })).not.toBeInTheDocument();
      const resume = button('继续实施');
      const append = button('追加目录范围');
      await expect.element(resume).toBeDisabled();
      const pickerRect = () => picker.element().closest('.ant-select')!.getBoundingClientRect();
      const resumeRect = () => resume.element().getBoundingClientRect();
      const panel = wrapper.get('.directory-provisioning').element;
      expect(pickerRect().width).toBeGreaterThanOrEqual(240);
      expect(Math.abs(pickerRect().top - resumeRect().top)).toBeLessThan(3);
      expect(append.element().getBoundingClientRect().width).toBeLessThan(panel.clientWidth / 2);

      await page.viewport(390, 780);
      await expect.element(append).toBeVisible();
      expect(pickerRect().width).toBeGreaterThanOrEqual(180);
      expect(resumeRect().top).toBeGreaterThanOrEqual(pickerRect().bottom);
      expect(panel.scrollWidth).toBe(panel.clientWidth);

      await page.viewport(1154, 774);
      await picker.click();
      await page.getByText('试点部门', { exact: true }).click();
      mapped = true;
      await button('继续实施').click();
      await expect.element(page.getByText('此范围已有组织映射，可继续核对人员归属。')).toBeVisible();
      await button('补导组织').click();
      await expect.element(button('预览导入结果')).toBeVisible();
      await button('返回实施总览').click();
      await picker.click();
      await page.getByText('试点部门', { exact: true }).click();
      await button('继续实施').click();
      await button('继续人员开户').click();
      await expect.poll(() => calls.some(({ path }) => path.endsWith('/imported-options'))).toBe(true);
      expect(calls.filter(({ path }) => path.endsWith('/grant'))).toHaveLength(1);
    } finally {
      wrapper.unmount();
    }
  },
);
