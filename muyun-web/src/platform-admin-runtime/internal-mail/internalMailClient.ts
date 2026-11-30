import type { WebListResponse, WebPageResponse } from '@muyun/web-contracts';
import type { HttpClient } from '@muyun/web-core';
import {
  readRichTextImage,
  uploadRichTextImage,
  type RichTextImageReader,
  type RichTextImageTransfer,
} from '@/platform-components/richTextImageTransfer';

export const internalMailKey = 'platform.internal_mail';
const path = `/${internalMailKey}`;

export type MailBox = 'inbox' | 'sent';
export type ReceiptMode = 'NONE' | 'READ' | 'ACKNOWLEDGMENT';

interface Account {
  id: string;
  username: string;
}

export interface MailSummary {
  id: string;
  subject: string;
  sender: Account;
  activityAt: string;
  unread: boolean;
  recalled: boolean;
  box: 'INBOX' | 'SENT';
}

export interface MailMessage {
  subject: string;
  body: string;
  bodyFormat?: string | null;
  sender: Account;
  sentAt: string;
  receiptMode: ReceiptMode;
  receipts: Array<{ recipient: Account; readAt?: string | null; acknowledgedAt?: string | null }>;
  replies: Array<{
    id: string;
    author: Account;
    body: string;
    bodyFormat?: string | null;
    createdAt: string;
  }>;
  mayReply: boolean;
  mayAcknowledge: boolean;
  mayReviseOrRecall: boolean;
}

export interface MailDetail {
  id: string;
  recalledAt?: string | null;
  message?: MailMessage | null;
}

interface SendMail {
  requestId: string;
  subject: string;
  body: string;
  bodyFormat?: string | null;
  recipients: { userIds?: string[]; tenantIds?: string[] };
  receiptMode: ReceiptMode;
  repliesAllowed: boolean;
}

export function createInternalMailClient(http: HttpClient) {
  const mailPath = (box: MailBox, id: string) => `${path}/${box}/${encodeURIComponent(id)}`;

  return {
    async count(signal: AbortSignal) {
      const response = await http.request<{ count: number }>({ path: `${path}/count`, signal });
      if (!Number.isSafeInteger(response.count) || response.count < 0) {
        throw new Error('Invalid internal mail count');
      }
      return response.count;
    },
    preview(signal: AbortSignal) {
      return http.request<WebListResponse<MailSummary>>({ path: `${path}/preview`, signal });
    },
    page(box: MailBox, pageNum: number, signal: AbortSignal) {
      return http.request<WebPageResponse<MailSummary>>({
        path: `${path}/${box}/page`,
        method: 'POST',
        body: { pageNum, pageSize: 10 },
        signal,
      });
    },
    candidates(body: { keyword?: string; ids?: string[]; page: { pageNum: number; pageSize: number } }) {
      return http.request<WebPageResponse<Account>>({
        path: `${path}/recipients/query`,
        method: 'POST',
        body,
      });
    },
    send(body: SendMail) {
      return http.request<{ id: string }>({ path, method: 'POST', body });
    },
    open(box: MailBox, id: string, signal: AbortSignal) {
      return http.request<MailDetail>({
        path: `${mailPath(box, id)}/open`,
        method: 'POST',
        query: { richText: true, richTextVersion: 2 },
        signal,
      });
    },
    reply(box: MailBox, id: string, body: string, requestId: string, bodyFormat?: string) {
      return http.request<{ id: string }>({
        path: `${mailPath(box, id)}/replies`,
        method: 'POST',
        body: { body, requestId, bodyFormat },
      });
    },
    draftImages(draftId: string, mailId?: string, box?: MailBox, revision = false): RichTextImageTransfer {
      const pending = new Set<string>();
      const segment = encodeURIComponent;
      return {
        key: JSON.stringify([draftId, mailId, box, revision]),
        async upload(file, signal) {
          const id = await uploadRichTextImage(http, `${path}/rich-text-images`, file, signal, {
            draftId,
            mailId,
            box,
            revision,
          });
          if (!signal.aborted) pending.add(id);
          return id;
        },
        read(fileId, signal) {
          if (revision && !pending.has(fileId) && mailId && box) {
            return readRichTextImage(
              http,
              `${mailPath(box, mailId)}/rich-text-images/${segment(fileId)}`,
              signal,
            );
          }
          return readRichTextImage(
            http,
            `${path}/rich-text-images/pending/${segment(draftId)}/${segment(fileId)}`,
            signal,
            mailId && !revision ? { replyTo: mailId } : undefined,
          );
        },
      };
    },
    imageReader(box: MailBox, id: string, replyId?: string): RichTextImageReader {
      const base = `${mailPath(box, id)}/rich-text-images`;
      return (fileId, signal) =>
        readRichTextImage(
          http,
          `${base}/${encodeURIComponent(fileId)}`,
          signal,
          replyId ? { replyId } : undefined,
        );
    },
    acknowledge(id: string) {
      return http.request<void>({ path: `${mailPath('inbox', id)}/acknowledge`, method: 'POST' });
    },
    revise(id: string, subject: string, body?: string, bodyFormat?: string) {
      return http.request<void>({
        path: mailPath('sent', id),
        method: 'PATCH',
        body: body === undefined ? { subject } : { subject, body, bodyFormat },
      });
    },
    recall(id: string) {
      return http.request<void>({ path: `${mailPath('sent', id)}/recall`, method: 'POST' });
    },
    remove(box: MailBox, id: string) {
      return http.request<void>({ path: mailPath(box, id), method: 'DELETE' });
    },
  };
}

export type InternalMailClient = ReturnType<typeof createInternalMailClient>;
