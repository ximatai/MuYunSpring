import {
  createDataChangeDispatcher,
  createRealtimeClient,
  connectRealtimeBusinessEvents,
  connectRealtimeBusinessNotifications,
  connectRealtimeDataChanges,
  connectRealtimeUserNotifications,
  sessionActivityCommand,
  userNotificationSectionChangeChannel,
  type NotificationSectionChangeHandler,
  type BusinessNotificationSession,
  type RealtimeClient,
  type RealtimeConnectionState,
} from '@muyun/web-core';
import type {
  WebBusinessRealtimeEvent,
  WebBusinessNotification,
  WebCommittedChangeSet,
  WebUserNotification,
} from '@muyun/web-contracts';
import { effectiveAuthToken } from './authSession';

export const appDataChangeDispatcher = createDataChangeDispatcher();
type ReconnectHandler = () => void | Promise<void>;
const reconnectHandlers = new Set<ReconnectHandler>();
const notificationSectionChangeHandlers = new Set<NotificationSectionChangeHandler>();
const businessEventHandlers = new Set<(event: WebBusinessRealtimeEvent) => void | Promise<void>>();
let activeAppRealtimeConnection: AppRealtimeConnection | undefined;
const ACTIVITY_REPORT_INTERVAL_MS = 30_000;

export interface AppRealtimeOptions {
  /** Backend origin supplied by the consuming App at runtime. */
  baseUrl?: string;
  /** Current authentication token supplied by the consuming App at runtime. */
  token?: string;
  onUnauthorized?: () => void;
  onUserNotification?: (notification: WebUserNotification) => void;
  /** Owned by this connection; disposed on disconnect or lost authentication. */
  notificationSession?: BusinessNotificationSession;
  onBusinessNotification?: (notification: WebBusinessNotification) => void;
  onStateChange?: (state: RealtimeConnectionState) => void;
}

export interface AppRealtimeConnection {
  disconnect(): Promise<void>;
}

function createAppRealtimeClient(options: AppRealtimeOptions = {}) {
  return createRealtimeClient({
    baseUrl: options.baseUrl ?? import.meta.env.VITE_MUYUN_API_BASE_URL,
    token: options.token ?? effectiveAuthToken(import.meta.env.VITE_MUYUN_AUTH_TOKEN),
    onStateChange: (state) => {
      if (state === 'connected') void options.notificationSession?.recover();
      if (['reconnecting', 'disconnected', 'failed'].includes(state))
        options.notificationSession?.cancelRecovery();
      if (state === 'unauthorized') options.notificationSession?.dispose();
      options.onStateChange?.(state);
      if (state === 'unauthorized') {
        options.onUnauthorized?.();
      }
    },
  });
}

