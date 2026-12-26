import { describe, expect, it } from 'vitest';
import type { MenuTreeNode } from '@muyun/web-contracts';
import {
  createWorkbenchRecordNavigation,
  moduleRecordDescriptor,
} from '@/platform-workbench/recordNavigation';

describe('standard record navigation', () => {
  const menus: MenuTreeNode[] = [
    {
      record: {
        id: 'contracts',
        schemeId: 'menu',
        title: '合同',
        entryType: 'module',
        openMode: 'tab',
        moduleAlias: 'sales.contract',
      },
      children: [],
    },
  ];
  it('restores an opaque ID under the configured module route, without importing workbench or tenant state', () => {
    const nav = createWorkbenchRecordNavigation(
      () => menus,
      () => ({
        dynamicModuleRoutes: { '/sales/contracts': 'sales.contract' },
      }),
    );
    const id = '合同-A+3/?#';
    const link = nav.link('sales.contract', id)!;
    expect(new URL(link).pathname).toBe('/sales/contracts');
    expect(nav.parse(link)).toEqual({ moduleAlias: 'sales.contract', id });
    expect(nav.parse(link + '&tenantId=other')).toBeUndefined();
    expect(nav.parse(link + '#additional')).toBeUndefined();
    expect(nav.parse(link.replace(window.location.origin, 'https://elsewhere.invalid'))).toBeUndefined();
    expect(moduleRecordDescriptor('sales.contract', id)?.tabPolicy.identity).toBe('by-params');
  });
  it.each(['/app/', '/app', '/tenant/workbench', '/'])(
    'uses the host history base %s in both directions',
    (base) => {
      const nav = createWorkbenchRecordNavigation(
        () => menus,
        () => ({}),
        () => base,
      );
      const path = base.replace(/\/$/, '') + '/sales/contract';
      expect(new URL(nav.link('sales.contract', 'A')!).pathname).toBe(path);
      expect(nav.parse(window.location.origin + path + '?mode=detail&recordId=A')).toEqual({
        moduleAlias: 'sales.contract',
        id: 'A',
      });
      if (base !== '/')
        expect(nav.parse(window.location.origin + '/sales/contract?mode=detail&recordId=A')).toBeUndefined();
    },
  );
  it('offers list search only for a unique visible standard list without a template or entry scope', () => {
    let tree = menus;
    const nav = createWorkbenchRecordNavigation(
      () => tree,
      () => ({}),
    );
    expect(nav.standardList('sales.contract')?.id).toBe('contracts');
    for (const props of [
      { entryParamsJson: '{}' },
      { enabled: false },
      { defaultQueryTemplateId: 'only-one' },
    ]) {
      tree = [{ record: { ...menus[0]!.record, ...props }, children: [] }];
      expect(nav.standardList('sales.contract')).toBeUndefined();
    }
    tree = [...menus, ...menus];
    expect(nav.standardList('sales.contract')).toBeUndefined();
    tree = [{ record: { ...menus[0]!.record, enabled: false }, children: menus }];
    expect(nav.standardList('sales.contract')).toBeUndefined();
    const custom = createWorkbenchRecordNavigation(
      () => menus,
      () => ({ businessModuleRoutes: { 'sales.contract': '/crm/contracts' } }),
    );
    expect(custom.link('sales.contract', 'record')).toBeUndefined();
    expect(custom.standardList('sales.contract')).toBeUndefined();
    expect(custom.parse('/sales/contract?mode=detail&recordId=A')).toBeUndefined();
    expect(nav.link('sales.contract.orders', 'A')).toBeUndefined();
    const override = createWorkbenchRecordNavigation(
      () => [],
      () => ({ dynamicModuleRoutes: { '/crm/orders': 'sales.contract.orders' } }),
    );
    expect(override.parse(override.link('sales.contract.orders', 'A')!)).toEqual({
      moduleAlias: 'sales.contract.orders',
      id: 'A',
    });
  });
});
