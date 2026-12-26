import { computed, reactive, shallowRef, watch } from 'vue';
import type {
  EffectiveRoleGrant,
  RoleAssignment,
  RoleAssignmentChange,
  RoleAssignmentType,
  RoleGrantTerms,
} from '@muyun/web-contracts';
import {
  formatPlatformDateTime,
  resolveBrowserTimeZone,
  useLanguageContext,
  usePlatformTimeZoneContext,
} from '@muyun/web-core';
import { showWarningMessage } from '@muyun/vue-ui-antdv';
import { direct, membershipLabels } from './roleMembership';

type GrantPeriod = Pick<RoleAssignment, 'expiresAt' | 'reason' | 'expired'>;
export interface GrantEdit {
  key: string;
  title: string;
  terms: GrantPeriod;
}

function keyOf(roleId: string, subjectId: string) {
  return JSON.stringify([roleId, subjectId]);
}

/** One timer per view. A response can arrive after the deadline, or the browser clock can be fast. */
export function watchGrantDeadlines(
  grants: () => readonly Pick<EffectiveRoleGrant, 'expiresAt'>[],
  refreshActive?: () => void,
) {
  const now = shallowRef(Date.now());
  let retryAfter = 0;
  watch(
    grants,
    (rows, _, cleanup) => {
      const times = rows
        .flatMap((row) => (row.expiresAt ? [Date.parse(row.expiresAt)] : []))
        .filter(Number.isFinite)
        .sort((a, b) => a - b);
      // Switching accounts clears the snapshot. Do not throttle the new account's first recheck.
      if (!times.length) retryAfter = 0;
      let timer: ReturnType<typeof setTimeout>;
      function schedule() {
        const time = Date.now();
        now.value = time;
        let next = times.find((value) => value > time) ?? Infinity;
        if (refreshActive && times.length && times[0]! <= time) {
          next = Math.min(next, Math.max(time, retryAfter));
        }
        if (!Number.isFinite(next)) return;
        timer = setTimeout(
          () => {
            if (refreshActive && Date.now() >= next) {
              retryAfter = Date.now() + 30_000;
              refreshActive();
            }
            schedule();
          },
          Math.min(next - time, 2_147_483_647),
        );
      }
      schedule();
      cleanup(() => clearTimeout(timer));
    },
    { immediate: true },
  );
  return now;
}

export function useRoleGrantDraft(rows: () => RoleAssignment[], type: () => RoleAssignmentType) {
  const language = useLanguageContext();
  const zone = usePlatformTimeZoneContext();
  const t = language.t;
  const originals = computed(
    () =>
      new Map(
        rows()
          .filter((row) => row.type === type() && direct(row))
          .map((row) => [keyOf(row.roleId, row.subject.id), row]),
      ),
  );
  const edits = reactive(new Map<string, RoleGrantTerms>());
  const editing = shallowRef<GrantEdit>();
  const now = watchGrantDeadlines(() => [...rows(), ...edits.values()]);

  function draft(roleId: string, subjectId: string) {
    return edits.get(keyOf(roleId, subjectId));
  }
  function period(roleId: string, subjectId: string) {
    const key = keyOf(roleId, subjectId);
    const terms: GrantPeriod = edits.get(key) ?? originals.value.get(key) ?? {};
    return { ...terms, expired: expired(terms), pending: !originals.value.has(key) };
  }
  function expired(terms: GrantPeriod) {
    return !!terms.expired || (!!terms.expiresAt && Date.parse(terms.expiresAt) <= now.value);
  }
  function edit(roleId: string, subjectId: string, title: string) {
    editing.value = { key: keyOf(roleId, subjectId), title, terms: period(roleId, subjectId) };
  }
  function apply(terms: RoleGrantTerms) {
    if (!editing.value) return;
    const { key } = editing.value;
    const original = originals.value.get(key);
    if (
      (terms.expiresAt || null) === (original?.expiresAt || null) &&
      (terms.reason || null) === (original?.reason || null)
    )
      edits.delete(key);
    else edits.set(key, terms);
    editing.value = undefined;
  }
  function forget(roleId: string, subjectId: string) {
    edits.delete(keyOf(roleId, subjectId));
  }
  function reset() {
    edits.clear();
    editing.value = undefined;
    now.value = Date.now();
  }
  function validate(changes: RoleAssignmentChange[]) {
    const time = Date.now();
    now.value = time;
    if (!changes.some((change) => change.expiresAt && !(Date.parse(change.expiresAt) > time))) return true;
    showWarningMessage(t('platform.role.draft-expired', '草稿中有授权已到期，请调整截止时间后再保存。'));
    return false;
  }
  function review(changes: RoleAssignmentChange[], title: string) {
    const count = changes.filter(
      (row) => row.permanent && originals.value.get(keyOf(row.roleId, row.subjectId))?.expiresAt,
    ).length;
    const hasDates = changes.some(
      (item) => item.expiresAt || originals.value.get(keyOf(item.roleId, item.subjectId))?.expiresAt,
    );
    const content = membershipLabels(language).assignmentImpact(changes);
    return {
      title: hasDates ? [title, zone?.value || resolveBrowserTimeZone()].join(' · ') : title,
      content: count
        ? [content, t('platform.role.become-permanent', '其中 {count} 条改为长期有效', { count })].join(' · ')
        : content,
      expanded: changes.length <= 3 || changes.some((row) => row.updateGrantId || row.expiresAt),
    };
  }
  function describe(instant?: string | null) {
    if (!instant) return t('platform.role.permanent', '长期有效');
    const display = formatPlatformDateTime(instant, { language, timeZone: zone?.value });
    return t('platform.role.until', '至 {time}', {
      time: display.text,
    });
  }
  function details(change: RoleAssignmentChange) {
    const original = originals.value.get(keyOf(change.roleId, change.subjectId));
    if (change.removeGrantId) return original?.expiresAt ? describe(original.expiresAt) : '';
    const current = describe(change.expiresAt);
    const duration =
      change.updateGrantId && (original?.expiresAt || null) !== (change.expiresAt || null)
        ? [describe(original?.expiresAt), current].join(' → ')
        : current;
    const reason = change.reason || (original?.reason ? t('platform.role.clear-reason', '清除事由') : '');
    return [duration, reason].filter(Boolean).join(' · ');
  }
  function verb(change: RoleAssignmentChange) {
    if (change.removeGrantId) return t('platform.role.remove-assignment', '移除');
    if (!change.updateGrantId) return t('platform.role.add-assignment', '添加');
    const previous = originals.value.get(keyOf(change.roleId, change.subjectId));
    return previous && expired(previous)
      ? t('platform.role.renew', '续期')
      : t('platform.role.adjust', '调整');
  }
  return { draft, period, expired, edit, editing, apply, forget, reset, details, verb, validate, review };
}
