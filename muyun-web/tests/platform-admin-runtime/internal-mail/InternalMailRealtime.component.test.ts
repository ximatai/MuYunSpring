import { flushPromises, mount } from '@vue/test-utils';
import { defineComponent, h, KeepAlive, ref } from 'vue';
import { createMemoryHistory, createRouter } from 'vue-router';
import { expect, it, vi } from 'vitest';
import type { WebNotificationSectionChange } from '@muyun/web-contracts';
import {
  provideModuleContextConfig,
  type HttpRequestOptions,
  type RealtimeClientOptions,
  type RealtimeConnectionState,
} from '@muyun/web-core';
import StaticRoutePageHost from '@/app/StaticRoutePageHost.vue';
import { provideCurrentUserContext } from '@/platform-admin-runtime/currentUserContext';
import { connectAppRealtime } from '@/platform-admin-runtime/realtime';
import InternalMailView from '@/views/InternalMailView.vue';

const transport = vi.hoisted(() => ({
  handler: undefined as ((event: WebNotificationSectionChange) => void) | undefined,
  changeState: undefined as RealtimeClientOptions['onStateChange'],
}));
vi.mock('@muyun/web-core', async (importOriginal) => {
  const core = await importOriginal<typeof import('@muyun/web-core')>();
  return {
    ...core,
    createRealtimeClient(options: RealtimeClientOptions) {
      let state: RealtimeConnectionState = 'idle';
      transport.changeState = (next) => {
        state = next;
        options.onStateChange?.(next);
      };
      return {
        connect: async () => {},
        disconnect: async () => {},
        state: () => state,
        publish: () => {},
        subscribe(channel: unknown, handler: (event: WebNotificationSectionChange) => void) {
          if (channel === core.userNotificationSectionChangeChannel) transport.handler = handler;
          return {
            unsubscribe() {
              if (handler === transport.handler) transport.handler = undefined;
            },
          };
        },
      };
    },
  };
});

const tenantId = 'tenant-a';
const sectionKey = 'platform.internal_mail';
const route = '/platform/internal-mail?mailId=first';
const instant = '2026-11-30T01:00:00Z';
const sender = { id: 'sender', username: 'sender' };

function changed(event = { tenantId, sectionKey }) {
  transport.handler?.(event);
}

function pageOf(subject: string) {
  return {
    records: [{ id: 'first', subject, sender, activityAt: instant, unread: false, box: 'INBOX' }],
    pages: 1,
  };
}

it('reloads only the active mailbox on reconnect, section changes and KeepAlive return', async () => {
  const other = { render: () => h('p', 'Another tab') };
  const router = createRouter({
    history: createMemoryHistory(),
    routes: [
      {
        path: '/platform/internal-mail',
        component: InternalMailView,
        meta: { moduleAlias: sectionKey, layout: 'workspace' },
      },
      { path: '/other', component: other },
    ],
  });
  await router.push(route);

  const listRequests: HttpRequestOptions[] = [];
  const open = vi.fn(() => ({
    id: 'first',
    message: {
      subject: 'First subject',
      body: 'Body opened once',
      sender,
      sentAt: instant,
      receiptMode: 'NONE',
      receipts: [],
      replies: [],
    },
  }));
  let serverPage = pageOf('First subject');
  let releaseList!: (value: ReturnType<typeof pageOf>) => void;
  const delayedList = new Promise<ReturnType<typeof pageOf>>((resolve) => {
    releaseList = resolve;
  });
  let delay = false;

  const host = defineComponent({
    setup() {
      provideCurrentUserContext(ref({ userId: 'reader', tenantId, system: false }));
      provideModuleContextConfig({
        http: {
          async request<T>(request: HttpRequestOptions) {
            if (request.path.endsWith('/inbox/first/open')) return open() as T;
            if (request.path.endsWith('/inbox/page')) {
              listRequests.push(request);
              return (delay ? await delayedList : serverPage) as T;
            }
            throw new Error(`Unexpected request ${request.path}`);
          },
        },
      });
      return () => {
        const route = router.currentRoute.value;
        return h(KeepAlive, null, () =>
          h(StaticRoutePageHost, {
            key: route.path,
            route,
            component: route.path === '/other' ? other : InternalMailView,
          }),
        );
      };
    },
  });
  const connection = connectAppRealtime();
  const wrapper = mount(host, { global: { plugins: [router] } });
  try {
    await flushPromises();
    expect(wrapper.text()).toContain('Body opened once');
    expect(open).toHaveBeenCalledOnce();

    await wrapper
      .findAll('button')
      .find((button) => button.text().replace(/\s+/g, '') === '返回')!
      .trigger('click');
    await flushPromises();
    let requestsBefore = listRequests.length;
    transport.changeState?.('connected');
    await flushPromises();
    expect(listRequests).toHaveLength(requestsBefore);

    serverPage = pageOf('Recovered list subject');
    transport.changeState?.('reconnecting');
    await flushPromises();
    expect(listRequests).toHaveLength(requestsBefore);
    transport.changeState?.('connected');
    await flushPromises();
    requestsBefore++;
    expect(listRequests).toHaveLength(requestsBefore);
    expect(wrapper.text()).toContain('Recovered list subject');
    expect(open).toHaveBeenCalledOnce();

    changed({ tenantId: 'other-tenant', sectionKey });
    changed({ tenantId, sectionKey: 'announcements' });
    await flushPromises();
    expect(listRequests).toHaveLength(requestsBefore);

    delay = true;
    changed();
    await flushPromises();
    expect(listRequests).toHaveLength(requestsBefore + 1);
    const pending = listRequests.at(-1)!;
    await router.push('/other');
    await flushPromises();
    expect(wrapper.text()).toContain('Another tab');

    expect(pending.signal?.aborted).toBe(true);

    requestsBefore = listRequests.length;
    delay = false;
    serverPage = pageOf('New subject while hidden');
    transport.changeState?.('reconnecting');
    transport.changeState?.('connected');
    changed();
    releaseList(pageOf('Late stale subject'));
    await flushPromises();
    expect(listRequests).toHaveLength(requestsBefore);
    expect(open).toHaveBeenCalledOnce();

    await router.push(route);
    await flushPromises();

    expect(listRequests).toHaveLength(requestsBefore + 1);
    expect(open).toHaveBeenCalledOnce();
    expect(wrapper.text()).toContain('New subject while hidden');
    expect(wrapper.text()).not.toContain('Late stale subject');

    for (let pass = 0; pass < 2; pass++) {
      await router.push('/other');
      await flushPromises();

      await router.push(route);
      await flushPromises();

      const requestCount = listRequests.length;
      changed();
      await flushPromises();
      expect(listRequests).toHaveLength(requestCount + 1);
      expect(open).toHaveBeenCalledOnce();
    }
  } finally {
    wrapper.unmount();
    await connection.disconnect();
  }
  expect(transport.handler).toBeUndefined();
});
