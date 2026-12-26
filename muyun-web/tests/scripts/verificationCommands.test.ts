import { afterEach, beforeEach, expect, it, vi } from 'vitest';
// @ts-expect-error Native verification scripts do not publish TypeScript declarations.
import * as verification from '../../scripts/check.mjs';

const { runCheck } = verification;
beforeEach(() => vi.spyOn(console, 'log').mockImplementation(() => {}));
afterEach(() => vi.restoreAllMocks());

it('stops after the failed stage, preserves the failure and identifies unexecuted stages', async () => {
  const error = new Error('version test failed');
  const runNpm = vi.fn().mockResolvedValueOnce(undefined).mockRejectedValueOnce(error);
  const stderr = vi.spyOn(console, 'error').mockImplementation(() => {});
  await expect(runCheck(runNpm, false)).rejects.toBe(error);
  expect(runNpm.mock.calls).toEqual([
    ['version:check', ['run', 'version:check']],
    ['version:test', ['run', 'version:test']],
  ]);
  expect(stderr).toHaveBeenCalledWith(expect.stringContaining('stopped at version:test'));
  expect(stderr).toHaveBeenCalledWith(
    '[verify] remaining stages: npm run lint, npm run format:check, npm run test, npm run build',
  );
});

it('retains every complete-verification stage and reports success only after build', async () => {
  const runNpm = vi.fn().mockResolvedValue(undefined);
  await runCheck(runNpm, false);
  expect(runNpm.mock.calls.map(([name]) => name)).toEqual([
    'version:check',
    'version:test',
    'lint',
    'format:check',
    'test',
    'build',
  ]);
  expect(console.log).toHaveBeenCalledWith(expect.stringContaining('complete verification: passed'));
});

it('waits for launched checks and keeps Vitest out of a failed build', async () => {
  let finish!: () => void;
  const build = new Promise<void>((resolve) => {
    finish = resolve;
  });
  const run = vi.fn(async (name: string) => {
    if (name === 'format:check' || name === 'lint') throw new Error(name);
    if (name === 'build') await build;
  });
  const error = vi.spyOn(console, 'error').mockImplementation(() => {});
  const result = runCheck(run, true);
  await vi.waitFor(() => expect(run).toHaveBeenCalledTimes(5));
  expect(error).not.toHaveBeenCalled();
  finish();
  await expect(result).rejects.toThrow('Failed stages: lint, format:check');
  expect(error).toHaveBeenCalledWith('[verify] remaining stages: npm run test');
  expect(run).toHaveBeenCalledTimes(5);
});

it('runs all Vitest projects after parallel static checks and the host build', async () => {
  const run = vi.fn().mockResolvedValue(undefined);
  await runCheck(run, true);
  expect(run.mock.calls.map(([name]) => name)).toEqual([
    'version:check',
    'version:test',
    'lint',
    'format:check',
    'build',
    'test',
  ]);
});
