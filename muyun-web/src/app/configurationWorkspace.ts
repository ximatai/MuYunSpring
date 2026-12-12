import { mergeWorkspaceFacts, type AssistantWorkspaceContribution } from '@muyun/web-core';
import { createWorkspaceCoordinator, type Workspace } from '../platform-admin-runtime/workspaceCoordinator';

/** Compose only the projections here. Individual editors own commands, facts and session validity. */
export function createConfigurationWorkspace() {
  const coordinator = createWorkspaceCoordinator<Workspace & AssistantWorkspaceContribution>();
  const revision = (values: string[]) => JSON.stringify([coordinator.generation(), ...values]);
  const contribution: AssistantWorkspaceContribution = {
    editor: () => coordinator.active()?.editor?.(),
    revision: () =>
      revision(coordinator.all().map((entry) => entry.revision?.() ?? entry.current().revision)),
    current() {
      const entries = coordinator.all().map((entry) => entry.current());
      return {
        revision: revision(entries.map((entry) => entry.revision)),
        facts: mergeWorkspaceFacts(...entries.map((entry) => entry.facts)),
      };
    },
    capabilities: (settle) => coordinator.all().flatMap((workspace) => workspace.capabilities(settle)),
  };
  return { ...coordinator, contribution };
}
