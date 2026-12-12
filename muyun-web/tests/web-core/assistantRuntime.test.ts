import { AppError } from '@/web-core/errors';
import type { AssistantTurnInput, AssistantConversationMessage } from '@muyun/web-contracts';
import { expect, it, vi } from 'vitest';
import {
  AssistantCapabilityUsageError,
  AssistantConversationInterruptedError,
  createAssistantSurfaceRegistry,
  createAssistantDisplayObservations,
  runAssistantConversation,
  runAssistantStep,
  StaleAssistantInvocationError,
  type AssistantCapability,
  type AssistantActivityPhase,
  type AssistantExecutionEnvironment,
  type AssistantRuntimeDiagnosticEvent,
} from '@muyun/web-core';

it.each([false, true])(
  'redeclares an evicted tool within the live bounded policy before replanning (readOnly: %s)',
  async (readOnly) => {
    const execute = vi.fn(async () => ({ verified: true }));
    const write = vi.fn();
    const registry = createAssistantSurfaceRegistry();
    const requestTurn = vi.fn().mockImplementation(async (input: AssistantTurnInput) => {
      const turn = requestTurn.mock.calls.length;
      if (turn === 1)
        return {
          toolCalls: [
            {
              id: 'load',
              code: 'assistant.load-capabilities',
              input: {
                codes: Array.from({ length: 8 }, (_, i) => `page.read-${i}`),
              },
            },
          ],
        };
      if (turn === 2) {
        expect(input.capabilities.map((c) => c.code)).not.toContain('page.read-12');
        throw new AppError('private output', {
          code: 'AI_MODEL_UNDECLARED_TOOL',
          status: 502,
          details: { missingToolCodes: ['page.read-12', 'absent.tool', ...(readOnly ? ['form.patch'] : [])] },
        });
      }
      if (turn === 3) {
        expect(input.capabilities).toHaveLength(9);
        expect(input.capabilities.map((c) => c.code)).toContain('page.read-12');
        expect(input.capabilities.map((c) => c.code)).not.toContain('absent.tool');
        if (readOnly) expect(input.capabilities.map((c) => c.code)).not.toContain('form.patch');
        expect(input.decisionFeedback).toBe('undeclared-tool');
        expect(JSON.stringify(input)).not.toContain('private output');
        expect(input).not.toHaveProperty('declarationRecoveryCodes');
        return { toolCalls: [{ id: 'fresh-read', code: 'page.read-12', input: {} }] };
      }
      return { text: 'done', toolCalls: [] };
    });
    registry.register({
      pageInstanceKey: 'page',
      contextRevision: () => 'stable',
      surface: {
        describe: () => ({ surface: 'module-page', facts: {} }),
        requestTurn,
        capabilities: () => [
          ...Array.from(
            { length: 13 },
            (_, i): AssistantCapability => ({
              effect: 'read',
              descriptor: { code: `page.read-${i}`, description: 'Read', inputSchema: {} },
              parseInput: (input) => input,
              execute,
            }),
          ),
          {
            effect: 'draft',
            descriptor: { code: 'form.patch', description: 'Patch', inputSchema: {} },
            parseInput: (input) => input,
            execute: write,
          },
        ],
      },
    });
    registry.activate('page');
    expect(
      (await runAssistantConversation(registry, 'inspect', { executionPolicy: { readOnly } })).termination,
    ).toBe('stopped');
    expect(execute).toHaveBeenCalledOnce();
    expect(write).not.toHaveBeenCalled();
    expect(requestTurn).toHaveBeenCalledTimes(4);
  },
);

it('reports user-facing activity phases from runtime facts', async () => {
  const phases: AssistantActivityPhase[] = [];
  const registry = createAssistantSurfaceRegistry();
  registry.register({
    pageInstanceKey: 'tab-a',
    contextRevision: () => 'stable',
    surface: {
      describe: () => ({ surface: 'module-page', facts: {} }),
      capabilities: () => [
        {
          effect: 'page',
          descriptor: { code: 'page.inspect', description: 'Inspect', inputSchema: {} },
          parseInput: (input) => input,
          execute: async () => ({ inspected: true }),
        },
      ],
      requestTurn: vi
        .fn()
        .mockResolvedValueOnce({
          toolCalls: [{ id: 'call-1', code: 'page.inspect', input: {} }],
        })
        .mockImplementationOnce(async (_input, _signal, progress) => {
          progress?.onTextDelta?.('完成');
          return { text: '完成', toolCalls: [] };
        }),
    },
  });
  registry.activate('tab-a');

  await runAssistantConversation(registry, '检查当前页面', {
    onTextDelta() {},
    onActivity(phase) {
      phases.push(phase);
    },
  });

  expect(phases).toEqual(['understanding', 'executing', 'understanding', 'responding']);
});

it('emits content-free structured diagnostics without affecting execution', async () => {
  const diagnostics: AssistantRuntimeDiagnosticEvent[] = [];
  const registry = createAssistantSurfaceRegistry();
  registry.register({
    pageInstanceKey: 'tab-a',
    contextRevision: () => 'stable',
    surface: {
      describe: () => ({ surface: 'module-page', facts: { record: 'private-record' } }),
      capabilities: () => [
        {
          effect: 'page',
          descriptor: { code: 'page.inspect', description: 'Inspect', inputSchema: {} },
          parseInput: (input) => input,
          execute: async () => ({ detail: 'private-result' }),
        },
      ],
      requestTurn: vi
        .fn()
        .mockResolvedValueOnce({
          text: 'private-model-text',
          requestId: 'request-1',
          usage: { inputTokens: 42, outputTokens: 10, totalTokens: 52 },
          finishReason: 'tool_calls',
          toolCalls: [{ id: 'call-1', code: 'page.inspect', input: { secret: 'private-input' } }],
        })
        .mockResolvedValueOnce({ text: 'done', finishReason: 'stop', toolCalls: [] }),
    },
  });
  registry.activate('tab-a');

  await runAssistantConversation(registry, 'private-user-message', {
    onDiagnostic(event) {
      diagnostics.push(event);
    },
  });

  expect(diagnostics).toEqual(
    expect.arrayContaining([
      expect.objectContaining({ type: 'decision.started', surface: 'module-page' }),
      expect.objectContaining({
        type: 'decision.completed',
        toolCallCount: 1,
        usage: { inputTokens: 42, outputTokens: 10, totalTokens: 52 },
      }),
      expect.objectContaining({
        type: 'capability.completed',
        capabilityCode: 'page.inspect',
        outcome: 'succeeded',
      }),
      expect.objectContaining({ type: 'conversation.completed', bounded: false }),
    ]),
  );
  expect(JSON.stringify(diagnostics)).not.toMatch(
    /private-user-message|private-model-text|private-input|private-result|private-record|request-1/,
  );
});

it('ignores synchronous and asynchronous diagnostic observer failures', async () => {
  const registry = createAssistantSurfaceRegistry();
  registry.register({
    pageInstanceKey: 'tab-a',
    contextRevision: () => 'stable',
    surface: {
      describe: () => ({ surface: 'workbench', facts: {} }),
      capabilities: () => [],
      requestTurn: async () => ({ text: 'done', toolCalls: [] }),
    },
  });
  registry.activate('tab-a');

  await expect(
    runAssistantConversation(registry, 'hello', {
      onDiagnostic() {
        throw new Error('diagnostic adapter failed');
      },
    }),
  ).resolves.toMatchObject({ termination: 'stopped' });

  await expect(
    runAssistantConversation(registry, 'hello', {
      async onDiagnostic() {
        throw new Error('async diagnostic adapter failed');
      },
    }),
  ).resolves.toMatchObject({ termination: 'stopped' });
});

it('waits for background page transitions before asking the model to decide', async () => {
  let revision = 'loading';
  const requestTurn = vi.fn(async () => ({ text: '页面已经就绪', toolCalls: [] }));
  const registry = createAssistantSurfaceRegistry();
  registry.register({
    pageInstanceKey: 'tab-a',
    contextRevision: () => revision,
    interactionRevision: () => 'same-user-scope',
    settle: async () => {
      revision = 'ready';
    },
    surface: {
      describe: () => ({ surface: 'module-page', facts: { revision } }),
      capabilities: () => [],
      requestTurn,
    },
  });
  registry.activate('tab-a');

  await runAssistantConversation(registry, '继续');

  expect(requestTurn).toHaveBeenCalledWith(
    expect.objectContaining({
      context: expect.objectContaining({ facts: expect.objectContaining({ revision: 'ready' }) }),
    }),
    expect.any(AbortSignal),
    expect.objectContaining({ onRequestCompleted: expect.any(Function) }),
  );
});

it('executes declared capabilities and ends the step when their effect changes context', async () => {
  let revision = 'draft-before';
  const patch: AssistantCapability = {
    effect: 'page',
    descriptor: {
      code: 'form.patch-draft',
      description: 'Patch draft',
      inputSchema: { type: 'object' },
    },
    parseInput: (input) => input,
    async execute(_input, context) {
      context.applyEffect(() => {
        revision = 'draft-after';
      });
      return { changed: true };
    },
  };
  const requestTurn = vi.fn(async () => ({
    toolCalls: [{ id: 'call-1', code: 'form.patch-draft', input: { title: 'Done' } }],
    finishReason: 'tool_calls',
  }));
  const registry = createAssistantSurfaceRegistry();
  registry.register({
    pageInstanceKey: 'tab-a',
    contextRevision: () => revision,
    surface: {
      describe: () => ({ surface: 'module-page', facts: {} }),
      capabilities: () => [patch],
      requestTurn,
    },
  });
  registry.activate('tab-a');

  const result = await runAssistantStep(registry, 'fill title');

  expect(result.results).toEqual([
    {
      callId: 'call-1',
      capabilityCode: 'form.patch-draft',
      input: { title: 'Done' },
      execution: 'effect-applied',
      output: { changed: true },
    },
  ]);
  expect(result.contextChanged).toBe(true);
  expect(result.appliedEffectCount).toBe(1);
});

it('passes clarification history to the model without interpreting it in the executor', async () => {
  let revision = 'before';
  const registry = createAssistantSurfaceRegistry();
  const requestTurn = vi
    .fn()
    .mockResolvedValueOnce({
      toolCalls: [{ id: 'call-1', code: 'form.patch-draft', input: {} }],
      finishReason: 'tool_calls',
    })
    .mockResolvedValueOnce({ text: '已填写', toolCalls: [] });
  registry.register({
    pageInstanceKey: 'tab-a',
    contextRevision: () => revision,
    surface: {
      describe: () => ({ surface: 'module-page', facts: {} }),
      capabilities: () => [
        {
          effect: 'page',
          descriptor: { code: 'form.patch-draft', description: 'Patch draft', inputSchema: {} },
          parseInput: (input) => input,
          async execute(_input, context) {
            context.applyEffect(() => {
              revision = 'after';
            });
            return { changed: true };
          },
        },
      ],
      requestTurn,
    },
  });
  registry.activate('tab-a');

  await runAssistantConversation(registry, '研发部', {
    history: [
      { role: 'user', text: '帮我新增一个部门' },
      { role: 'assistant', text: '部门名称是什么？' },
    ],
  });

  expect(requestTurn).toHaveBeenCalledWith(
    expect.objectContaining({
      message: '研发部',
      history: [
        { role: 'user', text: '帮我新增一个部门' },
        { role: 'assistant', text: '部门名称是什么？' },
      ],
    }),
    expect.any(AbortSignal),
    expect.objectContaining({ onRequestCompleted: expect.any(Function) }),
  );
});

