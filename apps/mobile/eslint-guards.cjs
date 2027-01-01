const path = require('node:path');

// SDK를 직접 부르면 동의·운영 빌드 판정이나 두 곳에 함께 보내는 처리를 건너뛴다.
function analyticsBoundary(context) {
  const checkOwner = (node, owner) => {
    if (context.filename !== path.resolve(__dirname, owner)) {
      context.report({ node, message: `여기서 직접 호출하지 말고 ${owner}을 통해 계측하세요.` });
    }
  };
  function checkImport(node) {
    const name = node?.value;
    if (typeof name !== 'string') return;
    if (/^@react-native-firebase\/analytics(?:\/|$)/.test(name)) checkOwner(node, 'lib/analytics.ts');
    if (/^posthog-react-native(?:\/|$)/.test(name)) checkOwner(node, 'lib/posthog.ts');
  }
  return {
    ImportDeclaration: node => checkImport(node.source),
    ImportExpression: node => checkImport(node.source),
    ExportNamedDeclaration: node => checkImport(node.source),
    ExportAllDeclaration: node => checkImport(node.source),
    CallExpression(node) {
      const { callee, arguments: args } = node;
      if (callee.name === 'require') checkImport(args[0]);
      if (callee.object?.name === 'postHog' && ['capture', 'screen', 'setUser'].includes(callee.property.name ?? callee.property.value)) {
        checkOwner(node, 'lib/analytics.ts');
      }
    },
  };
}

function screenReaderHidden(context) {
  return {
    JSXOpeningElement({ attributes }) {
      const hidden = attributes.find(attr => attr.name?.name === 'accessibilityElementsHidden');
      if (hidden && !attributes.some(attr => attr.name?.name === 'importantForAccessibility' && attr.value)) {
        context.report({ node: hidden, message: '같은 태그에 안드로이드용 importantForAccessibility도 붙이세요.' });
      }
    },
  };
}

const DEVICE_DATE = new Set(['getFullYear', 'getMonth', 'getDate', 'getDay', 'setHours', 'setDate', 'toDateString']);

// 기기 날짜로 정한 「오늘」은 해외 기기와 UTC로 도는 밤 검사에서 한국 날짜와 하루 어긋난다(SOMA-1460).
function deviceDate(context) {
  return {
    CallExpression({ callee }) {
      if (!DEVICE_DATE.has(callee.property?.name)) return;
      context.report({
        node: callee.property,
        message: '오늘·연도는 lib/kst.ts의 kstDayKey로 정하세요. 일부러 기기 날짜를 쓰면 이 줄에서 규칙을 끄고 까닭을 적으세요.',
      });
    },
  };
}

function excludesIos(node) {
  if (node.type === 'LogicalExpression') {
    if (node.operator === '&&') return excludesIos(node.left) || excludesIos(node.right);
    if (node.operator === '||') return excludesIos(node.left) && excludesIos(node.right);
  }
  if (node.type !== 'BinaryExpression' || node.left.object?.name !== 'Platform' || node.left.property.name !== 'OS') return false;
  return (node.operator === '!==' && node.right.value === 'ios') || (node.operator === '===' && node.right.value === 'android');
}

// 한 화면이 상태에 따라 다른 Stack.Screen을 그릴 수 있어 파일 안의 밀기 조건을 모아 비교한다(SOMA-966).
function iosSwipeBack(context) {
  const blocks = [];
  const gestures = new Set();
  let hardwareBack;
  let confirm;

  function names(node, result = new Set()) {
    if (node.type === 'Identifier' && node.name !== 'undefined') result.add(node.name);
    for (const key of context.sourceCode.visitorKeys[node.type] ?? []) {
      if (!node.computed && (key === 'property' || key === 'key')) continue;
      for (const child of [node[key]].flat()) if (child) names(child, result);
    }
    return result;
  }

  return {
    Property(node) {
      if ((node.key.name ?? node.key.value) === 'gestureEnabled') names(node.value, gestures);
    },
    Literal(node) {
      if (node.value === 'hardwareBackPress') hardwareBack = node;
    },
    CallExpression(node) {
      const name = node.callee.name ?? node.callee.property?.name;
      if (name === 'confirm') confirm = node;
      if (name === 'usePreventRemove' || name === 'useWaitExit') blocks.push(node);
    },
    'Program:exit'() {
      if (confirm && hardwareBack) {
        context.report({ node: confirm, message: '뒤로 키만 들으면 iOS 밀기로 나갈 때 내용을 잃습니다. useDiscardGuard를 쓰세요.' });
      }
      for (const node of blocks) {
        const condition = node.arguments[0];
        if (!condition || excludesIos(condition)) continue;
        const missing = [...names(condition)].filter(name => !gestures.has(name));
        if (missing.length) context.report({
          node: condition,
          message: `막는 동안 gestureEnabled를 끄거나 막는 조건에서 iOS를 빼세요. 밀기 조건에서 빠진 값은 ${missing.join(', ')}입니다.`,
        });
      }
    },
  };
}

module.exports = {
  rules: {
    'analytics-boundary': { create: analyticsBoundary },
    'screen-reader-hidden': { create: screenReaderHidden },
    'ios-swipe-back': { create: iosSwipeBack },
    'device-date': { create: deviceDate },
    'test-style': require('./eslint-test-style.cjs'),
  },
};
