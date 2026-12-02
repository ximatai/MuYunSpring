import { mount } from '@vue/test-utils';
import { defineComponent, h } from 'vue';
import { expect, it, vi } from 'vitest';
import { page, userEvent } from 'vitest/browser';
import { createLanguageContext, provideLanguageContext } from '@muyun/web-core';
import UiInput from '@/vue-ui-antdv/components/UiInput.vue';
import UiInputGroup from '@/vue-ui-antdv/components/UiInputGroup.vue';
import UiThemeProvider from '@/vue-ui-antdv/components/UiThemeProvider.vue';
import '@/vue-ui-antdv/styles.css';

it.each([
  { layout: 'standalone', grouped: false, toggleHeight: 36 },
  { layout: 'grouped', grouped: true, toggleHeight: 30 },
])('$layout password toggle stays in bounds and works', async ({ grouped, toggleHeight }) => {
  await page.viewport(375, 650);
  const language = createLanguageContext({ languageTag: 'en' });
  const submit = vi.fn((event: Event) => event.preventDefault());
  const keydown = vi.fn();
  const Fixture = defineComponent({
    setup() {
      provideLanguageContext(language);
      const passwordInput = () =>
        h(UiInput, { type: 'password', visibilityToggle: true, value: 'secret', onKeydown: keydown });
      return () =>
        h(UiThemeProvider, null, {
          default: () =>
            h('form', { onSubmit: submit }, [
              grouped
                ? h(UiInputGroup, null, { default: passwordInput, addon: () => 'Addon' })
                : passwordInput(),
            ]),
        });
    },
  });
  const wrapper = mount(Fixture, { attachTo: document.body });
  try {
    const input = wrapper.get('input').element as HTMLInputElement;
    const button = wrapper.get('button').element as HTMLButtonElement;
    const hitArea = button.getBoundingClientRect();
    const field = wrapper.get('.ant-input-affix-wrapper').element.getBoundingClientRect();
    expect(hitArea.width).toBe(36);
    const boundary = grouped ? wrapper.get('[role="group"]').element.getBoundingClientRect() : field;
    if (grouped) expect(boundary.height).toBe(32);
    expect(hitArea.left).toBeGreaterThanOrEqual(boundary.left);
    expect(hitArea.right).toBeLessThanOrEqual(boundary.right);
    expect(hitArea.top).toBeGreaterThanOrEqual(boundary.top);
    expect(hitArea.bottom).toBeLessThanOrEqual(boundary.bottom);
    expect(hitArea.right).toBeLessThanOrEqual(field.right);
    expect(hitArea.height).toBe(toggleHeight);
    const icon = wrapper.get('button svg').element.getBoundingClientRect();
    expect([icon.width, icon.height]).toEqual([14, 14]);
    expect(getComputedStyle(button).borderTopWidth).toBe('0px');
    expect(getComputedStyle(button).backgroundColor).toBe('rgba(0, 0, 0, 0)');

    await page.elementLocator(input).click();
    input.setSelectionRange(2, 4);
    await page.getByRole('button', { name: 'Show password' }).click();
    expect(input.type).toBe('text');
    expect(document.activeElement).toBe(input);
    expect([input.selectionStart, input.selectionEnd]).toEqual([2, 4]);
    await page.getByRole('button', { name: 'Hide password' }).click();
    await userEvent.keyboard('{Tab}');
    expect(document.activeElement).toBe(button);
    expect(getComputedStyle(button).outlineWidth).toBe('2px');
    expect(button.getAttribute('aria-label')).toBe('Show password');
    keydown.mockClear();
    await userEvent.keyboard('{Enter}');
    expect(input.type).toBe('text');
    expect(document.activeElement).toBe(button);
    expect(button.getAttribute('aria-label')).toBe('Hide password');
    expect(button.title).toBe('Hide password');
    await userEvent.keyboard(' ');
    expect(input.type).toBe('password');
    expect(document.activeElement).toBe(button);
    expect(input.value).toBe('secret');
    expect(submit).not.toHaveBeenCalled();
    expect(keydown).not.toHaveBeenCalled();
    language.setLanguage('zh-CN');
    await expect.poll(() => button.getAttribute('aria-label')).toBe('显示密码');
  } finally {
    wrapper.unmount();
  }
});
