-- 0.26.48 机构自治兼容性盘点。列出配置事实，不推断最终有效权限。
BEGIN TRANSACTION ISOLATION LEVEL REPEATABLE READ READ ONLY;

-- 动态实体逐一核对，未声明数据范围的实体也必须分类。列存在不代表归属可靠。
SELECT 'dynamic_model' AS finding, rel.module_alias, rel.relation_alias, rel.relation_role,
       m.schema_name, m.table_name, m.enabled, m.data_scope_enabled,
       EXISTS (SELECT FROM information_schema.columns c
               WHERE c.table_schema = m.schema_name AND c.table_name = m.table_name
                 AND c.column_name = 'auth_organization_id') AS organization_column_visible
FROM public.platform_module_metadata_relation rel
JOIN public.platform_metadata m ON m.id = rel.metadata_id
WHERE NOT rel.deleted AND NOT m.deleted
ORDER BY rel.module_alias, rel.relation_alias;

-- 按实际动作保留共用权限码的差异。默认授权和免动作校验入口也需要机构边界。
SELECT 'action' AS finding, module_alias, entity_alias, action_code,
       coalesce(nullif(permission_action_code, ''), action_code) AS permission_code,
       coalesce(access_mode_override, access_mode) AS access_mode,
       coalesce(action_auth_override, action_auth) AS action_auth,
       coalesce(data_auth_override, data_auth) AS data_auth,
       coalesce(default_grant_policy_override, default_grant_policy) AS default_grant
FROM public.platform_module_action
WHERE enabled AND NOT deleted
ORDER BY module_alias, entity_alias, action_code;

-- 每条分配保留独立路径，按分配租户查任职，按定义租户查动作。保留停用、到期和缺失来源。
WITH bindings AS (
    SELECT b.tenant_id, b.id AS grant_id, b.role_id AS assigned_role_id, b.source,
           b.employee_position_id, p.organization_id, p.enabled AND NOT p.deleted AS position_enabled,
           NULL::varchar AS management_scope_type, NULL::varchar AS management_scope_id,
           b.enabled, b.expires_at, b.shared_assignment
    FROM public.iam_employment_role_grant b
    LEFT JOIN public.iam_employee_position p ON p.id = b.employee_position_id AND p.tenant_id = b.tenant_id
    WHERE NOT b.deleted
    UNION ALL
    SELECT tenant_id, id, role_id, 'account', NULL, NULL, NULL, management_scope_type,
           management_scope_id, enabled, expires_at, NULL::boolean
    FROM public.iam_account_role_grant WHERE NOT deleted
), paths AS (
    SELECT b.*, g.enabled AS assigned_role_enabled, btrim(member_id) AS role_id
    FROM bindings b
    LEFT JOIN public.iam_role g ON g.id = b.assigned_role_id AND NOT g.deleted
    LEFT JOIN LATERAL unnest(CASE WHEN g.role_kind = 'group' THEN string_to_array(g.member_role_ids, ',')
                                  ELSE ARRAY[b.assigned_role_id] END) members(member_id) ON true
)
SELECT 'assignment' AS finding, p.*, r.owner_scope_type, r.owner_scope_id, r.share_policy,
       r.enabled AS role_enabled, a.module_alias, a.action_code AS permission_code, a.enabled AS action_enabled,
       a.tenant_scope_policy, a.data_scope_policy,
       CASE WHEN a.data_scope_policy = 'roleDefault' THEN
           CASE WHEN a.action_code IN ('view','query','tree','reference','export','recycleBinQuery')
                     THEN r.default_read_scope
                WHEN a.action_code IN ('update','enable','disable','sort','contentEdit','contentConfirm')
                     THEN r.default_update_scope
                WHEN a.action_code IN ('delete','batchDelete') THEN r.default_delete_scope END
           ELSE a.data_scope_policy END AS configured_scope
FROM paths p
LEFT JOIN public.iam_role r ON r.id = p.role_id AND NOT r.deleted
LEFT JOIN public.iam_role_action a ON a.role_id = r.id AND a.tenant_id IS NOT DISTINCT FROM r.tenant_id AND NOT a.deleted
ORDER BY p.tenant_id, p.grant_id, p.role_id, a.module_alias, a.action_code;
COMMIT;
