import {
  computed,
  ref,
  shallowRef,
  toRaw,
  toValue,
  watch,
  type ComputedRef,
  type MaybeRefOrGetter,
} from 'vue';
import type { CurrentUser } from '@muyun/web-contracts';
import {
  createModuleContext,
  isHttpStreamClient,
  withHttpHeaders,
  type HttpClient,
  type HttpRequestOptions,
  type ModuleContext,
  type StreamingHttpClient,
} from '@muyun/web-core';
import type { QueryListRecord } from './RecordQueryListPanel.vue';

export interface TenantScopeOptions {
  /** The authenticated host identity. Undefined means the identity is not available. */
  currentUser: MaybeRefOrGetter<CurrentUser | undefined>;
  /** Host transport without an execution tenant. */
  http: MaybeRefOrGetter<HttpClient>;
  /** Changes when the authenticated host context changes in place. */
  contextKey?: MaybeRefOrGetter<string | number | undefined>;
  /** Suppresses interactive selection, clearing and refresh while the page is busy. */
  blocked?: MaybeRefOrGetter<boolean>;
  /** Optional page-specific key for restoring a system user's previous choice in this browser tab. */
  preferenceKey?: string;
  /** A navigation hint, selected only if the authorized directory returns the requested tenant. */
  initialTenantId?: string;
}

export interface TenantScopeSession {
  readonly tenantId: string;
  readonly http: HttpClient;
  readonly signal: AbortSignal;
}

export interface TenantScopeExplorerBinding {
  readonly key: symbol;
  readonly props: Readonly<{
    context: ModuleContext<QueryListRecord>;
    selectedId?: string;
    reloadKey: number;
    disabled: boolean;
  }>;
  readonly on: Readonly<{
    select(record: QueryListRecord): void;
    deselect(): void;
    refresh(): void;
    loaded(records: QueryListRecord[], initialFullResult?: boolean, total?: number): void;
    'load-failed'(): void;
  }>;
}

export interface TenantScope {
  readonly session: ComputedRef<TenantScopeSession | undefined>;
  readonly explorer: ComputedRef<TenantScopeExplorerBinding | undefined>;
}

/** Coordinates the execution tenant and the tenant-scoped business client for a custom page. */
export function useTenantScope(options: TenantScopeOptions): TenantScope {
  const { session, explorer } = useTenantScopeState(options);
  return { session, explorer };
}

function abortableResponseStream(source: ReadableStream<Uint8Array>, signal: AbortSignal) {
  const reader = source.getReader();
  let released = false;
  let onAbort: () => void;

  function release() {
    released = true;
    signal.removeEventListener('abort', onAbort);
    reader.releaseLock();
  }

  function cancel(reason: unknown) {
    if (released) return;
    const cancelled = reader.cancel(reason);
    release();
    return cancelled;
  }

  return new ReadableStream<Uint8Array>(
    {
      start(controller) {
        onAbort = () => {
          controller.error(signal.reason);
          void cancel(signal.reason)?.catch(() => undefined);
        };
        signal.addEventListener('abort', onAbort, { once: true });
        if (signal.aborted) onAbort();
      },
      async pull(controller) {
        try {
          const next = await reader.read();
          if (released) return;
          if (next.done) {
            release();
            controller.close();
          } else {
            controller.enqueue(next.value);
          }
        } catch (cause) {
          if (released) return;
          release();
          controller.error(cause);
        }
      },
      cancel,
    },
    // Keep at most one upstream read pending and avoid queueing obsolete chunks.
    { highWaterMark: 0 },
  );
}

function abortableHttp(client: HttpClient, lifetime: AbortSignal): HttpClient | StreamingHttpClient {
  async function invoke<T>(
    options: HttpRequestOptions,
    send: (request: HttpRequestOptions & { signal: AbortSignal }) => Promise<T>,
  ): Promise<T> {
    const signal = options.signal ? AbortSignal.any([lifetime, options.signal]) : lifetime;
    signal.throwIfAborted();
    try {
      const result = await send({ ...options, signal });
      signal.throwIfAborted();
      return result;
    } catch (cause) {
      // A custom transport may ignore cancellation, including when it returns an error.
      signal.throwIfAborted();
      throw cause;
    }
  }
  const request = <T>(options: HttpRequestOptions) => invoke(options, (value) => client.request<T>(value));
  const stream = isHttpStreamClient(client)
    ? (options: HttpRequestOptions) =>
        invoke(options, async (value) => abortableResponseStream(await client.stream(value), value.signal))
    : undefined;
  return stream ? { request, stream } : { request };
}

function createTenantDirectoryContext(http: HttpClient) {
  return createModuleContext<QueryListRecord>({
    moduleAlias: 'iam.tenant',
    runtimeAccess: 'REFERENCE',
    http: {
      async request<T>(options: HttpRequestOptions) {
        const method = options.method ?? 'GET';
        const allowed =
          (method === 'GET' &&
            (options.path === '/platform.module/iam.tenant/reference-context' ||
              options.path === '/iam.tenant/query/schema')) ||
          (method === 'POST' && options.path === '/iam.tenant/navigator/reference/query');
        if (!allowed) throw new TypeError('Tenant selector only supports tenant directory requests');
        // Let a host update its identity and transport together before an eager runtime read.
        await Promise.resolve();
        return http.request<T>(options);
      },
    },
  });
}

