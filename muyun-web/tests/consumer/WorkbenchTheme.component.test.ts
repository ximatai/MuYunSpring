import { flushPromises, mount } from '@vue/test-utils';
import { afterEach, expect, it, vi } from 'vitest';
import { createWorkbenchTheme } from '@/app/workbenchTheme';
import AppWorkbenchShell from '@/consumer/AppWorkbenchShell.vue';
import type { HttpClient } from '@/web-core';
import { configureUserPreferenceBackend, userPreferences } from '@/web-core/userPreferences';
import { UiDropdown, uiThemeSkinById, type UiThemeSkinId } from '@/vue-ui-antdv';

const key = 'workbench.theme-skin';
const ocean = { ...uiThemeSkinById('dark-navy'), id: 'product-ocean' };
const steel = { ...uiThemeSkinById('light-blue'), id: 'product-steel' };
const catalog = { defaultSkinId: steel.id, skins: [ocean, steel] };
const startup = {
  session: { currentUser: { userId: 'tester', username: 'tester', system: true } },
  menus: [],
};
const http: HttpClient = { request: vi.fn().mockResolvedValue({}) };

afterEach(async () => {
  configureUserPreferenceBackend(undefined);
  await userPreferences.remove(key);
});

it('validates a replacement catalog at creation and keeps the platform defaults available', () => {
  expect(() => createWorkbenchTheme({ ...catalog, skins: [] })).toThrow(/at least one skin/);
  expect(() => createWorkbenchTheme({ ...catalog, skins: [steel, steel] })).toThrow(
    /Duplicate.*product-steel/,
  );
  expect(() => createWorkbenchTheme({ ...catalog, defaultSkinId: 'retired' })).toThrow(
    /Unknown default.*retired/,
  );
  expect(() => createWorkbenchTheme({ ...catalog, skins: [steel, { ...steel, id: '' }] })).toThrow(/blank/);
  const platform = createWorkbenchTheme();
  expect(platform.skins.map(({ id }) => id)).toEqual([
    'light-blue',
    'light-amber',
    'dark-navy',
    'dark-graphite',
  ]);
  expect(platform.activeSkin.id).toBe('light-blue');
});

it('preserves the built-in menu and the typed update event for existing hosts', async () => {
  const updateSkinId = vi.fn<(id: UiThemeSkinId) => void>();
  const wrapper = mount(AppWorkbenchShell, {
    props: {
      startup,
      location: '/',
      accountContext: { http, preferencePersistence: 'local' },
      skinId: 'light-blue',
      'onUpdate:skinId': updateSkinId,
    },
    attachTo: document.body,
  });
  try {
    const menu = wrapper
      .findAllComponents(UiDropdown)
      .find((part) => part.props('items').some((item) => item.key === 'themeSkin'))!;
    menu.vm.$emit('select', 'themeSkin');
    await flushPromises();
    expect(
      Array.from(document.querySelectorAll('[data-skin-id]'), (node) => node.getAttribute('data-skin-id')),
    ).toEqual(['light-blue', 'light-amber', 'dark-navy', 'dark-graphite']);
    document.querySelector<HTMLButtonElement>('[data-skin-id="dark-navy"]')!.click();
    await flushPromises();
    expect(updateSkinId).toHaveBeenCalledExactlyOnceWith('dark-navy');
  } finally {
    wrapper.unmount();
  }
});

it('uses the legacy controlled skin as fallback when the backend has no preference', async () => {
  await userPreferences.set(key, 'light-amber');
  configureUserPreferenceBackend({ load: async () => undefined, save: vi.fn(), remove: vi.fn() });
  const update = vi.fn();
  const wrapper = mount(AppWorkbenchShell, {
    props: {
      startup,
      location: '/',
      skinId: 'dark-navy',
      accountContext: { http, token: 'legacy' },
      'onUpdate:skinId': update,
    },
  });
  try {
    await flushPromises();
    expect(update).toHaveBeenLastCalledWith('dark-navy');
  } finally {
    wrapper.unmount();
  }
});

