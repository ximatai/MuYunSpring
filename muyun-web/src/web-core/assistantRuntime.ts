import { createAssistantDecisionPolicy, type AssistantDecisionOutcome } from './assistantDecisionPolicy';
import type { AssistantModelRequestObservation } from './assistantTurnClient';
import { ASSISTANT_CAPABILITY_LOAD_CODE } from './assistantCapabilityCatalog';
import { AppError, platformErrorCodes } from './errors';
import type { AssistantOperationConfirmation } from './assistantConfirmation';
import type {
  AssistantCapabilityResult,
  AssistantExecutionBudget,
  AssistantConversationMessage,
  AssistantSelectionResponse,
  AssistantTurnOutput,
  AssistantTurnInput,
} from '@muyun/web-contracts';
import {
  currentAssistantToken,
  AssistantCapabilityUsageError,
  AssistantEffectInterruptedError,
  sameAssistantInvocationToken,
  StaleAssistantInvocationError,
  type AssistantInvocationToken,
  type AssistantCapabilitySelection,
  type AssistantExecutionPolicy,
  type AssistantExecutionEnvironment,
  type AssistantSurfaceSnapshot,
} from './assistantSurface';

const MAX_CALLS_PER_STEP = 8;
const HISTORY_LIMIT = 12;
const HISTORY_MESSAGE_LIMIT = 4_000;

/** Shared transport limits: newest dialogue and display observations fit the existing history contract. */
export function boundedAssistantConversationHistory(
  history: AssistantConversationMessage[],
): AssistantConversationMessage[] {
  const selected = new Map<number, AssistantConversationMessage>();
  let remaining = 16_000;
  const retain = (index: number) => {
    if (selected.has(index) || selected.size >= HISTORY_LIMIT) return;
    const item = history[index]!;
    const text = item.text.slice(0, HISTORY_MESSAGE_LIMIT);
    if (text.length > remaining) return;
    selected.set(index, { role: item.role, text });
    remaining -= text.length;
  };
  // Keep recent requests and the original goal separate. Reserve space for recent
  // outcomes and the four possible display observations before older discussion.
  const requests: number[] = [];
  const context: number[] = [];
  history.forEach(({ role }, index) => (role === 'user' ? requests : context).push(index));
  requests.slice(-3).reverse().forEach(retain);
  if (requests.length) retain(requests[0]!);
  context.slice(-4).reverse().forEach(retain);

  // At the message limit only, group adjacent older user turns in the retained
  // dialogue. Keep complete text in order, never crossing a retained result or
  // merging with the original goal, a recent request or the visible transcript.
  let adjacent: AssistantConversationMessage | undefined;
  for (let index = history.length - 1; index >= 0; index -= 1) {
    if (selected.has(index)) {
      adjacent = undefined;
      continue;
    }
    const item = history[index]!;
    if (item.role !== 'user') continue;
    if (selected.size < HISTORY_LIMIT) {
      retain(index);
      adjacent = selected.get(index);
    } else if (adjacent) {
      const addition = item.text + '\n\n';
      if (addition.length > remaining || addition.length + adjacent.text.length > HISTORY_MESSAGE_LIMIT)
        break;
      adjacent.text = addition + adjacent.text;
      remaining -= addition.length;
    }
  }
  for (let index = history.length - 1; index >= 0 && selected.size < HISTORY_LIMIT; index -= 1) retain(index);
  return [...selected].sort(([left], [right]) => left - right).map(([, item]) => item);
}

/** Ephemeral, display-only evidence within the existing conversation budget. Never archived or executable. */
export function createAssistantDisplayObservations() {
  let scope: string | undefined;
  const observations: Array<{ pageInstanceKey: string; text: string }> = [];
  function clear() {
    scope = undefined;
    observations.length = 0;
  }
  function forScope(token: AssistantInvocationToken | undefined) {
    if (
      !token ||
      token.fallback ||
      token.executionScopePending ||
      token.identityScopeKey === undefined ||
      token.executionScopeKey === undefined
    ) {
      clear();
      return [];
    }
    const currentScope = JSON.stringify([token.identityScopeKey, token.executionScopeKey]);
    if (scope !== currentScope) {
      clear();
      scope = currentScope;
    }
    return observations.map(({ text }) => ({ role: 'status' as const, text }));
  }
  return {
    clear,
    forScope,
    record(token: AssistantInvocationToken, observation: { pageInstanceKey: string; text: string }) {
      forScope(token);
      if (scope === undefined) return;
      const existing = observations.findIndex(
        ({ pageInstanceKey }) => pageInstanceKey === observation.pageInstanceKey,
      );
      if (existing >= 0) observations.splice(existing, 1);
      observations.push({
        pageInstanceKey: observation.pageInstanceKey,
        text:
          '本次任务的此前页面观察（读取时的显示值，可用于汇总回答；不能作为当前操作参数、权限或保存依据）：\n' +
          observation.text.slice(0, 2_000) +
          (observation.text.length > 2_000 ? '\n（观察已截断）' : ''),
      });
      if (observations.length > 4) observations.shift();
    },
  };
}

export type AssistantDisplayObservations = ReturnType<typeof createAssistantDisplayObservations>;

