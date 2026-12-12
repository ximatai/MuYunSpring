import { expect, it } from 'vitest';
import { platformLanguageContext } from '@muyun/web-core';
import { workbenchConversationLinks } from '@/platform-workbench/workbenchConversationLinks';
import { createConfigurationCollaboration } from '@/platform-workbench/configurationCollaboration';

it('retains references when the design feature is absent without carrying them to a new chat', async () => {
  const links = workbenchConversationLinks({}, platformLanguageContext);
  const original = { planId: 'plan', configurationTask: { goal: '设计', mode: 'visual' as const } };
  await links.restore(original, () => true);
  expect(links.capture()).toEqual(original);
  expect(links.leaveBlockedReason()).toBeUndefined();
  links.clear(true);
  expect(links.capture().planId).toBeUndefined();
  expect(links.capture().configurationTask).toBeUndefined();
});

it('lets the task owner clear a restored preference without releasing a plan link', async () => {
  const configurationCollaboration = createConfigurationCollaboration();
  const links = workbenchConversationLinks({ configurationCollaboration }, platformLanguageContext);
  await links.restore({ planId: 'bound', configurationTask: { goal: '配置', mode: 'visual' } }, () => true);
  configurationCollaboration.restore();
  expect(links.capture().planId).toBe('bound');
  expect(links.capture().configurationTask).toBeUndefined();
});