it('keeps the latest controlled skin when account preference restoration fails', async () => {
  let rejectRestore!: (reason: Error) => void;
  configureUserPreferenceBackend({
    load: (preference) =>
      preference === key
        ? new Promise((_, reject) => {
            rejectRestore = reject;
          })
        : Promise.resolve(undefined),
    save: vi.fn(),
    remove: vi.fn(),
  });
  const update = vi.fn();
  const wrapper = mount(AppWorkbenchShell, {
    props: {
      startup,
      location: '/',
      skinId: 'dark-navy',
      accountContext: { http, token: 'legacy' },
      'onUpdate:skinId': update,
    },
  });
  try {
    await flushPromises();
    await wrapper.setProps({ skinId: 'light-amber' });
    rejectRestore(new Error('offline'));
    await flushPromises();
    expect(update).not.toHaveBeenCalled();
  } finally {
    wrapper.unmount();
  }
});

it('keeps theme selection and device writes suspended on an unavailable policy snapshot', async () => {
  await userPreferences.set(key, steel.id);
  const load = vi.fn(async () => JSON.stringify(ocean.id));
  configureUserPreferenceBackend({ load, save: vi.fn(), remove: vi.fn() });
  const workbenchTheme = createWorkbenchTheme(catalog);
  const wrapper = mount(AppWorkbenchShell, {
    props: {
      startup: { ...startup, session: { ...startup.session, workbenchThemePolicyUnavailable: true } },
      location: '/',
      accountContext: { http, token: 'policy-outage' },
      workbenchTheme,
    },
  });
  try {
    await flushPromises();
    expect(load).not.toHaveBeenCalledWith(key);
    expect(workbenchTheme.activeSkin.id).toBe(steel.id);
    expect(userPreferences.get(key, '')).toBe(steel.id);
    await wrapper.setProps({ startup });
    await flushPromises();
    expect(load).toHaveBeenCalledWith(key);
    expect(workbenchTheme.activeSkin.id).toBe(ocean.id);
  } finally {
    wrapper.unmount();
  }
});

it.each(['missing', 'unavailable'])(
  'uses the confirmed device skin when the next account preference is %s',
  async (scenario) => {
    const workbenchTheme = createWorkbenchTheme(catalog);
    let rejectSave!: (reason: Error) => void;
    const save = vi.fn(
      () =>
        new Promise<void>((_, reject) => {
          rejectSave = reject;
        }),
    );
    configureUserPreferenceBackend({
      load: async (preference) => (preference === key ? JSON.stringify(steel.id) : undefined),
      save,
      remove: vi.fn(),
    });
    const wrapper = mount(AppWorkbenchShell, {
      props: { startup, location: '/', accountContext: { http, token: 'old' }, workbenchTheme },
      attachTo: document.body,
    });
    try {
      const menu = wrapper
        .findAllComponents(UiDropdown)
        .find((part) => part.props('items').some((item) => item.key === 'themeSkin'))!;
      await flushPromises();
      menu.vm.$emit('select', 'themeSkin');
      await flushPromises();
      document.querySelector<HTMLButtonElement>('[data-skin-id="product-ocean"]')!.click();
      expect(workbenchTheme.activeSkin.id).toBe(ocean.id);
      await flushPromises();
      expect(save).toHaveBeenCalledExactlyOnceWith(key, JSON.stringify(ocean.id));

      const load = vi.fn(async (preference: string) => {
        if (preference === key && scenario === 'unavailable') throw new Error('new account cannot load');
        return undefined;
      });
      configureUserPreferenceBackend({
        load,
        save,
        remove: vi.fn(),
      });
      await wrapper.setProps({
        startup: { ...startup, session: { ...startup.session } },
        accountContext: { http, token: 'new' },
      });
      await flushPromises();
      expect(load).toHaveBeenCalledWith(key);
      expect(workbenchTheme.activeSkin.id).toBe(steel.id);
      expect(userPreferences.get(key, '')).toBe(steel.id);
      rejectSave(new Error('old account is offline'));
      await flushPromises();
      expect(workbenchTheme.activeSkin.id).toBe(steel.id);
      expect(userPreferences.get(key, '')).toBe(steel.id);
      expect(save).toHaveBeenCalledTimes(1);
      menu.vm.$emit('select', 'themeSkin');
      await flushPromises();
      expect(document.querySelector('.theme-skin-preferences [role="alert"]')).toBeNull();
      const selected = document.querySelector<HTMLButtonElement>('[data-skin-id="product-steel"]')!;
      expect(selected.getAttribute('aria-checked')).toBe('true');
      expect(selected.disabled).toBe(false);
    } finally {
      wrapper.unmount();
    }
  },
);

