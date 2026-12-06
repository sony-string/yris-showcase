import { act, fireEvent, render } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { vi } from 'vitest'
import { useOpenRoomsStore } from '@/stores/open-rooms-store'
import {
  registerSyncActions,
  type SyncActionHandler,
} from '@/sync/engine/sync-actions'
import { useSyncViewStore } from '@/sync/engine/sync-view-store'
import type { SyncView } from '@/sync/engine/types'
import { SyncBar } from '@/sync/bar/SyncBar'

/**
 * 싱크 바 C 시험 공용(SPEC-FDH-233-sync-bar §1 시험 층 C). 지금 방을 `R`로 열고, 화면 모델을
 * 넣고, 가짜 받는 쪽을 등록한 뒤 `SyncBar`를 그린다. 시험 전용 — 앱 코드는 import하지 않는다.
 */
export function renderSyncBar(view: SyncView | null, roomId = 'R') {
  useOpenRoomsStore.getState().show(roomId)
  useSyncViewStore.setState({ view })
  const handler = vi.fn<SyncActionHandler>()
  registerSyncActions(roomId, handler)
  const user = userEvent.setup()
  const result = render(<SyncBar />)
  return { handler, user, ...result }
}

/** 그린 뒤 화면 모델을 바꾼다(엔진의 250ms 고침처럼). */
export function updateView(view: SyncView | null): void {
  act(() => useSyncViewStore.setState({ view }))
}

/**
 * 버튼에 포커스한 채 키를 누르고 있기 — 첫 누름 뒤 되풀이 입력(`repeat` 참) `repeats`번, 그리고 뗌.
 * jsdom은 키로 버튼을 누르지 않으므로 브라우저(크롬)처럼 누른다: Enter는 막히지 않은 누름마다
 * (되풀이 입력 포함), Space는 첫 누름이 막히지 않았으면 뗄 때 한 번 버튼을 누른다.
 */
export function holdKeyOnButton(
  target: HTMLElement,
  key: 'Enter' | ' ',
  repeats: number,
): void {
  const code = key === 'Enter' ? 'Enter' : 'Space'
  const press = (repeat: boolean): boolean => {
    const unprevented = fireEvent.keyDown(target, { key, code, repeat })
    if (unprevented && key === 'Enter') fireEvent.click(target)
    return unprevented
  }
  const first = press(false)
  for (let i = 0; i < repeats; i += 1) press(true)
  fireEvent.keyUp(target, { key, code })
  if (key === ' ' && first) fireEvent.click(target)
}
