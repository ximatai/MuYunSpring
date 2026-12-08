import { readFileSync } from 'node:fs';
import * as Vue from 'vue';
import { flushPromises, mount } from '@vue/test-utils';
import { expect, it, vi } from 'vitest';

it.each([
  ['ProductThemeWorkbenchExample', 'manufacturing-violet', '#514094', 2],
  ['LegacyThemeConsumer', 'dark-navy', '#5B8CFF', 4],
] as const)('switches themes in the installed consumer %s', async (consumer, id, color, count) => {
  const bundle = process.env.MUYUN_CONSUMER_CONTRACT_BUNDLE;
  if (!bundle) throw new Error('Run through npm run verify:consumer.');
  const sdk = new Function('Vue', `${readFileSync(bundle, 'utf8')}\nreturn MuyunConsumerContract;`)(Vue);
  const storageKey = 'muyun.preference.workbench.theme-skin';
  const wrapper = mount(sdk[consumer], {
    attachTo: document.body,
    props: {
      startup: {
        session: { currentUser: { userId: 'consumer', username: 'consumer', system: true } },
        menus: [],
      },
      location: '/',
      accountContext: { http: { request: vi.fn().mockResolvedValue({}) }, preferencePersistence: 'local' },
    },
  });
  try {
    const menu = wrapper
      .findAllComponents(sdk.UiDropdown)
      .find((part) => part.props('items').some((item: { key: string }) => item.key === 'themeSkin'))!;
    menu.vm.$emit('select', 'themeSkin');
    await flushPromises();
    expect(document.querySelectorAll('[data-skin-id]')).toHaveLength(count);
    document.querySelector<HTMLButtonElement>(`[data-skin-id="${id}"]`)!.click();
    await flushPromises();
    expect(document.documentElement.style.getPropertyValue('--muyun-theme-base')).toBe(color);
    expect(window.localStorage.getItem(storageKey)).toBe(JSON.stringify(id));
  } finally {
    wrapper.unmount();
    window.localStorage.removeItem(storageKey);
  }
});

it('uses a tenant policy with a custom catalog through the installed application shell', async () => {
  const bundle = process.env.MUYUN_CONSUMER_CONTRACT_BUNDLE;
  if (!bundle) throw new Error('Run through npm run verify:consumer.');
  const sdk = new Function('Vue', `${readFileSync(bundle, 'utf8')}\nreturn MuyunConsumerContract;`)(Vue);
  const wrapper = mount(sdk.ProductThemeWorkbenchExample, {
    attachTo: document.body,
    props: {
      startup: {
        session: {
          currentUser: { userId: 'consumer', tenantId: 'tenant_a', system: false },
          workbenchThemePolicy: {
            defaultSkinId: 'manufacturing-violet',
            allowedSkinIds: ['manufacturing-violet'],
            overrides: { 'manufacturing-violet': { primary: '#734294' } },
          },
        },
        menus: [],
      },
      location: '/',
      accountContext: { http: { request: vi.fn().mockResolvedValue({}) }, preferencePersistence: 'local' },
    },
  });
  try {
    const menu = wrapper
      .findAllComponents(sdk.UiDropdown)
      .find((part) => part.props('items').some((item: { key: string }) => item.key === 'themeSkin'))!;
    menu.vm.$emit('select', 'themeSkin');
    await flushPromises();
    const cards = document.querySelectorAll('[data-skin-id]');
    expect(cards).toHaveLength(1);
    expect(cards[0].getAttribute('data-skin-id')).toBe('manufacturing-violet');
    expect(document.documentElement.style.getPropertyValue('--muyun-theme-base')).toBe('#734294');
  } finally {
    wrapper.unmount();
  }
});

it('clears an old tenant from a persistent provider during a token handoff and when the shell unmounts', async () => {
  const bundle = process.env.MUYUN_CONSUMER_CONTRACT_BUNDLE!;
  const sdk = new Function('Vue', `${readFileSync(bundle, 'utf8')}\nreturn MuyunConsumerContract;`)(Vue);
  const account = (token: string) => ({
    token,
    http: { request: vi.fn().mockResolvedValue({}) },
    preferencePersistence: 'local',
  });
  const startup = (tenantId: string, primary: string) => ({
    session: {
      currentUser: { userId: 'consumer', tenantId, system: false },
      workbenchThemePolicy: {
        defaultSkinId: 'light-blue',
        allowedSkinIds: ['light-blue'],
        overrides: { 'light-blue': { primary } },
      },
    },
    menus: [],
  });
  const session = Vue.shallowRef(startup('tenant_a', '#734294'));
  const context = Vue.shallowRef(account('a'));
  const show = Vue.ref(true);
  const theme = sdk.createWorkbenchTheme();
  const wrapper = mount(
    Vue.defineComponent({
      setup: () => () =>
        Vue.h(sdk.UiThemeProvider, { scope: 'global', theme: theme.activeSkin.theme }, () =>
          show.value
            ? Vue.h(sdk.AppWorkbenchShell, {
                startup: session.value,
                accountContext: context.value,
                workbenchTheme: theme,
                location: '/',
              })
            : Vue.h('div', 'Login'),
        ),
    }),
    { attachTo: document.body },
  );
  const base = () => document.documentElement.style.getPropertyValue('--muyun-theme-base');
  try {
    await flushPromises();
    expect(base()).toBe('#734294');
    context.value = account('b');
    await flushPromises();
    expect(base()).toBe('#0062B0');
    session.value = startup('tenant_b', '#19694E');
    await flushPromises();
    expect(base()).toBe('#19694E');
    context.value = account('b-renewed');
    await flushPromises();
    expect(base()).toBe('#0062B0');
    session.value = startup('tenant_b', '#19694E');
    await flushPromises();
    expect(base()).toBe('#19694E');
    show.value = false;
    await flushPromises();
    expect(base()).toBe('#0062B0');
    expect(window.localStorage.getItem('muyun.preference.workbench.theme-skin')).toBeNull();
  } finally {
    wrapper.unmount();
  }
});
