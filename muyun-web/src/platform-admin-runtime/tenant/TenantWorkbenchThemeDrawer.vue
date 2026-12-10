<script setup lang="ts">
import { computed, onBeforeUnmount, ref, shallowRef, useId, watch, watchEffect } from 'vue';
import { confirmAction, UiButton, UiThemeProvider } from '@muyun/vue-ui-antdv';
import {
  actionResultData,
  normalizeError,
  platformErrorCodes,
  useLanguageContext,
  userFacingErrorMessage,
} from '@muyun/web-core';
import type {
  TenantWorkbenchThemePolicy,
  WebActionResultEnvelope,
  WorkbenchThemeColors,
} from '@muyun/web-contracts';
import type { ModulePageDrawerContext } from '@muyun/dynamic-page-runtime';
import { useAuthenticationScope, useCurrentUserContext } from '../currentUserContext';
import { useWorkbenchThemeCatalog } from '../../app/workbenchTheme';
import {
  applyWorkbenchThemeColors,
  isWorkbenchSurfaceTone,
  isWorkbenchThemeColor,
  workbenchSurfaceTones,
} from '../../app/workbenchThemeColors';
import TenantWorkbenchThemePreview from './TenantWorkbenchThemePreview.vue';

interface ThemeSettings {
  version: number;
  policy: TenantWorkbenchThemePolicy | null;
}

const props = defineProps<{ context: ModulePageDrawerContext }>();
const language = useLanguageContext();
const catalog = useWorkbenchThemeCatalog();
const currentUser = useCurrentUserContext();
const authenticationScope = useAuthenticationScope();
const instanceId = useId();
const tenantId = computed(() => String(props.context.record?.id ?? ''));
const tenantSubtitle = computed(() => {
  const { title, alias } = props.context.record ?? {};
  const name = typeof title === 'string' ? title.trim() : '';
  const code = (typeof alias === 'string' && alias.trim()) || tenantId.value;
  return [...new Set([name, code].filter(Boolean))].join(' · ');
});
const endpoint = computed(() => `/iam.tenant/${encodeURIComponent(tenantId.value)}/workbench-theme`);
const settings = shallowRef<ThemeSettings>();
const draft = shallowRef<TenantWorkbenchThemePolicy | null>(null);
const lastCustom = shallowRef<TenantWorkbenchThemePolicy>();
const selectedId = ref<string>();
const loading = ref(false);
const saving = ref(false);
const conflict = ref(false);
const error = shallowRef<ReturnType<typeof normalizeError>>();
const previewScenes = ['workbench', 'list', 'form'] as const;
const previewScene = ref<(typeof previewScenes)[number]>('workbench');
const compareProduct = ref(false);
let requestRevision = 0;

function t(key: string, fallback: string, args?: Record<string, string>) {
  return language.t(`platform.workbench-theme.${key}`, fallback, args);
}

