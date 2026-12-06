import { COWATCH_EXTENSION_ID } from '@/lib/cowatch-launch'
import { track } from '@/lib/analytics'
import { ensureBootSession } from '@/lib/boot-session'
import { isCoupangPlay, isTving, type OttProvider } from '@/lib/cowatch-ott'
import { useAuthStore } from '@/stores/auth-store'

/**
 * 같이보기 확장 확인·넘김 — 웹이 확장에 보내는 메시지 두 가지(`ping`·`open-room`)의 유일한 자리.
 *
 * 확인은 화면이 뜰 때 미리 보낸다. 클릭 순간에 응답을 기다리면 그 사이 사용자 활성화가 식어 확장이
 * 사이드 패널을 열지 못한다. 넘김은 응답을 기다리지 않고 보낸다 — 확장이 같은 방의 재전송을 멱등으로
 * 처리하므로 웹은 「패널 다시 열기」로만 다시 보낸다.
 *
 * `@types/chrome`을 들이지 않고, 쓰는 조각의 최소 타입만 여기 둔다.
 */

/**
 * 웹이 아는 확장 규약 번호 — 호환 판정은 {@link checkProtocol}. 2부터 TVING 방을, 3부터 쿠팡플레이 방을 안다
 * (LD-17, cowatch-extension#66). 웹 3은 확장 2·3·4를 `ready`로 받는다 — 쿠팡플레이를 아는 확장 4가 웹 2에서는
 * `web-outdated`(확장 ≥ 웹 + 2)로 빠지므로 올렸다. 대가로 아주 예전 확장 1은 `outdated`(업데이트 안내)다.
 */
export const COWATCH_PROTOCOL_VERSION = 3

/**
 * 회원이 아닌 사람(비회원·아직 신원 없음)이 쓰려면 확장이 이 규약 이상이어야 한다 — 2부터 비회원을 안다. 회원은
 * {@link checkProtocol}만 본다(예전 확장 1로도 된다).
 */
export const GUEST_MIN_PROTOCOL_VERSION = 2

/**
 * TVING 방을 쓰려면 확장이 이 규약 이상이어야 한다 — 3부터 TVING 탭에 붙는다(LD-17). 확장 SPEC(FDH-413)의 규약
 * 번호와 같아야 한다. 넷플릭스 방은 {@link checkProtocol}만 본다.
 */
export const TVING_MIN_PROTOCOL_VERSION = 3

/**
 * 쿠팡플레이 방을 쓰려면 확장이 이 규약 이상이어야 한다 — 4부터 쿠팡플레이 탭에 붙는다(cowatch-extension#66). 확장의
 * 규약 번호와 같아야 한다. 넷플릭스·TVING 방은 이 값을 보지 않는다.
 */
export const COUPANG_PLAY_MIN_PROTOCOL_VERSION = 4

/** 확인 응답을 기다리는 상한 — 넘으면 확장이 없거나 꺼진 것으로 본다. */
export const PROBE_TIMEOUT_MS = 1_000

/**
 * `ready` 확장 있음 · `missing` 없음·꺼짐 · `outdated` 확장이 뒤처짐(응답 모양이 다른 경우 포함) ·
 * `web-outdated` 웹이 뒤처짐 · `unsupported` PC 크롬 계열 아님 · `tving-outdated` 넷플릭스 방에는 되지만 TVING·
 * 쿠팡플레이를 모르는 확장 · `coupang-play-outdated` 넷플릭스·TVING 방에는 되지만 쿠팡플레이를 모르는 확장(둘 다
 * 방 OTT로 {@link probeForRoom}이 바꾼다)
 */
export type ProbeResult =
  | 'ready'
  | 'missing'
  | 'outdated'
  | 'web-outdated'
  | 'unsupported'
  | 'tving-outdated'
  | 'coupang-play-outdated'

/** 방 OTT로 바꾼 확인 결과 — `tving-outdated`·`coupang-play-outdated`가 없다. */
export type RoomProbeResult = Exclude<
  ProbeResult,
  'tving-outdated' | 'coupang-play-outdated'
>

