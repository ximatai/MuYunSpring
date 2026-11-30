import { flushPromises, mount } from '@vue/test-utils';
import {
  AppError,
  provideModuleContextConfig,
  providePlatformTimeZoneContext,
  type HttpClient,
  type HttpRequestOptions,
} from '@muyun/web-core';
import { defineComponent, h, ref } from 'vue';
import { expect, it, vi } from 'vitest';
import AnnouncementManagementView from '@/views/AnnouncementManagementView.vue';
import type {
  AnnouncementContent,
  AnnouncementManagementItem,
} from '@/platform-workbench/announcement/announcementClient';

const mocks = vi.hoisted(() => ({ confirm: vi.fn(async () => true) }));
vi.mock('@muyun/vue-ui-antdv', async (original) => ({
  ...(await original<typeof import('@muyun/vue-ui-antdv')>()),
  confirmAction: mocks.confirm,
}));

const modal = defineComponent({
  props: { open: Boolean, title: { type: String, required: true } },
  setup(props, { slots }) {
    return () =>
      props.open
        ? h('section', { 'aria-label': props.title, role: 'dialog' }, [
            slots.default?.(),
            slots.operation?.(),
          ])
        : null;
  },
});

it('creates a draft before publishing and uses the returned optimistic revision', async () => {
  let draft: AnnouncementContent;
  let item: AnnouncementManagementItem;
  const request = vi.fn(async ({ path, body }: HttpRequestOptions) => {
    if (path.endsWith('/access')) return { edit: true, publish: true, withdraw: true };
    if (path.endsWith('/page')) return { pages: 1, records: item ? [item] : [] };
    if (path.endsWith('/drafts')) {
      draft = JSON.parse(JSON.stringify(body)) as AnnouncementContent;
      item = {
        id: 'announcement',
        title: draft.title,
        revision: 0,
        currentVersionNumber: 0,
        currentVersionId: null,
        draftPending: true,
        updatedAt: '2026-11-30T02:00:00Z',
      };
      return { data: item };
    }
    if (path.endsWith('/publish')) {
      item = {
        ...item,
        revision: 1,
        currentVersionNumber: 1,
        currentVersionId: 'version',
        draftPending: false,
      };
      return { data: item };
    }
    if (path.endsWith('/announcement'))
      return {
        item,
        draft,
        versions: item.currentVersionId
          ? [{ id: 'version', title: item.title, versionNumber: 1, publishedAt: item.updatedAt }]
          : [],
      };
    throw new Error(`Unexpected path ${path}`);
  });
  const http: HttpClient = {
    request: <T>(options: HttpRequestOptions) => request(options) as Promise<T>,
  };
  const host = {
    setup() {
      provideModuleContextConfig({ http });
      providePlatformTimeZoneContext(ref('America/New_York'));
      return () => h(AnnouncementManagementView);
    },
  };
  const wrapper = mount(host, {
    global: {
      stubs: { RecordDetailDrawer: modal, UiModal: modal, ReferencePicker: true, UiDataTable: true },
    },
  });
  const button = (text: string) => wrapper.findAll('button').find((control) => control.text() === text);
  await flushPromises();
  await button('新建公告')!.trigger('click');
  await flushPromises();
  expect(button('发布版本')).toBeUndefined();
  await wrapper.get('input[type="text"]').setValue('运行值班制度');
  await wrapper.get('textarea').setValue('每日交班前提交巡查记录。');
  await wrapper.get('fieldset input[type="checkbox"]').setValue(true);
  const picker = wrapper.getComponent({ name: 'UiDatePicker' });
  picker.vm.$emit('update:value', '2026-03-08T02:30:00');
  await flushPromises();
  expect(button('保存草稿')!.attributes('disabled')).toBeDefined();
  expect(wrapper.text()).toContain('所选时间在当前时区不存在');
  picker.vm.$emit('update:value', '2026-12-04T17:00:00');
  await flushPromises();
  await button('保存草稿')!.trigger('click');
  await flushPromises();

  expect(request).toHaveBeenCalledWith(
    expect.objectContaining({
      method: 'POST',
      path: '/platform.announcement/drafts',
      body: expect.objectContaining({
        title: '运行值班制度',
        body: '每日交班前提交巡查记录。',
        expiresAt: '2026-12-04T22:00:00.000Z',
        visibility: expect.objectContaining({ everyone: true }),
      }),
    }),
  );
  await button('发布版本')!.trigger('click');
  await flushPromises();
  expect(mocks.confirm).toHaveBeenCalledOnce();
  expect(request).toHaveBeenCalledWith(
    expect.objectContaining({
      method: 'POST',
      path: '/platform.announcement/announcement/publish',
      body: { revision: 0 },
    }),
  );
  expect(button('发布版本')).toBeUndefined();
  expect(button('撤下当前版本')).toBeDefined();
  wrapper.unmount();
});