/** Shared by custom pages and by the standard page adapter after policy discovery. */
export function useTenantScopeState(
  options: TenantScopeOptions,
  isRequired = () => true,
  allowSelectionWithoutIdentity = false,
) {
  const identity = computed((previous?: { key: string; user?: CurrentUser }) => {
    const user = toValue(options.currentUser);
    const key = JSON.stringify([user?.userId, user?.system, user?.tenantId, user?.organizationId]);
    return previous?.key === key ? previous : { key, user };
  });
  const context = shallowRef<{
    user?: CurrentUser;
    transport: HttpClient;
    http: HttpClient;
    signal: AbortSignal;
  }>();
  watch(
    [identity, () => toRaw(toValue(options.http)), () => toValue(options.contextKey)],
    ([{ user }, http], _, onCleanup) => {
      const controller = new AbortController();
      onCleanup(() => controller.abort());
      context.value = {
        user,
        transport: http,
        http: abortableHttp(http, controller.signal),
        signal: controller.signal,
      };
    },
    { immediate: true, flush: 'sync' },
  );

  const required = computed(isRequired);
  const blocked = computed(() => toValue(options.blocked) === true);
  const directory = computed(() => {
    const owner = context.value;
    if (
      !required.value ||
      !owner ||
      !(owner.user?.system === true || (!owner.user && allowSelectionWithoutIdentity))
    )
      return undefined;
    return {
      key: Symbol('tenant-directory'),
      context: createTenantDirectoryContext(owner.http),
      preference:
        owner.user?.userId && options.preferenceKey
          ? JSON.stringify(['muyun.business-scope', owner.user.userId, options.preferenceKey])
          : undefined,
      reloadKey: ref(0),
      initialReady: ref(false),
      selected: shallowRef<QueryListRecord>(),
      automaticSelectionHandled: false,
    };
  });
  type Directory = NonNullable<typeof directory.value>;
  const fixedRecord = computed(() => {
    const user = context.value?.user;
    const tenantId = user?.tenantId?.trim();
    return required.value && user?.system === false && tenantId
      ? { id: tenantId, title: tenantId }
      : undefined;
  });
  const selected = computed(() => fixedRecord.value ?? directory.value?.selected.value);
  const selectedId = computed(() => String(selected.value?.id ?? ''));

  function select(owner: Directory, record?: QueryListRecord) {
    if (directory.value !== owner || blocked.value) return;
    const id = String(record?.id ?? '').trim();
    if (record && !id) return;
    owner.automaticSelectionHandled = true;
    if (id === selectedId.value) return;
    owner.selected.value = id && record ? { ...record, id } : undefined;
    if (!owner.preference) return;
    try {
      if (id) sessionStorage.setItem(owner.preference, id);
      else sessionStorage.removeItem(owner.preference);
    } catch {
      // Browser storage is an optional preference, not a prerequisite for selection.
    }
  }

  function loaded(owner: Directory, records: QueryListRecord[], full?: boolean, total?: number) {
    if (directory.value !== owner || !full) return;
    owner.initialReady.value = true;
    if (owner.automaticSelectionHandled) return;
    owner.automaticSelectionHandled = true;
    if (options.initialTenantId) {
      select(
        owner,
        records.find((record) => String(record.id).trim() === options.initialTenantId),
      );
      return;
    }
    let remembered: string | null = null;
    try {
      if (owner.preference) remembered = sessionStorage.getItem(owner.preference);
    } catch {
      // Selection still works without browser storage.
    }
    const available = remembered
      ? records.find((record) => String(record.id).trim() === remembered)
      : undefined;
    select(owner, available ?? (total === 1 && records.length === 1 ? records[0] : undefined));
  }

  const explorer = computed<TenantScopeExplorerBinding | undefined>(() => {
    const owner = directory.value;
    if (!owner) return undefined;
    return {
      key: owner.key,
      props: {
        context: owner.context,
        selectedId: selectedId.value || undefined,
        reloadKey: owner.reloadKey.value,
        disabled: blocked.value,
      },
      on: {
        select: (record) => select(owner, record),
        deselect: () => select(owner),
        refresh: () => {
          if (directory.value === owner && !blocked.value) owner.reloadKey.value++;
        },
        loaded: (records, full, total) => loaded(owner, records, full, total),
        'load-failed': () => {
          owner.initialReady.value = true;
        },
      },
    };
  });

  const scopedSession = shallowRef<TenantScopeSession>();
  watch(
    [context, selectedId],
    ([owner, tenantId], _, onCleanup) => {
      if (!owner || !tenantId) {
        scopedSession.value = undefined;
        return;
      }
      const controller = new AbortController();
      onCleanup(() => controller.abort());
      const signal = AbortSignal.any([owner.signal, controller.signal]);
      const http = withHttpHeaders(owner.transport, { 'X-MuYun-Tenant-Id': tenantId });
      scopedSession.value = { tenantId, signal, http: abortableHttp(http, signal) };
    },
    { immediate: true, flush: 'sync' },
  );
  return {
    context: computed(() => context.value),
    selected,
    selectedId,
    fixedByIdentity: computed(() => Boolean(fixedRecord.value)),
    explorer,
    initialReady: computed(
      () => !directory.value || Boolean(selectedId.value) || directory.value.initialReady.value,
    ),
    session: computed(() => scopedSession.value),
  };
}
