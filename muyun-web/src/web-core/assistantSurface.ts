import { platformLanguageContext, type LanguageContext } from './language';
import { AppError } from './errors';
import {
  assistantCapabilityCatalog,
  ASSISTANT_CAPABILITY_LOAD_CODE,
  ASSISTANT_CAPABILITY_SELECTION_LIMIT,
} from './assistantCapabilityCatalog';
import {
  createAssistantOperationConfirmation,
  type AssistantOperationProposal,
  type AssistantOperationConfirmation,
} from './assistantConfirmation';
import type {
  OperationResult,
  AssistantCapabilityCall,
  AssistantResultPresentation,
  AssistantCapabilityDescriptor,
  AssistantSurfaceContext,
  AssistantTurnInput,
  AssistantTurnOutput,
} from '@muyun/web-contracts';
import { inject, provide, type InjectionKey } from 'vue';
import type { AssistantTurnProgress } from './assistantTurnClient';

export interface AssistantCapability<TInput = unknown, TOutput = unknown> {
  descriptor: AssistantCapabilityDescriptor;
  /** Trusted adapter hint for a small current-surface schema set; never execution authority. */
  schemaDiscovery?: 'eager' | 'priority';
  /** Trusted implementation effect boundary; read capabilities cannot mutate the page. */
  effect: 'read' | 'page' | 'draft' | 'configuration-draft';
  /** Descriptive boundary for reads that replace selection/candidate state; never authority. */
  changesReadState?: boolean;
  /** Local editor policy only. Selection does not edit a candidate; discard still needs a task. */
  editorIntent?: 'select-target' | 'discard';
  present?(output: TOutput): AssistantResultPresentation;
  propose?(output: TOutput): AssistantOperationProposal<OperationResult>;
  parseInput(input: unknown): TInput;
  execute(input: TInput, context: AssistantCapabilityExecutionContext): Promise<TOutput>;
}

export function emptyAssistantCapabilityInputSchema(): Record<string, unknown> {
  return { type: 'object', additionalProperties: false, properties: {} };
}

export function parseEmptyAssistantCapabilityInput(input: unknown): Record<string, never> {
  if (input === null || typeof input !== 'object' || Array.isArray(input) || Object.keys(input).length > 0) {
    throw new AssistantCapabilityUsageError('Assistant capability input must be an empty object');
  }
  return {};
}

export interface AssistantCapabilityExecutionContext {
  signal: AbortSignal;
  /** Pure reads may share an immutable source within one unchanged request snapshot.
   * Use a stable loader per source, never for permission checks, selection handles or actions. */
  readCatalog?<T>(load: () => Promise<T>): Promise<T>;
  /** Explicit caller cancellation; unlike signal, it is not aborted by an expected Surface replacement. */
  cancellationSignal?: AbortSignal;
  isCurrent(): boolean;
  /** Commit invocation-local guarded state without claiming a user-visible page effect. */
  commitInternalState<T>(commit: () => T): T;
  /**
   * Synchronously commit a page effect, retaining its scope while background work settles.
   * Async preparation belongs before this call; background completion belongs in settle.
   * Navigation adapters may return the token of an explicitly validated replacement surface.
   */
  applyEffect<T>(
    effect: () => T extends PromiseLike<unknown> ? never : T,
    settle?: () => Promise<void | AssistantInvocationToken>,
  ): T;
}

export interface AssistantSurface {
  describe(): AssistantSurfaceContext;
  /** Authorized display facts only: no extra queries, execution inputs, IDs or authority. */
  observationSummary?(): string | undefined;
  capabilities(): AssistantCapability[];
  requestTurn(
    input: AssistantTurnInput,
    signal: AbortSignal,
    progress?: AssistantTurnProgress,
  ): Promise<AssistantTurnOutput>;
}

