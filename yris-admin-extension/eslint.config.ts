import js from '@eslint/js'
import globals from 'globals'
import tseslint from 'typescript-eslint'
import importX from 'eslint-plugin-import-x'
import prettierConfig from 'eslint-config-prettier'

/**
 * ESLint flat config — 룰 세트 정본은 `yris-docs/context/frontend/conventions.md` §9.
 * `yris-admin-web/eslint.config.ts`에서 React·TanStack 룰만 뺀 것이다(이 레포에는 React가 없다).
 */
export default tseslint.config(
  {
    ignores: ['dist/**', 'dist-dev/**', 'release/**', 'coverage/**'],
  },

  js.configs.recommended,
  ...tseslint.configs.strict,

  {
    files: ['**/*.ts'],
    languageOptions: {
      ecmaVersion: 2023,
      globals: { ...globals.browser, ...globals.node },
    },
    plugins: {
      'import-x': importX,
    },
    rules: {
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

      // 스텁 계측 — 막지 않고 센다(lint 경고 수 = 미상환 부채 카운터).
      'no-warning-comments': [
        'warn',
        { terms: ['stub', 'todo', 'fixme'], location: 'start' },
      ],
    },
  },

  {
    // Vite·ESLint 설정 파일은 default export를 요구한다(conventions.md §3 예외).
    files: ['*.config.ts', 'eslint.config.ts'],
    rules: {
      'import-x/no-default-export': 'off',
      '@typescript-eslint/triple-slash-reference': 'off',
    },
  },

  // Prettier와 충돌하는 포맷 계열 룰 해제 — 반드시 마지막.
  prettierConfig,
)
