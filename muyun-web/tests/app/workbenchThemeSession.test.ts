import { effectScope, nextTick, shallowRef } from 'vue';
import { expect, it } from 'vitest';
import type { SessionContext } from '@/web-contracts';
import { useScopedThemeSnapshot, useWorkbenchThemeSession } from '@/app/useWorkbenchThemeSession';

const skin = { defaultSkinId: 'light-blue', allowedSkinIds: ['light-blue'] };
const session = (tenantId: string): SessionContext => ({
  currentUser: { userId: 'member', tenantId, system: false },
  workbenchThemePolicy: skin,
});

it.each([true, false])(
  'releases the last snapshot during a session handoff (explicit owner: %s)',
  async (explicit) => {
    const token = shallowRef<string | undefined>('a');
    const snapshot = shallowRef<SessionContext | undefined>(session('tenant_a'));
    const owner = shallowRef<string | undefined>('a');
    const scope = effectScope();
    const binding = scope.run(() =>
      useWorkbenchThemeSession(
        () => token.value,
        () => snapshot.value,
        explicit ? () => owner.value : undefined,
      ),
    )!;
    try {
      const initialScope = binding.authenticationScope.value;
      expect(binding.themeSettings.value.tenantThemePolicy).toBe(skin);
      token.value = 'b';
      await nextTick();
      expect(binding.currentUser.value).toBeUndefined();
      expect(binding.authenticationScope.value).not.toBe(initialScope);
      expect(binding.themeSettings.value).toEqual({
        tenantThemePolicy: undefined,
        tenantThemeUnavailable: true,
      });

      token.value = 'a';
      await nextTick();
      expect(binding.currentUser.value).toBeUndefined();

      owner.value = 'b';
      token.value = 'b';
      snapshot.value = session('tenant_b');
      await nextTick();
      expect(binding.currentUser.value?.tenantId).toBe('tenant_b');
      expect(binding.themeSettings.value).toEqual({ tenantThemePolicy: skin, tenantThemeUnavailable: false });
      snapshot.value = undefined;
      await nextTick();
      expect(binding.themeSettings.value.tenantThemeUnavailable).toBe(true);
    } finally {
      scope.stop();
    }
  },
);

it('accepts an unconfigured session and suspends only theme settings when its policy is unavailable', async () => {
  const snapshot = shallowRef<SessionContext | undefined>(session('tenant_a'));
  const scope = effectScope();
  const binding = scope.run(() =>
    useWorkbenchThemeSession(
      () => undefined,
      () => snapshot.value,
    ),
  )!;
  try {
    const currentUser = snapshot.value!.currentUser;
    const currentScope = binding.authenticationScope.value;
    snapshot.value = { currentUser, workbenchThemePolicyUnavailable: true };
    await nextTick();
    expect(binding.themeSettings.value).toEqual({
      tenantThemePolicy: undefined,
      tenantThemeUnavailable: true,
    });
    expect(binding.currentUser.value).toBe(currentUser);
    expect(binding.authenticationScope.value).toBe(currentScope);
    snapshot.value = { currentUser };
    await nextTick();
    expect(binding.themeSettings.value).toEqual({
      tenantThemePolicy: undefined,
      tenantThemeUnavailable: false,
    });
  } finally {
    scope.stop();
  }
});

it('rejects a late snapshot explicitly owned by the previous login', async () => {
  const token = shallowRef('b');
  const owner = shallowRef('a');
  const snapshot = shallowRef(session('tenant_a'));
  const scope = effectScope();
  const binding = scope.run(() =>
    useScopedThemeSnapshot(
      () => token.value,
      () => snapshot.value,
      () => owner.value,
    ),
  )!;
  try {
    expect(binding.value).toBeUndefined();
    owner.value = 'b';
    snapshot.value = session('tenant_b');
    await nextTick();
    expect(binding.value?.currentUser.tenantId).toBe('tenant_b');
  } finally {
    scope.stop();
  }
});
