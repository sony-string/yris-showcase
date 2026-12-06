import { render } from '@testing-library/react'
import type { ReactElement } from 'react'
import { i18n } from '@/lib/i18n'
import type { Account } from '@/schemas/account'
import type { RoomSnapshot } from '@/schemas/room-snapshot'
import { useAuthStore } from '@/stores/auth-store'
import { makeAccessToken } from '@/test/cowatch/tokens'

/**
 * 계정 상태를 둔다 — 웹 계정 신호(`lib/cowatch/account.ts`)는 세션 저장소의 토큰에서 만들어지므로, 로그인이면
 * 그 uid의 토큰을, 아니면 빈 세션을 둔다(확장은 백그라운드가 쓴 `storage.session`의 값). 웹 세션에는 재동의
 * 대기·일시 실패 상태가 없어 그 둘도 빈 세션이다.
 */
export async function writeAccount(account: Account): Promise<void> {
  useAuthStore.setState({
    accessToken:
      account.state === 'signed-in'
        ? makeAccessToken({ sub: account.uid })
        : null,
    isSessionResolved: true,
  })
}

/** 마이크로태스크를 여러 번 흘린다(확장 `test/fake-chrome.ts`의 같은 함수). 가짜 시계와 함께 써도 멈추지 않는다. */
export async function flushMicrotasks(times = 20): Promise<void> {
  for (let i = 0; i < times; i++) await Promise.resolve()
}

export const signedIn = (uid = 'user-a'): Account => ({
  state: 'signed-in',
  uid,
})
export const SIGNED_OUT: Account = { state: 'signed-out', uid: null }
export const RECONSENT: Account = { state: 'reconsent-required', uid: null }
export const UNREACHABLE: Account = { state: 'unreachable', uid: null }

export function roomSnapshot(
  roomId: string,
  title: string,
  viewerCount: number,
  extra: Record<string, unknown> = {},
): RoomSnapshot {
  return { roomId, title, viewerCount, scheduledStartsAt: null, ...extra }
}

export async function renderInLanguage(
  ui: ReactElement,
  language: 'ko' | 'en' = 'ko',
) {
  await i18n.changeLanguage(language)
  return render(ui)
}
