<script setup lang="ts">
import { computed, onBeforeUnmount, ref, watch } from 'vue';
import { useLanguageContext, useModuleHttpClient } from '@muyun/web-core';
import { UiButton, UiInput, UiSelect, UiTextArea } from '@muyun/vue-ui-antdv';
import type { ModulePageFormContributionContext } from '@muyun/dynamic-page-runtime';

interface EditorOptions {
  protocols: { type: string; requiresApplicationCredentials: boolean }[];
  identityLocked: boolean;
}

const props = defineProps<{ context: ModulePageFormContributionContext }>();
const http = useModuleHttpClient();
const language = useLanguageContext();
const text = (key: string, fallback: string) => language.t('platform.identity-provider.' + key, fallback);
const settings = ref<EditorOptions>();
const failed = ref(false);
const initialCredentials = ref<string[]>([]);
const credentialFields = ['externalEnterpriseId', 'clientId', 'clientSecretEnvironmentVariable'] as const;
const scopeFields = ['providerType', 'externalEnterpriseId', 'clientId', 'identityNamespace'];
const protocolDraftFields = [...credentialFields, 'identityNamespace', 'configuration'] as const;
const protocolDrafts = new Map<string, (string | undefined)[]>();
const pendingProtocol = ref<string>();
let generation = 0;

function value(field: string) {
  return String(props.context.draft[field] ?? '');
}
function update(field: string, next: unknown) {
  props.context.setField(field, typeof next === 'string' ? next : undefined);
}
function credentialsSnapshot() {
  return ['providerType', ...credentialFields].map((field) => value(field).trim());
}

async function load() {
  const request = ++generation;
  settings.value = undefined;
  failed.value = false;
  try {
    const result = await http.request<EditorOptions>({
      path: '/iam.identity_provider/editor-options',
      query: { providerId: props.context.mode === 'create' ? undefined : value('id') },
    });
    if (request === generation) settings.value = result;
  } catch {
    if (request === generation) failed.value = true;
  }
}

watch(
  () => props.context.formSessionKey,
  () => {
    pendingProtocol.value = undefined;
    protocolDrafts.clear();
    initialCredentials.value = credentialsSnapshot();
    void load();
  },
  { immediate: true },
);
onBeforeUnmount(() => generation++);

const protocol = computed(() => settings.value?.protocols.find(({ type }) => type === value('providerType')));
const weLink = computed(() => protocol.value?.type === 'welink');
const locked = computed(() => settings.value?.identityLocked === true);
const applicationChanges = computed(
  () =>
    props.context.mode === 'create' ||
    ['providerType', 'externalEnterpriseId', 'clientId'].some(
      (field, index) => value(field).trim() !== initialCredentials.value[index],
    ),
);
const credentialsRequired = computed(
  () =>
    protocol.value?.requiresApplicationCredentials &&
    (props.context.mode === 'create' ||
      credentialsSnapshot().some((item, index) => item !== initialCredentials.value[index])),
);
const protocolOptions = computed(
  () =>
    settings.value?.protocols.map(({ type }) => ({
      value: type,
      label: type === 'welink' ? 'WeLink' : type === 'mock' ? text('mock', '模拟协议') : type,
    })) ?? [],
);
const credentialInputs = computed(
  () =>
    [
      {
        key: 'externalEnterpriseId',
        label: text('enterprise', '外部企业标识'),
        placeholder: weLink.value ? text('enterprise-example', 'WeLink 企业 tenantId') : undefined,
        hint: weLink.value
          ? text(
              'enterprise-hint',
              '请在 WeLink 管理后台「设置 → 租户信息」查看企业 ID 和企业标识，并请管理员核对应用所属企业的 tenantId。',
            )
          : undefined,
      },
      {
        key: 'clientId',
        label: text('client', '应用 Client ID'),
        placeholder: weLink.value ? 'client_id' : undefined,
        hint: weLink.value
          ? text('client-hint', '来自 WeLink 开放平台中对应应用的「基本信息」。')
          : undefined,
      },
      {
        key: 'clientSecretEnvironmentVariable',
        label: text('variable', '密钥环境变量名'),
        placeholder: weLink.value ? 'MUYUN_WELINK_CLIENT_SECRET' : 'MUYUN_EXAMPLE_CLIENT_SECRET',
        hint: text('variable-hint', '填写部署时使用的变量名。实际 Client Secret 由部署人员在服务端配置。'),
      },
    ] as const,
);

