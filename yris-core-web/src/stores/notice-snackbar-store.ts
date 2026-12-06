import { create } from 'zustand'
import { readStored, STORAGE_KEYS, writeStored } from '@/lib/storage'

/**
 * 설문 공지 스낵바(GitHub #237)의 화면 상태 — 공지 내용은 서버 값이라 TanStack Query가 들고(`api/notice-snackbar.ts`),
 * 여기는 이 브라우저에서의 닫힘과 화면이 고른 표시 방식만 둔다.
 *
 * - 닫힘: 셸의 떠 있는 카드(Floating)와 화면이 끼운 띠(Band)가 같은 값을 본다 — 하나를 닫으면 둘 다 사라진다.
 *   `yris.noticeSnackbarDismissed`에 함께 적어 새로고침 뒤에도 남는다(`persist` 대신 접근자 — 저장 실패는 삼킨다).
 * - 표시 방식: 화면이 `useNoticeSnackbarMode`로 건 설정을 쌓는다. 맨 위(가장 나중에 건 것)가 이기고, 건 화면이
 *   내려가면 걷혀 아래 것(없으면 셸 기본)으로 돌아간다.
 * - 띠 수: 띠가 하나라도 그려져 있으면 셸의 카드는 숨는다 — 한 화면에 공지가 두 번 뜨지 않게.
 * - 일시 알림 자리: 아래 가운데에 잠깐 뜨는 일시 알림(`Snackbar`)이 떠 있는 동안 그 막대의 자리를 둔다 — 카드가
 *   가로로 겹치면 그 위로 비킨다(`useAvoidSnackbar`).
 */

export type NoticeSnackbarMode = 'floating' | 'hidden'

/**
 * 공지 색 톤 — `on-dark`는 어두운 화면(이벤트 등) 위에 얹을 때 쓴다. 색 모드를 다크로 고정해 다크 모드의 짙은
 * 보라 면 카드가 된다. 사이트가 이미 다크 모드면 `default`와 같은 모양이다.
 */
export type NoticeSnackbarTone = 'default' | 'on-dark'

export interface NoticeSnackbarModeOptions {
  /** 셸의 떠 있는 카드를 띄울지 숨길지. */
  mode: NoticeSnackbarMode
  /** `floating`일 때 이 설정이 걸린 순간부터 이만큼(ms) 기다렸다 띄운다. 없으면 바로. */
  delayMs?: number
  tone?: NoticeSnackbarTone
  /**
   * 카드의 자리·폭 클래스를 통째로 바꾼다(주면 기본 자리 클래스를 쓰지 않는다 — 섞이면 어느 쪽이 이길지 순서에 달린다).
   * 기본: 좁은 화면 좌우 16·아래 76(상담 버튼 위), `sm` 이상 왼쪽 아래 24·폭 400. `fixed`와 층(z)은 셸이 붙인다.
   */
  placementClassName?: string
}

/** 떠 있는 일시 알림 막대의 창 기준 자리(px) — 위 끝과 좌우 끝. */
export interface SnackbarArea {
  top: number
  left: number
  right: number
}

interface ModeEntry {
  token: number
  options: NoticeSnackbarModeOptions
}

interface NoticeSnackbarState {
  /** 닫은 공지의 판(`<id>:<updatedAt>`) — 없으면 `null`. */
  dismissedVersion: string | null
  modeStack: readonly ModeEntry[]
  bandCount: number
  /** 지금 떠 있는 일시 알림 막대들 — 일시 알림을 그리는 자리마다 번호(`token`)로 갈린다. */
  snackbarAreas: readonly { token: number; area: SnackbarArea }[]
  dismiss: (version: string) => void
  /** 표시 방식을 건다(같은 `token`이면 그 자리에서 바꾼다). */
  setMode: (token: number, options: NoticeSnackbarModeOptions) => void
  clearMode: (token: number) => void
  addBand: () => void
  removeBand: () => void
  /** 일시 알림 막대의 자리를 적는다(같은 `token`이면 바꾼다). `null`이면 걷는다 — 알림이 사라졌다. */
  setSnackbarArea: (token: number, area: SnackbarArea | null) => void
}

function initialState() {
  return {
    dismissedVersion: readStored(STORAGE_KEYS.noticeSnackbarDismissed),
    modeStack: [] as readonly ModeEntry[],
    bandCount: 0,
    snackbarAreas: [] as NoticeSnackbarState['snackbarAreas'],
  }
}

export const useNoticeSnackbarStore = create<NoticeSnackbarState>((set) => ({
  ...initialState(),
  dismiss: (version) => {
    writeStored(STORAGE_KEYS.noticeSnackbarDismissed, version)
    set({ dismissedVersion: version })
  },
  setMode: (token, options) =>
    set((state) => {
      const index = state.modeStack.findIndex((entry) => entry.token === token)
      if (index === -1)
        return { modeStack: [...state.modeStack, { token, options }] }
      const next = [...state.modeStack]
      next[index] = { token, options }
      return { modeStack: next }
    }),
  clearMode: (token) =>
    set((state) => ({
      modeStack: state.modeStack.filter((entry) => entry.token !== token),
    })),
  addBand: () => set((state) => ({ bandCount: state.bandCount + 1 })),
  removeBand: () =>
    set((state) => ({ bandCount: Math.max(0, state.bandCount - 1) })),
  setSnackbarArea: (token, area) =>
    set((state) => {
      const current = state.snackbarAreas.find((entry) => entry.token === token)
      // 같은 자리를 다시 재면(크기 관찰의 첫 알림 등) 그대로 둔다 — 카드가 쓸데없이 다시 재지 않게.
      if (
        current !== undefined &&
        area !== null &&
        current.area.top === area.top &&
        current.area.left === area.left &&
        current.area.right === area.right
      )
        return state
      const others = state.snackbarAreas.filter(
        (entry) => entry.token !== token,
      )
      return {
        snackbarAreas: area === null ? others : [...others, { token, area }],
      }
    }),
}))

/** 공지 한 판의 이름 — 같은 칸(`id`)이라도 고쳐 저장하면(`updatedAt`) 다른 판이다. */
export function noticeVersion(notice: {
  id: number
  updatedAt: string
}): string {
  return `${notice.id}:${notice.updatedAt}`
}

/** 테스트 격리용 — 닫힘 기억은 저장소에서 다시 읽는다(셋업이 저장소를 비운 뒤에 부른다). */
export function resetNoticeSnackbarStore(): void {
  useNoticeSnackbarStore.setState(initialState())
}
