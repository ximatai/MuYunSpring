import { flushPromises, mount } from '@vue/test-utils';
import { expect, it } from 'vitest';
import UiIconPicker from '@/vue-ui-antdv/components/UiIconPicker.vue';

it('filters icon tiles by name and ID and returns focus when dismissed or selected', async () => {
  const wrapper = mount(UiIconPicker, {
    attachTo: document.body,
    props: {
      modelValue: null,
      label: '图标',
      defaultOption: { name: 'safety', label: '使用来源默认图标' },
      options: [
        { name: 'mail', label: '信封' },
        { name: 'announcement', label: '公告' },
      ],
    },
  });
  const trigger = wrapper.get('button[aria-expanded]');
  try {
    expect(trigger.find('svg.lucide-hard-hat').exists()).toBe(true);
    await trigger.trigger('click');
    await flushPromises();
    const search = wrapper.get('input[aria-label="搜索图标"]');
    expect(document.activeElement).toBe(search.element);
    const mail = wrapper.get('button[aria-label="信封"]');
    expect(mail.text()).toBe('');
    expect(mail.find('svg[data-icon="mail"]').exists()).toBe(true);

    await search.setValue('公告');
    expect(wrapper.find('button[aria-label="信封"]').exists()).toBe(false);
    await search.setValue('MAIL');
    expect(wrapper.find('button[aria-label="信封"]').exists()).toBe(true);
    expect(wrapper.find('button[aria-label="公告"]').exists()).toBe(false);
    await search.trigger('keydown', { key: 'Escape' });
    expect(trigger.attributes('aria-expanded')).toBe('false');
    expect(document.activeElement).toBe(trigger.element);

    await trigger.trigger('click');
    await wrapper.get('button[aria-label="信封"]').trigger('click');
    expect(wrapper.emitted('update:modelValue')).toEqual([['mail']]);
    expect(document.activeElement).toBe(trigger.element);
    await wrapper.setProps({ modelValue: 'mail' });
    await trigger.trigger('click');
    expect(wrapper.get('button[aria-label="信封"]').attributes('aria-pressed')).toBe('true');
    const defaultOption = wrapper.get('button[aria-label="使用来源默认图标"]');
    expect(defaultOption.attributes('aria-pressed')).toBe('false');
    expect(defaultOption.text()).toContain('使用来源默认图标');
    expect(defaultOption.find('svg.lucide-hard-hat').exists()).toBe(true);
    await defaultOption.trigger('click');
    expect(wrapper.emitted('update:modelValue')).toEqual([['mail'], [null]]);
  } finally {
    wrapper.unmount();
  }
});