const known = computed(() => new Set(catalog.value.skins.map(({ id }) => id)));
// Product-only skins can use IDs outside the tenant policy's persisted format.
const tenantSkinIds = computed(
  () => new Set([...known.value].filter((id) => /^[A-Za-z0-9][A-Za-z0-9_.-]{0,63}$/.test(id))),
);
const allowedIds = computed(() => new Set(draft.value?.allowedSkinIds ?? []));
const allowedSkinLimit = 64;
const atAllowedSkinLimit = computed(() => allowedIds.value.size >= allowedSkinLimit);
const retired = computed(() => (draft.value?.allowedSkinIds ?? []).filter((id) => !known.value.has(id)));
const enabledKnownCount = computed(() => allowedIds.value.size - retired.value.length);
function policyFingerprint(policy: TenantWorkbenchThemePolicy | null) {
  if (!policy) return '';
  return JSON.stringify([
    policy.defaultSkinId,
    [...policy.allowedSkinIds].sort(),
    Object.keys(policy.overrides ?? {})
      .sort()
      .map((id) => {
        const pair = policy.overrides?.[id];
        return [id, pair?.primary ?? null, pair?.accent ?? null, pair?.surfaceTone ?? null];
      }),
  ]);
}
const dirty = computed(
  () => !!settings.value && policyFingerprint(draft.value) !== policyFingerprint(settings.value.policy),
);
const invalid = computed(
  () =>
    draft.value !== null &&
    (draft.value.allowedSkinIds.some((id) => !tenantSkinIds.value.has(id)) ||
      allowedIds.value.size > allowedSkinLimit ||
      !allowedIds.value.has(draft.value.defaultSkinId) ||
      Object.values(draft.value.overrides ?? {}).some(({ primary, accent }) =>
        [primary, accent].some((color) => color != null && !isWorkbenchThemeColor(color)),
      )),
);
const canSave = computed(
  () => dirty.value && !invalid.value && !loading.value && !saving.value && !conflict.value,
);
const previewSkin = computed(
  () =>
    catalog.value.skins.find(({ id }) => id === selectedId.value) ??
    catalog.value.skins.find(
      ({ id }) => id === (draft.value?.defaultSkinId || catalog.value.defaultSkinId),
    ) ??
    catalog.value.skins[0],
);
const previewColors = computed(() => colorsFor(previewSkin.value.id));
const previewTheme = computed(() => applyWorkbenchThemeColors(previewSkin.value.theme, previewColors.value));
const colorLabels = computed(() => ({
  primary: t('primary', '主题主色'),
  accent: t('accent', '品牌点缀'),
}));
const surfaceLabels = computed(() => ({
  neutral: t('surface-neutral', '中性'),
  warm: t('surface-warm', '暖调'),
  cool: t('surface-cool', '冷调'),
}));
const sceneLabels = computed(() => ({
  workbench: t('scene-workbench', '工作台'),
  list: t('scene-list', '列表'),
  form: t('scene-form', '表单与弹窗'),
}));
const errorMessage = computed(() => error.value && userFacingErrorMessage(error.value, language));

function skinName(skin: (typeof catalog.value.skins)[number]) {
  return skin.titleKey ? language.t(skin.titleKey, skin.title) : skin.title;
}
function colorsFor(id: string) {
  const overrides = draft.value?.overrides;
  return overrides && Object.hasOwn(overrides, id) ? overrides[id] : undefined;
}
function setMode(custom: boolean) {
  if (!custom) {
    lastCustom.value = draft.value ?? undefined;
    draft.value = null;
    return;
  }
  const ids = [...tenantSkinIds.value];
  const productDefault = catalog.value.defaultSkinId;
  const defaultSkinId = tenantSkinIds.value.has(productDefault) ? productDefault : ids[0];
  if (!defaultSkinId) return;
  draft.value = lastCustom.value ?? {
    defaultSkinId,
    allowedSkinIds: ids.length > allowedSkinLimit ? [defaultSkinId] : ids,
    overrides: {},
  };
}
function toggleAllowed(id: string, checked: boolean) {
  if (!draft.value || !tenantSkinIds.value.has(id)) return;
  if (!checked && (draft.value.defaultSkinId === id || enabledKnownCount.value <= 1)) return;
  if (checked && atAllowedSkinLimit.value) return;
  const next = new Set(allowedIds.value);
  if (checked) next.add(id);
  else next.delete(id);
  const overrides = { ...draft.value.overrides };
  if (!checked) delete overrides[id];
  draft.value = { ...draft.value, allowedSkinIds: [...next], overrides };
}
function selectDefault(id: string) {
  if (draft.value && tenantSkinIds.value.has(id) && allowedIds.value.has(id)) {
    draft.value = { ...draft.value, defaultSkinId: id };
  }
}
function removeRetired() {
  if (!draft.value) return;
  const ids = draft.value.allowedSkinIds.filter((id) => known.value.has(id));
  const overrides = Object.fromEntries(
    Object.entries(draft.value.overrides ?? {}).filter(([id]) => ids.includes(id)),
  );
  draft.value = {
    defaultSkinId: ids.includes(draft.value.defaultSkinId) ? draft.value.defaultSkinId : '',
    allowedSkinIds: ids,
    overrides,
  };
}
function updateColors(next: WorkbenchThemeColors) {
  const id = previewSkin.value.id;
  if (!draft.value || !tenantSkinIds.value.has(id) || !allowedIds.value.has(id)) return;
  const overrides = { ...draft.value.overrides };
  if (next.primary || next.accent || next.surfaceTone) overrides[id] = next;
  else delete overrides[id];
  draft.value = { ...draft.value, overrides };
}
function setColor(role: 'primary' | 'accent', event: Event) {
  const value = (event.target as HTMLInputElement).value;
  updateColors({ ...previewColors.value, [role]: value || undefined });
}
function setSurfaceTone(event: Event) {
  const value = (event.target as HTMLSelectElement).value;
  updateColors({ ...previewColors.value, surfaceTone: isWorkbenchSurfaceTone(value) ? value : undefined });
}
function baseColor(role: 'primary' | 'accent') {
  return role === 'primary' ? previewSkin.value.theme.theme.base : previewSkin.value.theme.brandAccent.base;
}
function pickerColor(role: 'primary' | 'accent') {
  const value = previewColors.value?.[role];
  const base = baseColor(role);
  return isWorkbenchThemeColor(value) ? value : isWorkbenchThemeColor(base) ? base : '#000000';
}
function invalidColor(role: 'primary' | 'accent') {
  const value = previewColors.value?.[role];
  return value != null && !isWorkbenchThemeColor(value);
}

