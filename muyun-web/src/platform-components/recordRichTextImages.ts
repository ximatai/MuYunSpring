import type { ModuleContext } from '@muyun/web-core';
import { readRichTextImage, type RichTextImageReader } from './richTextImageTransfer';

export function recordRichTextReader(
  context: ModuleContext<unknown> | undefined,
  recordId: unknown,
  fieldName: string,
): RichTextImageReader | undefined {
  if (context?.runtime.snapshot()?.moduleKind !== 'dynamic' || typeof recordId !== 'string' || !recordId)
    return;
  const segment = encodeURIComponent;
  const base = `/${segment(context.moduleAlias)}/view/${segment(recordId)}/rich-text-images/${segment(fieldName)}`;
  return (fileId, signal) => readRichTextImage(context.http, `${base}/${segment(fileId)}`, signal);
}
