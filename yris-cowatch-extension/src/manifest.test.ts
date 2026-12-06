// @vitest-environment node
import { mkdtempSync, readFileSync, rmSync } from 'node:fs'
import { tmpdir } from 'node:os'
import { join } from 'node:path'
import { afterAll, beforeAll, describe, expect, it } from 'vitest'
import { createHash } from 'node:crypto'
import { build } from 'wxt'
import { DEV_EXTENSION_KEY } from '../wxt.config'

/**
 * 매니페스트 스냅샷(SPEC-FDH-234-ext-shell §2 「매니페스트와 권한」 · §3.2 · ARCH §7).
 *
 * WXT로 두 모드를 실제로 빌드하고 산출 `manifest.json`의 권한 표면을 아래 목록과 견준다.
 * **권한을 바꾸는 PR은 이 목록과 `wxt.config.ts`를 함께 고친다** — 첫 스토어 배포 뒤 권한이
 * 늘면 사용자 확장이 꺼진다(ARCH §7). 탭 스크립트는 격리 공간이다. 넷플릭스 페이지 공간(MAIN world)
 * 스크립트(FDH-280)는 [비공개] 공개 저장소에서 제외했습니다.
 */

type Manifest = Record<string, unknown>

/** 크롬 확장 ID = 공개키(DER) SHA-256 앞 16바이트를 16진수 한 자리마다 a~p로 바꾼 값. */
function extensionIdFromKey(key: string): string {
  const hex = createHash('sha256')
    .update(Buffer.from(key, 'base64'))
    .digest('hex')
    .slice(0, 32)
  return [...hex]
    .map((digit) => String.fromCharCode(97 + parseInt(digit, 16)))
    .join('')
}

/** 권한 표면 — 탭 스크립트는 파일 경로(`js`·`css`) 말고 칸 전부를 본다(새 칸이 끼면 깨진다). */
function permissionSurface(manifest: Manifest) {
  const contentScripts = (manifest.content_scripts ?? []) as Record<
    string,
    unknown
  >[]
  return {
    permissions: manifest.permissions,
    optional_permissions: manifest.optional_permissions,
    host_permissions: manifest.host_permissions,
    optional_host_permissions: manifest.optional_host_permissions,
    externally_connectable: manifest.externally_connectable,
    content_scripts: contentScripts.map((script) =>
      Object.fromEntries(
        Object.entries(script).filter(([key]) => key !== 'js' && key !== 'css'),
      ),
    ),
    web_accessible_resources: manifest.web_accessible_resources,
    side_panel: manifest.side_panel,
    action: manifest.action,
    minimum_chrome_version: manifest.minimum_chrome_version,
    key: manifest.key,
  }
}

const NETFLIX = 'https://www.netflix.com/*'
const TVING = 'https://www.tving.com/*'
const COUPANG_PLAY = 'https://www.coupangplay.com/*'
const SHARED = {
  permissions: ['sidePanel', 'storage', 'cookies'],
  optional_permissions: undefined,
  optional_host_permissions: undefined,
  // 빌드 결과 순서(SPEC-FDH-409-extension §3.8).
  content_scripts: [
    // 쿠팡플레이 탭 스크립트 — 확장 격리 공간, 페이지 공간 스크립트 없음(cowatch-extension#66).
    { matches: [COUPANG_PLAY], run_at: 'document_idle' },
    // [비공개] 넷플릭스 페이지 공간(MAIN world) 스크립트 항목은 공개 저장소에서 제외했습니다.
    // 탭 스크립트(플레이어 어댑터) — 확장 격리 공간.
    { matches: [NETFLIX], run_at: 'document_idle' },
    // TVING 탭 스크립트 — 확장 격리 공간, 페이지 공간 스크립트 없음.
    { matches: [TVING], run_at: 'document_idle' },
  ],
  web_accessible_resources: undefined,
  // 전역 패널 없음 — 패널은 탭마다 켠다(`lib/tab-panel.ts`).
  side_panel: undefined,
  action: {
    default_title: '__MSG_extName__',
    default_icon: { 16: 'icon/16.png', 32: 'icon/32.png' },
  },
  minimum_chrome_version: '116',
}

/** 확장 아이콘(`public/icon/`) — 128은 웹 스토어 규격을 겸한다. */
const EXPECTED_ICONS = {
  16: 'icon/16.png',
  32: 'icon/32.png',
  48: 'icon/48.png',
  128: 'icon/128.png',
}

const EXPECTED_PRODUCTION = {
  ...SHARED,
  host_permissions: [
    'https://api.yris.live/*',
    'https://cowatch.yris.live/*',
    NETFLIX,
    TVING,
    COUPANG_PLAY,
  ],
  externally_connectable: { matches: ['https://yris.live/*'] },
  key: undefined,
}

const EXPECTED_DEVELOPMENT = {
  ...SHARED,
  host_permissions: [
    'http://localhost:8080/*',
    'http://localhost:8082/*',
    NETFLIX,
    TVING,
    COUPANG_PLAY,
    'http://localhost/*',
  ],
  externally_connectable: {
    matches: ['http://localhost:5173/*', 'http://localhost/*'],
  },
  key: DEV_EXTENSION_KEY,
}

const outDir = mkdtempSync(join(tmpdir(), 'yris-manifest-'))
const manifests: Record<'production' | 'development', Manifest> = {
  production: {},
  development: {},
}

