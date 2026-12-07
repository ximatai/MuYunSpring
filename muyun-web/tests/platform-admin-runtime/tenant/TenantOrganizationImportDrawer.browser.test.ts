import { mount } from '@vue/test-utils';
import { h } from 'vue';
import { expect, it } from 'vitest';
import { page } from 'vitest/browser';
import type { HttpClient, HttpRequestOptions } from '@muyun/web-core';
import { UiThemeProvider } from '@muyun/vue-ui-antdv';
import { RecordDetailDrawer } from '@muyun/platform-components';
import type { ModulePageDrawerContext } from '@muyun/dynamic-page-runtime';
import TenantDirectoryProvisioningDrawer from '@/platform-admin-runtime/tenant/TenantDirectoryProvisioningDrawer.vue';
import '@/styles.css';
import '@muyun/vue-ui-antdv/styles.css';

it.each([
  { hasOrganizations: true, multipleRoots: false, applicationDiscovery: false },
  { hasOrganizations: true, multipleRoots: true, applicationDiscovery: false },
  { hasOrganizations: false, multipleRoots: false, applicationDiscovery: false },
  { hasOrganizations: true, multipleRoots: false, applicationDiscovery: true },
])(
  'opens organization import ($hasOrganizations, $multipleRoots, application discovery: $applicationDiscovery)',
  async ({ hasOrganizations, multipleRoots, applicationDiscovery }) => {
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
    let granted = false;
    type Selected = { id: string; kind: string; title?: string; organizationId?: string };
    const http: HttpClient = {
      async request(options) {
        calls.push(options);
        switch (options.path.split('/').at(-1)) {
          case 'providers':
            return [{ id: 'source', title: '演示目录' }] as never;
          case 'organization-discovery':
            return {
              available: applicationDiscovery,
              nodes: applicationDiscovery ? [nodes[0]] : [],
              approvedRoots: [],
            } as never;
          case 'organization-browse':
            return {
              roots: multipleRoots ? [nodes[0], { id: 'other', title: '另一目录分支' }] : [nodes[0]],
              nodes: (options.body as { rootId?: string }).rootId ? nodes : [],
            } as never;
          case 'organization-root':
            return [{ id: 'enterprise', title: '企业' }, nodes[0]] as never;
          case 'state':
            return { initialized: false, imported: false, departments: granted ? [nodes[0]] : [] } as never;
          case 'grant':
            granted = true;
            return {} as never;
          case 'imported-options':
            return { targets: [], receivingDepartments: [] } as never;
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
    const context = {
      record,
      module: { http },
      setOperation() {},
      setBeforeClose() {},
      setTitleActions() {},
      setSubtitle() {},
      setCloseBlocked() {},
    } as unknown as ModulePageDrawerContext;
    const wrapper = mount(
      {
        render: () =>
          h(UiThemeProvider, {}, () =>
            h(
              RecordDetailDrawer,
              { open: true, title: '外部目录与开户', renderMode: 'inline', width: 'wide' },
              () => h(TenantDirectoryProvisioningDrawer, { context, openPage() {} }),
            ),
          ),
      },
      { attachTo: document.body, global: { stubs: { transition: false } } },
    );
    try {
      await page.getByRole('button', { name: '选择目录范围' }).click();
      if (hasOrganizations) {
        const browse = page.getByRole('button', { name: '浏览目录' });
        const dialog = page.getByRole('dialog', { name: '选择导入起点' });
        await expect.element(page.getByRole('tree')).not.toBeInTheDocument();
        await browse.click();
        await expect.element(dialog).toBeVisible();
        const search = page.getByRole('textbox', { name: '搜索部门名称或编码' });
        if (applicationDiscovery) {
          await expect.element(search).not.toBeInTheDocument();
          await expect.element(dialog.getByText('可浏览的目录起点', { exact: true })).not.toBeInTheDocument();
          await expect.element(dialog.getByText('试点事业部', { exact: true })).toBeVisible();
        } else if (multipleRoots) {
          const rootPicker = page.getByRole('combobox', { name: '可浏览的目录起点' });
          await rootPicker.click();
          await expect.element(page.getByText('另一目录分支', { exact: true })).toBeVisible();
          await page.getByText('试点事业部', { exact: true }).click();
          await search.fill('待清空的搜索词');
          const beforeClear = calls.length;
          const clear = page
            .getByText('可浏览的目录起点', { exact: true })
            .element()
            .closest('label')!
            .querySelector('.ant-select-clear')!;
          await page.elementLocator(clear).click();
          await expect.element(page.getByText('选择目录分支', { exact: true })).toBeVisible();
          await expect.element(search).not.toBeInTheDocument();
          expect(calls).toHaveLength(beforeClear);
          await rootPicker.click();
          await page.getByText('试点事业部', { exact: true }).click();
          await expect.element(search).toHaveValue('');
        }
        if (!applicationDiscovery) {
          await search.fill('导入部门');
          await expect.element(page.getByRole('tree').getByText(/导入部门 29$/)).toBeInTheDocument();
          const browseTree = page.getByRole('tree').element().closest<HTMLElement>('.browse-tree')!;
          expect(browseTree.scrollHeight).toBeGreaterThan(browseTree.clientHeight);
          browseTree.scrollTop = browseTree.scrollHeight;
          expect(browseTree.scrollTop).toBeGreaterThan(0);

          await search.fill('pilot');
          await expect.element(page.getByRole('tree').getByText('试点事业部', { exact: true })).toBeVisible();
          await expect.poll(() => browseTree.scrollHeight - browseTree.clientHeight).toBe(0);
          expect(browseTree.scrollWidth).toBe(browseTree.clientWidth);
          expect(browseTree.scrollTop).toBe(0);
        }
        await page.getByRole('tree').getByText('试点事业部', { exact: true }).click();
        expect(calls.some(({ path }) => path.endsWith('/organization-root'))).toBe(false);
        await dialog.getByRole('button', { name: '使用此部门' }).click();
        await expect.element(dialog).not.toBeInTheDocument();
        await expect.element(page.getByRole('status')).toHaveTextContent('企业 / 试点事业部');
        expect(calls.some(({ path }) => path.endsWith('/grant'))).toBe(false);
        expect(calls.find(({ path }) => path.endsWith('/organization-root'))?.body).toEqual({
          providerId: 'source',
          rootId: 'pilot',
        });
        await browse.click();
        await expect.element(dialog).toBeVisible();
        await expect.element(dialog.getByText('加载中…')).not.toBeInTheDocument();
        await dialog.getByRole('button', { name: /取\s*消/ }).click();
        await expect.element(dialog).not.toBeInTheDocument();
        await expect.element(page.getByRole('textbox', { name: '导入起点' })).toHaveValue('pilot');
      } else {
        await page.getByRole('textbox', { name: '导入起点' }).fill('pilot');
        await page.getByRole('button', { name: '核对部门' }).click();
      }
      await page.getByRole('button', { name: '使用此目录范围' }).click();
      expect(granted).toBe(false);
      await page.getByRole('button', { name: '确认授权' }).click();
      await expect.poll(() => calls.filter(({ path }) => path.endsWith('/grant')).length).toBe(1);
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
      expect(page.getByText('外部目录与开户', { exact: true }).elements()).toHaveLength(1);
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
      await expect
        .poll(() => calls.find(({ path }) => path.endsWith('/imported-options'))?.body)
        .toMatchObject({ providerId: 'source', rootId: 'pilot' });
    } finally {
      wrapper.unmount();
    }
  },
);
