#!/usr/bin/env node
/**
 * 경로: scripts/assert-css-layer-order.mjs
 *
 * 빌드 산출물의 `@layer` 순서가 `src/styles.css`의 선언 순서와 일치하는지 검사한다.
 *
 * 왜 필요한가 — 빌드 파이프라인이 `@layer a, b, c;` **선언문을 제거**하고 물리적
 * 첫 등장 순서로 대체한다. 그래서 dev(선언 기준)와 prod(물리 순서 기준)의 캐스케이드
 * 근거가 서로 다르다. 지금은 둘이 우연히 일치하지만, `styles.css` 아래쪽에
 * `@layer components { ... }`를 인라인으로 붙이는 식의 변경이 들어오면
 * **dev에서는 멀쩡하고 prod에서만 캐스케이드가 뒤집힌다**. 이 스크립트가 그 갭을 막는다.
 *
 * 기대 순서는 하드코딩하지 않고 `src/styles.css`의 선언문에서 읽는다 — 정본이 하나여야
 * 순서를 바꿀 때 이 파일을 같이 고치는 걸 잊어도 검사가 따라온다.
 */
import { readdirSync, readFileSync, existsSync } from 'node:fs'
import { join, dirname } from 'node:path'
import { fileURLToPath } from 'node:url'

const root = join(dirname(fileURLToPath(import.meta.url)), '..')
const sourcePath = join(root, 'src/styles.css')
const assetsDir = join(root, 'dist/assets')

function fail(message) {
  console.error(`\n[css-layer-order] ${message}\n`)
  process.exit(1)
}

// 1. 기대 순서 — src/styles.css 의 `@layer a, b, c;` 선언문
const source = readFileSync(sourcePath, 'utf8')
const declaration = source.match(/@layer\s+([^;{]+);/)
if (!declaration) {
  fail(
    `src/styles.css 에 \`@layer a, b, c;\` 선언문이 없다. 레이어 순서 보증이 사라졌다.`,
  )
}
const expected = declaration[1]
  .split(',')
  .map((name) => name.trim())
  .filter(Boolean)

// 2. 실제 순서 — 빌드 산출물의 `@layer <name> {` 첫 등장 순서
if (!existsSync(assetsDir)) {
  fail(`${assetsDir} 가 없다. \`vite build\` 를 먼저 돌려야 한다.`)
}
const cssFiles = readdirSync(assetsDir).filter((name) => name.endsWith('.css'))
if (cssFiles.length === 0) {
  fail(`dist/assets 에 CSS 산출물이 없다.`)
}

let checked = 0
for (const file of cssFiles) {
  const css = readFileSync(join(assetsDir, file), 'utf8')

  // 블록형 `@layer x {` 과 선언형 `@layer x;` / `@layer x, y;` 를 모두 센다 —
  // 빈 레이어는 블록 없이 선언문만 남는데(예: `@layer components;`) 그것도 순서를 잡는다.
  const seen = []
  for (const match of css.matchAll(/@layer\s+([^;{]+)([;{])/g)) {
    for (const name of match[1].split(',')) {
      const trimmed = name.trim()
      if (trimmed && !seen.includes(trimmed)) seen.push(trimmed)
    }
  }

  // 우리가 선언한 레이어만 본다 — Tailwind 자체 `@layer properties` 같은 건 관심 밖이다.
  const actual = seen.filter((name) => expected.includes(name))
  if (actual.length === 0) continue
  checked += 1

  const expectedPresent = expected.filter((name) => actual.includes(name))
  const same =
    actual.length === expectedPresent.length &&
    actual.every((name, i) => name === expectedPresent[i])

  if (!same) {
    fail(
      `dist/assets/${file} 의 @layer 순서가 src/styles.css 선언과 다르다.\n` +
        `  선언(src/styles.css): ${expectedPresent.join(' → ')}\n` +
        `  산출물(첫 등장 순서): ${actual.join(' → ')}\n` +
        `  → import 순서를 선언 순서에 맞춰라. 빌드 후엔 선언문이 사라지므로 ` +
        `import 순서만이 캐스케이드를 결정한다.`,
    )
  }

  const missing = expected.filter((name) => !actual.includes(name))
  if (missing.length > 0) {
    console.log(
      `[css-layer-order] ${file}: 산출물에 없는 선언 레이어 — ${missing.join(', ')} (비어 있어 생략됨, 정상)`,
    )
  }
}

if (checked === 0) {
  fail(
    `빌드 산출물 어디에도 선언된 레이어(${expected.join(', ')})가 없다. import가 빠졌는지 확인해라.`,
  )
}

console.log(`[css-layer-order] OK — ${expected.join(' → ')}`)