it('keeps local edits on 409, merges independent changes, and requires a choice for overlapping edits', async () => {
  let draft: AnnouncementContent = {
    title: 'Original title',
    body: 'Original body',
    expiresAt: null,
    visibility: null,
    signatureRequired: false,
    signatureAudience: null,
  };
  let revision = 1;
  const item = () => ({
    id: 'notice',
    title: draft.title,
    revision,
    currentVersionNumber: 0,
    currentVersionId: null,
    draftPending: true,
    updatedAt: '2026-11-30T02:00:00Z',
  });
  const request = vi.fn(async ({ path, body }: HttpRequestOptions) => {
    if (path.endsWith('/access')) return { edit: true };
    if (path.endsWith('/page')) return { pages: 1, records: [item()] };
    if (path.endsWith('/notice')) return { item: item(), draft, versions: [] };
    if (path.endsWith('/draft')) {
      const save = body as { revision: number; content: AnnouncementContent };
      if (save.revision !== revision) throw new AppError('Conflict', { status: 409 });
      draft = save.content;
      revision++;
      return { data: item() };
    }
    throw new Error(`Unexpected path ${path}`);
  });
  const host = defineComponent({
    setup() {
      provideModuleContextConfig({
        http: { request: <T>(options: HttpRequestOptions) => request(options) as Promise<T> },
      });
      return () => h(AnnouncementManagementView);
    },
  });
  const table = defineComponent({
    props: { rows: Array, columns: Array },
    setup(props, { slots }) {
      return () =>
        h(
          'div',
          props.rows?.flatMap(
            (record) => props.columns?.map((column) => slots.cell?.({ record, column })) ?? [],
          ),
        );
    },
  });
  const wrapper = mount(host, {
    global: {
      stubs: { RecordDetailDrawer: modal, UiModal: modal, ReferencePicker: true, UiDataTable: table },
    },
  });
  const button = (text: string) => wrapper.findAll('button').find((control) => control.text() === text);
  try {
    await flushPromises();
    await button('Original title')!.trigger('click');
    await flushPromises();
    await wrapper.get('input[type="text"]').setValue('Local title');
    await wrapper.get('textarea').setValue('Local body');
    draft = {
      ...draft,
      body: 'Server body',
      visibility: {
        everyone: true,
        organizationIds: [],
        departmentIds: [],
        positionIds: [],
        userIds: [],
      },
    };
    revision++;
    await button('保存草稿')!.trigger('click');
    await flushPromises();

    expect(wrapper.get('textarea').element.value).toBe('Local body');
    expect(button('保存草稿')!.attributes('disabled')).toBeDefined();
    await button('查看并合并最新草稿')!.trigger('click');
    await flushPromises();
    expect(wrapper.text()).toContain('Server body');
    expect(button('保存草稿')!.attributes('disabled')).toBeDefined();
    await button('采用最新值')!.trigger('click');
    await button('保存草稿')!.trigger('click');
    await flushPromises();
    expect(draft).toMatchObject({
      title: 'Local title',
      body: 'Server body',
      visibility: { everyone: true },
    });
    expect(request).toHaveBeenCalledWith(
      expect.objectContaining({
        path: '/platform.announcement/notice/draft',
        body: expect.objectContaining({ revision: 2 }),
      }),
    );
  } finally {
    wrapper.unmount();
  }
});
