import { shallowMount, flushPromises } from '@vue/test-utils';
import { defineComponent, h } from 'vue';
import { describe, expect, it, vi } from 'vitest';
import type { ModulePageDrawerContext } from '@muyun/dynamic-page-runtime';
import DirectoryPolicyDrawer from '@/platform-admin-runtime/federation/DirectoryPolicyDrawer.vue';
import JoinApplicationReviewDrawer from '@/platform-admin-runtime/federation/JoinApplicationReviewDrawer.vue';
import DirectorySyncSummary from '@/platform-admin-runtime/federation/DirectorySyncSummary.vue';
import { presentPlatformError } from '@muyun/platform-components';
import { createHttpClient, createLanguageContext } from '@muyun/web-core';
import {
  joinApplicationPageEnhancement,
  tenantIdentityPolicyPageEnhancement,
  directorySyncRunPageEnhancement,
} from '@/platform-admin-runtime/federationPageEnhancements';

vi.mock('@muyun/platform-components', async (original) => ({
  ...(await original<typeof import('@muyun/platform-components')>()),
  presentPlatformError: vi.fn(),
}));

type ModulePageDrawerOperation = NonNullable<Parameters<ModulePageDrawerContext['setOperation']>[0]>;
function browserStub(openRecord = vi.fn()) {
  return defineComponent({
    setup(_, { expose }) {
      expose({ openRecord });
      return () => h('div');
    },
  });
}
function context(request = vi.fn(), allowed = true) {
  let operation: ModulePageDrawerOperation | undefined;
  let closeBlocked = false;
  const value = {
    module: {
      http: { request },
      recordActions: vi.fn().mockResolvedValue({ actions: [] }),
      can: () => allowed,
    },
    record: { id: 'policy/1', displayName: 'Pilot applicant' },
    refreshList: vi.fn(),
    refreshDetailExtensions: vi.fn(),
    reload: vi.fn(),
    close: vi.fn(() => {
      expect(closeBlocked).toBe(false);
    }),
    setBeforeClose: vi.fn(),
    setCloseBlocked: vi.fn((blocked: boolean) => {
      closeBlocked = blocked;
    }),
    setOperation: (next: ModulePageDrawerOperation | undefined) => {
      operation = next;
    },
  } as unknown as ModulePageDrawerContext;
  return { value, operation: () => operation };
}
const report = {
  scopeId: 'candidate',
  baseScopeId: 'active',
  runId: 'topic-run',
  counts: { departments: 2, people: 3, positions: 1, grants: 1 },
};
function policy(
  action: 'scopeImpact' | 'preview' | 'synchronize',
  allowed = true,
  response: object = report,
) {
  const request = vi.fn().mockResolvedValue({ data: response });
  const host = context(request, allowed);
  const openRecord = vi.fn();
  const wrapper = shallowMount(DirectoryPolicyDrawer, {
    props: { context: host.value, action },
    global: {
      renderStubDefaultSlot: true,
      stubs: { ModuleReferenceRecordDetailBrowser: browserStub(openRecord) },
    },
  });
  return { ...host, wrapper, request, openRecord };
}

