<script setup lang="ts">
import { computed, nextTick, onMounted, onScopeDispose, ref, shallowRef, watch } from 'vue';
import {
  Bold,
  Italic,
  Underline,
  Strikethrough,
  List,
  ListOrdered,
  ListIndentDecrease,
  ListIndentIncrease,
  Quote,
  Link2,
  RemoveFormatting,
  Undo2,
  Redo2,
  ImagePlus,
} from 'lucide-vue-next';
import { Editor, EditorContent } from '@tiptap/vue-3';
import type { Editor as CoreEditor } from '@tiptap/core';
import StarterKit from '@tiptap/starter-kit';
import { UiButton } from '@muyun/vue-ui-antdv';
import { useLanguageContext } from '@muyun/web-core';
import {
  hasVisibleRichText,
  isRichTextImageId,
  isRichTextLink,
  parseRichText,
  plainTextDocument,
  richTextImageTypes,
  serializeRichText,
} from './richTextDocument';
import { useRichTextImageUploads } from './useRichTextImageUploads';
import type { RichTextImageTransfer } from './richTextImageTransfer';

const props = defineProps<{
  value: string;
  label: string;
  disabled?: boolean;
  required?: boolean;
  invalid?: boolean;
  placeholder?: string;
  autofocus?: boolean;
  images?: RichTextImageTransfer;
}>();
const emit = defineEmits<{
  'update:value': [value: string];
  'images-unsettled': [unsettled: boolean];
}>();
const language = useLanguageContext();
const t = (key: string, text: string) => language.t('platform.rich-text.' + key, text);
const attributes = () => ({
  role: 'textbox',
  'aria-label': props.label,
  'aria-multiline': 'true',
  'aria-required': String(Boolean(props.required)),
  'aria-invalid': String(Boolean(props.invalid)),
  'aria-readonly': String(Boolean(props.disabled)),
  'aria-disabled': String(Boolean(props.disabled)),
});
const editorDocument = (value: string) => parseRichText(value) ?? plainTextDocument(value);
const imageInput = ref<HTMLInputElement>();
let pickerDraftKey: string | undefined;
const editor = shallowRef<Editor>();
const imageUploads = useRichTextImageUploads({
  editor: () => editor.value,
  transfer: () => props.images,
  disabled: () => props.disabled === true,
  onUnsettled: (unsettled) => emit('images-unsettled', unsettled),
  translate: t,
});
const imageFeedback = imageUploads.feedback;

function documentValue(instance: CoreEditor) {
  let hasImage = false;
  instance.state.doc.descendants((node) => {
    if (node.type.name === 'inlineImage' && isRichTextImageId(node.attrs.fileId)) hasImage = true;
  });
  const text = instance.getText({ textSerializers: { inlineImage: () => '' } });
  return hasImage || hasVisibleRichText(text) ? serializeRichText(instance.getJSON()) : '';
}

function updateDraft(instance: CoreEditor) {
  imageUploads.update(instance);
  const value = documentValue(instance);
  if (value !== props.value) emit('update:value', value);
}

function openImagePicker() {
  pickerDraftKey = props.images?.key;
  imageInput.value?.click();
}
function chooseImages(event: Event) {
  const input = event.target as HTMLInputElement;
  const files = Array.from(input.files ?? []);
  input.value = '';
  const selectedInCurrentDraft = pickerDraftKey === undefined || pickerDraftKey === props.images?.key;
  pickerDraftKey = undefined;
  if (selectedInCurrentDraft) imageUploads.insert(files);
}

