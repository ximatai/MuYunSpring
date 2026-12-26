import { h } from 'vue';
import { mount } from '@vue/test-utils';
import { expect, it } from 'vitest';
import { page } from 'vitest/browser';
import UiSelect from '@/vue-ui-antdv/components/UiSelect.vue';
import 'ant-design-vue/dist/reset.css';

it.each([true, false])(
  'searches visible labels locally and preserves remote candidates (filterOption=%s)',
  async (filterOption) => {
    const wrapper = mount(UiSelect, {
      props: {
        options: [
          { value: 'quantity', label: '数量' },
          { value: 'subject', label: '主题' },
        ],
        showSearch: true,
        filterOption,
        ariaLabel: '试算来源',
      },
      attachTo: document.body,
    });
    try {
      const input = page.getByRole('combobox');
      await input.fill('数量');
      await expect.element(page.getByText('数量', { exact: true })).toBeVisible();
      if (filterOption) {
        await expect.element(page.getByText('主题', { exact: true })).not.toBeInTheDocument();
      } else {
        await expect.element(page.getByText('主题', { exact: true })).toBeVisible();
      }
      expect(wrapper.emitted('search')).toContainEqual(['数量']);
    } finally {
      wrapper.unmount();
    }
  },
);

it('keeps custom selected labels interactive without opening the popup or losing tag removal', async () => {
  let opens = 0;
  const wrapper = mount(UiSelect, {
    props: {
      options: [{ value: 'r1', label: '经理' }],
      value: ['r1'],
      mode: 'multiple',
      ariaLabel: '选择角色',
    },
    slots: {
      selectedLabel: ({ value, label }) =>
        h(
          'button',
          {
            onClick: () => {
              if (value === 'r1') opens++;
            },
          },
          String(label),
        ),
    },
    attachTo: document.body,
  });
  try {
    await page.getByRole('button', { name: '经理' }).click();
    expect(opens).toBe(1);
    expect(wrapper.emitted('update:value')).toBeUndefined();
    await expect.element(page.getByRole('listbox')).not.toBeInTheDocument();
    await page.getByRole('img', { name: 'close' }).first().click();
    expect(wrapper.emitted('update:value')).toEqual([[[]]]);
  } finally {
    wrapper.unmount();
  }
});
