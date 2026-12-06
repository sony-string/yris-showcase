import { create } from 'zustand'

/**
 * 싱크 바 접힘(SPEC-FDH-233-sync-bar §5). 패널 하나에 하나다. 지금 방이 바뀌어도 그대로 두고,
 * 패널을 다시 열면(새 패널 페이지) 처음 값인 펼침으로 시작한다. 영속 저장하지 않는다.
 */

interface SyncBarUiState {
  collapsed: boolean
  /** 「싱크 바 접기」·「싱크 바 펼치기」. */
  toggle(): void
  /** 저절로 펼침(§5 목록의 변형으로 바뀜). */
  expand(): void
}

export const useSyncBarUiStore = create<SyncBarUiState>()((set) => ({
  collapsed: false,
  toggle: () => set((state) => ({ collapsed: !state.collapsed })),
  expand: () => set({ collapsed: false }),
}))

/** 시험용 — 모듈 싱글턴이라 테스트 사이에 값이 새지 않게 처음 상태(펼침)로 되돌린다. */
export function resetSyncBarUiStore(): void {
  useSyncBarUiStore.setState({ collapsed: false })
}