it('returns an ordinary capability failure as a structured result', async () => {
  const failing: AssistantCapability = {
    effect: 'page',
    descriptor: { code: 'page.fail', description: 'Fail', inputSchema: {} },
    parseInput: (input) => input,
    async execute() {
      throw new Error('business input is incomplete');
    },
  };
  const registry = createAssistantSurfaceRegistry();
  registry.register({
    pageInstanceKey: 'tab-a',
    contextRevision: () => 'stable',
    surface: {
      describe: () => ({ surface: 'page', facts: {} }),
      capabilities: () => [failing],
      requestTurn: async () => ({
        toolCalls: [{ id: 'call-1', code: 'page.fail', input: {} }],
      }),
    },
  });
  registry.activate('tab-a');

  const result = await runAssistantStep(registry, 'try');

  expect(result.results).toEqual([
    {
      callId: 'call-1',
      capabilityCode: 'page.fail',
      input: {},
      execution: 'not-applied',
      error: { code: 'CAPABILITY_FAILED', message: 'Capability execution failed' },
    },
  ]);
  expect(result.contextChanged).toBe(false);
  expect(result.appliedEffectCount).toBe(0);
});

it('returns bounded capability usage feedback so the model can repair its next call', async () => {
  const failing: AssistantCapability = {
    effect: 'page',
    descriptor: { code: 'form.patch', description: 'Patch', inputSchema: {} },
    parseInput: (input) => input,
    async execute() {
      throw new AssistantCapabilityUsageError('Choose a writable field from the current form');
    },
  };
  const registry = createAssistantSurfaceRegistry();
  registry.register({
    pageInstanceKey: 'tab-a',
    contextRevision: () => 'stable',
    surface: {
      describe: () => ({ surface: 'page', facts: {} }),
      capabilities: () => [failing],
      requestTurn: async () => ({ toolCalls: [{ id: 'call-1', code: 'form.patch', input: {} }] }),
    },
  });
  registry.activate('tab-a');

  const result = await runAssistantStep(registry, 'try');

  expect(result.results[0]?.error).toEqual({
    code: 'CAPABILITY_USAGE_INVALID',
    message: 'Choose a writable field from the current form',
  });
});

it('continues from a fresh surface after an effect and stops on the final model answer', async () => {
  let revision = 'before';
  const requestTurn = vi
    .fn()
    .mockResolvedValueOnce({
      toolCalls: [{ id: 'call-1', code: 'page.change', input: {} }],
      finishReason: 'tool_calls',
    })
    .mockResolvedValueOnce({ text: 'Done', toolCalls: [], finishReason: 'stop' });
  const registry = createAssistantSurfaceRegistry();
  registry.register({
    pageInstanceKey: 'tab-a',
    contextRevision: () => revision,
    surface: {
      describe: () => ({ surface: 'page', facts: { revision } }),
      capabilities: () => [
        {
          effect: 'page',
          descriptor: { code: 'page.change', description: 'Change page', inputSchema: {} },
          parseInput: (input) => input,
          async execute(_input, context) {
            context.applyEffect(() => {
              revision = 'after';
            });
            return { changed: true };
          },
        },
      ],
      requestTurn,
    },
  });
  registry.activate('tab-a');

  const result = await runAssistantConversation(registry, 'change it');

  expect(result.termination).not.toBe('step-limit');
  expect(result.steps).toHaveLength(2);
  expect(requestTurn).toHaveBeenNthCalledWith(
    2,
    expect.objectContaining({
      message: 'change it',
      results: [
        {
          callId: 'call-1',
          capabilityCode: 'page.change',
          input: {},
          execution: 'effect-applied',
          output: { changed: true },
        },
      ],
      context: expect.objectContaining({ facts: expect.objectContaining({ revision: 'after' }) }),
    }),
    expect.any(AbortSignal),
    expect.objectContaining({ onRequestCompleted: expect.any(Function) }),
  );
});

it('keeps prior dialogue on every tool step while refreshing page facts', async () => {
  let revision = 'before';
  const requestTurn = vi
    .fn()
    .mockResolvedValueOnce({
      toolCalls: [{ id: 'call-1', code: 'page.change', input: {} }],
      finishReason: 'tool_calls',
    })
    .mockResolvedValueOnce({ text: 'continued', toolCalls: [], finishReason: 'stop' });
  const registry = createAssistantSurfaceRegistry();
  registry.register({
    pageInstanceKey: 'tab-a',
    contextRevision: () => revision,
    surface: {
      describe: () => ({ surface: 'page', facts: { revision } }),
      capabilities: () => [
        {
          effect: 'page',
          descriptor: { code: 'page.change', description: 'Change page', inputSchema: {} },
          parseInput: (input) => input,
          async execute(_input, context) {
            context.applyEffect(() => {
              revision = 'after';
            });
            return { changed: true };
          },
        },
      ],
      requestTurn,
    },
  });
  registry.activate('tab-a');
  const history = [
    { role: 'user' as const, text: '我要处理一项业务' },
    { role: 'assistant' as const, text: '请补充目标范围。' },
  ];

  await runAssistantConversation(registry, '处理当前记录', { history });

  expect(requestTurn).toHaveBeenNthCalledWith(
    1,
    expect.objectContaining({
      history,
      context: expect.objectContaining({ facts: expect.objectContaining({ revision: 'before' }) }),
    }),
    expect.any(AbortSignal),
    expect.objectContaining({ onRequestCompleted: expect.any(Function) }),
  );
  expect(requestTurn).toHaveBeenNthCalledWith(
    2,
    expect.objectContaining({
      history,
      context: expect.objectContaining({ facts: expect.objectContaining({ revision: 'after' }) }),
    }),
    expect.any(AbortSignal),
    expect.objectContaining({ onRequestCompleted: expect.any(Function) }),
  );
});

it('preserves successful steps when a later model follow-up fails', async () => {
  const requestTurn = vi
    .fn()
    .mockResolvedValueOnce({
      toolCalls: [{ id: 'call-1', code: 'form.patch-draft', input: {} }],
    })
    .mockRejectedValueOnce(new Error('model returned no executable content'));
  const registry = createAssistantSurfaceRegistry();
  registry.register({
    pageInstanceKey: 'tab-a',
    contextRevision: () => 'stable',
    surface: {
      describe: () => ({ surface: 'page', facts: {} }),
      capabilities: () => [
        {
          effect: 'page',
          descriptor: { code: 'form.patch-draft', description: 'Patch draft', inputSchema: {} },
          parseInput: (input) => input,
          async execute(_input, context) {
            context.applyEffect(() => undefined);
            return { changed: true };
          },
        },
      ],
      requestTurn,
    },
  });
  registry.activate('tab-a');

  const conversation = runAssistantConversation(registry, 'change it');

  await expect(conversation).rejects.toMatchObject({
    name: 'AssistantConversationInterruptedError',
    steps: [
      expect.objectContaining({
        results: [
          {
            callId: 'call-1',
            capabilityCode: 'form.patch-draft',
            input: {},
            execution: 'effect-applied',
            output: { changed: true },
          },
        ],
      }),
    ],
  });
  await expect(conversation).rejects.toBeInstanceOf(AssistantConversationInterruptedError);
});

it('keeps a failed follow-up after a read-only result as the original error', async () => {
  const followUpError = new Error('model unavailable');
  const requestTurn = vi
    .fn()
    .mockResolvedValueOnce({ toolCalls: [{ id: 'call-1', code: 'page.describe', input: {} }] })
    .mockRejectedValueOnce(followUpError);
  const registry = createAssistantSurfaceRegistry();
  registry.register({
    pageInstanceKey: 'tab-a',
    contextRevision: () => 'stable',
    surface: {
      describe: () => ({ surface: 'page', facts: {} }),
      capabilities: () => [
        {
          effect: 'page',
          descriptor: { code: 'page.describe', description: 'Describe', inputSchema: {} },
          parseInput: (input) => input,
          execute: async () => ({ title: 'Page' }),
        },
      ],
      requestTurn,
    },
  });
  registry.activate('tab-a');

  await expect(runAssistantConversation(registry, 'describe')).rejects.toBe(followUpError);
});

it('keeps a stale invoke after a successful effect as a stale invocation error', async () => {
  const requestTurn = vi
    .fn()
    .mockResolvedValueOnce({ toolCalls: [{ id: 'call-1', code: 'page.change', input: {} }] })
    .mockResolvedValueOnce({ toolCalls: [{ id: 'call-2', code: 'page.stale', input: {} }] });
  const registry = createAssistantSurfaceRegistry();
  registry.register({
    pageInstanceKey: 'tab-a',
    contextRevision: () => 'stable',
    surface: {
      describe: () => ({ surface: 'page', facts: {} }),
      capabilities: () => [
        {
          effect: 'page',
          descriptor: { code: 'page.change', description: 'Change', inputSchema: {} },
          parseInput: (input) => input,
          async execute(_input, context) {
            context.applyEffect(() => undefined);
            return { changed: true };
          },
        },
        {
          effect: 'page',
          descriptor: { code: 'page.stale', description: 'Stale', inputSchema: {} },
          parseInput: (input) => input,
          async execute() {
            throw new StaleAssistantInvocationError();
          },
        },
      ],
      requestTurn,
    },
  });
  registry.activate('tab-a');

  await expect(runAssistantConversation(registry, 'change')).rejects.toMatchObject({
    name: 'AssistantConversationInterruptedError',
    termination: 'context-changed',
    steps: [expect.objectContaining({ appliedEffectCount: 1 })],
  });
});

it('counts an applied effect once when its result is replayed before a failed follow-up', async () => {
  const requestTurn = vi
    .fn()
    .mockResolvedValueOnce({ toolCalls: [{ id: 'call-1', code: 'page.change', input: {} }] })
    .mockResolvedValueOnce({
      toolCalls: [
        { id: 'call-2', code: 'page.change', input: {} },
        { id: 'call-3', code: 'page.describe', input: {} },
      ],
    })
    .mockRejectedValueOnce(new Error('model unavailable'));
  const registry = createAssistantSurfaceRegistry();
  registry.register({
    pageInstanceKey: 'tab-a',
    contextRevision: () => 'stable',
    surface: {
      describe: () => ({ surface: 'page', facts: {} }),
      capabilities: () => [
        {
          effect: 'page',
          descriptor: { code: 'page.change', description: 'Change', inputSchema: {} },
          parseInput: (input) => input,
          async execute(_input, context) {
            context.applyEffect(() => undefined);
            return { changed: true };
          },
        },
        {
          effect: 'page',
          descriptor: { code: 'page.describe', description: 'Describe', inputSchema: {} },
          parseInput: (input) => input,
          execute: async () => ({ title: 'Page' }),
        },
      ],
      requestTurn,
    },
  });
  registry.activate('tab-a');

  const conversation = runAssistantConversation(registry, 'change');

  await expect(conversation).rejects.toMatchObject({
    name: 'AssistantConversationInterruptedError',
    steps: [
      expect.objectContaining({ appliedEffectCount: 1 }),
      expect.objectContaining({ appliedEffectCount: 0 }),
    ],
  });
});

it('stops a conversation at the configured bounded step limit', async () => {
  let sequence = 0;
  const registry = createAssistantSurfaceRegistry();
  registry.register({
    pageInstanceKey: 'tab-a',
    contextRevision: () => 'stable',
    surface: {
      describe: () => ({ surface: 'page', facts: {} }),
      capabilities: () => [
        {
          effect: 'page',
          descriptor: { code: 'page.read', description: 'Read', inputSchema: {} },
          parseInput: (input) => input,
          async execute() {
            return { ready: true };
          },
        },
      ],
      requestTurn: async () => ({
        toolCalls: [{ id: crypto.randomUUID(), code: 'page.read', input: { sequence: sequence++ } }],
      }),
    },
  });
  registry.activate('tab-a');

  const result = await runAssistantConversation(registry, 'keep reading', { maxSteps: 2 });

  expect(result.termination).toBe('step-limit');
  expect(result.steps).toHaveLength(2);
});