it('invalidates and resumes account theme restoration when the same host changes persistence mode', async () => {
  await userPreferences.set(key, steel.id);
  const workbenchTheme = createWorkbenchTheme(catalog);
  const pendingRestores: Array<(value: string) => void> = [];
  const load = vi.fn(async (preference: string) => {
    if (preference !== key) return undefined;
    return new Promise<string>((resolve) => pendingRestores.push(resolve));
  });
  let confirmSave!: () => void;
  const save = vi.fn(
    () =>
      new Promise<void>((resolve) => {
        confirmSave = resolve;
      }),
  );
  configureUserPreferenceBackend({ load, save, remove: vi.fn() });
  const context = { http, token: 'same-session' };
  const wrapper = mount(AppWorkbenchShell, {
    props: { startup, location: '/', accountContext: context, workbenchTheme },
    attachTo: document.body,
  });
  try {
    const menu = wrapper
      .findAllComponents(UiDropdown)
      .find((part) => part.props('items').some((item) => item.key === 'themeSkin'))!;
    menu.vm.$emit('select', 'themeSkin');
    await flushPromises();
    expect(pendingRestores).toHaveLength(1);
    await wrapper.setProps({ accountContext: { ...context, preferencePersistence: 'local' } });
    pendingRestores[0]!(JSON.stringify(ocean.id));
    await flushPromises();
    expect(pendingRestores).toHaveLength(1);
    expect(workbenchTheme.activeSkin.id).toBe(steel.id);
    expect(userPreferences.get(key, '')).toBe(steel.id);
    const selected = () =>
      document.querySelector('[data-skin-id][aria-checked="true"]')?.getAttribute('data-skin-id');
    expect(selected()).toBe(steel.id);

    await wrapper.setProps({ accountContext: { ...context, preferencePersistence: 'backend' } });
    expect(pendingRestores).toHaveLength(2);
    pendingRestores[1]!(JSON.stringify(ocean.id));
    await flushPromises();
    expect(workbenchTheme.activeSkin.id).toBe(ocean.id);
    expect(userPreferences.get(key, '')).toBe(ocean.id);
    expect(selected()).toBe(ocean.id);
    expect(save).not.toHaveBeenCalled();

    document.querySelector<HTMLButtonElement>('[data-skin-id="product-steel"]')!.click();
    await flushPromises();
    expect(save).toHaveBeenCalledExactlyOnceWith(key, JSON.stringify(steel.id));
    expect(selected()).toBe(steel.id);
    expect(userPreferences.get(key, '')).toBe(ocean.id);
    confirmSave();
    await flushPromises();
    expect(userPreferences.get(key, '')).toBe(steel.id);
  } finally {
    wrapper.unmount();
  }
});

