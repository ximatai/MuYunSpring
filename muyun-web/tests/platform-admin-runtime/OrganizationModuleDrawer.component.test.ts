import { flushPromises, mount } from '@vue/test-utils';
import { expect, it, vi } from 'vitest';
import type { ModulePageDrawerContext } from '@muyun/dynamic-page-runtime';
import OrganizationModuleDrawer from '@/platform-admin-runtime/OrganizationModuleDrawer.vue';
import { confirmAction } from '@muyun/vue-ui-antdv';

vi.mock('@muyun/vue-ui-antdv', async (load) => ({
  ...(await load<typeof import('@muyun/vue-ui-antdv')>()),
  confirmAction: vi.fn(async () => true),
}));

it('shows inherited restrictions as read-only and confirms the affected branch before a versioned change', async () => {
  const available = { moduleAlias: 'sales.contract', title: '合同', editable: true, version: -1 };
  const inherited = {
    moduleAlias: 'sales.order',
    title: '订单',
    editable: false,
    restrictedAt: 'north',
    restrictedTitle: '北区',
    issuerTitle: '总部',
  };
  const request = vi
    .fn()
    .mockResolvedValueOnce({ modules: [available, inherited], affectedOrganizations: 3 })
    .mockResolvedValueOnce({
      modules: [{ ...available, restrictedAt: 'branch', restrictedTitle: '分部', version: 0 }, inherited],
      affectedOrganizations: 3,
    });
  const context = {
    record: { id: 'branch', title: '分部' },
    module: { http: { request } },
  } as unknown as ModulePageDrawerContext;
  const wrapper = mount(OrganizationModuleDrawer, { props: { context } });
  try {
    await flushPromises();
    expect(wrapper.text()).toContain('由总部限制「北区」及其下级使用');
    expect(wrapper.findAll('.module-access button')).toHaveLength(1);
    const status = wrapper.findAll('.filters button');
    await status[3]!.trigger('click');
    expect(wrapper.text()).toContain('订单');
    expect(wrapper.text()).not.toContain('合同');
    await status[0]!.trigger('click');
    await wrapper.get('.module-access button').trigger('click');
    await flushPromises();
    expect(vi.mocked(confirmAction).mock.calls[0][0].content).toContain('3 个机构');
    expect(vi.mocked(confirmAction).mock.calls[0][0].content).toContain('「分部」');
    expect(request).toHaveBeenLastCalledWith({
      method: 'POST',
      path: '/iam.organization/branch/module-access',
      body: { moduleAlias: 'sales.contract', restrict: true, version: -1 },
    });
    expect(wrapper.text()).toContain('恢复开放');
  } finally {
    wrapper.unmount();
  }
});