const configuration = computed<Record<string, string | number | boolean> | undefined>(() => {
  const raw = value('configuration');
  if (!raw.trim()) return {};
  try {
    const parsed: unknown = JSON.parse(raw);
    if (parsed === null) return {};
    if (
      parsed &&
      typeof parsed === 'object' &&
      !Array.isArray(parsed) &&
      Object.values(parsed).every((item) => ['string', 'number', 'boolean'].includes(typeof item))
    ) {
      return parsed as Record<string, string | number | boolean>;
    }
  } catch {
    // Keep the original draft available for correction.
  }
  return undefined;
});
const errors = computed(() => {
  const result: Record<string, string> = {};
  if (settings.value && !protocol.value) {
    result.providerType = text('protocol-required', '请选择当前平台已安装的协议。');
  }
  if (props.context.mode === 'create' && !/^[a-z][a-z0-9_]{0,47}$/.test(value('id').trim())) {
    result.id = text('code-invalid', '使用小写字母开头，最多 48 个小写字母、数字或下划线。');
  }
  if (!value('title').trim()) result.title = text('title-required', '请填写身份源名称。');
  if (credentialsRequired.value) {
    for (const { key } of credentialInputs.value) {
      if (!value(key).trim()) result[key] = text('field-required', '请填写此项。');
    }
  }
  if (value('externalEnterpriseId').trim().length > 128) {
    result.externalEnterpriseId = text('enterprise-length', '外部企业标识最多 128 个字符。');
  }
  if (value('clientId').trim().length > 256) {
    result.clientId = text('client-length', 'Client ID 最多 256 个字符。');
  }
  const variable = value('clientSecretEnvironmentVariable').trim();
  if (variable && (variable.length > 128 || !/^MUYUN_[A-Z0-9_]+_CLIENT_SECRET$/.test(variable))) {
    result.clientSecretEnvironmentVariable = text(
      'variable-invalid',
      '请填写符合 MUYUN_*_CLIENT_SECRET 格式的变量名。',
    );
  }
  if ((!weLink.value || !applicationChanges.value) && value('identityNamespace').trim().length > 128) {
    result.identityNamespace = text('namespace-length', '身份命名空间最多 128 个字符。');
  }
  const interval = configuration.value?.minRequestIntervalMillis;
  const rootMarkers = configuration.value?.rootParentCodes;
  if (!configuration.value)
    result.configuration = weLink.value
      ? text('invalid-welink-configuration', '已有 WeLink 配置无法读取，请联系平台维护人员核对。')
      : text('invalid-json', '请填写由字符串键和值组成的 JSON 对象。');
  else if (
    weLink.value &&
    interval != null &&
    (!/^[+-]?[0-9]+$/.test(String(interval)) || Number(interval) < 0 || Number(interval) > 60000)
  ) {
    result.minRequestIntervalMillis = text('invalid-interval', '请求最小间隔应为 0 到 60000 之间的整数。');
  }
  if (weLink.value && rootMarkers != null && String(rootMarkers)) {
    const markers = String(rootMarkers)
      .split(',')
      .map((marker) => marker.trim());
    if (markers.includes('') || new Set(markers).size !== markers.length) {
      result.rootParentCodes = text(
        'invalid-root-markers',
        '多个根父标记请用英文逗号分隔，每项须非空且唯一。',
      );
    }
  }
  return result;
});
const advancedInvalid = computed(() =>
  ['identityNamespace', 'configuration', 'rootParentCodes', 'minRequestIntervalMillis'].some(
    (field) => !!errors.value[field],
  ),
);
watch(
  [errors, settings, pendingProtocol, () => props.context.formSessionKey],
  ([next]) => {
    props.context.reportValidity({
      valid: !!settings.value && !pendingProtocol.value && Object.keys(next).length === 0,
      errors: next,
    });
  },
  { immediate: true },
);

