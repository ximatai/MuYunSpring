import { availableParallelism, totalmem } from 'node:os';
import { npmStage, stage } from './verification-stage.mjs';
import { pathToFileURL } from 'node:url';

function parallelCheck() {
  const setting = process.env.MUYUN_CHECK_PARALLEL;
  if (setting !== undefined && !['0', '1'].includes(setting))
    throw new Error('MUYUN_CHECK_PARALLEL must be 0 or 1');
  return (
    setting === '1' || (setting === undefined && availableParallelism() >= 12 && totalmem() >= 24 * 2 ** 30)
  );
}

export function runCheck(runNpm = npmStage, parallel = parallelCheck()) {
  return stage('complete verification', async () => {
    // Keep version checks as gates and reserve an uncontended stage for DOM and browser timing.
    const groups = parallel
      ? [['version:check'], ['version:test'], ['lint', 'format:check', 'build'], ['test']]
      : [['version:check'], ['version:test'], ['lint'], ['format:check'], ['test'], ['build']];
    for (const [index, commands] of groups.entries()) {
      const results = await Promise.allSettled(commands.map(async (name) => runNpm(name, ['run', name])));
      const failures = results.flatMap((result, i) =>
        result.status === 'rejected' ? [{ command: commands[i], error: result.reason }] : [],
      );
      if (!failures.length) continue;
      const failed = failures.map(({ command }) => command).join(', ');
      console.error(`[verify] stopped at ${failed}; no later stage was run.`);
      const remaining = groups.slice(index + 1).flat();
      if (remaining.length)
        console.error(`[verify] remaining stages: ${remaining.map((name) => `npm run ${name}`).join(', ')}`);
      if (failures.length === 1) throw failures[0].error;
      throw new AggregateError(
        failures.map(({ error }) => error),
        `Failed stages: ${failed}`,
      );
    }
  });
}

if (process.argv[1] && import.meta.url === pathToFileURL(process.argv[1]).href) await runCheck();
