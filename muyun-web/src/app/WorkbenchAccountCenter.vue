<script setup lang="ts">
import { computed, nextTick, onBeforeUnmount, ref, shallowRef, watch } from 'vue';
import {
  createAuthClient,
  createExternalLoginClient,
  createPersonalAccessTokenClient,
  normalizeError,
  userFacingErrorMessage,
  useLanguageContext,
  userPreferences,
  withHttpHeaders,
  type HttpClient,
} from '@muyun/web-core';
import { presentPlatformError, presentPlatformSuccess } from '@muyun/platform-components';
import { uiThemeSkinById, uiThemeSkins, defaultUiThemeSkinId, type UiThemeSkinId } from '@muyun/vue-ui-antdv';
import {
  createWorkbenchAccountMenu,
  type WorkbenchAccountCommand,
  type WorkbenchAccountContext,
  type WorkbenchAccountMenuOptions,
  type WorkbenchAccountCommandGuard,
} from '../platform-workbench/workbenchAccountMenu';
import WorkbenchLanguageSettings from '../platform-workbench/WorkbenchLanguageSettings.vue';
import ChangeOwnPasswordDialog from './ChangeOwnPasswordDialog.vue';
import CurrentUserProfileDialog from './CurrentUserProfileDialog.vue';
import PersonalAccessTokenDialog from './PersonalAccessTokenDialog.vue';
import ThemeSkinPreferencesDialog from './ThemeSkinPreferencesDialog.vue';
import { useCurrentUserProfile } from './useCurrentUserProfile';
import { usePersonalAccessTokenAccess } from './usePersonalAccessTokenAccess';
import {
  themeSkinPreferenceKey,
  restoreCatalogSkinPreference,
  type ThemeSkinPreferenceFailure,
} from './themeSkinPreference';
import {
  attachWorkbenchThemePolicy,
  detachWorkbenchThemePolicy,
  type WorkbenchTheme,
} from './workbenchTheme';
import type { TenantWorkbenchThemePolicy } from '@muyun/web-contracts';