function readOnly(field: string) {
  return (
    props.context.mode === 'view' ||
    !settings.value ||
    (locked.value && scopeFields.includes(field)) ||
    props.context.fields.find((item) => item.fieldName === field)?.readOnly === true
  );
}

function changeProtocol(next: unknown) {
  if (typeof next !== 'string' || readOnly('providerType')) return;
  const current = value('providerType');
  if (current && next !== current) {
    pendingProtocol.value = next;
    return;
  }
  pendingProtocol.value = undefined;
  update('providerType', next);
}

function confirmProtocolChange() {
  const next = pendingProtocol.value;
  if (!next || readOnly('providerType')) return;
  const current = value('providerType');
  protocolDrafts.set(
    current,
    protocolDraftFields.map((field) => value(field) || undefined),
  );
  const restored = protocolDrafts.get(next);
  protocolDraftFields.forEach((field, index) => {
    if (!readOnly(field)) update(field, restored?.[index]);
  });
  update('providerType', next);
  pendingProtocol.value = undefined;
}
function updateSetting(key: string, next: unknown) {
  if (!configuration.value || readOnly('configuration')) return;
  const updated = { ...configuration.value };
  const content = typeof next === 'string' ? next : '';
  if (content.trim()) updated[key] = content;
  else delete updated[key];
  update('configuration', Object.keys(updated).length ? JSON.stringify(updated) : undefined);
}
</script>

