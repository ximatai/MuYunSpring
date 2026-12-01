import type { Component } from 'vue';
import type { CurrentUser, MenuRecord, MenuTreeNode, PageDescriptor } from '@muyun/web-contracts';
import type { LanguageContext } from '@muyun/web-core';
import type { UiIconName } from '@muyun/vue-ui-antdv';

export interface NotificationSectionContext {
  currentUser: CurrentUser;
  /** The menus visible to the authenticated identity. */
  menus: MenuTreeNode[];
  language: LanguageContext;
}

export interface NotificationSectionRequest extends NotificationSectionContext {
  signal: AbortSignal;
}

export interface NotificationSectionCount {
  count: number;
  /**
   * Milliseconds remaining until the next time-driven change when the source evaluates the count.
   * The workbench starts the timer when it receives the result to avoid refreshing before that change.
   */
  refreshAfterMs?: number;
}

export interface NotificationSectionItem {
  key: string;
  title: string;
  description?: string;
  /** Authoritative event timestamp. Omit when the source does not supply one. */
  occurredAt?: string;
  route?: string;
  target?: NotificationRecordTarget;
}

export interface NotificationRecordTarget {
  moduleAlias: string;
  recordId: string;
  workspaceView?: string;
}

export interface NotificationSectionPanelProps {
  context: NotificationSectionContext;
  /** Changes whenever the selected section needs to reload from its source. */
  refreshRevision: number;
  /** Ask the workbench to refresh after the host completes a business action. */
  invalidate(): void;
}

export type NotificationSection = {
  key: string;
  title: string | ((language: LanguageContext) => string);
  iconName: UiIconName;
  /** The business meaning of the count, shown alongside the selected section. */
  countLabel: (language: LanguageContext) => string;
  /** Use the current identity's already resolved permissions. HTTP still authorizes every request. */
  isVisible?: (context: NotificationSectionContext) => boolean;
  loadCount(context: NotificationSectionRequest): Promise<number | NotificationSectionCount>;
  /** Optional full-page destination registered by the host. */
  route?: string;
  /** Optional full-page destination using the workbench's current visible menu. */
  fullEntryMenu?: MenuRecord;
  /** Resolves a server-declared record only against the host's current navigation catalog. */
  resolveRecordTarget?: (target: NotificationRecordTarget) => PageDescriptor | undefined;
  /** Optional settings targets also declared by this host on its own backend. */
  configuration?: {
    counts: Readonly<
      Record<
        string,
        {
          loadCount: NotificationSection['loadCount'];
          countLabel?: NotificationSection['countLabel'];
        }
      >
    >;
    displays: Readonly<
      Record<
        string,
        | { loadItems: NonNullable<NotificationSection['loadItems']>; component?: never }
        | { component: NonNullable<NotificationSection['component']>; loadItems?: never }
      >
    >;
  };
} & (
  | {
      loadItems(context: NotificationSectionRequest): Promise<readonly NotificationSectionItem[]>;
      component?: never;
    }
  | {
      /** Receives NotificationSectionPanelProps and is mounted only while selected. */
      component: Component<NotificationSectionPanelProps>;
      loadItems?: never;
    }
);
