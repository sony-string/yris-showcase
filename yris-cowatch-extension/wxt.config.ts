import { loadEnv } from 'vite'
import { defineConfig } from 'wxt'
import type { UserManifest } from 'wxt'
import tailwindcss from '@tailwindcss/vite'

/**
 * 개발 확장 키(계약 1-5) — RSA 키의 **공개키**만 둔다. 개인키는 레포에 두지 않는다.
 * 개발 확장 ID는 이 값에서 나온다(README에 적고, `src/manifest.test.ts`가 둘이 맞는지 본다).
 * 키를 바꿀 때는 이 한 줄과 README의 ID만 고친다.
 */
export const DEV_EXTENSION_KEY =
  'MIIBIjANBgkqhkiG9w0BAQEFAAOCAQ8AMIIBCgKCAQEAnq4xCC2U4YxQpGSHi5rU1T4inn8gtkPiq3tPqkTme29I9wFwPFkduQ3wGhhwD5Lg1oxTJfARd0ADKxtLrYhFoJ8J3f/uQfChFg9B/mgupOetUU/T9/+kKT7X76JO0EUMBEq1JLT4i530FLSmdNm40auoyyRLYxJRFwUuclw+PD1A2MJ4QjT6cCvhImUlAdrykbzZXWyKlMxlbRFaPZPrN696PniOYLZy8hmbwNCoUYRkWMf9q9245LGXQkqnCzfk1LjA9JpmgQcHnjPGea3gwB6vYuUdoPu0DvD9zW2om0F1GCBi+TzVUjbwtOQ6EM9H8ft9qBRYapLlgKtADbFcuQIDAQAB'

/** 넷플릭스 탭 스크립트·host 권한이 함께 쓰는 주소. */
const NETFLIX_MATCH = 'https://www.netflix.com/*'

/**
 * TVING 탭 스크립트(`entrypoints/tving.content.ts`)·host 권한이 함께 쓰는 주소(SPEC-FDH-409-extension §3.8 ·
 * ARCH-FDH-409 LD-10). 권한이 늘어 스토어 업데이트 때 확장이 꺼지는 것은 배포 몫(ARCH §7 후속).
 */
const TVING_MATCH = 'https://www.tving.com/*'

/**
 * 쿠팡플레이 탭 스크립트(`entrypoints/coupang-play.content.ts`)·host 권한이 함께 쓰는 주소
 * (cowatch-extension#66 계약 §8). TVING처럼 기본 권한이라 스토어 업데이트 때 확장이 꺼질 수 있다(배포 몫, 계약 §12).
 */
const COUPANG_PLAY_MATCH = 'https://www.coupangplay.com/*'

/** 크롬 주소 규칙은 포트를 보지 않아 포트 없는 한 줄이 모든 로컬 포트를 덮는다(SPEC §3.2). */
const LOCALHOST_MATCH = 'http://localhost/*'

/**
 * 확장 이름·설명은 크롬 표시 언어를 따른다 — 값은 `public/_locales/<언어>/messages.json`에 둔다.
 * 한국어 크롬은 `ko`, 그 밖은 기본 언어 `en`이다(패널 언어 기본값과 같은 규칙, `src/lib/i18n.ts`).
 */
const DEFAULT_LOCALE = 'en'
const EXTENSION_TITLE = '__MSG_extName__'

/**
 * 확장 아이콘 `public/icon/<크기>.png` — core-web `public/favicon-192.png`를 줄였다.
 * 128은 웹 스토어 규격을 겸한다. 툴바(action)는 16·32를 쓴다.
 */
const ICONS = {
  16: 'icon/16.png',
  32: 'icon/32.png',
  48: 'icon/48.png',
  128: 'icon/128.png',
}

function originMatch(baseUrl: string | undefined, name: string): string {
  if (!baseUrl)
    throw new Error(`${name}가 비어 있습니다 — .env.<모드> 파일을 확인하세요.`)
  return `${new URL(baseUrl).origin}/*`
}

/**
 * 모드별 매니페스트(SPEC-FDH-234-ext-shell §3.2). 권한을 바꾸는 PR은 이 함수와
 * `src/manifest.test.ts`의 목록을 함께 고친다(ARCH §7 — 권한을 나중에 더하면 확장이 꺼진다).
 *
 * host 권한은 두 API 변수에서, 외부 연결 주소는 웹 변수에서 만든다 — 주소를 두 벌 적지 않는다.
 */
function buildManifest(mode: string): UserManifest {
  const env = loadEnv(mode, process.cwd(), 'VITE_')
  const isDevelopment = mode === 'development'
  const devOnly = (value: string): string[] => (isDevelopment ? [value] : [])

  return {
    name: EXTENSION_TITLE,
    description: '__MSG_extDescription__',
    default_locale: DEFAULT_LOCALE,
    minimum_chrome_version: '116',
    permissions: ['sidePanel', 'storage', 'cookies'],
    host_permissions: [
      originMatch(env.VITE_API_BASE_URL, 'VITE_API_BASE_URL'),
      originMatch(env.VITE_COWATCH_API_BASE_URL, 'VITE_COWATCH_API_BASE_URL'),
      NETFLIX_MATCH,
      TVING_MATCH,
      COUPANG_PLAY_MATCH,
      ...devOnly(LOCALHOST_MATCH),
    ],
    externally_connectable: {
      matches: [
        originMatch(env.VITE_WEB_BASE_URL, 'VITE_WEB_BASE_URL'),
        ...devOnly(LOCALHOST_MATCH),
      ],
    },
    icons: ICONS,
    // 팝업을 두지 않는다 — 아이콘 클릭은 패널 열기다(`src/lib/start-background.ts`).
    action: {
      default_title: EXTENSION_TITLE,
      default_icon: { 16: ICONS[16], 32: ICONS[32] },
    },
    ...(isDevelopment ? { key: DEV_EXTENSION_KEY } : {}),
  }
}

// https://wxt.dev/api/config.html
export default defineConfig({
  srcDir: 'src',
  // 자동 import를 끈다 — conventions.md는 import를 눈에 보이게 쓰는 코드를 전제한다.
  imports: false,
  modules: ['@wxt-dev/module-react'],
  vite: () => ({ plugins: [tailwindcss()] }),
  manifest: ({ mode }) => buildManifest(mode),
  hooks: {
    // 전역 패널을 두지 않는다 — 패널은 탭마다 켠다(`src/lib/tab-panel.ts`). WXT가 패널 입구를
    // 보고 넣는 `side_panel.default_path`를 뺀다.
    'build:manifestGenerated': (_wxt, manifest) => {
      delete manifest.side_panel
    },
  },
})