<template>
  <div class="identity-provider-fields">
    <div class="field protocol">
      <span>{{ text('protocol', '协议类型') }} <b>*</b></span>
      <UiInput
        v-if="locked"
        :value="
          protocolOptions.find((option) => option.value === value('providerType'))?.label ||
          value('providerType')
        "
        :aria-label="text('protocol', '协议类型')"
        disabled
      />
      <UiSelect
        v-if="!locked"
        :value="protocol ? value('providerType') : undefined"
        :options="protocolOptions"
        :aria-label="text('protocol', '协议类型')"
        :aria-invalid="!!errors.providerType"
        :placeholder="text('select-protocol', '请选择协议')"
        :loading="!settings && !failed"
        :allow-clear="false"
        :disabled="readOnly('providerType')"
        @update:value="changeProtocol"
      />
      <small v-if="settings && value('providerType') && !protocol" class="error">
        {{ text('protocol-unavailable', '此记录原有的协议当前未安装。') }}
      </small>
      <small v-if="settings && !protocolOptions.length">{{
        text('no-protocols', '当前部署没有可用的外部身份协议。')
      }}</small>
      <small v-else-if="errors.providerType && !value('providerType')" class="error">{{
        errors.providerType
      }}</small>
    </div>
    <p v-if="failed" role="alert">
      {{ text('options-failed', '协议清单加载失败。') }}
      <UiButton @click="load">{{ text('retry', '重试') }}</UiButton>
    </p>
    <p v-else-if="locked">
      {{ text('locked', '此身份源已有绑定。协议类型、外部企业标识、Client ID 和身份命名空间已锁定。') }}
    </p>
    <div v-if="pendingProtocol" class="switch-protocol" role="group" :aria-label="text('switch', '切换协议')">
      <strong>{{ protocolOptions.find((option) => option.value === pendingProtocol)?.label }}</strong>
      <p>
        {{
          text(
            'switch-confirmation',
            '切换后只保存新协议的配置和应用凭据。本次编辑中切回原协议，可以恢复原草稿。',
          )
        }}
      </p>
      <div class="switch-actions">
        <UiButton @click="confirmProtocolChange">{{ text('switch-confirm', '确认切换') }}</UiButton>
        <UiButton @click="pendingProtocol = undefined">{{ text('switch-cancel', '取消切换') }}</UiButton>
      </div>
    </div>
    <div class="grid">
      <div class="field">
        <span>{{ text('title', '身份源名称') }} <b>*</b></span>
        <UiInput
          :value="value('title')"
          :aria-label="text('title', '身份源名称')"
          :aria-invalid="!!errors.title"
          :placeholder="weLink ? 'WeLink' : undefined"
          :disabled="readOnly('title')"
          @update:value="update('title', $event)"
        />
        <small v-if="errors.title" class="error">{{ errors.title }}</small>
        <small>{{ text('title-hint', '用户会在登录和绑定入口看到这个名称。') }}</small>
      </div>
      <div class="field">
        <span>{{ text('code', '身份源编码') }} <b>*</b></span>
        <UiInput
          :value="value('id')"
          :aria-label="text('code', '身份源编码')"
          :aria-invalid="!!errors.id"
          :placeholder="weLink ? 'welink' : undefined"
          :disabled="props.context.mode !== 'create' || readOnly('id')"
          @update:value="update('id', $event)"
        />
        <small v-if="errors.id" class="error">{{ errors.id }}</small>
        <small>{{
          text('code-hint', '平台内唯一，保存后固定。请用小写字母开头，可包含数字或下划线。')
        }}</small>
      </div>
    </div>
    <section v-if="protocol" class="credentials">
      <h3>{{ weLink ? text('welink-app', 'WeLink 企业与应用') : text('app', '企业与应用') }}</h3>
      <p v-if="weLink && props.context.mode === 'edit' && applicationChanges" class="application-change">
        {{ text('application-change', '保存后，平台会按当前 Client ID 分配身份命名空间。') }}
      </p>
      <div class="grid">
        <div
          v-for="field in credentialInputs"
          :key="field.key"
          class="field"
          :class="{ wide: field.key === 'clientSecretEnvironmentVariable' }"
        >
          <span>{{ field.label }} <b v-if="credentialsRequired">*</b></span>
          <UiInput
            :value="value(field.key)"
            :aria-label="field.label"
            :aria-invalid="!!errors[field.key]"
            :placeholder="field.placeholder"
            :disabled="readOnly(field.key)"
            @update:value="update(field.key, $event)"
          />
          <small v-if="field.hint">{{ field.hint }}</small>
          <small v-if="errors[field.key]" class="error">{{ errors[field.key] }}</small>
        </div>
      </div>
      <small
        v-if="
          protocol.requiresApplicationCredentials &&
          !credentialsRequired &&
          credentialInputs.some(({ key }) => !value(key).trim())
        "
        >{{ text('existing-credentials', '此记录尚未配齐应用凭据。修改任一凭据时，请一并补齐。') }}</small
      >
    </section>
    <details v-if="protocol" :open="advancedInvalid || undefined">
      <summary>
        {{ text('advanced', '高级配置') }} <small>{{ text('advanced-hint', '按需覆盖默认值') }}</small>
        <small v-if="advancedInvalid" class="error">{{ text('advanced-invalid', '请检查以下配置') }}</small>
      </summary>
      <div class="grid advanced">
        <div class="field wide">
          <span>{{ text('namespace', '身份命名空间') }}</span>
          <UiInput
            v-if="!weLink || !applicationChanges"
            :value="value('identityNamespace') || (weLink ? value('id') : '')"
            :aria-label="text('namespace', '身份命名空间')"
            :aria-invalid="!!errors.identityNamespace"
            :disabled="weLink || readOnly('identityNamespace')"
            @update:value="update('identityNamespace', $event)"
          />
          <small v-if="errors.identityNamespace" class="error">{{ errors.identityNamespace }}</small>
          <small v-else>{{
            weLink
              ? text(
                  'namespace-welink',
                  '命名空间区分不同应用的外部用户标识。新建或更换应用时由平台按 Client ID 生成。',
                )
              : text('namespace-default', '命名空间区分外部用户标识的归属范围。留空时使用身份源编码。')
          }}</small>
        </div>
        <template v-if="weLink && configuration">
          <div class="field">
            <span>{{ text('root-marker', '根节点父标记') }}</span>
            <UiInput
              :value="
                configuration.rootParentCodes == null ? undefined : String(configuration.rootParentCodes)
              "
              :aria-label="text('root-marker', '根节点父标记')"
              :aria-invalid="!!errors.rootParentCodes"
              :placeholder="text('root-default', '默认留空')"
              :disabled="readOnly('configuration')"
              @update:value="updateSetting('rootParentCodes', $event)"
            />
            <small v-if="errors.rootParentCodes" class="error">{{ errors.rootParentCodes }}</small>
            <small>{{
              text(
                'root-hint',
                '用于识别外部目录的根节点。例如企业根的 parentCode 确认为 -1 时，填 -1。租户各自设置同步范围。',
              )
            }}</small>
          </div>
          <div class="field">
            <span>{{ text('interval', '请求最小间隔（毫秒）') }}</span>
            <UiInput
              :value="
                configuration.minRequestIntervalMillis == null
                  ? undefined
                  : String(configuration.minRequestIntervalMillis)
              "
              :aria-label="text('interval', '请求最小间隔（毫秒）')"
              :aria-invalid="!!errors.minRequestIntervalMillis"
              :placeholder="text('interval-default', '默认 0')"
              :disabled="readOnly('configuration')"
              @update:value="updateSetting('minRequestIntervalMillis', $event)"
            />
            <small v-if="errors.minRequestIntervalMillis" class="error">{{
              errors.minRequestIntervalMillis
            }}</small>
            <small>{{ text('interval-hint', '按应用的接口限速要求调整。') }}</small>
          </div>
          <small class="wide">{{
            text('source-scope', '这些设置作用于此身份源，修改会影响引用它的租户。')
          }}</small>
        </template>
        <div v-if="!weLink" class="field wide">
          <label>
            {{ text('json', '协议配置（JSON）') }}
            <UiTextArea
              :value="value('configuration')"
              :aria-invalid="!!errors.configuration"
              :disabled="readOnly('configuration')"
              @update:value="update('configuration', $event)"
            />
          </label>
          <small v-if="locked">{{
            text('locked-json', '已有绑定时，决定外部身份归属的协议配置由服务端锁定。')
          }}</small>
        </div>
        <small v-if="errors.configuration" class="error wide">{{ errors.configuration }}</small>
      </div>
    </details>
  </div>
