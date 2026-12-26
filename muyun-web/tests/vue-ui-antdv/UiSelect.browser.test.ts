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

it('wraps actions in a narrow selected tag without collapsing the name or losing its remove control', async () => {
  const wrapper = mount(UiSelect, {
    props: { mode: 'multiple', value: ['reader'], options: [{ value: 'reader', label: '合同查阅员' }] },
    slots: {
      selectedLabel: ({ label }) => [
        h('button', { style: 'width:78px;min-width:0;overflow-wrap:anywhere' }, String(label)),
        h('button', { style: 'width:174px;white-space:nowrap' }, '长期有效 · 设置期限和事由'),
      ],
    },
    attachTo: document.body,
  });
  try {
    const tag = wrapper.get('.ui-select-tag').element as HTMLElement;
    tag.style.width = '225px';
    const [role, action] = tag.querySelectorAll('button');
    const remove = tag.querySelector('.ant-tag-close-icon')!;
    expect(role!.getBoundingClientRect().width).toBeGreaterThanOrEqual(77);
    expect(action!.getBoundingClientRect().top).toBeGreaterThanOrEqual(role!.getBoundingClientRect().bottom);
    expect(remove.getBoundingClientRect().right).toBeLessThanOrEqual(tag.getBoundingClientRect().right + 1);
    expect(tag.scrollWidth).toBeLessThanOrEqual(tag.clientWidth + 1);
  } finally {
    wrapper.unmount();
  }
});
