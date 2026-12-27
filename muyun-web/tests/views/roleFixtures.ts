import type {
  Role,
  RolePermissionAction,
  RolePermissionWorkspace,
  RoleAssignment,
  RolePermissionOverview,
  RolePermissionExplanation,
} from '@muyun/web-contracts';
import type { HttpClient, HttpRequestOptions } from '@muyun/web-core';

export const roles: Role[] = [
  {
    id: 'sales',
    version: 4,
    roleKind: 'standard',
    title: '销售负责人',
    enabled: true,
    assignmentType: 'employment',
    description: '负责销售商机和合同审批',
  },
  {
    id: 'consultant',
    version: 1,
    roleKind: 'standard',
    title: '销售顾问',
    enabled: true,
    assignmentType: 'employment',
  },
  {
    id: 'auditor',
    version: 3,
    roleKind: 'standard',
    title: '财务审计',
    enabled: true,
    assignmentType: 'account',
  },
  {
    id: 'retired',
    version: 1,
    roleKind: 'standard',
    title: '历史数据整理',
    enabled: false,
    assignmentType: 'account',
  },
  {
    id: 'group',
    version: 1,
    roleKind: 'group',
    title: '华东销售组',
    memberRoleIds: 'sales,consultant',
    enabled: true,
    assignmentType: 'employment',
  },
  {
    id: 'admin',
    version: 1,
    roleKind: 'standard',
    title: '租户管理员',
    enabled: true,
    assignmentType: 'account',
    systemManaged: true,
    systemPurpose: 'tenantAdmin',
  },
];
export function workspace(roleId = 'sales'): RolePermissionWorkspace {
  const role = roles.find((r) => r.id === roleId)!;
  const defaults = {
    read: role.assignmentType === 'account' ? ('owner' as const) : ('department' as const),
    update: 'owner' as const,
    delete: 'owner' as const,
  };
  const modules = [
    '客户管理',
    '销售商机',
    '销售合同',
    '回款记录',
    '客户跟进',
    '产品目录',
    '商品分类',
    '报价单',
    '销售报表',
    '客户联系人',
    '发票管理',
    '费用申请',
  ].map((title, i) => ({
    title,
    moduleAlias: 'sales.m' + i,
    applicationAlias: i > 9 ? 'finance' : 'sales',
    applicationTitle: i > 9 ? '财务管理' : '销售管理',
    parentId: i === 4 ? 'sales.m0' : undefined,
  }));
  function actions(moduleAlias: string, i: number): RolePermissionAction[] {
    const definitions: RolePermissionAction[] = [
      {
        moduleAlias,
        actionCode: 'menu',
        title: '菜单访问',
        titleKey: 'platform.action.menu',
        shortcut: 'read',
      },
      {
        moduleAlias,
        actionCode: 'view',
        title: '查看',
        titleKey: 'platform.action.view',
        dataAuth: true,
        defaultScopeCategory: 'READ',
        shortcut: 'read',
      },
      {
        moduleAlias,
        actionCode: 'create',
        title: '新建',
        titleKey: 'platform.action.create',
        shortcut: 'edit',
      },
      {
        moduleAlias,
        actionCode: 'update',
        title: '编辑',
        titleKey: 'platform.action.update',
        dataAuth: true,
        defaultScopeCategory: 'UPDATE',
        shortcut: 'edit',
      },
      {
        moduleAlias,
        actionCode: 'delete',
        title: '删除',
        titleKey: 'platform.action.delete',
        dataAuth: true,
        defaultScopeCategory: 'DELETE',
        sensitive: true,
      },
      {
        moduleAlias,
        actionCode: 'export',
        title: '导出',
        titleKey: 'platform.action.export',
        dataAuth: true,
        defaultScopeCategory: 'READ',
        sensitive: true,
      },
      { moduleAlias, actionCode: 'reference', title: '引用', dataAuth: true, defaultScopeCategory: 'READ' },
      {
        moduleAlias,
        actionCode: 'approve',
        title: '审核合同',
        dataAuth: true,
        defaultScopeCategory: 'EXPLICIT',
      },
      {
        moduleAlias,
        actionCode: 'managePermissions',
        title: '管理记录权限',
        dataAuth: true,
        defaultScopeCategory: 'EXPLICIT',
        sensitive: true,
      },
    ];
    return definitions
      .filter((a) => i !== 3 || a.actionCode !== 'delete')
      .map((a, j) => {
        const granted = (i < 3 && j < 4) || (i === 4 && j <= 1);
        return {
          ...a,
          permissionActionCode: a.actionCode,
          granted,
          ...(granted && a.dataAuth
            ? { dataScopePolicy: i === 1 && j === 3 ? 'department' : 'roleDefault' }
            : {}),
        };
      });
  }
  if (role.roleKind === 'group')
    return {
      roleId,
      modules,
      version: role.version!,
      memberPermissions: [
        {
          id: 'sales',
          title: '销售负责人',
          roleKind: 'standard',
          defaults,
          actions: actions('sales.m0', 0).filter((a) => a.granted),
        },
      ],
    };
  return {
    roleId,
    version: role.version!,
    defaults,
    modules,
    memberPermissions: [],
    matrix: {
      roleId,
      modules: modules.map((m, i) => ({ moduleAlias: m.moduleAlias, actions: actions(m.moduleAlias, i) })),
    },
    catalog: {
      roleId,
      options: [
        { code: 'roleDefault', title: '使用默认范围', allowedAsDefault: false },
        { code: 'owner', title: '本人归属', allowedAsDefault: true },
        { code: 'department', title: '本部门', allowedAsDefault: true },
        { code: 'all', title: '全部数据', allowedAsDefault: true },
      ],
      crossTenantAllowed: false,
      referenceDependencies: [],
    },
  };
}