</template>

<style scoped>
.identity-provider-fields {
  display: grid;
  gap: 16px;
  grid-column: 1 / -1;
}
.grid {
  display: grid;
  grid-template-columns: repeat(2, minmax(0, 1fr));
  gap: 12px 18px;
}
.wide {
  grid-column: 1 / -1;
}
.protocol {
  max-width: 240px;
}
.field {
  display: grid;
  gap: 4px;
  align-content: start;
  min-width: 0;
}
.credentials,
details {
  border-top: 1px solid var(--muyun-border-subtle, #e6edf5);
  padding-top: 14px;
}
.application-change {
  margin-bottom: 12px;
}
.switch-protocol,
.switch-actions {
  display: grid;
  gap: 8px;
}
.switch-actions {
  grid-auto-flow: column;
  justify-content: start;
}
.advanced {
  margin-top: 12px;
}
h3 {
  font-size: 15px;
  margin: 0 0 12px;
}
p {
  margin: 0;
}
summary {
  cursor: pointer;
  font-weight: 600;
}
summary small {
  margin-inline-start: 8px;
}
small {
  color: var(--muyun-text-muted, #51627a);
  font-weight: 400;
}
.error,
b {
  color: var(--muyun-danger-text, #b4232a);
}
@media (max-width: 560px) {
  .grid {
    grid-template-columns: 1fr;
  }
}
</style>