/**
 * 확인 결과를 방 OTT 기준으로 바꾼다 — 방 OTT를 모르는 확장이면 `outdated`(업데이트 안내), 아는 확장이면
 * `ready`다. `tving-outdated`는 TVING·쿠팡플레이 방에서, `coupang-play-outdated`는 쿠팡플레이 방에서만
 * `outdated`이고, 넷플릭스 방·OTT를 모르는 방은 `ready`다. 다른 값은 그대로다.
 */
export function probeForRoom(
  result: ProbeResult,
  provider: OttProvider | null,
): RoomProbeResult {
  if (result === 'tving-outdated') {
    return isTving(provider) || isCoupangPlay(provider) ? 'outdated' : 'ready'
  }
  if (result === 'coupang-play-outdated') {
    return isCoupangPlay(provider) ? 'outdated' : 'ready'
  }
  return result
}

interface ChromeRuntime {
  sendMessage?: (
    extensionId: string,
    message: unknown,
    callback: (response: unknown) => void,
  ) => void
  lastError?: { message?: string }
}

interface UserAgentData {
  mobile?: boolean
}

function chromeRuntime(): ChromeRuntime | undefined {
  return (window as unknown as { chrome?: { runtime?: ChromeRuntime } }).chrome
    ?.runtime
}

/** 확장 ID — 호출 때마다 읽는다(빌드 상수를 모듈이 따로 붙잡지 않는다). */
export function cowatchExtensionId(): string {
  return COWATCH_EXTENSION_ID
}

/**
 * PC 크롬 계열인가 — 판별 정보(`userAgentData`)가 있고 모바일이 아닐 때만. 브랜드는 보지 않는다.
 * 파이어폭스·사파리는 판별 정보가 없어 아니다. 크롬에 최적화했고 웨일 등 다른 크롬 계열은 동작을
 * 보장하지 않는다(SD-4).
 */
export function isSupportedBrowser(): boolean {
  const data = (navigator as Navigator & { userAgentData?: UserAgentData })
    .userAgentData
  return data !== undefined && data.mobile === false
}

/**
 * 확장 규약 번호가 웹과 맞는가 — 웹과 확장은 각자 지금 규약과 바로 앞 규약을 받는다.
 *
 * 번호 차이가 1 이하면 서로 알아듣는다. 확장이 두 단계 이상 뒤처졌으면 확장을 업데이트해야 하고,
 * 웹이 두 단계 이상 뒤처졌으면 확장을 업데이트해도 풀리지 않아 페이지를 새로고침해야 한다 — 두 안내를
 * 나누려고 결과도 나눈다. 판정 결과로 웹이 스스로 새로고침하지는 않는다.
 */
export function checkProtocol(
  extVersion: number,
  webVersion: number = COWATCH_PROTOCOL_VERSION,
): 'ready' | 'outdated' | 'web-outdated' {
  if (extVersion <= webVersion - 2) return 'outdated'
  if (extVersion >= webVersion + 2) return 'web-outdated'
  return 'ready'
}

function isPingResponse(
  response: unknown,
): response is { installed: true; protocolVersion: number } {
  if (typeof response !== 'object' || response === null) return false
  const candidate = response as Record<string, unknown>
  return (
    candidate.installed === true &&
    typeof candidate.protocolVersion === 'number' &&
    Number.isInteger(candidate.protocolVersion)
  )
}

/**
 * 확장이 있는지 확인한다. 런타임이 없거나 확장 ID가 비었거나 콜백에 오류가 있으면 기다리지 않고
 * `missing`, 1초 안에 응답이 없어도 `missing`이다. 응답 모양이 다르면 `outdated`, 모양이 맞으면
 * {@link checkProtocol}이 가르고, 회원이 아닌데 비회원을 모르는 예전 확장이면 `outdated`다({@link judgeProtocol}).
 */
export function probeExtension(): Promise<ProbeResult> {
  if (!isSupportedBrowser()) return Promise.resolve('unsupported')
  const runtime = chromeRuntime()
  const extensionId = cowatchExtensionId()
  if (runtime?.sendMessage === undefined || extensionId === '') {
    return Promise.resolve('missing')
  }
  const sendMessage = runtime.sendMessage

  return new Promise((resolve) => {
    let isSettled = false
    function settle(result: ProbeResult) {
      if (isSettled) return
      isSettled = true
      clearTimeout(timer)
      resolve(result)
    }
    const timer = setTimeout(() => settle('missing'), PROBE_TIMEOUT_MS)
    try {
      sendMessage(extensionId, { type: 'ping' }, (response) => {
        // 콜백 안에서만 읽히는 값이다 — 확장이 없거나 받지 않으면 여기 오류가 실린다.
        if (chromeRuntime()?.lastError !== undefined) {
          settle('missing')
          return
        }
        if (!isPingResponse(response)) {
          settle('outdated')
          return
        }
        // 응답은 왔다 — 세션 확정을 기다리는 동안 1초 상한이 `missing`으로 덮지 않게 한다.
        clearTimeout(timer)
        void judgeProtocol(response.protocolVersion).then(settle)
      })
    } catch {
      settle('missing')
    }
  })
}

