import { mkdtemp, readFile, rm } from 'node:fs/promises'
import { tmpdir } from 'node:os'
import { join } from 'node:path'
import { fileURLToPath, URL } from 'node:url'
import { build } from 'vite'
import { afterAll, beforeAll, describe, expect, it } from 'vitest'
import {
  EXTENSION_ID,
  EXTENSION_KEY,
  ICON_SIZES,
  iconPath,
  POPUP_FILE,
  SERVICE_WORKER_FILE,
  type ExtensionMode,
} from './manifest'

/**
 * 빌드 결과 — 실제로 `vite.config.ts`로 두 모드를 빌드해 `manifest.json`·서비스 워커·팝업·아이콘을 본다
 * (SPEC-FDH-230-ext §4 케이스 1~3·40, §3.1·§3.5 · SPEC-FDH-409-admin X15, §3.10 ·
 * cowatch-extension#66 계약서 §5.1).
 */

const CONFIG_FILE = fileURLToPath(new URL('../vite.config.ts', import.meta.url))

interface Built {
  readonly outDir: string
  readonly manifest: Record<string, unknown>
  /** 서비스 워커에 박힌 허용 출처 목록. */
  readonly origins: string[]
}

let workDir: string
const built = {} as Record<ExtensionMode, Built>

async function buildMode(mode: ExtensionMode): Promise<Built> {
  const outDir = join(workDir, mode)
  await build({
    configFile: CONFIG_FILE,
    mode,
    logLevel: 'silent',
    build: { outDir, emptyOutDir: true },
  })
  const manifest = JSON.parse(
    await readFile(join(outDir, 'manifest.json'), 'utf8'),
  ) as Record<string, unknown>
  const worker = await readFile(join(outDir, SERVICE_WORKER_FILE), 'utf8')
  const list = /allowedOrigins: (\[[^\]]*\])/.exec(worker)?.[1]
  if (list === undefined) {
    throw new Error('allowedOrigins not found in the built service worker')
  }
  return { outDir, manifest, origins: JSON.parse(list) as string[] }
}

/** 크롬의 확장 ID 계산 — 공개키 DER의 SHA-256 앞 32자리 16진수를 `0-9a-f` → `a-p`로 바꾼다. */
async function extensionIdOf(key: string): Promise<string> {
  const der = Uint8Array.from(atob(key), (char) => char.charCodeAt(0))
  const digest = new Uint8Array(await crypto.subtle.digest('SHA-256', der))
  return Array.from(digest.slice(0, 16), (byte) =>
    byte.toString(16).padStart(2, '0'),
  )
    .join('')
    .replace(/[0-9a-f]/g, (digit) =>
      String.fromCharCode(97 + Number.parseInt(digit, 16)),
    )
}

beforeAll(async () => {
  workDir = await mkdtemp(join(tmpdir(), 'yris-admin-ext-'))
  built.production = await buildMode('production')
  built.development = await buildMode('development')
}, 60_000)

afterAll(async () => {
  await rm(workDir, { recursive: true, force: true })
})