it('restores product IDs, falls back for retired IDs, and rolls back failed saves within the catalog', async () => {
  await userPreferences.set(key, 'retired-on-device');
  expect(createWorkbenchTheme(catalog).activeSkin.id).toBe(steel.id);
  await userPreferences.set(key, ocean.id);
  const workbenchTheme = createWorkbenchTheme(catalog);
  expect(workbenchTheme.activeSkin.id).toBe(ocean.id);

  let resolveOldRestore!: (value: string) => void;
  const load = vi.fn(async (preference: string) => {
    if (preference !== key) return undefined;
    return new Promise<string>((resolve) => {
      resolveOldRestore = resolve;
    });
  });
  const save = vi.fn().mockRejectedValue(new Error('offline'));
  configureUserPreferenceBackend({ load, save, remove: vi.fn() });

  const wrapper = mount(AppWorkbenchShell, {
    props: { startup, location: '/', accountContext: { http, token: 'old' }, workbenchTheme },
    attachTo: document.body,
  });
  try {
    expect(load).toHaveBeenCalledWith(key);
    const oldRestore = resolveOldRestore;
    const nextStartup = {
      ...startup,
      session: { currentUser: { ...startup.session.currentUser, userId: 'new-user' } },
    };
    await wrapper.setProps({ startup: nextStartup, accountContext: { http, token: 'new' } });
    resolveOldRestore(JSON.stringify('retired-on-account'));
    await flushPromises();
    expect(workbenchTheme.activeSkin.id).toBe(steel.id);
    expect(userPreferences.get(key, '')).toBe(steel.id);
    oldRestore(JSON.stringify(ocean.id));
    await flushPromises();
    expect(workbenchTheme.activeSkin.id).toBe(steel.id);
    expect(userPreferences.get(key, '')).toBe(steel.id);

    await wrapper.setProps({
      startup: { ...nextStartup, session: { ...nextStartup.session } },
      accountContext: { http, token: 'third' },
    });
    resolveOldRestore(JSON.stringify(ocean.id));
    await flushPromises();
    expect(workbenchTheme.activeSkin.id).toBe(ocean.id);
    expect(userPreferences.get(key, '')).toBe(ocean.id);

    const menu = wrapper
      .findAllComponents(UiDropdown)
      .find((part) => part.props('items').some((item) => item.key === 'themeSkin'))!;
    menu.vm.$emit('select', 'themeSkin');
    await flushPromises();
    document.querySelector<HTMLButtonElement>('[data-skin-id="product-steel"]')!.click();
    expect(workbenchTheme.activeSkin.id).toBe(steel.id);
    await flushPromises();
    expect(save).toHaveBeenCalledExactlyOnceWith(key, JSON.stringify(steel.id));
    expect(workbenchTheme.activeSkin.id).toBe(ocean.id);
    expect(userPreferences.get(key, '')).toBe(ocean.id);
    expect(document.querySelector('[data-skin-id="product-ocean"]')?.getAttribute('aria-checked')).toBe(
      'true',
    );
    expect(document.querySelector('.theme-skin-preferences [role="alert"]')?.textContent).toContain(
      '皮肤保存失败',
    );
    expect(wrapper.emitted('update:skinId')).toBeUndefined();
  } finally {
    wrapper.unmount();
  }
});

const configuredCatalog = {
  defaultSkinId: ocean.id,
  allowedSkinIds: [ocean.id, steel.id],
  overrides: { [ocean.id]: { primary: '#74CE9C', accent: '#FFB668' } },
};
function tenantStartup(tenantId: string, workbenchThemePolicy?: typeof configuredCatalog) {
  return {
    ...startup,
    session: {
      currentUser: { ...startup.session.currentUser, tenantId, system: false },
      workbenchThemePolicy,
    },
  };
}