function confirmDiscard() {
  if (saving.value) return false;
  if (!dirty.value) return true;
  const title = language.t('platform.screen.useModulePageSession.discard-unsaved-changes', '放弃未保存更改');
  return confirmAction(
    {
      title,
      content: t('discard-message', '未保存的主题更改将丢失。是否继续？'),
      okText: language.t('platform.screen.useModulePageSession.discard-changes', '放弃更改'),
      danger: true,
    },
    language,
  );
}

async function load() {
  if (!tenantId.value || (currentUser && !currentUser.value?.system)) return;
  const run = ++requestRevision;
  loading.value = true;
  error.value = undefined;
  try {
    const response = await props.context.module.http.request<ThemeSettings>({ path: endpoint.value });
    if (run !== requestRevision) return;
    if (!Number.isInteger(response?.version))
      throw new Error(t('invalid-response', '未能读取主题配置的记录版本。'));
    settings.value = response;
    draft.value = response.policy ?? null;
    lastCustom.value = undefined;
    selectedId.value = undefined;
    conflict.value = false;
  } catch (cause) {
    if (run === requestRevision) error.value = normalizeError(cause);
  } finally {
    if (run === requestRevision) loading.value = false;
  }
}
async function reload() {
  if (!loading.value && (await confirmDiscard())) await load();
}
async function save() {
  if (!canSave.value || !settings.value) return;
  const run = ++requestRevision;
  saving.value = true;
  props.context.setCloseBlocked(true);
  error.value = undefined;
  try {
    const response = actionResultData(
      await props.context.module.http.request<ThemeSettings | WebActionResultEnvelope<ThemeSettings>>({
        path: endpoint.value,
        method: 'POST',
        body: { version: settings.value.version, policy: draft.value },
      }),
    );
    if (run !== requestRevision) return;
    settings.value = response;
    draft.value = response.policy ?? null;
    props.context.reload();
  } catch (cause) {
    if (run !== requestRevision) return;
    const failure = normalizeError(cause);
    conflict.value = failure.code === platformErrorCodes.conflictVersion;
    error.value = failure;
  } finally {
    if (run === requestRevision) {
      saving.value = false;
      props.context.setCloseBlocked(false);
    }
  }
  if (run === requestRevision && !error.value) props.context.close();
}

