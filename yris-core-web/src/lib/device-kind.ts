/**
 * 배너 칸 고르기 전용 기기 판별 (SPEC-FDH-391 §6 · SD-3) — 모양(화면 폭)과 무관하다. 휴대폰·태블릿이면
 * `mobile`, 그 밖은 `pc`다. 페이지를 열 때 한 번 정하고 모듈 변수에 담는다.
 */
export type DeviceKind = 'pc' | 'mobile'

interface DeviceNavigator {
  userAgent: string
  maxTouchPoints: number
  userAgentData?: { mobile?: boolean }
}

const MOBILE_UA = /Mobi|Android|iPhone|iPad|iPod/

/** 판별 규칙 — 판별 정보가 있으면 그 값, 없으면 UA와 iPadOS 사파리(맥 UA + 터치)로 가른다. */
export function detectDeviceKind(nav: DeviceNavigator): DeviceKind {
  const mobile = nav.userAgentData?.mobile
  if (mobile !== undefined) return mobile ? 'mobile' : 'pc'
  const isIpadOs = nav.userAgent.includes('Macintosh') && nav.maxTouchPoints > 1
  return MOBILE_UA.test(nav.userAgent) || isIpadOs ? 'mobile' : 'pc'
}

let cached: DeviceKind | null = null

export function deviceKind(): DeviceKind {
  cached ??= detectDeviceKind(navigator as Navigator & DeviceNavigator)
  return cached
}

/** 테스트가 기기 신호를 바꾼 뒤 다시 판별하게 한다. */
export function resetDeviceKindForTest(): void {
  cached = null
}