it('does not execute the same successful capability call twice in one conversation', async () => {
  const deliveredSteps: Array<{ text?: string; resultCount: number }> = [];
  const execute = vi.fn(async () => ({ opened: true }));
  const requestTurn = vi
    .fn()
    .mockResolvedValueOnce({
      toolCalls: [{ id: 'call-1', code: 'page.open', input: { menuId: 'apps' } }],
    })
    .mockResolvedValueOnce({
      text: 'already open',
      toolCalls: [{ id: 'call-2', code: 'page.open', input: { menuId: 'apps' } }],
    });
  const registry = createAssistantSurfaceRegistry();
  registry.register({
    pageInstanceKey: 'tab-a',
    contextRevision: () => 'stable',
    surface: {
      describe: () => ({ surface: 'page', facts: {} }),
      capabilities: () => [
        {
          effect: 'page',
          descriptor: { code: 'page.open', description: 'Open', inputSchema: {} },
          parseInput: (input) => input,
          execute,
        },
      ],
      requestTurn,
    },
  });
  registry.activate('tab-a');

  const result = await runAssistantConversation(registry, 'open apps', {
    onStep(step) {
      deliveredSteps.push({ text: step.output.text, resultCount: step.results.length });
    },
  });

  expect(result.termination).not.toBe('step-limit');
  expect(result.steps).toHaveLength(2);
  expect(result.steps[1]?.results).toEqual([
    {
      callId: 'call-2',
      capabilityCode: 'page.open',
      input: { menuId: 'apps' },
      execution: 'read',
      output: { opened: true },
    },
  ]);
  expect(execute).toHaveBeenCalledOnce();
  expect(deliveredSteps).toEqual([
    { text: undefined, resultCount: 1 },
    { text: 'already open', resultCount: 0 },
  ]);
});

it('reuses nonadjacent calls while their context is unchanged', async () => {
  const execute = vi.fn(async (input) => input);
  const requestTurn = vi
    .fn()
    .mockResolvedValueOnce({ toolCalls: [{ id: 'call-1', code: 'page.read', input: { key: 'a' } }] })
    .mockResolvedValueOnce({ toolCalls: [{ id: 'call-2', code: 'page.read', input: { key: 'b' } }] })
    .mockResolvedValueOnce({ toolCalls: [{ id: 'call-3', code: 'page.read', input: { key: 'a' } }] })
    .mockResolvedValueOnce({ text: 'done', toolCalls: [] });
  const registry = createAssistantSurfaceRegistry();
  registry.register({
    pageInstanceKey: 'tab-a',
    contextRevision: () => 'stable',
    surface: {
      describe: () => ({ surface: 'page', facts: {} }),
      capabilities: () => [
        {
          effect: 'page',
          descriptor: { code: 'page.read', description: 'Read', inputSchema: {} },
          parseInput: (input) => input,
          execute,
        },
      ],
      requestTurn,
    },
  });
  registry.activate('tab-a');

  const result = await runAssistantConversation(registry, 'read values');

  expect(result.termination).not.toBe('step-limit');
  expect(execute).toHaveBeenCalledTimes(2);
  expect(execute).toHaveBeenNthCalledWith(1, { key: 'a' }, expect.anything());
  expect(execute).toHaveBeenNthCalledWith(2, { key: 'b' }, expect.anything());
  expect(result.termination).toBe('repeated-call');
  expect(result.steps.at(-1)?.output.text).toBe('done');
});

it('restarts a post-navigation decision only when the target page replaces its fallback surface', async () => {
  const registry = createAssistantSurfaceRegistry();
  const fallbackRequest = vi.fn(
    (_input, signal: AbortSignal) =>
      new Promise<{ toolCalls: never[] }>((_resolve, reject) => {
        signal.addEventListener('abort', () => reject(new DOMException('replaced', 'AbortError')), {
          once: true,
        });
      }),
  );
  registry.register({
    pageInstanceKey: 'tab-b',
    fallback: true,
    contextRevision: () => 'fallback',
    surface: {
      describe: () => ({ surface: 'workbench', facts: {} }),
      capabilities: () => [],
      requestTurn: fallbackRequest,
    },
  });
  registry.register({
    pageInstanceKey: 'tab-a',
    contextRevision: () => 'source',
    surface: {
      describe: () => ({ surface: 'source-page', facts: {} }),
      capabilities: () => [
        {
          effect: 'page',
          descriptor: { code: 'page.open', description: 'Open target', inputSchema: {} },
          parseInput: (input) => input,
          async execute(_input, context) {
            context.applyEffect(() => registry.activate('tab-b'));
            return { opened: true };
          },
        },
      ],
      requestTurn: async () => ({
        toolCalls: [{ id: 'call-1', code: 'page.open', input: {} }],
        finishReason: 'tool_calls',
      }),
    },
  });
  registry.activate('tab-a');
  const conversation = runAssistantConversation(registry, 'describe');
  await vi.waitFor(() => expect(fallbackRequest).toHaveBeenCalledOnce());
  registry.register({
    pageInstanceKey: 'tab-b',
    contextRevision: () => 'page',
    surface: {
      describe: () => ({ surface: 'module-page', facts: {} }),
      capabilities: () => [],
      requestTurn: async () => ({ text: 'page ready', toolCalls: [] }),
    },
  });

  const result = await conversation;

  expect(result.termination).not.toBe('step-limit');
  expect(result.steps).toHaveLength(2);
  expect(result.steps[1]?.output.text).toBe('page ready');
});

it('does not replay a model decision after the user switches pages', async () => {
  const registry = createAssistantSurfaceRegistry();
  const requestTurn = vi.fn(
    (_input, signal: AbortSignal) =>
      new Promise<{ toolCalls: never[] }>((_resolve, reject) => {
        signal.addEventListener('abort', () => reject(new DOMException('switched', 'AbortError')), {
          once: true,
        });
      }),
  );
  for (const pageInstanceKey of ['tab-a', 'tab-b']) {
    registry.register({
      pageInstanceKey,
      contextRevision: () => pageInstanceKey,
      surface: {
        describe: () => ({ surface: 'page', facts: {} }),
        capabilities: () => [],
        requestTurn,
      },
    });
  }
  registry.activate('tab-a');
  const conversation = runAssistantConversation(registry, 'describe');
  await vi.waitFor(() => expect(requestTurn).toHaveBeenCalledOnce());

  registry.activate('tab-b');

  await expect(conversation).rejects.toBeInstanceOf(StaleAssistantInvocationError);
  expect(requestTurn).toHaveBeenCalledOnce();
});

it('restarts an initial model decision from a fresh snapshot when the same surface refreshes', async () => {
  let revision = 'before';
  const requestTurn = vi
    .fn()
    .mockImplementationOnce(async () => {
      revision = 'after';
      return { text: 'stale answer', toolCalls: [] };
    })
    .mockResolvedValueOnce({ text: 'fresh answer', toolCalls: [] });
  const registry = createAssistantSurfaceRegistry();
  registry.register({
    pageInstanceKey: 'tab-a',
    contextRevision: () => revision,
    interactionRevision: () => 'stable-page-state',
    surface: {
      describe: () => ({ surface: 'page', facts: { revision } }),
      capabilities: () => [],
      requestTurn,
    },
  });
  registry.activate('tab-a');

  const result = await runAssistantConversation(registry, 'describe');

  expect(result.termination).not.toBe('step-limit');
  expect(result.steps).toHaveLength(1);
  expect(result.steps[0]?.output.text).toBe('fresh answer');
  expect(requestTurn).toHaveBeenCalledTimes(2);
  expect(requestTurn.mock.calls[0]?.[0].context.facts).toEqual({ revision: 'before' });
  expect(requestTurn.mock.calls[1]?.[0].context.facts).toEqual({ revision: 'after' });
});

it('restarts before invoking the first capability when its decision snapshot just refreshed', async () => {
  let revision = 'before';
  const create = vi.fn(async () => ({ opened: true }));
  const staleOutput = {
    get toolCalls() {
      revision = 'after';
      return [{ id: 'stale-call', code: 'page.create', input: {} }];
    },
  };
  const requestTurn = vi
    .fn()
    .mockResolvedValueOnce(staleOutput)
    .mockResolvedValueOnce({
      toolCalls: [{ id: 'fresh-call', code: 'page.create', input: {} }],
    })
    .mockResolvedValueOnce({ text: 'draft opened', toolCalls: [] });
  const registry = createAssistantSurfaceRegistry();
  registry.register({
    pageInstanceKey: 'tab-a',
    contextRevision: () => revision,
    interactionRevision: () => 'stable-page-state',
    surface: {
      describe: () => ({ surface: 'page', facts: { revision } }),
      capabilities: () => [
        {
          effect: 'page',
          descriptor: { code: 'page.create', description: 'Create', inputSchema: {} },
          parseInput: (input) => input,
          execute: create,
        },
      ],
      requestTurn,
    },
  });
  registry.activate('tab-a');

  const result = await runAssistantConversation(registry, 'create');

  expect(result.termination).not.toBe('step-limit');
  expect(create).toHaveBeenCalledOnce();
  expect(result.steps[0]?.results).toEqual([
    {
      callId: 'fresh-call',
      capabilityCode: 'page.create',
      input: {},
      execution: 'read',
      output: { opened: true },
    },
  ]);
});

it('bounds initial decision restarts when the same surface keeps refreshing', async () => {
  let revision = 0;
  const requestTurn = vi.fn(async () => {
    revision += 1;
    return { text: `stale-${revision}`, toolCalls: [] };
  });
  const registry = createAssistantSurfaceRegistry();
  registry.register({
    pageInstanceKey: 'tab-a',
    contextRevision: () => String(revision),
    interactionRevision: () => 'stable-page-state',
    surface: {
      describe: () => ({ surface: 'page', facts: { revision } }),
      capabilities: () => [],
      requestTurn,
    },
  });
  registry.activate('tab-a');

  await expect(runAssistantConversation(registry, 'describe')).rejects.toBeInstanceOf(
    StaleAssistantInvocationError,
  );
  expect(requestTurn).toHaveBeenCalledTimes(4);
});

it('does not replay an initial decision when user-controlled page state changes', async () => {
  let revision = 'record-a:list-1';
  let interactionRevision = 'record-a';
  const requestTurn = vi.fn(async () => {
    revision = 'record-b:list-1';
    interactionRevision = 'record-b';
    return { text: 'answer for record a', toolCalls: [] };
  });
  const registry = createAssistantSurfaceRegistry();
  registry.register({
    pageInstanceKey: 'tab-a',
    contextRevision: () => revision,
    interactionRevision: () => interactionRevision,
    surface: {
      describe: () => ({ surface: 'page', facts: { revision } }),
      capabilities: () => [],
      requestTurn,
    },
  });
  registry.activate('tab-a');

  await expect(runAssistantConversation(registry, 'update this record')).rejects.toBeInstanceOf(
    StaleAssistantInvocationError,
  );
  expect(requestTurn).toHaveBeenCalledOnce();
});

it('does not replay a post-effect decision when a formal surface is refreshed', async () => {
  let revision = 'before';
  const registry = createAssistantSurfaceRegistry();
  const fallbackRequest = vi.fn(async () => ({ text: 'fallback', toolCalls: [] }));
  registry.register({
    pageInstanceKey: 'tab-a',
    fallback: true,
    contextRevision: () => 'fallback',
    surface: {
      describe: () => ({ surface: 'workbench', facts: {} }),
      capabilities: () => [],
      requestTurn: fallbackRequest,
    },
  });
  const formalRequest = vi
    .fn()
    .mockResolvedValueOnce({ toolCalls: [{ id: 'call-1', code: 'page.change', input: {} }] })
    .mockImplementationOnce(
      (_input, signal: AbortSignal) =>
        new Promise<{ toolCalls: never[] }>((_resolve, reject) => {
          signal.addEventListener('abort', () => reject(new DOMException('refreshed', 'AbortError')), {
            once: true,
          });
        }),
    );
  const change: AssistantCapability = {
    effect: 'page',
    descriptor: { code: 'page.change', description: 'Change', inputSchema: {} },
    parseInput: (input) => input,
    async execute(_input, context) {
      context.applyEffect(() => {
        revision = 'after';
      });
      return { changed: true };
    },
  };
  const formalSurface = {
    describe: () => ({ surface: 'page', facts: {} }),
    capabilities: () => [change],
    requestTurn: formalRequest,
  };
  const unregisterFormal = registry.register({
    pageInstanceKey: 'tab-a',
    contextRevision: () => revision,
    surface: formalSurface,
  });
  registry.activate('tab-a');
  const conversation = runAssistantConversation(registry, 'change');
  await vi.waitFor(() => expect(formalRequest).toHaveBeenCalledTimes(2));

  unregisterFormal();
  registry.register({
    pageInstanceKey: 'tab-a',
    contextRevision: () => revision,
    surface: { ...formalSurface, requestTurn: async () => ({ text: 'new page', toolCalls: [] }) },
  });

  await expect(conversation).rejects.toMatchObject({
    name: 'AssistantConversationInterruptedError',
    termination: 'context-changed',
    steps: [expect.objectContaining({ appliedEffectCount: 1 })],
  });
  expect(fallbackRequest).not.toHaveBeenCalled();
});

