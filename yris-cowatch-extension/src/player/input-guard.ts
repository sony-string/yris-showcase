import { GUARDED_EVENTS } from '@/player/netflix-labels'
import type { InputClass, SkipKind } from '@/player/platform'

/**
 * 입력 막기(SPEC-FDH-234-ext-player §2 「입력 막기 공통」·「방장 잠금」·「회차 바꾸기 막기」 ·
 * LD-9 · LD-13 · SD-19 · SD-21 · SPEC-FDH-409-extension §2.3).
 *
 * `window` 캡처 단계에 막기 대상 이벤트 리스너를 한 번 건다. 캡처 단계의 `window`가 이벤트
 * 경로의 맨 앞이라 OTT 페이지 리스너보다 먼저 받는다(케이스 68 실측 대기). 사람이 한 입력
 * (`isTrusted`)만 막는다 — 어댑터가 스스로 부른 `click()`은 통과한다.
 *
 * 입력 대상의 분류(잠금 통과·회차 입력·「다음 화」 누름·건너뛰기 버튼)는 OTT부가 한다
 * (`PlayerPlatform.classifyInput`, 넷플릭스는 `data-uia` 사슬, TVING은 aria-label 허용 선택자).
 *
 * 막은 「다음 화」 버튼 누름은 잠금과 관계없이 한 번씩 알린다(FDH-233 SD-38). 탭은 누가 방장인지
 * 모르고, 열지는 받은 패널이 정한다.
 */

export type BlockedInput = 'pointer' | 'key'

export interface InputGuardPolicy {
  /** 입력 분류(OTT부). */
  classify(event: Event): InputClass
  /** 회차 바꾸기 막기 — 떼지 않은 통로가 있음. 방장 잠금은 이것이 켜졌을 때만 켜질 수 있다. */
  isEpisodeBlockOn(): boolean
  /** 방장 잠금이 지금 막는가 — 잠금 켜짐이고 찾음. */
  isLockOn(): boolean
  /** 잠금으로 막은 몸짓의 첫 이벤트마다 한 번. */
  onBlocked(input: BlockedInput): void
  /** 막은 「다음 화」 버튼 누름마다 한 번 — 잠금과 관계없이(FDH-233 SD-38). */
  onNextPressed(): void
  /** 넷플릭스 오프닝·요약 건너뛰기 버튼 누름마다 한 번 — 막지 않고 알리기만(SPEC-FDH-376 §2). */
  onSkipPressed(kind: SkipKind): void
}

/** 같은 몸짓의 첫 이벤트 — 누름 시작이거나 반복이 아닌 키 누름. */
function gestureStart(event: Event): BlockedInput | null {
  if (event.type === 'pointerdown') return 'pointer'
  if (event.type === 'keydown' && !(event as KeyboardEvent).repeat) return 'key'
  return null
}

/** 리스너를 걸고, 떼는 함수를 돌려준다. */
export function installInputGuard(
  win: Window,
  policy: InputGuardPolicy,
): () => void {
  const handle = (event: Event) => {
    if (!event.isTrusted) return
    // 떼지 않은 통로가 없으면 잠금도 회차 막기도 꺼져 있다 — 아무것도 읽지 않고 통과.
    if (!policy.isEpisodeBlockOn()) return

    const input = policy.classify(event)
    const lockOn = policy.isLockOn()
    if (!input.episode && !(lockOn && !input.lockPass)) {
      // 막지 않은 입력 — 건너뛰기 버튼 누름이면 알리기만 한다(잠금이 막은 누름은 여기 오지 않는다).
      if (input.skip) policy.onSkipPressed(input.skip)
      return
    }

    event.preventDefault()
    event.stopImmediatePropagation()
    // 회차 막기만이면 `player/blocked`는 알리지 않는다. 잠금이 켜져 있으면 막은 몸짓을 한 번 알린다.
    const gesture = lockOn ? gestureStart(event) : null
    if (gesture) policy.onBlocked(gesture)
    // 「다음 화」 버튼 누름은 잠금과 관계없이 한 번 알린다(FDH-233 SD-38).
    if (input.episode && input.nextPress) policy.onNextPressed()
  }

  for (const type of GUARDED_EVENTS) {
    win.addEventListener(type, handle, { capture: true })
  }
  return () => {
    for (const type of GUARDED_EVENTS) {
      win.removeEventListener(type, handle, { capture: true })
    }
  }
}
