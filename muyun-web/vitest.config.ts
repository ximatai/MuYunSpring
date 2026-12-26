import { availableParallelism, totalmem } from 'node:os';
import { defineConfig, mergeConfig } from 'vitest/config';
import { playwright } from '@vitest/browser-playwright';
import {
  treeGesture,
  treeMove,
  treeRelease,
  treeReducedMotion,
  treeScrollGesture,
  treeWheel,
} from './tests/vue-ui-antdv/browserCommands.ts';
import { restoreSchoolSubjectMenu } from './tests/app/schoolWorkbenchBrowserCommands.ts';
import { createViteConfig } from './vite.config.ts';
import { workflowCanvasDrag } from './tests/platform-components/workflowCanvasBrowserCommands.ts';

const schoolLayoutEnabled = process.env.MUYUN_SCHOOL_LAYOUT_SERVICE === '1';

// Leave memory for the Vite graph, Chromium and the OS. Files remain isolated.
const capacity = Math.max(1, Math.min(availableParallelism(), Math.floor(totalmem() / 2 ** 31)));
const largeHost = capacity >= 12;
function workers(key: string, ceiling: number) {
  const value = Number(process.env[key] ?? Math.min(ceiling, capacity));
  if (!Number.isInteger(value) || value < 1 || value > 16) throw new Error(`${key} must be 1..16`);
  return value;
}

export default mergeConfig(
  createViteConfig('test'),
  defineConfig({
    server: {
      proxy:
        process.env.MUYUN_PLATFORM_SERVICE_URL || process.env.MUYUN_TREE_SERVICE_URL
          ? {
              '/api': {
                target: process.env.MUYUN_PLATFORM_SERVICE_URL || process.env.MUYUN_TREE_SERVICE_URL,
                changeOrigin: true,
                configure: (proxy) => proxy.on('proxyReq', (request) => request.removeHeader('origin')),
              },
            }
          : {},
    },
    define: {
      __SCHOOL_LAYOUT_ENABLED__: schoolLayoutEnabled,
      ...(schoolLayoutEnabled
        ? {
            'import.meta.env.VITE_MUYUN_USE_MOCK': JSON.stringify('false'),
            'import.meta.env.VITE_MUYUN_API_BASE_URL': JSON.stringify('/api'),
          }
        : {}),
      __PLATFORM_BUSINESS_TOKEN__: JSON.stringify(process.env.MUYUN_PLATFORM_BUSINESS_TOKEN ?? ''),
      __PLATFORM_SERVICE_ENABLED__: Boolean(
        process.env.MUYUN_PLATFORM_SERVICE_URL && process.env.MUYUN_PLATFORM_SERVICE_TOKEN,
      ),
      __PLATFORM_SERVICE_TOKEN__: JSON.stringify(process.env.MUYUN_PLATFORM_SERVICE_TOKEN ?? ''),
      __TREE_SERVICE_ENABLED__: Boolean(
        process.env.MUYUN_TREE_SERVICE_URL && process.env.MUYUN_TREE_SERVICE_TOKEN,
      ),
      __TREE_SERVICE_TOKEN__: JSON.stringify(process.env.MUYUN_TREE_SERVICE_TOKEN ?? ''),
    },

    test: {
      reporters: process.env.MUYUN_TEST_REPORT_DISABLED === '1' ? ['default'] : ['default', 'json'],
      outputFile:
        process.env.MUYUN_TEST_REPORT_DISABLED === '1'
          ? undefined
          : {
              json:
                process.env.MUYUN_TEST_REPORT_PATH ??
                `./test-results/vitest/${Date.now()}-${process.pid}.json`,
            },
      // Keep file isolation while avoiding a separate Node process for every test file.
      pool: 'threads',
      // Bound Vue compilation and DOM-environment memory during full verification.
      maxWorkers: workers('MUYUN_TEST_WORKERS', largeHost ? 8 : 4),
      projects: [
        {
          extends: true,

          test: {
            name: 'browser',
            // Run after Node/jsdom with a smaller worker budget and isolated DOM and gesture state.
            sequence: { groupOrder: 1 },
            fileParallelism: true,
            maxWorkers: workers('MUYUN_BROWSER_WORKERS', largeHost ? 4 : 2),
            isolate: true,
            include: ['tests/**/*.browser.test.ts'],
            setupFiles: ['./tests/setup.ts'],
            browser: {
              screenshotDirectory: './test-results/browser',
              enabled: true,
              headless: true,
              provider: playwright(),
              instances: [{ browser: 'chromium' }],
              commands: {
                workflowCanvasDrag,
                restoreSchoolSubjectMenu,
                treeGesture,
                treeMove,
                treeRelease,
                treeReducedMotion,
                treeScrollGesture,
                treeWheel,
              },
            },
          },
        },
        {
          extends: true,
          test: {
            name: 'unit',
            environment: 'node',
            include: ['tests/**/*.test.ts'],
            exclude: [
              'tests/**/*.component.test.ts',
              'tests/**/*.browser.test.ts',
              'tests/consumer/packaged/**',
            ],
          },
        },
        {
          extends: true,
          test: {
            name: 'component',
            environment: 'jsdom',
            include: ['tests/**/*.component.test.ts'],
            exclude: ['tests/consumer/packaged/**'],
            setupFiles: ['./tests/setup.ts'],
          },
        },
      ],
    },
  }),
);
