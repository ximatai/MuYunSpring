import type { HttpClient } from '@muyun/web-core';

export type RichTextImageReader = (fileId: string, signal: AbortSignal) => Promise<Blob>;

export interface RichTextImageTransfer {
  /** Stable draft identity. Change it when the editing context changes. */
  readonly key: string;
  upload(file: File, signal: AbortSignal): Promise<string>;
  read?: RichTextImageReader;
}

/** Sends one image to a business-authorized endpoint and returns the registered file ID. */
export async function uploadRichTextImage(
  http: HttpClient,
  path: string,
  file: File,
  signal: AbortSignal,
  query?: Record<string, string | boolean | undefined>,
) {
  const uploaded = await http.request<{ id: string }>({
    method: 'POST',
    path,
    query,
    body: file,
    headers: { 'Content-Type': 'application/octet-stream' },
    signal,
  });
  signal.throwIfAborted();
  if (typeof uploaded?.id !== 'string' || !uploaded.id) throw new Error('Missing uploaded image ID');
  return uploaded.id;
}

export function readRichTextImage(
  http: HttpClient,
  path: string,
  signal: AbortSignal,
  query?: Record<string, string>,
) {
  return http.request<Blob>({ path, responseType: 'blob', signal, query });
}