function capabilityFailure(error: unknown) {
  if (error instanceof AssistantCapabilityUsageError)
    return { code: error.code, message: error.message.slice(0, 500) };
  if (error instanceof AppError && (error.status === 403 || error.status === 404))
    return {
      code: 'RESOURCE_UNAVAILABLE',
      message:
        '当前身份或范围无法访问该资源，或资源已不存在。不要重复相同请求或绕过访问限制；请向用户说明阻断原因并核实范围。',
    };
  // Only the public validation contract is suitable for model self-correction.
  // Never forward arbitrary HTTP errors, transport errors, causes or server details.
  if (
    error instanceof AppError &&
    [400, 409, 422].includes(error.status ?? 0) &&
    ([platformErrorCodes.validationFailed, platformErrorCodes.conflictVersion] as string[]).includes(
      error.code,
    )
  )
    return { code: error.code, message: error.message.slice(0, 500) };
  return { code: 'CAPABILITY_FAILED', message: 'Capability execution failed' };
}

/** Observations are decision context, never execution authorization or a cache of invocations. */
interface AssistantReadContext {
  token?: AssistantInvocationToken;
  /** The most recent tool batch can outlive the snapshot across a rejected decision or a refresh. */
  resultToken?: AssistantInvocationToken;
  results: AssistantCapabilityResult[];
  readCatalog?: ReturnType<typeof createCatalogReader>;
}

/** Calls run sequentially. Retain only successful source reads, never their derived tool results. */
function createCatalogReader() {
  const catalogs = new Map<() => Promise<unknown>, unknown>();
  return async function readCatalog<T>(load: () => Promise<T>): Promise<T> {
    if (catalogs.has(load)) return catalogs.get(load) as T;
    const catalog = await load();
    catalogs.set(load, catalog);
    return catalog;
  };
}

function sameDefinitionScope(left: AssistantInvocationToken | undefined, right: AssistantInvocationToken) {
  return (
    left !== undefined &&
    left.identityScopeKey === right.identityScopeKey &&
    left.executionScopePending === right.executionScopePending &&
    left.executionScopeKey === right.executionScopeKey &&
    left.pageInstanceKey === right.pageInstanceKey &&
    left.surfaceGeneration === right.surfaceGeneration &&
    left.interactionRevision === right.interactionRevision &&
    left.fallback === right.fallback
  );
}

function isDefinitionObservation(result: AssistantCapabilityResult) {
  return (
    result.capabilityCode === ASSISTANT_CAPABILITY_LOAD_CODE &&
    result.execution === 'read' &&
    !result.error &&
    (result.output as { definitionsOnly?: unknown } | undefined)?.definitionsOnly === true
  );
}

function withReadContext(
  current: AssistantCapabilityResult[],
  memory: AssistantReadContext,
  token: AssistantInvocationToken,
): AssistantCapabilityResult[] {
  if (memory.resultToken && !sameAssistantInvocationToken(memory.resultToken, token)) {
    const keepDefinitions = sameDefinitionScope(memory.resultToken, token);
    current = current.filter(
      (result) => result.execution !== 'read' || (keepDefinitions && isDefinitionObservation(result)),
    );
  }
  if (!sameAssistantInvocationToken(memory.token, token)) {
    memory.readCatalog = undefined;
    // Retain names only; the live catalog rebuilds schemas and permissions on every request.
    memory.results = sameDefinitionScope(memory.token, token)
      ? memory.results.filter(isDefinitionObservation)
      : [];
  }
  memory.token = token;
  const keys = new Set(current.map((result) => JSON.stringify([result.capabilityCode, result.input])));
  let budget = 12_000;
  const retained: AssistantCapabilityResult[] = [];
  // Definition selections are small scope-local observations, not business facts.
  // Give them priority within the same bounded history so data churn does not
  // silently revoke already discovered tools. Schemas still come from the live catalog.
  const newest = [...memory.results].reverse();
  for (const result of [
    ...newest.filter(isDefinitionObservation),
    ...newest.filter((result) => !isDefinitionObservation(result)),
  ]) {
    const key = JSON.stringify([result.capabilityCode, result.input]);
    const size = JSON.stringify(result).length;
    if (keys.has(key) || size > budget || retained.length >= 16 - current.length) continue;
    keys.add(key);
    budget -= size;
    retained.unshift(result);
  }
  return [...retained, ...current];
}

export interface AssistantRuntimeStepResult {
  output: AssistantTurnOutput;
  confirmations?: AssistantOperationConfirmation[];
  results: AssistantCapabilityResult[];
  contextChanged: boolean;
  /** Successful capability invocations that committed an effect through applyEffect in this step. */
  appliedEffectCount: number;
}

interface InternalAssistantRuntimeStepResult extends AssistantRuntimeStepResult {
  readStateChanged?: boolean;
  unexecutedCapabilities?: string[];
  attemptedCallCount: number;
  restoredReadContext?: boolean;
  continuationToken?: AssistantInvocationToken;
  priorObservation?: { pageInstanceKey: string; text: string };
  replayableCalls: Map<string, AssistantCapabilityResult>;
}

export interface AssistantConversationOptions {
  /** Bounded schema names owned by the current conversation, never persisted or replayed. */
  capabilitySelection?: AssistantCapabilitySelection;
  displayObservations?: AssistantDisplayObservations;
  executionPolicy?: AssistantExecutionPolicy;
  signal?: AbortSignal;
  maxSteps?: number;
  /** Completed dialogue before the current user message. */
  history?: AssistantConversationMessage[];
  /** Structured answer to a selection shown by the immediately preceding assistant message. */
  selectionResponse?: AssistantSelectionResponse;
  onStep?(step: AssistantRuntimeStepResult): void | Promise<void>;
  /** A validated navigation crossed execution scopes; previous model observations were discarded. */
  onExecutionScopeChange?(): void;
  onTextDelta?(text: string, stepIndex: number): void;
  onTextDiscard?(stepIndex: number): void;
  onActivity?(phase: AssistantActivityPhase, stepIndex: number): void;
  /** Receives content-free execution facts for local diagnostics or a governed telemetry adapter. */
  onDiagnostic?(event: AssistantRuntimeDiagnosticEvent): void | Promise<void>;
}