/**
 * 규약 판정 — {@link checkProtocol}이 통과시킨 예전 확장(비회원을 모름)이면 회원이 아닐 때만 업데이트를 안내한다.
 * 회원 여부는 부팅 세션이 확정된 뒤에 본다(확정 전에는 회원도 토큰이 비어 있다). 통과한 확장이 TVING을 모르면
 * `tving-outdated`, TVING은 알지만 쿠팡플레이를 모르면 `coupang-play-outdated`다(방 OTT를 아는 자리가
 * {@link probeForRoom}으로 바꾼다).
 */
async function judgeProtocol(version: number): Promise<ProbeResult> {
  const result = checkProtocol(version)
  if (result !== 'ready') return result
  if (version < GUEST_MIN_PROTOCOL_VERSION) {
    await ensureBootSession(true)
    if (useAuthStore.getState().accessToken === null) return 'outdated'
  }
  if (version < TVING_MIN_PROTOCOL_VERSION) return 'tving-outdated'
  if (version < COUPANG_PLAY_MIN_PROTOCOL_VERSION)
    return 'coupang-play-outdated'
  return 'ready'
}

/**
 * 확장에 방을 넘긴다 — 응답을 기다리지 않는다. 방 OTT 주소에 파라미터를 붙이지 않는다.
 *
 * @param ottUrl 방 스냅샷의 방 OTT 주소, 아직 없으면 null(확장이 입장 응답에서 다시 읽는다)
 */
export function sendOpenRoom(roomId: string, ottUrl: string | null): void {
  const runtime = chromeRuntime()
  const extensionId = cowatchExtensionId()
  if (runtime?.sendMessage === undefined || extensionId === '') return
  try {
    runtime.sendMessage(
      extensionId,
      { type: 'open-room', roomId, ottUrl },
      () => {
        // 읽어서 버린다 — 읽지 않은 오류는 크롬이 콘솔 경고로 남긴다.
        void chromeRuntime()?.lastError
      },
    )
  } catch {
    // 보내기가 막혀도 웹이 할 수 있는 일이 없다 — 「패널 다시 열기」가 재시도 자리다.
  }
}

/**
 * 지금 사용자 활성화가 살아 있는가 — 식었으면 확장이 사이드 패널을 열지 못한다. 판별 API가 없는
 * 환경은 보낸다.
 */
export function hasTransientActivation(): boolean {
  return (
    (navigator as Navigator & { userActivation?: { isActive: boolean } })
      .userActivation?.isActive ?? true
  )
}

/** 넘김 결과 — `done` 보냈음 · `expired` 활성화가 식어 보내지 않았음(다음 클릭에 보낸다). */
export type HandoffOutcome = 'done' | 'expired'

/**
 * 활성화가 살아 있으면 방을 넘기고, 식었으면 보내지 않는다. 클릭 처리 안에서만 부른다.
 *
 * `skipActivation`은 로그인에서 돌아온 자동 참여만 쓴다 — 확장 띠 「로그인」이면 패널에서 눌러 온 길이라 패널이 이미
 * 열려 있고 방 OTT 탭과 방의 짝도 남아 있어, 확장이 활성화가 필요한 패널 열기 없이 그 방으로 돌아온다.
 */
export function handOffRoom(
  roomId: string,
  ottUrl: string | null,
  options: { skipActivation?: boolean } = {},
): HandoffOutcome {
  if (options.skipActivation !== true && !hasTransientActivation()) {
    track('cowatch_extension_open', { open_result: 'expired' })
    return 'expired'
  }
  sendOpenRoom(roomId, ottUrl)
  track('cowatch_extension_open', { open_result: 'sent' })
  return 'done'
}
