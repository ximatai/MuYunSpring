import { assert, it } from 'vitest';
import {
  platformAdminModuleRoutes,
  platformAdminRoutePrefixes,
  isPlatformAdminRoutePage,
  resolvePlatformAdminRoute,
} from '@/platform-admin-runtime/platformAdminRoutes.ts';
import { validateAndCompileMenuRoutes } from '@/app/menuRouteCompiler.ts';
import { routePageLoaders, staticRouteDefinitions } from '@/app/staticRouteDefinitions.ts';
import {
  pageDescriptorFromUrl,
  pageDescriptorToUrl,
  resolvePageDescriptor,
} from '@/platform-workbench/menuNavigation.ts';
import type { BusinessRoutePageDescriptor } from '@/web-contracts/index.ts';

it('registers every static administration route and keeps role authorization internal', () => {
  assert.deepEqual(platformAdminRoutePrefixes, [
    '/_platform/workspace',
    '/platform/internal-mail',
    '/platform/notification-sources',
    '/platform/announcements',
    '/platform/announcements/manage',
    '/platform/code-rule',
    '/platform/translations',
    '/workflow/admin',
    '/workflow/workbench',
    '/platform/logs/runtime',
    '/platform/logs/activity',
    '/platform/logs/errors',
    '/iam/logs/login',
    '/iam/role/authorization',
  ]);
  assert.deepEqual(platformAdminModuleRoutes, {
    'platform.internal_mail': '/platform/internal-mail',
    'platform.notification_source_configuration': '/platform/notification-sources',
    'platform.announcement_board': '/platform/announcements',
    'platform.announcement': '/platform/announcements/manage',
    'platform.code_rule': '/platform/code-rule',
    'platform.localization': '/platform/translations',
    'platform.workflow_admin': '/workflow/admin',
    'iam.workflow_workbench': '/workflow/workbench',
    'platform.runtime_log': '/platform/logs/runtime',
    'platform.business_activity_log': '/platform/logs/activity',
    'platform.request_error_log': '/platform/logs/errors',
    'iam.login_audit_log': '/iam/logs/login',
  });
});

it('accepts every backend-published static menu route in the frontend registry', () => {
  const menus = Object.entries(platformAdminModuleRoutes).map(([moduleAlias, route]) => ({
    id: `menu:${moduleAlias}`,
    schemeId: 'platform',
    title: moduleAlias,
    enabled: true,
    entryType: 'route' as const,
    openMode: 'tab' as const,
    moduleAlias,
    route,
  }));

  const result = validateAndCompileMenuRoutes(menus, staticRouteDefinitions, routePageLoaders);

  assert.deepEqual(result.issues, []);
  assert.deepEqual(
    menus.map((menu) => menu.route).sort(),
    result.validRoutes
      .filter((route) => menus.some((menu) => menu.route === route.path))
      .map((route) => route.path)
      .sort(),
  );
});

it('keeps authorization static while role management resolves to the standard dynamic host', () => {
  const descriptor = pageDescriptorFromUrl('/iam/role/authorization?roleId=role-1', {
    businessRoutePrefixes: platformAdminRoutePrefixes,
  });
  assert.equal(descriptor.pageType, 'business-route');
  assert.deepEqual(descriptor.target, { route: '/iam/role/authorization', query: { roleId: 'role-1' } });
  const roleDescriptor = pageDescriptorFromUrl('/iam/role', {
    businessRoutePrefixes: platformAdminRoutePrefixes,
  });
  assert.equal(roleDescriptor.pageType, 'dynamic-module');
  assert.equal(roleDescriptor.target.moduleAlias, 'iam.role');
});

it('derives standard dynamic module routes without a frontend override catalog', () => {
  const cases = [
    ['/platform/module', 'platform.module'],
    ['/platform/field-spec', 'platform.field_spec'],
    ['/platform/field-ui-control', 'platform.field_ui_control'],
    ['/iam/tenant', 'iam.tenant'],
    ['/iam/password-policy-rule', 'iam.password_policy_rule'],
  ] as const;

  for (const [url, moduleAlias] of cases) {
    const descriptor = pageDescriptorFromUrl(url);
    assert.equal(descriptor.pageType, 'dynamic-module');
    assert.equal(descriptor.target.moduleAlias, moduleAlias);
    assert.equal(pageDescriptorToUrl(descriptor), url);
  }
});

it('opens the personal approval route with its IAM module independently from workflow administration', () => {
  const descriptor: BusinessRoutePageDescriptor = {
    pageType: 'business-route',
    openMode: 'workbench-route',
    hostType: 'business-route-host',
    target: { route: '/workflow/workbench', moduleAlias: 'iam.workflow_workbench' },
    tabPolicy: { identity: 'by-menu' },
  };
  assert.equal(resolvePlatformAdminRoute(descriptor)?.moduleAlias, 'iam.workflow_workbench');
  assert.equal(isPlatformAdminRoutePage(descriptor), true);
  assert.equal(
    resolvePlatformAdminRoute({
      ...descriptor,
      target: { route: '/workflow/workbench', moduleAlias: 'platform.workflow_admin' },
    }),
    undefined,
  );
});

it('resolves the remaining static page only when both route and backend module match', () => {
  const descriptor: BusinessRoutePageDescriptor = {
    pageType: 'business-route',
    openMode: 'workbench-route',
    hostType: 'business-route-host',
    target: { route: '/iam/role/authorization', moduleAlias: 'iam.role' },
    tabPolicy: { identity: 'by-menu' },
  };
  assert.equal(resolvePlatformAdminRoute(descriptor)?.route, '/iam/role/authorization');
  assert.equal(isPlatformAdminRoutePage(descriptor), true);
  assert.equal(
    resolvePlatformAdminRoute({
      ...descriptor,
      target: { route: '/iam/role/authorization', moduleAlias: 'crm.customer' },
    }),
    undefined,
  );
});

it('opens the declared code menu and restores its canonical URL as the same business page', () => {
  const options = {
    businessModuleRoutes: platformAdminModuleRoutes,
    businessRoutePrefixes: platformAdminRoutePrefixes,
  };
  const clicked = resolvePageDescriptor(
    {
      menuId: 'code-menu',
      menuType: 'route',
      openMode: 'tab',
      route: '/platform/code-rule',
      moduleAlias: 'platform.code_rule',
    },
    options,
  );
  const restored = pageDescriptorFromUrl('/platform/code-rule', options);
  assert.equal(clicked.pageType, 'business-route');
  assert.equal(restored.pageType, 'business-route');
  assert.equal(clicked.hostType, restored.hostType);
  assert.equal('route' in clicked.target && clicked.target.route, '/platform/code-rule');
});