export type AssistantActivityPhase = 'understanding' | 'executing' | 'responding';

type AssistantDiagnosticSurface = 'workbench' | 'module-page' | 'metadata-governance' | 'other';
type AssistantDiagnosticFinishReason = 'stop' | 'tool_calls' | 'length' | 'content_filter' | 'other';

export type AssistantRuntimeDiagnosticEvent =
  | ({
      type: 'model.request.completed';
      phase: 'work' | 'summary';
      stepIndex: number;
    } & AssistantModelRequestObservation)
  | { type: 'capability.elapsed'; stepIndex: number; capabilityCode: string; durationMs: number }
  | {
      type: 'decision.started';
      stepIndex: number;
      surface: AssistantDiagnosticSurface;
      backgroundContextRefreshed: boolean;
    }
  | {
      type: 'decision.completed';
      usage?: AssistantTurnOutput['usage'];
      stepIndex: number;
      finishReason?: AssistantDiagnosticFinishReason;
      toolCallCount: number;
      hasText: boolean;
    }
  | {
      type: 'decision.restarted';
      stepIndex: number;
      attempt: number;
      reason: 'background-context-refresh' | 'formal-surface-ready' | 'undeclared-tool';
    }
  | {
      type: 'decision.failed';
      stepIndex: number;
      reason:
        | 'context-changed'
        | 'cancelled'
        | 'surface-unavailable'
        | 'surface-settlement-failed'
        | 'model-request-failed';
    }
  | {
      type: 'capability.completed';
      stepIndex: number;
      capabilityCode: string;
      outcome: 'succeeded' | 'failed' | 'replayed';
      pageEffectApplied: boolean;
    }
  | {
      type: 'budget.progress';
      stepIndex: number;
      newObservations: number;
      appliedEffects: number;
      extended: boolean;
    }
  | {
      type: 'summary.completed';
      usage?: AssistantTurnOutput['usage'];
      succeeded: boolean;
      reason?: 'truncated' | 'undeclared-tool' | 'provider-rejected' | 'invalid-summary' | 'request-failed';
    }
  | {
      type: 'conversation.completed';
      stepCount: number;
      bounded: boolean;
    };

export interface AssistantConversationResult {
  steps: AssistantRuntimeStepResult[];
  termination: Exclude<AssistantDecisionOutcome, 'continue'> | 'step-limit';
}

export class AssistantConversationInterruptedError extends Error {
  constructor(
    readonly steps: readonly AssistantRuntimeStepResult[],
    cause: unknown,
    readonly termination:
      | 'cancelled'
      | 'context-changed'
      | 'execution-interrupted'
      | 'model-failed' = 'model-failed',
  ) {
    super('Assistant conversation interrupted with execution facts', { cause });
    this.name = 'AssistantConversationInterruptedError';
  }
}

class AssistantDecisionContextChangedError extends Error {
  constructor(readonly token: AssistantInvocationToken) {
    super('Assistant decision context changed before capability execution');
    this.name = 'AssistantDecisionContextChangedError';
  }
}

class AssistantRejectedDecisionError extends Error {
  constructor(
    readonly token: AssistantInvocationToken,
    readonly failure: AppError,
  ) {
    super('Assistant model decision rejected before execution', { cause: failure });
  }
}

/**
 * Runs the bounded tool loop for one user message. Every step takes a fresh
 * Surface snapshot so navigation and draft changes are observed before the
 * model decides its next action.
 */