/** 모드별 확장 산출 폴더(`manifest.json`과 public 파일이 놓이는 곳). */
function chromeDir(mode: 'production' | 'development'): string {
  const suffix = mode === 'development' ? '-dev' : ''
  return join(outDir, mode, `chrome-mv3${suffix}`)
}

async function buildManifest(mode: 'production' | 'development') {
  await build({ mode, outDir: join(outDir, mode), logger: silentLogger() })
  const path = join(chromeDir(mode), 'manifest.json')
  return JSON.parse(readFileSync(path, 'utf8')) as Manifest
}

function silentLogger() {
  const noop = () => {}
  return {
    debug: noop,
    log: noop,
    info: noop,
    warn: noop,
    error: noop,
    fatal: noop,
    success: noop,
    level: 0,
  }
}

/** WXT는 빌드 때 `.env.<모드>`를 `process.env`에 싣는다 — 다음 모드의 `loadEnv`를 덮지 않게 비운다. */
function clearViteEnv(): void {
  for (const key of Object.keys(process.env)) {
    if (key.startsWith('VITE_')) Reflect.deleteProperty(process.env, key)
  }
}

beforeAll(async () => {
  // Vitest `test.env`가 심은 `VITE_*`도 빌드 동안만 걷었다가 되돌린다.
  const saved = Object.entries(process.env).filter(([key]) =>
    key.startsWith('VITE_'),
  )
  try {
    clearViteEnv()
    manifests.production = await buildManifest('production')
    clearViteEnv()
    manifests.development = await buildManifest('development')
  } finally {
    clearViteEnv()
    for (const [key, value] of saved) process.env[key] = value
  }
}, 60_000)

afterAll(() => rmSync(outDir, { recursive: true, force: true }))

describe('manifest', () => {
  it('운영 빌드는 권한 3개·host 5개·외부 연결 1개·탭 스크립트 3개(격리 3)이고 key·web_accessible_resources가 없다 — #1 · FDH-409 #62 · cowatch-extension#66', () => {
    expect(permissionSurface(manifests.production)).toEqual(EXPECTED_PRODUCTION)
  })

  it('개발 빌드는 운영 값에 key와 http://localhost/* 두 곳이 더해진다 — #2 · FDH-409 #62', () => {
    expect(permissionSurface(manifests.development)).toEqual(
      EXPECTED_DEVELOPMENT,
    )
  })

  it('개발 확장 ID는 매니페스트 key에서 나오고 README에 같은 ID가 적혀 있다 — #2', () => {
    const id = extensionIdFromKey(manifests.development.key as string)
    const readme = readFileSync(join(process.cwd(), 'README.md'), 'utf8')

    expect(readme).toContain(id)
  })

  it('두 모드 모두 아이콘 16·32·48·128을 싣고 각 파일이 그 크기의 PNG로 빌드에 들어간다', () => {
    for (const mode of ['production', 'development'] as const) {
      expect(manifests[mode].icons).toEqual(EXPECTED_ICONS)
      for (const [size, path] of Object.entries(EXPECTED_ICONS)) {
        const png = readFileSync(join(chromeDir(mode), path))
        // PNG IHDR — 너비·높이는 16·20바이트째 big-endian.
        expect([png.readUInt32BE(16), png.readUInt32BE(20)]).toEqual([
          Number(size),
          Number(size),
        ])
      }
    }
  })

  it('두 모드 모두 이름·설명·툴바 제목을 크롬 표시 언어로 고르고, en·ko 문구 파일이 빌드에 들어간다', () => {
    const expected: Record<string, Record<string, string>> = {
      en: {
        extName: 'YRIS Watch Together',
        extDescription:
          'Shows your YRIS Watch Together room in a panel next to Netflix.',
      },
      ko: {
        extName: 'YRIS 같이보기',
        extDescription: '넷플릭스 옆 패널에서 YRIS 같이보기 방을 보여 줍니다.',
      },
    }
    for (const mode of ['production', 'development'] as const) {
      const manifest = manifests[mode]
      expect(manifest.name).toBe('__MSG_extName__')
      expect(manifest.description).toBe('__MSG_extDescription__')
      expect(manifest.default_locale).toBe('en')
      for (const [locale, messages] of Object.entries(expected)) {
        const path = join(chromeDir(mode), '_locales', locale, 'messages.json')
        const file = JSON.parse(readFileSync(path, 'utf8')) as Record<
          string,
          { message: string }
        >
        expect(
          Object.fromEntries(
            Object.entries(file).map(([key, value]) => [key, value.message]),
          ),
        ).toEqual(messages)
        // 크롬 웹 스토어 요약 한도.
        expect(file.extDescription?.message.length).toBeLessThanOrEqual(132)
      }
    }
  })

  it('매니페스트에 tabs를 더하면 스냅샷 비교가 실패한다 — #3', () => {
    const withTabs = {
      ...manifests.production,
      permissions: [...(manifests.production.permissions as string[]), 'tabs'],
    }
    expect(() =>
      expect(permissionSurface(withTabs)).toEqual(EXPECTED_PRODUCTION),
    ).toThrow()
  })

  it('격리 탭 스크립트에 world MAIN을 넣으면 스냅샷 비교가 실패한다 — #80', () => {
    const scripts = manifests.production.content_scripts as Record<
      string,
      unknown
    >[]
    const inMainWorld = {
      ...manifests.production,
      content_scripts: scripts.map((script) => ({ ...script, world: 'MAIN' })),
    }
    expect(() =>
      expect(permissionSurface(inMainWorld)).toEqual(EXPECTED_PRODUCTION),
    ).toThrow()
  })
})