function buildEditor() {
  return new Editor({
    extensions: [
      imageUploads.extension,
      StarterKit.configure({
        code: false,
        codeBlock: false,
        heading: { levels: [2, 3] },
        horizontalRule: false,
        link: {
          openOnClick: false,
          linkOnPaste: true,
          defaultProtocol: 'https',
          isAllowedUri: isRichTextLink,
        },
        trailingNode: false,
        dropcursor: false,
        gapcursor: false,
      }),
    ],
    content: editorDocument(props.value),
    editable: !props.disabled,
    autofocus: props.autofocus && !props.disabled ? 'end' : false,
    editorProps: {
      attributes: attributes(),
      handlePaste: (_view, event) => {
        if (!props.images || props.disabled) return false;
        const files = Array.from(event.clipboardData?.files ?? []).filter((file) =>
          file.type.startsWith('image/'),
        );
        if (!files.length) return false;
        imageUploads.insert(files);
        return true;
      },
    },
    onTransaction: ({ transaction }) => {
      if (!linkOpen.value || !linkRange || !transaction.docChanged) return;
      linkRange = {
        from: transaction.mapping.map(linkRange.from),
        to: transaction.mapping.map(linkRange.to),
      };
    },
    onUpdate: ({ editor: instance }) => updateDraft(instance),
  });
}
onMounted(() => {
  editor.value = buildEditor();
});
watch(
  () => [props.disabled, props.label, props.required, props.invalid],
  () => {
    editor.value?.setEditable(!props.disabled, false);
    const instance = editor.value;
    if (instance)
      instance.setOptions({ editorProps: { ...instance.options.editorProps, attributes: attributes() } });
  },
);
watch(
  [() => props.value, () => props.images?.key],
  ([value, key], [, previousKey]) => {
    const instance = editor.value;
    if (!instance || (key === previousKey && documentValue(instance) === value)) return;
    imageUploads.reset();
    linkOpen.value = false;
    instance.destroy();
    editor.value = buildEditor();
  },
  { flush: 'pre' },
);
onScopeDispose(() => {
  imageUploads.reset();
  editor.value?.destroy();
});

const blockType = computed(() =>
  editor.value?.isActive('heading', { level: 2 })
    ? 'h2'
    : editor.value?.isActive('heading', { level: 3 })
      ? 'h3'
      : 'p',
);
function changeBlock(event: Event) {
  const block = (event.target as HTMLSelectElement).value;
  const chain = editor.value?.chain().focus();
  if (block === 'h2' || block === 'h3') chain?.setHeading({ level: block === 'h2' ? 2 : 3 }).run();
  else chain?.setParagraph().run();
}

