import { flushPromises, mount } from '@vue/test-utils';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { defineComponent, h, shallowRef } from 'vue';
import type { ModulePageDrawerContext } from '@/dynamic-page-runtime';
import { AppError, platformErrorCodes } from '@/web-core';
import { createWorkbenchTheme, provideWorkbenchTheme } from '@/app/workbenchTheme';
import TenantWorkbenchThemeDrawer from '@/platform-admin-runtime/tenant/TenantWorkbenchThemeDrawer.vue';
import { provideCurrentUserContext } from '@/platform-admin-runtime/currentUserContext';
import { uiThemeSkinById } from '@/vue-ui-antdv';

const { confirmAction } = vi.hoisted(() => ({ confirmAction: vi.fn() }));
vi.mock('@/vue-ui-antdv/confirm', () => ({ confirmAction }));

function harness(request = vi.fn(), record: ModulePageDrawerContext['record'] = { id: 'tenant_a' }) {
  let operation: Parameters<ModulePageDrawerContext['setOperation']>[0];
  let closeGuard: (() => boolean | Promise<boolean>) | undefined;
  const context = {
    record,
    module: { http: { request } } as unknown as ModulePageDrawerContext['module'],
    setOperation(value) {
      operation = value;
    },
    setBeforeClose(guard) {
      closeGuard = guard;
    },
    setCloseBlocked: vi.fn(),
    refreshDetailExtensions: vi.fn(),
    refreshList: vi.fn(),
    reload: vi.fn(),
    close: vi.fn(),
    setTitleActions: vi.fn(),
    setSubtitle: vi.fn(),
  } satisfies ModulePageDrawerContext;
  return {
    context,
    save: () => operation?.actions.find((action) => action.key === 'save'),
    canClose: () => closeGuard?.(),
    request,
  };
}
function select(wrapper: ReturnType<typeof mount<typeof TenantWorkbenchThemeDrawer>>, label: string) {
  return wrapper.get(`input[aria-label="${label}"]`).setValue(true);
}
function chooseCustom(wrapper: Pick<ReturnType<typeof mount<typeof TenantWorkbenchThemeDrawer>>, 'findAll'>) {
  return wrapper.findAll('input[type="radio"]')[1].setValue(true);
}
function mountWithContext(context: ModulePageDrawerContext, provideContext: () => void) {
  return mount(
    defineComponent({
      setup() {
        provideContext();
        return () => h(TenantWorkbenchThemeDrawer, { context });
      },
    }),
  );
}
function mountWithProductThemes(context: ModulePageDrawerContext, ids: string[]) {
  const theme = uiThemeSkinById('light-blue').theme;
  const workbenchTheme = createWorkbenchTheme({
    defaultSkinId: ids[0],
    skins: ids.map((id) => ({ id, title: id, description: id, theme })),
  });
  return mountWithContext(context, () => provideWorkbenchTheme(() => workbenchTheme));
}

