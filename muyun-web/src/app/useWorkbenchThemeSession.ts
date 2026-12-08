import { computed, shallowRef, watch } from 'vue';
import type { SessionContext } from '@muyun/web-contracts';

/**
 * An explicit owner identifies the request that produced the snapshot. A host
 * without that metadata replaces the snapshot when its new identity is ready.
 */
export function useScopedThemeSnapshot<T extends object>(
  identity: () => string | undefined,
  snapshot: () => T | undefined,
  snapshotIdentity?: () => string | undefined,
) {
  const accepted = shallowRef<{ identity?: string; snapshot: T }>();
  watch(
    [identity, snapshot, () => snapshotIdentity?.()],
    ([owner, value, declaredOwner], previous) => {
      if (!value || (snapshotIdentity && declaredOwner !== owner)) accepted.value = undefined;
      else if (value !== previous?.[1]) accepted.value = { identity: owner, snapshot: value };
      else if (owner !== previous[0]) accepted.value = undefined;
    },
    { immediate: true },
  );
  return computed(() => {
    const value = snapshot();
    const owner = identity();
    if (snapshotIdentity && snapshotIdentity() !== owner) return undefined;
    return accepted.value?.snapshot === value && accepted.value?.identity === owner ? value : undefined;
  });
}

export function useWorkbenchThemeSession(
  token: () => string | undefined,
  session: () => SessionContext | undefined,
  snapshotToken?: () => string | undefined,
) {
  const readySession = useScopedThemeSnapshot(token, session, snapshotToken);
  const currentUser = computed(() => readySession.value?.currentUser);
  const subject = computed(() => JSON.stringify([currentUser.value?.userId, currentUser.value?.tenantId]));
  const authenticationScope = computed(() => {
    void token();
    void subject.value;
    return Symbol();
  });
  const themeSettings = computed(() => {
    const snapshot = readySession.value;
    const unavailable = !snapshot || snapshot.workbenchThemePolicyUnavailable === true;
    return {
      tenantThemePolicy: unavailable ? undefined : snapshot.workbenchThemePolicy,
      tenantThemeUnavailable: unavailable,
    };
  });
  return { currentUser, authenticationScope, themeSettings };
}