export function assignment(extra: Partial<RoleAssignment> = {}): RoleAssignment {
  return {
    roleId: 'sales',
    roleKind: 'standard',
    roleTitle: '销售负责人',
    grantId: 'grant1',
    grantVersion: 0,
    type: 'employment',
    source: 'manual',
    systemManaged: false,
    subject: {
      id: 'pos1',
      employeeId: 'e1',
      userId: 'user1',
      username: 'zsan',
      employeeTitle: '张三',
      departmentTitle: '销售部',
      positionTitle: '客户经理',
      active: true,
    },
    ...extra,
  };
}
export function roleHttp(respond?: (request: HttpRequestOptions) => unknown) {
  const requests: HttpRequestOptions[] = [];
  const http: HttpClient = {
    async request<T>(request: HttpRequestOptions) {
      requests.push(request);
      const custom = respond?.(request);
      if (custom !== undefined) return (await custom) as T;
      const path = request.path;
      if (path.endsWith('/scope-selection/descriptor'))
        return {
          directSelections: [{ label: '当前租户', selectionKey: 'opaque' }],
          navigations: [{ label: '机构', navigationKey: 'org', level: 'ORGANIZATION' }],
        } as T;
      if (path.endsWith('/scope-selection/candidates'))
        return { records: [], pages: 1, pageNum: 1, totalKnown: true } as T;
      if (path.endsWith('/form-defaults'))
        return { ownerScopeType: 'tenant', ownerScopeId: 'tenant1', sharePolicy: 'tenant' } as T;
      if (path === '/iam.role/shared') return [] as T;
      if (path.startsWith('/iam.role/shared/') && path.endsWith('/overview'))
        return { roleId: path.split('/').at(-2), modules: [], memberPermissions: [] } as T;
      if (path === '/iam.role/query')
        return {
          records: roles.map((r) => ({
            ...r,
            tenantId: 'tenant1',
            ownerScopeType: 'tenant',
            sharePolicy: 'tenant',
          })),
          pageNum: 1,
          pageSize: 100,
          total: roles.length,
          pages: 1,
          totalKnown: true,
        } as T;
      if (path.includes('/actions/'))
        return {
          recordId: path.split('/').pop(),
          actions: [
            'update',
            'enable',
            'disable',
            'delete',
            'rolePermissions',
            'accountRoleGrants',
            'employmentRoleGrants',
          ].map((actionCode) => ({ actionCode, available: true })),
        } as T;
      if (path.endsWith('/permissions')) return workspace(path.split('/').at(-2)) as T;
      if (path.includes('dataScopePolicyCatalog')) return workspace().catalog as T;
      if (path === '/iam.permission_query/accounts')
        return {
          records: [
            { id: 'user1', username: 'zsan' },
            { id: 'user2', username: 'lisi' },
          ],
          total: 2,
          pageNum: 1,
          pages: 1,
        } as T;
      if (path.startsWith('/iam.permission_query/overview/')) return overview(path.split('/').at(-1)) as T;
      if (path === '/iam.role/permissions/explain')
        return explanation(request.body as RolePermissionExplanation) as T;
      if (path.endsWith('/employment-members/candidates'))
        return {
          pageNum: 1,
          pages: 1,
          records: [
            {
              id: 'e1',
              title: '张三',
              employeeNo: 'A011',
              positions: [
                assignment().subject,
                { ...assignment().subject, id: 'pos2', positionTitle: '渠道经理' },
              ],
            },
            {
              id: 'e2',
              title: '李四',
              employeeNo: 'B003',
              positions: [
                {
                  id: 'pos3',
                  employeeTitle: '李四',
                  departmentTitle: '销售部',
                  positionTitle: '客户顾问',
                  active: true,
                },
              ],
            },
            { id: 'e3', title: '王五', employeeNo: 'B021', positions: [] },
          ],
        } as T;
      if (path.endsWith('-members/count')) return 3 as T;
      if (path.endsWith('-members'))
        return (
          request.method === 'POST'
            ? 1
            : [
                assignment(),
                assignment({ grantId: 'sync', source: 'directory' }),
                assignment({ grantId: 'gr', groupId: 'group', groupTitle: '华东销售组' }),
              ]
        ) as T;
      if (path.endsWith('/replace')) return 1 as T;
      if (path.includes('/platform.module/'))
        return {
          moduleAlias: 'iam.role',
          capabilities: [],
          actions: [
            'create',
            'explainPermissions',
            'update',
            'enable',
            'disable',
            'delete',
            'rolePermissions',
            'accountRoleGrants',
            'employmentRoleGrants',
          ].map((actionCode) => ({ actionCode, authorized: true })),
        } as T;
      throw new Error('Unexpected request ' + path);
    },
  };
  return { http, requests };
}

