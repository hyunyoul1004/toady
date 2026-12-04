/**
 * 코드 검사(ESLint) 설정. 실행: npm run lint
 * - 기본 규칙(@eslint/js recommended) + React(JSX) + 훅 규칙(rules-of-hooks, exhaustive-deps).
 * - 코드에 이미 있는 `eslint-disable-line react-hooks/exhaustive-deps` 주석은 이 규칙 이름을 가리킨다.
 * - 모양(들여쓰기·줄바꿈)은 Prettier가 맡으므로 모양 규칙은 켜지 않는다.
 * - TypeScript(.ts/.tsx)는 typescript-eslint의 recommended 규칙을 더한다(타입 정보가 필요 없는 규칙만이라 빠르다).
 *   타입 오류 자체는 npm run typecheck(tsc)가 본다.
 */
import js from '@eslint/js';
import globals from 'globals';
import react from 'eslint-plugin-react';
import reactHooks from 'eslint-plugin-react-hooks';
import tseslint from 'typescript-eslint';

// 웹 소스(JS·JSX·TS·TSX)에 같이 거는 규칙.
const SOURCE = ['src/**/*.{js,jsx,ts,tsx}'];
const TYPESCRIPT = ['src/**/*.{ts,tsx}'];

export default [
  { ignores: ['dist/**', 'node_modules/**', 'playwright-report/**', 'test-results/**'] },
  js.configs.recommended,
  // typescript-eslint recommended: 파서와 규칙을 .ts/.tsx에만 건다(JS 파일은 지금처럼 기본 파서로 읽는다).
  ...tseslint.configs.recommended.map(config => ({ ...config, files: TYPESCRIPT })),
  {
    files: SOURCE,
    languageOptions: {
      ecmaVersion: 'latest',
      sourceType: 'module',
      globals: { ...globals.browser },
      parserOptions: { ecmaFeatures: { jsx: true } },
    },
    settings: { react: { version: '18.3' } },
    plugins: { react, 'react-hooks': reactHooks },
    rules: {
      ...react.configs.recommended.rules,
      ...react.configs['jsx-runtime'].rules,
      'react-hooks/rules-of-hooks': 'error',
      'react-hooks/exhaustive-deps': 'warn',
      // 이 프로젝트는 PropTypes 대신 주석·테스트로 값 모양을 지킨다(TypeScript로 옮기면서 타입으로 바꾼다).
      'react/prop-types': 'off',
      // 한국어 문구의 따옴표·괄호를 JSX에 그대로 쓴다.
      'react/no-unescaped-entities': 'off',
      // 쓰지 않는 값: 밑줄로 시작하는 이름과 나머지 문법으로 일부러 버린 값은 허용한다.
      'no-unused-vars': ['error', { argsIgnorePattern: '^_', varsIgnorePattern: '^_', ignoreRestSiblings: true }],
    },
  },
  {
    // TypeScript는 쓰지 않는 값을 타입까지 아는 규칙으로 본다(기본 규칙은 타입만 쓰는 import를 잘못 잡는다). 허용 기준은 위와 같다.
    files: TYPESCRIPT,
    rules: {
      'no-unused-vars': 'off',
      '@typescript-eslint/no-unused-vars': [
        'error',
        { argsIgnorePattern: '^_', varsIgnorePattern: '^_', ignoreRestSiblings: true },
      ],
    },
  },
  {
    // 서비스 워커·설정·테스트(node)
    files: ['public/sw.js'],
    languageOptions: { globals: { ...globals.serviceworker } },
  },
  {
    files: ['vite.config.js', 'playwright.config.js', 'eslint.config.js', 'tests/**/*.mjs', 'e2e/**/*.js'],
    languageOptions: { ecmaVersion: 'latest', sourceType: 'module', globals: { ...globals.node, ...globals.browser } },
  },
];