it('does not replay a post-effect decision after the same surface context drifts', async () => {
  let revision = 'before';
  let resolveSecond!: (value: { toolCalls: never[] }) => void;
  const requestTurn = vi
    .fn()
    .mockResolvedValueOnce({
      toolCalls: [{ id: 'call-1', code: 'page.change', input: {} }],
      finishReason: 'tool_calls',
    })
    .mockImplementationOnce(
      () => new Promise<{ toolCalls: never[] }>((resolve) => (resolveSecond = resolve)),
    );
  const registry = createAssistantSurfaceRegistry();
  registry.register({
    pageInstanceKey: 'tab-a',
    contextRevision: () => revision,
    surface: {
      describe: () => ({ surface: 'page', facts: {} }),
      capabilities: () => [
        {
          effect: 'page',
          descriptor: { code: 'page.change', description: 'Change', inputSchema: {} },
          parseInput: (input) => input,
          async execute(_input, context) {
            context.applyEffect(() => {
              revision = 'assistant-effect';
            });
            return { changed: true };
          },
        },
      ],
      requestTurn,
    },
  });
  registry.activate('tab-a');
  const conversation = runAssistantConversation(registry, 'change');
  await vi.waitFor(() => expect(requestTurn).toHaveBeenCalledTimes(2));
  revision = 'user-change';
  resolveSecond({ toolCalls: [] });

  await expect(conversation).rejects.toMatchObject({
    name: 'AssistantConversationInterruptedError',
    termination: 'context-changed',
    steps: [expect.objectContaining({ appliedEffectCount: 1 })],
  });
  expect(requestTurn).toHaveBeenCalledTimes(2);
});

it('discards streamed text when its structured turn fails before completion', async () => {
  const registry = createAssistantSurfaceRegistry();
  registry.register({
    pageInstanceKey: 'tab-a',
    contextRevision: () => 'stable',
    surface: {
      describe: () => ({ surface: 'page', facts: {} }),
      capabilities: () => [],
      requestTurn: async (_input, _signal, progress) => {
        progress?.onTextDelta?.('partial');
        throw new Error('stream failed');
      },
    },
  });
  registry.activate('tab-a');
  const onTextDelta = vi.fn();
  const onTextDiscard = vi.fn();

  await expect(
    runAssistantConversation(registry, 'describe', { onTextDelta, onTextDiscard }),
  ).rejects.toThrow('stream failed');
  expect(onTextDelta).toHaveBeenCalledWith('partial', 0);
  expect(onTextDiscard).toHaveBeenCalledWith(0);
});

it('waits for a pending fallback to resolve before sending history to its transport', async () => {
  const registry = createAssistantSurfaceRegistry(() => 'user');
  const fallback = vi.fn();
  const formal = vi.fn(async () => ({ text: 'ok', toolCalls: [] }));
  registry.register({
    pageInstanceKey: 'a',
    fallback: true,
    executionScopePending: true,
    contextRevision: () => '',
    surface: {
      describe: () => ({ surface: 'workbench', facts: {} }),
      capabilities: () => [],
      requestTurn: fallback,
    },
  });
  registry.activate('a');
  const onExecutionScopeChange = vi.fn();
  const pending = runAssistantConversation(registry, 'hello', {
    onExecutionScopeChange,
    history: [{ role: 'assistant', text: '来自尚未确定范围的旧事实' }],
  });
  registry.register({
    pageInstanceKey: 'a',
    executionScopeKey: () => 'tenant-a',
    contextRevision: () => '',
    surface: {
      describe: () => ({ surface: 'test', facts: {} }),
      capabilities: () => [],
      requestTurn: formal,
    },
  });
  await expect(pending).resolves.toMatchObject({ termination: 'stopped' });
  expect(fallback).not.toHaveBeenCalled();
  expect(formal).toHaveBeenCalledOnce();
  expect(onExecutionScopeChange).toHaveBeenCalledOnce();
  expect(formal).toHaveBeenCalledWith(
    expect.objectContaining({ message: 'hello', history: [] }),
    expect.any(AbortSignal),
    expect.objectContaining({ onRequestCompleted: expect.any(Function) }),
  );
});

it('does not send the previous goal or results after a capability changes tenant scope', async () => {
  let scope = 'tenant-a';
  const registry = createAssistantSurfaceRegistry(() => 'user');
  const requestTurn = vi.fn(async () => ({ toolCalls: [{ id: 'call', code: 'scope.change', input: {} }] }));
  registry.register({
    pageInstanceKey: 'a',
    executionScopeKey: () => scope,
    contextRevision: () => '',
    surface: {
      describe: () => ({ surface: 'test', facts: {} }),
      requestTurn,
      capabilities: () => [
        {
          effect: 'page',
          descriptor: { code: 'scope.change', description: 'change', inputSchema: {} },
          parseInput: (value) => value,
          execute: async (_input, context) => {
            context.applyEffect(() => {
              scope = 'tenant-b';
            });
            return { changed: true };
          },
        },
      ],
    },
  });
  registry.activate('a');
  await expect(runAssistantConversation(registry, 'old goal')).rejects.toThrow(StaleAssistantInvocationError);
  expect(requestTurn).toHaveBeenCalledOnce();
});

it.each(['once', 'repeat', 'refresh'])('retains compact effect receipts across reads (%s)', async (mode) => {
  let revision = 'before';
  const requestTurn = vi
    .fn()
    .mockResolvedValueOnce({ toolCalls: [{ id: 'effect', code: 'page.change', input: { quantity: 5 } }] })
    .mockResolvedValueOnce({ toolCalls: [{ id: 'read', code: 'page.inspect', input: {} }] });
  if (mode === 'repeat') {
    requestTurn.mockResolvedValueOnce({ toolCalls: [{ id: 'read-again', code: 'page.inspect', input: {} }] });
  }
  requestTurn.mockResolvedValueOnce({ text: 'Done', toolCalls: [] });
  const registry = createAssistantSurfaceRegistry();
  registry.register({
    pageInstanceKey: 'page',
    contextRevision: () => revision,
    surface: {
      describe: () => ({ surface: 'module-page', facts: {} }),
      requestTurn,
      capabilities: () => [
        {
          effect: 'page',
          descriptor: { code: 'page.change', description: 'Change', inputSchema: {} },
          parseInput: (input) => input,
          async execute(_input, context) {
            context.applyEffect(() => {
              revision = 'after';
            });
            return { largeValue: 'x'.repeat(2000) };
          },
        },
        {
          effect: 'page',
          descriptor: { code: 'page.inspect', description: 'Inspect', inputSchema: {} },
          parseInput: (input) => input,
          async execute() {
            return { current: true };
          },
        },
      ],
    },
  });
  registry.activate('page');
  await runAssistantConversation(registry, 'change and inspect', {
    onStep(step) {
      if (mode === 'refresh' && step.results[0]?.callId === 'read') revision = 'refreshed';
    },
  });
  const receipt = {
    callId: 'receipt-0-effect',
    capabilityCode: 'page.change',
    input: { quantity: 5 },
    execution: 'effect-applied',
    output: { completed: true },
  };
  const read = {
    callId: mode === 'repeat' ? 'read-again' : 'read',
    capabilityCode: 'page.inspect',
    input: {},
    execution: 'read',
    output: { current: true },
  };
  expect(requestTurn.mock.calls.at(-1)?.[0].results).toEqual(
    mode === 'refresh' ? [receipt] : [receipt, read],
  );
});

it.each(['cancelled', 'failed', 'unknown'] as const)(
  'preserves bounded execution facts after an effect is %s',
  async (mode) => {
    const registry = createAssistantSurfaceRegistry();
    const cancellation = new AbortController();
    let mutations = 0;
    const requestTurn = vi.fn(async () => ({
      toolCalls: [{ id: 'effect', code: 'draft.change', input: {} }],
    }));
    registry.register({
      pageInstanceKey: 'page',
      contextRevision: () => String(mutations),
      surface: {
        describe: () => ({ surface: 'module-page', facts: {} }),
        requestTurn,
        capabilities: () => [
          {
            effect: 'draft',
            descriptor: { code: 'draft.change', description: 'change', inputSchema: {} },
            parseInput: (input) => input,
            async execute(_input, context) {
              context.applyEffect(() => {
                mutations += 1;
                if (mode === 'unknown') throw new Error('private failure');
              });
              if (mode === 'cancelled') cancellation.abort();
              if (mode === 'failed') throw new Error('private failure');
              return { secret: 'must not escape interrupted output' };
            },
          },
        ],
      },
    });
    registry.activate('page');
    const result = runAssistantConversation(registry, 'change draft', { signal: cancellation.signal });
    await expect(result).rejects.toMatchObject({
      name: 'AssistantConversationInterruptedError',
      termination: mode === 'cancelled' ? 'cancelled' : 'execution-interrupted',
      steps: [
        expect.objectContaining({
          results: [
            {
              callId: 'effect',
              capabilityCode: 'draft.change',
              input: {},
              execution: mode === 'unknown' ? 'unknown' : 'effect-applied',
            },
          ],
        }),
      ],
    });
    expect(mutations).toBe(1);
    expect(requestTurn).toHaveBeenCalledOnce();
  },
);

it('rejects page mutations from a declared read capability before any effect', async () => {
  const mutation = vi.fn();
  const registry = createAssistantSurfaceRegistry();
  registry.register({
    pageInstanceKey: 'page',
    contextRevision: () => 'stable',
    surface: {
      describe: () => ({ surface: 'test', facts: {} }),
      requestTurn: async () => ({ toolCalls: [{ id: 'read', code: 'page.read', input: {} }] }),
      capabilities: () => [
        {
          effect: 'read',
          descriptor: { code: 'page.read', description: 'read', inputSchema: {} },
          parseInput: (input) => input,
          async execute(_input, context) {
            context.applyEffect(mutation);
          },
        },
      ],
    },
  });
  registry.activate('page');
  const step = await runAssistantStep(registry, 'read');
  expect(mutation).not.toHaveBeenCalled();
  expect(step.results[0]).toMatchObject({ execution: 'not-applied', error: { code: 'CAPABILITY_FAILED' } });
});

it('does not retry an unchanged rejected call in the same snapshot', async () => {
  const execute = vi.fn(async () => {
    throw new AssistantCapabilityUsageError('Choose an available candidate', 'CANDIDATE_EXPIRED');
  });
  const registry = createAssistantSurfaceRegistry();
  registry.register({
    pageInstanceKey: 'page',
    contextRevision: () => 'stable',
    surface: {
      describe: () => ({ surface: 'test', facts: {} }),
      requestTurn: async () => ({ toolCalls: [{ id: 'retry', code: 'draft.change', input: {} }] }),
      capabilities: () => [
        {
          effect: 'draft',
          descriptor: { code: 'draft.change', description: 'change', inputSchema: {} },
          parseInput: (input) => input,
          execute,
        },
      ],
    },
  });
  registry.activate('page');
  const result = await runAssistantConversation(registry, 'change');
  expect(result.termination).toBe('repeated-call');
  expect(result.steps[1]?.results[0]?.error?.code).toBe('CANDIDATE_EXPIRED');
  expect(execute).toHaveBeenCalledOnce();
});

