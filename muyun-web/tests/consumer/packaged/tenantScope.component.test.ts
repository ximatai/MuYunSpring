import { readFileSync } from 'node:fs';
import * as Vue from 'vue';
import { flushPromises, mount } from '@vue/test-utils';
import { afterEach, beforeAll, expect, it, vi } from 'vitest';
import type * as Consumer from '../../../src/consumer';
import type TenantScopedOverviewExample from '../../../examples/business-web/src/views/TenantScopedOverviewExample.vue';

type Sdk = Pick<
  typeof Consumer,
  | 'TenantScopeExplorer'
  | 'ManagementExplorerColumn'
  | 'createHttpClient'
  | 'useTenantScope'
  | 'isHttpStreamClient'
> & {
  TenantScopedOverviewExample: typeof TenantScopedOverviewExample;
};
let sdk: Sdk;
beforeAll(() => {
  const bundle = process.env.MUYUN_CONSUMER_CONTRACT_BUNDLE;
  if (!bundle) throw new Error('Run through npm run verify:consumer.');
  sdk = new Function('Vue', `${readFileSync(bundle, 'utf8')}\nreturn MuyunConsumerContract;`)(Vue);
});
afterEach(() => {
  vi.unstubAllGlobals();
  sessionStorage.clear();
});

const admin = { userId: 'system-a', system: true };
const tenants = [
  { id: 'tenant-a', title: 'Tenant A' },
  { id: 'tenant-b', title: 'Tenant B' },
];
function transport(
  overview: (request: Request) => Response | Promise<Response>,
  tenantQuery?: (query: { quickSearch?: string }) => Response,
  tenantRuntime?: () => Response,
) {
  const requests: Request[] = [];
  vi.stubGlobal('fetch', async (input: RequestInfo | URL, init?: RequestInit) => {
    const request = new Request(input, init);
    requests.push(request);
    const path = new URL(request.url).pathname;
    if (path === '/platform.module/iam.tenant/reference-context')
      return (
        tenantRuntime?.() ??
        Response.json({ moduleAlias: 'iam.tenant', capabilities: [], abilities: ['crud'], actions: [] })
      );
    if (path === '/iam.tenant/navigator/reference/query') {
      const query = await request.json();
      if (tenantQuery) return tenantQuery(query);
      const records = tenants.filter((item) => item.title.includes(query.quickSearch ?? ''));
      return Response.json({
        records,
        total: records.length,
        totalKnown: true,
        pages: 1,
        pageNum: 1,
        pageSize: 200,
      });
    }
    if (path === '/business.overview') return overview(request);
    throw new Error(`Unexpected request: ${path}`);
  });
  return { http: sdk.createHttpClient({ baseUrl: 'http://api.local' }), requests };
}
function businessRequests(requests: Request[]) {
  return requests.filter((item) => item.url.endsWith('/business.overview'));
}

it('consumes public components with reference candidates, selection, refresh and collapse', async () => {
  const { http, requests } = transport((request) =>
    Response.json({ tenant: request.headers.get('X-MuYun-Tenant-Id') }),
  );
  const wrapper = mount(sdk.TenantScopedOverviewExample, {
    props: { http, overviewPath: '/business.overview' },
  });
  await flushPromises();
  expect(requests).toHaveLength(0);
  expect(wrapper.findComponent(sdk.TenantScopeExplorer).exists()).toBe(false);
  await wrapper.setProps({ currentUser: admin });
  await flushPromises();
  expect(wrapper.text()).toContain('Tenant A');
  expect(businessRequests(requests)).toHaveLength(0);
  await wrapper.get('[title="Tenant A"]').trigger('click');
  await flushPromises();
  expect(businessRequests(requests)[0]?.headers.get('X-MuYun-Tenant-Id')).toBe('tenant-a');
  expect(wrapper.get('pre').text()).toContain('tenant-a');

  await wrapper.get('button[aria-label="刷新：管理范围"]').trigger('click');
  await flushPromises();
  expect(requests.filter((item) => item.url.endsWith('/navigator/reference/query'))).toHaveLength(2);
  expect(
    requests
      .filter((item) => !item.url.endsWith('/business.overview'))
      .every((item) => !item.headers.has('X-MuYun-Tenant-Id')),
  ).toBe(true);
  await wrapper.get('button[title="搜索管理范围"]').trigger('click');
  await wrapper.get('input').setValue('Tenant B');
  await flushPromises();
  expect(wrapper.text()).toContain('Tenant B');
  expect(wrapper.text()).not.toContain('Tenant A');
  expect(businessRequests(requests)).toHaveLength(1);

  expect(wrapper.findComponent(sdk.ManagementExplorerColumn).exists()).toBe(true);
  await wrapper.get('button[title="收起管理范围"]').trigger('click');
  expect(wrapper.find('.management-explorer-column--collapsed').exists()).toBe(true);
});

