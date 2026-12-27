import { ref, watch, type Ref } from 'vue';
import type { HttpClient } from '@muyun/web-core';

interface OrganizationChoice {
  id: string;
  title: string;
  code: string;
}
export type CreateOrganizationState = {
  status: 'loading' | 'ready' | 'failed';
  options: { value: string; label: string }[];
  selected?: string;
};

export function useCreateOrganization(http: HttpClient, moduleAlias: string, scope: Ref<string | undefined>) {
  const state = ref<CreateOrganizationState>();
  const retry = ref(0);
  watch(
    [scope, retry],
    async ([key], _, onCleanup) => {
      state.value = undefined;
      if (!key) return;
      let active = true;
      onCleanup(() => {
        active = false;
      });
      state.value = { status: 'loading', options: [] };
      try {
        const choices = await http.request<OrganizationChoice[]>({
          path: `/platform.module/${encodeURIComponent(moduleAlias)}/context/create-organizations`,
        });
        if (!active) return;
        state.value = {
          status: 'ready',
          options: choices.map(({ id, title, code }) => ({ value: id, label: `${title} (${code})` })),
          selected: choices.length === 1 ? choices[0].id : undefined,
        };
      } catch {
        if (active) state.value = { status: 'failed', options: [] };
      }
    },
    { immediate: true, flush: 'sync' },
  );
  return {
    state,
    reload: () => {
      retry.value++;
    },
    select: (id: string) => {
      if (state.value?.options.some((option) => option.value === id)) state.value.selected = id;
    },
  };
}
