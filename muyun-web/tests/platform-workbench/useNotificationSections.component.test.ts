import { mount } from '@vue/test-utils';
import { defineComponent, h, nextTick, ref } from 'vue';
import { afterEach, expect, it, vi } from 'vitest';
import { createLanguageContext, type NotificationSectionChangeHandler } from '@muyun/web-core';
import type {
  NotificationSection,
  NotificationSectionCount,
} from '@/platform-workbench/notificationSections';
import { useNotificationSections } from '@/platform-workbench/useNotificationSections';

const maxDelay = 2_147_483_647;
function source(key: string) {
  return {
    key,
    title: key,
    iconName: 'check' as const,
    countLabel: () => '待处理',
    loadCount: vi.fn<NotificationSection['loadCount']>(async () => 0),
    loadItems: async () => [],
  };
}

function deferredCount() {
  let complete!: (count: NotificationSectionCount) => void;
  const promise = new Promise<NotificationSectionCount>((resolve) => {
    complete = resolve;
  });
  return { promise, complete };
}

function mountSections(...sections: NotificationSection[]) {
  let visibility: DocumentVisibilityState = 'visible';
  vi.useFakeTimers({ toFake: ['Date', 'setTimeout', 'clearTimeout'] });
  vi.setSystemTime(new Date(2026, 10, 30));
  vi.spyOn(document, 'visibilityState', 'get').mockImplementation(() => visibility);
  const context = {
    currentUser: { userId: 'same-user', tenantId: 'tenant', system: false },
    menus: [],
    language: createLanguageContext(),
  };
  const scope = ref(1);
  const connected = ref(true);
  let onEvent!: NotificationSectionChangeHandler;
  let board!: ReturnType<typeof useNotificationSections>;
  const wrapper = mount(
    defineComponent({
      setup() {
        board = useNotificationSections({
          context: () => context,
          scope: () => scope.value,
          sections: () => sections,
          connected: () => connected.value,
          subscribe: () => (handler) => {
            onEvent = handler;
            return { unsubscribe: () => {} };
          },
        });
        return () => h('div');
      },
    }),
  );
  return {
    board,
    scope,
    connected,
    push: (sectionKey: string) => onEvent({ tenantId: 'tenant', sectionKey }),
    setVisibility(value: DocumentVisibilityState) {
      visibility = value;
      document.dispatchEvent(new Event('visibilitychange'));
    },
    unmount: () => wrapper.unmount(),
  };
}

const advance = (ms = 0) => vi.advanceTimersByTimeAsync(ms);
afterEach(() => {
  vi.restoreAllMocks();
  vi.useRealTimers();
});

it('queries only the due section from response receipt and refreshes the panel revision', async () => {
  const result = deferredCount();
  const notices = source('notices');
  const workflow = source('workflow');
  notices.loadCount.mockReturnValueOnce(result.promise).mockResolvedValueOnce(1);
  workflow.loadCount.mockResolvedValue(3);
  const { board } = mountSections(notices, workflow);
  await advance(400);
  result.complete({ count: 2, refreshAfterMs: 1000 });
  await advance(999);
  expect(board.total.value).toBe(5);
  expect(notices.loadCount).toHaveBeenCalledOnce();

  await advance(1);
  expect(board.total.value).toBe(4);
  expect(board.states.value.map(({ panelRevision }) => panelRevision)).toEqual([1, 0]);
  await advance(3600_000);
  expect(notices.loadCount).toHaveBeenCalledTimes(2);
  expect(workflow.loadCount).toHaveBeenCalledOnce();
});

it('waits through the browser timer limit without querying before a distant deadline', async () => {
  const notices = source('notices');
  notices.loadCount.mockResolvedValueOnce({ count: 2, refreshAfterMs: maxDelay + 200 });
  mountSections(notices);
  await advance(maxDelay);
  expect(notices.loadCount).toHaveBeenCalledOnce();
  await advance(199);
  expect(notices.loadCount).toHaveBeenCalledOnce();
  await advance(1);
  expect(notices.loadCount).toHaveBeenCalledTimes(2);
});

it('rechecks after an expiry hint crosses the deadline in transit without polling', async () => {
  const notices = source('notices');
  let expiry = 0;
  const evaluated: number[] = [];
  notices.loadCount.mockImplementation(async () => {
    await new Promise((resolve) => setTimeout(resolve, 300));
    const now = Date.now();
    evaluated.push(now);
    expiry ||= now + 100;
    await new Promise((resolve) => setTimeout(resolve, 500));
    return now >= expiry ? 0 : { count: 1, refreshAfterMs: expiry - now };
  });
  const { board } = mountSections(notices);
  await advance(799);
  expect(evaluated).toHaveLength(1);
  await advance(1);
  expect(board.total.value).toBe(1);
  expect(board.states.value[0]?.panelRevision).toBe(0);
  await advance(100);
  expect(board.states.value[0]?.panelRevision).toBe(1);
  await advance(800);
  expect(board.total.value).toBe(0);
  await advance(100_000);
  expect(notices.loadCount).toHaveBeenCalledTimes(2);
});