watch(
  () => props.context,
  (context, _, onCleanup) => {
    context.setBeforeClose(confirmDiscard);
    onCleanup(() => context.setBeforeClose(undefined));
  },
  { immediate: true, flush: 'sync' },
);
watch(
  [
    () => props.context,
    tenantId,
    () => authenticationScope?.value,
    () => currentUser?.value?.userId,
    () => currentUser?.value?.tenantId,
    () => currentUser?.value?.system,
  ],
  () => {
    ++requestRevision;
    settings.value = undefined;
    draft.value = null;
    lastCustom.value = undefined;
    selectedId.value = undefined;
    loading.value = false;
    saving.value = false;
    conflict.value = false;
    error.value = undefined;
    props.context.setCloseBlocked(false);
    void load();
  },
  { immediate: true, flush: 'sync' },
);
onBeforeUnmount(() => {
  ++requestRevision;
});
watchEffect(() => {
  props.context.setSubtitle(tenantSubtitle.value || undefined);
  props.context.setOperation({
    actions: [
      {
        key: 'cancel',
        label: language.t('platform.action.cancel', '取消'),
        disabled: saving.value,
        run: () => props.context.close(),
      },
      {
        key: 'save',
        label: language.t('platform.action.save', '保存'),
        emphasis: 'primary',
        disabled: !canSave.value,
        loading: saving.value,
        run: save,
      },
    ],
  });
});
</script>

