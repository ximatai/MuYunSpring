import type { JSONContent } from '@tiptap/core';
import { h, type VNodeChild } from 'vue';
import { richTextFormat, richTextExtendedFormat } from '@muyun/web-contracts';

export const richTextImageLimit = 20;
export const richTextImageTypes = ['image/png', 'image/jpeg', 'image/gif', 'image/webp'];
const fileIdPattern = /^[A-Za-z0-9_-]{1,64}$/;
export const isRichTextImageId = (id: unknown): id is string =>
  typeof id === 'string' && fileIdPattern.test(id);

const linkPattern =
  /^https?:\/\/[A-Za-z0-9](?:[A-Za-z0-9.-]*[A-Za-z0-9])?(?::[0-9]{1,5})?(?:[/?#][A-Za-z0-9._~:/?#@!$&'()*+,;=%-]*)?$/;
export function isRichTextLink(value: unknown): value is string {
  return typeof value === 'string' && value.length <= 2048 && !/\s/.test(value) && linkPattern.test(value);
}

export function plainTextDocument(text: string): JSONContent {
  return {
    type: 'doc',
    content: text.split(/\r\n?|\n/).map((line) => ({
      type: 'paragraph',
      ...(line && { content: [{ type: 'text', text: line }] }),
    })),
  };
}

// Keep the stored document independent of the editor's presentation attributes.
export function serializeRichText(doc: JSONContent): string {
  return JSON.stringify(doc, (key, value) => {
    if (value?.type === 'inlineImage') return { type: 'inlineImage', attrs: { fileId: value.attrs.fileId } };
    if (key === 'content') {
      return value.filter(
        (node: JSONContent) => node.type !== 'inlineImage' || isRichTextImageId(node.attrs?.fileId),
      );
    }
    if (key !== 'attrs') return value;
    if (isRichTextImageId(value?.fileId)) return { fileId: value.fileId };
    if (value?.level === 2 || value?.level === 3) return { level: value.level };
    if (isRichTextLink(value?.href)) return { href: value.href };
    return Number.isSafeInteger(value?.start) && value.start > 1 && value.start <= 2147483647
      ? { start: value.start }
      : undefined;
  });
}

export function richTextDocumentFormat(value: string) {
  const doc = parseRichText(value);
  function extended(node: JSONContent): boolean {
    return (
      ['inlineImage', 'heading', 'blockquote'].includes(node.type ?? '') ||
      Boolean(node.marks?.some((mark) => !['bold', 'italic'].includes(mark.type))) ||
      Boolean(node.content?.some(extended))
    );
  }
  return doc && extended(doc) ? richTextExtendedFormat : richTextFormat;
}

export function readRichText(node: JSONContent, image: (id: string) => VNodeChild): VNodeChild {
  if (node.type === 'inlineImage') return image(node.attrs?.fileId);
  if (node.type === 'text' || node.type === 'hardBreak') {
    let child: VNodeChild = node.type === 'hardBreak' ? h('br') : node.text || '';
    for (const mark of node.marks ?? []) {
      if (mark.type === 'bold') child = h('strong', [child]);
      if (mark.type === 'italic') child = h('em', [child]);
      if (mark.type === 'underline') child = h('u', [child]);
      if (mark.type === 'strike') child = h('s', [child]);
      if (mark.type === 'link' && isRichTextLink(mark.attrs?.href)) {
        child = h('a', { href: mark.attrs.href, target: '_blank', rel: 'noopener noreferrer' }, [child]);
      }
    }
    return child;
  }
  const children = node.content?.map((child) => readRichText(child, image)) ?? [];
  switch (node.type) {
    case 'doc':
      return children;
    case 'paragraph':
      return h('p', children.length ? children : [h('br')]);
    case 'heading':
      return h(node.attrs?.level === 3 ? 'h3' : 'h2', children);
    case 'blockquote':
      return h('blockquote', children);
    case 'listItem':
      return h('li', children);
    case 'bulletList':
      return h('ul', children);
    case 'orderedList':
      return h('ol', { start: node.attrs?.start }, children);
    default:
      return null;
  }
}

function hasOnlyKeys(value: object, allowed: string[]): boolean {
  return Object.keys(value).every((key) => allowed.includes(key));
}

function isObject(value: unknown): value is Record<string, unknown> {
  return value !== null && typeof value === 'object' && !Array.isArray(value);
}

// JSON.parse validates the syntax. Scan only the information it discards: duplicate
// member names and the decimal/exponent spelling of number tokens.
function hasValidJsonTokens(value: string): boolean {
  const objects: Set<string>[] = [];
  const tokens = /"(?:[^"\\]|\\[\s\S])*"([ \t\r\n]*:)?|[{}]|-?\d+(?:\.\d+)?(?:[eE][+-]?\d+)?/g;
  for (const [token, delimiter] of value.matchAll(tokens)) {
    if (token === '{') {
      objects.push(new Set());
    } else if (token === '}') {
      objects.pop();
    } else if (delimiter) {
      const key = JSON.parse(token.slice(0, -delimiter.length)) as string;
      const keys = objects.at(-1)!;
      if (keys.has(key)) return false;
      keys.add(key);
    } else if (token[0] !== '"' && /[.eE]/.test(token)) {
      return false;
    }
  }
  return true;
}

