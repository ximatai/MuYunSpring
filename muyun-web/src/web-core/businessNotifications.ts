import type {
  WebActionResultEnvelope,
  WebBusinessNotification,
  WebBusinessNotificationRecordAction,
} from '@muyun/web-contracts';
import type { HttpClient } from './http';

/** Calls the standard record action declared by a notification. */
export function invokeBusinessNotificationRecordAction(
  http: HttpClient,
  action: WebBusinessNotificationRecordAction,
) {
  return http.request<unknown | WebActionResultEnvelope<unknown>>({
    method: 'POST',
    path: `/${encodeURIComponent(action.moduleAlias)}/${encodeURIComponent(action.actionCode)}/${encodeURIComponent(action.recordId)}`,
    body: { payload: action.arguments ?? {} },
  });
}

/** Invalid supplied deadlines fail closed; an omitted deadline preserves legacy actions. */
export function businessNotificationExpired(
  notification: Pick<WebBusinessNotification, 'expiresAt'>,
  now = Date.now(),
) {
  if (notification.expiresAt == null) return false;
  const deadline = Date.parse(notification.expiresAt);
  return !Number.isFinite(deadline) || deadline <= now;
}

export function isBusinessNotificationTime(value: unknown): value is string {
  return typeof value === 'string' && Number.isFinite(Date.parse(value));
}

/** Keeps the first known occurrence and online receipt for each identity in the current session. */
export function createBusinessNotificationTimes() {
  const entries = new Map<string, Pick<WebBusinessNotification, 'occurredAt' | 'receivedAt'>>();
  return {
    record(notification: WebBusinessNotification, receivedAt?: string): WebBusinessNotification {
      const previous = entries.get(notification.id);
      const occurredAt =
        previous?.occurredAt ??
        (isBusinessNotificationTime(notification.occurredAt) ? notification.occurredAt : undefined);
      receivedAt = previous?.receivedAt ?? receivedAt;
      if (occurredAt || receivedAt) entries.set(notification.id, { occurredAt, receivedAt });
      const { occurredAt: originalOccurrence, receivedAt: originalReceipt, ...details } = notification;
      if (occurredAt === originalOccurrence && receivedAt === originalReceipt) return notification;
      return { ...details, ...(occurredAt && { occurredAt }), ...(receivedAt && { receivedAt }) };
    },
    clear: () => entries.clear(),
  };
}
