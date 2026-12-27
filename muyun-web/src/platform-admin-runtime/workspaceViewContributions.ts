import type { WorkspaceViewDefinition, WorkspaceViewInput } from './workspaceViewContract';
import { codeConfigurationWorkspaceView } from '../views/codeConfigurationWorkspaceView';
import { roleMembersWorkspaceView } from '../views/roleMembersWorkspaceView';
import { roleDetailWorkspaceView } from '../views/roleDetailWorkspaceView';
import { permissionQueryWorkspaceView } from '../views/permissionQueryWorkspaceView';

/** Application assembly for restorable workspace views. */
export const workspaceViewContributions: readonly WorkspaceViewDefinition<WorkspaceViewInput>[] = [
  codeConfigurationWorkspaceView,
  roleDetailWorkspaceView,
  roleMembersWorkspaceView,
  permissionQueryWorkspaceView,
];
