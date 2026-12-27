import type { BusinessRoutePageDescriptor, RouteQueryValue } from '@muyun/web-contracts';
import { createCodeTextPresentation, platformLanguageContext, type LanguageContext } from '@muyun/web-core';
import type {
  WorkspaceViewDefinition,
  WorkspaceViewInput,
  WorkspaceViewPresentation,
} from './workspaceViewContract';

export {
  defineWorkspaceView,
  type WorkspaceDrawerProfile,
  type WorkspaceViewDefinition,
  type WorkspaceViewInput,
  type WorkspaceViewPresentation,
} from './workspaceViewContract';

// The admin host compares nonempty path segments. Match the same route before validating its input.
function sameWorkspaceRoute(left: string, right: string) {
  return (
    left === right || left.split('/').filter(Boolean).join('/') === right.split('/').filter(Boolean).join('/')
  );
}

/** Explicit view links must never fall through to an unrelated default page when parsing fails. */
export function requestsWorkspaceView(descriptor: Pick<BusinessRoutePageDescriptor, 'target'>) {
  const query = descriptor.target.query;
  if (query?.workspaceView === undefined && query?.workspacePresentation === undefined) return false;
  return workspaceViewRegistry.definitions.some((view) =>
    descriptor.target.route
      ? sameWorkspaceRoute(view.route, descriptor.target.route)
      : view.type === query?.workspaceView,
  );
}

export interface ResolvedWorkspaceView {
  view: WorkspaceViewDefinition<WorkspaceViewInput>;
  input: WorkspaceViewInput;
  presentation: WorkspaceViewPresentation;
}

export interface WorkspaceViewRegistry {
  definitions: readonly WorkspaceViewDefinition<WorkspaceViewInput>[];
  resolve(descriptor: BusinessRoutePageDescriptor): ResolvedWorkspaceView | undefined;
}

const contributionsByOwner = new Map<string, readonly WorkspaceViewDefinition<WorkspaceViewInput>[]>();
let workspaceViewRegistry = createWorkspaceViewRegistry([]);

/**
 * Replaces one application contribution set.  Owners keep their registrations
 * isolated while every workbench host resolves one shared global view catalog.
 */
export function configureWorkspaceViewContributions(
  owner: string,
  definitions: readonly WorkspaceViewDefinition<WorkspaceViewInput>[],
) {
  contributionsByOwner.set(owner, definitions);
  workspaceViewRegistry = createWorkspaceViewRegistry([...contributionsByOwner.values()].flat());
}

export function createWorkspaceViewRegistry(
  definitions: readonly WorkspaceViewDefinition<WorkspaceViewInput>[],
): WorkspaceViewRegistry {
  const definitionsByType = new Map<string, WorkspaceViewDefinition<WorkspaceViewInput>>();
  for (const definition of definitions) {
    if (definitionsByType.has(definition.type)) {
      throw new Error(`重复的工作视图类型：${definition.type}`);
    }
    definitionsByType.set(definition.type, definition);
  }
  return {
    definitions: [...definitionsByType.values()],
    resolve(descriptor) {
      const query = descriptor.target.query ?? {};
      const type = query.workspaceView;
      if (typeof type !== 'string') return undefined;
      const presentation = query.workspacePresentation;
      if (presentation !== 'drawer' && presentation !== 'tab') return undefined;
      const view = definitionsByType.get(type);
      if (!view || (descriptor.target.route && !sameWorkspaceRoute(view.route, descriptor.target.route)))
        return undefined;
      const input = view.parse(query);
      return view && input && view.presentations.includes(presentation)
        ? { view, input, presentation }
        : undefined;
    },
  };
}

export function createWorkspaceViewDescriptor<TInput extends WorkspaceViewInput>(
  view: WorkspaceViewDefinition<TInput>,
  input: TInput,
  presentation: WorkspaceViewPresentation = 'tab',
  title?: string,
  language: LanguageContext = platformLanguageContext,
): BusinessRoutePageDescriptor {
  if (!view.presentations.includes(presentation)) {
    throw new Error(`工作视图 ${view.type} 不支持 ${presentation} 承载`);
  }
  const originalTitle = title ?? view.titleOf(input);
  const params = {
    workspaceView: view.type,
    workspacePresentation: presentation,
    ...(input as Record<string, RouteQueryValue>),
  };
  const identityParams = {
    workspaceView: view.type,
    workspacePresentation: presentation,
    ...(view.tabIdentityParamsOf?.(input) ?? (input as Record<string, RouteQueryValue>)),
  };
  return {
    pageType: 'business-route',
    openMode: 'workbench-route',
    hostType: 'business-route-host',
    title: originalTitle,
    ...(title === undefined && view.titleKey
      ? {
          titleText: createCodeTextPresentation(
            view.titleKey,
            originalTitle,
            language,
            view.titleArgsOf?.(input),
          ),
        }
      : {}),
    layout: view.layout,
    target: { route: view.route, moduleAlias: view.moduleAlias, query: params },
    params: identityParams,
    tabPolicy: { identity: 'by-params' },
  };
}

export function dismissWorkspaceViewDescriptor(
  descriptor: BusinessRoutePageDescriptor,
  view: WorkspaceViewDefinition<WorkspaceViewInput>,
  language: LanguageContext = platformLanguageContext,
): BusinessRoutePageDescriptor {
  const input = view.parse(descriptor.target.query ?? {});
  const transientKeys = new Set(['workspaceView', 'workspacePresentation', ...Object.keys(input ?? {})]);
  const parentRouteQuery = input ? (view.parentRouteQueryOf?.(input) ?? {}) : {};
  const withoutTransient = (params: Record<string, RouteQueryValue>) =>
    Object.fromEntries(Object.entries(params).filter(([key]) => !transientKeys.has(key)));
  const routeQuery = { ...withoutTransient(descriptor.target.query ?? {}), ...parentRouteQuery };
  return {
    ...descriptor,
    title: view.routeTitle ?? descriptor.title,
    ...(view.routeTitle
      ? {
          titleText: view.routeTitleKey
            ? createCodeTextPresentation(view.routeTitleKey, view.routeTitle, language)
            : undefined,
        }
      : {}),
    target: { ...descriptor.target, query: routeQuery },
    params: { ...withoutTransient(descriptor.params ?? {}), ...parentRouteQuery },
    tabPolicy: { identity: 'by-params' },
  };
}

export function resolveWorkspaceView(descriptor: BusinessRoutePageDescriptor) {
  return workspaceViewRegistry.resolve(descriptor);
}

export function resolveWorkspaceRecordTab(moduleAlias: string, type: string, recordId: string) {
  const view = workspaceViewRegistry.definitions.find(
    (entry) =>
      entry.type === type && entry.moduleAlias === moduleAlias && entry.presentations.includes('tab'),
  );
  const input = view?.parse({ workspaceView: type, workspacePresentation: 'tab', recordId });
  return view && input && 'recordId' in input && input.recordId === recordId ? { view, input } : undefined;
}