it.each([false, true])(
  'retains prerequisite reads only within the same baseline (changed=%s)',
  async (changed) => {
    let revision = '1';
    const requestTurn = vi
      .fn()
      .mockResolvedValueOnce({ toolCalls: [{ id: 'same-id', code: 'construction.plan', input: {} }] })
      .mockResolvedValueOnce({ toolCalls: [{ id: 'same-id', code: 'construction.fields', input: {} }] })
      .mockResolvedValueOnce({ text: 'Ready to prepare fields', toolCalls: [] });
    const registry = createAssistantSurfaceRegistry();
    registry.register({
      pageInstanceKey: 'construction',
      contextRevision: () => revision,
      surface: {
        describe: () => ({ surface: 'workbench', facts: {} }),
        requestTurn,
        capabilities: () =>
          ['plan', 'fields'].map((name) => ({
            effect: 'read' as const,
            descriptor: { code: `construction.${name}`, description: name, inputSchema: {} },
            parseInput: (input: unknown) => input,
            execute: async () => ({ value: name }),
          })),
      },
    });
    registry.activate('construction');
    await runAssistantConversation(registry, 'Prepare fields from requirements', {
      onStep: (step) => {
        if (changed && step.results[0]?.capabilityCode === 'construction.fields') revision = '2';
      },
    });
    const results = requestTurn.mock.calls[2]![0].results;
    expect(results.map((result: { capabilityCode: string }) => result.capabilityCode)).toEqual(
      changed ? [] : ['construction.plan', 'construction.fields'],
    );
    expect(new Set(results.map((result: { callId: string }) => result.callId)).size).toBe(results.length);
  },
);

it('evicts oversized historical observations without truncating the latest tool result', async () => {
  const requestTurn = vi
    .fn()
    .mockResolvedValueOnce({ toolCalls: [{ id: 'large', code: 'page.read', input: { large: true } }] })
    .mockResolvedValueOnce({ toolCalls: [{ id: 'small', code: 'page.read', input: { large: false } }] })
    .mockResolvedValueOnce({ text: 'done', toolCalls: [] });
  const registry = createAssistantSurfaceRegistry();
  registry.register({
    pageInstanceKey: 'page',
    contextRevision: () => '1',
    surface: {
      describe: () => ({ surface: 'page', facts: {} }),
      requestTurn,
      capabilities: () => [
        {
          effect: 'read',
          descriptor: { code: 'page.read', description: 'Read', inputSchema: {} },
          parseInput: (input) => input,
          execute: async (input) => ({
            value: (input as { large: boolean }).large ? 'x'.repeat(13_000) : 'small',
          }),
        },
      ],
    },
  });
  registry.activate('page');
  await runAssistantConversation(registry, 'Read both');
  expect(requestTurn.mock.calls[1]![0].results[0].output.value).toHaveLength(13_000);
  expect(requestTurn.mock.calls[2]![0].results).toHaveLength(1);
  expect(requestTurn.mock.calls[2]![0].results[0].output.value).toBe('small');
});

it.each([false, true])(
  'restores evicted evidence once without repeating execution (repeat=%s)',
  async (repeat) => {
    const large = { id: 'large', code: 'page.read', input: { large: true } };
    const requestTurn = vi
      .fn()
      .mockResolvedValueOnce({ toolCalls: [large] })
      .mockResolvedValueOnce({ toolCalls: [{ id: 'small', code: 'page.read', input: { large: false } }] })
      .mockResolvedValueOnce({ toolCalls: [{ ...large, id: 'restore' }] })
      .mockResolvedValueOnce(
        repeat ? { toolCalls: [{ ...large, id: 'repeat' }] } : { text: 'Evidence reconciled', toolCalls: [] },
      )
      .mockResolvedValueOnce({ text: 'Stopped repeating the same evidence', toolCalls: [] });
    const execute = vi.fn(async (input: unknown) => ({
      value: (input as { large: boolean }).large ? 'x'.repeat(13_000) : 'small',
    }));
    const registry = createAssistantSurfaceRegistry();
    registry.register({
      pageInstanceKey: 'page',
      contextRevision: () => 'stable',
      surface: {
        describe: () => ({ surface: 'page', facts: {} }),
        requestTurn,
        capabilities: () => [
          {
            effect: 'read',
            descriptor: { code: 'page.read', description: 'Read', inputSchema: {} },
            parseInput: (input) => input,
            execute,
          },
        ],
      },
    });
    registry.activate('page');
    const result = await runAssistantConversation(registry, 'Reconcile the evidence');
    expect(execute).toHaveBeenCalledTimes(2);
    expect(requestTurn.mock.calls[2]![0].results.map((entry: { output: unknown }) => entry.output)).toEqual([
      { value: 'small' },
    ]);
    expect(requestTurn.mock.calls[3]![0].results).toEqual(
      expect.arrayContaining([
        expect.objectContaining({ callId: 'restore', output: { value: 'x'.repeat(13_000) } }),
      ]),
    );
    expect(result.termination).toBe(repeat ? 'repeated-call' : 'stopped');
    if (repeat)
      expect(requestTurn.mock.calls[4]![0].results).toEqual(
        expect.arrayContaining([
          expect.objectContaining({ callId: 'repeat', output: { value: 'x'.repeat(13_000) } }),
        ]),
      );
  },
);

it.each([
  ['VALIDATION_FAILED', 400, true],
  ['CONFLICT_VERSION', 409, true],
  ['INTERNAL_ERROR', 500, false],
  ['VALIDATION_FAILED', 500, false],
  ['HTTP_ERROR', 400, false],
  ['NETWORK_ERROR', undefined, false],
])('only forwards public validation feedback: %s / %s', async (code, status, exposed) => {
  const registry = createAssistantSurfaceRegistry();
  registry.register({
    pageInstanceKey: 'test',
    contextRevision: () => 'stable',
    surface: {
      describe: () => ({ surface: 'page', facts: {} }),
      capabilities: () => [
        {
          effect: 'read',
          descriptor: { code: 'construction.preview', description: 'Preview', inputSchema: {} },
          parseInput: (input) => input,
          async execute() {
            throw new AppError('检查输入'.repeat(200), { code, status, details: { secret: 'private' } });
          },
        },
      ],
      requestTurn: async () => ({ toolCalls: [{ id: 'call', code: 'construction.preview', input: {} }] }),
    },
  });
  registry.activate('test');
  const result = await runAssistantStep(registry, '继续');
  expect(result.results[0]?.error).toEqual(
    exposed
      ? { code, message: '检查输入'.repeat(200).slice(0, 500) }
      : { code: 'CAPABILITY_FAILED', message: 'Capability execution failed' },
  );
  expect(JSON.stringify(result.results)).not.toContain('private');
});

it.each([false, true])(
  'enforces read-only policy in discovery and dispatch (stream=%s)',
  async (streaming) => {
    const mutate = vi.fn(async () => ({}));
    const prepare = vi.fn(async () => ({}));
    const inspect = vi.fn(async () => ({ count: 1 }));
    const requestTurn = vi
      .fn()
      .mockResolvedValueOnce({
        toolCalls: [
          { id: 'read', code: 'inspect', input: {} },
          { id: 'write', code: 'patch', input: {} },
          { id: 'confirm', code: 'prepare', input: {} },
        ],
      })
      .mockResolvedValue({ text: '只读取了当前进度', toolCalls: [] });
    const registry = createAssistantSurfaceRegistry();
    registry.register({
      pageInstanceKey: 'policy-test',
      contextRevision: () => '1',
      surface: {
        describe: () => ({ surface: 'workbench', facts: {} }),
        capabilities: () => [
          {
            effect: 'read',
            descriptor: { code: 'inspect', description: '', inputSchema: {} },
            parseInput: (input) => input,
            execute: inspect,
          },
          {
            effect: 'draft',
            descriptor: { code: 'patch', description: '', inputSchema: {} },
            parseInput: (input) => input,
            execute: mutate,
          },
          {
            effect: 'read',
            descriptor: { code: 'prepare', description: '', inputSchema: {} },
            parseInput: (input) => input,
            execute: prepare,
            propose: () => {
              throw new Error('must not propose');
            },
          },
        ],
        requestTurn,
      },
    });
    registry.activate('policy-test');
    const result = await runAssistantConversation(registry, '核实进度', {
      executionPolicy: { readOnly: true },
      ...(streaming ? { onTextDelta: vi.fn() } : {}),
    });
    expect(requestTurn.mock.calls[0]![0].capabilities.map((entry: { code: string }) => entry.code)).toEqual([
      'inspect',
    ]);
    expect(inspect).toHaveBeenCalledOnce();
    expect(mutate).not.toHaveBeenCalled();
    expect(prepare).not.toHaveBeenCalled();
    expect(
      result.steps[0]!.results.filter((entry) => entry.error?.code === 'PRECONDITION_FAILED'),
    ).toHaveLength(2);
    await runAssistantConversation(registry, '正常讨论');
    expect(requestTurn.mock.calls.at(-1)![0].capabilities).toHaveLength(3);
  },
);

function budgetTrial(
  options: { sameResult?: boolean; summaryCallsTool?: boolean; summaryFails?: boolean } = {},
) {
  const registry = createAssistantSurfaceRegistry();
  let sequence = 0;
  const execute = vi.fn(async (input) => (options.sameResult ? { ready: true } : input));
  const request = vi.fn(async (input) => {
    if (input.executionBudget?.phase === 'summary') {
      expect(input.capabilities).toEqual([]);
      if (options.summaryFails) throw new Error('provider failed');
      return options.summaryCallsTool
        ? { toolCalls: [{ id: 'forbidden', code: 'page.read', input: {} }] }
        : { text: '已核实部分内容，仍有待查事项。', toolCalls: [] };
    }
    return { toolCalls: [{ id: `read-${sequence}`, code: 'page.read', input: { offset: sequence++ } }] };
  });
  registry.register({
    pageInstanceKey: 'budget',
    contextRevision: () => 'stable',
    surface: {
      describe: () => ({ surface: 'page', facts: {} }),
      capabilities: () => [
        {
          effect: 'read',
          descriptor: { code: 'page.read', description: 'Read', inputSchema: {} },
          parseInput: (input) => input,
          execute,
        },
      ],
      requestTurn: request,
    },
  });
  registry.activate('budget');
  return { registry, execute, request };
}

it('extends only progressing work to twelve decisions then requests a tool-free summary', async () => {
  const { registry, execute, request } = budgetTrial();
  const result = await runAssistantConversation(registry, '检查当前业务');
  expect(execute).toHaveBeenCalledTimes(12);
  expect(request).toHaveBeenCalledTimes(13);
  expect(request.mock.calls[8]?.[0].executionBudget).toEqual({
    phase: 'work',
    step: 9,
    normalLimit: 8,
    hardLimit: 12,
  });
  expect(result.termination).toBe('step-limit');
  expect(result.steps.at(-1)?.output.text).toContain('待查');
});

it('stops changing-argument reads that bring no new facts before spending the normal budget', async () => {
  const { registry, execute } = budgetTrial({ sameResult: true });
  await runAssistantConversation(registry, '检查');
  expect(execute).toHaveBeenCalledTimes(3);
});

it.each([{ summaryCallsTool: true }, { summaryFails: true }])(
  'preserves results without executing an invalid or failed summary: %j',
  async (options) => {
    const { registry, execute } = budgetTrial(options);
    const result = await runAssistantConversation(registry, '检查', { maxSteps: 2 });
    expect(execute).toHaveBeenCalledTimes(2);
    expect(result.steps).toHaveLength(2);
    expect(result.termination).toBe('step-limit');
  },
);

