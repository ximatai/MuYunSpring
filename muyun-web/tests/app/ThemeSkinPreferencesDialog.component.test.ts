import { saveThemeSkinPreference } from '@/app/themeSkinPreference';
import type { UserPreferenceStore } from '@muyun/web-core';
import { vi } from 'vitest';
import { defineComponent, h, nextTick } from 'vue';
import { createLanguageContext, provideLanguageContext } from '@muyun/web-core';
import { mount } from '@vue/test-utils';
import { describe, expect, it } from 'vitest';
import ThemeSkinPreferencesDialog from '@/app/BuiltinThemeSkinPreferencesDialog.vue';
import { uiThemeSkins, type UiThemeSkinId } from '@/vue-ui-antdv/theme';

describe('ThemeSkinPreferencesDialog', () => {
  it('shows every built-in skin and emits the selected stable ID', async () => {
    const wrapper = mount(ThemeSkinPreferencesDialog, {
      props: { open: true, skins: uiThemeSkins, activeSkinId: 'light-blue' },
      global: { stubs: { UiModal: { template: '<div><slot /></div>' } } },
    });

    const cards = wrapper.findAll('[role="radio"]');
    expect(cards).toHaveLength(4);
    expect(cards[0].attributes('aria-checked')).toBe('true');

    await cards[2].trigger('click');
    expect(wrapper.emitted('select')).toEqual([['dark-navy']]);
  });

  it('uses roving tab focus and selects the adjacent skin with an arrow key', async () => {
    const wrapper = mount(ThemeSkinPreferencesDialog, {
      attachTo: document.body,
      props: { open: true, skins: uiThemeSkins, activeSkinId: 'light-blue' },
      global: { stubs: { UiModal: { template: '<div><slot /></div>' } } },
    });
    const cards = wrapper.findAll<HTMLElement>('[role="radio"]');

    expect(cards.map((card) => card.attributes('tabindex'))).toEqual(['0', '-1', '-1', '-1']);
    await cards[0].trigger('keydown', { key: 'ArrowRight' });

    expect(wrapper.emitted('select')).toEqual([['light-amber']]);
    expect(document.activeElement).toBe(cards[1].element);
    wrapper.unmount();
  });
});

it('uses the consumer language for skin labels without changing selection, IDs or theme facts', async () => {
  const language = createLanguageContext({ languageTag: 'en' });
  const original = JSON.stringify(uiThemeSkins);
  const select = vi.fn<(id: UiThemeSkinId) => void>();
  const Host = defineComponent({
    setup() {
      provideLanguageContext(language);
      return () =>
        h(ThemeSkinPreferencesDialog, {
          open: true,
          skins: uiThemeSkins,
          activeSkinId: 'light-blue',
          onSelect: select,
        });
    },
  });
  const wrapper = mount(Host, { global: { stubs: { UiModal: { template: '<div><slot /></div>' } } } });
  try {
    expect(wrapper.text()).toContain('Engineering blue');
    expect(wrapper.text()).not.toContain('工程蓝');
    language.setLanguage('zh-CN');
    await nextTick();
    expect(wrapper.text()).toContain('工程蓝');
    const cards = wrapper.findAll('[role="radio"]');
    expect(cards[0].attributes('aria-checked')).toBe('true');
    await cards[2].trigger('click');
    expect(select).toHaveBeenCalledExactlyOnceWith('dark-navy');
    expect(JSON.stringify(uiThemeSkins)).toBe(original);
  } finally {
    wrapper.unmount();
  }
});

it('renders a persistence failure in its own language and updates it without replaying storage', async () => {
  const language = createLanguageContext({ languageTag: 'en' });
  const writes: Array<{ skin: string; persistence: string }> = [];
  const set = vi.fn(async (_: string, skin: string, options: { persistence: string }) => {
    writes.push({ skin, persistence: options.persistence });
    if (options.persistence === 'backend') throw new Error('private storage failure');
  });
  const result = await saveThemeSkinPreference(
    { set } as unknown as UserPreferenceStore,
    'dark-navy',
    'light-blue',
  );
  expect(result).toEqual({ skinId: 'light-blue', failure: 'save-failed' });
  const Host = defineComponent({
    setup() {
      provideLanguageContext(language);
      return () =>
        h(ThemeSkinPreferencesDialog, {
          open: true,
          skins: uiThemeSkins,
          activeSkinId: result.skinId,
          failure: result.failure,
        });
    },
  });
  const wrapper = mount(Host, { global: { stubs: { UiModal: { template: '<div><slot /></div>' } } } });
  try {
    expect(wrapper.get('[role="alert"]').text()).toBe(
      'Could not save the appearance preference. The previous setting has been restored.',
    );
    language.setLanguage('zh-CN');
    await nextTick();
    expect(wrapper.get('[role="alert"]').text()).toBe('皮肤保存失败，已恢复为之前的设置。');
    expect(wrapper.findAll('[role="radio"]')[0].attributes('aria-checked')).toBe('true');
    expect(writes).toEqual([
      { skin: 'dark-navy', persistence: 'local' },
      { skin: 'dark-navy', persistence: 'backend' },
      { skin: 'light-blue', persistence: 'local' },
    ]);
    expect(set).toHaveBeenCalledTimes(3);
    expect(wrapper.text()).not.toContain('private storage failure');
  } finally {
    wrapper.unmount();
  }
});