export function connectAppRealtime(options: AppRealtimeOptions = {}) {
  if (activeAppRealtimeConnection) {
    throw new Error(
      'App realtime is already connected. Disconnect the active connection before reconnecting.',
    );
  }
  let disconnected = false;
  let wasConnected = false;
  let previousState: RealtimeConnectionState | undefined;
  const realtime = createAppRealtimeClient({
    ...options,
    onStateChange(state) {
      if (disconnected) return;
      const recovered = state === 'connected' && wasConnected && previousState !== 'connected';
      if (state === 'connected') wasConnected = true;
      previousState = state;
      options.onStateChange?.(state);
      if (recovered) {
        void Promise.allSettled(
          [...reconnectHandlers].map((handler) =>
            Promise.resolve().then(() => {
              if (!disconnected && reconnectHandlers.has(handler)) return handler();
            }),
          ),
        );
      }
    },
  });
  const dataChangeSubscription = connectRealtimeDataChanges(realtime, appDataChangeDispatcher);
  const userNotificationSubscription = connectRealtimeUserNotifications(realtime, (notification) => {
    options.onUserNotification?.(notification);
  });
  const businessNotificationSubscription = connectRealtimeBusinessNotifications(realtime, (notification) => {
    options.notificationSession?.receive(notification);
    options.onBusinessNotification?.(notification);
  });
  const businessEventSubscription = connectRealtimeBusinessEvents(realtime, (event) => {
    for (const handler of businessEventHandlers) {
      void handler(event);
    }
  });
  const notificationSectionSubscription = realtime.subscribe(
    userNotificationSectionChangeChannel,
    (event) => {
      if (
        disconnected ||
        realtime.state() !== 'connected' ||
        typeof event?.sectionKey !== 'string' ||
        (event.tenantId !== null && typeof event.tenantId !== 'string')
      )
        return;
      for (const handler of notificationSectionChangeHandlers) handler(event);
    },
  );
  const activityReporter = createSessionActivityReporter(realtime);
  activityReporter.start();
  void realtime.connect();
  const connection: AppRealtimeConnection = {
    async disconnect() {
      if (disconnected) {
        return;
      }
      disconnected = true;
      options.notificationSession?.dispose();
      dataChangeSubscription.unsubscribe();
      userNotificationSubscription.unsubscribe();
      businessNotificationSubscription.unsubscribe();
      businessEventSubscription.unsubscribe();
      notificationSectionSubscription.unsubscribe();
      activityReporter.stop();
      if (activeAppRealtimeConnection === connection) {
        activeAppRealtimeConnection = undefined;
      }
      await realtime.disconnect();
    },
  };
  activeAppRealtimeConnection = connection;
  return connection;
}

export async function disconnectAppRealtime() {
  await activeAppRealtimeConnection?.disconnect();
}

function createSessionActivityReporter(realtime: RealtimeClient) {
  let lastReportedAt = 0;
  const activityEvents = ['pointermove', 'pointerdown', 'keydown', 'scroll'] as const;
  const handleActivity = () => reportActivity(false);
  const handleVisibilityChange = () => {
    if (document.visibilityState === 'visible') {
      reportActivity(true);
    }
  };
  return {
    start() {
      if (typeof window === 'undefined' || typeof document === 'undefined') {
        return;
      }
      for (const event of activityEvents) {
        window.addEventListener(event, handleActivity, { passive: true });
      }
      document.addEventListener('visibilitychange', handleVisibilityChange);
    },
    stop() {
      if (typeof window === 'undefined' || typeof document === 'undefined') {
        return;
      }
      for (const event of activityEvents) {
        window.removeEventListener(event, handleActivity);
      }
      document.removeEventListener('visibilitychange', handleVisibilityChange);
    },
  };

  function reportActivity(force: boolean) {
    if (realtime.state() !== 'connected') {
      return;
    }
    const now = Date.now();
    if (!force && now - lastReportedAt < ACTIVITY_REPORT_INTERVAL_MS) {
      return;
    }
    lastReportedAt = now;
    try {
      realtime.publish(sessionActivityCommand, { timestamp: new Date(now).toISOString() });
    } catch {
      // Activity reporting is best-effort; normal realtime state handling covers connection failures.
    }
  }
}

export function subscribeAppDataChanges(handler: (changeSet: WebCommittedChangeSet) => void | Promise<void>) {
  return appDataChangeDispatcher.subscribe(handler);
}

export function subscribeAppBusinessEvents(
  handler: (event: WebBusinessRealtimeEvent) => void | Promise<void>,
) {
  businessEventHandlers.add(handler);
  return {
    unsubscribe() {
      businessEventHandlers.delete(handler);
    },
  };
}

export function subscribeAppNotificationSectionChanges(handler: NotificationSectionChangeHandler) {
  notificationSectionChangeHandlers.add(handler);
  return {
    unsubscribe() {
      notificationSectionChangeHandlers.delete(handler);
    },
  };
}

export function subscribeAppRealtimeReconnect(handler: ReconnectHandler) {
  reconnectHandlers.add(handler);
  return {
    unsubscribe() {
      reconnectHandlers.delete(handler);
    },
  };
}