export interface AssistantSurfaceRegistration {
  pageInstanceKey: string;
  /** Opaque execution-data boundary, never sent to the model. */
  executionScopeKey?(): string;
  /** A fallback awaiting its real page transport must not issue model requests. */
  executionScopePending?: boolean;
  fallback?: boolean;
  /**
   * Waits for background page transitions to finish before the model receives a
   * context snapshot. It must not wait for missing user input or mutate page state.
   */
  settle?(signal: AbortSignal): Promise<void>;
  contextRevision(): string;
  /**
   * User-controlled execution scope. Background refreshes must leave this stable
   * so the runtime can safely refresh context without discarding the user's goal.
   */
  interactionRevision?(): string;
  surface: AssistantSurface;
}

interface RegisteredAssistantSurface extends AssistantSurfaceRegistration {
  surfaceGeneration: number;
  readStateRevision: number;
}

export interface AssistantInvocationToken {
  identityScopeKey?: string;
  executionScopePending?: boolean;
  executionScopeKey?: string;
  pageInstanceKey: string;
  surfaceGeneration: number;
  /** Invalidates observations when selection or candidate state changes without a page effect. */
  readStateRevision?: number;
  contextRevision: string;
  interactionRevision?: string;
  fallback: boolean;
}

export interface AssistantSurfaceSnapshot {
  token: AssistantInvocationToken;
  context: AssistantSurfaceContext;
  /** Historical display evidence; never an executable context or capability. */
  observationSummary?: string;
  capabilities: AssistantCapabilityDescriptor[];
}

/** Per-request restriction selected by the caller, never by model output. */
export interface AssistantExecutionPolicy {
  readOnly?: boolean;
}

function permitted(capability: AssistantCapability, policy?: AssistantExecutionPolicy) {
  return !policy?.readOnly || (capability.effect === 'read' && !capability.propose);
}

/** Conversation-local schema choices; never business observations, inputs or execution authority. */
export interface AssistantCapabilitySelection {
  forScope(token: AssistantInvocationToken | undefined): string[];
  remember(token: AssistantInvocationToken, codes: string[]): void;
  clear(): void;
}

export function createAssistantCapabilitySelection(): AssistantCapabilitySelection {
  let scope: string | undefined;
  let codes: string[] = [];
  const selection: AssistantCapabilitySelection = {
    forScope(token) {
      const next =
        token &&
        JSON.stringify([token.identityScopeKey, token.executionScopeKey, token.executionScopePending]);
      if (next !== scope) {
        scope = next;
        codes = [];
      }
      return [...codes];
    },
    remember(token, selected) {
      selection.forScope(token);
      codes = [...new Set(selected)].slice(0, ASSISTANT_CAPABILITY_SELECTION_LIMIT);
    },
    clear() {
      scope = undefined;
      codes = [];
    },
  };
  return selection;
}

export interface AssistantSurfaceRegistry extends AssistantExecutionEnvironment {
  register(registration: AssistantSurfaceRegistration): () => void;
  activate(pageInstanceKey: string | undefined): void;
  /** Observe registration and active-page changes; read the current snapshot when notified. */
  subscribe(listener: () => void): () => void;
}

/** Execution port for a bounded request. Registration, activation and UI subscriptions stay with the host. */
export interface AssistantExecutionEnvironment {
  /** Revision-only path. Older hosts can supply the same token through snapshot(). */
  currentToken?(): AssistantInvocationToken | undefined;
  snapshot(): AssistantSurfaceSnapshot | undefined;
  waitForActiveSurface(options?: {
    pageInstanceKey?: string;
    requireFormal?: boolean;
    signal?: AbortSignal;
    timeoutMs?: number;
  }): Promise<AssistantSurfaceSnapshot>;
  /** Waits for the current page to settle and returns a fresh, execution-compatible snapshot. */
  settleActiveSurface(
    token: AssistantInvocationToken,
    signal?: AbortSignal,
  ): Promise<AssistantSurfaceSnapshot>;
  requestTurn(
    input: Omit<AssistantTurnInput, 'context' | 'capabilities'> & {
      capabilitySelection?: AssistantCapabilitySelection;
      /** Missing declarations from a rejected decision; filtered through the current allowed catalog. */
      declarationRecoveryCodes?: string[];
    },
    token: AssistantInvocationToken,
    signal?: AbortSignal,
    progress?: AssistantTurnProgress,
    policy?: AssistantExecutionPolicy,
  ): Promise<AssistantTurnOutput>;
  invoke(
    call: AssistantCapabilityCall,
    token: AssistantInvocationToken,
    signal?: AbortSignal,
    policy?: AssistantExecutionPolicy,
    readCatalog?: AssistantCapabilityExecutionContext['readCatalog'],
  ): Promise<{
    value: unknown;
    contextChanged: boolean;
    readStateChanged?: boolean;
    presentation?: AssistantResultPresentation;
    confirmation?: AssistantOperationConfirmation;
  }>;
}

