import { flushPromises, mount } from '@vue/test-utils';
import { AppError, type HttpClient, type HttpRequestOptions } from '@muyun/web-core';
import { expect, it, vi } from 'vitest';
import AnnouncementBoard from '@/platform-workbench/announcement/AnnouncementBoard.vue';
import {
  createAnnouncementClient,
  type AnnouncementBoardItem,
} from '@/platform-workbench/announcement/announcementClient';

const item: AnnouncementBoardItem = {
  id: 'notice',
  versionId: 'version-one',
  title: '校务制度',
  versionNumber: 1,
  publishedAt: '2026-11-30T00:00:00Z',
  expiresAt: null,
  signatureRequired: true,
  signedAt: null,
  readAt: null,
};

function setup({ replaceOnSign = false, pending = true } = {}) {
  let signed = false;
  const viewed = {
    ...item,
    signatureRequired: pending,
    readAt: '2026-11-30T01:00:00Z',
  };
  const request = vi.fn(async ({ path }: HttpRequestOptions) => {
    if (path.endsWith('/page')) {
      return {
        pages: 1,
        records: signed ? [] : [{ ...item, signatureRequired: pending }],
      };
    }
    if (path.endsWith('/read')) return { data: { item: viewed, body: '这个正文只在打开版本后提供。' } };
    if (path.endsWith('/sign')) {
      if (replaceOnSign) throw new AppError('Announcement unavailable', { status: 404 });
      signed = true;
      return { data: { ...viewed, signedAt: '2026-11-30T02:00:00Z' } };
    }
    throw new Error(`Unexpected path ${path}`);
  });
  const http: HttpClient = { request: <T>(options: HttpRequestOptions) => request(options) as Promise<T> };
  const wrapper = mount(AnnouncementBoard, {
    attachTo: document.body,
    props: { client: createAnnouncementClient(http), compact: true },
  });
  return { request, wrapper };
}

it('opens a specific version and signs only after an explicit user action', async () => {
  const { request, wrapper } = setup();
  await flushPromises();
  expect(request).toHaveBeenCalledOnce();
  expect(request).toHaveBeenLastCalledWith(
    expect.objectContaining({
      path: '/platform.announcement_board/page',
      body: { pendingOnly: true, page: { pageNum: 1, pageSize: 8 } },
    }),
  );
  expect(wrapper.text()).not.toContain('这个正文');
  await wrapper.get('.announcement-board__row').trigger('click');
  await flushPromises();
  expect(wrapper.text()).toContain('这个正文只在打开版本后提供。');
  expect(document.activeElement?.textContent?.trim()).toBe('返回列表');
  expect(request).toHaveBeenLastCalledWith(
    expect.objectContaining({
      method: 'POST',
      path: '/platform.announcement_board/notice/versions/version-one/read',
    }),
  );
  expect(request.mock.calls.some(([call]) => call.path.endsWith('/sign'))).toBe(false);

  await wrapper
    .findAll('button')
    .find((button) => button.text() === '签收此版本')!
    .trigger('click');
  await flushPromises();
  expect(request).toHaveBeenCalledWith(
    expect.objectContaining({
      method: 'POST',
      path: '/platform.announcement_board/notice/versions/version-one/sign',
    }),
  );
  expect(wrapper.emitted('invalidate')).toHaveLength(1);
  expect(wrapper.get('[role="status"]').text()).toContain('已签收');
  await wrapper
    .findAll('button')
    .find((button) => button.text() === '返回列表')!
    .trigger('click');
  expect(wrapper.text()).toContain('没有待签公告');
  expect(document.activeElement).toBe(wrapper.element);
  wrapper.unmount();
});

it('does not offer a signature when the viewer is outside the fixed signer list', async () => {
  const { request, wrapper } = setup({ pending: false });
  await flushPromises();
  await wrapper.get('.announcement-board__row').trigger('click');
  await flushPromises();
  expect(wrapper.text()).toContain('这个正文');
  expect(wrapper.text()).not.toContain('签收此版本');
  expect(request).toHaveBeenCalledTimes(2);
  wrapper.unmount();
});

