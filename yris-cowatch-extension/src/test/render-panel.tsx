import { render } from '@testing-library/react'
import type { ReactElement } from 'react'
import { fakeBrowser } from 'wxt/testing/fake-browser'
import { i18n } from '@/lib/i18n'
import type { Account } from '@/schemas/account'
import type { RoomSnapshot } from '@/schemas/room-snapshot'

/** 백그라운드가 쓴 것처럼 계정 상태를 저장소에 둔다. */
export async function writeAccount(account: Account): Promise<void> {
  await fakeBrowser.storage.session.set({ account })
}

export const signedIn = (uid = 'user-a'): Account => ({
  state: 'signed-in',
  uid,
})
/** 비회원 — `uid`는 비회원 토큰 `sub`. */
export const guest = (uid = 'guest-1'): Account => ({ state: 'guest', uid })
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