const linkOpen = ref(false);
const linkValue = ref('');
const linkError = ref(false);
const selectedLink = ref(false);
const linkInput = ref<HTMLInputElement>();
let linkRange: { from: number; to: number } | undefined;
function openLink() {
  const instance = editor.value;
  if (!instance || props.disabled) return;
  const { from, to } = instance.state.selection;
  linkRange = { from, to };
  linkValue.value = instance.getAttributes('link').href ?? '';
  selectedLink.value = instance.isActive('link');
  linkError.value = false;
  linkOpen.value = true;
  void nextTick(() => linkInput.value?.focus());
}
function closeLink() {
  linkOpen.value = false;
  editor.value?.commands.focus();
}
function applyLink() {
  const href = linkValue.value.trim();
  if (!isRichTextLink(href)) {
    linkError.value = true;
    return;
  }
  const chain = linkEditingChain();
  if (chain && linkRange?.from === linkRange?.to && !selectedLink.value) {
    chain.insertContent({ type: 'text', text: href, marks: [{ type: 'link', attrs: { href } }] }).run();
  } else {
    chain?.setLink({ href }).run();
  }
  linkOpen.value = false;
}
function linkEditingChain() {
  const chain = editor.value?.chain().focus();
  if (linkRange) chain?.setTextSelection(linkRange);
  return chain?.extendMarkRange('link');
}
function removeLink() {
  linkEditingChain()?.unsetLink().run();
  linkOpen.value = false;
}
function shortcut(event: KeyboardEvent) {
  if (
    event.defaultPrevented ||
    props.disabled ||
    !(event.target instanceof HTMLElement) ||
    !event.target.closest('.tiptap')
  )
    return;
  if (event.key === 'Tab' && editor.value?.isActive('listItem')) {
    const chain = editor.value.chain().focus();
    if ((event.shiftKey ? chain.liftListItem('listItem') : chain.sinkListItem('listItem')).run()) {
      event.preventDefault();
      return;
    }
  }
  if ((event.metaKey || event.ctrlKey) && event.key.toLowerCase() === 'k') {
    event.preventDefault();
    openLink();
  }
}
const tools = computed(() => [
  {
    name: 'bold',
    icon: Bold,
    label: t('bold', '加粗'),
    run: () => editor.value?.chain().focus().toggleBold().run(),
  },
  {
    name: 'italic',
    icon: Italic,
    label: t('italic', '斜体'),
    run: () => editor.value?.chain().focus().toggleItalic().run(),
  },
  {
    name: 'underline',
    icon: Underline,
    label: t('underline', '下划线'),
    run: () => editor.value?.chain().focus().toggleUnderline().run(),
  },
  {
    name: 'strike',
    icon: Strikethrough,
    label: t('strike', '删除线'),
    run: () => editor.value?.chain().focus().toggleStrike().run(),
  },
  {
    name: 'blockquote',
    icon: Quote,
    label: t('quote', '引用'),
    run: () => editor.value?.chain().focus().toggleBlockquote().run(),
  },
  {
    name: 'bulletList',
    icon: List,
    label: t('bullets', '无序列表'),
    run: () => editor.value?.chain().focus().toggleBulletList().run(),
  },
  {
    name: 'orderedList',
    icon: ListOrdered,
    label: t('numbers', '有序列表'),
    run: () => editor.value?.chain().focus().toggleOrderedList().run(),
  },
]);
</script>
<template>
  <div
    class="rich-editor"
    :class="{ 'rich-editor--invalid': invalid, 'rich-editor--disabled': disabled }"
    @keydown="shortcut"
  >
    <div class="rich-tools" role="group" :aria-label="label">
      <select
        :aria-label="t('block-style', '段落样式')"
        :value="blockType"
        :disabled="disabled"
        @change="changeBlock"
      >
        <option value="p">{{ t('paragraph', '段落') }}</option>
        <option value="h2">{{ t('heading-two', '二级标题') }}</option>
        <option value="h3">{{ t('heading-three', '三级标题') }}</option>
      </select>
      <UiButton
        v-for="tool in tools"
        :key="tool.name"
        type="text"
        size="small"
        :disabled="disabled"
        :selected="editor?.isActive(tool.name)"
        :aria-pressed="editor?.isActive(tool.name)"
        :aria-label="tool.label"
        :title="tool.label"
        @mousedown.prevent
        @click="tool.run"
      >
        <component :is="tool.icon" :size="16" aria-hidden="true" />
      </UiButton>
      <UiButton
        type="text"
        size="small"
        :disabled="disabled"
        :selected="editor?.isActive('link')"
        :aria-pressed="editor?.isActive('link')"
        :aria-label="t('link', '编辑链接')"
        :title="t('link', '编辑链接')"
        @mousedown.prevent
        @click="openLink"
      >
        <Link2 :size="16" aria-hidden="true" />
      </UiButton>
      <UiButton
        type="text"
        size="small"
        :disabled="disabled"
        :aria-label="t('clear-format', '清除文字格式')"
        :title="t('clear-format', '清除文字格式')"
        @mousedown.prevent
        @click="editor?.chain().focus().unsetAllMarks().run()"
      >
        <RemoveFormatting :size="16" aria-hidden="true" />
      </UiButton>
      <div class="rich-list-tools" role="group" :aria-label="t('list-indent', '列表缩进')">
        <UiButton
          type="text"
          size="small"
          :disabled="disabled || !editor?.can().sinkListItem('listItem')"
          :aria-label="t('indent', '增加列表缩进')"
          :title="t('indent', '增加列表缩进')"
          @mousedown.prevent
          @click="editor?.chain().focus().sinkListItem('listItem').run()"
        >
          <ListIndentIncrease :size="16" aria-hidden="true" />
        </UiButton>
        <UiButton
          type="text"
          size="small"
          :disabled="disabled || !editor?.can().liftListItem('listItem')"
          :aria-label="t('outdent', '减少列表缩进')"
          :title="t('outdent', '减少列表缩进')"
          @mousedown.prevent
          @click="editor?.chain().focus().liftListItem('listItem').run()"
        >
          <ListIndentDecrease :size="16" aria-hidden="true" />
        </UiButton>
      </div>
      <template v-if="images">
        <UiButton
          type="text"
          size="small"
          :disabled="disabled"
          :aria-label="t('add-image', '插入图片')"
          :title="t('add-image', '插入图片')"
          @mousedown.prevent
          @click="openImagePicker"
        >
          <ImagePlus :size="16" aria-hidden="true" />
        </UiButton>
        <input
          ref="imageInput"
          type="file"
          :accept="richTextImageTypes.join(',')"
          :disabled="disabled"
          multiple
          hidden
          @change="chooseImages"
        />
      </template>
      <span class="rich-tools-divider" aria-hidden="true" />
      <UiButton
        type="text"
        size="small"
        :aria-label="t('undo', '撤销')"
        :title="t('undo', '撤销')"
        :disabled="disabled || !editor?.can().undo()"
        @mousedown.prevent
        @click="editor?.chain().focus().undo().run()"
      >
        <Undo2 :size="16" aria-hidden="true" />
      </UiButton>
      <UiButton
        type="text"
        size="small"
        :aria-label="t('redo', '重做')"
        :title="t('redo', '重做')"
        :disabled="disabled || !editor?.can().redo()"
        @mousedown.prevent
        @click="editor?.chain().focus().redo().run()"
      >
        <Redo2 :size="16" aria-hidden="true" />
      </UiButton>
    </div>
    <div v-if="linkOpen" class="rich-link-tool" @keydown.escape.prevent="closeLink">
      <input
        ref="linkInput"
        v-model="linkValue"
        :aria-label="t('link-address', '链接地址')"
        :aria-invalid="linkError"
        :disabled="disabled"
        placeholder="https://"
        type="url"
        @keydown.enter.prevent="applyLink"
      />
      <UiButton :disabled="disabled" size="small" @click="applyLink">{{ t('apply-link', '应用') }}</UiButton>
      <UiButton v-if="selectedLink" :disabled="disabled" size="small" @click="removeLink">
        {{ t('remove-link', '取消链接') }}
      </UiButton>
      <UiButton size="small" @click="closeLink">{{ t('close-link', '关闭') }}</UiButton>
      <span v-if="linkError" role="alert">{{ t('invalid-link', '请输入有效的 HTTP 或 HTTPS 链接。') }}</span>
    </div>
    <div class="rich-editor-input">
      <span v-if="placeholder && editor?.isEmpty" class="rich-editor-placeholder" aria-hidden="true">
        {{ placeholder }}
      </span>
      <EditorContent :editor="editor" />
      <p v-if="imageFeedback" class="rich-image-feedback" role="status">{{ imageFeedback }}</p>
    </div>
  </div>
