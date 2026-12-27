<script setup lang="ts">
import { computed } from 'vue';
import type { RolePermissionExplanation, RolePermissionOverview } from '@muyun/web-contracts';
import { useLanguageContext } from '@muyun/web-core';
import RoleSourceLink from './RoleSourceLink.vue';
import RoleGrantValidity from './RoleGrantValidity.vue';
import { membershipLabels } from './roleMembership';
import { rolePresentation } from './rolePresentation';
const props = defineProps<{
  result: RolePermissionExplanation;
  overview: RolePermissionOverview;
  hasRecord?: boolean;
  tenantId?: string;
}>();
const language = useLanguageContext();
const t = language.t;
const { job } = membershipLabels(language);
const restricted = computed(() => props.result.blockedSources ?? []);
const activeJobs = computed(() => {
  if (!props.result.actionAllowed) return [];
  const ids = new Set(
    props.result.roles
      .filter(
        (row) =>
          row.sourceType === 'employment' &&
          props.result.actionRoleIds.includes(row.roleId) &&
          !restricted.value.some((item) => item.grantId === row.grantId && item.roleId === row.roleId) &&
          props.overview.positions[row.sourceId],
      )
      .map((row) => row.sourceId),
  );
  return Array.from(ids, (id) => job(props.overview.positions[id]!));
});
const sources = computed(
  () =>
    new Map(
      props.result.roles.filter((row) => row.grantId && row.expiresAt).map((row) => [row.grantId!, row]),
    ),
);
// Some actions only check eligibility. When they have no data rules, attach the period to the action source.
function periods(roleId: string) {
  const grants = props.result.roles.filter(
    (row) =>
      row.roleId === roleId &&
      !restricted.value.some((blocked) => blocked.grantId === row.grantId && blocked.roleId === roleId),
  );
  if (
    !grants.some(
      (row) =>
        row.expiresAt &&
        !props.result.scopes.some(
          (item) =>
            item.grantId === row.grantId &&
            item.roleId === roleId &&
            item.actionCode === props.result.actionCode,
        ),
    )
  )
    return [];
  return grants;
}
const { scopeTitle, actionTitle } = rolePresentation(language);
const actionReasons = computed<Record<string, string>>(() => ({
  SYSTEM_USER: t('platform.role.decision.system', '平台管理员身份允许执行'),
  TENANT_ADMIN_GRANTED: t('platform.role.decision.tenant', '租户管理员身份允许执行'),
  ROLE_GRANTED: t('platform.role.decision.role', '通过角色获得此动作'),
  LOGIN_REQUIRED: t('platform.role.decision.login', '登录后即可使用'),
  ACTION_AUTH_DISABLED: t('platform.role.decision.no-auth', '此动作未要求单独授权'),
  ANONYMOUS_ALLOWED: t('platform.role.decision.public', '此动作允许公开访问'),
  ACTION_DEFAULT_GRANT: t('platform.role.decision.default', '通过动作的默认规则获得权限'),
  APPLICATION_NOT_OPENED: t('platform.role.decision.closed', '目标应用未开通或已停用'),
  VIEW_REQUIRED: t('platform.role.decision.view', '导出还需要查看权限，当前账号缺少查看权限'),
  UNPUBLISHED: t('platform.role.decision.unpublished', '模块或动作未发布或不可用'),
  ACTION_DENIED: t('platform.role.decision.denied', '未获得「{action}」权限', {
    action: actionName(props.result.actionCode),
  }),
}));
const records = computed(() => ({
  NOT_REQUESTED: t('platform.role.record.skipped', '未指定记录，仅检查功能和范围规则。'),
  ACTION_DENIED: t('platform.role.record.denied', '未检查记录。'),
  MATCHED: t('platform.role.record.matched', '这条记录在可访问范围内。'),
  OUTSIDE_SCOPE_OR_MISSING: t('platform.role.record.missing', '这条记录不在可访问范围内，或记录不存在。'),
  UNSUPPORTED: t('platform.role.record.unsupported', '此模块或动作不支持按记录诊断。'),
}));
const recordChecked = computed(() =>
  ['MATCHED', 'OUTSIDE_SCOPE_OR_MISSING', 'UNSUPPORTED'].includes(props.result.recordResult),
);
// An action grant alone does not explain why a particular record matched.
const matchedGroups = computed(() => {
  const { actionAllowed, actionCode, recordResult, scopes } = props.result;
  if (!actionAllowed || recordResult !== 'MATCHED') return [];
  const actions = actionCode === 'export' ? ['view', 'export'] : [actionCode];
  return actions.flatMap((code) => {
    const matches = new Map<string, (typeof scopes)[number]>();
    for (const term of scopes) {
      if (term.actionCode !== code || !term.contributes || term.matched !== true || term.issue) continue;
      if (!term.roleId && !term.defaultGrant) continue;
      matches.set(JSON.stringify([term.roleId, term.effective]), term);
    }
    if (!matches.size) return [];
    const title =
      actionCode === 'export'
        ? t('platform.role.action-scope', '{action}范围', { action: actionName(code) })
        : t('platform.role.matched-scope', '命中范围');
    return [{ code, title, terms: [...matches.values()] }];
  });
});
const actionSources = computed(() => {
  const { actionCode, decision, recordResult, actionRoleIds, scopes } = props.result;
  if (
    recordResult === 'MATCHED' &&
    (decision !== 'ROLE_GRANTED' || scopes.some((s) => s.actionCode === actionCode))
  )
    return [];
  return actionRoleIds;
});
function scopeLabel(term: RolePermissionExplanation['scopes'][number]) {
  if (term.effective) return scopeTitle(term.effective);
  if (term.roleId) return;
  switch (term.defaultGrant) {
    case 'OWNER':
      return scopeTitle('owner');
    // Action defaults are cumulative. A match does not identify the individual relationship.
    case 'ASSIGNEE':
      return t('platform.role.default-assignee', '本人归属或负责');
    case 'MEMBER':
      return t('platform.role.default-member', '本人归属、负责或参与');
  }
}
const scopeVerdict = computed(() => {
  const { actionCode, recordResult, scopes } = props.result;
  if (actionCode !== 'export') return '';
  if (recordResult !== 'OUTSIDE_SCOPE_OR_MISSING') return '';
  // A failed check never establishes whether the record exists. Only describe conclusive scope evidence.
  function covered(code: string) {
    const terms = scopes.filter((term) => term.actionCode === code && term.contributes);
    if (terms.some((term) => term.matched === true)) return true;
    if (terms.length && terms.every((term) => term.matched === false)) return false;
  }
  const view = covered('view');
  const exported = covered('export');
  function unusable(code: string) {
    const terms = scopes.filter((term) => term.actionCode === code);
    return terms.length > 0 && terms.every((term) => !term.contributes && !!term.issue);
  }
  if (view && unusable('export'))
    return t('platform.role.export-no-scope', '查看范围已匹配，导出没有可用的数据范围。');
  if (exported && unusable('view'))
    return t('platform.role.view-no-scope', '导出范围已匹配，查看没有可用的数据范围。');
  if (view && exported === false)
    return t('platform.role.export-scope-miss', '查看范围已匹配，导出范围未匹配。');
  if (exported && view === false)
    return t('platform.role.view-scope-miss', '导出范围已匹配，查看范围未匹配。');
  return '';
});
const reason = computed(
  () =>
    actionReasons.value[props.result.decision] ||
    t('platform.role.other-decision', '请核对当前身份和模块配置'),
);
const issues = computed(() => ({
  NO_SCOPE: t('platform.role.issue.none', '没有配置可用的数据范围'),
  ROLE_DEFAULT_UNAVAILABLE: t('platform.role.issue.no-default', '角色默认范围缺失'),
  INVALID_ACCOUNT_SCOPE: t('platform.role.issue.account', '账号角色不能使用此范围'),
  FIELD_OR_IDENTITY_UNAVAILABLE: t('platform.role.issue.fields', '缺少必要的业务字段或身份信息'),
  MANAGEMENT_SCOPE_UNAVAILABLE: t('platform.role.issue.management', '管理范围不可用'),
  ORGANIZATION_UNAVAILABLE: t('platform.role.issue.organization', '无法确定这条授权的有效归属机构'),
  REFERENCE_UNAVAILABLE: t('platform.role.issue.reference', '关联字段或关联权限不可用'),
}));
function roleTitle(id: string) {
  return (
    props.overview.roles.find((r) => r.id === id)?.title ??
    t('platform.role.unavailable-role', '角色已变化，请刷新')
  );
}
function actionName(code: string) {
  const match = props.overview.actions.find(
    (a) => a.actionCode === code && a.moduleAlias === props.result.moduleAlias,
  );
  return match ? actionTitle(match) : code;
}
</script>

