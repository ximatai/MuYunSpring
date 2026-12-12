import { computed, shallowReactive, shallowRef } from 'vue';

/** Moving focus invalidates reviews but leaves the visible page unchanged.
 * A page edit advances both the page and the review revision. */
export function createEditorRevision() {
  const pageRevision = shallowRef(0);
  const invalidations = shallowRef(0);
  return {
    pageRevision,
    revision: computed(() => pageRevision.value + invalidations.value),
    invalidateConfirmations() {
      invalidations.value++;
    },
  };
}

export interface Workspace {
  clearFocus(): void;
  resetScope(): void;
  dispose(): void;
}

/** Only the displaced editor loses focus. Its own session retains drafts and invalidates approvals. */
export function createWorkspaceCoordinator<T extends Workspace>() {
  const entries = shallowReactive(new Set<T>());
  const active = shallowRef<T>();
  const generation = shallowRef(0);
  function register<W extends T>(create: (focus: () => void) => W): W {
    let registered = false;
    let pendingFocus = false;
    function focus() {
      if (!registered) {
        pendingFocus = true;
        return;
      }
      if (!entries.has(workspace) || active.value === workspace) return;
      active.value?.clearFocus();
      active.value = workspace;
      generation.value++;
    }
    const workspace = create(focus);
    entries.add(workspace);
    registered = true;
    generation.value++;
    if (pendingFocus) focus();
    return workspace;
  }
  function unregister(workspace: T) {
    if (!entries.delete(workspace)) return;
    if (active.value === workspace) active.value = undefined;
    generation.value++;
    workspace.dispose();
  }
  return {
    register,
    unregister,
    active: () => active.value,
    generation: () => generation.value,
    all: () => [...entries],
    resetScope() {
      generation.value++;
      active.value = undefined;
      for (const entry of entries) entry.resetScope();
    },
    dispose() {
      for (const entry of entries) unregister(entry);
    },
  };
}