it('reaches authority after asymmetric delay when an early catch-up response crosses the deadline', async () => {
  const notices = source('notices');
  let deadline = 0;
  const delays = [
    { outbound: 450, inbound: 100 },
    { outbound: 50, inbound: 500 },
  ];
  notices.loadCount.mockImplementation(async () => {
    const { outbound, inbound } = delays.shift() ?? { outbound: 50, inbound: 100 };
    await new Promise((resolve) => setTimeout(resolve, outbound));
    const remaining = deadline - Date.now();
    await new Promise((resolve) => setTimeout(resolve, inbound));
    return remaining > 0 ? { count: 1, refreshAfterMs: remaining } : 0;
  });
  const { board } = mountSections(notices);
  deadline = Date.now() + 1000;
  await advance(999);
  expect(board.total.value).toBe(1);
  await advance(2_000);
  expect(board.total.value).toBe(0);
  expect(board.states.value[0]?.panelRevision).toBe(1);
  await advance(100_000);
  expect(notices.loadCount).toHaveBeenCalledTimes(2);
});

it('catches up once when the document becomes visible after expiring in the background', async () => {
  const notices = source('notices');
  const workflow = source('workflow');
  notices.loadCount.mockResolvedValueOnce({ count: 2, refreshAfterMs: 1000 });
  const { board, setVisibility } = mountSections(notices, workflow);
  await advance(200);
  setVisibility('hidden');
  await advance(5000);
  expect(notices.loadCount).toHaveBeenCalledOnce();

  setVisibility('visible');
  await advance();
  expect(notices.loadCount).toHaveBeenCalledTimes(2);
  expect(workflow.loadCount).toHaveBeenCalledOnce();
  expect(board.states.value[0]?.panelRevision).toBe(1);
});

it.each(['push', 'reconnect'])(
  'replaces prior deadlines and in-flight hints after %s refresh',
  async (event) => {
    const stale = deferredCount();
    const notices = source('notices');
    notices.loadCount
      .mockResolvedValueOnce({ count: 2, refreshAfterMs: 100 })
      .mockReturnValueOnce(stale.promise)
      .mockResolvedValueOnce({ count: 3 });
    const { board, connected, push } = mountSections(notices);
    const invalidate = async () => {
      if (event === 'push') {
        push('notices');
      } else {
        connected.value = false;
        await nextTick();
        connected.value = true;
        await nextTick();
      }
    };

    await advance(50);
    await invalidate();
    await advance(50);
    expect(notices.loadCount).toHaveBeenCalledOnce();
    await advance(25);
    expect(notices.loadCount).toHaveBeenCalledTimes(2);
    await invalidate();
    stale.complete({ count: 99, refreshAfterMs: 1 });
    await advance(30);
    expect(board.total.value).toBe(2);
    expect(notices.loadCount).toHaveBeenCalledTimes(2);
    await advance(45);
    expect(board.total.value).toBe(3);
    await advance(5000);
    expect(notices.loadCount).toHaveBeenCalledTimes(3);
    expect(board.states.value[0]?.panelRevision).toBe(2);
  },
);

it('cleans up old-identity deadlines and late responses, including on unmount', async () => {
  const stale = deferredCount();
  const notices = source('notices');
  const messages = source('messages');
  notices.loadCount.mockResolvedValueOnce({ count: 2, refreshAfterMs: 500 });
  messages.loadCount.mockReturnValueOnce(stale.promise);
  messages.loadCount.mockResolvedValueOnce({ count: 1, refreshAfterMs: 600 });
  const { board, scope, unmount } = mountSections(notices, messages);
  await advance(100);

  scope.value++;
  await nextTick();
  stale.complete({ count: 99, refreshAfterMs: 1 });
  await advance(500);
  expect(notices.loadCount).toHaveBeenCalledTimes(2);
  expect(messages.loadCount).toHaveBeenCalledTimes(2);
  expect(messages.loadCount.mock.calls[0]![0].signal.aborted).toBe(true);
  expect(board.total.value).toBe(1);
  expect(board.states.value.map(({ panelRevision }) => panelRevision)).toEqual([0, 0]);

  unmount();
  await advance(10_000);
  expect(messages.loadCount).toHaveBeenCalledTimes(2);
  expect(vi.getTimerCount()).toBe(0);
});

it('coalesces panel entry with a queued push or a count still in progress', async () => {
  const first = deferredCount();
  const notices = source('notices');
  notices.loadCount.mockReturnValueOnce(first.promise);
  const { board, push } = mountSections(notices);
  board.calibrateOnEntry('notices');
  await advance(75);
  expect(notices.loadCount).toHaveBeenCalledOnce();

  first.complete({ count: 2, refreshAfterMs: 1000 });
  await advance();
  push('notices');
  board.calibrateOnEntry('notices');
  board.calibrateOnEntry('notices');
  await advance(75);
  expect(notices.loadCount).toHaveBeenCalledTimes(2);
  expect(board.states.value[0]?.panelRevision).toBe(0);
  expect(vi.getTimerCount()).toBe(0);
});