it('discards a summary when the user changes context while it is being generated', async () => {
  let resolveSummary!: (value: { text: string; toolCalls: never[] }) => void;
  const pending = new Promise<{ text: string; toolCalls: never[] }>((resolve) => {
    resolveSummary = resolve;
  });
  let markStarted!: () => void;
  const started = new Promise<void>((resolve) => {
    markStarted = resolve;
  });
  let revision = 'before';
  const registry = createAssistantSurfaceRegistry();
  registry.register({
    pageInstanceKey: 'summary',
    contextRevision: () => revision,
    surface: {
      describe: () => ({ surface: 'page', facts: {} }),
      capabilities: () => [
        {
          effect: 'read',
          descriptor: { code: 'page.read', description: 'Read', inputSchema: {} },
          parseInput: (input) => input,
          execute: async () => ({ known: true }),
        },
      ],
      requestTurn: async (input) => {
        if (input.executionBudget?.phase === 'summary') {
          markStarted();
          return pending;
        }
        return { toolCalls: [{ id: 'read', code: 'page.read', input: {} }] };
      },
    },
  });
  registry.activate('summary');
  const onStep = vi.fn();
  const running = runAssistantConversation(registry, '检查', { maxSteps: 1, onStep });
  const rejected = expect(running).rejects.toBeInstanceOf(StaleAssistantInvocationError);
  await started;
  revision = 'after';
  resolveSummary({ text: '过期总结', toolCalls: [] });
  await rejected;
  expect(onStep).toHaveBeenCalledTimes(1);
});

it.each([403, 404])('reports inaccessible resources without leaking server details: %s', async (status) => {
  const registry = createAssistantSurfaceRegistry();
  registry.register({
    pageInstanceKey: 'test',
    contextRevision: () => 'stable',
    surface: {
      describe: () => ({ surface: 'page', facts: {} }),
      capabilities: () => [
        {
          effect: 'read',
          descriptor: { code: 'resource.read', description: 'Read', inputSchema: {} },
          parseInput: (input) => input,
          execute: async () => {
            throw new AppError('secret-resource-detail', { status });
          },
        },
      ],
      requestTurn: async () => ({ toolCalls: [{ id: 'read', code: 'resource.read', input: {} }] }),
    },
  });
  registry.activate('test');
  const result = await runAssistantStep(registry, '继续');
  expect(result.results[0]?.error?.code).toBe('RESOURCE_UNAVAILABLE');
  expect(result.results[0]?.error?.message).toContain('不要重复相同请求');
  expect(JSON.stringify(result.results)).not.toContain('secret-resource-detail');
});

it.each([
  { history: [] },
  {
    history: Array.from(
      { length: 12 },
      (_, index): AssistantConversationMessage => ({
        role: index % 2 ? 'assistant' : 'user',
        text: 'h'.repeat(1_300),
      }),
    ),
  },
])(
  'retains bounded display evidence across same-scope navigation without restoring old execution context, history: %s',
  async ({ history: initialHistory }) => {
    const registry = createAssistantSurfaceRegistry(() => 'owner');
    const requests: AssistantTurnInput[] = [];
    for (let index = 0; index < 6; index += 1) {
      registry.register({
        pageInstanceKey: `page-${index}`,
        executionScopeKey: () => 'tenant-a',
        contextRevision: () => '',
        surface: {
          describe: () => ({ surface: 'test', facts: { recordId: `internal-${index}` } }),
          observationSummary: () => `页面 ${index}：目录价 ${17 + index} 元；${'x'.repeat(3_000)}`,
          capabilities: () =>
            index === 5
              ? []
              : [
                  {
                    effect: 'page',
                    descriptor: { code: `page.open-${index}`, description: 'Open', inputSchema: {} },
                    parseInput: (value) => value,
                    execute: async (_input, context) => {
                      context.applyEffect(
                        () => registry.activate(`page-${index + 1}`),
                        async () => registry.snapshot()?.token,
                      );
                      return { opened: true };
                    },
                  },
                ],
          requestTurn: async (input) => {
            requests.push(input);
            return index === 5
              ? { text: '已核对', toolCalls: [] }
              : { toolCalls: [{ id: 'open', code: `page.open-${index}`, input: {} }] };
          },
        },
      });
    }
    registry.activate('page-0');
    const oldToken = registry.snapshot()!.token;
    const displayObservations = createAssistantDisplayObservations();
    const result = await runAssistantConversation(registry, '核对多模块价格', {
      history: initialHistory,
      displayObservations,
    });
    expect(result.termination).toBe('stopped');
    expect(requests).toHaveLength(6);
    expect(requests[1]!.history!.slice(-1)).toEqual([
      { role: 'status', text: expect.stringContaining('目录价 17 元') },
    ]);
    for (const request of requests) {
      expect(request.history!.length).toBeLessThanOrEqual(12);
      expect(request.history!.reduce((total, item) => total + item.text.length, 0)).toBeLessThanOrEqual(
        16_000,
      );
      expect(request.history!.every(({ text }) => text.length <= 4_000)).toBe(true);
    }
    const history = requests.at(-1)!.history!.filter(({ text }) => text.startsWith('本次任务的此前页面观察'));
    expect(history).toHaveLength(4);
    expect(history.map(({ text }) => text).join('')).not.toContain('页面 0');
    expect(history.every(({ text }) => text.length < 2_100 && text.includes('观察已截断'))).toBe(true);
    expect(JSON.stringify(history)).not.toContain('internal-');
    expect(requests.at(-1)!.executionBudget?.hardLimit).toBe(requests[0]!.executionBudget?.hardLimit);
    await runAssistantConversation(registry, '继续核对刚才查过的价格', { displayObservations });
    expect(requests.at(-1)!.history!.filter(({ text }) => text.startsWith('本次任务的此前页面观察'))).toEqual(
      history,
    );
    displayObservations.clear();
    await runAssistantConversation(registry, '新会话查价格', { displayObservations });
    expect(requests.at(-1)!.history).toEqual([]);

    await expect(
      registry.invoke({ id: 'stale', code: 'page.open-0', input: {} }, oldToken),
    ).rejects.toBeInstanceOf(StaleAssistantInvocationError);
  },
);

it.each([false, true])(
  'continues validated cross-scope navigation without old observations, identity changed: %s',
  async (changeIdentity) => {
    let identity = 'owner';
    const registry = createAssistantSurfaceRegistry(() => identity);
    const targetRequest = vi.fn<(input: unknown) => Promise<{ text: string; toolCalls: never[] }>>(
      async () => ({ text: 'Target ready', toolCalls: [] }),
    );
    registry.register({
      pageInstanceKey: 'governance',
      executionScopeKey: () => '',
      contextRevision: () => '',
      surface: {
        describe: () => ({ surface: 'test', facts: {} }),
        capabilities: () => [],
        requestTurn: targetRequest,
      },
    });
    registry.register({
      pageInstanceKey: 'business',
      executionScopeKey: () => 'tenant-a',
      contextRevision: () => '',
      surface: {
        describe: () => ({ surface: 'test', facts: {} }),
        observationSummary: () => 'old tenant private observation',
        requestTurn: vi
          .fn()
          .mockResolvedValueOnce({ toolCalls: [{ id: 'read', code: 'page.read', input: {} }] })
          .mockResolvedValueOnce({ toolCalls: [{ id: 'open', code: 'page.open', input: {} }] }),
        capabilities: () => [
          {
            effect: 'read',
            descriptor: { code: 'page.read', description: 'Read', inputSchema: {} },
            parseInput: (value) => value,
            execute: async () => ({ privateData: 'old tenant observation' }),
          },
          {
            effect: 'page',
            descriptor: { code: 'page.open', description: 'Open', inputSchema: {} },
            parseInput: (value) => value,
            execute: async (_input, context) => {
              context.applyEffect(
                () => {
                  if (changeIdentity) identity = 'other';
                  registry.activate('governance');
                },
                async () => registry.snapshot()?.token,
              );
              return { opened: true };
            },
          },
        ],
      },
    });
    registry.activate('business');
    const scopeChanged = vi.fn();
    const run = runAssistantConversation(registry, 'Prepare the form', {
      history: [{ role: 'user', text: 'old scope history' }],
      onExecutionScopeChange: scopeChanged,
    });
    if (changeIdentity) {
      await expect(run).rejects.toThrow();
      expect(targetRequest).not.toHaveBeenCalled();
      expect(scopeChanged).not.toHaveBeenCalled();
    } else {
      expect((await run).termination).toBe('stopped');
      expect(scopeChanged).toHaveBeenCalledOnce();
      expect(targetRequest.mock.calls[0]?.[0]).toMatchObject({
        message: 'Prepare the form',
        history: [],
        results: [],
      });
    }
  },
);

it('reloads evicted definitions before executing a tool without replaying business effects', async () => {
  const execute = vi.fn(async () => ({ inspected: true }));
  const capabilities: AssistantCapability[] = Array.from({ length: 13 }, (_, index) => ({
    effect: 'read',
    descriptor: { code: `page.read-${index}`, description: 'Read', inputSchema: {} },
    parseInput: (input) => input,
    execute,
  }));
  const registry = createAssistantSurfaceRegistry();
  const requestTurn = vi.fn().mockImplementation(async (input) => {
    const turn = requestTurn.mock.calls.length;
    const codes = input.capabilities.map((item: { code: string }) => item.code);
    if (turn === 3) expect(codes).not.toContain('page.read-0');
    if (turn === 4) expect(codes).toContain('page.read-0');
    if (turn <= 3)
      return {
        toolCalls: [
          {
            id: `load-${turn}`,
            code: 'assistant.load-capabilities',
            input: {
              codes:
                turn === 2 ? capabilities.slice(1, 9).map((item) => item.descriptor.code) : ['page.read-0'],
            },
          },
        ],
      };
    if (turn === 4) return { toolCalls: [{ id: 'read', code: 'page.read-0', input: {} }] };
    return { text: 'done', toolCalls: [] };
  });
  registry.register({
    pageInstanceKey: 'tab-a',
    contextRevision: () => 'stable',
    surface: {
      describe: () => ({ surface: 'page', facts: {} }),
      capabilities: () => capabilities,
      requestTurn,
    },
  });
  registry.activate('tab-a');
  const result = await runAssistantConversation(registry, 'inspect');
  expect(result.termination).toBe('stopped');
  expect(execute).toHaveBeenCalledOnce();
  expect(requestTurn).toHaveBeenCalledTimes(5);
});

it('bounds repeated definition loading that makes no progress', async () => {
  const execute = vi.fn();
  const registry = createAssistantSurfaceRegistry();
  const requestTurn = vi.fn(async () => ({
    toolCalls: [{ id: 'load', code: 'assistant.load-capabilities', input: { codes: ['page.read-0'] } }],
  }));
  registry.register({
    pageInstanceKey: 'tab-a',
    contextRevision: () => 'stable',
    surface: {
      describe: () => ({ surface: 'page', facts: {} }),
      capabilities: () =>
        Array.from({ length: 13 }, (_, index) => ({
          effect: 'read',
          descriptor: { code: `page.read-${index}`, description: 'Read', inputSchema: {} },
          parseInput: (input) => input,
          execute,
        })),
      requestTurn,
    },
  });
  registry.activate('tab-a');
  const result = await runAssistantConversation(registry, 'inspect');
  expect(result.termination).toBe('step-limit');
  expect(requestTurn.mock.calls.length).toBeLessThanOrEqual(5);
  expect(execute).not.toHaveBeenCalled();
});