export function currentAssistantToken(environment: AssistantExecutionEnvironment) {
  return environment.currentToken ? environment.currentToken() : environment.snapshot()?.token;
}

/** Current live editor state; never restored from conversation history. */
export interface AssistantConfigurationEditor {
  kind?: string;
  openingCapability?: string;
  moduleAlias?: string;
  /** Optional route label for this module. An editor title may describe a different object. */
  moduleTitle?: string;
  title: string;
  hasUnsavedChanges: boolean;
  visible: boolean;
  open?(): void;
}

export function mergeWorkspaceFacts(...sources: Record<string, unknown>[]) {
  const facts: Record<string, unknown> = Object.create(null);
  for (const source of sources) {
    for (const [key, value] of Object.entries(source)) {
      if (Object.hasOwn(facts, key)) throw new Error('Duplicate workspace fact: ' + key);
      facts[key] = value;
    }
  }
  return facts;
}

/** Workbench-owned context and capabilities contributed by a configuration editor or other domain. */
export interface AssistantWorkspaceContribution {
  editor?(): AssistantConfigurationEditor | undefined;
  /** Must track current().revision without projecting facts. Legacy contributors can omit it. */
  revision?(): string;
  current(): { revision: string; facts: Record<string, unknown> };
  capabilities(
    settleNavigation?: (
      signal?: AbortSignal,
      requireFormal?: boolean,
    ) => Promise<void | AssistantInvocationToken>,
  ): AssistantCapability[];
}

export interface AssistantSurfaceHost {
  registry: AssistantSurfaceRegistry;
  activePageInstanceKey(): string | undefined;
  capabilities?(): AssistantCapability[];
}

const assistantSurfaceHostKey: InjectionKey<AssistantSurfaceHost> = Symbol('assistant-surface-host');

export function provideAssistantSurfaceHost(host: AssistantSurfaceHost) {
  provide(assistantSurfaceHostKey, host);
}

export function useAssistantSurfaceHost() {
  return inject(assistantSurfaceHostKey, undefined);
}

export class StaleAssistantInvocationError extends Error {
  constructor() {
    super('Assistant invocation no longer matches the active page context');
    this.name = 'StaleAssistantInvocationError';
  }
}

import { DraftUpdateRejectedError, OperationUsageError, type OperationErrorMessage } from './operationErrors';
/** Preserves the public assistant error contract at the adapter boundary. */
export class AssistantCapabilityUsageError extends OperationUsageError {
  constructor(message: string | OperationErrorMessage, code?: OperationUsageError['code']) {
    super(message, code);
    this.name = 'AssistantCapabilityUsageError';
  }
}

/** An effect started before interruption. Contains no business output from an obsolete scope. */
export class AssistantEffectInterruptedError extends Error {
  constructor(
    readonly token: AssistantInvocationToken,
    readonly execution: 'effect-applied' | 'unknown',
    cause: unknown,
  ) {
    super('Assistant page effect was interrupted', { cause });
    this.name = 'AssistantEffectInterruptedError';
  }
}

