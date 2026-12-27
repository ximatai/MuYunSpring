import { effectScope, ref } from 'vue';
import { expect, it, vi } from 'vitest';
import { useCreateOrganization } from '@/platform-components/createOrganization';
import type { HttpClient } from '@muyun/web-core';

it('drops stale choices on tenant or draft changes and auto-selects a single authorized organization', async () => {
  let finish!: (rows: unknown[]) => void;
  const request = vi
    .fn()
    .mockImplementationOnce(
      () =>
        new Promise((resolve) => {
          finish = resolve;
        }),
    )
    .mockResolvedValueOnce([{ id: 'west', title: '西区', code: 'W' }]);
  const scope = effectScope();
  const key = ref<string | undefined>('tenant-a');
  try {
    const options = scope.run(() =>
      useCreateOrganization({ request } as unknown as HttpClient, 'sales.contract', key),
    )!;
    key.value = 'tenant-b';
    await Promise.resolve();
    expect(options.state.value?.selected).toBe('west');
    finish([{ id: 'east', title: '东区', code: 'E' }]);
    await Promise.resolve();
    expect(options.state.value?.selected).toBe('west');
    key.value = undefined;
    expect(options.state.value).toBeUndefined();
  } finally {
    scope.stop();
  }
});