export async function runAssistantConversation(
  environment: AssistantExecutionEnvironment,
  message: string,
  options: AssistantConversationOptions = {},
): Promise<AssistantConversationResult> {
  async function waitForFormalSurface(token: AssistantInvocationToken, stepIndex = 0) {
    try {
      return await environment.waitForActiveSurface({
        pageInstanceKey: token.pageInstanceKey,
        requireFormal: true,
        signal: options.signal,
        timeoutMs: 15_000,
      });
    } catch (error) {
      emitDiagnostic(options.onDiagnostic, {
        type: 'decision.failed',
        stepIndex,
        reason: isAbortError(error) ? 'cancelled' : 'surface-unavailable',
      });
      throw error;
    }
  }
  let initial = currentAssistantToken(environment);
  const identityScope = initial?.identityScopeKey;
  const initialScopePending = initial?.executionScopePending === true;
  if (initial && initialScopePending) initial = (await waitForFormalSurface(initial)).token;
  if (initial?.identityScopeKey !== identityScope) throw new StaleAssistantInvocationError();
  // Establish the visible conversation scope before accepting the first response.
  if (initialScopePending) options.onExecutionScopeChange?.();
  let executionScope = initial?.executionScopeKey;
  let history = initialScopePending ? [] : (options.history ?? []);
  const displayObservations = options.displayObservations ?? createAssistantDisplayObservations();
  const requestHistory = () =>
    boundedAssistantConversationHistory([
      ...history,
      ...displayObservations.forScope(currentAssistantToken(environment)),
    ]);
  const decisions = createAssistantDecisionPolicy(options.maxSteps);
  const steps: AssistantRuntimeStepResult[] = [];
  let results: AssistantCapabilityResult[] = [];
  let unexecutedCapabilities: string[] | undefined;
  const completedEffects: AssistantCapabilityResult[] = [];
  let readContext: AssistantReadContext = { results: [] };
  let settledCalls = new Map<string, AssistantCapabilityResult>();
  let expectedReplacementToken: AssistantInvocationToken | undefined;
  let decisionFeedback: AssistantTurnInput['decisionFeedback'];
  let declarationRecoveryCodes: string[] = [];
  let pendingSelectionResponse = options.selectionResponse;
  for (let budget = decisions.next(); budget; budget = decisions.next()) {
    const index = budget.step - 1;
    let current = currentAssistantToken(environment);
    if (current?.executionScopePending) current = (await waitForFormalSurface(current, index)).token;
    if (current?.identityScopeKey !== identityScope || current?.executionScopeKey !== executionScope) {
      throw new StaleAssistantInvocationError();
    }
    let step: InternalAssistantRuntimeStepResult;
    let streamedText = false;
    try {
      step = await runAssistantStepWithSettledCalls({
        environment,
        message,
        history: requestHistory(),
        previousResults: results,
        unexecutedCapabilities,
        signal: options.signal,
        settledCalls,
        stepIndex: index,
        selectionResponse: pendingSelectionResponse,
        onActivity: options.onActivity,
        onDiagnostic: options.onDiagnostic,
        onTextDelta: options.onTextDelta
          ? (text) => {
              streamedText = true;
              options.onTextDelta?.(text, index);
            }
          : undefined,
        readContext,
        executionPolicy: options.executionPolicy,
        capabilitySelection: options.capabilitySelection,
        decisionFeedback,
        declarationRecoveryCodes,
        executionBudget: budget,
      });
    } catch (caught) {
      let error = caught;
      if (streamedText) options.onTextDiscard?.(index);
      // The entire model decision was rejected before any calls reached the browser.
      // Re-plan once within the existing step budget; never retry transport or execution failures.
      if (error instanceof AssistantRejectedDecisionError) {
        if (!sameAssistantInvocationToken(error.token, currentAssistantToken(environment))) {
          error = new AssistantDecisionContextChangedError(error.token);
        } else if (!options.signal?.aborted && decisions.repairDeclaration()) {
          decisionFeedback = 'undeclared-tool';
          const missing = error.failure.details?.missingToolCodes;
          declarationRecoveryCodes = Array.isArray(missing)
            ? [
                ...new Set(
                  missing.filter((code): code is string => typeof code === 'string' && code.length <= 256),
                ),
              ].slice(0, 8)
            : [];
          emitDiagnostic(options.onDiagnostic, {
            type: 'decision.restarted',
            stepIndex: index,
            attempt: 1,
            reason: 'undeclared-tool',
          });
          continue;
        } else {
          error = error.failure;
        }
      }
      const replacement = currentAssistantToken(environment);
      const backgroundContextRefreshed =
        !hasAppliedCapabilityEffect(steps) && isSamePageSurfaceContextRefresh(error, replacement);
      const expectedSurfaceReplaced =
        expectedReplacementToken !== undefined &&
        error instanceof AssistantDecisionContextChangedError &&
        sameAssistantInvocationToken(error.token, expectedReplacementToken) &&
        isSamePageSurfaceReplacement(expectedReplacementToken, replacement);
      const restart =
        backgroundContextRefreshed || expectedSurfaceReplaced ? decisions.restartContext() : undefined;
      if (restart) {
        declarationRecoveryCodes = [];
        emitDiagnostic(options.onDiagnostic, {
          type: 'decision.restarted',
          stepIndex: index,
          attempt: restart,
          reason: expectedSurfaceReplaced ? 'formal-surface-ready' : 'background-context-refresh',
        });
        expectedReplacementToken = replacement;
        await delayForSurfaceReplacement(options.signal);
        continue;
      }
      if (error instanceof AssistantDecisionContextChangedError) {
        emitDiagnostic(options.onDiagnostic, {
          type: 'decision.failed',
          stepIndex: index,
          reason: 'context-changed',
        });
        if (hasAppliedCapabilityEffect(steps))
          throw new AssistantConversationInterruptedError(steps, error, 'context-changed');
        throw new StaleAssistantInvocationError();
      }
      if (error instanceof AssistantConversationInterruptedError) {
        throw new AssistantConversationInterruptedError(
          [...steps, ...error.steps],
          error.cause,
          error.termination,
        );
      }
      if (hasAppliedCapabilityEffect(steps)) {
        throw new AssistantConversationInterruptedError(
          steps,
          error,
          isAbortError(error)
            ? 'cancelled'
            : error instanceof StaleAssistantInvocationError
              ? 'context-changed'
              : 'model-failed',
        );
      }
      throw error;
    }
    pendingSelectionResponse = undefined;
    decisionFeedback = undefined;
    declarationRecoveryCodes = [];
    expectedReplacementToken = step.continuationToken;
    const crossedScope =
      step.continuationToken?.executionScopeKey !== undefined &&
      step.continuationToken.executionScopeKey !== executionScope;
    if (crossedScope) {
      const replacement = currentAssistantToken(environment);
      if (
        step.continuationToken?.identityScopeKey !== identityScope ||
        step.continuationToken?.pageInstanceKey === current?.pageInstanceKey ||
        !sameAssistantInvocationToken(step.continuationToken, replacement)
      )
        throw new StaleAssistantInvocationError();
      executionScope = step.continuationToken?.executionScopeKey;
      history = [];
      displayObservations.clear();
      results = [];
      completedEffects.length = 0;
      readContext = { results: [] };
    }
    if (
      !crossedScope &&
      step.priorObservation &&
      sameAssistantInvocationToken(step.continuationToken, currentAssistantToken(environment))
    ) {
      displayObservations.record(step.continuationToken!, step.priorObservation);
    }
    settledCalls = crossedScope ? new Map() : step.replayableCalls;
    unexecutedCapabilities = crossedScope ? undefined : step.unexecutedCapabilities;
    const { outcome, newObservations, extended } = decisions.accept({
      results: step.results,
      appliedEffectCount: step.appliedEffectCount,
      attemptedCallCount: step.attemptedCallCount,
      restoredReadContext: step.restoredReadContext,
      requiresUser: Boolean(step.confirmations?.length || step.output.selection),
      hasCalls: step.output.toolCalls.length > 0,
      crossedScope,
    });
    emitDiagnostic(options.onDiagnostic, {
      type: 'budget.progress',
      stepIndex: index,
      newObservations,
      appliedEffects: step.appliedEffectCount,
      extended,
    });
    const publicStep = toPublicStep(step);
    steps.push(publicStep);
    if (crossedScope) {
      options.onExecutionScopeChange?.();
      continue;
    }
    readContext.resultToken = step.continuationToken ?? readContext.token;
    await options.onStep?.(outcome === 'repeated-call' ? { ...publicStep, results: [] } : publicStep);
    if (outcome !== 'continue') {
      if (outcome === 'repeated-call') {
        results = [...completedEffects.slice(-8), ...step.results];
        await summarize();
      }
      emitDiagnostic(options.onDiagnostic, {
        type: 'conversation.completed',
        stepCount: steps.length,
        bounded: false,
      });
      return { steps, termination: outcome };
    }
    // Receipts have conversation-local identities: providers may reuse call IDs on later turns.
    results = [...completedEffects.slice(-8), ...step.results].map(
      ({ callId, capabilityCode, input, execution, output, error }) => ({
        callId,
        capabilityCode,
        input,
        execution,
        ...(output !== undefined ? { output } : {}),
        ...(error ? { error } : {}),
      }),
    );
    const observationToken = currentAssistantToken(environment);
    if (
      step.contextChanged ||
      step.readStateChanged ||
      !observationToken ||
      !sameAssistantInvocationToken(readContext.token, observationToken)
    ) {
      readContext.readCatalog = undefined;
      readContext.results = observationToken
        ? withReadContext(
            sameDefinitionScope(readContext.token, observationToken)
              ? step.results.filter(isDefinitionObservation)
              : [],
            readContext,
            observationToken,
          ).filter(isDefinitionObservation)
        : [];
      readContext.token = observationToken;
    } else {
      const reads = withReadContext(results, readContext, observationToken).filter(
        (result) => result.execution === 'read' && !result.error,
      );
      readContext.results = [
        ...reads.filter(isDefinitionObservation),
        ...reads.filter((result) => !isDefinitionObservation(result)).slice(-8),
      ]
        .slice(-16)
        .map((result, position) => ({ ...result, callId: `observation-${index}-${position}` }));
    }
    if (step.appliedEffectCount > 0) {
      const effect = step.results.at(-1);
      if (effect && !effect.error)
        completedEffects.push({
          ...effect,
          callId: `receipt-${index}-${effect.callId}`,
          output: { completed: true },
          presentation: undefined,
        });
    }
  }
  emitDiagnostic(options.onDiagnostic, {
    type: 'conversation.completed',
    stepCount: steps.length,
    bounded: true,
  });
  await summarize();
  return { steps, termination: 'step-limit' };

  async function summarize() {
    const token = currentAssistantToken(environment);
    try {
      if (!token || token.identityScopeKey !== identityScope || token.executionScopeKey !== executionScope)
        throw new StaleAssistantInvocationError();
      const budget = decisions.summary();
      const output = await environment.requestTurn(
        {
          message,
          capabilitySelection: options.capabilitySelection,
          history: requestHistory(),
          results: withReadContext(results, readContext, token),
          ...(unexecutedCapabilities?.length ? { unexecutedCapabilities } : {}),
          executionBudget: budget,
        },
        token,
        options.signal,
        {
          onRequestCompleted(observation) {
            emitDiagnostic(options.onDiagnostic, {
              type: 'model.request.completed',
              phase: 'summary',
              stepIndex: budget.step - 1,
              ...observation,
            });
          },
        },
        options.executionPolicy,
      );
      // A summary is never an execution step, even if a provider ignores the empty tool catalog.
      if (output.toolCalls.length || output.selection || !output.text?.trim())
        throw new AppError('Invalid summary', { code: 'ASSISTANT_INVALID_SUMMARY' });
      const summary = { output, results: [], contextChanged: false, appliedEffectCount: 0 };
      await options.onStep?.(summary);
      steps.push(summary);
      emitDiagnostic(options.onDiagnostic, {
        type: 'summary.completed',
        succeeded: true,
        ...(output.usage ? { usage: output.usage } : {}),
      });
    } catch (error) {
      if (options.signal?.aborted || error instanceof StaleAssistantInvocationError || isAbortError(error)) {
        if (hasAppliedCapabilityEffect(steps))
          throw new AssistantConversationInterruptedError(
            steps,
            error,
            options.signal?.aborted || isAbortError(error) ? 'cancelled' : 'context-changed',
          );
        throw error;
      }
      const summaryFailureReasons = {
        ASSISTANT_INVALID_SUMMARY: 'invalid-summary',
        AI_MODEL_OUTPUT_TRUNCATED: 'truncated',
        AI_MODEL_UNDECLARED_TOOL: 'undeclared-tool',
        AI_PROVIDER_REQUEST_REJECTED: 'provider-rejected',
      } as const;
      const reason =
        error instanceof AppError && Object.hasOwn(summaryFailureReasons, error.code)
          ? summaryFailureReasons[error.code as keyof typeof summaryFailureReasons]
          : 'request-failed';
      emitDiagnostic(options.onDiagnostic, { type: 'summary.completed', succeeded: false, reason });
    }
  }
}