it.each(['between-steps', 'during-decision'])(
  'refreshes both catalog data and the latest model evidence after a background update (%s)',
  async (timing) => {
    const registry = createAssistantSurfaceRegistry();
    let version = 'old';
    const load = vi.fn(async () => ({ version }));
    const inputs: AssistantTurnInput[] = [];
    const read = { code: 'catalog.read', input: {} };
    registry.register({
      pageInstanceKey: 'catalog',
      contextRevision: () => version,
      interactionRevision: () => 'same-editor',
      surface: {
        describe: () => ({ surface: 'workbench', facts: { version } }),
        capabilities: () => [
          {
            effect: 'read',
            descriptor: { code: read.code, description: 'Read', inputSchema: {} },
            parseInput: (value) => value,
            execute: async (_, context) => context.readCatalog!(load),
          },
        ],
        requestTurn: async (input) => {
          inputs.push(input);
          if (timing === 'during-decision' && inputs.length === 2) version = 'new';
          return input.results?.some((item) => (item.output as { version: string }).version === 'new')
            ? { text: 'done', toolCalls: [] }
            : { toolCalls: [{ ...read, id: 'read-' + inputs.length }] };
        },
      },
    });
    registry.activate('catalog');
    const result = await runAssistantConversation(registry, 'read', {
      onStep() {
        if (timing === 'between-steps') version = 'new';
      },
    });
    expect(result.termination).toBe('stopped');
    expect(load).toHaveBeenCalledTimes(2);
    const refreshed = inputs.filter((input) => input.context.facts.version === 'new');
    expect(refreshed[0]!.results).toEqual([]);
    expect(refreshed.at(-1)!.results).toMatchObject([{ output: { version: 'new' } }]);
  },
);

it.each([false, true])(
  'reads the newly selected row without stale observations (batched: %s)',
  async (batched) => {
    let row = 'first-row';
    const read = vi.fn(async () => ({ row }));
    const requestTurn = vi
      .fn()
      .mockResolvedValueOnce({ toolCalls: [{ id: 'read-1', code: 'row.read', input: {} }] })
      .mockResolvedValueOnce({
        toolCalls: [
          ...(batched ? [{ id: 'read-again', code: 'row.read', input: {} }] : []),
          { id: 'select', code: 'row.select', input: {} },
        ],
      })
      .mockResolvedValueOnce({ toolCalls: [{ id: 'read-2', code: 'row.read', input: {} }] })
      .mockResolvedValue({ text: 'done', toolCalls: [] });
    const registry = createAssistantSurfaceRegistry();
    registry.register({
      pageInstanceKey: 'page',
      contextRevision: () => 'stable',
      surface: {
        describe: () => ({ surface: 'module-page', facts: {} }),
        requestTurn,
        capabilities: () => [
          {
            effect: 'read',
            descriptor: { code: 'row.read', description: 'Read selected row', inputSchema: {} },
            parseInput: (value) => value,
            execute: read,
          },
          {
            effect: 'read',
            descriptor: { code: 'row.select', description: 'Select row', inputSchema: {} },
            parseInput: (value) => value,
            execute: async (_input, context) => {
              context.commitInternalState(() => {
                row = 'second-row';
              });
              return { selected: true };
            },
          },
        ],
      },
    });
    registry.activate('page');
    const result = await runAssistantConversation(registry, 'Read both rows');
    expect(read).toHaveBeenCalledTimes(2);
    expect(JSON.stringify(requestTurn.mock.calls[2]![0].results)).not.toContain('first-row');
    expect(JSON.stringify(requestTurn.mock.calls[3]![0].results)).toContain('second-row');
    expect(JSON.stringify(requestTurn.mock.calls[3]![0].results)).not.toContain('first-row');
    expect(result.steps.every((step) => step.appliedEffectCount === 0)).toBe(true);
  },
);

it.each(['read', 'load-and-patch'])(
  'keeps loaded definitions across draft changes (%s)',
  async (sequence) => {
    let revision = 'before';
    const registry = createAssistantSurfaceRegistry();
    const requestTurn = vi
      .fn()
      .mockResolvedValueOnce({
        toolCalls: [
          { id: 'load', code: 'assistant.load-capabilities', input: { codes: ['page.read', 'form.patch'] } },
          ...(sequence === 'load-and-patch' ? [{ id: 'patch', code: 'form.patch', input: {} }] : []),
        ],
      })
      .mockResolvedValueOnce(
        sequence === 'read'
          ? { toolCalls: [{ id: 'read', code: 'page.read', input: {} }] }
          : { toolCalls: [{ id: 'patch-again', code: 'form.patch', input: { second: true } }] },
      )
      .mockResolvedValueOnce(
        sequence === 'read'
          ? { toolCalls: [{ id: 'patch', code: 'form.patch', input: {} }] }
          : { text: 'done', toolCalls: [] },
      )
      .mockResolvedValue({ text: 'done', toolCalls: [] });
    registry.register({
      pageInstanceKey: 'page',
      contextRevision: () => revision,
      surface: {
        describe: () => ({ surface: 'module-page', facts: {} }),
        requestTurn,
        capabilities: () => [
          ...Array.from(
            { length: 13 },
            (_, i): AssistantCapability => ({
              effect: 'read',
              descriptor: { code: `page.extra-${i}`, description: 'Other', inputSchema: {} },
              parseInput: (value) => value,
              execute: async () => ({}),
            }),
          ),
          {
            effect: 'read',
            descriptor: {
              code: 'page.read',
              description: 'Read',
              inputSchema: { type: 'object', properties: { revision: { enum: [revision] } } },
            },
            parseInput: (value) => value,
            execute: async () => ({ privateValue: 'obsolete-business-fact' }),
          },
          {
            effect: 'draft',
            descriptor: { code: 'form.patch', description: 'Patch', inputSchema: {} },
            parseInput: (value) => value,
            execute: async (_input, context) => {
              context.applyEffect(() => {
                revision = 'after';
              });
              return { changed: true };
            },
          },
        ],
      },
    });
    registry.activate('page');
    await runAssistantConversation(registry, 'Read then update');
    const last = requestTurn.mock.calls[sequence === 'read' ? 3 : 2]![0];
    expect(last.capabilities).toContainEqual(
      expect.objectContaining({
        code: 'page.read',
        inputSchema: { type: 'object', properties: { revision: { enum: ['after'] } } },
      }),
    );
    expect(JSON.stringify(last.results)).not.toContain('obsolete-business-fact');
  },
);

it('reports formal surface wait failure before requesting the model', async () => {
  const registry = createAssistantSurfaceRegistry();
  const requestTurn = vi.fn();
  registry.register({
    pageInstanceKey: 'pending',
    fallback: true,
    executionScopePending: true,
    contextRevision: () => '',
    surface: { describe: () => ({ surface: 'workbench', facts: {} }), capabilities: () => [], requestTurn },
  });
  registry.activate('pending');
  vi.spyOn(registry, 'waitForActiveSurface').mockRejectedValue(new Error('private page payload'));
  const onDiagnostic = vi.fn();
  await expect(runAssistantConversation(registry, 'read', { onDiagnostic })).rejects.toThrow(
    'private page payload',
  );
  expect(requestTurn).not.toHaveBeenCalled();
  expect(onDiagnostic).toHaveBeenCalledExactlyOnceWith({
    type: 'decision.failed',
    stepIndex: 0,
    reason: 'surface-unavailable',
  });
});

it('replans one rejected model decision against fresh facts without replaying earlier effects', async () => {
  let revision = 'before';
  const applied = vi.fn();
  const read = vi.fn(async () => ({ verified: true }));
  const discarded = vi.fn();
  const requestTurn = vi
    .fn()
    .mockResolvedValueOnce({ toolCalls: [{ id: 'write', code: 'form.patch', input: {} }] })
    .mockImplementationOnce(async (_input, _signal, progress) => {
      progress?.onTextDelta('unvalidated reply');
      throw new AppError('private model output', { code: 'AI_MODEL_UNDECLARED_TOOL', status: 502 });
    })
    .mockResolvedValueOnce({ toolCalls: [{ id: 'read', code: 'page.read', input: {} }] })
    .mockResolvedValue({ text: 'verified', toolCalls: [] });
  const registry = createAssistantSurfaceRegistry();
  registry.register({
    pageInstanceKey: 'page',
    contextRevision: () => revision,
    surface: {
      describe: () => ({ surface: 'module-page', facts: { revision } }),
      requestTurn,
      capabilities: () => [
        {
          effect: 'draft',
          descriptor: { code: 'form.patch', description: 'Patch', inputSchema: {} },
          parseInput: (input) => input,
          execute: async (_input, context) => {
            context.applyEffect(() => {
              applied();
              revision = 'after';
            });
            return { changed: true };
          },
        },
        {
          effect: 'read',
          descriptor: { code: 'page.read', description: 'Read', inputSchema: {} },
          parseInput: (input) => input,
          execute: read,
        },
      ],
    },
  });
  registry.activate('page');
  expect(
    (await runAssistantConversation(registry, 'continue', { onTextDelta() {}, onTextDiscard: discarded }))
      .termination,
  ).toBe('stopped');
  expect(applied).toHaveBeenCalledOnce();
  expect(read).toHaveBeenCalledOnce();
  expect(discarded).toHaveBeenCalledWith(1);
  expect(requestTurn.mock.calls[2]![0]).toMatchObject({
    decisionFeedback: 'undeclared-tool',
    context: { facts: { revision: 'after' } },
    executionBudget: { step: 3 },
  });
  expect(JSON.stringify(requestTurn.mock.calls[2]![0])).not.toContain('private model output');
  expect(requestTurn.mock.calls[3]![0].decisionFeedback).toBeUndefined();
});

it.each(['AI_MODEL_UNDECLARED_TOOL', 'AI_MODEL_CONNECTION_FAILED', 'ACCESS_DENIED'])(
  'bounds rejected decision recovery without retrying other failures (%s)',
  async (code) => {
    const registry = createAssistantSurfaceRegistry();
    const execute = vi.fn();
    const error = new AppError('failed', { code, status: 502 });
    const requestTurn = vi.fn().mockRejectedValue(error);
    registry.register({
      pageInstanceKey: 'page',
      contextRevision: () => 'stable',
      surface: {
        describe: () => ({ surface: 'module-page', facts: {} }),
        capabilities: () => [
          {
            effect: 'read',
            descriptor: { code: 'page.read', description: 'Read', inputSchema: {} },
            parseInput: (input) => input,
            execute,
          },
        ],
        requestTurn,
      },
    });
    registry.activate('page');
    await expect(runAssistantConversation(registry, 'inspect')).rejects.toBe(error);
    expect(requestTurn).toHaveBeenCalledTimes(code === 'AI_MODEL_UNDECLARED_TOOL' ? 2 : 1);
    expect(execute).not.toHaveBeenCalled();
  },
);

it('charges rejected decisions to the existing hard limit and never repairs a summary', async () => {
  const registry = createAssistantSurfaceRegistry();
  const requestTurn = vi
    .fn()
    .mockRejectedValueOnce(new AppError('rejected', { code: 'AI_MODEL_UNDECLARED_TOOL', status: 502 }))
    .mockResolvedValueOnce({ text: 'unfinished', toolCalls: [] });
  registry.register({
    pageInstanceKey: 'page',
    contextRevision: () => 'stable',
    surface: {
      describe: () => ({ surface: 'module-page', facts: {} }),
      capabilities: () => [],
      requestTurn,
    },
  });
  registry.activate('page');
  expect((await runAssistantConversation(registry, 'inspect', { maxSteps: 1 })).termination).toBe(
    'step-limit',
  );
  expect(requestTurn).toHaveBeenCalledTimes(2);
  expect(requestTurn.mock.calls[1]![0]).toMatchObject({ executionBudget: { phase: 'summary', step: 2 } });
  expect(requestTurn.mock.calls[1]![0].decisionFeedback).toBeUndefined();
});

