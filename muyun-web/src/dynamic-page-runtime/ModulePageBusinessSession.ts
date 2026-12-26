import { defineComponent, proxyRefs, type PropType } from 'vue';
import {
  useModulePageSession,
  type ModulePageSessionProps,
  type ModulePageSessionView,
} from './useModulePageSession';
import type { QueryListRecord } from '@muyun/platform-components';

/** Owns disposable business effects; the sibling renderer owns the stable workspace. */
export default defineComponent({
  name: 'ModulePageBusinessSession',
  props: {
    generation: { type: Number, required: true },
    descriptor: { type: Object as PropType<ModulePageSessionProps['descriptor']>, required: true },
    requireConfiguredPage: Boolean,
    directRecord: { type: Object as PropType<ModulePageSessionProps['directRecord']>, default: undefined },
    recordOnly: Object as PropType<ModulePageSessionProps['recordOnly']>,
    tenantScope: Object as PropType<ModulePageSessionProps['tenantScope']>,
    tenantController: {
      type: Object as PropType<ModulePageSessionProps['tenantController']>,
      required: true,
    },
    http: Object as PropType<ModulePageSessionProps['http']>,
  },
  emits: {
    ready: (session: ModulePageSessionView, generation: number) => Boolean(session) && generation >= 0,
    failed: (session: ModulePageSessionView, message: string, generation: number) =>
      Boolean(session) && Boolean(message) && generation >= 0,
    'interaction-state-change': (state: { editing: boolean; busy: boolean; dirty?: boolean }) =>
      Boolean(state),
    'record-only-change': (mutation: {
      type: 'saved' | 'deleted' | 'unavailable';
      record?: QueryListRecord;
    }) => Boolean(mutation),
    'record-only-close': () => true,
  },
  setup(props, { emit }) {
    const generation = props.generation;
    const session = proxyRefs(
      useModulePageSession(props, emit, () => {
        if (session.pageBootstrapError) {
          emit('failed', session, session.pageBootstrapError, generation);
          return;
        }
        emit('ready', session, generation);
      }),
    );
    return () => null;
  },
});
