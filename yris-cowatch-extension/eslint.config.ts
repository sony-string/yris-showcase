import js from '@eslint/js'
import globals from 'globals'
import tseslint from 'typescript-eslint'
import reactHooks from 'eslint-plugin-react-hooks'
import reactRefresh from 'eslint-plugin-react-refresh'
import jsxA11y from 'eslint-plugin-jsx-a11y'
import importX from 'eslint-plugin-import-x'
import tanstackQuery from '@tanstack/eslint-plugin-query'
import prettierConfig from 'eslint-config-prettier'

/** aria-label 값을 꺼내 읽는 호출(NFR-8). */
const ARIA_LABEL_READ = {
  selector:
    "CallExpression[callee.property.name='getAttribute'][arguments.0.value='aria-label']",
  message: 'OTT 페이지의 aria-label은 읽지 않는다(NFR-8).',
}

/**
 * TVING 페이지 데이터 `__NEXT_DATA__` 이름(페이지 공간 전역 `window.__NEXT_DATA__` 등) — 어느 파일에서도
 * 금지(SPEC-FDH-409-extension §3.7 · SD-37).
 */
const NEXT_DATA_NAME_RULE = {
  selector: "Identifier[name='__NEXT_DATA__']",
  message:
    'OTT 페이지 공간의 __NEXT_DATA__는 읽지 않는다 — 요소 글자는 src/player/tving-page-data.ts만(NFR-2 · SD-37).',
}

/** `__NEXT_DATA__` 글자(요소 id) — 페이지 데이터 읽기는 `src/player/tving-page-data.ts` 한 곳(SD-37). */
const NEXT_DATA_TEXT_RULE = {
  selector: 'Literal[value=/__NEXT_DATA__/]',
  message:
    '__NEXT_DATA__ 페이지 데이터는 src/player/tving-page-data.ts에서만 읽는다(NFR-2 · SD-37).',
}

const NEXT_DATA_RULES = [NEXT_DATA_NAME_RULE, NEXT_DATA_TEXT_RULE]

/** OTT 페이지에서 읽지 않는 속성(NFR-8). `tving-page-data.ts`만 `textContent`를 뺀다(§3.7). */
const PAGE_READ_PROPERTIES = [
  'textContent',
  'innerText',
  'innerHTML',
  'outerHTML',
  'ariaLabel',
  'cookie',
  'localStorage',
  'sessionStorage',
]

function restrictedProperties(properties: readonly string[]) {
  return properties.map((property) => ({
    property,
    message: `OTT 페이지의 ${property}는 읽지 않는다(NFR-8).`,
  }))
}

/** aria-label이 든 글자 — 허용 선택자는 `src/player/tving-labels.ts` 한 곳에만 둔다(LD-9). */
const ARIA_LABEL_TEXT_RULES = [
  {
    selector: 'Literal[value=/aria-label/]',
    message:
      'aria-label 선택자는 src/player/tving-labels.ts에만 둔다(LD-9 · NFR-2).',
  },
  {
    selector: 'TemplateElement[value.raw=/aria-label/]',
    message:
      'aria-label 선택자는 src/player/tving-labels.ts에만 둔다(LD-9 · NFR-2).',
  },
]

/**
 * ESLint flat config — 룰 세트 정본은 `yris-docs/context/frontend/conventions.md` §9.
 * core-web `eslint.config.ts`를 옮겨 왔고(SPEC-FDH-234-ext-shell §3.1), 확장에서 바뀐 것은
 * 산출물 경로와 WXT 입구의 기본 내보내기 예외 둘뿐이다.
 */