<template>
  <section aria-live="polite">
    <div
      class="diagnosis"
      :class="{
        denied: !result.actionAllowed || result.recordResult === 'OUTSIDE_SCOPE_OR_MISSING',
        unsupported: result.recordResult === 'UNSUPPORTED',
      }"
    >
      <strong v-if="recordChecked">{{ scopeVerdict || records[result.recordResult] }}</strong>
      <strong v-else>{{ result.actionAllowed ? t('platform.role.allowed', '功能权限通过') : reason }}</strong>
      <div v-for="group in matchedGroups" :key="group.code" class="matched">
        <span>{{ group.title }}</span>
        <span v-for="(term, index) in group.terms.slice(0, 2)" :key="index">
          <RoleSourceLink
            v-if="term.roleId"
            :role-id="term.roleId"
            :origin="overview.roleOrigins?.[term.roleId]"
            :tenant-id="tenantId"
            :title="roleTitle(term.roleId)"
          />
          <template v-else>{{ t('platform.role.action-default', '动作默认规则') }}</template>
          <template v-if="scopeLabel(term)">{{ ' · ' + scopeLabel(term) }}</template>
        </span>
        <span v-if="group.terms.length > 2">{{
          t('platform.role.more-matches', '另 {count} 项', { count: group.terms.length - 2 })
        }}</span>
      </div>
      <div
        v-if="
          actionSources.length ||
          (result.actionAllowed && (!matchedGroups.length || result.decision !== 'ROLE_GRANTED'))
        "
      >
        <template v-if="result.actionAllowed">{{ reason }}</template>
        <template v-if="actionSources.length">
          <template v-if="result.actionAllowed"> · </template>
          <template v-if="result.decision !== 'ROLE_GRANTED'">
            {{ t('platform.role.grant-from', '授权角色') }} ·
          </template>
          <template v-for="(id, i) in actionSources" :key="id">
            <template v-if="i"> / </template>
            <RoleSourceLink
              :role-id="id"
              :origin="overview.roleOrigins?.[id]"
              :tenant-id="tenantId"
              :title="roleTitle(id)"
            />
            <template v-for="(grant, index) in periods(id)" :key="grant.grantId ?? index">
              <small
                v-if="grant.sourceType === 'employment' && overview.positions[grant.sourceId]"
                class="period"
              >
                {{ job(overview.positions[grant.sourceId]!) }}
              </small>
              <RoleGrantValidity class="period" :terms="grant" show-permanent />
            </template>
          </template>
        </template>
      </div>
      <div v-if="restricted.length && activeJobs.length" class="active-jobs">
        {{ t('platform.organization.active-sources', '生效任职') }} · {{ activeJobs.join('、') }}
      </div>
      <div v-for="row in restricted" :key="row.grantId + row.roleId">
        {{
          t(
            'platform.organization.source-blocked',
            '{source}的「{role}」未生效。{issuer}限制了「{target}」及其下级使用该模块。',
            {
              role: roleTitle(row.roleId),
              source: row.source,
              issuer: row.issuer || t('platform.organization.admin', '租户管理员'),
              target: row.restrictedAt,
            },
          )
        }}
      </div>
      <span v-if="result.decision === 'ACTION_DENIED' && result.actionCode === 'export'">{{
        t('platform.role.export-not-granted', '查看和导出分别授权，请核对这个模块的导出权限。')
      }}</span>
    </div>
    <p v-if="result.recordResult === 'NOT_REQUESTED' && result.actionAllowed">{{ records.NOT_REQUESTED }}</p>
    <p v-else-if="result.recordResult === 'ACTION_DENIED' && hasRecord">{{ records.ACTION_DENIED }}</p>
    <template v-if="result.scopes.length">
      <h3>{{ t('platform.role.evidence', '范围来源') }}</h3>
      <p v-if="result.actionCode === 'export' || result.scopes.length > 1">
        {{
          result.actionCode === 'export'
            ? t(
                'platform.role.export-intersection',
                '查看和导出都要覆盖这条记录。每个动作只需有一条有效来源匹配。',
              )
            : t('platform.role.union', '同一个动作有多个来源时，任一有效来源匹配即可。')
        }}
      </p>
      <div v-for="(s, i) in result.scopes" :key="i" class="evidence">
        <div>
          <strong>{{ actionName(s.actionCode) }} · </strong>
          <RoleSourceLink
            v-if="s.roleId"
            :role-id="s.roleId"
            :origin="overview.roleOrigins?.[s.roleId]"
            :tenant-id="tenantId"
            :title="roleTitle(s.roleId)"
          />
          <strong v-else>{{ t('platform.role.action-default', '动作默认规则') }}</strong>
          <span v-if="s.groupRoleId">
            ·
            <RoleSourceLink
              :role-id="s.groupRoleId"
              :origin="overview.roleOrigins?.[s.groupRoleId]"
              :tenant-id="tenantId"
              :title="
                t('platform.role.via-group', '来自角色组「{name}」', { name: roleTitle(s.groupRoleId) })
              "
            />
          </span>
          <RoleGrantValidity
            v-if="s.grantId && sources.has(s.grantId)"
            class="period"
            :terms="sources.get(s.grantId)"
          />
          <div v-if="s.sourceId && overview.positions[s.sourceId]">
            {{ job(overview.positions[s.sourceId]!) }}
          </div>
        </div>
        <span v-if="scopeLabel(s)">{{
          s.configured === 'roleDefault'
            ? t('platform.role.inherited', '{scope} · 默认', { scope: scopeLabel(s) })
            : scopeLabel(s)
        }}</span>
        <span v-if="s.issue || !s.contributes || typeof s.matched !== 'boolean'">{{
          s.issue
            ? issues[s.issue]
            : s.contributes
              ? t('platform.role.contributes', '参与计算')
              : t('platform.role.no-contribution', '未参与计算')
        }}</span>
        <strong v-if="s.contributes && typeof s.matched === 'boolean'" :class="{ hit: s.matched }">{{
          s.matched ? t('platform.role.hit', '命中记录') : t('platform.role.miss', '未命中记录')
        }}</strong>
      </div>
    </template>
    <p v-else-if="result.actionAllowed">
      {{ t('platform.role.no-evidence', '本次检查没有返回单独的范围规则，不能据此推断可访问全部记录。') }}
    </p>
    <p v-if="result.actionAllowed && result.recordResult !== 'OUTSIDE_SCOPE_OR_MISSING'">
      {{ t('platform.role.diagnosis-help', '仅检查权限。实际操作仍需通过业务校验。') }}
    </p>
  </section>
