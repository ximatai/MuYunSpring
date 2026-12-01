import { flushPromises, shallowMount } from '@vue/test-utils';
import { describe, expect, it, vi } from 'vitest';
import type { ModulePageDrawerContext } from '@muyun/dynamic-page-runtime';
import TenantIdentityInitializationDrawer from '@/platform-admin-runtime/tenant/TenantIdentityInitializationDrawer.vue';

function drawer() {
  const prefix = '/iam.tenant_identity_policy/initialization/target%2Ftenant';
  const policy = '/iam.tenant_identity_policy/policy';
  let operation: Parameters<ModulePageDrawerContext['setOperation']>[0];
  let scopeId: string | undefined;
  let complete = false;
  const http = vi.fn(async ({ path }: { path: string }) => {
    switch (path) {
      case `${prefix}/providers`:
        return [{ id: 'source', title: 'Directory source' }];
      case `${prefix}/state`:
        return {
          policyId: 'policy',
          initialized: false,
          departments: [{ id: 'pilot', title: 'Approved pilot' }],
          scopeId,
        };
      case `${prefix}/stage`:
        scopeId = 'scope';
        return 'policy';
      case `${policy}/preview`:
        return 'preview-job';
      case `${policy}/scopeImpact`:
        return complete
          ? {
              scopeId,
              runId: 'reviewed-run',
              statistics: { expectedAccountsCreated: 44, expectedAccountsReused: 0 },
            }
          : {};
      case `${policy}/confirmScope`:
        return 'formal-job';
      case `${prefix}/cancel`:
        scopeId = undefined;
        return undefined;
      default:
        throw new Error(`Unexpected request: ${path}`);
    }
  });
  const openPage = vi.fn();
  const context = {
    record: { id: 'target/tenant' },
    module: { http: { request: http } },
    setCloseBlocked: vi.fn(),
    setOperation: (value: typeof operation) => {
      operation = value;
    },
  } as unknown as ModulePageDrawerContext;
  const wrapper = shallowMount(TenantIdentityInitializationDrawer, {
    props: { context, openPage },
    global: { renderStubDefaultSlot: true },
  });
  const button = (title: string) =>
    wrapper.findAllComponents({ name: 'UiButton' }).find((item) => item.text() === title)!;
  async function select() {
    await flushPromises();
    wrapper.findAllComponents({ name: 'UiSelect' })[0]!.vm.$emit('update:value', 'source');
    await flushPromises();
    const departmentSelect = wrapper.findAllComponents({ name: 'UiSelect' })[1]!;
    expect(departmentSelect.props('options')).toEqual([{ value: 'pilot', label: 'Approved pilot' }]);
    departmentSelect.vm.$emit('update:value', 'pilot');
    const fields = wrapper.findAllComponents({ name: 'ReferencePicker' });
    fields[0]!.vm.$emit('update:value', 'organization');
    fields[1]!.vm.$emit('update:value', 'position');
    fields[2]!.vm.$emit('update:value', 'role');
    await flushPromises();
  }
  return {
    wrapper,
    http,
    openPage,
    button,
    select,
    prefix,
    policy,
    operation: () => operation,
    completePreview: () => {
      complete = true;
    },
  };
}

describe('tenant identity initialization', () => {
  it('preserves selections after opening standard management and confirms only after reviewing a complete preview', async () => {
    const host = drawer();
    await host.select();
    host.button('管理岗位分类').vm.$emit('click');
    expect(host.openPage).toHaveBeenCalledWith(
      expect.objectContaining({ target: { moduleAlias: 'iam.position_category' } }),
    );
    expect(host.operation()!.actions[0]!.disabled).toBe(false);
    await host.operation()!.actions[0]!.run();
    await flushPromises();
    expect(host.http).toHaveBeenCalledWith({
      method: 'POST',
      path: `${host.prefix}/stage`,
      headers: { Accept: 'text/plain', 'X-MuYun-Tenant-Id': 'target/tenant' },
      body: {
        providerId: 'source',
        departmentId: 'pilot',
        organizationId: 'organization',
        positionId: 'position',
        roleId: 'role',
      },
    });
    expect(host.http).toHaveBeenLastCalledWith({
      method: 'POST',
      path: `${host.policy}/preview`,
      body: {},
      headers: { Accept: 'text/plain', 'X-MuYun-Tenant-Id': 'target/tenant' },
    });
    expect(host.operation()).toBeUndefined();
    host.button('刷新报告').vm.$emit('click');
    await flushPromises();
    expect(host.operation()).toBeUndefined();
    host.completePreview();
    host.button('刷新报告').vm.$emit('click');
    await flushPromises();
    expect(host.wrapper.text()).toContain('44');
    await host.operation()!.actions[0]!.run();
    expect(host.http).toHaveBeenLastCalledWith({
      method: 'POST',
      path: `${host.policy}/confirmScope`,
      body: { scopeId: 'scope', runId: 'reviewed-run' },
      headers: { Accept: 'text/plain', 'X-MuYun-Tenant-Id': 'target/tenant' },
    });
    expect(host.operation()).toBeUndefined();
    host.wrapper.unmount();
  });

  it('discards a staged scope without opening accounts', async () => {
    const host = drawer();
    await host.select();
    await host.operation()!.actions[0]!.run();
    await flushPromises();
    host.button('丢弃初始化方案').vm.$emit('click');
    await flushPromises();
    expect(host.http).toHaveBeenCalledWith({
      method: 'POST',
      path: `${host.prefix}/cancel`,
      headers: { 'X-MuYun-Tenant-Id': 'target/tenant' },
      body: { policyId: 'policy', scopeId: 'scope' },
    });
    expect(host.http.mock.calls.some(([call]) => call.path.endsWith('/confirmScope'))).toBe(false);
    host.wrapper.unmount();
  });
});