function hasAppliedCapabilityEffect(steps: readonly AssistantRuntimeStepResult[]) {
  return steps.some((step) => step.appliedEffectCount > 0);
}

/**
 * Executes one bounded model step. A context-changing capability ends the step;
 * the caller starts the next turn from a fresh Surface snapshot.
 */
export async function runAssistantStep(
  environment: AssistantExecutionEnvironment,
  message: string,
  previousResults: AssistantCapabilityResult[] = [],
  signal?: AbortSignal,
): Promise<AssistantRuntimeStepResult> {
  return toPublicStep(
    await runAssistantStepWithSettledCalls({
      environment,
      message,
      history: [],
      previousResults,
      signal,
      settledCalls: new Map(),
    }),
  );
}

function toPublicStep(step: InternalAssistantRuntimeStepResult): AssistantRuntimeStepResult {
  return {
    output: step.output,
    ...(step.confirmations?.length ? { confirmations: step.confirmations } : {}),
    results: step.results,
    contextChanged: step.contextChanged,
    appliedEffectCount: step.appliedEffectCount,
  };
}

interface AssistantStepRequest {
  environment: AssistantExecutionEnvironment;
  message: string;
  history: AssistantConversationMessage[];
  previousResults: AssistantCapabilityResult[];
  unexecutedCapabilities?: string[];
  signal?: AbortSignal;
  settledCalls: Map<string, AssistantCapabilityResult>;
  stepIndex?: number;
  selectionResponse?: AssistantSelectionResponse;
  onActivity?: AssistantConversationOptions['onActivity'];
  onDiagnostic?: AssistantConversationOptions['onDiagnostic'];
  onTextDelta?: (text: string) => void;
  readContext?: AssistantReadContext;
  capabilitySelection?: AssistantCapabilitySelection;
  executionPolicy?: AssistantExecutionPolicy;
  executionBudget?: AssistantExecutionBudget;
  decisionFeedback?: AssistantTurnInput['decisionFeedback'];
  declarationRecoveryCodes?: string[];
}

