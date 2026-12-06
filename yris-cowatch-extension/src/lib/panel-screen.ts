import type { AccountView } from '@/lib/account'
import type { EntryResult, OpenRoom } from '@/stores/open-rooms-store'

/** 패널 본문 화면(SPEC-FDH-234-ext-shell §5.2). 화면 코드는 Figma FDH-234 페이지. */
export type PanelScreen =
  | 'loading'
  | 'entry-ended'
  | 'entry-error'
  | 'P00'
  | 'P24'
  | 'P25'
  | 'P26'
  | 'P29'
  | 'P01'

interface PanelScreenInput {
  account: AccountView['state']
  visibleRoom: OpenRoom | null
  picked: boolean
  entryResult: EntryResult
}

/**
 * §5.2 표를 위 행부터 처음 맞는 행으로 고른다.
 *
 * - 보여 줄 방이 없으면 계정 상태와 상관없이 P00이다(SD-13)
 * - 강퇴는 스냅샷보다 먼저 본다 — 입장이 403 `kicked`로 끝나 스냅샷이 없는 방도 P29다(케이스 81)
 * - 종료(`ended`)는 P01 그대로다. 종료 띠는 ext-room이 `banner`로 넣는다
 */
export function selectPanelScreen({
  account,
  visibleRoom,
  picked,
  entryResult,
}: PanelScreenInput): PanelScreen {
  if (account === 'checking') return 'loading'
  if (entryResult === 'entry-ended') return 'entry-ended'
  if (entryResult === 'entry-error') return 'entry-error'
  if (!visibleRoom) return picked ? 'P00' : 'loading'
  if (account === 'signed-out') return 'P24'
  if (account === 'reconsent-required') return 'P25'
  if (account === 'unreachable') return 'P26'
  if (visibleRoom.closed === 'kicked') return 'P29'
  if (!visibleRoom.snapshot) return 'loading'
  return 'P01'
}