</template>
<style scoped>
section {
  container: diagnosis / inline-size;
  font-size: 14px;
  line-height: 1.6;
  overflow-wrap: anywhere;
}
.period {
  margin-inline-start: 8px;
}
.diagnosis {
  display: grid;
  gap: 6px;
  background: var(--muyun-selected);
  border-radius: 8px;
  padding: 14px 16px;
}
.matched {
  display: flex;
  flex-wrap: wrap;
  gap: 4px 14px;
  align-items: baseline;
}
.hit {
  color: var(--muyun-primary);
}
.diagnosis > strong {
  color: var(--muyun-theme-soft-text, var(--muyun-primary));
}
.denied > strong {
  color: var(--muyun-danger-soft-text, var(--muyun-text));
}
.unsupported > strong {
  color: inherit;
}
.unsupported {
  background: var(--muyun-page-bg);
  color: var(--muyun-text-muted);
}
.denied {
  background: var(--muyun-danger-bg);
}
h3 {
  font-size: 15px;
  margin: 18px 0 6px;
}
p {
  margin: 6px 0 14px;
  color: var(--muyun-text-muted);
}
.evidence {
  padding: 10px 0;
  display: flex;
  gap: 6px 16px;
  align-items: center;
  flex-wrap: wrap;
  border-top: 1px solid var(--muyun-border);
}
.evidence > div {
  flex: 1 1 190px;
}
@container diagnosis (max-width: 520px) {
  .evidence > div {
    flex-basis: 100%;
  }
}
</style>