describe('directory scope confirmation', () => {
  it('confirms the reviewed topic run and retains the job receipt without repeating the write', async () => {
    const host = policy('scopeImpact');
    await flushPromises();
    expect(host.request).toHaveBeenLastCalledWith({
      method: 'POST',
      path: '/iam.tenant_identity_policy/policy%2F1/scopeImpact',
    });
    await host.wrapper.findComponent({ name: 'UiButton' }).vm.$emit('click');
    expect(host.openRecord).toHaveBeenCalledWith('iam.directory_sync_run', 'topic-run');
    host.request.mockResolvedValueOnce('queued-job');
    await host.operation()!.actions[0]!.run();
    await flushPromises();
    expect(host.request).toHaveBeenLastCalledWith({
      method: 'POST',
      path: '/iam.tenant_identity_policy/policy%2F1/confirmScope',
      headers: { Accept: 'text/plain' },
      body: { scopeId: 'candidate', runId: 'topic-run' },
    });
    expect(host.operation()).toBeUndefined();
    const button = host.wrapper.findComponent(DirectoryPolicyDrawer).findComponent({ name: 'UiButton' });
    await button.vm.$emit('click');
    expect(host.openRecord).toHaveBeenCalledWith('platform.job_run', 'queued-job');
    expect(host.value.refreshList).toHaveBeenCalledOnce();
  });

  it('does not expose confirmation for an absent report or a read-only reviewer', async () => {
    const empty = policy('scopeImpact', true, {});
    const incomplete = policy('scopeImpact', true, { ...report, counts: { departments: 2 } });
    const readOnly = policy('scopeImpact', false);
    await flushPromises();
    expect(empty.operation()).toBeUndefined();
    expect(incomplete.operation()).toBeUndefined();
    expect(readOnly.operation()).toBeUndefined();
    expect(readOnly.request).toHaveBeenCalledOnce();
  });

  it('invalidates a rejected confirmation and requires a fresh report', async () => {
    const host = policy('scopeImpact');
    await flushPromises();
    host.request.mockRejectedValueOnce(new Error('stale report'));
    await host.operation()!.actions[0]!.run();
    await flushPromises();
    expect(host.operation()).toBeUndefined();
    expect(host.value.refreshList).not.toHaveBeenCalled();
    expect(presentPlatformError).toHaveBeenCalledWith(
      expect.any(Error),
      expect.objectContaining({ phase: 'action' }),
    );
  });

  it('keeps preview and formal synchronization explicit and blocks unauthorized writes', async () => {
    const host = policy('synchronize', false);
    await flushPromises();
    expect(host.operation()!.actions[0]!.disabled).toBe(true);
    await host.operation()!.actions[0]!.run();
    expect(host.request).not.toHaveBeenCalled();
    const preview = policy('preview');
    await flushPromises();
    preview.request.mockResolvedValueOnce('preview-job');
    await preview.operation()!.actions[0]!.run();
    expect(preview.request).toHaveBeenLastCalledWith({
      method: 'POST',
      path: '/iam.tenant_identity_policy/policy%2F1/preview',
      headers: { Accept: 'text/plain' },
    });
    expect(preview.wrapper.get('[role="status"]').text()).toContain('请求已受理');
    expect(preview.wrapper.text()).toContain('preview-job');
    expect(preview.operation()).toBeUndefined();
  });

  it.each(['preview', 'synchronize'] as const)(
    'consumes the %s plain HTTP receipt and guards repeated submissions',
    async (action) => {
      let complete!: (response: Response) => void;
      const fetch = vi.spyOn(globalThis, 'fetch').mockReturnValueOnce(
        new Promise((resolve) => {
          complete = resolve;
        }),
      );
      const host = policy(action);
      host.request.mockImplementation(createHttpClient().request);
      try {
        await flushPromises();
        const submit = host.operation()!.actions[0]!.run;
        const first = submit();
        await submit();
        expect(fetch).toHaveBeenCalledOnce();
        expect(new Headers(fetch.mock.calls[0]?.[1]?.headers).get('Accept')).toBe('text/plain');
        complete(new Response('directory-job-42', { headers: { 'Content-Type': 'text/plain' } }));
        await first;
        await flushPromises();
        expect(host.wrapper.get('[role="status"]').text()).toContain('请求已受理');
        expect(host.operation()).toBeUndefined();
        await submit();
        expect(fetch).toHaveBeenCalledOnce();
        await host.wrapper.findComponent({ name: 'UiButton' }).vm.$emit('click');
        expect(host.openRecord).toHaveBeenCalledWith('platform.job_run', 'directory-job-42');
      } finally {
        fetch.mockRestore();
      }
    },
  );

  it('shows submission failures and blocks replay of an unconfirmed receipt', async () => {
    const host = policy('synchronize');
    await flushPromises();
    host.request.mockRejectedValueOnce(new Error('denied'));
    await host.operation()!.actions[0]!.run();
    expect(host.wrapper.get('[role="alert"]').text()).toContain('提交作业失败');
    expect(host.operation()!.actions[0]!.disabled).toBe(false);
    host.request.mockResolvedValueOnce({ data: { jobRunId: 'invalid-receipt' } });
    await host.operation()!.actions[0]!.run();
    expect(host.wrapper.get('[role="alert"]').text()).toContain('未收到作业编号');
    expect(host.operation()!.actions[0]!.disabled).toBe(true);
    await host.operation()!.actions[0]!.run();
    expect(host.request).toHaveBeenCalledTimes(2);
    expect(host.value.refreshList).not.toHaveBeenCalled();
  });

  it('ignores a receipt delivered after the drawer moves to a different tenant context', async () => {
    const original = policy('preview');
    await flushPromises();
    let complete!: (value: unknown) => void;
    original.request.mockReturnValueOnce(
      new Promise((resolve) => {
        complete = resolve;
      }),
    );
    const submitting = original.operation()!.actions[0]!.run();
    const next = context();
    await original.wrapper.setProps({ context: next.value });
    await flushPromises();
    complete('old-tenant-job');
    await submitting;
    expect(original.wrapper.text()).not.toContain('old-tenant-job');
    expect(original.value.refreshList).not.toHaveBeenCalled();
    expect(next.value.refreshList).not.toHaveBeenCalled();
    expect(next.operation()!.actions[0]!.disabled).toBe(false);
  });
});