it('keeps a rejected stale signature on the originally opened version and refreshes the board', async () => {
  const { request, wrapper } = setup({ replaceOnSign: true });
  await flushPromises();
  await wrapper.get('.announcement-board__row').trigger('click');
  await flushPromises();
  await wrapper
    .findAll('button')
    .find((button) => button.text() === '签收此版本')!
    .trigger('click');
  await flushPromises();
  expect(wrapper.find('[role="alert"]').exists()).toBe(true);
  expect(wrapper.text()).not.toContain('已签收');
  expect(wrapper.emitted('invalidate')).toHaveLength(1);
  expect(request.mock.calls.filter(([call]) => call.path.endsWith('/sign'))).toHaveLength(1);
  expect(request).toHaveBeenLastCalledWith(
    expect.objectContaining({ path: '/platform.announcement_board/page' }),
  );
  wrapper.unmount();
});

it('revalidates expanded details even when the version is absent from the refreshed page', async () => {
  let unavailable = false;
  let pageMoved = false;
  const request = vi.fn(async ({ path, method }: HttpRequestOptions) => {
    if (path.endsWith('/page')) return { pages: 2, records: pageMoved ? [] : [item] };
    if (path.endsWith('/read')) return { data: { item, body: '当前仍然可见的正文' } };
    if (method === undefined && path.endsWith('/version-one')) {
      if (unavailable) throw new AppError('Unavailable', { status: 404 });
      return { item, evaluatedAt: new Date().toISOString() };
    }
    throw new Error(path);
  });
  const client = createAnnouncementClient({
    request: <T>(options: HttpRequestOptions) => request(options) as Promise<T>,
  });
  const wrapper = mount(AnnouncementBoard, { props: { client, compact: true } });
  try {
    await flushPromises();
    await wrapper.get('.announcement-board__row').trigger('click');
    await flushPromises();
    expect(wrapper.text()).toContain('签收此版本');
    pageMoved = true;
    await wrapper.setProps({ refreshRevision: 1 });
    await flushPromises();
    expect(wrapper.text()).toContain('当前仍然可见的正文');
    expect(wrapper.text()).toContain('签收此版本');
    unavailable = true;
    await wrapper.setProps({ refreshRevision: 2 });
    await flushPromises();
    expect(wrapper.text()).toContain('此版本已不可用');
    expect(wrapper.text()).not.toContain('当前仍然可见的正文');
    expect(wrapper.text()).not.toContain('签收此版本');
    expect(request.mock.calls.filter(([call]) => call.path.endsWith('/read'))).toHaveLength(1);
  } finally {
    wrapper.unmount();
  }
});

it('recovers from a read 404 by returning to the refreshed list and focusing the replacement', async () => {
  let withdrew = false;
  const request = vi.fn(async ({ path }: HttpRequestOptions) => {
    if (path.endsWith('/page'))
      return {
        pages: 1,
        records: [withdrew ? { ...item, versionId: 'version-two', title: '新版校务制度' } : item],
      };
    withdrew = true;
    throw new AppError('Unavailable', { status: 404 });
  });
  const client = createAnnouncementClient({
    request: <T>(options: HttpRequestOptions) => request(options) as Promise<T>,
  });
  const wrapper = mount(AnnouncementBoard, { attachTo: document.body, props: { client } });
  try {
    await flushPromises();
    await wrapper.get('.announcement-board__row').trigger('click');
    await flushPromises();
    expect(wrapper.text()).toContain('此版本已不可用');
    await wrapper.get('.announcement-board__back button').trigger('click');
    await flushPromises();
    const row = wrapper.get('.announcement-board__row');
    expect(row.text()).toContain('新版校务制度');
    expect(document.activeElement).toBe(row.element);
  } finally {
    wrapper.unmount();
  }
});

it('checks visibility when a push arrives while the explicit read is in flight', async () => {
  let finishRead!: () => void;
  const reading = new Promise<void>((resolve) => {
    finishRead = resolve;
  });
  const request = vi.fn(async ({ path }: HttpRequestOptions) => {
    if (path.endsWith('/page')) return { pages: 1, records: [item] };
    if (path.endsWith('/read')) {
      await reading;
      return { item, body: '旧版正文' };
    }
    throw new AppError('Unavailable', { status: 404 });
  });
  const client = createAnnouncementClient({
    request: <T>(options: HttpRequestOptions) => request(options) as Promise<T>,
  });
  const wrapper = mount(AnnouncementBoard, { props: { client, compact: true } });
  try {
    await flushPromises();
    await wrapper.get('.announcement-board__row').trigger('click');
    await wrapper.setProps({ refreshRevision: 1 });
    finishRead();
    await flushPromises();
    expect(wrapper.text()).toContain('此版本已不可用');
    expect(wrapper.text()).not.toContain('旧版正文');
    expect(wrapper.text()).not.toContain('签收此版本');
  } finally {
    wrapper.unmount();
  }
});
