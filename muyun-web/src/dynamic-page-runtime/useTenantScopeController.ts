import { computed, ref, watch, type Ref, type MaybeRefOrGetter } from 'vue';
import type { HttpClient, ModuleContext } from '@muyun/web-core';
import type { QueryListRecord } from '@muyun/platform-components';
import { useTenantScopeState } from '../platform-components/useTenantScope';
import { useCurrentUserContext } from '../platform-admin-runtime/currentUserContext';

/** Page-lifetime control state; business sessions only receive an immutable selection. */
export function useTenantScopeController(
  initialContext: Pick<ModuleContext<QueryListRecord>, 'moduleAlias'> &
    Partial<Pick<ModuleContext<QueryListRecord>, 'runtime'>>,
  http: MaybeRefOrGetter<HttpClient>,
  recordOnly: boolean,
  blocked: Ref<boolean>,
  initialTenantId?: string,
) {
  const currentUser = useCurrentUserContext();
  // The business response confirms the module policy, including after a retry or preview reload.
  const businessRequired = ref<boolean>();
  const scope = useTenantScopeState(
    {
      currentUser: () => currentUser?.value,
      http,
      blocked,
      preferenceKey: initialContext.moduleAlias,
      initialTenantId,
    },
    () =>
      !recordOnly && (businessRequired.value ?? initialContext.runtime?.snapshot()?.tenantRequired) === true,
    // Standalone standard hosts may supply authenticated HTTP without an identity provider.
    !currentUser,
  );
  const tenantScopeContext = computed(() => scope.explorer.value?.props.context);
  const tenantScopeExplorerVisible = computed(() => Boolean(tenantScopeContext.value));
  const tenantScopeExplorerCount = computed(() => (tenantScopeExplorerVisible.value ? 1 : 0));
  const initialScopeReady = scope.initialReady;
  function waitForInitialScope(signal: AbortSignal) {
    if (signal.aborted) {
      return Promise.reject(new DOMException('Assistant invocation was cancelled', 'AbortError'));
    }
    if (initialScopeReady.value) return Promise.resolve();
    return new Promise<void>((resolve, reject) => {
      const cleanup = () => {
        stop();
        signal.removeEventListener('abort', abort);
      };
      const abort = () => {
        cleanup();
        reject(new DOMException('Assistant invocation was cancelled', 'AbortError'));
      };
      const stop = watch(initialScopeReady, (ready) => {
        if (!ready) return;
        cleanup();
        resolve();
      });
      signal.addEventListener('abort', abort, { once: true });
    });
  }
  return {
    ...scope,
    blocked,
    tenantScopeContext,
    tenantScopeFixedByIdentity: scope.fixedByIdentity,
    tenantScopeExplorerVisible,
    tenantScopeExplorerCount,
    changeTenantScope(record: QueryListRecord | undefined) {
      const events = scope.explorer.value?.on;
      if (record) events?.select(record);
      else events?.deselect();
    },
    waitForInitialScope,
    setRequired(next: boolean) {
      businessRequired.value = next;
    },
  };
}
export type TenantScopeController = ReturnType<typeof useTenantScopeController>;
