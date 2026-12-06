// [비공개] 플랫폼별 수집 구현(`netflix/`·`tving/`·`coupang-play/`)은 공개 저장소에서 제외했습니다.
// host 권한에 쓰는 출처만 여기 남깁니다.
const NETFLIX_PAGE_ORIGIN = 'https://www.netflix.com'
const NETFLIX_API_ORIGIN = 'https://web.prod.cloud.netflix.com'
const TVING_ORIGINS = ['https://api.tving.com', 'https://gw.tving.com'] as const
const COUPANG_PLAY_ORIGIN = 'https://www.coupangplay.com'

/**
 * 어드민 OTT 수집 확장의 매니페스트(MV3)와 모드별 값 (SPEC-FDH-230-ext §3.1·§3.2·§3.5, LD-9,
 * SPEC-FDH-409-admin §3.10, cowatch-extension#66 계약서 §5.1).
 *
 * 빌드 설정(`vite.config.ts`)이 이 파일로 `manifest.json`을 쓰고, 서비스 워커는 같은 버전으로 `hello`에
 * 답한다. `chrome` 전역을 쓰지 않는다 — 빌드(node)·팝업·테스트도 import한다.
 */

export type ExtensionMode = 'production' | 'development'

/** 매니페스트 `version`. 화면이 올리기 본문 `extensionVersion`에 싣는다(SPEC-265). */
export const EXTENSION_VERSION = '0.7.0'

/**
 * 공개키(DER, base64 한 줄). 확장 ID를 정한다 — 운영·개발 빌드가 같은 ID를 쓴다.
 * 개인키는 레포에 두지 않는다. 압축 해제 로드에는 필요 없다(LD-9).
 */
export const EXTENSION_KEY =
  'MIIBIjANBgkqhkiG9w0BAQEFAAOCAQ8AMIIBCgKCAQEA1Tua1k5JcvLMNzRQc/N+h3whcVfLoT0+1upaWIwG3fniIlkuppi85a7+ZOZnp0BAE82bK+FRMP9hWIvPi2tmpgvQMG2DvYRDHV7m5JW5b9yK6brBgy1ORTOZ0AH4wsmvTDfoyQ8L6EihWVSUCCRLI/FKkArlNpEub5x3zQ0y4hePjIpN9DcnEkV4DyNUqhiwsZ3pgxLsgdmdwDHyxoYCkjFto+LvVSHYU7Xw10CtF3Ss+e3IS8wvEtoYcdrRBv1GS3S+NckCFUMgmkVGcUs/TxTvT5yAoZltYn3NY50COP640v0GuiCnyR5DC8YcNpUtIvScEramYvXY2IPGloma3wIDAQAB'

/** `EXTENSION_KEY`가 정하는 확장 ID — 화면 상수 `NETFLIX_EXTENSION_ID`의 기본값과 같아야 한다(SPEC-266). */
export const EXTENSION_ID = 'nhakhfcmenccbpdephoefnneomcalcam'

/** 빌드한 서비스 워커 입구 파일. */
export const SERVICE_WORKER_FILE = 'background.js'

/** 툴바 팝업(빌드 루트). */
export const POPUP_FILE = 'popup.html'

/** 아이콘 크기 — `public/icons/icon-{size}.png`(Yris 로고 + 어드민 표시, `scripts/make-icons.py`). */
export const ICON_SIZES = [16, 32, 48, 128] as const

export function iconPath(size: (typeof ICON_SIZES)[number]): string {
  return `icons/icon-${size}.png`
}

export function extensionName(mode: ExtensionMode): string {
  return mode === 'development'
    ? 'Yris 어드민 OTT 수집 (개발)'
    : 'Yris 어드민 OTT 수집'
}

const ADMIN_ORIGIN = 'https://admin.example.com'

/** 개발 빌드만 받는 로컬 출처 — 포트를 보지 않는다(5173 dev·5174 시험대 모두). */
export const LOCAL_ORIGIN = 'http://localhost'

/** 포트를 받아 줄 화면 출처. 매니페스트 `externally_connectable`과 서비스 워커 재확인이 같은 목록을 쓴다. */
export function allowedOrigins(mode: ExtensionMode): readonly string[] {
  return mode === 'development' ? [ADMIN_ORIGIN, LOCAL_ORIGIN] : [ADMIN_ORIGIN]
}

export function buildManifest(mode: ExtensionMode) {
  const name = extensionName(mode)
  return {
    manifest_version: 3,
    name,
    version: EXTENSION_VERSION,
    key: EXTENSION_KEY,
    minimum_chrome_version: '116',
    background: { service_worker: SERVICE_WORKER_FILE, type: 'module' },
    icons: Object.fromEntries(ICON_SIZES.map((size) => [size, iconPath(size)])),
    action: {
      default_popup: POPUP_FILE,
      default_title: name,
      default_icon: { 16: iconPath(16), 32: iconPath(32) },
    },
    // 켜짐 여부 하나만 저장한다(SD-29). 탭·쿠키는 보지 않는다(NFR-1).
    permissions: ['storage'],
    // 넷플릭스 둘 + TVING 둘 + 쿠팡플레이 하나(SD-10). 회차 정보는 확장만 부른다(SPEC-FDH-409-admin §3.10).
    host_permissions: [
      `${NETFLIX_PAGE_ORIGIN}/*`,
      `${NETFLIX_API_ORIGIN}/*`,
      ...TVING_ORIGINS.map((origin) => `${origin}/*`),
      `${COUPANG_PLAY_ORIGIN}/*`,
    ],
    externally_connectable: {
      matches: allowedOrigins(mode).map((origin) => `${origin}/*`),
    },
  }
}
