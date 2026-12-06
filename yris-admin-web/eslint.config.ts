import js from '@eslint/js'
import globals from 'globals'
import tseslint from 'typescript-eslint'
import reactHooks from 'eslint-plugin-react-hooks'
import reactRefresh from 'eslint-plugin-react-refresh'
import jsxA11y from 'eslint-plugin-jsx-a11y'
import importX from 'eslint-plugin-import-x'
import tanstackQuery from '@tanstack/eslint-plugin-query'
import prettierConfig from 'eslint-config-prettier'

/**
 * ESLint flat config — 룰 세트 정본은 `yris-docs/context/frontend/conventions.md` §9.
 * 여기서 룰을 발명하지 않는다. 스텁 계측(`no-warning-comments`)만 SPEC-FDH-26-setup §3 소유다.
 *
 * `yris-core-web/eslint.config.ts`를 그대로 이식한 것이다 — 같은 React 19·Vite 8 조합에서
 * 이미 도는 것이 이식을 선택한 이유이므로 룰이나 버전을 새로 고르지 않는다
 * (ARCH-FDH-131 §5 D-1 · SPEC-FDH-131-setup §3).
 */
export default tseslint.config(
  {
    // 자동 생성물·산출물은 린트 대상이 아니다.
    ignores: [
      'dist/**',
      'coverage/**',
      'playwright-report/**',
      'test-results/**',
      '.tanstack/**',
      'src/routeTree.gen.ts',
      'public/mockServiceWorker.js',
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

      // 스텁 계측(SPEC-FDH-26-setup §3 스텁 표기 규약) — 막지 않고 센다.
      // `// STUB(<스토리 키>): <미결> · 회수조건: <관측 가능한 사건>` 형식이 강제 대상이 아니라,
      // lint 경고 수 = 미상환 부채 카운터가 목적이다.
      'no-warning-comments': [
        'warn',
        { terms: ['stub', 'todo', 'fixme'], location: 'start' },
      ],
    },
  },

  {
    // 라우트 파일은 `export const Route` + 하단 로컬 페이지 컴포넌트 선언이 규약이다
    // (conventions.md §4·§7). react-refresh 규칙은 "컴포넌트만 export" 파일을 전제하므로
    // 이 모양과 구조적으로 충돌한다 — 규약이 이긴다. HMR DX 룰이라 안전성 손실은 없다.
    files: ['src/routes/**/*.tsx'],
    rules: {
      'react-refresh/only-export-components': 'off',
    },
  },

  {
    // Vite·Playwright 등 도구가 default export를 요구하는 설정 파일 (conventions.md §3 예외).
    // `/// <reference types="vitest/config" />`도 vite.config.ts에서 필요한 관용구다.
    files: ['*.config.ts', 'eslint.config.ts'],
    rules: {
      'import-x/no-default-export': 'off',
      '@typescript-eslint/triple-slash-reference': 'off',
    },
  },

  {
    // 빌드 스크립트는 Node 전용 CommonJS/ESM 혼재 — 브라우저 글로벌이 없다.
    files: ['scripts/**/*.{js,mjs,ts}'],
    languageOptions: {
      globals: { ...globals.node },
    },
  },

  // Prettier와 충돌하는 포맷 계열 룰 해제 — 반드시 마지막.
  prettierConfig,
)