defineOptions({ name: 'WorkbenchAccountCenter', inheritAttrs: false });
const props = withDefaults(
  defineProps<{
    context?: WorkbenchAccountContext;
    menu?: WorkbenchAccountMenuOptions;
    beforeCommand?: WorkbenchAccountCommandGuard;
    skinId?: UiThemeSkinId;
    workbenchTheme?: WorkbenchTheme;
    tenantThemePolicy?: TenantWorkbenchThemePolicy;
    tenantThemeUnavailable?: boolean;
  }>(),
  { tenantThemeUnavailable: undefined },
);
const emit = defineEmits<{
  userCommand: [key: string];
  logout: [reason: 'requested' | 'passwordChanged'];
  'update:skinId': [skinId: UiThemeSkinId];
}>();
const language = useLanguageContext();
// Transport is captured at invocation; the session token is supplied by the platform client.
const http: HttpClient = {
  request: (request) => {
    if (!props.context) return Promise.reject(new Error('Account context is unavailable'));
    return props.context.http.request(request);
  },
};
const auth = createAuthClient(http);
const external = createExternalLoginClient(http);
const tokens = createPersonalAccessTokenClient(http);
const profileHttp = computed(() => {
  const context = props.context;
  return context?.token
    ? withHttpHeaders(context.http, { Authorization: `Bearer ${context.token}` })
    : undefined;
});
const token = () => props.context?.token;
const policyPending = ref(false);
watch([token, () => props.tenantThemePolicy], ([next, policy], [previous, oldPolicy]) => {
  if (policy !== oldPolicy || !policy) policyPending.value = false;
  else if (next !== previous) policyPending.value = true;
});
const themeUnavailable = computed(() => props.tenantThemeUnavailable ?? policyPending.value);
const identity = () => {
  const user = props.context?.currentUser;
  return JSON.stringify([token(), user?.userId, user?.tenantId, user?.organizationId, user?.system]);
};
const preferenceIdentity = computed(() =>
  props.context?.currentUser && token() && props.context.preferencePersistence !== 'local'
    ? identity()
    : undefined,
);
const profile = useCurrentUserProfile({
  currentUser: () => props.context?.currentUser,
  token,
  scopeKey: () => props.context?.http,
  client: auth,
});
const accountScope = computed<{ http?: HttpClient; identity: string }>((previous) => {
  const http = props.context?.http;
  const owner = identity();
  // Inline host props may be recreated on navigation without changing the account.
  return previous && previous.http === http && previous.identity === owner
    ? previous
    : { http, identity: owner };
});
const access = usePersonalAccessTokenAccess({
  scopeKey: () => accountScope.value,
  client: tokens,
  sessionToken: () =>
    props.context?.currentUser && !props.menu?.hiddenCommands?.includes('accessTokens') ? token() : undefined,
});
const items = computed(() => {
  if (!props.context) return undefined;
  const commands = createWorkbenchAccountMenu(language, props.menu, access.available.value);
  return themeUnavailable.value ? commands.filter(({ key }) => key !== 'themeSkin') : commands;
});
const active = ref<WorkbenchAccountCommand>();
const mandatoryPasswordRecovery = ref(false);
const accountBusy = ref(false);
const pendingTheme = shallowRef<{ id: string; rollback: () => void }>();
const busy = computed(() => accountBusy.value || !!pendingTheme.value);
const loading = ref(false);
const error = ref<() => string>();
const currentPassword = ref('');
const newPassword = ref('');
const confirmPassword = ref('');
const legacySkinId = ref(
  uiThemeSkinById(props.skinId ?? userPreferences.get(themeSkinPreferenceKey, defaultUiThemeSkinId)).id,
);
const selectedSkinId = computed(() => props.workbenchTheme?.activeSkin.id ?? legacySkinId.value);
const themeFailure = ref<ThemeSkinPreferenceFailure>();
let epoch = 0;
let commandRevision = 0;
let profileLoadRevision = 0;
let themeRevision = 0;
let accountThemePreference: unknown;
const themeOwner = Symbol('workbench account theme');
watch(
  () => props.skinId,
  (id) => {
    if (id) legacySkinId.value = uiThemeSkinById(id).id;
  },
);
function clearPassword() {
  currentPassword.value = '';
  newPassword.value = '';
  confirmPassword.value = '';
}
function reset() {
  ++epoch;
  ++commandRevision;
  active.value = undefined;
  mandatoryPasswordRecovery.value = false;
  accountBusy.value = false;
  loading.value = false;
  error.value = undefined;
  clearPassword();
}
function invalidateThemeSelection(restore = true) {
  ++themeRevision;
  const pending = pendingTheme.value;
  pendingTheme.value = undefined;
  if (restore) pending?.rollback();
  themeFailure.value = undefined;
}
watch(accountScope, reset, { flush: 'sync' });
watch(
  [
    accountScope,
    () => props.context?.preferencePersistence === 'local',
    () => props.workbenchTheme,
    themeUnavailable,
  ],
  ([, , theme], previous) => {
    invalidateThemeSelection(previous?.[2] === theme);
    if (previous?.[2] !== theme) detachWorkbenchThemePolicy(previous?.[2], themeOwner);
    accountThemePreference = undefined;
    applyTenantPolicy();
    if (preferenceIdentity.value && !themeUnavailable.value) void restoreSkin();
  },
  { immediate: true },
);
watch(
  () => props.tenantThemePolicy,
  () => {
    const pending = pendingTheme.value?.id;
    applyTenantPolicy(pending);
    if (pending && selectedSkinId.value !== pending) invalidateThemeSelection();
  },
);
watch(
  active,
  () => {
    ++profileLoadRevision;
    loading.value = false;
  },
  { flush: 'sync' },
);
watch(access.available, (available) => {
  if (!available && active.value === 'accessTokens') close();
});
watch(items, (value) => {
  if (
    active.value &&
    !mandatoryPasswordRecovery.value &&
    value &&
    !value.some((item) => item.key === active.value)
  ) {
    invalidateThemeSelection();
    reset();
  }
});
function close() {
  if (!busy.value) {
    ++commandRevision;
    active.value = undefined;
    mandatoryPasswordRecovery.value = false;
    error.value = undefined;
    clearPassword();
  }
}
function showError(cause: unknown) {
  const failure = normalizeError(cause);
  error.value = () => userFacingErrorMessage(failure, language);
}
function setSkin(id: string, theme: WorkbenchTheme | undefined) {
  if (theme) {
    theme.setSkinId(id);
    return;
  }
  legacySkinId.value = uiThemeSkinById(id).id;
  emit('update:skinId', legacySkinId.value);
}
function effectiveTenantPolicy() {
  return props.context?.currentUser && !themeUnavailable.value ? props.tenantThemePolicy : undefined;
}
function deviceThemePreferenceKey(policy = effectiveTenantPolicy()) {
  const user = props.context?.currentUser;
  return policy && user && props.workbenchTheme?.setTenantPolicy
    ? `${themeSkinPreferenceKey}:${JSON.stringify([user.tenantId ?? null, user.userId])}`
    : themeSkinPreferenceKey;
}
function applyTenantPolicy(pending?: string) {
  const theme = props.workbenchTheme;
  if (!theme?.setTenantPolicy) return;
  const policy = effectiveTenantPolicy();
  const preferred =
    props.context?.preferencePersistence === 'local'
      ? userPreferences.get(deviceThemePreferenceKey(policy), undefined)
      : (accountThemePreference ??
        (policy ? undefined : userPreferences.get(themeSkinPreferenceKey, undefined)));
  attachWorkbenchThemePolicy(theme, themeOwner, policy, pending ?? preferred);
}
async function restoreSkin() {
  const run = ++themeRevision;
  const theme = props.workbenchTheme;
  const resolveSkin = (value: unknown) => (theme ? theme.resolveSkin(value) : uiThemeSkinById(value));
  const fallback = resolveSkin(selectedSkinId.value).id;
  try {
    if (theme?.setTenantPolicy) {
      const preferred = await userPreferences.restore<unknown>(themeSkinPreferenceKey, undefined, {
        persistence: 'backend',
      });
      if (run !== themeRevision) return;
      accountThemePreference = preferred;
      const policy = effectiveTenantPolicy();
      applyTenantPolicy();
      // Unconfigured workbenches share the device preference.
      if (!policy)
        await userPreferences.set(themeSkinPreferenceKey, theme.activeSkin.id, { persistence: 'local' });
      return;
    }
    const id = await restoreCatalogSkinPreference(
      userPreferences,
      fallback,
      () => run === themeRevision,
      (value) => resolveSkin(value).id,
    );
    if (run === themeRevision) setSkin(id, theme);
  } catch {
    // The active theme already supplies the fallback while the account preference is unavailable.
  }
}
async function selectSkin(id: string) {
  if (
    themeUnavailable.value ||
    busy.value ||
    id === selectedSkinId.value ||
    (props.workbenchTheme && !props.workbenchTheme.skins.some((skin) => skin.id === id))
  )
    return;
  const run = ++themeRevision;
  const theme = props.workbenchTheme;
  const previous = selectedSkinId.value;
  themeFailure.value = undefined;
  if (props.context?.preferencePersistence === 'local') {
    void userPreferences.set(deviceThemePreferenceKey(), id, { persistence: 'local' });
    setSkin(id, theme);
    return;
  }

  const rollback = () => {
    if (theme?.setTenantPolicy) {
      applyTenantPolicy();
    } else if ((theme?.activeSkin.id ?? legacySkinId.value) === id) {
      setSkin(previous, theme);
    }
  };
  pendingTheme.value = { id, rollback };
  setSkin(id, theme);
  try {
    if (run !== themeRevision) return;
    await userPreferences.set(themeSkinPreferenceKey, id, { persistence: 'backend' });
    // The device cache supplies the next account's fallback, so only mirror a confirmed selection.
    if (run === themeRevision) {
      accountThemePreference = id;
      if (!effectiveTenantPolicy())
        await userPreferences.set(themeSkinPreferenceKey, id, { persistence: 'local' });
    }
  } catch {
    if (run === themeRevision) {
      rollback();
      themeFailure.value = 'save-failed';
    }
  } finally {
    if (run === themeRevision) pendingTheme.value = undefined;
  }
}
async function select(key: string) {
  if (!props.context) {
    emit('userCommand', key);
    return;
  }
  const item = items.value?.find((item) => item.key === key);
  if (!item || item.disabled || busy.value) return;
  const run = ++commandRevision;
  const owner = identity();
  try {
    if (props.beforeCommand && !(await props.beforeCommand({ key, currentUser: props.context.currentUser })))
      return;
    if (
      run !== commandRevision ||
      owner !== identity() ||
      !items.value?.some((item) => item.key === key && !item.disabled)
    )
      return;
    error.value = undefined;
    themeFailure.value = undefined;
    if (key.includes('.')) {
      emit('userCommand', key);
      return;
    }
    if (key === 'logout') {
      close();
      emit('logout', 'requested');
      return;
    }
    if (key === 'accessTokens') {
      await access.refresh();
      if (run !== commandRevision || owner !== identity() || !access.available.value) return;
    }
    clearPassword();
    mandatoryPasswordRecovery.value = false;
    active.value = key as WorkbenchAccountCommand;
    if (key === 'profile') await loadProfile();
  } catch (cause) {
    if (run === commandRevision && owner === identity()) {
      if (active.value) showError(cause);
      else presentPlatformError(cause, { source: 'workbench-account', phase: 'action' });
    }
  }
}
async function loadProfile() {
  const owner = epoch;
  const run = ++profileLoadRevision;
  const isCurrent = () => owner === epoch && run === profileLoadRevision && active.value === 'profile';
  loading.value = true;
  try {
    await profile.refresh();
  } catch (cause) {
    if (isCurrent()) showError(cause);
  } finally {
    if (isCurrent()) loading.value = false;
  }
}
async function saveProfile(value: { mobile: string; email: string; avatarAssetId?: string }) {
  if (busy.value) return;
  const run = epoch;
  accountBusy.value = true;
  error.value = undefined;
  try {
    if ((await profile.save(value)) && run === epoch) {
      active.value = undefined;
      presentPlatformSuccess(language.t('platform.screen.App.your-profile-has-been-saved', '个人资料已保存'));
    }
  } catch (cause) {
    if (run === epoch) showError(cause);
  } finally {
    if (run === epoch) accountBusy.value = false;
  }
}
function passwordError() {
  if (!currentPassword.value.trim())
    return language.t('platform.screen.App.enter-your-current-password', '请输入当前密码');
  if (!newPassword.value.trim())
    return language.t('platform.screen.App.enter-your-new-password', '请输入新密码');
  if (newPassword.value !== confirmPassword.value)
    return language.t('platform.screen.App.the-new-passwords-do-not-match', '两次输入的新密码不一致');
  if (currentPassword.value === newPassword.value)
    return language.t(
      'platform.screen.App.the-new-password-must-differ-from-the-current',
      '新密码不能与当前密码相同',
    );
}
async function savePassword() {
  if (busy.value) return;
  const validation = passwordError();
  if (validation) {
    error.value = () => validation;
    return;
  }
  const session = token();
  if (!session) {
    error.value = () =>
      language.t('platform.screen.App.your-session-is-no-longer-valid-please-sign', '登录已失效，请重新登录');
    return;
  }
  const run = epoch;
  accountBusy.value = true;
  error.value = undefined;
  try {
    await auth.changeOwnPassword(
      { currentPassword: currentPassword.value, newPassword: newPassword.value },
      session,
    );
    if (run === epoch) {
      active.value = undefined;
      clearPassword();
      emit('logout', 'passwordChanged');
    }
  } catch (cause) {
    if (run === epoch) showError(cause);
  } finally {
    if (run === epoch) accountBusy.value = false;
  }
}
/** Mandatory credential recovery is independent of optional menu visibility and business guards. */
async function requestPasswordChange() {
  await nextTick();
  invalidateThemeSelection();
  reset();
  mandatoryPasswordRecovery.value = true;
  active.value = 'changePassword';
}
onBeforeUnmount(() => {
  invalidateThemeSelection(false);
  detachWorkbenchThemePolicy(props.workbenchTheme, themeOwner);
  reset();
});
defineExpose({ requestPasswordChange });
</script>