it('submits an optional review note, refreshes records and closes only after success', async () => {
  const request = vi.fn().mockResolvedValue(undefined);
  const host = context(request);
  const wrapper = shallowMount(JoinApplicationReviewDrawer, {
    props: { context: host.value, action: 'reject' },
  });
  await flushPromises();
  await wrapper.findComponent({ name: 'UiTextArea' }).vm.$emit('update:value', '  Outside pilot scope  ');
  await host.operation()!.actions[0]!.run();
  expect(request).toHaveBeenCalledWith({
    method: 'POST',
    path: '/iam.join_application/policy%2F1/reject',
    body: { note: 'Outside pilot scope' },
  });
  expect(host.value.reload).toHaveBeenCalledOnce();
  expect(host.value.close).toHaveBeenCalledOnce();
  expect(
    joinApplicationPageEnhancement.detail!.actions!.every(
      (action) => action.state!({ status: 'approved' })?.visible === false,
    ),
  ).toBe(true);
});

it('renders safe statistics and keeps job IDs separate from directory run IDs', async () => {
  const host = context();
  const openRecord = vi.fn();
  const wrapper = shallowMount(DirectorySyncSummary, {
    global: { stubs: { ModuleReferenceRecordDetailBrowser: browserStub(openRecord) } },
    props: {
      context: {
        ...host.value,
        refreshKey: 0,
        record: {
          id: 'topic-run',
          jobRunId: 'job-run',
          statistics: '{"people":0,"conflicts":-1}',
          failedPages: '["people:dept:0"]',
        },
      } as never,
    },
  });
  const rows = wrapper.findComponent({ name: 'UiDataTable' }).props('rows');
  expect(rows.find((row: { key: string }) => row.key === 'people').count).toBe(0);
  expect(rows.find((row: { key: string }) => row.key === 'accountsCreated').count).toBe('—');
  expect(rows.find((row: { key: string }) => row.key === 'conflicts').count).toBe('—');
  expect(wrapper.text()).toContain('people:dept:0');
  await wrapper.findComponent({ name: 'UiButton' }).vm.$emit('click');
  expect(openRecord).toHaveBeenCalledWith('platform.job_run', 'job-run');
  await wrapper.setProps({
    context: { ...host.value, refreshKey: 1, record: { statistics: 'invalid' } } as never,
  });
  expect(wrapper.text()).toContain('统计暂不可用');
});

