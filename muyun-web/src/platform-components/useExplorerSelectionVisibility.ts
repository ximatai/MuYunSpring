import { watch, type Ref } from 'vue';

/** The caller marks one row with aria-current="true". Reveal it when its key changes,
 * without moving focus or scrolling the surrounding page. */
export function useExplorerSelectionVisibility(
  container: Ref<HTMLElement | undefined>,
  selectedKey: () => string | undefined,
) {
  watch(
    [container, selectedKey],
    ([list, key], _, onCleanup) => {
      if (!list || !key) return;
      function reveal() {
        if (!list?.clientHeight) return;
        const row = list.querySelector<HTMLElement>('[aria-current="true"]');
        if (!row?.offsetHeight) return;
        const top = list.getBoundingClientRect().top + list.clientTop;
        const bounds = row.getBoundingClientRect();
        if (bounds.top < top) list.scrollTop += bounds.top - top;
        else if (bounds.bottom > top + list.clientHeight)
          list.scrollTop += bounds.bottom - top - list.clientHeight;
      }
      reveal();
      // Compact layouts may return to a list that was hidden when the selection changed.
      if (typeof ResizeObserver === 'undefined') return;
      const observer = new ResizeObserver(reveal);
      observer.observe(list);
      onCleanup(() => observer.disconnect());
    },
    { flush: 'post', immediate: true },
  );
}
