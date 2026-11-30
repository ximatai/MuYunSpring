import type {
  BusinessNotificationSession,
  NotificationSectionChangeHandler,
  RealtimeClientOptions,
  RealtimeSubscription,
} from '@muyun/web-core';
import type { WebBusinessNotification } from '@muyun/web-contracts';
import { afterEach, expect, it, vi } from 'vitest';

const unsubscribe = vi.fn();
const sectionChannel = {
  destination: '/user/queue/platform/notification-section-changes',
  type: 'platform.notification-section-changed',
};
const realtimeClient = {
  connect: vi.fn(async () => undefined),
  disconnect: vi.fn(async () => undefined),
  publish: vi.fn(),
  state: vi.fn(() => 'connected'),
  subscribe: vi.fn<(channel: unknown, handler: NotificationSectionChangeHandler) => RealtimeSubscription>(
    () => ({ unsubscribe }),
  ),
};
const createRealtimeClient = vi.fn<(options: RealtimeClientOptions) => typeof realtimeClient>(
  () => realtimeClient,
);
let notificationHandler: ((notification: WebBusinessNotification) => void) | undefined;
vi.mock('@muyun/web-core', () => ({
  createDataChangeDispatcher: () => ({ subscribe: vi.fn(), dispatch: vi.fn() }),
  createRealtimeClient,
  connectRealtimeBusinessEvents: () => ({ unsubscribe }),
  connectRealtimeBusinessNotifications: (
    _client: unknown,
    handler: (notification: WebBusinessNotification) => void,
  ) => {
    notificationHandler = handler;
    return { unsubscribe };
  },
  connectRealtimeDataChanges: () => ({ unsubscribe }),
  connectRealtimeUserNotifications: () => ({ unsubscribe }),
  sessionActivityCommand: 'session-activity',
  userNotificationSectionChangeChannel: sectionChannel,
}));

const {
  connectAppRealtime,
  disconnectAppRealtime,
  subscribeAppNotificationSectionChanges,
  subscribeAppRealtimeReconnect,
} = await import('@/platform-admin-runtime/realtime.ts');

afterEach(async () => {
  await disconnectAppRealtime();
  vi.clearAllMocks();
});

it('owns one realtime connection, forwards consumer runtime configuration, and releases it idempotently', async () => {
  const connection = connectAppRealtime({
    baseUrl: 'https://api.example.test',
    token: 'consumer-token',
  });

  expect(createRealtimeClient).toHaveBeenCalledWith(
    expect.objectContaining({
      baseUrl: 'https://api.example.test',
      token: 'consumer-token',
    }),
  );
  expect(() => connectAppRealtime()).toThrow('App realtime is already connected');

  await connection.disconnect();
  await connection.disconnect();

  expect(realtimeClient.disconnect).toHaveBeenCalledTimes(1);
  expect(unsubscribe).toHaveBeenCalledTimes(5);
  expect(() => connectAppRealtime()).not.toThrow();
});

it('connects without binding a shared record topic', () => {
  connectAppRealtime({ token: 'consumer-token' });
  expect(realtimeClient.subscribe.mock.calls.map(([channel]) => channel)).toEqual([sectionChannel]);
});

it('binds notification recovery to connected state, transport loss, and identity disposal', async () => {
  const session: BusinessNotificationSession = {
    register: vi.fn(),
    receive: vi.fn(),
    dismiss: vi.fn(),
    snapshot: vi.fn(() => []),
    recover: vi.fn(async () => {}),
    cancelRecovery: vi.fn(),
    dispose: vi.fn(),
  };
  const connection = connectAppRealtime({ token: 'identity-a', notificationSession: session });
  const onStateChange = createRealtimeClient.mock.lastCall![0].onStateChange!;
  onStateChange('connected');
  onStateChange('reconnecting');
  onStateChange('connected');
  expect(session.recover).toHaveBeenCalledTimes(2);
  expect(session.cancelRecovery).toHaveBeenCalledOnce();
  const notification: WebBusinessNotification = {
    id: 'one',
    code: 'sample',
    title: 'Title',
    content: 'Content',
    dismissible: true,
    actions: [],
  };
  notificationHandler!(notification);
  expect(session.receive).toHaveBeenCalledWith(notification);
  onStateChange('unauthorized');
  expect(session.dispose).toHaveBeenCalledOnce();
  await connection.disconnect();
  expect(session.dispose).toHaveBeenCalledTimes(2);
});

it('forwards private section changes on the current connection and ignores a disconnected connection', async () => {
  const receive = vi.fn();
  const subscription = subscribeAppNotificationSectionChanges(receive);
  try {
    const first = connectAppRealtime({ token: 'identity-a' });
    const previous = realtimeClient.subscribe.mock.lastCall![1];
    const event = { tenantId: 'tenant-a', sectionKey: 'iam.workflow_workbench.todo' };
    previous(event);
    expect(receive).toHaveBeenCalledWith(event);

    await first.disconnect();
    connectAppRealtime({ token: 'identity-b' });
    previous(event);
    expect(receive).toHaveBeenCalledOnce();
    realtimeClient.subscribe.mock.lastCall![1](event);
    expect(receive).toHaveBeenCalledTimes(2);

    subscription.unsubscribe();
    realtimeClient.subscribe.mock.lastCall![1](event);
    expect(receive).toHaveBeenCalledTimes(2);
  } finally {
    subscription.unsubscribe();
  }
});

it('publishes recovery once per outage and isolates callback failures and disconnected identities', async () => {
  const bad = vi.fn(() => {
    throw new Error('Page callback failed');
  });
  const rejected = vi.fn(async () => {
    throw new Error('Async page callback failed');
  });
  const good = vi.fn();
  const badSubscription = subscribeAppRealtimeReconnect(bad);
  const rejectedSubscription = subscribeAppRealtimeReconnect(rejected);
  const goodSubscription = subscribeAppRealtimeReconnect(good);
  try {
    const connection = connectAppRealtime({ token: 'identity-a' });
    const previous = createRealtimeClient.mock.lastCall![0].onStateChange!;
    previous('connected');
    previous('connected');
    await Promise.resolve();
    expect(good).not.toHaveBeenCalled();
    previous('reconnecting');
    previous('connected');
    previous('connected');
    await Promise.resolve();
    expect(bad).toHaveBeenCalledOnce();
    expect(rejected).toHaveBeenCalledOnce();
    expect(good).toHaveBeenCalledOnce();
    previous('reconnecting');
    previous('connected');
    await connection.disconnect();
    connectAppRealtime({ token: 'identity-b' });
    previous('connected');
    const current = createRealtimeClient.mock.lastCall![0].onStateChange!;
    current('connected');
    await Promise.resolve();
    expect(good).toHaveBeenCalledOnce();
    current('reconnecting');
    current('connected');
    goodSubscription.unsubscribe();
    await Promise.resolve();
    expect(good).toHaveBeenCalledOnce();
    expect(bad).toHaveBeenCalledTimes(2);
  } finally {
    badSubscription.unsubscribe();
    rejectedSubscription.unsubscribe();
    goodSubscription.unsubscribe();
  }
});
