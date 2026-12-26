export { default as Workbench } from './Workbench.vue';
export { default as WorkbenchAssistantPanel } from './WorkbenchAssistantPanel.vue';
export { default as WorkbenchMenu } from './WorkbenchMenu.vue';
export { default as WorkbenchOutlet } from './WorkbenchOutlet.vue';
export { default as WorkspaceViewOutlet } from './WorkspaceViewOutlet.vue';
export { syncModulePageWorkspaceViewContributions } from './modulePageWorkspaceViews';
export {
  recordListMenu,
  parseModuleRecordLink,
  moduleRecordDescriptor,
  createWorkbenchRecordNavigation,
} from './recordNavigation';
export { provideWorkbenchNavigation, useWorkbenchNavigation } from './workbenchNavigation';
export type { OpenRouteOptions, WorkbenchNavigation, WorkbenchPageOpenResult } from './workbenchNavigation';
export { routeUrlWithOpenOptions } from './workbenchNavigation';
export {
  configureWorkspaceViewContributions,
  createWorkspaceViewDescriptor,
  createWorkspaceViewRegistry,
  dismissWorkspaceViewDescriptor,
  requestsWorkspaceView,
  resolveWorkspaceView,
} from './workspaceViews';
export { provideWorkspaceViewHost, useWorkspaceViewHost } from './workspaceViewHost';
export { useWorkspaceViewNavigation } from './workspaceViewNavigation';
export { useWorkspaceViewUnsavedState } from './useWorkspaceViewUnsavedState';
export {
  confirmDiscardWorkspaceViewState,
  hasWorkspaceViewDiscardProtection,
} from './workspaceViewDiscardGuard';
export { defineWorkspaceView } from './workspaceViewContract';
export type { ResolvedWorkspaceView, WorkspaceViewRegistry } from './workspaceViews';
export type {
  WorkspaceViewDefinition,
  WorkspaceViewInput,
  WorkspaceViewPresentation,
  WorkspaceDrawerProfile,
} from './workspaceViewContract';
export type { WorkspaceViewHost } from './workspaceViewHost';
export {
  createMenuTab,
  canResolveMenuNavigationTarget,
  canonicalDynamicModulePath,
  dynamicModuleAliasFromPath,
  findFirstNavigationMenu,
  getMenuNavigationTarget,
  hasCanonicalModuleMenuAt,
  isTabMenuTarget,
  isWindowMenuTarget,
  moduleDetailRecordId,
  pageDescriptorFromUrl,
  pageDescriptorToUrl,
  pageInstanceKeyOf,
  registeredBusinessMenuRouteConflicts,
  resolvePageDescriptor,
  tabIdentityKeyOf,
  tabKeyOf,
  tryPageDescriptorFromUrl,
  withPageInstanceKey,
} from './menuNavigation';
export type {
  ModuleNavigationTarget,
  PageDescriptorResolveOptions,
  PageDescriptorUrlParseOptions,
} from './menuNavigation';
export {
  buildWorkbenchMegaMenuModel,
  createWorkbenchMenuNodes,
  filterWorkbenchMenuNodes,
  findWorkbenchMenuNodeById,
  findWorkbenchMenuPath,
  firstDeepRootIdOf,
} from './menuTreeModel';
export type { WorkbenchMegaMenuModel, WorkbenchMenuNode } from './menuTreeModel';
export { presentWorkbenchRealtimeStatus } from './realtimeStatus';
export type { WorkbenchRealtimeStatus, WorkbenchRealtimeStatusPresentation } from './realtimeStatus';

export { default as LanguageSelector } from './LanguageSelector.vue';

export { workbenchAccountCommands } from './workbenchAccountMenu';
export type {
  WorkbenchAccountCommand,
  WorkbenchAccountContext,
  WorkbenchAccountContribution,
  WorkbenchAccountMenuOptions,
  WorkbenchAccountCommandGuard,
} from './workbenchAccountMenu';

export type {
  NotificationRecordTarget,
  NotificationSection,
  NotificationSectionContext,
  NotificationSectionCount,
  NotificationSectionItem,
  NotificationSectionPanelProps,
  NotificationSectionRequest,
} from './notificationSections';
export { createAnnouncementNotificationSection } from './announcementNotificationSection';
export { createRetainedReminderSection } from './retainedReminderSection';
export { createWorkflowTodoNotificationSection } from './workflowTodoNotificationSection';

export type { WorkbenchBusinessNotifications } from './workbenchBusinessNotifications';
