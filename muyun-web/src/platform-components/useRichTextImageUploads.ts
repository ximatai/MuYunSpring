import { Node, type Editor, type JSONContent } from '@tiptap/core';
import { closeHistory } from '@tiptap/pm/history';
import { VueNodeViewRenderer } from '@tiptap/vue-3';
import { reactive, ref } from 'vue';
import { createUuid } from '@muyun/web-core';
import RichTextImageNode from './RichTextImageNode.vue';
import { isRichTextImageId, richTextImageLimit, richTextImageTypes } from './richTextDocument';
import type { RichTextImageTransfer } from './richTextImageTransfer';

interface RichTextImageUploadOptions {
  editor(): Editor | undefined;
  transfer(): RichTextImageTransfer | undefined;
  disabled(): boolean;
  onUnsettled(unsettled: boolean): void;
  translate(key: string, fallback: string): string;
}

/** Pending nodes live in the editor document so its transactions map their insertion positions. */
export function useRichTextImageUploads(options: RichTextImageUploadOptions) {
  const feedback = ref('');
  const uploads = reactive(new Map<string, { file: File; work?: AbortController }>());
  // Keep only the latest deleted uploads for this editor's undo history.
  const removed = new Set<string>();
  const extension = Node.create({
    name: 'inlineImage',
    group: 'inline',
    inline: true,
    atom: true,
    selectable: true,
    addOptions: () => ({
      uploading: (id: string) => Boolean(uploads.get(id)?.work),
      canRetry: (id: string) => uploads.has(id),
      retry: (id: string) => void upload(id),
      reader: () => options.transfer()?.read,
    }),
    addAttributes: () => ({
      fileId: { default: null, rendered: false },
      uploadId: { default: null, rendered: false },
    }),
    renderHTML: () => ['span', '[图片]'],
    renderText: () => '[图片]',
    addNodeView: () => VueNodeViewRenderer(RichTextImageNode),
  });

  function update(editor: Editor) {
    const active = new Set<string>();
    editor.state.doc.descendants((node) => {
      if (node.type.name === 'inlineImage' && node.attrs.uploadId) active.add(node.attrs.uploadId);
    });
    for (const [id, entry] of uploads) {
      if (active.has(id)) {
        removed.delete(id);
      } else if (!removed.has(id)) {
        entry.work?.abort();
        entry.work = undefined;
        removed.add(id);
      }
    }
    while (removed.size > richTextImageLimit) {
      const oldest = removed.values().next().value!;
      removed.delete(oldest);
      uploads.delete(oldest);
    }
    options.onUnsettled(active.size > 0);
  }

  function reset() {
    for (const entry of uploads.values()) entry.work?.abort();
    uploads.clear();
    removed.clear();
    feedback.value = '';
    options.onUnsettled(false);
  }

  function insert(files: File[]) {
    const editor = options.editor();
    if (!editor || !options.transfer() || options.disabled() || !files.length) return;
    feedback.value = '';
    let count = 0;
    editor.state.doc.descendants((node, pos) => {
      if (
        node.type.name === 'inlineImage' &&
        (pos < editor.state.selection.from || pos >= editor.state.selection.to)
      )
        count += 1;
    });
    const additions: JSONContent[] = [];
    for (const file of files) {
      if (!richTextImageTypes.includes(file.type) || file.size < 1 || file.size > 5 * 1024 * 1024) {
        feedback.value = options.translate(
          'image-type-size',
          '请选择不超过 5 MiB 的 PNG、JPEG、GIF 或 WebP 图片。',
        );
        continue;
      }
      if (count + additions.length >= richTextImageLimit) {
        feedback.value = options.translate('image-limit', '正文最多支持 20 张图片。');
        break;
      }
      const uploadId = createUuid();
      uploads.set(uploadId, { file });
      additions.push({ type: 'inlineImage', attrs: { uploadId } });
    }
    if (!additions.length) return;
    const inserted = editor
      .chain()
      .focus()
      .command(({ tr }) => {
        closeHistory(tr);
        return true;
      })
      .insertContent(additions)
      .run();
    if (!inserted) {
      for (const node of additions) uploads.delete(node.attrs?.uploadId);
      return;
    }
    // An immediate deletion needs its own undo step even before the upload settles.
    editor.view.dispatch(closeHistory(editor.state.tr));
    for (const node of additions) void upload(node.attrs?.uploadId);
  }

  async function upload(id: string) {
    const transfer = options.transfer();
    const entry = uploads.get(id);
    if (!transfer || !entry || options.disabled() || entry.work || removed.has(id)) return;
    const work = new AbortController();
    entry.work = work;
    try {
      const fileId = await transfer.upload(entry.file, work.signal);
      const editor = options.editor();
      if (work.signal.aborted || !editor || transfer.key !== options.transfer()?.key) return;
      if (!isRichTextImageId(fileId)) throw new Error('Invalid uploaded image id');
      let position: number | undefined;
      editor.state.doc.descendants((node, pos) => {
        if (node.type.name === 'inlineImage' && node.attrs.uploadId === id) position = pos;
      });
      if (position === undefined) return;
      uploads.delete(id);
      const transaction = editor.state.tr
        .setNodeAttribute(position, 'fileId', fileId)
        .setNodeAttribute(position, 'uploadId', null);
      editor.view.dispatch(transaction.setMeta('addToHistory', false));
    } catch {
      if (entry.work === work) entry.work = undefined;
    }
  }

  return { extension, feedback, insert, reset, update };
}