it.each(['interaction', 'page', 'identity', 'cancel'])(
  'never replans a rejected decision across user intervention (%s)',
  async (change) => {
    let interaction = 'before';
    let identity = 'user';
    const controller = new AbortController();
    const execute = vi.fn();
    const registry = createAssistantSurfaceRegistry(() => identity);
    const requestTurn = vi.fn(async () => {
      if (change === 'interaction') interaction = 'after';
      if (change === 'page') registry.activate('other');
      if (change === 'identity') identity = 'other-user';
      if (change === 'cancel') controller.abort();
      throw new AppError('rejected', {
        code: 'AI_MODEL_UNDECLARED_TOOL',
        status: 502,
        details: { missingToolCodes: ['form.patch'] },
      });
    });
    for (const pageInstanceKey of ['page', 'other'])
      registry.register({
        pageInstanceKey,
        contextRevision: () => 'stable',
        interactionRevision: () => interaction,
        surface: {
          describe: () => ({ surface: 'module-page', facts: {} }),
          requestTurn,
          capabilities: () => [
            {
              effect: 'draft',
              descriptor: { code: 'form.patch', description: 'Patch', inputSchema: {} },
              parseInput: (input) => input,
              execute,
            },
          ],
        },
      });
    registry.activate('page');
    await expect(
      runAssistantConversation(registry, 'continue', { signal: controller.signal }),
    ).rejects.toThrow();
    expect(requestTurn).toHaveBeenCalledOnce();
    expect(execute).not.toHaveBeenCalled();
  },
);

it('keeps an explicit selection until the first accepted decision after rejection', async () => {
  const choice = { interactionId: 'choice-1', optionId: 'customer-1', label: '客户甲' };
  const registry = createAssistantSurfaceRegistry();
  const requestTurn = vi
    .fn()
    .mockRejectedValueOnce(new AppError('rejected', { code: 'AI_MODEL_UNDECLARED_TOOL', status: 502 }))
    .mockResolvedValue({ text: 'done', toolCalls: [] });
  registry.register({
    pageInstanceKey: 'page',
    contextRevision: () => 'stable',
    surface: {
      describe: () => ({ surface: 'module-page', facts: {} }),
      capabilities: () => [],
      requestTurn,
    },
  });
  registry.activate('page');
  await runAssistantConversation(registry, '客户甲', { selectionResponse: choice });
  expect(requestTurn.mock.calls.map(([input]) => input.selectionResponse)).toEqual([choice, choice]);
});

it('reports unexecuted batch capabilities as decision facts, never as paired tool receipts', async () => {
  let revision = 'before';
  const registry = createAssistantSurfaceRegistry();
  const read = vi.fn(async () => ({ title: 'current' }));
  const requestTurn = vi
    .fn()
    .mockResolvedValueOnce({
      toolCalls: [
        { id: 'patch', code: 'form.patch', input: {} },
        { id: 'not-run', code: 'page.read', input: { privateValue: 'unexecuted-secret' } },
      ],
    })
    .mockResolvedValueOnce({ toolCalls: [{ id: 'read', code: 'page.read', input: {} }] })
    .mockResolvedValue({ toolCalls: [], text: 'done' });
  registry.register({
    pageInstanceKey: 'batch',
    contextRevision: () => revision,
    surface: {
      describe: () => ({ surface: 'module-page', facts: {} }),
      requestTurn,
      capabilities: () => [
        {
          effect: 'draft',
          descriptor: { code: 'form.patch', description: 'Patch', inputSchema: {} },
          parseInput: (value) => value,
          execute: async (_input, context) => {
            context.applyEffect(() => {
              revision = 'after';
            });
            return { changed: true };
          },
        },
        {
          effect: 'read',
          descriptor: { code: 'page.read', description: 'Read', inputSchema: {} },
          parseInput: (value) => value,
          execute: read,
        },
      ],
    },
  });
  registry.activate('batch');
  await runAssistantConversation(registry, 'patch then read');
  const afterPatch = requestTurn.mock.calls[1]![0];
  expect(afterPatch.context.facts.executionBoundaries).toMatchObject({ notExecuted: ['page.read'] });
  expect(afterPatch.results.some((result: { callId: string }) => result.callId === 'not-run')).toBe(false);
  expect(JSON.stringify(afterPatch)).not.toContain('unexecuted-secret');
  expect(requestTurn.mock.calls[2]![0].context.facts.executionBoundaries.notExecuted).toBeUndefined();
  expect(read).toHaveBeenCalledTimes(1);
});

it('retains loaded definitions after the business observation window fills', async () => {
  const registry = createAssistantSurfaceRegistry();
  const names = Array.from({ length: 8 }, (_, i) => `page.read-${i}`);
  const requests: AssistantTurnInput[] = [];
  const requestTurn = vi.fn(async (input: AssistantTurnInput) => {
    requests.push(input);
    const turn = requests.length;
    if (turn === 1)
      return {
        toolCalls: [{ id: 'load', code: 'assistant.load-capabilities', input: { codes: names } }],
      };
    if (turn <= 9)
      return { toolCalls: [{ id: `read-${turn}`, code: names[((turn - 2) % 7) + 1]!, input: { turn } }] };
    return { text: 'done', toolCalls: [] };
  });
  registry.register({
    pageInstanceKey: 'page',
    contextRevision: () => 'stable',
    surface: {
      describe: () => ({ surface: 'module-page', facts: {} }),
      requestTurn,
      capabilities: () =>
        Array.from(
          { length: 13 },
          (_, i): AssistantCapability => ({
            effect: 'read',
            descriptor: { code: `page.read-${i}`, description: 'Read', inputSchema: {} },
            parseInput: (input) => input,
            execute: async (input) => ({ businessFact: `read-${i}`, input }),
          }),
        ),
    },
  });
  registry.activate('page');
  await runAssistantConversation(registry, 'Read independently');
  expect(requests.at(-1)!.capabilities.map(({ code }) => code)).toEqual(expect.arrayContaining(names));
  expect(requests.at(-1)!.results!.length).toBeLessThanOrEqual(16);
});

it('clears display evidence on identity, execution scope or unavailable formal scope changes', () => {
  const memory = createAssistantDisplayObservations();
  const token = {
    identityScopeKey: 'user-a',
    executionScopeKey: 'tenant-a',
    pageInstanceKey: 'page-a',
    surfaceGeneration: 1,
    contextRevision: '',
    fallback: false,
  };
  for (const changed of [
    { ...token, identityScopeKey: 'user-b' },
    { ...token, executionScopeKey: 'tenant-b' },
    { ...token, executionScopePending: true },
    { ...token, fallback: true },
    { ...token, identityScopeKey: undefined },
    { ...token, executionScopeKey: undefined },
    undefined,
  ]) {
    memory.record(token, { pageInstanceKey: 'page-a', text: '已显示的正式价格' });
    expect(memory.forScope(token)).toHaveLength(1);
    expect(memory.forScope(changed)).toEqual([]);
    expect(memory.forScope(token)).toEqual([]);
  }
  memory.record(token, { pageInstanceKey: 'page-a', text: '旧价格' });
  memory.record(
    { ...token, pageInstanceKey: 'page-b' },
    { pageInstanceKey: 'page-a', text: '重新查回的新价格' },
  );
  expect(memory.forScope(token)).toEqual([
    { role: 'status', text: expect.stringContaining('重新查回的新价格') },
  ]);
  expect(JSON.stringify(memory.forScope(token))).not.toContain('旧价格');
});

it('counts background replanning in the work request budget', async () => {
  let revision = 0;
  const events: AssistantRuntimeDiagnosticEvent[] = [];
  const requestTurn = vi.fn(async (input) => {
    if (input.executionBudget?.phase !== 'summary') revision++;
    return { text: 'read-only handoff', toolCalls: [], usage: { totalTokens: 7 } };
  });
  const registry = createAssistantSurfaceRegistry();
  registry.register({
    pageInstanceKey: 'page',
    contextRevision: () => String(revision),
    interactionRevision: () => 'stable',
    surface: { describe: () => ({ surface: 'module-page', facts: {} }), capabilities: () => [], requestTurn },
  });
  registry.activate('page');
  const result = await runAssistantConversation(registry, 'inspect', {
    maxSteps: 2,
    onDiagnostic: (event) => {
      events.push(event);
    },
  });
  expect(result.termination).toBe('step-limit');
  expect(requestTurn).toHaveBeenCalledTimes(3);
  const attempts = events.filter((event) => event.type === 'model.request.completed');
  expect(attempts).toHaveLength(3);
  expect(attempts.map((event) => event.phase)).toEqual(['work', 'work', 'summary']);
  expect(attempts.every((event) => event.usage?.totalTokens === 7 && event.durationMs >= 0)).toBe(true);
});

it('observes rejected decision usage separately from accepted steps and includes summary cost', async () => {
  const events: AssistantRuntimeDiagnosticEvent[] = [];
  const requestTurn = vi
    .fn()
    .mockRejectedValueOnce(
      new AppError('rejected', {
        code: 'AI_MODEL_UNDECLARED_TOOL',
        status: 502,
        details: { modelUsage: { totalTokens: 11 }, modelToolCallCount: 2, private: 'never diagnostic' },
      }),
    )
    .mockResolvedValueOnce({ text: 'handoff', toolCalls: [], usage: { totalTokens: 5 } });
  const registry = createAssistantSurfaceRegistry();
  registry.register({
    pageInstanceKey: 'page',
    contextRevision: () => 'stable',
    surface: {
      describe: () => ({ surface: 'module-page', facts: {} }),
      capabilities: () => [],
      requestTurn,
    },
  });
  registry.activate('page');
  await runAssistantConversation(registry, 'inspect', {
    maxSteps: 1,
    onDiagnostic: (event) => {
      events.push(event);
    },
  });
  expect(events.filter((event) => event.type === 'model.request.completed')).toEqual([
    expect.objectContaining({
      phase: 'work',
      outcome: 'failed',
      usage: { totalTokens: 11 },
      toolCallCount: 2,
    }),
    expect.objectContaining({
      phase: 'summary',
      outcome: 'received',
      usage: { totalTokens: 5 },
      toolCallCount: 0,
    }),
  ]);
  expect(JSON.stringify(events)).not.toContain('never diagnostic');
});

it('runs without UI registration and reuses equivalent reads in a single batch, preserving call identities', async () => {
  const snapshot = {
    token: { pageInstanceKey: 'fixture', surfaceGeneration: 1, contextRevision: 'v1', fallback: false },
    context: { surface: 'sample', facts: {} },
    capabilities: [],
  };
  const invoke = vi.fn(async () => ({ value: { count: 5 }, contextChanged: false }));
  const environment: AssistantExecutionEnvironment = {
    snapshot: () => snapshot,
    waitForActiveSurface: async () => snapshot,
    settleActiveSurface: async () => snapshot,
    requestTurn: async ({ results, message }) => {
      expect(message).toBe('Compare');
      if (!results?.length)
        return {
          toolCalls: [
            { id: 'a', code: 'sample.lookup', input: { a: 1, b: 2 } },
            { id: 'b', code: 'sample.lookup', input: { b: 2, a: 1 } },
          ],
        };
      expect(results.map(({ callId, output }) => [callId, output])).toEqual([
        ['a', { count: 5 }],
        ['b', { count: 5 }],
      ]);
      return { text: 'Matched', toolCalls: [] };
    },
    invoke,
  };
  const result = await runAssistantConversation(environment, 'Compare');
  expect(result.termination).toBe('stopped');
  expect(invoke).toHaveBeenCalledOnce();
});

it('checks freshness without rebuilding a full catalog or page projection for every token check', async () => {
  const describe = vi.fn(() => ({ surface: 'sample', facts: {} }));
  const capabilities = vi.fn(() => []);
  const registry = createAssistantSurfaceRegistry();
  registry.register({
    pageInstanceKey: 'page',
    contextRevision: () => 'current',
    surface: { describe, capabilities, requestTurn: async () => ({ text: 'ok', toolCalls: [] }) },
  });
  registry.activate('page');
  capabilities.mockClear();
  await runAssistantConversation(registry, 'inspect');
  // Settlement and the actual request each take a live snapshot.
  expect(capabilities).toHaveBeenCalledTimes(2);
  expect(describe).toHaveBeenCalledTimes(2);
});
