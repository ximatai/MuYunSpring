import { nextTick, onActivated, onBeforeUnmount, onDeactivated, onMounted, watch } from 'vue';
import {
  platformLanguageContext,
  codeOperationErrorMessage,
  OperationUsageError,
  type LanguageContext,
} from '@muyun/web-core';

/** An outer KeepAlive can reactivate the previous editor before the inner tab has switched.
 * Only the editor still visible after that update may take focus or expose its capabilities. */
export function useConfigurationEditorLifecycle(activate: () => void, deactivate: () => void) {
  let active = false;
  let generation = 0;
  function enter() {
    if (active) return;
    active = true;
    return activate();
  }
  function leave() {
    generation++;
    if (!active) return;
    active = false;
    deactivate();
  }
  onMounted(enter);
  onActivated(async () => {
    if (active) return;
    const current = generation;
    await nextTick();
    if (current === generation) return enter();
  });
  onDeactivated(leave);
  onBeforeUnmount(leave);
}

/** Lazy page loading may finish after the router commits; resume only once the shared editor is mounted. */
export async function waitForConfigurationEditor(
  visible: () => boolean,
  signal?: AbortSignal,
  language: LanguageContext = platformLanguageContext,
) {
  if (signal?.aborted) throw new DOMException('Navigation cancelled', 'AbortError');
  if (!visible()) {
    await new Promise<void>((resolve, reject) => {
      const finish = (error?: Error) => {
        stop();
        clearTimeout(timeout);
        signal?.removeEventListener('abort', abort);
        if (error) reject(error);
        else resolve();
      };
      const abort = () => finish(new DOMException('Navigation cancelled', 'AbortError'));
      const stop = watch(
        visible,
        (ready) => {
          if (ready) finish();
        },
        { flush: 'post' },
      );
      const timeout = setTimeout(
        () =>
          finish(
            new OperationUsageError(
              codeOperationErrorMessage(
                language,
                'platform.screen.configurationEditorNavigation.the-configuration-page-is-not-ready-reopen-it-before-continuing',
                '配置页面尚未就绪，请重新打开后继续。',
              ),
            ),
          ),
        15_000,
      );
      signal?.addEventListener('abort', abort, { once: true });
    });
  }
  await nextTick();
  if (signal?.aborted) throw new DOMException('Navigation cancelled', 'AbortError');
}