export default tseslint.config(
  {
    // 자동 생성물·산출물은 린트 대상이 아니다.
    ignores: [
      '.output/**',
      '.wxt/**',
      'coverage/**',
      'playwright-report/**',
      'test-results/**',
    ],
  },

  js.configs.recommended,
  ...tseslint.configs.strict,

  {
    files: ['**/*.{ts,tsx}'],
    languageOptions: {
      ecmaVersion: 2023,
      globals: { ...globals.browser, ...globals.node },
    },
    plugins: {
      'react-hooks': reactHooks,
      'react-refresh': reactRefresh,
      'jsx-a11y': jsxA11y,
      'import-x': importX,
      '@tanstack/query': tanstackQuery,
    },
    rules: {
      ...reactHooks.configs.recommended.rules,
      ...jsxA11y.flatConfigs.recommended.rules,
      ...tanstackQuery.configs['flat/recommended'].reduce(
        (acc, config) => ({ ...acc, ...config.rules }),
        {},
      ),

      // conventions.md §9 핵심 룰
      '@typescript-eslint/no-explicit-any': 'error',
      '@typescript-eslint/consistent-type-imports': [
        'error',
        { prefer: 'type-imports', fixStyle: 'separate-type-imports' },
      ],
      'import-x/no-default-export': 'error',
      eqeqeq: ['error', 'always', { null: 'ignore' }],
      'prefer-const': 'error',
      'no-throw-literal': 'error',

      'react-refresh/only-export-components': [
        'warn',
        { allowConstantExport: true },
      ],

      // 스텁 계측(core-web CLAUDE.md 스텁 표기 규약) — 막지 않고 센다.
      // lint 경고 수 = 미상환 부채 카운터다.
      'no-warning-comments': [
        'warn',
        { terms: ['stub', 'todo', 'fixme'], location: 'start' },
      ],
    },
  },

  {
    // WXT 입구(background·content script·sidepanel)는 기본 내보내기가 필수다(SPEC §3.1).
    files: ['src/entrypoints/**'],
    rules: {
      'import-x/no-default-export': 'off',
    },
  },

  {
    // WXT·Vitest·Playwright 등 도구가 default export를 요구하는 설정 파일 (conventions.md §3 예외).
    files: ['*.config.ts', 'eslint.config.ts'],
    rules: {
      'import-x/no-default-export': 'off',
      '@typescript-eslint/triple-slash-reference': 'off',
    },
  },

  {
    // OTT 탭 스크립트는 화면 글자·쿠키·페이지 저장소를 읽지 않는다
    // (NFR-8, SPEC-FDH-234-ext-player §3.5 · SPEC-FDH-409-extension §3.7). 읽는 것은 주소·<video> 재생 값·
    // 넷플릭스 data-uia·TVING 허용 선택자 대조 결과·TVING 페이지 데이터 다섯 칸(tving-page-data.ts만)뿐이다.
    files: ['src/player/**/*.ts'],
    rules: {
      'no-restricted-properties': [
        'error',
        ...restrictedProperties(PAGE_READ_PROPERTIES),
      ],
      'no-restricted-globals': [
        'error',
        ...['localStorage', 'sessionStorage'].map((name) => ({
          name,
          message: `OTT 페이지의 ${name}는 읽지 않는다(NFR-8).`,
        })),
      ],
      'no-restricted-syntax': [
        'error',
        ARIA_LABEL_READ,
        ...NEXT_DATA_RULES,
        ...ARIA_LABEL_TEXT_RULES,
      ],
    },
  },

  {
    // TVING 상수 파일만 aria-label이 든 글자(허용 선택자)를 둔다. 값 읽기 금지는 그대로다(§3.7).
    // 같은 규칙 이름의 옵션은 블록마다 덮어써지므로 선택자 목록을 따로 둔다.
    files: ['src/player/tving-labels.ts'],
    rules: {
      'no-restricted-syntax': ['error', ARIA_LABEL_READ, ...NEXT_DATA_RULES],
    },
  },

  {
    // TVING 페이지 데이터 다섯 칸 읽기(§3.10 · SD-37) — 예외 파일은 이것 하나다. `__NEXT_DATA__` 글자(요소 id)와
    // `textContent` 읽기만 허용하고, `__NEXT_DATA__` 이름·나머지 속성 7·전역 2·aria-label 글자·값 읽기 금지는
    // 그대로다. 같은 규칙 이름의 옵션은 블록마다 덮어써지므로 두 목록을 따로 둔다.
    files: ['src/player/tving-page-data.ts'],
    rules: {
      'no-restricted-properties': [
        'error',
        ...restrictedProperties(
          PAGE_READ_PROPERTIES.filter((property) => property !== 'textContent'),
        ),
      ],
      'no-restricted-syntax': [
        'error',
        ARIA_LABEL_READ,
        NEXT_DATA_NAME_RULE,
        ...ARIA_LABEL_TEXT_RULES,
      ],
    },
  },

  {
    // 시험은 가짜 버튼에 aria-label을 달고 린트 시험 코드 글자에 그 이름을 쓴다 — 새 두 규칙을 뺀다.
    files: ['src/player/**/*.test.ts'],
    rules: {
      'no-restricted-syntax': ['error', ARIA_LABEL_READ],
    },
  },

  // Prettier와 충돌하는 포맷 계열 룰 해제 — 반드시 마지막.
  prettierConfig,
)
