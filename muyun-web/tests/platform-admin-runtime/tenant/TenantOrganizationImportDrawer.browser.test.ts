import { mount } from '@vue/test-utils';
import { h } from 'vue';
import { expect, it } from 'vitest';
import { page } from 'vitest/browser';
import type { HttpClient, HttpRequestOptions } from '@muyun/web-core';
import { UiThemeProvider } from '@muyun/vue-ui-antdv';
import { RecordDetailDrawer } from '@muyun/platform-components';
import type { ModulePageDrawer, ModulePageDrawerContext } from '@muyun/dynamic-page-runtime';
import { tenantModulePageEnhancement } from '@/platform-admin-runtime/tenantModulePageEnhancement';
import '@/styles.css';
import '@muyun/vue-ui-antdv/styles.css';

it.each([true, false])(
  'opens the organization import with existing organizations: %s',
  async (hasOrganizations) => {
    await page.viewport(1084, 774);
    const nodes = [
      { id: 'pilot', title: '试点事业部' },
      { id: 'branch', parentId: 'pilot', title: '下级公司' },
      ...Array.from({ length: 30 }, (_, index) => ({
        id: String(index),
        parentId: 'branch',
        title: index ? `导入部门 ${index}` : '排除部门',
      })),
    ];
    const record = { id: 'tenant-browser', title: '试点租户', enabled: true };
    const calls: HttpRequestOptions[] = [];
    type Selected = { id: string; kind: string; title?: string; organizationId?: string };
    const http: HttpClient = {
      async request(options) {
        calls.push(options);
        switch (options.path.split('/').at(-1)) {
          case 'providers':
            return [{ id: 'source', title: '演示目录' }] as never;
          case 'organization-browse':
            return {
              roots: [nodes[0]],
              nodes: (options.body as { rootId?: string }).rootId ? nodes : [],
            } as never;
          case 'organization-root':
            return [{ id: 'enterprise', title: '企业' }, nodes[0]] as never;
          case 'grant':
            return {} as never;
          case 'targets':
            if (!hasOrganizations) return { records: [], total: 0 } as never;
            return {
              records: [
                { id: 'org-a', title: '机构甲' },
                { id: 'org-b', title: '机构乙' },
              ],
              total: 2,
            } as never;
          case 'organization-tree':
            return { nodes } as never;
          case 'organization-preview':
            return {
              fingerprint: 'reviewed',
              rows: (options.body as { nodes: Selected[] }).nodes.map((node) => ({
                ...node,
                title: nodes.find(({ id }) => id === node.id)?.title,
                parentId: nodes.find(({ id }) => id === node.id)?.parentId,
                action: 'CREATE',
              })),
            } as never;
          case 'organization-import':
            return { createdOrganizations: 2, createdDepartments: 29, reused: 0 } as never;
          default:
            throw new Error(`Unexpected request: ${options.path}`);
        }
      },
    };
    const action = tenantModulePageEnhancement.detail!.actions!.find(
      (item) => item.key === 'tenant-import-external-organization',
    )!;
    const drawers: ModulePageDrawer[] = [];
    await action.run({ record, openDrawer: (drawer: ModulePageDrawer) => drawers.push(drawer) } as never);
    const drawer = drawers[0]!;
    const context = { record, module: { http }, setCloseBlocked() {} } as unknown as ModulePageDrawerContext;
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
      { attachTo: document.body },
    );
    try {
      if (hasOrganizations) {
        await page.getByRole('button', { name: /从.*目录选择/ }).click();
        await page.getByRole('textbox', { name: '搜索部门名称或编码' }).fill('试点事业部');
        await page.getByRole('tree').getByText('试点事业部', { exact: true }).click();
        expect(calls.find(({ path }) => path.endsWith('/organization-root'))?.body).toEqual({
          providerId: 'source',
          rootId: 'pilot',
        });
      } else {
        await page.getByRole('textbox', { name: '已核实的外部部门编码' }).fill('pilot');
        await page.getByRole('button', { name: '核对部门' }).click();
      }
      await page.getByRole('button', { name: '授权此部门及下级并加载目录' }).click();
      await page.getByRole('button', { name: '下级公司', exact: true }).click();
      await expect.element(page.getByRole('checkbox', { name: '下级公司' })).not.toBeChecked();
      await page.getByRole('checkbox', { name: '试点事业部' }).click();
      const mapping = page.getByRole('region', { name: '配置导入类型' });
      if (hasOrganizations) {
        await expect.element(mapping.getByRole('combobox')).toHaveValue('');
        await mapping.getByText('机构', { exact: true }).click();
      } else {
        await expect.element(mapping.getByRole('radio', { name: '机构', exact: true })).toBeChecked();
      }
      await page.getByRole('button', { name: '下级公司', exact: true }).click();
      await expect.element(mapping.getByRole('heading', { name: '下级公司' })).toBeVisible();
      await expect.element(mapping.getByRole('heading', { name: '试点事业部' })).not.toBeInTheDocument();
      await mapping.getByText('机构', { exact: true }).click();
      await page.getByRole('button', { name: '展开 下级公司' }).click();
      await page.getByRole('checkbox', { name: '排除部门' }).click();
      await page.getByRole('button', { name: '预览导入结果' }).click();
      const details = page.getByRole('region', { name: '组织导入明细' });
      await expect.element(details).toBeVisible();
      expect(page.getByText('导入外部组织', { exact: true }).elements()).toHaveLength(1);
      const container = details.element() as HTMLElement;
      const confirm = page.getByRole('button', { name: '确认导入组织' });
      const originalPosition = confirm.element().getBoundingClientRect().top;
      expect(container.scrollHeight).toBeGreaterThan(container.clientHeight);
      container.scrollTop = container.scrollHeight;
      expect(container.scrollTop).toBeGreaterThan(0);
      expect(confirm.element().getBoundingClientRect().top).toBe(originalPosition);
      await confirm.click();
      await expect.element(page.getByRole('status')).toHaveTextContent('组织导入完成');
      const preview = calls.find(({ path }) => path.endsWith('/organization-preview'))!;
      expect((preview.body as { nodes: Selected[] }).nodes).toHaveLength(31);
      expect((preview.body as { nodes: Selected[] }).nodes).not.toContainEqual(
        expect.objectContaining({ id: '0' }),
      );
      expect(calls.at(-1)?.body).toEqual({ selection: preview.body, fingerprint: 'reviewed' });
      await page.getByRole('button', { name: '下一步：核对人员同步范围' }).click();
      expect(drawers.at(-1)?.title).toBe('按组织映射开户');
    } finally {
      wrapper.unmount();
    }
  },
);
