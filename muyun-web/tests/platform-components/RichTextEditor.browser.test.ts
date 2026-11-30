import { mount } from '@vue/test-utils';
import { defineComponent, h, ref } from 'vue';
import { expect, it } from 'vitest';
import { page, userEvent } from 'vitest/browser';
import RichTextEditor from '@/platform-components/RichTextEditor.vue';
import RichTextContent from '@/platform-components/RichTextContent.vue';
import { richTextDocumentFormat } from '@/platform-components/richTextDocument';

it('pastes office text as a limited document, renders its lists and marks, and preserves literal legacy text', async () => {
  const value = ref('');
  const wrapper = mount(
    defineComponent({
      setup: () => () =>
        h('section', [
          h(RichTextEditor, {
            label: '正文',
            value: value.value,
            'onUpdate:value': (next: string) => (value.value = next),
          }),
          value.value &&
            h(RichTextContent, { body: value.value, bodyFormat: richTextDocumentFormat(value.value) }),
          h(RichTextContent, { body: '<b>旧信</b>' }),
        ]),
    }),
    { attachTo: document.body },
  );
  try {
    const textbox = page.getByRole('textbox', { name: '正文' });
    await textbox.click();
    const clipboardData = new DataTransfer();
    clipboardData.setData(
      'text/html',
      '<ol start="3"><li><p><b>交接</b>：<i>核对数据</i><a href="https://example.org">记录</a></p></li></ol>',
    );
    textbox
      .element()
      .dispatchEvent(new ClipboardEvent('paste', { clipboardData, bubbles: true, cancelable: true }));
    await expect.poll(() => wrapper.find('.rich-text-content ol[start="3"] strong').text()).toBe('交接');
    expect(wrapper.get('.rich-text-content em').text()).toBe('核对数据');
    expect(wrapper.get('.rich-text-content a').attributes('href')).toBe('https://example.org');
    expect(wrapper.text()).toContain('<b>旧信</b>');
    expect(value.value).toContain('href');
    await page.getByRole('button', { name: /撤\s*销/ }).click();
    await expect.poll(() => value.value).toBe('');
    await page.getByRole('button', { name: /重\s*做/ }).click();
    await expect.poll(() => value.value).toContain('交接');
  } finally {
    wrapper.unmount();
  }
});

it('keeps pasted images at their mapped positions, retries in place, and cancels on draft change', async () => {
  const value = ref('前后');
  const draft = ref('first');
  const pending: Array<{ resolve: (id: string) => void; reject: () => void; signal: AbortSignal }> = [];
  const wrapper = mount(
    defineComponent({
      setup: () => () =>
        h(RichTextEditor, {
          label: '正文',
          value: value.value,
          images: {
            key: draft.value,
            upload: (_file: File, signal: AbortSignal) =>
              new Promise<string>((resolve, reject) => pending.push({ resolve, reject, signal })),
          },
          'onUpdate:value': (next: string) => (value.value = next),
        }),
    }),
    { attachTo: document.body },
  );
  const textbox = page.getByRole('textbox', { name: '正文' });
  const paste = (count: number) => {
    const clipboardData = new DataTransfer();
    for (let index = 0; index < count; index++) {
      clipboardData.items.add(new File(['fixture'], `image-${index}.png`, { type: 'image/png' }));
    }
    textbox
      .element()
      .dispatchEvent(new ClipboardEvent('paste', { clipboardData, bubbles: true, cancelable: true }));
  };
  try {
    await textbox.click();
    await userEvent.keyboard('{End}');
    await userEvent.keyboard('{ArrowLeft}');
    paste(2);
    await expect.poll(() => pending.length).toBe(2);
    expect(wrapper.findAll('.rich-text-image-node')).toHaveLength(2);
    await userEvent.keyboard('{End}');
    await userEvent.keyboard('!');
    pending[1]!.resolve('second_id');
    pending[0]!.reject();
    await page.getByRole('button', { name: '重试' }).click();
    await expect.poll(() => pending.length).toBe(3);
    pending[2]!.resolve('first_id');
    await expect
      .poll(() => {
        const nodes = JSON.parse(value.value).content[0].content;
        return nodes.map(
          (node: { text?: string; attrs?: { fileId: string } }) => node.text ?? node.attrs?.fileId,
        );
      })
      .toEqual(['前', 'first_id', 'second_id', '后!']);
    expect(value.value).not.toContain('uploadId');
    paste(1);
    await expect.poll(() => pending.length).toBe(4);
    value.value = '另一份草稿';
    draft.value = 'second';
    await expect.poll(() => pending[3]!.signal.aborted).toBe(true);
    pending[3]!.resolve('stale_id');
    await expect.element(textbox).toHaveTextContent('另一份草稿');
    expect(value.value).toBe('另一份草稿');
  } finally {
    wrapper.unmount();
  }
});