it('keeps local-only tenant choices across remounts and separate from other tenants and unconfigured hosts', async () => {
  await userPreferences.set(key, steel.id);
  const mountTenant = (tenantId: string) => {
    const workbenchTheme = createWorkbenchTheme(catalog);
    const wrapper = mount(AppWorkbenchShell, {
      props: {
        startup: tenantStartup(tenantId, configuredCatalog),
        location: '/',
        accountContext: { http, preferencePersistence: 'local' },
        workbenchTheme,
      },
      attachTo: document.body,
    });
    return { wrapper, workbenchTheme };
  };
  const first = mountTenant('tenant_a');
  try {
    expect(first.workbenchTheme.activeSkin.id).toBe(ocean.id);
    const menu = first.wrapper
      .findAllComponents(UiDropdown)
      .find((part) => part.props('items').some((item) => item.key === 'themeSkin'))!;
    menu.vm.$emit('select', 'themeSkin');
    await flushPromises();
    document.querySelector<HTMLButtonElement>('[data-skin-id="product-steel"]')!.click();
    expect(first.workbenchTheme.activeSkin.id).toBe(steel.id);
  } finally {
    first.wrapper.unmount();
  }

  const restored = mountTenant('tenant_a');
  try {
    expect(restored.workbenchTheme.activeSkin.id).toBe(steel.id);
    await restored.wrapper.setProps({ startup: tenantStartup('tenant_b', configuredCatalog) });
    expect(restored.workbenchTheme.activeSkin.id).toBe(ocean.id);
    await restored.wrapper.setProps({ startup: tenantStartup('tenant_b') });
    expect(restored.workbenchTheme.activeSkin.id).toBe(steel.id);
    await restored.wrapper.setProps({ startup: tenantStartup('tenant_a', configuredCatalog) });
    expect(restored.workbenchTheme.activeSkin.id).toBe(steel.id);
  } finally {
    restored.wrapper.unmount();
    await userPreferences.remove(`${key}:${JSON.stringify(['tenant_a', 'tester'])}`);
  }
});

it('filters obsolete account preferences and ignores late reads and revoked pending saves', async () => {
  const workbenchTheme = createWorkbenchTheme(catalog);
  const loads: Array<(value: string) => void> = [];
  const saveDeferred: Array<() => void> = [];
  const save = vi.fn(() => new Promise<void>((resolve) => saveDeferred.push(resolve)));
  configureUserPreferenceBackend({
    load: () => new Promise<string>((resolve) => loads.push(resolve)),
    save,
    remove: vi.fn(),
  });
  const wrapper = mount(AppWorkbenchShell, {
    props: {
      startup: tenantStartup('tenant_a', configuredCatalog),
      location: '/',
      accountContext: { http, token: 'a' },
      workbenchTheme,
    },
    attachTo: document.body,
  });
  try {
    expect(workbenchTheme.activeSkin.theme.theme.base).toBe('#74CE9C');
    await wrapper.setProps({
      startup: tenantStartup('tenant_b', configuredCatalog),
      accountContext: { http, token: 'b' },
    });
    const resolveB = loads.at(-1)!;
    resolveB(JSON.stringify('retired'));
    await flushPromises();
    expect(workbenchTheme.activeSkin.id).toBe(ocean.id);
    loads[0](JSON.stringify(steel.id));
    await flushPromises();
    expect(workbenchTheme.activeSkin.id).toBe(ocean.id);
    expect(userPreferences.get(key, null)).toBeNull();

    const menu = wrapper
      .findAllComponents(UiDropdown)
      .find((part) => part.props('items').some((item) => item.key === 'themeSkin'))!;
    menu.vm.$emit('select', 'themeSkin');
    await flushPromises();
    document.querySelector<HTMLButtonElement>('[data-skin-id="product-steel"]')!.click();
    expect(workbenchTheme.activeSkin.id).toBe(steel.id);
    await wrapper.setProps({
      startup: tenantStartup('tenant_b', { ...configuredCatalog, allowedSkinIds: [ocean.id] }),
    });
    expect(workbenchTheme.activeSkin.id).toBe(ocean.id);
    expect(document.querySelector('[data-skin-id="product-steel"]')).toBeNull();

    saveDeferred[0]();
    await flushPromises();
    expect(workbenchTheme.activeSkin.id).toBe(ocean.id);
    expect(userPreferences.get(key, null)).toBeNull();
    expect(save).toHaveBeenCalledExactlyOnceWith(key, JSON.stringify(steel.id));

    await wrapper.setProps({
      startup: tenantStartup('tenant_b', { ...configuredCatalog, allowedSkinIds: ['retired'] }),
    });
    expect(workbenchTheme.unavailablePolicy).toBe(true);
    expect(workbenchTheme.skins.map((skin) => skin.id)).toEqual([ocean.id, steel.id]);
    expect(workbenchTheme.activeSkin.id).toBe(steel.id);
    expect(document.querySelector('.theme-skin-preferences [role="status"]')?.textContent).toContain('下架');
  } finally {
    wrapper.unmount();
  }
});
