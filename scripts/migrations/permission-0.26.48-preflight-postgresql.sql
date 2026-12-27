-- 在 0.26.47 的完整 PostgreSQL 库上盘点，包含停用和软删行。结果判读见 PERMISSION_CALIBRATION.md。
-- 只读、同一快照。此脚本不执行迁移，不以进程退出码表示可以切换版本。
BEGIN TRANSACTION ISOLATION LEVEL REPEATABLE READ READ ONLY;

-- 旧枚举即使停用，读取历史记录时仍可能无法解析。
SELECT 'unsupported_role' AS finding, tenant_id, id AS role_id, role_kind, system_purpose, enabled, deleted
FROM public.iam_role
WHERE role_kind NOT IN ('standard', 'group') OR role_kind IS NULL
ORDER BY tenant_id, id;

SELECT 'unsupported_scope' AS finding, tenant_id, role_id, module_alias, action_code, data_scope_policy, enabled, deleted
FROM public.iam_role_action
WHERE data_scope_policy NOT IN ('none', 'roleDefault', 'all', 'owner', 'assignee', 'member',
        'organization', 'organizationAndChildren', 'department', 'departmentAndChildren', 'referenceDependency')
ORDER BY tenant_id, role_id, module_alias, action_code;

-- 按权限码合并别名动作。旧目录只能提示风险，仍须对照新版本实际发布的动作。
WITH permissions AS (
    SELECT module_alias, coalesce(nullif(permission_action_code, ''), action_code) AS permission_code,
           bool_or(coalesce(data_auth_override, data_auth, false)) AS uses_scope
    FROM public.platform_module_action
    WHERE enabled AND NOT deleted
    GROUP BY module_alias, coalesce(nullif(permission_action_code, ''), action_code)
)
SELECT 'review_grant' AS finding, r.tenant_id, a.role_id, r.assignment_type, a.module_alias, a.action_code,
       a.data_scope_policy, a.tenant_scope_policy, p.uses_scope, a.enabled, a.deleted
FROM public.iam_role_action a
LEFT JOIN public.iam_role r ON r.id = a.role_id
LEFT JOIN permissions p ON p.module_alias = a.module_alias AND p.permission_code = a.action_code
WHERE r.id IS NULL OR p.permission_code IS NULL OR a.module_alias = 'iam.role'
   OR a.action_code IN ('recycleBinQuery', 'recycleBinRestore', 'recycleBinPurge')
   OR (p.uses_scope AND coalesce(a.data_scope_policy, 'none') = 'none')
ORDER BY r.tenant_id, a.role_id, a.module_alias, a.action_code;

-- 旧版会对未接入数据范围的回收站也发布 data_auth。按新版模型能力核对显式覆盖。
SELECT 'review_recycle_override' AS finding, module_alias, data_auth, data_auth_override, enabled, deleted
FROM public.platform_module_action
WHERE action_code = 'recycleBinQuery' AND data_auth_override IS NOT NULL
ORDER BY module_alias;

-- 同一共享角色在不同租户的绑定上限分别核对。
SELECT 'account_limit' AS finding, tenant_id, role_id, management_scope_type, management_scope_id,
       enabled, deleted, count(*) AS assignments
FROM public.iam_account_role_grant
GROUP BY tenant_id, role_id, management_scope_type, management_scope_id, enabled, deleted
ORDER BY tenant_id, role_id, management_scope_type, management_scope_id;

-- 组不嵌套。按完整 ID 展开，检查停用、删除、缺失、非任职标准角色及跨租户成员。
SELECT 'review_group' AS finding, g.tenant_id, g.id AS group_id, btrim(item) AS member_id,
       m.role_kind, m.enabled, m.deleted
FROM public.iam_role g
CROSS JOIN LATERAL unnest(string_to_array(g.member_role_ids, ',')) AS members(item)
LEFT JOIN public.iam_role m ON m.id = btrim(item)
WHERE g.role_kind = 'group'
  AND (m.id IS NULL OR m.role_kind <> 'standard' OR m.assignment_type <> 'employment' OR NOT m.enabled OR m.deleted
       OR (g.tenant_id IS DISTINCT FROM m.tenant_id AND NOT
           (m.tenant_id IS NULL AND m.owner_scope_type = 'platform' AND m.share_policy = 'platform')))
ORDER BY g.tenant_id, g.id, btrim(item);

-- 旧模板按同一任职和权限码关联，模板本身不授予动作。保留直接和经由组的分配路径。
WITH sources AS (
    SELECT b.tenant_id, b.employee_position_id, b.id AS grant_id, b.role_id AS assigned_role_id,
           b.enabled, b.deleted, b.role_id AS role_id
    FROM public.iam_employment_role_grant b
    UNION ALL
    SELECT b.tenant_id, b.employee_position_id, b.id, b.role_id, b.enabled, b.deleted, btrim(item)
    FROM public.iam_employment_role_grant b
    JOIN public.iam_role g ON g.id = b.role_id AND g.role_kind = 'group'
    CROSS JOIN LATERAL unnest(string_to_array(g.member_role_ids, ',')) AS members(item)
), facts AS (
    SELECT 'template' AS finding, role_id, NULL AS module_alias, action_code, data_scope_policy, enabled, deleted
    FROM public.iam_role_data_grant_action
    UNION ALL
    SELECT 'inherited', role_id, module_alias, action_code, data_scope_policy, enabled, deleted
    FROM public.iam_role_action WHERE data_scope_policy = 'inheritDataGrant'
)
SELECT f.finding, s.tenant_id, s.employee_position_id, s.grant_id, s.assigned_role_id, f.role_id,
       f.module_alias, f.action_code, f.data_scope_policy, s.enabled AS grant_enabled, s.deleted AS grant_deleted,
       f.enabled, f.deleted
FROM facts f LEFT JOIN sources s ON s.role_id = f.role_id
ORDER BY s.tenant_id, s.employee_position_id, f.action_code, f.finding, f.role_id;
COMMIT;
