import type { WebBusinessNotification, WebBusinessNotificationAction } from '@muyun/web-contracts';

/** Current authenticated session's notifications and the host's existing executor. */
export interface WorkbenchBusinessNotifications {
  notifications: readonly WebBusinessNotification[];
  /** Subset received live. Recovered snapshots never open floating cards. */
  liveNotifications: readonly WebBusinessNotification[];
  executeAction(
    notification: WebBusinessNotification,
    action: WebBusinessNotificationAction,
  ): void | boolean | Promise<void | boolean>;
  dismiss(notificationId: string): void;
}
