import { defineAsyncComponent, type Component } from 'vue';
import type {
  BusinessRoutePageDescriptor,
  PageDescriptor,
  PageLayoutMode,
  RoutePageTarget,
} from '@muyun/web-contracts';
import { internalMailRoute } from './internal-mail/internalMailRoute';

const BusinessActivityLogView = defineAsyncComponent(() => import('../views/BusinessActivityLogView.vue'));
const RequestErrorLogView = defineAsyncComponent(() => import('../views/RequestErrorLogView.vue'));
const LoginAuditLogView = defineAsyncComponent(() => import('../views/LoginAuditLogView.vue'));
const RuntimeLogView = defineAsyncComponent(() => import('../views/RuntimeLogView.vue'));

export interface PlatformAdminRoute {
  route: string;
  moduleAlias: string;
  component: Component;
  /** Page layout contract resolved before the route enters the workbench. */
  layout: PageLayoutMode;
  /** Internal pages share a module context but must not replace that module's menu route. */
  menuEntry?: boolean;
}

export const platformAdminRoutes: PlatformAdminRoute[] = [
  internalMailRoute,
  {
    route: '/platform/notification-sources',
    moduleAlias: 'platform.notification_source_configuration',
    component: defineAsyncComponent(() => import('../views/NotificationSourceConfigurationView.vue')),
    layout: 'workspace',
  },
  {
    route: '/platform/announcements',
    moduleAlias: 'platform.announcement_board',
    component: defineAsyncComponent(() => import('../views/AnnouncementBoardView.vue')),
    layout: 'workspace',
  },
  {
    route: '/platform/announcements/manage',
    moduleAlias: 'platform.announcement',
    component: defineAsyncComponent(() => import('../views/AnnouncementManagementView.vue')),
    layout: 'workspace',
  },
  {
    route: '/platform/code-rule',
    moduleAlias: 'platform.code_rule',
    component: defineAsyncComponent(() => import('../views/CodeConfigurationView.vue')),
    layout: 'workspace',
  },
  {
    route: '/platform/translations',
    moduleAlias: 'platform.localization',
    component: defineAsyncComponent(() => import('../views/ConfigurationTranslationView.vue')),
    layout: 'workspace',
  },
  {
    route: '/workflow/admin',
    moduleAlias: 'platform.workflow_admin',
    component: defineAsyncComponent(() => import('../views/WorkflowAdministrationView.vue')),
    layout: 'workspace',
  },
  {
    route: '/workflow/workbench',
    moduleAlias: 'iam.workflow_workbench',
    component: defineAsyncComponent(() => import('../views/WorkflowWorkbenchView.vue')),
    layout: 'workspace',
  },
  {
    route: '/platform/logs/runtime',
    moduleAlias: 'platform.runtime_log',
    component: RuntimeLogView,
    layout: 'workspace',
  },
  {
    route: '/platform/logs/activity',
    moduleAlias: 'platform.business_activity_log',
    component: BusinessActivityLogView,
    layout: 'workspace',
  },
  {
    route: '/platform/logs/errors',
    moduleAlias: 'platform.request_error_log',
    component: RequestErrorLogView,
    layout: 'workspace',
  },
  {
    route: '/iam/logs/login',
    moduleAlias: 'iam.login_audit_log',
    component: LoginAuditLogView,
    layout: 'workspace',
  },
  {
    route: '/iam/role',
    moduleAlias: 'iam.role',
    component: defineAsyncComponent(() => import('../views/RoleManagementView.vue')),
    layout: 'workspace',
  },
  {
    route: '/iam/permissions',
    moduleAlias: 'iam.permission_query',
    component: defineAsyncComponent(() => import('../views/PermissionQueryView.vue')),
    layout: 'workspace',
  },
];

export const platformAdminRoutePrefixes = Array.from(
  new Set(['/_platform/workspace', ...platformAdminRoutes.map((route) => route.route)]),
);
export const platformAdminModuleRoutes = Object.fromEntries(
  platformAdminRoutes
    .filter((route) => route.menuEntry !== false)
    .map((route) => [route.moduleAlias, route.route]),
);
export const platformAdminRouteLayouts = Object.fromEntries(
  platformAdminRoutes.map((route) => [route.route, route.layout]),
);

export function resolvePlatformAdminRoute(
  descriptor?: BusinessRoutePageDescriptor,
): PlatformAdminRoute | undefined {
  if (!descriptor) {
    return undefined;
  }
  return platformAdminRoutes.find((route) => routeMatchesTarget(route, descriptor.target));
}

export function isPlatformAdminRoutePage(
  descriptor?: PageDescriptor,
): descriptor is BusinessRoutePageDescriptor {
  return descriptor?.pageType === 'business-route' && Boolean(resolvePlatformAdminRoute(descriptor));
}

function routeMatchesTarget(route: PlatformAdminRoute, target: RoutePageTarget) {
  if (target.route) {
    return (
      routePathMatches(route.route, target.route) &&
      (target.moduleAlias === undefined || target.moduleAlias === route.moduleAlias)
    );
  }
  return target.moduleAlias === route.moduleAlias;
}

function routePathMatches(pattern: string, path: string) {
  const patternSegments = pattern.split('/').filter(Boolean);
  const pathSegments = path.split('/').filter(Boolean);
  return (
    patternSegments.length === pathSegments.length &&
    patternSegments.every((segment, index) => segment.startsWith(':') || segment === pathSegments[index])
  );
}
