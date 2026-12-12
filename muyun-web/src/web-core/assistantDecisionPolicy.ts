import type { AssistantCapabilityResult, AssistantExecutionBudget } from '@muyun/web-contracts';
import { ASSISTANT_CAPABILITY_LOAD_CODE } from './assistantCapabilityCatalog';

const NORMAL_LIMIT = 8;
const HARD_LIMIT = 12;
const CONTEXT_RESTART_LIMIT = 3;

interface DecisionFacts {
  results: readonly AssistantCapabilityResult[];
  appliedEffectCount: number;
  attemptedCallCount: number;
  restoredReadContext?: boolean;
  hasCalls: boolean;
  requiresUser: boolean;
  crossedScope: boolean;
}

export type AssistantDecisionOutcome = 'continue' | 'waiting-for-user' | 'stopped' | 'repeated-call';

/** One user request. No page access, effect handles, model transport or business-specific routing. */
export function createAssistantDecisionPolicy(maxSteps?: number) {
  const normalLimit = maxSteps ?? NORMAL_LIMIT;
  if (!Number.isInteger(normalLimit) || normalLimit < 1 || normalLimit > NORMAL_LIMIT)
    throw new Error('Assistant conversation maxSteps must be between 1 and ' + NORMAL_LIMIT);
  const hardLimit = maxSteps ?? HARD_LIMIT;
  const observations = new Set<string>();
  let attempts = 0;
  let stalled = 0;
  let refreshes = 0;
  let repaired = false;
  let madeProgress = false;

  function next(): AssistantExecutionBudget | undefined {
    if (attempts >= hardLimit || (attempts >= normalLimit && !madeProgress) || stalled >= 2) return;
    return { phase: 'work', step: ++attempts, normalLimit, hardLimit };
  }

  function record(result: AssistantCapabilityResult) {
    if (result.error || result.execution !== 'read') return false;
    // Permuting or splitting an already loaded batch yields no new definitions.
    if (result.capabilityCode === ASSISTANT_CAPABILITY_LOAD_CODE) {
      const codes = (result.output as { codes?: unknown } | undefined)?.codes;
      const before = observations.size;
      if (Array.isArray(codes))
        for (const code of codes) if (typeof code === 'string') observations.add('definition:' + code);
      return before !== observations.size;
    }
    const key = JSON.stringify([result.capabilityCode, result.output]);
    if (observations.has(key)) return false;
    observations.add(key);
    return true;
  }

  function accept(facts: DecisionFacts) {
    refreshes = 0;
    if (facts.crossedScope) observations.clear();
    const newObservations = facts.crossedScope ? 0 : facts.results.filter(record).length;
    madeProgress = newObservations > 0 || facts.appliedEffectCount > 0;
    stalled = madeProgress ? 0 : stalled + 1;
    let outcome: AssistantDecisionOutcome = 'continue';
    if (!facts.crossedScope) {
      if (facts.requiresUser) outcome = 'waiting-for-user';
      else if (!facts.hasCalls) outcome = 'stopped';
      else if (!facts.attemptedCallCount && !facts.restoredReadContext) outcome = 'repeated-call';
    }
    return { outcome, newObservations, extended: attempts > normalLimit };
  }

  return {
    next,
    accept,
    summary(): AssistantExecutionBudget {
      return { phase: 'summary', step: attempts + 1, normalLimit, hardLimit };
    },
    // The environment establishes eligibility. Replanning never refunds an attempted decision.
    restartContext() {
      return refreshes < CONTEXT_RESTART_LIMIT ? ++refreshes : undefined;
    },
    repairDeclaration() {
      if (repaired) return false;
      repaired = true;
      return true;
    },
  };
}
