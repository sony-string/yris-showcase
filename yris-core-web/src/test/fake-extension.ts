/**
 * 테스트용 가짜 같이보기 확장과 브라우저 신호 — `window.chrome.runtime.sendMessage`, 지원 브라우저 판별
 * (`navigator.userAgentData`), 사용자 활성화(`navigator.userActivation`)를 심고 걷는다.
 *
 * jsdom에는 셋 다 없다. 그래서 아무것도 심지 않으면 「PC 크롬 계열 아님」이다.
 *
 * 확인(`ping`)과 업데이트 요청(`request-update`)은 각자 응답 동작을 갖는다. 확인 동작은 심은 뒤에도
 * {@link setPingBehavior}로 바꿀 수 있다 — 설치 안내가 떠 있는 동안 확장을 설치·삭제·업데이트하는
 * 흐름을 흉내 낸다.
 */

export interface SentExtensionMessage {
  extensionId: string
  message: { type?: string; roomId?: string; ottUrl?: string | null }
}

/** 확장의 응답 동작 — 곧바로(또는 늦게) 답함 · 답하지 않음 · 콜백에 오류를 실음. */
export type ReplyBehavior =
  | { kind: 'reply'; response: unknown; delayMs?: number }
  | { kind: 'silent' }
  | { kind: 'lastError' }

interface FakeRuntime {
  sendMessage: (
    extensionId: string,
    message: SentExtensionMessage['message'],
    callback?: (response: unknown) => void,
  ) => void
  lastError?: { message: string }
}

const sent: SentExtensionMessage[] = []

const DEFAULT_PING: ReplyBehavior = {
  kind: 'reply',
  response: { installed: true, protocolVersion: 2 },
}

let pingBehavior: ReplyBehavior = DEFAULT_PING

/**
 * 가짜 확장을 심는다 — 기본은 규약 버전 1로 곧바로 답하는 설치된 확장이다.
 *
 * @param update `request-update`의 응답 동작 — 기본은 「새 버전 없음」으로 곧바로 답한다
 */
export function installTestExtension(
  ping: ReplyBehavior = DEFAULT_PING,
  update: ReplyBehavior = {
    kind: 'reply',
    response: { status: 'no_update' },
  },
): SentExtensionMessage[] {
  pingBehavior = ping
  const runtime: FakeRuntime = {
    sendMessage: (extensionId, message, callback) => {
      sent.push({ extensionId, message })
      if (message.type === 'ping') {
        answer(runtime, pingBehavior, callback)
        return
      }
      if (message.type === 'request-update') {
        answer(runtime, update, callback)
        return
      }
      callback?.(undefined)
    },
  }
  ;(window as unknown as { chrome?: { runtime: FakeRuntime } }).chrome = {
    runtime,
  }
  return sent
}

function answer(
  runtime: FakeRuntime,
  behavior: ReplyBehavior,
  callback: ((response: unknown) => void) | undefined,
): void {
  if (behavior.kind === 'silent') return
  if (behavior.kind === 'lastError') {
    runtime.lastError = { message: 'Could not establish connection.' }
    callback?.(undefined)
    delete runtime.lastError
    return
  }
  const reply = () => callback?.(behavior.response)
  if (behavior.delayMs === undefined) {
    queueMicrotask(reply)
  } else {
    setTimeout(reply, behavior.delayMs)
  }
}

/** 심은 확장의 확인 응답을 바꾼다 — 다음 확인부터 새 동작으로 답한다. */
export function setPingBehavior(behavior: ReplyBehavior): void {
  pingBehavior = behavior
}

/** 이때까지 확장에 보낸 메시지 중 한 종류만. */
export function sentOfType(
  type: 'ping' | 'open-room' | 'request-update',
): SentExtensionMessage[] {
  return sent.filter((entry) => entry.message.type === type)
}

/** PC 크롬(또는 다른 브라우저)처럼 보이게 한다. 인자를 주지 않으면 PC 크롬이다. */
export function setUserAgentData(
  data: { brands: string[]; mobile: boolean } = {
    brands: ['Chromium', 'Google Chrome'],
    mobile: false,
  },
): void {
  Object.defineProperty(navigator, 'userAgentData', {
    configurable: true,
    value: {
      brands: data.brands.map((brand) => ({ brand, version: '130' })),
      mobile: data.mobile,
    },
  })
}

/** 판별 정보가 없는 브라우저(jsdom 기본·번들 Chromium)로 되돌린다. */
export function clearUserAgentData(): void {
  Object.defineProperty(navigator, 'userAgentData', {
    configurable: true,
    value: undefined,
  })
}

/** 사용자 활성화 — `undefined`면 판별 API가 없는 환경이다. */
export function setUserActivation(isActive: boolean | undefined): void {
  Object.defineProperty(navigator, 'userActivation', {
    configurable: true,
    value: isActive === undefined ? undefined : { isActive },
  })
}

/** PC 크롬 + 설치된 확장 + 살아 있는 활성화 — 참여·넘김이 성립하는 기본 상태. */
export function givenReadyExtension(): SentExtensionMessage[] {
  setUserAgentData()
  setUserActivation(true)
  return installTestExtension()
}

export function resetFakeExtension(): void {
  sent.length = 0
  pingBehavior = DEFAULT_PING
  delete (window as unknown as { chrome?: unknown }).chrome
  clearUserAgentData()
  setUserActivation(undefined)
}