it('pins ordinary users to their own tenant and pauses when that tenant is missing', async () => {
  const { http, requests } = transport((request) =>
    Response.json({ tenant: request.headers.get('X-MuYun-Tenant-Id') }),
  );
  const wrapper = mount(sdk.TenantScopedOverviewExample, {
    props: {
      http,
      overviewPath: '/business.overview',
      currentUser: { userId: 'user-a', system: false, tenantId: 'own' },
    },
  });
  await flushPromises();
  expect(wrapper.findComponent(sdk.TenantScopeExplorer).exists()).toBe(false);
  expect(requests).toHaveLength(1);
  expect(requests[0]?.headers.get('X-MuYun-Tenant-Id')).toBe('own');
  await wrapper.setProps({ currentUser: { userId: 'user-a', system: false } });
  expect(wrapper.find('pre').exists()).toBe(false);
  await flushPromises();
  expect(requests).toHaveLength(1);
  await wrapper.setProps({ currentUser: { userId: 'user-a', system: false, tenantId: '  ' } });
  await flushPromises();
  expect(wrapper.find('pre').exists()).toBe(false);
  expect(requests).toHaveLength(1);
});

it('starts a new read when the account changes within the same tenant', async () => {
  const pending: Array<{ request: Request; resolve: (response: Response) => void }> = [];
  const { http } = transport(
    (request) => new Promise<Response>((resolve) => pending.push({ request, resolve })),
  );
  const wrapper = mount(sdk.TenantScopedOverviewExample, {
    props: {
      http,
      overviewPath: '/business.overview',
      currentUser: { userId: 'user-a', system: false, tenantId: 'own' },
    },
  });
  await flushPromises();
  await wrapper.setProps({ currentUser: { userId: 'user-b', system: false, tenantId: 'own' } });
  expect(pending).toHaveLength(2);
  expect(pending[0]?.request.signal.aborted).toBe(true);
  expect(pending[1]?.request.headers.get('X-MuYun-Tenant-Id')).toBe('own');
  pending[1]!.resolve(Response.json({ viewer: 'user-b' }));
  await flushPromises();
  pending[0]!.resolve(Response.json({ viewer: 'user-a' }));
  await flushPromises();
  expect(wrapper.get('pre').text()).toContain('user-b');
  expect(wrapper.get('pre').text()).not.toContain('user-a');
});

it('only sends the settled identity, transport and endpoint after a host update', async () => {
  const { http, requests } = transport(() => Response.json({ viewer: 'old-account' }));
  const wrapper = mount(sdk.TenantScopedOverviewExample, {
    props: {
      http,
      overviewPath: '/business.overview',
      currentUser: { userId: 'user-a', system: false, tenantId: 'tenant-a' },
    },
  });
  await flushPromises();
  expect(wrapper.get('pre').text()).toContain('old-account');
  const request = vi.fn().mockResolvedValue({ viewer: 'new-account' });
  await wrapper.setProps({
    currentUser: { userId: 'user-b', system: false, tenantId: 'tenant-b' },
    http: { request },
    overviewPath: '/new.overview',
  });
  await flushPromises();
  expect(requests).toHaveLength(1);
  expect(request).toHaveBeenCalledExactlyOnceWith(
    expect.objectContaining({ path: '/new.overview', headers: { 'X-MuYun-Tenant-Id': 'tenant-b' } }),
  );
  expect(wrapper.get('pre').text()).toContain('new-account');
});

