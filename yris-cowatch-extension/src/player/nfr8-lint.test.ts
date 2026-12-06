// @vitest-environment node
import { describe, expect, it } from 'vitest'
import { ESLint } from 'eslint'

/**
 * NFR-8 읽기 금지 린트(SPEC-FDH-234-ext-player §3.5). 레포의 `eslint.config.ts`를 그대로 읽어
 * `src/player/` 아래 파일인 것처럼 검사한다.
 */

const eslint = new ESLint({ cwd: process.cwd() })

async function lintAs(filePath: string, code: string): Promise<string[]> {
  const [result] = await eslint.lintText(code, { filePath })
  return (result?.messages ?? [])
    .filter((message) => message.severity === 2)
    .map((message) => message.ruleId ?? '')
}

describe('eslint.config.ts — src/player NFR-8', () => {
  it.each([
    {
      name: 'textContent',
      code: 'export const read = (el: Element) => el.textContent',
    },
    {
      name: 'innerText',
      code: 'export const read = (el: HTMLElement) => el.innerText',
    },
    {
      name: 'innerHTML',
      code: 'export const read = (el: Element) => el.innerHTML',
    },
    {
      name: 'document.cookie',
      code: 'export const read = () => document.cookie',
    },
    {
      name: 'localStorage',
      code: "export const read = () => localStorage.getItem('a')",
    },
    {
      name: 'window.sessionStorage',
      code: "export const read = () => window.sessionStorage.getItem('a')",
    },
    {
      name: 'aria-label',
      code: "export const read = (el: Element) => el.getAttribute('aria-label')",
    },
  ])(
    'src/player/에서 $name을 읽으면 lint가 실패한다 — #23',
    async ({ code }) => {
      const rules = await lintAs('src/player/nfr8-probe.ts', code)
      expect(rules.length).toBeGreaterThan(0)
      expect(rules.every((rule) => rule.startsWith('no-restricted-'))).toBe(
        true,
      )
    },
    30_000,
  )

  it.each([
    {
      name: "getAttribute('aria-label')",
      code: "export const read = (el: Element) => el.getAttribute('aria-label')",
    },
    {
      name: 'aria-label 선택자 글자',
      code: 'export const pass = (el: Element) => el.closest(\'[aria-label="음소거"]\')',
    },
    {
      name: 'window.__NEXT_DATA__',
      code: 'export const read = () => (window as unknown as Record<string, unknown>).__NEXT_DATA__',
    },
    {
      name: "getElementById('__NEXT_DATA__')",
      code: "export const read = () => document.getElementById('__NEXT_DATA__')",
    },
    {
      name: 'script.textContent',
      code: 'export const read = (script: Element) => script.textContent',
    },
  ])(
    'src/player/tving-platform.ts에서 $name이면 lint가 실패한다 — FDH-409 #17',
    async ({ code }) => {
      const rules = await lintAs('src/player/tving-platform.ts', code)
      expect(rules.length).toBeGreaterThan(0)
      expect(rules.every((rule) => rule.startsWith('no-restricted-'))).toBe(
        true,
      )
    },
    30_000,
  )

  it.each([
    {
      name: "getElementById('__NEXT_DATA__')",
      code: "export const read = () => document.getElementById('__NEXT_DATA__')",
    },
    {
      name: 'script.textContent',
      code: 'export const read = (script: Element) => script.textContent',
    },
  ])(
    'src/player/tving-page-data.ts는 $name을 허용한다 — FDH-409 #17 · SD-37',
    async ({ code }) => {
      expect(await lintAs('src/player/tving-page-data.ts', code)).toEqual([])
    },
    30_000,
  )

  it.each([
    {
      name: 'window.__NEXT_DATA__',
      code: 'export const read = () => (window as unknown as Record<string, unknown>).__NEXT_DATA__',
      rule: 'no-restricted-syntax',
    },
    {
      name: 'el.innerText',
      code: 'export const read = (el: HTMLElement) => el.innerText',
      rule: 'no-restricted-properties',
    },
    {
      name: 'aria-label 선택자 글자',
      code: 'export const pass = (el: Element) => el.closest(\'[aria-label="음소거"]\')',
      rule: 'no-restricted-syntax',
    },
  ])(
    'src/player/tving-page-data.ts에서도 $name이면 lint가 실패한다 — FDH-409 #17 · SD-37',
    async ({ code, rule }) => {
      expect(await lintAs('src/player/tving-page-data.ts', code)).toEqual([
        rule,
      ])
    },
    30_000,
  )

  it('예외는 tving-page-data.ts 하나 — 다른 src/player 파일의 textContent·__NEXT_DATA__ 글자는 그대로 막는다 — SD-37', async () => {
    const pageData =
      "export const read = () => document.getElementById('__NEXT_DATA__')?.textContent"

    expect(await lintAs('src/player/tving-page-data.ts', pageData)).toEqual([])
    expect(await lintAs('src/player/tving-labels.ts', pageData)).toEqual(
      expect.arrayContaining([
        'no-restricted-syntax',
        'no-restricted-properties',
      ]),
    )
    expect(await lintAs('src/player/video-watcher.ts', pageData)).toEqual(
      expect.arrayContaining([
        'no-restricted-syntax',
        'no-restricted-properties',
      ]),
    )
  }, 30_000)

  it('src/player/tving-labels.ts는 aria-label 선택자 글자만 허용하고 ariaLabel 읽기는 막는다 — FDH-409 #17', async () => {
    const selector = 'export const SELECTOR = \'[aria-label="음소거"]\''
    const template =
      'export const of = (label: string) => `[aria-label="${label}"]`'
    const ariaLabel = 'export const read = (el: Element) => el.ariaLabel'

    expect(await lintAs('src/player/tving-labels.ts', selector)).toEqual([])
    expect(await lintAs('src/player/tving-labels.ts', template)).toEqual([])
    expect(await lintAs('src/player/tving-labels.ts', ariaLabel)).toEqual([
      'no-restricted-properties',
    ])
    expect(await lintAs('src/player/tving-platform.ts', template)).toEqual([
      'no-restricted-syntax',
    ])
  }, 30_000)

  it('data-uia 읽기는 막지 않고, src/player 밖은 이 규칙을 받지 않는다', async () => {
    const dataUia =
      "export const read = (el: Element) => el.getAttribute('data-uia')"
    const textContent = 'export const read = (el: Element) => el.textContent'

    expect(await lintAs('src/player/nfr8-probe.ts', dataUia)).toEqual([])
    expect(await lintAs('src/lib/nfr8-probe.ts', textContent)).toEqual([])
  }, 30_000)
})