async function runAssistantStepWithSettledCalls({
  environment,
  message,
  history,
  previousResults,
  unexecutedCapabilities,
  signal,
  settledCalls,
  stepIndex = 0,
  selectionResponse,
  onActivity,
  onDiagnostic,
  onTextDelta,
  readContext = { results: [] },
  capabilitySelection,
  executionPolicy,
  executionBudget,
  decisionFeedback,
  declarationRecoveryCodes,
}: AssistantStepRequest): Promise<InternalAssistantRuntimeStepResult> {
  const initialToken = currentAssistantToken(environment);
  if (!initialToken) throw new Error('No assistant surface is active');
  let snapshot: AssistantSurfaceSnapshot;
  try {
    snapshot = await environment.settleActiveSurface(initialToken, signal);
  } catch (error) {
    if (!signal?.aborted && (error instanceof StaleAssistantInvocationError || isAbortError(error))) {
      throw new AssistantDecisionContextChangedError(initialToken);
    }
    emitDiagnostic(onDiagnostic, {
      type: 'decision.failed',
      stepIndex,
      reason: isAbortError(error) ? 'cancelled' : 'surface-settlement-failed',
    });
    throw error;
  }
  emitDiagnostic(onDiagnostic, {
    type: 'decision.started',
    stepIndex,
    surface: diagnosticSurface(snapshot.context.surface),
    backgroundContextRefreshed: initialToken.contextRevision !== snapshot.token.contextRevision,
  });
  previousResults = withReadContext(previousResults, readContext, snapshot.token);
  onActivity?.('understanding', stepIndex);
  let output: AssistantTurnOutput;
  try {
    output = await environment.requestTurn(
      {
        message,
        capabilitySelection,
        history,
        results: previousResults,
        ...(unexecutedCapabilities?.length ? { unexecutedCapabilities } : {}),
        executionBudget,
        ...(decisionFeedback ? { decisionFeedback } : {}),
        declarationRecoveryCodes,
        ...(selectionResponse ? { selectionResponse } : {}),
      },
      snapshot.token,
      signal,
      {
        ...(onTextDelta
          ? {
              onTextDelta(text: string) {
                onActivity?.('responding', stepIndex);
                onTextDelta(text);
              },
            }
          : {}),
        onRequestCompleted(observation) {
          emitDiagnostic(onDiagnostic, {
            type: 'model.request.completed',
            phase: 'work',
            stepIndex,
            ...observation,
          });
        },
      },
      executionPolicy,
    );
  } catch (error) {
    if (!signal?.aborted && (error instanceof StaleAssistantInvocationError || isAbortError(error))) {
      throw new AssistantDecisionContextChangedError(snapshot.token);
    }
    emitDiagnostic(onDiagnostic, {
      type: 'decision.failed',
      stepIndex,
      reason: isAbortError(error) ? 'cancelled' : 'model-request-failed',
    });
    if (error instanceof AppError && error.code === 'AI_MODEL_UNDECLARED_TOOL')
      throw new AssistantRejectedDecisionError(snapshot.token, error);
    throw error;
  }
  emitDiagnostic(onDiagnostic, {
    type: 'decision.completed',
    ...(output.usage ? { usage: output.usage } : {}),
    stepIndex,
    ...(output.finishReason ? { finishReason: diagnosticFinishReason(output.finishReason) } : {}),
    toolCallCount: output.toolCalls.length,
    hasText: Boolean(output.text?.trim()),
  });
  if (output.toolCalls.length > MAX_CALLS_PER_STEP) {
    throw new Error(`Assistant returned more than ${MAX_CALLS_PER_STEP} capability calls`);
  }
  if (output.toolCalls.length > 0) onActivity?.('executing', stepIndex);
  const results: AssistantCapabilityResult[] = [];
  // Keep earlier same-context calls as well as the immediately previous step.
  const replayableCalls = new Map(settledCalls);
  let attemptedCallCount = 0;
  let appliedEffectCount = 0;
  let restoredReadContext = false;
  readContext.readCatalog ??= createCatalogReader();
  for (const call of output.toolCalls) {
    const callKey = capabilityCallKey(snapshot.token, call.code, call.input);
    // Definition selection changes the next request even when the same observation remains in history.
    // Reapply this read-only selection; the existing no-progress and hard-step limits still bound loops.
    const settled = call.code === ASSISTANT_CAPABILITY_LOAD_CODE ? undefined : replayableCalls.get(callKey);
    if (settled) {
      results.push({ ...settled, callId: call.id });
      // Evicted evidence may be requested again without repeating its execution.
      // Let the model use it before treating another identical request as a loop.
      if (
        settled.execution === 'read' &&
        !settled.error &&
        !previousResults.some(
          (result) =>
            capabilityCallKey(snapshot.token, result.capabilityCode, result.input) === callKey &&
            JSON.stringify(result.output) === JSON.stringify(settled.output),
        )
      )
        restoredReadContext = true;
      replayableCalls.set(callKey, settled);
      emitDiagnostic(onDiagnostic, {
        type: 'capability.completed',
        stepIndex,
        capabilityCode: diagnosticCapabilityCode(call.code),
        outcome: 'replayed',
        pageEffectApplied: false,
      });
      continue;
    }
    attemptedCallCount += 1;
    const capabilityStarted = performance.now();
    try {
      const invocation = await environment.invoke(
        call,
        snapshot.token,
        signal,
        executionPolicy,
        readContext.readCatalog,
      );
      const result: AssistantCapabilityResult = {
        callId: call.id,
        capabilityCode: call.code,
        input: call.input as Record<string, unknown>,
        execution: invocation.contextChanged ? 'effect-applied' : 'read',
        output: invocation.value,
        ...(invocation.presentation ? { presentation: invocation.presentation } : {}),
      };
      results.push(result);
      if (invocation.confirmation) {
        return {
          output,
          results,
          confirmations: [invocation.confirmation],
          contextChanged: false,
          appliedEffectCount,
          attemptedCallCount,
          replayableCalls,
        };
      }
      replayableCalls.set(callKey, result);
      if (invocation.contextChanged || invocation.readStateChanged) {
        if (invocation.contextChanged) appliedEffectCount += 1;
        emitDiagnostic(onDiagnostic, {
          type: 'capability.completed',
          stepIndex,
          capabilityCode: diagnosticCapabilityCode(call.code),
          outcome: 'succeeded',
          pageEffectApplied: invocation.contextChanged,
        });
        const continuationToken = currentAssistantToken(environment);
        if (continuationToken) {
          replayableCalls.set(capabilityCallKey(continuationToken, call.code, call.input), result);
        }
        return {
          output,
          // Reads made before the state transition no longer describe the current selection/draft.
          results: results.filter(
            (entry) => entry === result || entry.execution !== 'read' || isDefinitionObservation(entry),
          ),
          contextChanged: invocation.contextChanged,
          readStateChanged: invocation.readStateChanged,
          unexecutedCapabilities: output.toolCalls
            .slice(output.toolCalls.indexOf(call) + 1)
            .map(({ code }) => code),
          attemptedCallCount,
          appliedEffectCount,
          continuationToken,
          ...(invocation.contextChanged &&
          snapshot.observationSummary &&
          continuationToken &&
          !snapshot.token.fallback &&
          !continuationToken.fallback &&
          !snapshot.token.executionScopePending &&
          !continuationToken.executionScopePending &&
          snapshot.token.executionScopeKey !== undefined &&
          snapshot.token.executionScopeKey === continuationToken.executionScopeKey &&
          snapshot.token.identityScopeKey === continuationToken.identityScopeKey &&
          snapshot.token.pageInstanceKey !== continuationToken.pageInstanceKey
            ? {
                priorObservation: {
                  pageInstanceKey: snapshot.token.pageInstanceKey,
                  text: snapshot.observationSummary,
                },
              }
            : {}),
          replayableCalls,
        };
      }
      emitDiagnostic(onDiagnostic, {
        type: 'capability.completed',
        stepIndex,
        capabilityCode: diagnosticCapabilityCode(call.code),
        outcome: 'succeeded',
        pageEffectApplied: false,
      });
    } catch (error) {
      if (error instanceof AssistantEffectInterruptedError) {
        results.push({
          callId: call.id,
          capabilityCode: call.code,
          input: call.input as Record<string, unknown>,
          execution: error.execution,
        });
        const interrupted = {
          output,
          results,
          contextChanged: true,
          appliedEffectCount: error.execution === 'effect-applied' ? 1 : 0,
        };
        throw new AssistantConversationInterruptedError(
          [interrupted],
          error.cause,
          isAbortError(error.cause)
            ? 'cancelled'
            : error.cause instanceof StaleAssistantInvocationError
              ? 'context-changed'
              : 'execution-interrupted',
        );
      }
      if (error instanceof StaleAssistantInvocationError || isAbortError(error)) {
        if (appliedEffectCount === 0 && !signal?.aborted) {
          throw new AssistantDecisionContextChangedError(snapshot.token);
        }
        throw error;
      }
      results.push({
        callId: call.id,
        capabilityCode: call.code,
        input: call.input as Record<string, unknown>,
        execution: 'not-applied',
        error: capabilityFailure(error),
      });
      // Repeating a rejected call in the same snapshot cannot repair it.
      // Changed input or an explicit new user turn may try again. Unknown effects terminate above.
      replayableCalls.set(callKey, results.at(-1)!);
      emitDiagnostic(onDiagnostic, {
        type: 'capability.completed',
        stepIndex,
        capabilityCode: diagnosticCapabilityCode(call.code),
        outcome: 'failed',
        pageEffectApplied: false,
      });
    } finally {
      emitDiagnostic(onDiagnostic, {
        type: 'capability.elapsed',
        stepIndex,
        capabilityCode: diagnosticCapabilityCode(call.code),
        durationMs: Math.max(0, performance.now() - capabilityStarted),
      });
    }
    if (!sameAssistantInvocationToken(snapshot.token, currentAssistantToken(environment))) {
      return {
        output,
        results,
        contextChanged: true,
        attemptedCallCount,
        appliedEffectCount,
        replayableCalls,
      };
    }
  }
  return {
    output,
    results,
    contextChanged: false,
    attemptedCallCount,
    restoredReadContext,
    appliedEffectCount,
    replayableCalls,
  };
}

