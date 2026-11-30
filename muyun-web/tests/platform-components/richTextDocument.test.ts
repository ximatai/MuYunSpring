import { readFileSync } from 'node:fs';
import { expect, it } from 'vitest';
import {
  isValidRichText,
  parseRichText,
  richTextDocumentFormat,
  richTextPlainText,
} from '@/platform-components/richTextDocument';

const cases: { name: string; valid: boolean; document: string; projections?: Record<string, string> }[] =
  JSON.parse(readFileSync(new URL('../../../contracts/rich-text-v1-vectors.json', import.meta.url), 'utf8'));

it.each(cases)('$name (valid=$valid)', ({ valid, document }) => {
  expect(isValidRichText(document)).toBe(valid);
  expect(parseRichText(document, false) !== undefined).toBe(valid);
});

const extended: typeof cases = JSON.parse(
  readFileSync(new URL('../../../contracts/rich-text-v2-vectors.json', import.meta.url), 'utf8'),
);

it.each(extended)('$name (v2 valid=$valid)', ({ valid, document, projections }) => {
  expect(isValidRichText(document)).toBe(valid);
  expect(parseRichText(document, false)).toBeUndefined();
  if (valid) expect(richTextDocumentFormat(document)).toBe('rich-text-v2');
  for (const [placeholder, expected] of Object.entries(projections ?? {})) {
    expect(richTextPlainText(document, placeholder)).toBe(expected);
  }
});