/** Validates the document structure before rendering or sending it. */
export function parseRichText(value: unknown, extended = true): JSONContent | undefined {
  if (typeof value !== 'string' || value.length > 256 * 1024) return;
  try {
    const root: JSONContent = JSON.parse(value);
    let nodes = 0;
    let images = 0;
    let length = 0;
    let visible = false;
    const validNode = (node: JSONContent, depth: number, allowed: string[]): boolean => {
      if (!isObject(node) || !node.type || !allowed.includes(node.type) || ++nodes > 4096 || depth > 24)
        return false;
      if (node.type === 'inlineImage') {
        const attrs = node.attrs;
        return (
          extended &&
          ++images <= richTextImageLimit &&
          hasOnlyKeys(node, ['type', 'attrs']) &&
          isObject(attrs) &&
          hasOnlyKeys(attrs, ['fileId']) &&
          isRichTextImageId(attrs.fileId)
        );
      }
      if (node.type === 'text' || node.type === 'hardBreak') {
        const isText = node.type === 'text';
        if (!hasOnlyKeys(node, isText ? ['type', 'marks', 'text'] : ['type', 'marks'])) return false;
        if (isText) {
          if (
            typeof node.text !== 'string' ||
            !node.text ||
            node.text.includes('\0') ||
            /\p{Cs}/u.test(node.text)
          )
            return false;
          visible ||= hasVisibleRichText(node.text);
          length += node.text.length;
        }
        if (length > 50_000) return false;
        if (!Object.hasOwn(node, 'marks')) return true;
        const marks = node.marks;
        const allowedMarks = extended
          ? ['bold', 'italic', 'underline', 'strike', 'link']
          : ['bold', 'italic'];
        return (
          Array.isArray(marks) &&
          marks.length <= allowedMarks.length &&
          marks.every((mark) => {
            if (!isObject(mark) || !allowedMarks.includes(mark.type)) return false;
            if (mark.type !== 'link') return hasOnlyKeys(mark, ['type']);
            const attrs = mark.attrs;
            return (
              hasOnlyKeys(mark, ['type', 'attrs']) &&
              isObject(attrs) &&
              hasOnlyKeys(attrs, ['href']) &&
              isRichTextLink(attrs.href)
            );
          }) &&
          new Set(marks.map((mark) => mark.type)).size === marks.length
        );
      }
      const ordered = node.type === 'orderedList';
      const heading = node.type === 'heading';
      if (!hasOnlyKeys(node, ordered || heading ? ['type', 'content', 'attrs'] : ['type', 'content'])) {
        return false;
      }
      if (heading) {
        const attrs = node.attrs;
        if (!isObject(attrs) || !hasOnlyKeys(attrs, ['level']) || (attrs.level !== 2 && attrs.level !== 3))
          return false;
      }
      if (ordered && Object.hasOwn(node, 'attrs')) {
        const attrs = node.attrs;
        if (!isObject(attrs) || !hasOnlyKeys(attrs, ['start'])) return false;
        const start = attrs.start;
        if (typeof start !== 'number' || !Number.isInteger(start) || start < 1 || start > 2147483647)
          return false;
      }
      if ((node.type === 'paragraph' || heading) && !Object.hasOwn(node, 'content')) return true;
      const children = node.content;
      if (!Array.isArray(children)) return false;
      if (node.type === 'paragraph' || heading)
        return children.every((child) => validNode(child, depth + 1, ['text', 'hardBreak', 'inlineImage']));
      if (!children.length || (node.type === 'listItem' && children[0]?.type !== 'paragraph')) return false;
      const childTypes =
        node.type === 'orderedList' || node.type === 'bulletList'
          ? ['listItem']
          : extended
            ? ['paragraph', 'orderedList', 'bulletList', 'heading', 'blockquote']
            : ['paragraph', 'orderedList', 'bulletList'];
      return children.every((child) => validNode(child, depth + 1, childTypes));
    };
    if (validNode(root, 1, ['doc']) && (visible || images > 0) && hasValidJsonTokens(value)) return root;
  } catch {
    return undefined;
  }
}

export function isValidRichText(value: unknown): boolean {
  return parseRichText(value) !== undefined;
}

export function hasVisibleRichText(text: string): boolean {
  return /[^\p{White_Space}\p{Cc}\p{Cf}]/u.test(text);
}

export function richTextPlainText(value: string, imagePlaceholder = '[图片]'): string {
  const root = parseRichText(value);
  if (!root) return value;
  const read = (node: JSONContent, listDepth: number): string => {
    if (node.type === 'inlineImage') return imagePlaceholder;
    if (node.type === 'text') return node.text ?? '';
    if (node.type === 'hardBreak') return '\n';
    const children = node.content ?? [];
    if (node.type === 'orderedList' || node.type === 'bulletList') {
      const start = node.attrs?.start ?? 1;
      const indent = '  '.repeat(listDepth);
      return children
        .map((item, index) => {
          const marker = node.type === 'orderedList' ? `${start + index}.` : '•';
          return `${indent}${marker} ${read(item, listDepth + 1)}`;
        })
        .join('\n');
    }
    return children
      .map((child) => read(child, listDepth))
      .join(node.type === 'paragraph' || node.type === 'heading' ? '' : '\n');
  };
  return read(root, 0);
}
