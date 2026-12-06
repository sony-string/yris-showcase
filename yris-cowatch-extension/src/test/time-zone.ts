import { vi, type MockInstance } from 'vitest'

/**
 * 브라우저 시간대 고정 — `Intl.DateTimeFormat().resolvedOptions().timeZone`만 바꾸고 나머지 값은
 * 진짜를 준다. 기록 거부 표시 시험이 쓴다. `setup.ts` `afterEach`가 되돌린다.
 */

type ResolvedOptions = Intl.DateTimeFormat['resolvedOptions']

const realResolvedOptions = Intl.DateTimeFormat.prototype.resolvedOptions

let spy: MockInstance<ResolvedOptions> | null = null

function install(): MockInstance<ResolvedOptions> {
  spy ??= vi.spyOn(Intl.DateTimeFormat.prototype, 'resolvedOptions')
  return spy
}

/** 시간대를 `timeZone`으로 둔다(빈 문자열도 그대로 준다). */
export function setTimeZone(timeZone: string): void {
  install().mockImplementation(function (this: Intl.DateTimeFormat) {
    return { ...realResolvedOptions.call(this), timeZone }
  })
}

/** 시간대 읽기가 예외를 던진다. */
export function failTimeZone(): void {
  install().mockImplementation(() => {
    throw new RangeError('시간대를 읽지 못했습니다')
  })
}

export function resetTimeZoneForTest(): void {
  spy?.mockRestore()
  spy = null
}
