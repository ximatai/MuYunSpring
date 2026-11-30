import type { WebActionResultEnvelope, WebPageResponse } from '@muyun/web-contracts';
import { actionResultData, type HttpClient } from '@muyun/web-core';

export const announcementBoardAlias = 'platform.announcement_board';
export const announcementSectionKey = `${announcementBoardAlias}.pending`;
export const announcementBoardRoute = '/platform/announcements';
export const announcementManagementAlias = 'platform.announcement';

export interface AnnouncementAudience {
  everyone: boolean;
  organizationIds: string[];
  departmentIds: string[];
  positionIds: string[];
  userIds: string[];
}

export interface AnnouncementContent {
  title: string;
  body: string | null;
  expiresAt: string | null;
  visibility: AnnouncementAudience | null;
  signatureRequired: boolean;
  signatureAudience: AnnouncementAudience | null;
}

export interface AnnouncementBoardItem {
  id: string;
  versionId: string;
  title: string;
  versionNumber: number;
  publishedAt: string;
  expiresAt: string | null;
  signatureRequired: boolean;
  readAt: string | null;
  signedAt: string | null;
}

export interface AnnouncementPendingCount {
  count: number;
  evaluatedAt: string;
  nextExpiresAt?: string | null;
}

export interface AnnouncementBoardPage extends WebPageResponse<AnnouncementBoardItem> {
  evaluatedAt: string;
  nextExpiresAt?: string | null;
}

interface AnnouncementVersionStatus {
  item: AnnouncementBoardItem;
  evaluatedAt: string;
}

export interface AnnouncementBoardDetail extends AnnouncementVersionStatus {
  body: string;
}

export type AnnouncementManagementItem = {
  id: string;
  title: string;
  revision: number;
  currentVersionId: string | null;
  currentVersionNumber: number;
  draftPending: boolean;
  updatedAt: string;
};

export interface AnnouncementVersionSummary {
  id: string;
  title: string;
  versionNumber: number;
  publishedAt: string;
  expiresAt: string | null;
  withdrawnAt: string | null;
  supersededAt: string | null;
}

export interface AnnouncementVersionDetail {
  version: AnnouncementVersionSummary;
  content: AnnouncementContent;
  publishedBy: string;
  publisherLabel?: string;
  withdrawnBy: string | null;
  withdrawerLabel?: string | null;
  withdrawalReason: string | null;
  requiredCount: number;
  signedCount: number;
  readCount: number;
}

export type AnnouncementReceipt = {
  userId: string;
  userLabel?: string;
  signatureRequired: boolean;
  readAt: string | null;
  signedAt: string | null;
};

export interface AnnouncementManagementDetail {
  item: AnnouncementManagementItem;
  draft: AnnouncementContent;
  versions: AnnouncementVersionSummary[];
}

export interface AnnouncementManagementAccess {
  edit: boolean;
  publish: boolean;
  withdraw: boolean;
}

function versionPath(prefix: string, announcementId: string, versionId: string) {
  return `${prefix}/${encodeURIComponent(announcementId)}/versions/${encodeURIComponent(versionId)}`;
}

export function createAnnouncementClient(http: HttpClient) {
  const board = `/${announcementBoardAlias}`;
  const management = `/${announcementManagementAlias}`;
  const recordPath = (id: string) => `${management}/${encodeURIComponent(id)}`;
  const mutate = <T>(path: string, body?: unknown, signal?: AbortSignal) =>
    http
      .request<T | WebActionResultEnvelope<T>>({ path, method: 'POST', body, signal })
      .then(actionResultData<T>);
  return {
    count: (signal: AbortSignal) =>
      http.request<AnnouncementPendingCount>({ path: `${board}/pending/count`, signal }),
    boardPage: (pendingOnly: boolean, pageNum: number, pageSize: number, signal: AbortSignal) =>
      http.request<AnnouncementBoardPage>({
        path: `${board}/page`,
        method: 'POST',
        body: { pendingOnly, page: { pageNum, pageSize } },
        signal,
      }),
    read: ({ id, versionId }: AnnouncementBoardItem, signal: AbortSignal) =>
      mutate<AnnouncementBoardDetail>(`${versionPath(board, id, versionId)}/read`, undefined, signal),
    versionStatus: ({ id, versionId }: AnnouncementBoardItem, signal: AbortSignal) =>
      http.request<AnnouncementVersionStatus>({ path: versionPath(board, id, versionId), signal }),
    sign: ({ id, versionId }: AnnouncementBoardItem, signal: AbortSignal) =>
      mutate<AnnouncementBoardItem>(`${versionPath(board, id, versionId)}/sign`, undefined, signal),
    access: () => http.request<AnnouncementManagementAccess>({ path: `${management}/access` }),
    managementPage: (pageNum: number, pageSize: number, signal: AbortSignal) =>
      http.request<WebPageResponse<AnnouncementManagementItem>>({
        path: `${management}/page`,
        method: 'POST',
        body: { pageNum, pageSize },
        signal,
      }),
    managementDetail: (id: string, signal: AbortSignal) =>
      http.request<AnnouncementManagementDetail>({ path: recordPath(id), signal }),
    version: (id: string, versionId: string, signal: AbortSignal) =>
      http.request<AnnouncementVersionDetail>({ path: versionPath(management, id, versionId), signal }),
    receipts: (id: string, versionId: string, pageNum: number, pageSize: number, signal: AbortSignal) =>
      http.request<WebPageResponse<AnnouncementReceipt>>({
        path: `${versionPath(management, id, versionId)}/receipts/page`,
        method: 'POST',
        body: { pageNum, pageSize },
        signal,
      }),
    create: (content: AnnouncementContent) =>
      mutate<AnnouncementManagementItem>(`${management}/drafts`, content),
    save: ({ id, revision }: AnnouncementManagementItem, content: AnnouncementContent) =>
      mutate<AnnouncementManagementItem>(`${recordPath(id)}/draft`, { revision, content }),
    publish: ({ id, revision }: AnnouncementManagementItem) =>
      mutate<AnnouncementManagementItem>(`${recordPath(id)}/publish`, { revision }),
    withdraw: ({ id, revision, currentVersionId }: AnnouncementManagementItem, reason: string) =>
      mutate<AnnouncementManagementItem>(`${recordPath(id)}/withdraw`, {
        revision,
        versionId: currentVersionId,
        reason,
      }),
  };
}

export type AnnouncementClient = ReturnType<typeof createAnnouncementClient>;
