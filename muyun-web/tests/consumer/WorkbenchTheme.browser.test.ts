import { mount } from '@vue/test-utils';
import { Button as AntButton, ConfigProvider as AntConfigProvider } from 'ant-design-vue';
import { defineComponent, h } from 'vue';
import { expect, it, vi } from 'vitest';
import { page } from 'vitest/browser';
import { createWorkbenchTheme } from '@/app/workbenchTheme';
import AppWorkbenchShell from '@/consumer/AppWorkbenchShell.vue';
import { UiLanguageProvider, UiThemeProvider, uiThemeSkinById } from '@/vue-ui-antdv';
import { createLanguageContext, userPreferences, type HttpClient } from '@/web-core';
import '@/vue-ui-antdv/styles.css';
import '@/styles.css';

it('switches a product-only catalog through the account menu and recolors the teleported preferences dialog', async () => {
  const light = {
    ...uiThemeSkinById('light-blue'),
    id: 'product-day',
    titleKey: undefined,
    title: 'Product Day',
  };
  const dark = {
    ...uiThemeSkinById('dark-navy'),
    id: 'product-night',
    titleKey: undefined,
    title: 'Product Night',
  };
  const workbenchTheme = createWorkbenchTheme({ skins: [light, dark], defaultSkinId: light.id });
  const language = createLanguageContext({ languageTag: 'zh-CN' });
  const http: HttpClient = { request: vi.fn().mockResolvedValue({}) };
  const startup = {
    session: {
      currentUser: { userId: 'tester', username: 'tester', system: true },
      tenantBranding: { lightLogo: '/day.svg', darkLogo: '/night.svg' },
    },
    menus: [],
  };
  const host = defineComponent({
    setup: () => () =>
      h(UiLanguageProvider, { context: language }, () => [
        h(
          AntConfigProvider,
          { theme: { token: { colorPrimary: '#503090', colorTextLightSolid: '#FFFFFF' } } },
          () => h(AntButton, { type: 'primary', id: 'independent-ant-action' }, () => 'Independent action'),
        ),
        h(UiThemeProvider, { theme: workbenchTheme.activeSkin.theme, scope: 'global' }, () =>
          h(AppWorkbenchShell, {
            startup,
            location: '/',
            accountContext: { http, preferencePersistence: 'local' },
            workbenchTheme,
          }),
        ),
      ]),
  });
  const wrapper = mount(host, { attachTo: document.body });
  try {
    expect(wrapper.find('img[src="/day.svg"]').exists()).toBe(true);
    await page.getByRole('button', { name: '账号菜单：tester', exact: true }).click();
    await page.getByRole('menuitem', { name: '皮肤切换', exact: true }).click();
    const dialog = page.getByRole('dialog', { name: '偏好设置' });
    await expect.element(dialog).toBeVisible();
    expect(dialog.element().closest('.ui-theme-provider')).toBeNull();
    expect(dialog.getByRole('radio').elements()).toHaveLength(2);
    const panel = dialog.element().querySelector<HTMLElement>('.ant-modal-content')!;
    const primary = dialog.element().querySelector<HTMLElement>('.ant-btn-primary')!;
    const initialPanelColor = getComputedStyle(panel).backgroundColor;

    const night = dialog.getByRole('radio', { name: /Product Night/ });
    await night.click();
    await expect.element(night).toHaveAttribute('aria-checked', 'true');
    expect(workbenchTheme.activeSkin.id).toBe(dark.id);
    expect(wrapper.find('img[src="/night.svg"]').exists()).toBe(true);
    expect(getComputedStyle(panel).getPropertyValue('--muyun-theme-base').trim()).toBe(dark.theme.theme.base);
    await expect.poll(() => getComputedStyle(panel).backgroundColor).not.toBe(initialPanelColor);
    await expect.poll(() => getComputedStyle(primary).backgroundColor).toBe('rgb(91, 140, 255)');
    await expect.poll(() => getComputedStyle(primary).color).toBe('rgb(15, 23, 42)');
    const independent = wrapper.get('#independent-ant-action').element;
    expect(getComputedStyle(independent).color).toBe('rgb(255, 255, 255)');
    expect(createWorkbenchTheme({ skins: [light, dark], defaultSkinId: light.id }).activeSkin.id).toBe(
      dark.id,
    );
  } finally {
    wrapper.unmount();
    await userPreferences.remove('workbench.theme-skin');
  }
});
