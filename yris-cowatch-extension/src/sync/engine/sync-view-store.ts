import { create } from 'zustand'
import type { SyncView } from '@/sync/engine/types'

/**
 * 지금 방의 싱크 화면 모델(SPEC-FDH-233-sync-engine §3.1 `useSyncViewStore`).
 *
 * 서버 데이터가 아니라 엔진이 셈한 화면 모델만 둔다. 쓰는 쪽은 결선(SyncController)이고
 * 250ms 틱·방송·보고·포트 값이 바뀔 때 지금 방의 `view`로 고친다. 싱크 바는 읽기만 한다.
 */

interface SyncViewState {
  /** 지금 방의 화면 모델. 지금 방이 없으면 `null`. */
  view: SyncView | null
  setView(view: SyncView | null): void
}

export const useSyncViewStore = create<SyncViewState>()((set) => ({
  view: null,
  setView: (view) => set({ view }),
}))

/** 시험용 — 모듈 싱글턴이라 테스트 사이에 값이 새지 않게 처음 상태로 되돌린다. */
export function resetSyncViewStore(): void {
  useSyncViewStore.setState({ view: null })
}
