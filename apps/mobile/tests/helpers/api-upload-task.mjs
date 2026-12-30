import { sample as generate } from 'openapi-sampler';
import { id, spec } from './practice-api.mjs';

export { api, httpResponses, id, practice, video } from './practice-api.mjs';
export const tokenStore = await import('../../lib/token-store.ts');

// 검사에 쓰는 원본은 그대로 두고 예시에서만 기존 고정값과 null이 아닌 첫 선택지를 쓴다.
const formats = { uuid: id(1), 'date-time': '2026-10-20T00:00:00Z', date: '2026-10-20' };

function withExamples(schema) {
  return JSON.parse(JSON.stringify(schema), (key, value) => {
    if (Array.isArray(value) && (key === 'anyOf' || key === 'oneOf')) {
      return value.toSorted((a, b) => Number(a.type === 'null') - Number(b.type === 'null'));
    }
    if (!value || typeof value !== 'object' || value.enum || 'const' in value) return value;
    if (value.type === 'string') value.example = formats[value.format] ?? 'x'.repeat(value.minLength || 1);
    if (value.type === 'object' && !value.properties) value.example = {};
    if (['integer', 'number'].includes(value.type) && value.exclusiveMinimum == null) value.example = value.minimum ?? 1;
    if (value.type === 'boolean') value.example = false;
    return value;
  });
}

const examples = withExamples({ components: spec.components });

export function sample(schemaOrName) {
  const schema = typeof schemaOrName === 'string' ? { $ref: `#/components/schemas/${schemaOrName}` } : withExamples(schemaOrName);
  return generate(schema, { skipNonRequired: true }, examples);
}

export function jwtWithSubject(subject) {
  const encode = value => Buffer.from(JSON.stringify(value), 'utf8').toString('base64url');
  return `${encode({ alg: 'HS256', typ: 'JWT' })}.${encode({ sub: subject })}.signature`;
}