describe('매니페스트', () => {
  it('케이스 1·X15 — 운영 빌드 권한 표면: permissions는 storage 하나, host_permissions 다섯(넷플릭스 둘·TVING 둘·쿠팡플레이 하나), matches 하나, 팝업과 아이콘 넷, 0.7.0', () => {
    expect(built.production.manifest).toStrictEqual({
      manifest_version: 3,
      name: 'Yris 어드민 OTT 수집',
      version: '0.7.0',
      key: EXTENSION_KEY,
      minimum_chrome_version: '116',
      background: { service_worker: 'background.js', type: 'module' },
      icons: {
        16: 'icons/icon-16.png',
        32: 'icons/icon-32.png',
        48: 'icons/icon-48.png',
        128: 'icons/icon-128.png',
      },
      action: {
        default_popup: 'popup.html',
        default_title: 'Yris 어드민 OTT 수집',
        default_icon: { 16: 'icons/icon-16.png', 32: 'icons/icon-32.png' },
      },
      permissions: ['storage'],
      host_permissions: [
        'https://www.netflix.com/*',
        'https://web.prod.cloud.netflix.com/*',
        'https://api.tving.com/*',
        'https://gw.tving.com/*',
        'https://www.coupangplay.com/*',
      ],
      externally_connectable: { matches: ['https://admin.example.com/*'] },
    })
    expect(built.production.origins).toStrictEqual(['https://admin.example.com'])
  })

  it('매니페스트 version은 package.json version과 같다(릴리스 태그 검사의 기준)', async () => {
    const packageJson = JSON.parse(
      await readFile(
        fileURLToPath(new URL('../package.json', import.meta.url)),
        'utf8',
      ),
    ) as { version: string }

    expect(built.production.manifest.version).toBe(packageJson.version)
  })

  it('케이스 2·X15 — 두 빌드의 key가 같고 계산한 ID가 nhakhfcmenccbpdephoefnneomcalcam', async () => {
    expect(built.production.manifest.key).toBe(EXTENSION_KEY)
    expect(built.development.manifest.key).toBe(EXTENSION_KEY)
    expect(await extensionIdOf(EXTENSION_KEY)).toBe(EXTENSION_ID)
    expect(EXTENSION_ID).toBe('nhakhfcmenccbpdephoefnneomcalcam')
  })

  it('케이스 3 — 개발 빌드만 matches·출처 목록에 http://localhost, 이름 뒤 (개발)', () => {
    const { manifest, origins } = built.development

    expect(manifest.name).toBe('Yris 어드민 OTT 수집 (개발)')
    expect(manifest.externally_connectable).toStrictEqual({
      matches: ['https://admin.example.com/*', 'http://localhost/*'],
    })
    expect(origins).toStrictEqual([
      'https://admin.example.com',
      'http://localhost',
    ])
    expect(manifest.action).toMatchObject({
      default_title: 'Yris 어드민 OTT 수집 (개발)',
    })
    expect({
      ...manifest,
      name: null,
      action: null,
      externally_connectable: null,
    }).toStrictEqual({
      ...built.production.manifest,
      name: null,
      action: null,
      externally_connectable: null,
    })

    const production = built.production
    expect(String(production.manifest.name)).not.toContain('(개발)')
    expect(JSON.stringify(production.manifest)).not.toContain('localhost')
    expect(production.origins).not.toContain('http://localhost')
  })
})

/** PNG 머리(IHDR)의 가로·세로. */
function pngSize(bytes: Buffer): [number, number] {
  expect(bytes.subarray(1, 4).toString('ascii')).toBe('PNG')
  return [bytes.readUInt32BE(16), bytes.readUInt32BE(20)]
}

describe('팝업·아이콘', () => {
  it.each(['production', 'development'] as const)(
    '케이스 40·X15 — %s 빌드에 아이콘 넷이 이름과 같은 크기로 있고 popup.html이 팝업 스크립트(세 OTT 문구)를 부른다',
    async (mode) => {
      const { outDir } = built[mode]
      for (const size of ICON_SIZES) {
        const icon = await readFile(join(outDir, iconPath(size)))
        expect(pngSize(icon)).toStrictEqual([size, size])
      }
      const popup = await readFile(join(outDir, POPUP_FILE), 'utf8')
      const script = /<script type="module"[^>]* src="([^"]+)"/.exec(popup)?.[1]
      expect(script).toBeDefined()
      const code = await readFile(join(outDir, String(script)), 'utf8')
      expect(code).toContain('넷플릭스·TVING·쿠팡플레이 수집')
      expect(code).toContain(
        '어드민 화면에서 넷플릭스·TVING·쿠팡플레이를 읽을 수 있어요',
      )
      expect(popup).toContain('<title>Yris 어드민 OTT 수집</title>')
    },
  )
})