it.each([
  ['PREVIEW', '预计新增账号', '预计复用账号', '预计数据冲突'],
  ['SCOPE_PREVIEW', '预计新增账号', '预计复用账号', '预计数据冲突'],
  ['SYNC', '实际新增账号', '实际复用账号', '数据冲突'],
])('renders named account outcomes and zero creations for %s', (mode, created, reused, conflicts) => {
  const host = context();
  const wrapper = shallowMount(DirectorySyncSummary, {
    props: {
      context: {
        ...host.value,
        refreshKey: 0,
        record: { mode, statistics: { people: 44, accountsCreated: 0, accountsReused: 44, conflicts: 1 } },
      } as never,
    },
  });
  expect(wrapper.findComponent({ name: 'UiDataTable' }).props('rows')).toEqual(
    expect.arrayContaining([
      { key: 'accountsCreated', label: created, count: 0 },
      { key: 'accountsReused', label: reused, count: 44 },
      { key: 'conflicts', label: conflicts, count: 1 },
    ]),
  );
});

it.each(['FAILED', 'PARTIAL', 'RUNNING'])(
  'guides recovery using the existing %s job contract',
  async (status) => {
    const host = context();
    const openRecord = vi.fn();
    const wrapper = shallowMount(DirectorySyncSummary, {
      global: { stubs: { ModuleReferenceRecordDetailBrowser: browserStub(openRecord) } },
      props: {
        context: {
          ...host.value,
          refreshKey: 0,
          record: {
            id: 'topic-run',
            jobRunId: 'job-run',
            policyId: 'policy-1',
            status,
            statistics: { failedPages: 1 },
            failedPages: ['people:dept:0'],
          },
        } as never,
      },
    });
    try {
      expect(wrapper.text().includes('具备重试权限时可重试')).toBe(status === 'FAILED');
      expect(wrapper.text().includes('重新发起预览或同步')).toBe(status === 'PARTIAL');
      const buttons = wrapper.findAllComponents({ name: 'UiButton' });
      expect(buttons).toHaveLength(status === 'PARTIAL' ? 2 : 1);
      await buttons[0]!.vm.$emit('click');
      expect(openRecord).toHaveBeenLastCalledWith('platform.job_run', 'job-run');
      if (status === 'PARTIAL') {
        await buttons[1]!.vm.$emit('click');
        expect(openRecord).toHaveBeenLastCalledWith('iam.tenant_identity_policy', 'policy-1');
        await wrapper.setProps({
          context: { ...host.value, refreshKey: 1, record: { status: 'PARTIAL' } } as never,
        });
        expect(wrapper.findAllComponents({ name: 'UiButton' })).toHaveLength(0);
        expect(wrapper.text()).toContain('重新发起预览或同步');
      }
    } finally {
      wrapper.unmount();
    }
  },
);

it('resolves federation page titles from the shipped Chinese and English resources', () => {
  const impact = tenantIdentityPolicyPageEnhancement.detail!.actions!.find(
    (action) => action.actionCode === 'scopeImpact',
  )!;
  const summary = directorySyncRunPageEnhancement.detail!.sections!.find(
    (section) => section.key === 'directory-results',
  )!;
  const chinese = createLanguageContext({ languageTag: 'zh-CN' });
  const english = createLanguageContext({ languageTag: 'en' });
  expect(chinese.t(impact.titleKey!)).toBe('查看范围变更影响');
  expect(chinese.t(summary.titleKey!)).toBe('同步统计');
  expect(english.t(impact.titleKey!)).toBe('View scope change impact');
  expect(english.t(summary.titleKey!)).toBe('Synchronization statistics');
});
