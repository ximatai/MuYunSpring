import { mount } from '@vue/test-utils';
import { defineComponent, h, ref } from 'vue';
import { expect, it } from 'vitest';
import { page } from 'vitest/browser';
import RecordFormFields from '@/platform-components/RecordFormFields.vue';
import RecordDetailFields from '@/platform-components/RecordDetailFields.vue';
import type { RecordFormFieldDescriptor } from '@/platform-components/recordFormFieldModel';

it('edits a rich text field through the standard form, then renders the saved document in read-only surfaces', async () => {
  const editable: RecordFormFieldDescriptor = {
    fieldRef: { fieldName: 'body' },
    label: '记录',
    valueType: 'RICH_TEXT',
    fieldControl: { alias: 'rich_text', rendererType: 'RICH_TEXT', valueShape: 'SCALAR' },
  };
  const record = ref<{ body: unknown }>({ body: null });
  const readOnly = ref(false);
  const wrapper = mount(
    defineComponent({
      setup: () => () => {
        const fields = new Map([['body', { ...editable, readOnly: { constant: readOnly.value } }]]);
        return h('main', [
          h(RecordFormFields, {
            fields,
            record: record.value,
            mode: 'edit',
            'onUpdate:field': (name, value) => {
              if (name === 'body') record.value.body = value;
            },
          }),
          h(RecordDetailFields, { fields, record: record.value }),
        ]);
      },
    }),
    { attachTo: document.body },
  );
  try {
    const input = page.getByRole('textbox', { name: '记录' });
    await input.click();
    const clipboardData = new DataTransfer();
    clipboardData.setData('text/html', '<p><strong>Release</strong></p>');
    input
      .element()
      .dispatchEvent(new ClipboardEvent('paste', { clipboardData, bubbles: true, cancelable: true }));
    await expect.poll(() => record.value.body).toContain('"type":"bold"');
    expect(wrapper.get('.record-detail-field strong').text()).toBe('Release');
    readOnly.value = true;
    await expect.element(input).not.toBeInTheDocument();
    expect(wrapper.get('.record-form-field-control .rich-text-content').text()).toBe('Release');
    expect(wrapper.get('.record-detail-field .rich-text-content').text()).toBe('Release');
  } finally {
    wrapper.unmount();
  }
});

it('keeps untouched legacy TEXT when editing another field and emits v1 after a rich-text edit', async () => {
  const legacyBody = '<b>旧备注</b>\n第二行';
  const fields = new Map<string, RecordFormFieldDescriptor>([
    ['title', { fieldRef: { fieldName: 'title' }, label: '主题', valueType: 'STRING' }],
    [
      'body',
      {
        fieldRef: { fieldName: 'body' },
        label: '记录',
        valueType: 'TEXT',
        fieldControl: { alias: 'rich_text', rendererType: 'RICH_TEXT', valueShape: 'SCALAR' },
      },
    ],
  ]);
  const record = ref<Record<string, unknown>>({ title: '初始主题', body: legacyBody });
  const valid = ref(false);
  const changes: string[] = [];
  const wrapper = mount(
    defineComponent({
      setup: () => () =>
        h(RecordFormFields, {
          fields,
          record: record.value,
          mode: 'edit',
          'onValidity-change': (result: { valid: boolean }) => (valid.value = result.valid),
          'onUpdate:field': (name, value) => {
            changes.push(name);
            record.value[name] = value;
          },
        }),
    }),
    { attachTo: document.body },
  );
  try {
    const input = page.getByRole('textbox', { name: '记录' });
    await expect.element(input).toBeInTheDocument();
    expect(input.element().querySelector('b')).toBeNull();
    expect(input.element().textContent).toContain('<b>旧备注</b>');
    await page.getByRole('textbox', { name: '主题' }).fill('已改主题');
    await expect.poll(() => valid.value).toBe(true);
    expect(record.value).toEqual({ title: '已改主题', body: legacyBody });
    expect(changes).toEqual(['title']);

    await input.click();
    const clipboardData = new DataTransfer();
    clipboardData.setData('text/html', '<em>新增</em>');
    input
      .element()
      .dispatchEvent(new ClipboardEvent('paste', { clipboardData, bubbles: true, cancelable: true }));
    await expect.poll(() => record.value.body).toContain('"type":"italic"');
    expect(record.value.body).toContain('<b>旧备注</b>');
    expect(changes).toEqual(['title', 'body']);
    expect(valid.value).toBe(true);
  } finally {
    wrapper.unmount();
  }
});