export function createAssistantSurfaceRegistry(
  identityScope: () => string = () => '',
  workspaceContext?:
    | (() => { revision: string; facts: Record<string, unknown> })
    | { revision(): string; facts(): Record<string, unknown> },
  language: LanguageContext = platformLanguageContext,
): AssistantSurfaceRegistry {
  const workspace =
    typeof workspaceContext === 'function'
      ? { revision: () => workspaceContext().revision, facts: () => workspaceContext().facts }
      : workspaceContext;
  const registrations = new Map<string, RegisteredAssistantSurface[]>();
  const pending = new Set<AbortController>();
  const pageScopes = new Map<string, string>();
  const changeListeners = new Set<() => void>();
  let activePageInstanceKey: string | undefined;
  let nextSurfaceGeneration = 0;

  function describe(registration: RegisteredAssistantSurface): AssistantSurfaceContext {
    const context = registration.surface.describe();
    return workspace ? { ...context, facts: { ...context.facts, workspace: workspace.facts() } } : context;
  }

  function cancelPending() {
    for (const controller of pending) controller.abort();
    pending.clear();
  }

  function notifyChange() {
    for (const listener of changeListeners) listener();
  }

  function register(registration: AssistantSurfaceRegistration) {
    validateAssistantCapabilities(registration.surface.capabilities());
    const registered = { ...registration, surfaceGeneration: ++nextSurfaceGeneration, readStateRevision: 0 };
    const stack = registrations.get(registration.pageInstanceKey) ?? [];
    if (registration.fallback) stack.unshift(registered);
    else stack.push(registered);
    registrations.set(registration.pageInstanceKey, stack);
    if (activePageInstanceKey === registration.pageInstanceKey) cancelPending();
    notifyChange();
    return () => {
      const current = registrations.get(registration.pageInstanceKey);
      if (!current?.includes(registered)) return;
      const remaining = current.filter((candidate) => candidate !== registered);
      if (remaining.length > 0) registrations.set(registration.pageInstanceKey, remaining);
      else {
        registrations.delete(registration.pageInstanceKey);
        pageScopes.delete(registration.pageInstanceKey);
      }
      if (activePageInstanceKey === registration.pageInstanceKey) cancelPending();
      notifyChange();
    };
  }

  function activate(pageInstanceKey: string | undefined) {
    if (activePageInstanceKey === pageInstanceKey) return;
    activePageInstanceKey = pageInstanceKey;
    cancelPending();
    notifyChange();
  }

  function active() {
    const stack = activePageInstanceKey ? registrations.get(activePageInstanceKey) : undefined;
    return stack?.at(-1);
  }

  function tokenOf(registration: RegisteredAssistantSurface): AssistantInvocationToken {
    const identity = identityScope();
    const scope = registration.executionScopeKey?.() ?? pageScopes.get(registration.pageInstanceKey) ?? '';
    if (registration.executionScopeKey) pageScopes.set(registration.pageInstanceKey, scope);
    return {
      identityScopeKey: identity,
      executionScopePending: registration.executionScopePending,
      executionScopeKey: registration.executionScopePending ? undefined : JSON.stringify([identity, scope]),
      pageInstanceKey: registration.pageInstanceKey,
      surfaceGeneration: registration.surfaceGeneration,
      ...(registration.readStateRevision ? { readStateRevision: registration.readStateRevision } : {}),
      contextRevision: workspace
        ? JSON.stringify([registration.contextRevision(), workspace.revision()])
        : registration.contextRevision(),
      interactionRevision: registration.interactionRevision?.(),
      fallback: registration.fallback === true,
    };
  }

  function currentToken() {
    const registration = active();
    return registration && tokenOf(registration);
  }

  function snapshot(): AssistantSurfaceSnapshot | undefined {
    const registration = active();
    if (!registration) return undefined;
    return {
      token: tokenOf(registration),
      context: describe(registration),
      observationSummary: registration.surface.observationSummary?.(),
      capabilities: validateAssistantCapabilities(registration.surface.capabilities()).map(
        ({ descriptor }) => descriptor,
      ),
    };
  }

  function requireCurrent(token: AssistantInvocationToken) {
    const registration = active();
    if (!registration || !sameAssistantInvocationToken(token, tokenOf(registration))) {
      throw new StaleAssistantInvocationError();
    }
    return registration;
  }

  async function controlled<T>(
    token: AssistantInvocationToken,
    externalSignal: AbortSignal | undefined,
    requireCurrentAfter: boolean,
    operation: (registration: RegisteredAssistantSurface, signal: AbortSignal) => Promise<T>,
  ) {
    const registration = requireCurrent(token);
    const controller = new AbortController();
    const abort = () => controller.abort();
    externalSignal?.addEventListener('abort', abort, { once: true });
    if (externalSignal?.aborted) controller.abort();
    pending.add(controller);
    try {
      const result = await operation(registration, controller.signal);
      if (requireCurrentAfter) requireCurrent(token);
      if (controller.signal.aborted) {
        throw new DOMException('Assistant invocation was cancelled', 'AbortError');
      }
      return result;
    } finally {
      pending.delete(controller);
      externalSignal?.removeEventListener('abort', abort);
    }
  }

  return {
    register,
    subscribe(listener) {
      changeListeners.add(listener);
      return () => {
        changeListeners.delete(listener);
      };
    },
    activate,
    currentToken,
    snapshot,
    waitForActiveSurface(options = {}) {
      const matches = () => {
        const current = snapshot();
        if (!current) return undefined;
        if (options.pageInstanceKey && current.token.pageInstanceKey !== options.pageInstanceKey) {
          return undefined;
        }
        if (options.requireFormal && current.token.fallback) return undefined;
        return current;
      };
      const current = matches();
      if (current) return Promise.resolve(current);
      if (options.signal?.aborted) {
        return Promise.reject(new DOMException('Assistant surface wait was cancelled', 'AbortError'));
      }
      return new Promise<AssistantSurfaceSnapshot>((resolve, reject) => {
        const cleanup = () => {
          changeListeners.delete(check);
          options.signal?.removeEventListener('abort', abort);
          clearTimeout(timeout);
        };
        const check = () => {
          const ready = matches();
          if (!ready) return;
          cleanup();
          resolve(ready);
        };
        const abort = () => {
          cleanup();
          reject(new DOMException('Assistant surface wait was cancelled', 'AbortError'));
        };
        const timeout = setTimeout(() => {
          cleanup();
          reject(new Error('Assistant target surface did not become ready in time'));
        }, options.timeoutMs ?? 5_000);
        changeListeners.add(check);
        options.signal?.addEventListener('abort', abort, { once: true });
        check();
      });
    },
    async settleActiveSurface(token, signal) {
      const registration = active();
      if (!registration || !sameExecutionScope(token, tokenOf(registration))) {
        throw new StaleAssistantInvocationError();
      }
      const controller = new AbortController();
      const abort = () => controller.abort();
      signal?.addEventListener('abort', abort, { once: true });
      if (signal?.aborted) controller.abort();
      pending.add(controller);
      try {
        await registration.settle?.(controller.signal);
        if (controller.signal.aborted) {
          throw new DOMException('Assistant invocation was cancelled', 'AbortError');
        }
        const current = snapshot();
        if (!current || !sameExecutionScope(token, current.token)) {
          throw new StaleAssistantInvocationError();
        }
        return current;
      } finally {
        pending.delete(controller);
        signal?.removeEventListener('abort', abort);
      }
    },
    requestTurn(input, token, signal, progress, policy) {
      if (token.executionScopePending) return Promise.reject(new StaleAssistantInvocationError());
      return controlled(token, signal, true, async (registration, controlledSignal) => {
        const current = requireCurrent(token);
        const { unexecutedCapabilities, capabilitySelection, declarationRecoveryCodes, ...turnInput } = input;
        const catalog = assistantCapabilityCatalog(
          validateAssistantCapabilities(
            input.executionBudget?.phase === 'summary' ? [] : current.surface.capabilities(),
          ).filter((capability) => permitted(capability, policy)),
        ).project(input.results, capabilitySelection?.forScope(token), declarationRecoveryCodes);
        if (input.executionBudget?.phase !== 'summary')
          capabilitySelection?.remember(token, catalog.selectedCodes);
        const context = describe(current);
        const facts = { ...context.facts };
        delete facts.executionBoundaries;
        delete facts.capabilityIndex;
        const notExecuted = [...new Set(unexecutedCapabilities)].slice(0, 8);
        const request = {
          ...turnInput,
          context: {
            ...context,
            facts: {
              ...facts,
              ...(catalog.index ? { capabilityIndex: catalog.index } : {}),
              ...(catalog.endDecisionAfter.length || notExecuted.length
                ? {
                    executionBoundaries: {
                      endDecisionAfter: catalog.endDecisionAfter,
                      ...(notExecuted.length ? { notExecuted } : {}),
                    },
                  }
                : {}),
            },
          },
          capabilities: catalog.descriptors,
        };
        const started = performance.now();
        let output: AssistantTurnOutput | undefined;
        let failure: unknown;
        try {
          output = await (progress
            ? registration.surface.requestTurn(request, controlledSignal, progress)
            : registration.surface.requestTurn(request, controlledSignal));
          return output;
        } catch (error) {
          failure = error;
          throw error;
        } finally {
          const details = failure instanceof AppError ? failure.details : undefined;
          const rawUsage = output?.usage ?? details?.modelUsage;
          const usage: NonNullable<AssistantTurnOutput['usage']> = {};
          if (rawUsage && typeof rawUsage === 'object') {
            for (const key of ['inputTokens', 'outputTokens', 'totalTokens'] as const) {
              const value = (rawUsage as Record<string, unknown>)[key];
              if (typeof value === 'number' && Number.isSafeInteger(value) && value >= 0) usage[key] = value;
            }
          }
          const toolCallCount = output
            ? (output.modelToolCallCount ?? (output.selection ? undefined : output.toolCalls.length))
            : details?.modelToolCallCount;
          try {
            const observed = progress?.onRequestCompleted?.({
              durationMs: Math.max(0, performance.now() - started),
              outcome: output ? 'received' : 'failed',
              ...(Object.keys(usage).length ? { usage } : {}),
              ...(typeof toolCallCount === 'number' &&
              Number.isSafeInteger(toolCallCount) &&
              toolCallCount >= 0
                ? { toolCallCount }
                : {}),
            });
            void Promise.resolve(observed).catch(() => undefined);
          } catch {
            /* Observability cannot alter execution or cancellation. */
          }
        }
      });
    },
    async invoke(call, token, signal, policy, readCatalog) {
      const registration = requireCurrent(token);
      const controller = new AbortController();
      const cancellationController = new AbortController();
      let explicitlyCancelled = signal?.aborted === true;
      const abort = () => {
        explicitlyCancelled = true;
        controller.abort();
        cancellationController.abort();
      };
      signal?.addEventListener('abort', abort, { once: true });
      if (signal?.aborted) abort();
      pending.add(controller);
      let effectState: 'not-applied' | 'effect-applied' | 'unknown' = 'not-applied';
      return (async () => {
        const available = validateAssistantCapabilities(registration.surface.capabilities());
        const capability =
          call.code === ASSISTANT_CAPABILITY_LOAD_CODE
            ? assistantCapabilityCatalog(available.filter((item) => permitted(item, policy))).discovery
            : available.find(({ descriptor }) => descriptor.code === call.code);
        if (!capability)
          throw new AssistantCapabilityUsageError('Capability is no longer available', 'PRECONDITION_FAILED');

        if (!permitted(capability, policy))
          throw new AssistantCapabilityUsageError(
            'This request only permits reading; changes and confirmations are unavailable',
            'PRECONDITION_FAILED',
          );
        const input = capability.parseInput(call.input);
        requireCurrent(token);
        let postReadToken: AssistantInvocationToken | undefined;
        let postEffectToken: AssistantInvocationToken | undefined;
        let postEffectSettlement: Promise<void> | undefined;
        let effectApplied = false;
        const value = await capability.execute(input, {
          signal: controller.signal,
          ...(capability.effect === 'read' && !capability.changesReadState && !capability.propose
            ? { readCatalog }
            : {}),
          cancellationSignal: cancellationController.signal,
          isCurrent: () => {
            try {
              if (postEffectToken && !sameExecutionScope(token, postEffectToken)) return false;
              requireCurrent(postEffectToken ?? postReadToken ?? token);
              return true;
            } catch {
              return false;
            }
          },
          commitInternalState(commit) {
            if (controller.signal.aborted) {
              throw new DOMException('Assistant invocation was cancelled', 'AbortError');
            }
            const before = postReadToken ?? token;
            const registration = requireCurrent(before);
            const pageRevision = registration.contextRevision();
            const result = commit();
            // Internal state cannot authorize a concurrent page or identity change.
            if (capability.changesReadState) {
              const current = active();
              const after = current && tokenOf(current);
              // Declared read-state changes may publish new workspace observations,
              // but cannot change the page, its business revision, interaction or scope.
              if (
                current !== registration ||
                registration.contextRevision() !== pageRevision ||
                !after ||
                !sameAssistantInvocationToken(before, { ...after, contextRevision: before.contextRevision })
              )
                throw new StaleAssistantInvocationError();
            } else requireCurrent(before);
            registration.readStateRevision += 1;
            postReadToken = tokenOf(registration);
            return result;
          },
          applyEffect(effect, settle) {
            if (controller.signal.aborted) {
              throw new DOMException('Assistant invocation was cancelled', 'AbortError');
            }
            requireCurrent(postReadToken ?? token);
            if (capability.effect === 'read') throw new Error('Read capability cannot apply page effects');
            const previousEffectState = effectState;
            effectState = 'unknown';
            let result;
            try {
              result = effect();
            } catch (failure) {
              // Only the standard staged editor can prove that this update never published.
              // Earlier effects in the same capability remain applied or unknown.
              if (failure instanceof DraftUpdateRejectedError) effectState = previousEffectState;
              throw failure;
            }
            if (
              result !== null &&
              (typeof result === 'object' || typeof result === 'function') &&
              'then' in result &&
              typeof result.then === 'function'
            ) {
              // Execution has already started: observe rejection but do not claim a known outcome.
              void Promise.resolve(result).catch(() => undefined);
              throw new Error('Assistant page effects must commit synchronously');
            }
            effectState = 'effect-applied';
            effectApplied = true;
            const afterEffect = active();
            postEffectToken = afterEffect ? tokenOf(afterEffect) : undefined;
            if (settle) {
              const effectScope = postEffectToken;
              postEffectSettlement = Promise.resolve()
                .then(settle)
                .then((replacement) => {
                  const current = active();
                  const settledToken = current ? tokenOf(current) : undefined;
                  const sameSurface =
                    effectScope &&
                    settledToken &&
                    effectScope.pageInstanceKey === settledToken.pageInstanceKey &&
                    effectScope.surfaceGeneration === settledToken.surfaceGeneration;
                  if (sameSurface) {
                    if (!sameExecutionScope(effectScope, settledToken)) {
                      throw new StaleAssistantInvocationError();
                    }
                  } else if (
                    !replacement ||
                    !settledToken ||
                    !sameAssistantInvocationToken(replacement, settledToken)
                  ) {
                    throw new StaleAssistantInvocationError();
                  }
                  postEffectToken = settledToken;
                });
              // The executor may fail before awaiting settlement; still observe its rejection.
              void postEffectSettlement.catch(() => undefined);
            }
            return result;
          },
        });
        await postEffectSettlement;
        const current = active();
        const completedToken = current ? tokenOf(current) : undefined;
        if (explicitlyCancelled) {
          throw new DOMException('Assistant invocation was cancelled', 'AbortError');
        }
        if (effectApplied) {
          if (!sameAssistantInvocationToken(postEffectToken, completedToken)) {
            throw new StaleAssistantInvocationError();
          }
          return {
            value,
            contextChanged: true,
            ...(capability.present ? { presentation: capability.present(value) } : {}),
          };
        }
        if (controller.signal.aborted) {
          throw new DOMException('Assistant invocation was cancelled', 'AbortError');
        }
        if (!completedToken || !sameAssistantInvocationToken(postReadToken ?? token, completedToken))
          throw new StaleAssistantInvocationError();
        return {
          value,
          contextChanged: false,
          ...(postReadToken ? { readStateChanged: true } : {}),
          ...(capability.propose
            ? {
                confirmation: createAssistantOperationConfirmation(
                  capability.propose(value),
                  () => {
                    const current = currentToken();
                    return (
                      current !== undefined &&
                      current.identityScopeKey === token.identityScopeKey &&
                      current.pageInstanceKey === token.pageInstanceKey &&
                      current.surfaceGeneration === token.surfaceGeneration &&
                      current.executionScopeKey === token.executionScopeKey
                    );
                  },
                  Date.now,
                  language,
                  () => {
                    const current = currentToken();
                    // A successful write may rebuild its surface. That invalidates a new
                    // submission, but not its receipt in the same identity/business scope.
                    return (
                      current !== undefined &&
                      current.identityScopeKey === token.identityScopeKey &&
                      current.pageInstanceKey === token.pageInstanceKey &&
                      current.executionScopeKey === token.executionScopeKey
                    );
                  },
                ),
              }
            : {}),
          ...(capability.present ? { presentation: capability.present(value) } : {}),
        };
      })()
        .catch((error: unknown) => {
          if (effectState !== 'not-applied')
            throw new AssistantEffectInterruptedError(token, effectState, error);
          if (error instanceof OperationUsageError && !(error instanceof AssistantCapabilityUsageError))
            throw new AssistantCapabilityUsageError(error.textMessage ?? error.message, error.code);
          throw error;
        })
        .finally(() => {
          pending.delete(controller);
          signal?.removeEventListener('abort', abort);
        });
    },
  };
}

