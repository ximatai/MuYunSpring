import { readFileSync } from 'node:fs';
import { join } from 'node:path';
import { mount } from '@vue/test-utils';
import * as Vue from 'vue';
import { expect, it, vi } from 'vitest';

it('renders legacy text and opens the editor and rich preview from the installed root entry', async () => {
  const bundle = process.env.MUYUN_CONSUMER_CONTRACT_BUNDLE;
  if (!bundle) throw new Error('Run through npm run verify:consumer.');
  const sdk = new Function('Vue', `${readFileSync(bundle, 'utf8')}\nreturn MuyunConsumerContract;`)(Vue);
  const body = JSON.stringify({
    type: 'doc',
    content: [
      { type: 'paragraph', content: [{ type: 'text', text: 'Rich draft', marks: [{ type: 'bold' }] }] },
    ],
  });
  const editing = Vue.ref(false);
  const wrapper = mount(
    Vue.defineComponent({
      setup: () => () =>
        Vue.h('section', [
          Vue.h(sdk.RichTextContent, { body: '<b>Legacy text</b>' }),
          editing.value
            ? Vue.h(sdk.RichTextEditor, { label: 'Edit message', value: body })
            : Vue.h('button', { onClick: () => (editing.value = true) }, 'Edit'),
          editing.value && Vue.h(sdk.RichTextContent, { body, bodyFormat: sdk.richTextFormat }),
        ]),
    }),
  );
  try {
    expect(wrapper.get('p').text()).toBe('<b>Legacy text</b>');
    expect(wrapper.find('b').exists()).toBe(false);
    expect(wrapper.find('[role="textbox"]').exists()).toBe(false);
    await wrapper.get('button').trigger('click');
    await expect.poll(() => wrapper.find('[role="textbox"] strong').exists()).toBe(true);
    expect(wrapper.get('[role="textbox"]').attributes('aria-label')).toBe('Edit message');
    expect(wrapper.get('[role="textbox"] strong').text()).toBe('Rich draft');
    expect(wrapper.get('.rich-text-content strong').text()).toBe('Rich draft');
  } finally {
    wrapper.unmount();
  }
});

it('opens the packaged image-enabled editor and renders its v2 document from stable references', async () => {
  const bundle = process.env.MUYUN_CONSUMER_CONTRACT_BUNDLE;
  if (!bundle) throw new Error('Run through npm run verify:consumer.');
  const sdk = new Function('Vue', `${readFileSync(bundle, 'utf8')}\nreturn MuyunConsumerContract;`)(Vue);
  expect(typeof sdk.uploadRichTextImage).toBe('function');
  const body = JSON.stringify({
    type: 'doc',
    content: [
      { type: 'heading', attrs: { level: 2 }, content: [{ type: 'text', text: 'Release notes' }] },
      { type: 'paragraph', content: [{ type: 'inlineImage', attrs: { fileId: 'stable_file_id' } }] },
    ],
  });
  const images = { key: 'record-25', upload: async () => 'uploaded_file_id' };
  const wrapper = mount(
    Vue.defineComponent({
      setup: () => () =>
        Vue.h('section', [
          Vue.h(sdk.RichTextEditor, { label: 'Edit release notes', value: body, images }),
          Vue.h(sdk.RichTextContent, { body, bodyFormat: sdk.richTextDocumentFormat(body) }),
        ]),
    }),
  );
  try {
    expect(sdk.richTextDocumentFormat(body)).toBe(sdk.richTextExtendedFormat);
    expect(wrapper.get('.rich-text-content h2').text()).toBe('Release notes');
    expect(wrapper.get('.rich-text-content').text()).toContain('[图片]');
    await expect.poll(() => wrapper.find('input[type="file"]').exists()).toBe(true);
    expect(wrapper.get('input[type="file"]').attributes('accept')).toContain('image/png');
  } finally {
    wrapper.unmount();
  }
});

it('keeps the editor engine beyond the installed consumer entry’s static imports', () => {
  const root = process.env.MUYUN_CONSUMER_PROJECT_ROOT;
  if (!root) throw new Error('Run through npm run verify:consumer.');
  const graph: Record<string, { imports: string[]; dynamicImports: string[]; editorEngine: boolean }> =
    JSON.parse(readFileSync(join(root, 'contract-dist', 'import-graph.json'), 'utf8'));
  const entry = 'consumer-contract.mjs';
  expect(graph[entry]).toBeDefined();

  function engineChunks(includeDynamicImports: boolean) {
    const visited = new Set<string>();
    const pending = [entry];
    const engines: string[] = [];
    for (const file of pending) {
      const chunk = graph[file];
      if (!chunk || visited.has(file)) continue;
      visited.add(file);
      if (chunk.editorEngine) engines.push(file);
      pending.push(...chunk.imports);
      if (includeDynamicImports) pending.push(...chunk.dynamicImports);
    }
    return engines;
  }

  expect(engineChunks(false)).toEqual([]);
  expect(engineChunks(true).length).toBeGreaterThan(0);
});

it('uploads image bytes from the installed host through its authenticated HTTP client', async () => {
  const bundle = process.env.MUYUN_CONSUMER_CONTRACT_BUNDLE;
  if (!bundle) throw new Error('Run through npm run verify:consumer.');
  const sdk = new Function('Vue', `${readFileSync(bundle, 'utf8')}\nreturn MuyunConsumerContract;`)(Vue);
  const fetchImage = vi.fn(
    async () =>
      new Response('{"id":"registered-image"}', {
        headers: { 'Content-Type': 'application/json' },
      }),
  );
  vi.stubGlobal('fetch', fetchImage);
  try {
    const client = sdk.createHttpClient({ baseUrl: 'https://host.example/api', token: 'host-auth' });
    const file = new File([new Uint8Array([1, 2, 3])], 'image.png', { type: 'image/png' });
    const { signal } = new AbortController();
    await expect(
      sdk.uploadRichTextImage(client, '/article/image', file, signal, { draftId: 'draft' }),
    ).resolves.toBe('registered-image');
    expect(fetchImage).toHaveBeenCalledExactlyOnceWith(
      new URL('https://host.example/api/article/image?draftId=draft'),
      expect.objectContaining({
        method: 'POST',
        body: file,
        signal,
        headers: expect.objectContaining({
          Authorization: 'Bearer host-auth',
          'Content-Type': 'application/octet-stream',
        }),
      }),
    );
  } finally {
    vi.unstubAllGlobals();
  }
});