<template>
  <section
    class="tenant-theme-drawer"
    data-testid="tenant-workbench-theme-drawer"
    :aria-busy="loading || saving"
  >
    <p v-if="loading" class="tenant-theme-notice" role="status">{{ t('loading', '正在读取租户主题…') }}</p>
    <p v-else-if="!tenantId" class="tenant-theme-notice" role="status">
      {{ t('missing-tenant', '未选择租户。') }}
    </p>
    <div v-if="error" class="tenant-theme-notice tenant-theme-error" role="alert">
      <p v-if="conflict && error.code === platformErrorCodes.conflictVersion">
        {{ t('conflict', '租户记录已更新。当前草稿已保留，可重新读取后继续编辑。') }}
      </p>
      <p v-else>{{ errorMessage }}</p>
      <UiButton v-if="conflict || !settings" :disabled="loading || saving" @click="reload">
        {{ t('reload', '重新读取') }}
      </UiButton>
    </div>
    <div v-if="settings" class="tenant-theme-layout">
      <div class="tenant-theme-configuration">
        <fieldset class="tenant-theme-modes" :disabled="loading || saving">
          <legend>{{ t('mode', '设置方式') }}</legend>
          <label>
            <input type="radio" :name="`${instanceId}-mode`" :checked="!draft" @change="setMode(false)" />
            <strong>{{ t('inherit-mode', '沿用产品') }}</strong>
          </label>
          <label>
            <input
              type="radio"
              :name="`${instanceId}-mode`"
              :checked="!!draft"
              :disabled="tenantSkinIds.size === 0"
              @change="setMode(true)"
            />
            <strong>{{ t('custom-mode', '自定义') }}</strong>
          </label>
        </fieldset>
        <p class="tenant-theme-note">
          {{
            draft
              ? t(
                  'configured-help',
                  '配置允许主题及默认主题。可用的个人选色优先，重新进入工作台后应用保存的策略。',
                )
              : t(
                  'inherited-help',
                  '沿用产品的主题目录和默认主题，随产品更新变化。保存后会清除租户的目录设置及配色覆盖。',
                )
          }}
        </p>
        <p v-if="tenantSkinIds.size === 0" class="tenant-theme-note" role="status">
          {{ t('no-tenant-compatible-skins', '当前产品目录没有主题可用于租户配置。') }}
        </p>
        <div v-if="retired.length" class="tenant-theme-notice tenant-theme-warning" role="status">
          <p>{{ t('retired', '以下主题已下架，清理后才能保存：{skins}', { skins: retired.join('、') }) }}</p>
          <UiButton size="small" :disabled="loading || saving" @click="removeRetired">
            {{ t('remove-retired', '清理下架主题') }}
          </UiButton>
        </div>
        <fieldset class="tenant-theme-skin-list" :disabled="loading || saving">
          <legend>{{ draft ? t('allowed', '租户主题') : t('product-catalog', '产品主题') }}</legend>
          <p v-if="draft" class="tenant-theme-note">
            {{ t('default-help', '默认主题必须启用。停用当前默认主题前，请先设定新的默认。') }}
          </p>
          <p v-if="draft && tenantSkinIds.size > allowedSkinLimit" class="tenant-theme-note">
            {{ t('allowed-limit', '最多启用 64 套主题。') }}
          </p>
          <div
            v-for="skin in catalog.skins"
            :key="skin.id"
            class="tenant-theme-skin"
            :class="{ 'tenant-theme-skin--selected': previewSkin.id === skin.id }"
          >
            <button
              type="button"
              class="tenant-theme-skin-button"
              :aria-pressed="previewSkin.id === skin.id"
              @click="selectedId = skin.id"
            >
              <span
                class="tenant-theme-swatch"
                :style="{
                  backgroundColor: applyWorkbenchThemeColors(skin.theme, colorsFor(skin.id)).theme.base,
                }"
              ></span>
              <span>
                <strong>{{ skinName(skin) }}</strong>
                <small
                  >{{ skin.theme.appearance === 'dark' ? t('dark', '暗色') : t('light', '亮色')
                  }}<template v-if="colorsFor(skin.id)">
                    · {{ t('custom-colors', '已改配色') }}</template
                  ></small
                >
              </span>
            </button>
            <div v-if="draft && tenantSkinIds.has(skin.id)" class="tenant-theme-skin-controls">
              <label>
                <input
                  type="checkbox"
                  :checked="allowedIds.has(skin.id)"
                  :disabled="
                    allowedIds.has(skin.id)
                      ? draft.defaultSkinId === skin.id || enabledKnownCount <= 1
                      : atAllowedSkinLimit
                  "
                  :aria-label="t('enable-named', '启用{skin}', { skin: skinName(skin) })"
                  @change="toggleAllowed(skin.id, ($event.target as HTMLInputElement).checked)"
                />
                {{ t('enabled', '启用') }}
              </label>
              <label>
                <input
                  type="radio"
                  :name="`${instanceId}-default`"
                  :checked="draft.defaultSkinId === skin.id"
                  :disabled="!allowedIds.has(skin.id)"
                  :aria-label="t('default-named', '将{skin}设为默认', { skin: skinName(skin) })"
                  @change="selectDefault(skin.id)"
                />
                {{ t('default', '默认') }}
              </label>
            </div>
            <small v-else-if="draft">{{
              t('product-only-skin', '仅用于产品，主题 ID 不符合租户配置要求。')
            }}</small>
            <small v-else-if="skin.id === catalog.defaultSkinId">{{ t('default', '默认') }}</small>
          </div>
          <p v-if="draft && !allowedIds.has(draft.defaultSkinId)" class="tenant-theme-error" role="status">
            {{ t('require-default', '请至少启用一套主题，并设定默认主题。') }}
          </p>
        </fieldset>
        <fieldset
          v-if="draft && tenantSkinIds.has(previewSkin.id) && allowedIds.has(previewSkin.id)"
          class="tenant-theme-colors"
          :disabled="loading || saving"
        >
          <legend>{{ t('palette-of', '{skin}配色', { skin: skinName(previewSkin) }) }}</legend>
          <div v-for="role in ['primary', 'accent'] as const" :key="role">
            <div class="tenant-theme-color">
              <label>
                {{ colorLabels[role] }}
                <input
                  type="text"
                  :value="previewColors?.[role] ?? ''"
                  :placeholder="baseColor(role)"
                  :aria-invalid="invalidColor(role)"
                  :aria-describedby="invalidColor(role) ? `${instanceId}-${role}-error` : undefined"
                  maxlength="7"
                  spellcheck="false"
                  @input="setColor(role, $event)"
                />
              </label>
              <input
                type="color"
                :aria-label="t('color-picker', '选择{color}', { color: colorLabels[role] })"
                :value="pickerColor(role)"
                @input="setColor(role, $event)"
              />
            </div>
            <p
              v-if="invalidColor(role)"
              :id="`${instanceId}-${role}-error`"
              class="tenant-theme-error"
              role="alert"
            >
              {{ t('color-error', '请输入 #RRGGBB 格式的颜色，或留空使用基础配色。') }}
            </p>
          </div>
          <label class="tenant-theme-surface-tone">
            {{ t('surface-tone', '表面色调') }}
            <select :value="previewColors?.surfaceTone ?? ''" @change="setSurfaceTone">
              <option value="">{{ t('surface-product', '沿用产品配色') }}</option>
              <option v-for="tone in workbenchSurfaceTones" :key="tone" :value="tone">
                {{ surfaceLabels[tone] }}
              </option>
            </select>
          </label>
          <UiButton size="small" :disabled="!previewColors" @click="updateColors({})">
            {{ t('restore-colors', '恢复基础配色') }}
          </UiButton>
        </fieldset>
      </div>

      <aside class="tenant-theme-preview-column">
        <h3>{{ t('preview', '局部预览') }}</h3>
        <p class="tenant-theme-note">{{ skinName(previewSkin) }}</p>
        <fieldset class="tenant-theme-preview-scenes">
          <legend class="tenant-theme-visually-hidden">{{ t('preview-scene', '预览场景') }}</legend>
          <label v-for="scene in previewScenes" :key="scene">
            <input v-model="previewScene" type="radio" :name="`${instanceId}-scene`" :value="scene" />
            <span>{{ sceneLabels[scene] }}</span>
          </label>
        </fieldset>
        <label v-if="previewColors" class="tenant-theme-preview-compare">
          <input v-model="compareProduct" type="checkbox" />
          {{ t('compare-product', '对照产品配色') }}
        </label>
        <div v-if="compareProduct && previewColors" class="tenant-theme-preview-sample">
          <h4>{{ t('original-preview', '产品原配色') }}</h4>
          <UiThemeProvider :theme="previewSkin.theme">
            <div data-testid="tenant-workbench-theme-product-preview">
              <TenantWorkbenchThemePreview :scenario="previewScene" />
            </div>
          </UiThemeProvider>
        </div>
        <div class="tenant-theme-preview-sample">
          <h4 v-if="compareProduct && previewColors">{{ t('draft-preview', '当前草稿') }}</h4>
          <UiThemeProvider :theme="previewTheme">
            <div data-testid="tenant-workbench-theme-preview">
              <TenantWorkbenchThemePreview :scenario="previewScene" />
            </div>
          </UiThemeProvider>
        </div>
      </aside>
    </div>
  </section>