it('adds, edits and removes a safe link on the selected heading text', async () => {
  const value = ref('');
  const wrapper = mount(
    defineComponent({
      setup: () => () =>
        h(RichTextEditor, {
          label: '正文',
          value: value.value,
          'onUpdate:value': (next: string) => (value.value = next),
        }),
    }),
    { attachTo: document.body },
  );
  const textbox = page.getByRole('textbox', { name: '正文' });
  const editLink = page.getByRole('button', { name: '编辑链接' });
  const address = page.getByRole('textbox', { name: '链接地址' });
  const apply = page.getByRole('button', { name: /应\s*用/ });
  try {
    await textbox.click();
    await page.getByRole('combobox', { name: '段落样式' }).selectOptions('h2');
    await userEvent.keyboard('Guide');
    await userEvent.keyboard('{Shift>}{ArrowLeft}{ArrowLeft}{ArrowLeft}{ArrowLeft}{ArrowLeft}{/Shift}');
    await editLink.click();
    await address.fill('javascript:alert(1)');
    await apply.click();
    await expect.element(page.getByRole('alert')).toHaveTextContent('请输入有效的 HTTP 或 HTTPS 链接');
    await address.fill('https://example.org/guide');
    await apply.click();
    await expect.poll(() => wrapper.find('h2 a').exists()).toBe(true);
    expect(wrapper.get('h2 a').text()).toBe('Guide');
    await wrapper.get('h2 a').trigger('click');
    await editLink.click();
    await expect.element(address).toHaveValue('https://example.org/guide');
    await address.fill('https://example.org/revised');
    await apply.click();
    await expect.poll(() => wrapper.get('h2 a').attributes('href')).toBe('https://example.org/revised');
    await editLink.click();
    await page.getByRole('button', { name: /取消链接/ }).click();
    expect(wrapper.find('h2 a').exists()).toBe(false);
    expect(wrapper.get('h2').text()).toBe('Guide');
  } finally {
    wrapper.unmount();
  }
});

it('retries or removes a pending image restored by undo and only saves settled content', async () => {
  const value = ref('');
  const draft = ref('first');
  const unsettled = ref(false);
  const saves: string[] = [];
  const pending: Array<{ file: File; signal: AbortSignal; resolve: (id: string) => void }> = [];
  const upload = (file: File, signal: AbortSignal) =>
    new Promise<string>((resolve) => pending.push({ file, signal, resolve }));
  const wrapper = mount(
    defineComponent({
      setup: () => () =>
        h('main', [
          h(RichTextEditor, {
            label: '正文',
            value: value.value,
            images: { key: draft.value, upload },
            'onUpdate:value': (next: string) => (value.value = next),
            'onImages-unsettled': (next: boolean) => (unsettled.value = next),
          }),
          h('button', { disabled: unsettled.value, onClick: () => saves.push(value.value) }, '保存正文'),
        ]),
    }),
    { attachTo: document.body },
  );
  const textbox = page.getByRole('textbox', { name: '正文' });
  const save = page.getByRole('button', { name: '保存正文' });
  const remove = page.getByRole('button', { name: '移除图片' });
  const undo = page.getByRole('button', { name: /撤\s*销/ });
  function pasteImage() {
    const clipboardData = new DataTransfer();
    clipboardData.items.add(new File(['fixture'], 'chart.png', { type: 'image/png' }));
    textbox.element().dispatchEvent(new ClipboardEvent('paste', { clipboardData, bubbles: true }));
  }
  try {
    await textbox.fill('正文');
    pasteImage();
    await expect.element(save).toBeDisabled();
    await remove.click();
    await expect.element(save).toBeEnabled();
    expect(pending[0]!.signal.aborted).toBe(true);
    await undo.click();
    await expect.element(save).toBeDisabled();
    await page.getByRole('button', { name: '重试' }).click();
    expect(pending[1]!.file).toBe(pending[0]!.file);
    pending[0]!.resolve('stale');
    pending[1]!.resolve('bound_image');
    await expect.element(save).toBeEnabled();
    await save.click();
    expect(saves[0]).toContain('bound_image');
    expect(saves[0]).not.toMatch(/stale|uploadId/);

    await textbox.click();
    pasteImage();
    await remove.click();
    await undo.click();
    await expect.element(save).toBeDisabled();
    await remove.click();
    await save.click();
    expect(pending[2]!.signal.aborted).toBe(true);
    expect(saves[1]).toBe(saves[0]);

    draft.value = 'second';
    value.value = '';
    await expect.element(undo).toBeDisabled();
    await textbox.click();
    await userEvent.keyboard('ab');
    await undo.click();
    expect(value.value).toBe('');
    await textbox.click();
    await userEvent.keyboard('cd');
    pasteImage();
    await expect.element(save).toBeDisabled();
    pending[3]!.resolve('new_draft_image');
    await expect.element(save).toBeEnabled();
    await undo.click();
    await expect.poll(() => value.value).not.toContain('new_draft_image');
    expect(value.value).toContain('cd');
    await page.getByRole('button', { name: /重\s*做/ }).click();
    await expect.poll(() => value.value).toContain('new_draft_image');
    await expect.element(save).toBeEnabled();
  } finally {
    wrapper.unmount();
  }
});
