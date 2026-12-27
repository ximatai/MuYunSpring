<script setup lang="ts">
import { computed, inject, ref, onActivated, onDeactivated, type CSSProperties } from 'vue';
import { Drawer as ADrawer } from 'ant-design-vue';
import { resolveUiDrawerWidth, type UiDrawerWidth } from '../drawerWidth';
import {
  allowsUiDrawerOutsideDismissal,
  mayCloseUiDrawer,
  type UiDrawerCloseGuard,
  type UiDrawerDismissal,
  type UiDrawerDismissalOptions,
} from '../drawerDismissal';
import { useUiBlockingOverlayVisibility } from '../blockingOverlays';
import { sidePanelHostKey, useSidePanelOwner, type UiSidePanelScope } from './sidePanelHost';

defineOptions({ name: 'UiSidePanel', inheritAttrs: false });

const props = withDefaults(
  defineProps<{
    open: boolean;
    /** Keep a transfer target mounted when an adaptive detail surface is docked. */
    forceRender?: boolean;
    autofocus?: boolean;
    /** Inline surfaces stay in their owning workspace. */
    renderMode?: 'inline' | 'portal';
    width?: UiDrawerWidth;
    dismissal?: UiDrawerDismissal;
    /** @deprecated Use `dismissal` and `beforeClose`. */
    closeOnOutside?: boolean;
    beforeClose?: UiDrawerCloseGuard;
    scope?: UiSidePanelScope;
  }>(),
  {
    width: 'standard',
    forceRender: false,
    autofocus: true,
    renderMode: 'portal',
    dismissal: undefined,
    closeOnOutside: false,
    beforeClose: undefined,
    scope: 'tab',
  },
);

const active = ref(true);
onActivated(() => {
  active.value = true;
});
onDeactivated(() => {
  active.value = false;
});
const visibleOpen = computed(() => props.open && active.value);

const sidePanelHost = inject(sidePanelHostKey, undefined);
const container = computed(() => {
  if (props.renderMode === 'inline') return false;
  if (props.scope === 'viewport') {
    return typeof document === 'undefined' ? false : document.body;
  }
  return sidePanelHost?.value ?? false;
});
const rootStyle = computed<CSSProperties>(() =>
  props.renderMode !== 'inline' && props.scope === 'viewport'
    ? { position: 'fixed', inset: 0, zIndex: 6 }
    : { position: 'absolute', inset: 0, zIndex: 6 },
);
const resolvedWidth = computed(() => {
  const width = resolveUiDrawerWidth(props.width);
  return props.renderMode === 'inline' ? `min(${width}px, calc(100% - 32px))` : `min(${width}px, 100%)`;
});
const overlayContent = ref<HTMLElement>();
const covered = useSidePanelOwner(
  overlayContent,
  () => visibleOpen.value,
  () => container.value,
);
const updateOverlayVisibility = useUiBlockingOverlayVisibility(() => visibleOpen.value, overlayContent);
const dismissalOptions = computed<UiDrawerDismissalOptions>(() => ({
  dismissal: props.dismissal,
  closeOnOutside: props.closeOnOutside,
  beforeClose: props.beforeClose,
}));
const outsideDismissalAllowed = computed(() => allowsUiDrawerOutsideDismissal(dismissalOptions.value));

const emit = defineEmits<{
  close: [];
  /** The panel transition has finished and its slot content may be released. */
  afterClose: [];
}>();

function handleAfterVisibleChange(visible: boolean) {
  updateOverlayVisibility(visible);
  if (!visible && !props.open) emit('afterClose');
}

async function requestOutsideClose() {
  if (!covered.value && (await mayCloseUiDrawer(dismissalOptions.value, 'outside'))) {
    emit('close');
  }
}
</script>

<template>
  <ADrawer
    :open="visibleOpen"
    :force-render="forceRender"
    :autofocus="autofocus"
    placement="right"
    :width="resolvedWidth"
    :get-container="container"
    :mask="outsideDismissalAllowed"
    :mask-closable="outsideDismissalAllowed && !covered"
    :mask-style="{ background: 'transparent' }"
    :keyboard="outsideDismissalAllowed && !covered"
    :closable="false"
    :header-style="{ display: 'none' }"
    :content-wrapper-style="{ height: '100%' }"
    :body-style="{ height: '100%', padding: 0 }"
    :root-style="rootStyle"
    :class="$attrs.class"
    :style="$attrs.style"
    @close="requestOutsideClose"
    @after-open-change="handleAfterVisibleChange"
  >
    <div ref="overlayContent" :inert="covered || undefined" class="ui-side-panel-content"><slot /></div>
  </ADrawer>
</template>

<style scoped>
.ui-side-panel-content {
  height: 100%;
}
.ui-side-panel-content[inert] {
  opacity: 0.55;
}
</style>
