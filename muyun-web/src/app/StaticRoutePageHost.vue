<script setup lang="ts">
import { computed, nextTick, onActivated, ref, type Component } from 'vue';
import type { RouteLocationNormalizedLoaded } from 'vue-router';
import { UiSidePanelHost } from '@muyun/vue-ui-antdv';
import { ModuleContextProvider, useLanguageContext } from '@muyun/web-core';
import { providePageLayout } from '@muyun/platform-components';
import type { BusinessRoutePageDescriptor, PageDescriptor, PageLayoutMode } from '@muyun/web-contracts';
import {
  moduleDetailRecordId,
  createWorkspaceViewDescriptor,
  requestsWorkspaceView,
  resolveWorkspaceView,
  syncModulePageWorkspaceViewContributions,
  WorkspaceViewOutlet,
  WorkbenchOutlet,
} from '@muyun/platform-workbench';
import { providePageDescriptor, providePageRoute } from './pageRouteContext';

const language = useLanguageContext();

const props = defineProps<{
  component: Component;
  route: RouteLocationNormalizedLoaded;
  pageDescriptor?: PageDescriptor;
  /** Refreshes this page's inner route component without evicting sibling tabs from KeepAlive. */
  refreshRevision?: number;
}>();

const moduleAlias = computed(() => {
  // Direct details own a record-scoped VIEW session, including on routes also registered to a menu.
  if (props.pageDescriptor?.pageType === 'dynamic-module' && moduleDetailRecordId(props.pageDescriptor))
    return '';
  return String(props.route.meta.moduleAlias ?? '');
});
// Keep an undeclared route layout absent until the workspace view is resolved.
// Otherwise a synthesized `flow` descriptor would mask that view's declaration.
const routeLayout = computed<PageLayoutMode | undefined>(() => {
  const value = props.route.meta.layout;
  return value === 'workspace' || value === 'flow' ? value : undefined;
});
const workspaceDescriptor = computed<BusinessRoutePageDescriptor>(() => {
  // A workbench tab may intentionally separate identity parameters from
  // URL-restorable view state. Rebuilding a descriptor from the route would
  // merge them again and make an in-place workspace navigation lose its owner.
  if (props.pageDescriptor?.pageType === 'business-route') {
    return props.pageDescriptor;
  }
  const descriptor: BusinessRoutePageDescriptor = {
    pageType: 'business-route',
    openMode: 'workbench-route',
    hostType: 'business-route-host',
    title: typeof props.route.meta.title === 'string' ? props.route.meta.title : undefined,
    layout: props.pageDescriptor?.layout ?? routeLayout.value,
    target: {
      route: props.route.path,
      moduleAlias: moduleAlias.value || undefined,
      query: props.route.query,
    },
    params: props.route.query,
    tabPolicy: { identity: 'by-params', closable: true, cacheable: true },
  };
  const workspace = resolveWorkspaceView(descriptor);
  if (!workspace) return descriptor;
  const declared = createWorkspaceViewDescriptor(
    workspace.view,
    workspace.input,
    workspace.presentation,
    undefined,
    language,
  );
  return { ...descriptor, title: declared.title, titleText: declared.titleText };
});
const workspaceView = computed(() => resolveWorkspaceView(workspaceDescriptor.value));
const layout = computed<PageLayoutMode>(
  () => workspaceDescriptor.value.layout ?? workspaceView.value?.view.layout ?? routeLayout.value ?? 'flow',
);
// Route changes are handled by the workbench cache key. This inner key is only
// for an explicit page refresh, so ordinary static pages retain reactive route
// updates and their local state contract.
const pageContentKey = computed(() => props.refreshRevision ?? 0);
const scrollContent = ref<HTMLElement>();
let scrollTop = 0;
let scrollLeft = 0;
function rememberScroll() {
  if (!scrollContent.value?.isConnected) return;
  scrollTop = scrollContent.value.scrollTop;
  scrollLeft = scrollContent.value.scrollLeft;
}
onActivated(async () => {
  await nextTick();
  if (!scrollContent.value) return;
  scrollContent.value.scrollLeft = scrollLeft;
  scrollContent.value.scrollTop = scrollTop;
});

syncModulePageWorkspaceViewContributions();

providePageLayout(layout);
providePageRoute(() => props.route);
providePageDescriptor(() => props.pageDescriptor);
</script>

<template>
  <UiSidePanelHost>
    <div
      ref="scrollContent"
      class="static-route-page-content"
      :class="{ 'static-route-page-content--workspace': layout === 'workspace' }"
      @scroll="rememberScroll"
    >
      <WorkbenchOutlet :descriptor="workspaceDescriptor">
        <ModuleContextProvider v-if="moduleAlias" :module-alias="moduleAlias">
          <WorkspaceViewOutlet
            v-if="requestsWorkspaceView(workspaceDescriptor)"
            :key="pageContentKey"
            :descriptor="workspaceDescriptor"
          />
          <component :is="component" v-else :key="pageContentKey" />
        </ModuleContextProvider>
        <WorkspaceViewOutlet
          v-else-if="requestsWorkspaceView(workspaceDescriptor)"
          :key="pageContentKey"
          :descriptor="workspaceDescriptor"
        />
        <component :is="component" v-else :key="pageContentKey" />
      </WorkbenchOutlet>
    </div>
  </UiSidePanelHost>
</template>
<style scoped>
.static-route-page-content {
  box-sizing: border-box;
  height: 100%;
  min-width: 0;
  min-height: 0;
  padding: 10px;
  overflow: auto;
  overscroll-behavior: contain;
}
.static-route-page-content--workspace {
  overflow-x: auto;
  overflow-y: hidden;
}
</style>