it.each([false, true])(
  'clears old facts and ignores obsolete success/error responses: %s',
  async (lateFailure) => {
    const pending: Array<{ request: Request; resolve: (response: Response) => void }> = [];
    const { http, requests } = transport(
      (request) => new Promise<Response>((resolve) => pending.push({ request, resolve })),
    );
    const wrapper = mount(sdk.TenantScopedOverviewExample, {
      props: { http, overviewPath: '/business.overview', currentUser: admin },
    });
    await flushPromises();
    const explorer = wrapper.getComponent(sdk.TenantScopeExplorer);
    explorer.vm.$emit('select', tenants[0]);
    await flushPromises();
    explorer.vm.$emit('select', tenants[1]);
    await Vue.nextTick();
    expect(pending[0]?.request.signal.aborted).toBe(true);
    expect(wrapper.find('pre').exists()).toBe(false);
    pending[1]!.resolve(Response.json({ tenant: 'tenant-b' }));
    await flushPromises();
    pending[0]!.resolve(
      lateFailure
        ? Response.json({ message: 'Old request failed' }, { status: 500 })
        : Response.json({ tenant: 'tenant-a' }),
    );
    await flushPromises();
    expect(wrapper.get('pre').text()).toContain('tenant-b');
    expect(wrapper.find('[role="alert"]').exists()).toBe(false);
    explorer.vm.$emit('deselect');
    await Vue.nextTick();
    expect(wrapper.find('pre').exists()).toBe(false);
    expect(businessRequests(requests)).toHaveLength(2);

    explorer.vm.$emit('select', tenants[0]);
    await flushPromises();
    await wrapper.setProps({ currentUser: undefined });
    expect(pending[2]?.request.signal.aborted).toBe(true);
    pending[2]!.resolve(Response.json({ tenant: 'previous-account' }));
    await flushPromises();
    expect(wrapper.find('pre').exists()).toBe(false);
    expect(wrapper.findComponent(sdk.TenantScopeExplorer).exists()).toBe(false);
    expect(wrapper.text()).toContain('等待身份加载');
  },
);

it.each(['runtime', 'query'] as const)(
  'auto-selects after a failed %s is retried and leaves an explicit clear in effect',
  async (failure) => {
    let directoryAvailable = false;
    const { http, requests } = transport(
      (request) => Response.json({ tenant: request.headers.get('X-MuYun-Tenant-Id') }),
      () =>
        directoryAvailable || failure !== 'query'
          ? Response.json({
              records: [tenants[0]],
              total: 1,
              totalKnown: true,
              pages: 1,
              pageNum: 1,
              pageSize: 200,
            })
          : Response.json({ message: 'Directory unavailable' }, { status: 503 }),
      () =>
        directoryAvailable || failure !== 'runtime'
          ? Response.json({ moduleAlias: 'iam.tenant', capabilities: [], abilities: ['crud'], actions: [] })
          : Response.json({ message: 'Directory runtime unavailable' }, { status: 503 }),
    );
    const wrapper = mount(sdk.TenantScopedOverviewExample, {
      props: { http, overviewPath: '/business.overview', currentUser: admin },
    });
    try {
      await flushPromises();
      expect(businessRequests(requests)).toHaveLength(0);
      directoryAvailable = true;
      await wrapper.get('button[aria-label="刷新：管理范围"]').trigger('click');
      await flushPromises();
      expect(wrapper.get('pre').text()).toContain('tenant-a');
      expect(businessRequests(requests)).toHaveLength(1);

      wrapper.getComponent(sdk.TenantScopeExplorer).vm.$emit('deselect');
      await Vue.nextTick();
      expect(wrapper.find('pre').exists()).toBe(false);
      await wrapper.get('button[aria-label="刷新：管理范围"]').trigger('click');
      await flushPromises();
      expect(businessRequests(requests)).toHaveLength(1);
      expect(wrapper.text()).toContain('请选择执行租户');
    } finally {
      wrapper.unmount();
    }
  },
);

