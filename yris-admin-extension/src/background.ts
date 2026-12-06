// 규약 스키마를 만들기 전에 Zod의 eval 확인을 끈다 — 맨 위에 둔다(`zod-jitless.ts`).
import './zod-jitless'
import {
  createConnectionHandler,
  createDisableSignal,
  createKeepAlive,
} from './connection'
import { createEnabledSwitch } from './enabled'
import { EXTENSION_VERSION } from './manifest'

/**
 * 어드민 OTT 수집 확장 서비스 워커 입구 (SPEC-FDH-230-ext, SD-28·SD-29, SPEC-FDH-409-admin,
 * cowatch-extension#66).
 *
 * `chrome` 전역은 여기서만 쓴다(팝업 입구 말고). 리스너는 최상위에서 바로 건다 — 잠든 서비스 워커가
 * 연결·저장소 변경·브라우저 시작 이벤트로 깨어날 때 첫 실행 안에 걸려 있어야 그 이벤트를 받는다.
 */
const enabledSwitch = createEnabledSwitch({
  storage: chrome.storage.local,
  onChanged: chrome.storage.onChanged,
  badge: chrome.action,
})
const disabled = createDisableSignal()

chrome.runtime.onConnectExternal.addListener(
  createConnectionHandler({
    allowedOrigins: __YRIS_ALLOWED_ORIGINS__,
    version: EXTENSION_VERSION,
    fetch: (input, init) => fetch(input, init),
    keepAlive: createKeepAlive(() => {
      chrome.runtime.getPlatformInfo().catch(() => undefined)
    }),
    log: {
      // 응답 국가 줄은 관리자가 기본 설정 콘솔에서 읽는다(README 「확인」, 검증 V1). 크롬 개발자 도구는
      // `console.debug`를 Verbose로 보고 기본으로 숨기므로 info로 낸다.
      debug: (message) => console.info(message),
      warn: (message) => console.warn(message),
    },
    isEnabled: () => enabledSwitch.isEnabled(),
    disabled,
  }),
)

// 팝업에서 끄면 진행 중인 작업을 모두 끊는다(즉시 멈춤, SD-29). 배지는 팝업도 맞추지만 여기서도 맞춘다.
enabledSwitch.onChange((enabled) => {
  if (!enabled) {
    disabled.fire()
  }
  void syncBadgeQuietly()
})

// 배지는 브라우저를 다시 열면 지워진다 — 깨어날 때마다 저장된 값으로 다시 붙인다.
chrome.runtime.onStartup.addListener(() => void syncBadgeQuietly())
chrome.runtime.onInstalled.addListener(() => void syncBadgeQuietly())
void syncBadgeQuietly()

async function syncBadgeQuietly() {
  try {
    await enabledSwitch.syncBadge()
  } catch {
    // 배지는 보조 표시다 — 못 붙여도 수집 판정은 저장소 값으로 한다.
  }
}
