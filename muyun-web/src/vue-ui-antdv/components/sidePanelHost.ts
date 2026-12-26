import {
  computed,
  inject,
  nextTick,
  onBeforeUnmount,
  provide,
  ref,
  toValue,
  watch,
  type InjectionKey,
  type Ref,
  type MaybeRefOrGetter,
} from 'vue';

export type UiSidePanelScope = 'tab' | 'viewport';

export const sidePanelHostKey: InjectionKey<Ref<HTMLElement | undefined>> =
  Symbol('muyun.ui-side-panel-host');

/** Inline panels own their anchor; tab portals require an injected, mounted host. */
export function useUiSidePanelAvailability(
  renderMode: MaybeRefOrGetter<'inline' | 'portal'>,
  scope: MaybeRefOrGetter<UiSidePanelScope>,
) {
  const host = inject(sidePanelHostKey, undefined);
  return computed(
    () => toValue(renderMode) === 'inline' || toValue(scope) === 'viewport' || Boolean(host?.value),
  );
}

interface PanelOwner {
  content: Ref<HTMLElement | undefined>;
  coveringChildren: Ref<number>;
}
const ownerKey: InjectionKey<PanelOwner> = Symbol('muyun.side-panel-owner');

/** Only a portal outside the owning panel can suspend it. Inline children need their ancestors active. */
export function useSidePanelOwner(
  content: Ref<HTMLElement | undefined>,
  open: () => boolean,
  portal: () => HTMLElement | false,
) {
  const parent = inject(ownerKey, undefined);
  const coveringChildren = ref(0);
  provide(ownerKey, { content, coveringChildren });

  let restore: HTMLElement | undefined;
  let attached = false;
  function release(restoreFocus = false) {
    if (!parent || !attached) return;
    attached = false;
    parent.coveringChildren.value--;
    const origin = restore;
    restore = undefined;
    if (!restoreFocus || !origin) return;
    const doc = origin.ownerDocument;
    const leaving = doc.activeElement;
    const ownedFocus = content.value && (content.value.contains(leaving) || leaving?.contains(content.value));
    void nextTick(() => {
      if (parent.coveringChildren.value || !parent.content.value?.contains(origin)) return;
      if (doc.activeElement === doc.body || (ownedFocus && doc.activeElement === leaving)) {
        origin.focus({ preventScroll: true });
      }
    });
  }
  if (parent) {
    watch(
      [open, portal, parent.content],
      ([shown, target, owner]) => {
        if (!shown || !target || !owner || owner.contains(target)) {
          release(shown === false);
          return;
        }
        if (attached) return;
        attached = true;
        const active = owner.ownerDocument.activeElement;
        if (active instanceof HTMLElement && owner.contains(active)) restore = active;
        parent.coveringChildren.value++;
      },
      { immediate: true },
    );
    onBeforeUnmount(() => release(true));
  }
  return computed(() => coveringChildren.value > 0);
}
