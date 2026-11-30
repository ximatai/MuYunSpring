import { computed, onMounted, onScopeDispose, ref, shallowReactive, shallowRef, watch } from 'vue';
import {
  AppError,
  platformErrorCodes,
  type NotificationSectionChangeHandler,
  type RealtimeSubscription,
} from '@muyun/web-core';
import type { NotificationSection, NotificationSectionContext } from './notificationSections';

interface SectionState {
  section: NotificationSection;
  count?: number;
  failed: boolean;
  accessDenied: boolean;
  refreshing: boolean;
  countRequest?: AbortController;
  countInvalidated?: boolean;
  panelRevision: number;
  refreshDeadline?: number;
  refreshTimer?: ReturnType<typeof setTimeout>;
}

const refreshDelay = 75;
const maxTimerDelay = 2_147_483_647;

export function useNotificationSections(options: {
  context: () => NotificationSectionContext | undefined;
  scope: () => unknown;
  sections: () => readonly NotificationSection[] | undefined;
  subscribe: () => ((handler: NotificationSectionChangeHandler) => RealtimeSubscription) | undefined;
  connected: () => boolean;
}) {
  const currentUserKey = computed(() => {
    const user = options.context()?.currentUser;
    return user && JSON.stringify([user.userId, user.tenantId, user.organizationId, user.system]);
  });
  const identity = computed(() => {
    const userKey = currentUserKey.value;
    return userKey && { userKey, scope: options.scope() };
  });
  const visibleSections = computed(() => {
    const context = options.context();
    if (!context) return [];
    const seen = new Set<string>();
    return (options.sections() ?? []).filter((section) => {
      if (!section.key.trim() || seen.has(section.key)) return false;
      seen.add(section.key);
      try {
        return section.isVisible?.(context) ?? true;
      } catch {
        return false;
      }
    });
  });
  const states = shallowRef<SectionState[]>([]);
  const total = computed(() => states.value.reduce((sum, state) => sum + (state.count ?? 0), 0));
  const hasFailure = computed(() => states.value.some((state) => state.failed));
  const scopeRevision = ref(0);
  const pending = new Map<SectionState, boolean>();
  let timer: ReturnType<typeof setTimeout> | undefined;

  function schedule() {
    if (timer !== undefined || pending.size === 0) return;
    timer = setTimeout(() => {
      timer = undefined;
      const invalidated = [...pending];
      pending.clear();
      for (const [state, refreshPanel] of invalidated) {
        if (refreshPanel) state.panelRevision++;
        if (!state.countRequest) void loadCount(state);
      }
    }, refreshDelay);
  }

  function invalidate(sectionKey?: string) {
    for (const state of states.value) {
      if (sectionKey !== undefined && state.section.key !== sectionKey) continue;
      clearDeadline(state);
      if (state.countRequest) state.countInvalidated = true;
      pending.set(state, true);
    }
    schedule();
  }

  function calibrateOnEntry(sectionKey: string) {
    const state = states.value.find(({ section }) => section.key === sectionKey);
    if (!state) return;
    // The entering panel will read its content, so a queued refresh only needs the count.
    if (pending.has(state)) {
      pending.set(state, false);
      return;
    }
    if (state.countRequest) return;
    clearDeadline(state);
    pending.set(state, false);
    schedule();
  }

  function clearDeadline(state: SectionState) {
    clearTimeout(state.refreshTimer);
    state.refreshTimer = undefined;
    state.refreshDeadline = undefined;
  }

  function armDeadline(state: SectionState) {
    clearTimeout(state.refreshTimer);
    state.refreshTimer = undefined;
    const deadline = state.refreshDeadline;
    if (deadline === undefined || typeof document === 'undefined' || document.visibilityState === 'hidden')
      return;

    const scope = identity.value;
    state.refreshTimer = setTimeout(
      () => {
        state.refreshTimer = undefined;
        if (
          scope !== identity.value ||
          state.refreshDeadline !== deadline ||
          document.visibilityState === 'hidden'
        )
          return;
        if (Date.now() < deadline) {
          armDeadline(state);
          return;
        }
        state.refreshDeadline = undefined;
        state.panelRevision++;
        void loadCount(state, true);
      },
      Math.min(maxTimerDelay, Math.max(0, Math.ceil(deadline - Date.now()))),
    );
  }

  function syncDeadlines() {
    states.value.forEach(armDeadline);
  }

  async function loadCount(state: SectionState, fromDeadline = false) {
    const context = options.context();
    if (!context) return;
    const scope = identity.value;
    const controller = new AbortController();
    const isCurrent = () => !controller.signal.aborted && scope === identity.value;
    state.countRequest = controller;
    state.countInvalidated = false;
    state.refreshing = true;
    try {
      const result = await state.section.loadCount({ ...context, signal: controller.signal });
      if (!isCurrent() || state.countInvalidated) return;
      const { count, refreshAfterMs } = typeof result === 'number' ? { count: result } : result;
      if (!Number.isSafeInteger(count) || count < 0) throw new Error('Invalid notification section count');
      state.count = count;
      state.failed = false;
      state.accessDenied = false;
      if (refreshAfterMs !== undefined && Number.isFinite(refreshAfterMs) && refreshAfterMs >= 0) {
        // The source evaluated between request start and receipt. Waiting from receipt
        // is the earliest deadline that cannot precede the source's actual expiry.
        if (refreshAfterMs > 0 || !fromDeadline) {
          state.refreshDeadline = Date.now() + refreshAfterMs;
          armDeadline(state);
        }
      }
    } catch (error) {
      if (!isCurrent() || state.countInvalidated) return;
      if (sectionAccessDenied(error)) {
        state.count = undefined;
        state.accessDenied = true;
      }
      state.failed = true;
    } finally {
      if (isCurrent()) {
        state.countRequest = undefined;
        state.refreshing = false;
        if (state.countInvalidated && !pending.has(state)) {
          void loadCount(state);
        }
      }
    }
  }

  function disposeState(state: SectionState) {
    pending.delete(state);
    clearDeadline(state);
    state.countRequest?.abort();
  }

  watch(
    [identity, visibleSections],
    ([nextIdentity, sections], [previousIdentity]) => {
      const identityChanged = nextIdentity !== previousIdentity;
      const previousStates = identityChanged ? [] : states.value;
      const nextStates = sections.map(
        (section) =>
          previousStates.find((state) => state.section === section) ??
          shallowReactive<SectionState>({
            section,
            failed: false,
            accessDenied: false,
            refreshing: false,
            panelRevision: 0,
          }),
      );
      for (const state of states.value) {
        if (!nextStates.includes(state)) disposeState(state);
      }
      if (identityChanged) {
        clearTimeout(timer);
        timer = undefined;
        scopeRevision.value++;
      }
      states.value = nextStates;
      for (const state of nextStates) {
        if (!previousStates.includes(state)) void loadCount(state);
      }
    },
    { immediate: true },
  );

  watch(
    [identity, () => states.value.length > 0, options.subscribe],
    ([scope, hasSections, subscribe], _, onCleanup) => {
      if (!scope || !hasSections || !subscribe) return;
      let active = true;
      const subscription = subscribe((event) => {
        if (
          active &&
          scope === identity.value &&
          (event.tenantId ?? undefined) === options.context()?.currentUser.tenantId
        ) {
          invalidate(event.sectionKey);
        }
      });
      onCleanup(() => {
        active = false;
        subscription.unsubscribe();
      });
    },
    { immediate: true },
  );
  watch(options.connected, (connected) => {
    if (connected) invalidate();
  });

  onMounted(() => document.addEventListener('visibilitychange', syncDeadlines));
  onScopeDispose(() => {
    if (typeof document !== 'undefined') document.removeEventListener('visibilitychange', syncDeadlines);
    clearTimeout(timer);
    for (const state of states.value) disposeState(state);
  });

  return { states, total, hasFailure, scopeRevision, invalidate, calibrateOnEntry };
}

function sectionAccessDenied(error: unknown) {
  if (!(error instanceof AppError)) return false;
  return (
    error.status === 401 ||
    error.status === 403 ||
    error.code === platformErrorCodes.authRequired ||
    error.code === platformErrorCodes.authExpired ||
    error.code === platformErrorCodes.accessDenied ||
    error.code === platformErrorCodes.passwordChangeRequired
  );
}