</template>
<style scoped>
.rich-editor {
  border: 1px solid var(--muyun-border);
  border-radius: 6px;
  overflow: hidden;
}
.rich-editor:focus-within {
  border-color: var(--muyun-primary);
}
.rich-editor--invalid,
.rich-editor--invalid:focus-within {
  border-color: var(--muyun-danger-text);
}
.rich-editor--disabled {
  background: var(--muyun-hover);
}
.rich-tools {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 4px;
  padding: 6px;
  border-bottom: 1px solid var(--muyun-border);
  background: var(--muyun-hover);
}
.rich-list-tools {
  display: inline-flex;
  gap: 2px;
}
.rich-tools select,
.rich-link-tool input {
  min-width: 0;
  border: 1px solid var(--muyun-border);
  border-radius: 4px;
  color: inherit;
  background: var(--muyun-surface);
  padding: 4px 6px;
}
.rich-link-tool {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 6px;
  padding: 6px;
  border-bottom: 1px solid var(--muyun-border);
}
.rich-link-tool input {
  flex: 1 1 10rem;
}
.rich-link-tool [role='alert'] {
  flex-basis: 100%;
  color: var(--muyun-danger-text);
}
.rich-tools :deep(button) {
  display: inline-grid;
  place-items: center;
  height: 30px;
  width: 32px;
}
.rich-tools-divider {
  height: 16px;
  margin-inline: 4px;
  border-inline-start: 1px solid var(--muyun-border);
}
.rich-image-feedback {
  margin: 0 12px 10px;
  color: var(--muyun-danger-text);
}
.rich-editor-input {
  position: relative;
}
.rich-editor-placeholder {
  position: absolute;
  inset-block-start: 10px;
  inset-inline: 12px;
  color: var(--muyun-text-muted);
  pointer-events: none;
}
.rich-editor :deep(.tiptap) {
  min-height: var(--muyun-rich-text-min-height, 8em);
  padding: 10px 12px;
  outline: none;
  white-space: pre-wrap;
  overflow-wrap: anywhere;
}
.rich-editor :deep(p) {
  margin: 0;
}
.rich-editor :deep(blockquote) {
  margin: 0.5em 0;
  border-inline-start: 3px solid var(--muyun-border);
  padding-inline-start: 0.8em;
}
.rich-editor :deep(h2),
.rich-editor :deep(h3) {
  margin: 0.5em 0 0.2em;
  font-weight: 600;
  line-height: 1.35;
}
.rich-editor :deep(h2) {
  font-size: 1.3em;
}
.rich-editor :deep(h3) {
  font-size: 1.15em;
}
.rich-editor :deep(p + p) {
  margin-top: 0.4em;
}
.rich-editor :deep(ul),
.rich-editor :deep(ol) {
  margin-block: 0.3em;
  padding-inline-start: 1.5em;
}
</style>
