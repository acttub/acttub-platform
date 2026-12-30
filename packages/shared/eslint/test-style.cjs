const path = require('node:path');
const { existsSync } = require('node:fs');

// 경로를 도우미에 넘겨 읽는 시험도 있으므로 읽기 호출과 경로가 같은 파일에 있는지 본다.
module.exports = function testStyle(root, sourcePath, exceptions) {
  const tests = path.join(root, 'tests');
  const allowed = new Map();
  for (const { file, reason, expires } of exceptions) {
    if (!existsSync(path.join(tests, file))) throw new Error(`${file}이 없어졌다. 소스 읽기 예외에서 지운다.`);
    allowed.set(path.join(tests, file), { reason, expires });
  }

  return {
    create(context) {
      const exception = allowed.get(context.filename);
      let read;
      let source;

      function checkPath(node) {
        const parent = node.parent;
        if (parent.type === 'ImportDeclaration' || parent.type === 'ImportExpression' ||
            (parent.type === 'CallExpression' && parent.callee.name === 'require')) return;
        const value = node.type === 'TemplateLiteral' ? node.quasis.map(part => part.value.cooked).join('*') : node.value;
        if (typeof value === 'string' && sourcePath.test(value)) source ??= node;
      }

      return {
        Literal: checkPath,
        TemplateLiteral: checkPath,
        CallExpression(node) {
          const { callee } = node;
          const name = callee.name ?? callee.property?.name ?? callee.property?.value;
          if (name === 'readFile' || name === 'readFileSync') read ??= node;
        },
        'Program:exit'(node) {
          if (!exception) {
            if (read && source) context.report({ node: source, message: '소스 글자를 읽어 맞추지 말고 모듈을 import해 실행하거나 화면을 렌더하세요.' });
          } else if (!read || !source) {
            context.report({ node, message: '이제 소스를 읽지 않으므로 예외 목록에서 지우세요.' });
          } else if (!exception.reason || !(exception.expires >= new Date().toISOString().slice(0, 10))) {
            context.report({ node, message: '소스 읽기 예외의 이유가 없거나 기한이 지났습니다. 실행하는 시험으로 바꾸세요.' });
          }
        },
      };
    },
  };
};