function emitDiagnostic(
  observer: AssistantConversationOptions['onDiagnostic'],
  event: AssistantRuntimeDiagnosticEvent,
) {
  if (!observer) return;
  try {
    void Promise.resolve(observer(event)).catch(() => undefined);
  } catch {
    // Diagnostics must never alter assistant execution.
  }
}

function diagnosticSurface(surface: string): AssistantDiagnosticSurface {
  if (surface === 'workbench' || surface === 'module-page' || surface === 'metadata-governance') {
    return surface;
  }
  return 'other';
}

function diagnosticFinishReason(finishReason: string): AssistantDiagnosticFinishReason {
  const normalized = finishReason.toLowerCase();
  if (
    normalized === 'stop' ||
    normalized === 'tool_calls' ||
    normalized === 'length' ||
    normalized === 'content_filter'
  ) {
    return normalized;
  }
  return 'other';
}

function diagnosticCapabilityCode(code: string) {
  return /^[a-z][a-z0-9_.-]{0,79}$/i.test(code) ? code : 'other';
}

function capabilityCallKey(token: AssistantInvocationToken, code: string, input: unknown) {
  return JSON.stringify([token, code, canonicalCapabilityInput(input)]);
}

function canonicalCapabilityInput(input: unknown): unknown {
  if (Array.isArray(input)) return input.map(canonicalCapabilityInput);
  if (!input || typeof input !== 'object') return input;
  return Object.fromEntries(
    Object.entries(input as Record<string, unknown>)
      .sort(([left], [right]) => left.localeCompare(right))
      .map(([key, value]) => [key, canonicalCapabilityInput(value)]),
  );
}