describe('tenant workbench theme drawer', () => {
  beforeEach(() => {
    confirmAction.mockReset();
    vi.stubGlobal('matchMedia', () => ({
      matches: false,
      addListener: vi.fn(),
      removeListener: vi.fn(),
    }));
  });
  afterEach(() => vi.unstubAllGlobals());

  it('keeps product-only skins available for preview and uses the first eligible default in the saved policy', async () => {
    const policy = {
      defaultSkinId: 'Product.v2_dark-1',
      allowedSkinIds: ['Product.v2_dark-1'],
      overrides: {},
    };
    const state = harness(
      vi
        .fn()
        .mockResolvedValueOnce({ version: 3, policy: null })
        .mockResolvedValueOnce({ version: 4, policy }),
    );
    const host = mountWithProductThemes(state.context, ['产品 默认', policy.defaultSkinId]);
    try {
      const wrapper = host.getComponent(TenantWorkbenchThemeDrawer);
      await flushPromises();
      await chooseCustom(wrapper);
      expect(wrapper.text()).toContain('仅用于产品，主题 ID 不符合租户配置要求。');
      expect(wrapper.find('input[aria-label="启用产品 默认"]').exists()).toBe(false);
      expect(
        wrapper.get<HTMLInputElement>('input[aria-label="将Product.v2_dark-1设为默认"]').element.checked,
      ).toBe(true);
      await wrapper
        .findAll('button')
        .find((button) => button.text().includes('产品 默认'))!
        .trigger('click');
      expect(wrapper.find('input[type="text"]').exists()).toBe(false);
      await state.save()!.run();
      expect(state.request.mock.calls[1][0].body).toEqual({ version: 3, policy });
    } finally {
      host.unmount();
    }
  });

  it('explains when no product theme can be configured for a tenant', async () => {
    const state = harness(vi.fn().mockResolvedValue({ version: 3, policy: null }));
    const host = mountWithProductThemes(state.context, ['产品 默认', 'x'.repeat(65)]);
    try {
      await flushPromises();
      expect(host.text()).toContain('当前产品目录没有主题可用于租户配置。');
      expect(host.findAll<HTMLInputElement>('input[type="radio"]')[1].element.disabled).toBe(true);
      expect(state.save()?.disabled).toBe(true);
    } finally {
      host.unmount();
    }
  });

  it('loads fresh settings, validates colors, and performs one versioned mutation while busy', async () => {
    let resolve!: (response: unknown) => void;
    const request = vi
      .fn()
      .mockResolvedValueOnce({ version: 3, policy: null })
      .mockImplementationOnce(
        () =>
          new Promise((done) => {
            resolve = done;
          }),
      );
    const state = harness(request);
    const wrapper = mount(TenantWorkbenchThemeDrawer, { props: { context: state.context } });
    try {
      expect(state.save()?.disabled).toBe(true);
      await flushPromises();
      expect(request).toHaveBeenNthCalledWith(1, { path: '/iam.tenant/tenant_a/workbench-theme' });
      expect(state.save()?.disabled).toBe(true);
      await chooseCustom(wrapper);
      expect(wrapper.get('input[aria-label="启用工程蓝"]').attributes('disabled')).toBeDefined();
      await select(wrapper, '将石墨深灰设为默认');
      await wrapper.get('input[type="text"]').setValue('#F');
      expect(wrapper.get('[role="alert"]').text()).toContain('#RRGGBB');
      expect(state.save()?.disabled).toBe(true);
      await wrapper.get('input[type="text"]').setValue('#74CE9C');
      expect(state.save()?.disabled).toBe(false);

      const saving = state.save()!.run();
      await state.save()!.run();
      expect(state.canClose()).toBe(false);
      expect(request).toHaveBeenCalledTimes(2);
      const body = request.mock.calls[1][0].body;
      expect(body).toMatchObject({
        version: 3,
        policy: { defaultSkinId: 'dark-graphite', overrides: { 'dark-graphite': { primary: '#74CE9C' } } },
      });
      resolve({ data: { version: 4, policy: body.policy }, changes: [] });
      await saving;
      expect(state.context.reload).toHaveBeenCalledOnce();
      expect(state.context.setCloseBlocked.mock.lastCall).toEqual([false]);
      expect(state.context.close).toHaveBeenCalledOnce();
      expect(state.canClose()).toBe(true);
    } finally {
      wrapper.unmount();
    }
  });

  it('reads a new snapshot when reopened for the same tenant and ignores the former drawer request', async () => {
    let resolveOld!: (response: unknown) => void;
    const old = harness(
      vi.fn(
        () =>
          new Promise((resolve) => {
            resolveOld = resolve;
          }),
      ),
    );
    const latest = harness(vi.fn().mockResolvedValue({ version: 8, policy: null }));
    const wrapper = mount(TenantWorkbenchThemeDrawer, { props: { context: old.context } });
    try {
      expect(wrapper.get('[role="status"]').text()).toContain('正在读取');
      await wrapper.setProps({ context: latest.context });
      expect(old.canClose()).toBeUndefined();
      await flushPromises();
      await chooseCustom(wrapper);
      resolveOld({ version: 3, policy: null });
      await flushPromises();
      expect(wrapper.find('input[type="text"]').exists()).toBe(true);
      expect(latest.save()?.disabled).toBe(false);
      expect(latest.request).toHaveBeenCalledOnce();
    } finally {
      wrapper.unmount();
    }
    expect(latest.canClose()).toBeUndefined();
  });

  it('ignores a former login response even for the same administrator and drawer context', async () => {
    let release!: (value: unknown) => void;
    const request = vi
      .fn()
      .mockImplementationOnce(
        () =>
          new Promise((resolve) => {
            release = resolve;
          }),
      )
      .mockResolvedValueOnce({ version: 8, policy: null });
    const authScope = shallowRef(Symbol());
    const state = harness(request);
    const wrapper = mountWithContext(state.context, () =>
      provideCurrentUserContext(shallowRef({ userId: 'administrator', system: true }), authScope),
    );
    try {
      authScope.value = Symbol();
      await flushPromises();
      release({ version: 3, policy: { defaultSkinId: 'dark-navy', allowedSkinIds: ['dark-navy'] } });
      await flushPromises();
      expect(wrapper.get<HTMLInputElement>('input[type="radio"]').element.checked).toBe(true);
      expect(wrapper.find('input[type="text"]').exists()).toBe(false);
      expect(request).toHaveBeenCalledTimes(2);
    } finally {
      wrapper.unmount();
    }
  });

  it('compares the same scene with a surface-only draft and saves only the preset ID', async () => {
    const policy = { defaultSkinId: 'light-blue', allowedSkinIds: ['light-blue'] };
    const request = vi
      .fn()
      .mockResolvedValueOnce({ version: 7, policy })
      .mockResolvedValueOnce({
        version: 8,
        policy: { ...policy, overrides: { 'light-blue': { surfaceTone: 'warm' } } },
      });
    const state = harness(request);
    const wrapper = mount(TenantWorkbenchThemeDrawer, { props: { context: state.context } });
    try {
      await flushPromises();
      await wrapper.get('fieldset select').setValue('warm');
      expect(state.save()?.disabled).toBe(false);
      await wrapper.get('.tenant-theme-preview-compare input').setValue(true);
      const product = wrapper.get('[data-testid="tenant-workbench-theme-product-preview"]');
      const draft = wrapper.get('[data-testid="tenant-workbench-theme-preview"]');
      await wrapper.get('input[value="list"]').setValue(true);
      expect(product.text()).toContain('R-101');
      expect(draft.text()).toContain('R-101');
      await wrapper.get('input[value="form"]').setValue(true);
      expect(product.find('input[aria-label="记录名称"]').exists()).toBe(true);
      expect(draft.find('input[aria-label="记录名称"]').exists()).toBe(true);
      await state.save()!.run();
      expect(request.mock.calls[1][0].body).toEqual({
        version: 7,
        policy: { ...policy, overrides: { 'light-blue': { surfaceTone: 'warm' } } },
      });
    } finally {
      wrapper.unmount();
    }
  });

  it('preserves a conflict draft until the administrator confirms reloading', async () => {
    const request = vi
      .fn()
      .mockResolvedValueOnce({ version: 3, policy: null })
      .mockRejectedValueOnce(new AppError('stale', { code: platformErrorCodes.conflictVersion, status: 409 }))
      .mockResolvedValueOnce({ version: 4, policy: null });
    const state = harness(request);
    const wrapper = mount(TenantWorkbenchThemeDrawer, { props: { context: state.context } });
    try {
      await flushPromises();
      await chooseCustom(wrapper);
      await wrapper.get('input[type="text"]').setValue('#764C90');
      await state.save()!.run();
      await flushPromises();
      expect(wrapper.get('[role="alert"]').text()).toContain('当前草稿已保留');
      expect(wrapper.get<HTMLInputElement>('input[type="text"]').element.value).toBe('#764C90');
      expect(state.save()?.disabled).toBe(true);

      const reload = wrapper.findAll('button').find((button) => button.text() === '重新读取')!;
      confirmAction.mockResolvedValueOnce(false);
      await reload.trigger('click');
      await flushPromises();
      expect(request).toHaveBeenCalledTimes(2);
      confirmAction.mockResolvedValueOnce(true);
      await reload.trigger('click');
      await flushPromises();
      expect(request).toHaveBeenCalledTimes(3);
      expect(wrapper.find('input[type="text"]').exists()).toBe(false);
      expect(state.save()?.disabled).toBe(true);
    } finally {
      wrapper.unmount();
    }
  });

  it('requires explicit cleanup and a replacement default when the catalog retires every allowed theme', async () => {
    const state = harness(
      vi.fn().mockResolvedValue({
        version: 5,
        policy: { defaultSkinId: 'retired', allowedSkinIds: ['retired'] },
      }),
    );
    const wrapper = mount(TenantWorkbenchThemeDrawer, { props: { context: state.context } });
    try {
      await flushPromises();
      expect(wrapper.text()).toContain('已下架');
      expect(state.save()?.disabled).toBe(true);
      await wrapper
        .findAll('button')
        .find((button) => button.text() === '清理下架主题')!
        .trigger('click');
      expect(wrapper.text()).toContain('请至少启用一套主题');
      await select(wrapper, '启用石墨深灰');
      expect(state.save()?.disabled).toBe(true);
      await select(wrapper, '将石墨深灰设为默认');
      expect(state.save()?.disabled).toBe(false);
      expect(wrapper.get('input[aria-label="启用石墨深灰"]').attributes('disabled')).toBeDefined();
    } finally {
      wrapper.unmount();
    }
  });
});