<template>
  <slot
    :items="items"
    :select="select"
    :refresh="access.refresh"
    :profile="profile.profile.value"
    :skin-id="legacySkinId"
  />
  <WorkbenchLanguageSettings
    v-if="context"
    :open="active === 'languageSettings'"
    :identity-scope="preferenceIdentity"
    @update:open="!$event && close()"
  />
  <ChangeOwnPasswordDialog
    v-model:current-password="currentPassword"
    v-model:new-password="newPassword"
    v-model:confirm-password="confirmPassword"
    :open="active === 'changePassword'"
    :saving="busy"
    :error="error?.()"
    @close="close"
    @submit="savePassword"
  />
  <CurrentUserProfileDialog
    :open="active === 'profile'"
    :profile="profile.profile.value"
    :loading="loading"
    :saving="busy"
    :error="error?.()"
    :external-login-client="external"
    :http="profileHttp"
    :auth-token="active === 'profile' ? context?.token : undefined"
    @close="close"
    @submit="saveProfile"
  />
  <PersonalAccessTokenDialog
    :open="active === 'accessTokens'"
    :client="tokens"
    :session-token="context?.token"
    @close="close"
  />
  <ThemeSkinPreferencesDialog
    :open="active === 'themeSkin'"
    :skins="workbenchTheme?.skins ?? uiThemeSkins"
    :unavailable-policy="workbenchTheme?.unavailablePolicy"
    :local-only="context?.preferencePersistence === 'local'"
    :active-skin-id="selectedSkinId"
    :saving="busy"
    :failure="themeFailure"
    @close="close"
    @select="selectSkin"
  />
</template>
