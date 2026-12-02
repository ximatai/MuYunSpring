import { mount } from '@vue/test-utils';
import { defineComponent, h } from 'vue';
import { expect, it, vi } from 'vitest';
import { page, userEvent } from 'vitest/browser';
import { createLanguageContext, provideLanguageContext } from '@muyun/web-core';
import UiInput from '@/vue-ui-antdv/components/UiInput.vue';
import '@/vue-ui-antdv/styles.css';

it('supports Tab, Enter and Space with translated names without submitting or changing the value', async () => {
  await page.viewport(375, 650);
  const language = createLanguageContext({ languageTag: 'en' });
  const submit = vi.fn((event: Event) => event.preventDefault());
  const keydown = vi.fn();
  const Fixture = defineComponent({
    setup() {
      provideLanguageContext(language);
      return () =>
        h('form', { onSubmit: submit }, [
          h(UiInput, { type: 'password', visibilityToggle: true, value: 'secret', onKeydown: keydown }),
        ]);
    },
  });
  const wrapper = mount(Fixture, { attachTo: document.body });
  try {
    const input = wrapper.get('input').element as HTMLInputElement;
    const button = wrapper.get('button').element as HTMLButtonElement;
    const hitArea = button.getBoundingClientRect();
    const field = wrapper.get('.ant-input-affix-wrapper').element.getBoundingClientRect();
    expect(hitArea.width).toBeGreaterThanOrEqual(36);
    expect(hitArea.height).toBeGreaterThanOrEqual(36);
    expect(hitArea.right).toBeLessThanOrEqual(field.right);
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
    expect(button.getAttribute('aria-label')).toBe('Hide password');
    expect(button.title).toBe('Hide password');
    await userEvent.keyboard(' ');
    expect(input.type).toBe('password');
    expect(input.value).toBe('secret');
    expect(submit).not.toHaveBeenCalled();
    expect(keydown).not.toHaveBeenCalled();
    language.setLanguage('zh-CN');
    await expect.poll(() => button.getAttribute('aria-label')).toBe('显示密码');
  } finally {
    wrapper.unmount();
  }
});
