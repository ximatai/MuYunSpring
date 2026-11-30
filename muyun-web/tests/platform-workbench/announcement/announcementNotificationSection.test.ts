import { describe, expect, it, vi } from 'vitest';
import { platformLanguageContext, type HttpClient, type HttpRequestOptions } from '@muyun/web-core';
import { createAnnouncementNotificationSection } from '@/platform-workbench/announcementNotificationSection';

const context = {
  currentUser: { userId: 'reader', tenantId: 'tenant', system: false },
  menus: [],
  language: platformLanguageContext,
  signal: new AbortController().signal,
};

describe('announcement notification count', () => {
  it('uses the difference of server times to request a single expiry refresh', async () => {
    const request = vi.fn<(options: HttpRequestOptions) => Promise<unknown>>(async () => ({
      count: 3,
      evaluatedAt: '2026-11-30T00:00:00.500Z',
      nextExpiresAt: '2026-11-30T00:00:02.250Z',
    }));
    const client: HttpClient = {
      request: <T>(options: HttpRequestOptions) => request(options) as Promise<T>,
    };
    const section = createAnnouncementNotificationSection(client);
    await expect(section.loadCount(context)).resolves.toEqual({ count: 3, refreshAfterMs: 1750 });
    expect(request).toHaveBeenCalledExactlyOnceWith({
      path: '/platform.announcement_board/pending/count',
      signal: context.signal,
    });
  });

  it('keeps a numeric result when no pending item has an expiry', async () => {
    const response = { count: 2, evaluatedAt: '2026-11-30T00:00:00Z', nextExpiresAt: null };
    const client: HttpClient = { request: async <T>() => response as T };
    await expect(createAnnouncementNotificationSection(client).loadCount(context)).resolves.toBe(2);
  });
});