function isSamePageSurfaceReplacement(
  previous: AssistantInvocationToken,
  current: AssistantInvocationToken | undefined,
) {
  return (
    current !== undefined &&
    previous.pageInstanceKey === current.pageInstanceKey &&
    previous.surfaceGeneration !== current.surfaceGeneration &&
    previous.fallback &&
    !current.fallback
  );
}

function isSamePageSurfaceContextRefresh(error: unknown, current: AssistantInvocationToken | undefined) {
  if (!(error instanceof AssistantDecisionContextChangedError) || current === undefined) return false;
  const previous = error.token;
  return (
    previous.pageInstanceKey === current.pageInstanceKey &&
    previous.surfaceGeneration === current.surfaceGeneration &&
    previous.fallback === current.fallback &&
    previous.interactionRevision !== undefined &&
    previous.interactionRevision === current.interactionRevision &&
    previous.contextRevision !== current.contextRevision
  );
}

function isAbortError(error: unknown) {
  return error instanceof DOMException && error.name === 'AbortError';
}

function delayForSurfaceReplacement(signal?: AbortSignal) {
  return new Promise<void>((resolve, reject) => {
    if (signal?.aborted) {
      reject(new DOMException('Assistant invocation was cancelled', 'AbortError'));
      return;
    }
    const finish = () => {
      signal?.removeEventListener('abort', abort);
      resolve();
    };
    const abort = () => {
      globalThis.clearTimeout(timeout);
      reject(new DOMException('Assistant invocation was cancelled', 'AbortError'));
    };
    const timeout = globalThis.setTimeout(finish, 50);
    signal?.addEventListener('abort', abort, { once: true });
  });
}
