import { expect, it } from 'vitest';
import { boundedAssistantConversationHistory } from '@/web-core/assistantRuntime';
import type { AssistantConversationMessage } from '@muyun/web-contracts';

it('retains the user request when platform facts fill the recent history window', () => {
  const request = { role: 'user' as const, text: '先登记新客户，再准备两行订单，核对后分别保存。' };
  const history: AssistantConversationMessage[] = [
    request,
    ...Array.from({ length: 14 }, (_, index) => ({ role: 'status' as const, text: `平台事实 ${index}` })),
  ];
  const bounded = boundedAssistantConversationHistory(history);
  expect(bounded[0]).toEqual(request);
  expect(bounded.at(-1)).toEqual({ role: 'status', text: '平台事实 13' });
  expect(bounded).toHaveLength(12);
});

it('keeps recent corrections in order without increasing message or character limits', () => {
  const history: AssistantConversationMessage[] = [
    { role: 'user', text: '已被后续要求替代的更早任务' },
    { role: 'user', text: '原始目标：' + '甲'.repeat(5_000) },
    { role: 'user', text: '先只核对，暂不保存：' + '乙'.repeat(5_000) },
    { role: 'user', text: '放弃订单，保留客户：' + '丙'.repeat(5_000) },
    ...Array.from({ length: 14 }, (_, index) => ({
      role: 'assistant' as const,
      text: `${index}:` + '丁'.repeat(5_000),
    })),
  ];
  const bounded = boundedAssistantConversationHistory(history);
  expect(bounded.filter(({ role }) => role === 'user').map(({ text }) => text.slice(0, 7))).toEqual([
    '已被后续要求替',
    '原始目标：甲甲',
    '先只核对，暂不',
    '放弃订单，保留',
  ]);
  expect(bounded.some(({ text }) => text.startsWith('放弃订单，保留客户'))).toBe(true);
  expect(bounded.length).toBeLessThanOrEqual(12);
  expect(bounded.every(({ text }) => text.length <= 4_000)).toBe(true);
  expect(bounded.reduce((total, { text }) => total + text.length, 0)).toBeLessThanOrEqual(16_000);
});

it('retains the initial complete goal after repeated brief followups and keeps later cancellation authoritative', () => {
  const goal = {
    role: 'user' as const,
    text: '建立完整应用：单个培训日期，允许重复报名，最后核对两门课程和两笔费用。',
  };
  let history: AssistantConversationMessage[] = [goal];
  for (let round = 0; round < 20; round++)
    history = boundedAssistantConversationHistory([
      ...history,
      { role: 'user', text: round === 19 ? '暂不保存，只核对' : '继续' },
      { role: 'assistant', text: `当前未保存候选 ${round}` },
    ]);
  expect(history[0]).toEqual(goal);
  expect(history.filter(({ role }) => role === 'user').at(-1)?.text).toBe('暂不保存，只核对');
  expect(history.length).toBeLessThanOrEqual(12);
  expect(history.reduce((total, { text }) => total + text.length, 0)).toBeLessThanOrEqual(16000);
});

it('keeps intervening changes through handoffs, repeated prompts and a later pause', () => {
  const goal = '建立供应商、订单和明细，配置小计、总额、页面和菜单。';
  const change = '应用已改名，订单加预计到货日期，单价保留两位小数。';
  const correction = '到货日期改为选填，菜单暂缓。';
  const pause = '只核对，先不要提交。';
  let history: AssistantConversationMessage[] = [];
  const requests = [
    goal,
    change,
    '帮我核对一下这个模块的草稿。',
    '我在页面保存了，供应商只要名称。',
    correction,
    '在对话里给我确认。',
    '先准备订单和明细。',
    '我已经核对过页面了。',
    '我在页面保存了新的采购订单。',
    '下一步做采购明细。',
    ...Array<string>(10).fill('继续'),
    pause,
  ];
  requests.forEach((text, round) => {
    history = boundedAssistantConversationHistory([
      ...history,
      { role: 'user', text },
      { role: 'status', text: `切换页面 ${round}` },
      { role: 'assistant', text: `正在准备 ${round}` },
    ]);
  });
  const current = Array.from({ length: 4 }, (_, i) => ({ role: 'status' as const, text: `当前观察 ${i}` }));
  const request = boundedAssistantConversationHistory([...history, ...current]);
  const instructions = request.filter(({ role }) => role === 'user').map(({ text }) => text);
  expect(instructions[0]).toEqual(goal);
  expect(instructions.at(-1)).toEqual(pause);
  expect(instructions.join('\n\n')).toEqual(requests.join('\n\n'));
  expect(request.slice(-4)).toEqual(current);
  expect(request).toHaveLength(12);
});

it('preserves repeated instructions and their intervening results when all turns fit', () => {
  const history: AssistantConversationMessage[] = [
    { role: 'user', text: '再加一行' },
    { role: 'status', text: '草稿中已有两行' },
    { role: 'user', text: '再加一行' },
    { role: 'status', text: '草稿中已有三行' },
  ];
  expect(boundedAssistantConversationHistory(history)).toEqual(history);
});

it('keeps a retained platform outcome between earlier requests and later corrections at the message limit', () => {
  const user = (text: string) => ({ role: 'user' as const, text });
  const before = ['建订单', '增加到货日期', '加单价', '允许小数', '先保留草稿', '继续'];
  const outcome = { role: 'status' as const, text: '已保存订单配置' };
  const after = ['保留已保存字段', '撤销未保存的明细变更'];
  const recent = ['核对页面', '检查菜单', '暂停'];
  const history = [
    ...before.map(user),
    outcome,
    ...after.map(user),
    ...recent.flatMap((text) => [user(text), { role: 'assistant' as const, text: '已收到' }]),
  ];
  const bounded = boundedAssistantConversationHistory(history);
  const boundary = bounded.findIndex(({ role }) => role === 'status');
  expect(bounded[boundary]).toEqual(outcome);
  expect(
    bounded
      .slice(0, boundary)
      .map(({ text }) => text)
      .join('\n\n'),
  ).toBe(before.join('\n\n'));
  expect(bounded.slice(boundary + 1).filter(({ role }) => role === 'user')).toEqual(
    [...after, ...recent].map(user),
  );
  expect(history.slice(0, before.length)).toEqual(before.map(user));
});