</template>

<style scoped>
.tenant-theme-drawer {
  container: tenant-theme / inline-size;
  display: grid;
  gap: 12px;
}
.tenant-theme-layout {
  display: grid;
  grid-template-columns: minmax(0, 1fr) minmax(0, 0.95fr);
  gap: 24px;
  align-items: start;
}
.tenant-theme-configuration {
  display: grid;
  gap: 14px;
  min-width: 0;
}
.tenant-theme-configuration fieldset {
  display: grid;
  grid-template-columns: minmax(0, 1fr);
  min-width: 0;
  gap: 6px;
  margin: 0;
  padding: 0;
  border: 0;
}
.tenant-theme-configuration legend,
.tenant-theme-preview-column h3 {
  margin: 0 0 6px;
  color: var(--muyun-support-text);
  font-weight: 700;
  font-size: 16px;
}
.tenant-theme-configuration .tenant-theme-modes {
  grid-template-columns: repeat(2, minmax(0, 1fr));
  gap: 8px;
}
.tenant-theme-modes label {
  display: flex;
  gap: 8px;
  padding: 8px 10px;
  border: 1px solid var(--muyun-support-border);
  border-radius: 4px;
  background: var(--muyun-support-surface);
}
.tenant-theme-modes label:has(input:checked) {
  color: var(--muyun-theme-soft-text);
  background: var(--muyun-theme-soft);
  border-color: var(--muyun-theme-border);
}
.tenant-theme-note {
  margin: 0;
  color: var(--muyun-support-text-muted);
}
.tenant-theme-notice {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  justify-content: space-between;
  gap: 6px;
  margin: 0;
  border-radius: 4px;
  padding: 8px 10px;
  background: var(--muyun-support-canvas);
}
.tenant-theme-notice p,
.tenant-theme-error {
  margin: 0;
}
.tenant-theme-notice.tenant-theme-error {
  background: var(--muyun-danger-soft);
}
.tenant-theme-error {
  color: var(--muyun-danger-soft-text);
}
.tenant-theme-warning {
  color: var(--muyun-warning-soft-text);
  background: var(--muyun-warning-soft);
}
.tenant-theme-skin {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  justify-content: space-between;
  gap: 5px 8px;
  padding: 4px 8px;
  border: 1px solid var(--muyun-support-border);
  border-radius: 4px;
}
.tenant-theme-skin--selected {
  border-color: var(--muyun-theme-base);
  background: var(--muyun-theme-soft);
}
.tenant-theme-skin-button {
  display: flex;
  align-items: center;
  min-width: 115px;
  gap: 8px;
  border: 0;
  border-radius: 4px;
  padding: 2px 4px;
  background: transparent;
  color: var(--muyun-support-text);
  text-align: start;
  cursor: pointer;
}
.tenant-theme-skin-button small {
  display: block;
  color: var(--muyun-support-text-muted);
}
.tenant-theme-swatch {
  width: 24px;
  height: 24px;
  border-radius: 4px;
}
.tenant-theme-skin-controls {
  display: flex;
  gap: 10px;
}
.tenant-theme-skin-controls label {
  display: flex;
  align-items: center;
  gap: 4px;
}
.tenant-theme-skin-controls input,
.tenant-theme-modes input {
  margin: 0;
  accent-color: var(--muyun-theme-base);
}
.tenant-theme-drawer :is(input, button):focus-visible {
  outline: 2px solid var(--muyun-theme-base);
  outline-offset: 2px;
}
.tenant-theme-colors :deep(button) {
  justify-self: start;
}
.tenant-theme-color {
  display: flex;
  align-items: end;
  gap: 8px;
}
.tenant-theme-color label {
  display: grid;
  gap: 2px;
  flex: 1;
  min-width: 0;
}
.tenant-theme-color input {
  width: 100%;
  height: 30px;
  padding: 4px 8px;
  border: 1px solid var(--muyun-support-border);
  border-radius: 4px;
  background: var(--muyun-support-surface);
  color: var(--muyun-support-text);
}
.tenant-theme-color input[type='color'] {
  width: 38px;
  padding: 2px 4px;
}
.tenant-theme-color input[aria-invalid='true'] {
  border-color: var(--muyun-danger-base);
}
.tenant-theme-preview-column > p {
  margin-bottom: 10px;
}
.tenant-theme-surface-tone {
  display: grid;
  gap: 4px;
}
.tenant-theme-surface-tone select {
  width: 100%;
  min-height: var(--muyun-control-height, 30px);
  padding: 0 8px;
  border: 1px solid var(--muyun-support-border);
  border-radius: 4px;
  background: var(--muyun-support-surface);
  color: var(--muyun-support-text);
}
.tenant-theme-surface-tone select:focus-visible,
.tenant-theme-preview-scenes input:focus-visible + span {
  outline: 2px solid var(--muyun-theme-base);
  outline-offset: 2px;
}
.tenant-theme-preview-scenes {
  display: flex;
  flex-wrap: wrap;
  gap: 4px;
  padding: 0;
  margin: 0 0 8px;
  border: 0;
}
.tenant-theme-visually-hidden {
  position: absolute;
  width: 1px;
  height: 1px;
  overflow: hidden;
  clip-path: inset(50%);
}
.tenant-theme-preview-scenes label {
  position: relative;
}
.tenant-theme-preview-scenes input {
  position: absolute;
  inset: 0;
  width: 100%;
  height: 100%;
  margin: 0;
  opacity: 0;
  cursor: pointer;
}
.tenant-theme-preview-scenes span {
  display: block;
  padding: 4px 8px;
  border: 1px solid var(--muyun-support-border);
  border-radius: 4px;
  cursor: pointer;
}
.tenant-theme-preview-scenes input:checked + span {
  background: var(--muyun-theme-soft);
  color: var(--muyun-theme-soft-text);
  border-color: var(--muyun-theme-border);
}
.tenant-theme-preview-compare {
  display: flex;
  align-items: center;
  gap: 6px;
  margin-bottom: 8px;
}
.tenant-theme-preview-sample + .tenant-theme-preview-sample {
  margin-top: 10px;
}
.tenant-theme-preview-sample h4 {
  margin: 0 0 4px;
  color: var(--muyun-support-text-body);
}
@container tenant-theme (width < 700px) {
  .tenant-theme-layout {
    grid-template-columns: minmax(0, 1fr);
    gap: 16px;
  }
}
</style>