/** Compares page identity and revisions, independently of object property order. */
export function sameAssistantInvocationToken(
  left: AssistantInvocationToken | undefined,
  right: AssistantInvocationToken | undefined,
) {
  if (!left || !right) return left === right;
  return (
    left.identityScopeKey === right.identityScopeKey &&
    left.executionScopePending === right.executionScopePending &&
    left.executionScopeKey === right.executionScopeKey &&
    left.pageInstanceKey === right.pageInstanceKey &&
    left.surfaceGeneration === right.surfaceGeneration &&
    left.contextRevision === right.contextRevision &&
    (left.readStateRevision ?? 0) === (right.readStateRevision ?? 0) &&
    left.interactionRevision === right.interactionRevision &&
    left.fallback === right.fallback
  );
}

function sameExecutionScope(left: AssistantInvocationToken, right: AssistantInvocationToken) {
  return (
    left.identityScopeKey === right.identityScopeKey &&
    left.executionScopePending === right.executionScopePending &&
    left.executionScopeKey === right.executionScopeKey &&
    left.pageInstanceKey === right.pageInstanceKey &&
    left.surfaceGeneration === right.surfaceGeneration &&
    left.interactionRevision === right.interactionRevision &&
    left.fallback === right.fallback &&
    (left.contextRevision === right.contextRevision || left.interactionRevision !== undefined)
  );
}

/** Composition must never silently shadow another capability with the same code. */
function validateAssistantCapabilities(capabilities: AssistantCapability[]): AssistantCapability[] {
  const codes = new Set<string>();
  for (const capability of capabilities) {
    const code = capability.descriptor.code;
    if (!['read', 'page', 'draft', 'configuration-draft'].includes(capability.effect))
      throw new Error('Assistant capability must declare its effect boundary');
    if (!code || codes.has(code) || code.startsWith('assistant.')) {
      throw new Error(`Invalid or duplicate assistant capability code: ${code}`);
    }
    codes.add(code);
  }
  return capabilities;
}
