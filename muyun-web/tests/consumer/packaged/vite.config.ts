import { defineConfig } from 'vite';
import vue from '@vitejs/plugin-vue';

export default defineConfig({
  plugins: [
    vue(),
    {
      name: 'consumer-editor-import-graph',
      generateBundle({ format }, bundle) {
        if (format !== 'es') return;
        const chunks = Object.values(bundle).flatMap((output) =>
          output.type === 'chunk'
            ? [
                [
                  output.fileName,
                  {
                    imports: output.imports,
                    dynamicImports: output.dynamicImports,
                    // ProseMirror is already bundled inside the installed library.
                    editorEngine: /\bProseMirror\b/.test(output.code),
                  },
                ],
              ]
            : [],
        );
        this.emitFile({
          type: 'asset',
          fileName: 'import-graph.json',
          source: JSON.stringify(Object.fromEntries(chunks)),
        });
      },
    },
  ],
  build: {
    outDir: 'contract-dist',
    lib: {
      entry: 'src/consumer-contract.ts',
      name: 'MuyunConsumerContract',
      formats: ['iife', 'es'],
      fileName: (format) => (format === 'iife' ? 'consumer-contract.js' : 'consumer-contract.mjs'),
    },
    rollupOptions: {
      external: ['vue'],
      output: { globals: { vue: 'Vue' } },
    },
  },
});
