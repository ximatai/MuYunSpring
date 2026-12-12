import { expect, it } from 'vitest';
import { createAssistantDecisionPolicy } from '@/web-core/assistantDecisionPolicy';

const facts = {
  results: [],
  appliedEffectCount: 0,
  attemptedCallCount: 1,
  hasCalls: true,
  requiresUser: false,
  crossedScope: false,
};

it('charges failed decisions, bounds repairs independently and never grants a fresh budget on scope changes', () => {
  const policy = createAssistantDecisionPolicy(3);
  expect(policy.next()?.step).toBe(1);
  expect(policy.repairDeclaration()).toBe(true);
  expect(policy.next()?.step).toBe(2);
  policy.accept({ ...facts, crossedScope: true, appliedEffectCount: 1 });
  expect(policy.repairDeclaration()).toBe(false);
  expect(policy.next()?.step).toBe(3);
  expect(policy.next()).toBeUndefined();
  expect(policy.summary()).toEqual({ phase: 'summary', step: 4, normalLimit: 3, hardLimit: 3 });
});

it('does not treat a reordered or split selection of previously loaded names as progress', () => {
  const policy = createAssistantDecisionPolicy();
  const discover = (codes: string[]) => {
    expect(policy.next()).toBeDefined();
    return policy.accept({
      ...facts,
      results: [
        {
          execution: 'read',
          callId: 'load',
          capabilityCode: 'assistant.load-capabilities',
          input: { codes },
          output: { definitionsOnly: true, codes },
        },
      ],
    }).newObservations;
  };
  expect(discover(['one', 'two'])).toBe(1);
  expect(discover(['two', 'one'])).toBe(0);
  expect(discover(['one'])).toBe(0);
  expect(policy.next()).toBeUndefined();
});