it('exposes a business client only for a valid scope and revokes it through context changes and disposal', async () => {
  const currentUser = Vue.ref<Consumer.CurrentUser>();
  const contextKey = Vue.ref('first-login');
  const blocked = Vue.ref(false);
  const { http, requests } = transport(() => Response.json({ ok: true }));
  let scope!: Consumer.TenantScope;
  const wrapper = mount(
    Vue.defineComponent({
      setup() {
        scope = sdk.useTenantScope({ currentUser, http, contextKey, blocked });
        return () => null;
      },
    }),
  );
  expect(scope.session.value).toBeUndefined();

  currentUser.value = admin;
  const beforeLoginChange = scope.explorer.value!;
  expect(scope.session.value).toBeUndefined();
  await expect(beforeLoginChange.props.context.http.request({ path: '/business.overview' })).rejects.toThrow(
    'Tenant selector only supports tenant directory requests',
  );
  expect(businessRequests(requests)).toHaveLength(0);
  beforeLoginChange.on.select(tenants[0]!);
  const oldSession = scope.session.value!;
  expect(oldSession.tenantId).toBe('tenant-a');
  await oldSession.http.request({
    path: '/business.overview',
    headers: { 'x-muyun-tenant-id': 'other-tenant' },
  });
  expect(businessRequests(requests)[0]?.headers.get('X-MuYun-Tenant-Id')).toBe('tenant-a');

  blocked.value = true;
  beforeLoginChange.on.deselect();
  expect(scope.session.value).toBe(oldSession);
  contextKey.value = 'new-login';
  expect(oldSession.signal.aborted).toBe(true);
  expect(scope.session.value).toBeUndefined();
  expect(scope.explorer.value?.key).not.toBe(beforeLoginChange.key);
  await expect(oldSession.http.request({ path: '/business.overview' })).rejects.toMatchObject({
    name: 'AbortError',
  });
  blocked.value = false;
  beforeLoginChange.on.select(tenants[0]!);
  scope.explorer.value?.on.select({ id: '  ' });
  expect(scope.session.value).toBeUndefined();
  expect(businessRequests(requests)).toHaveLength(1);

  currentUser.value = { userId: 'ordinary', system: false, tenantId: 'fixed' };
  expect(scope.explorer.value).toBeUndefined();
  const newest = scope.session.value!;
  expect(newest.tenantId).toBe('fixed');
  wrapper.unmount();
  expect(newest.signal.aborted).toBe(true);
  await expect(newest.http.request({ path: '/business.overview' })).rejects.toMatchObject({
    name: 'AbortError',
  });
});

it.each(['tenant', 'identity'] as const)(
  'interrupts an already opened business stream after a %s change even when the transport ignores cancellation',
  async (changed) => {
    let upstream!: ReadableStreamDefaultController<Uint8Array>;
    const cancelUpstream = vi.fn();
    const source = new ReadableStream<Uint8Array>({
      start(controller) {
        upstream = controller;
      },
      cancel: cancelUpstream,
    });
    const { http } = transport(() => Response.json({ ok: true }));
    const stream = vi.fn<Consumer.StreamingHttpClient['stream']>(async () => source);
    const streamHttp: Consumer.StreamingHttpClient = { ...http, stream };
    const currentUser = Vue.ref<Consumer.CurrentUser>(admin);
    let scope!: Consumer.TenantScope;
    const wrapper = mount(
      Vue.defineComponent({
        setup() {
          scope = sdk.useTenantScope({ currentUser, http: streamHttp });
          return () => null;
        },
      }),
    );
    try {
      scope.explorer.value!.on.select(tenants[0]!);
      const oldClient = scope.session.value!.http;
      if (!sdk.isHttpStreamClient(oldClient)) throw new Error('Expected a scoped streaming client');
      const opened = await oldClient.stream({ path: '/business.overview' });
      expect(stream.mock.calls[0]?.[0].headers).toEqual({ 'X-MuYun-Tenant-Id': 'tenant-a' });
      const reader = opened.getReader();
      const first = reader.read();
      upstream.enqueue(Uint8Array.of(1));
      await expect(first).resolves.toEqual({ done: false, value: Uint8Array.of(1) });
      const pending = expect(reader.read()).rejects.toMatchObject({ name: 'AbortError' });

      if (changed === 'tenant') scope.explorer.value!.on.select(tenants[1]!);
      else currentUser.value = { userId: 'other', system: true };

      await pending;
      await expect(reader.read()).rejects.toMatchObject({ name: 'AbortError' });
      await expect(oldClient.stream({ path: '/business.overview' })).rejects.toMatchObject({
        name: 'AbortError',
      });
      expect(stream).toHaveBeenCalledTimes(1);
      expect(cancelUpstream).toHaveBeenCalledExactlyOnceWith(expect.objectContaining({ name: 'AbortError' }));
      expect(source.locked).toBe(false);
    } finally {
      wrapper.unmount();
    }
  },
);
