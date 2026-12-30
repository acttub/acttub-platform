import assert from 'node:assert/strict';
import path from 'node:path';

// 각 앱이 설치한 ESLint와 실제 설정을 쓴다. CI에서 이 검사와 관계없는 Expo 규칙은 실행하지 않는다.
export function guardChecks(ESLint, tests) {
  const eslint = new ESLint({
    cwd: path.resolve(tests, '..'),
    ruleFilter: ({ ruleId }) => ruleId.startsWith('acttub/'),
  });

  async function violations(filePath, code) {
    const [result] = await eslint.lintText(code, { filePath });
    assert.equal(result.fatalErrorCount, 0, result.messages[0]?.message);
    return result.messages.filter(message => message.severity === 2).map(message => message.ruleId);
  }

  const readsSourceText = async code => (await violations('tests/example.test.mjs', code)).includes('acttub/test-style');
  return { eslint, violations, readsSourceText };
}