export function overview(id = 'user1'): RolePermissionOverview {
  const data = workspace();
  const items = data.matrix!.modules.flatMap((m) => m.actions);
  const grants = items.filter((a) => a.granted);
  return {
    userId: id,
    username: id === 'user1' ? 'zsan' : 'lisi',
    tenantAdministrator: false,
    positions:
      id === 'user1'
        ? { pos1: { organizationTitle: '华东分公司', departmentTitle: '销售部', positionTitle: '客户经理' } }
        : {},
    sources:
      id === 'user1'
        ? [{ sourceId: 'pos1', roleId: 'sales', sourceType: 'employment', groupRoleId: 'group' }]
        : [],
    modules: data.modules,
    actions: items,
    roles:
      id === 'user1'
        ? [
            {
              id: 'sales',
              roleKind: 'standard',
              title: '销售负责人',
              defaults: data.defaults!,
              actions: grants,
            },
            { id: 'group', roleKind: 'group', title: '华东销售组', defaults: {}, actions: [] },
          ]
        : [],
  };
}
export function explanation(request: {
  userId: string;
  moduleAlias: string;
  actionCode: string;
  recordId?: string;
}): RolePermissionExplanation {
  return {
    userId: request.userId,
    moduleAlias: request.moduleAlias,
    actionCode: request.actionCode,
    actionAllowed: true,
    decision: 'ROLE_GRANTED',
    roles: overview().sources,
    actionRoleIds: ['sales'],
    recordResult: request.recordId ? 'MATCHED' : 'NOT_REQUESTED',
    scopes:
      request.actionCode === 'view'
        ? [
            {
              actionCode: 'view',
              roleId: 'sales',
              groupRoleId: 'group',
              sourceId: 'pos1',
              configured: 'roleDefault',
              effective: 'department',
              contributes: true,
              matched: request.recordId ? true : undefined,
            },
          ]
        : [],
  };
}
