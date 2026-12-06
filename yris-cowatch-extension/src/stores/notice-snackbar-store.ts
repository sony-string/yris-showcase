import { create } from 'zustand'
import type { NoticeSnackbar } from '@/schemas/notice-snackbar'

/**
 * 설문 공지 띠(core-web #237)의 패널 상태 — 서버가 준 지금 공지와 이 브라우저에서 닫은 판.
 *
 * 값은 `lib/notice-snackbar.ts`만 쓴다(패널을 열 때·다시 보일 때 조회, 닫힘은 `chrome.storage.local`에도 적는다).
 * 띠는 화면마다 자리가 달라도(방 화면 탭 줄 아래 · 방 밖 화면 맨 위) 이 한 벌을 읽는다.
 */
interface NoticeSnackbarState {
  /** 서버의 지금 공지 — 꺼짐(204)·아직 받지 못함이면 `null`. */
  notice: NoticeSnackbar | null
  /** 닫은 공지의 판(`<id>:<updatedAt>`) — 없으면 `null`. */
  dismissedVersion: string | null
}

function initialState(): NoticeSnackbarState {
  return { notice: null, dismissedVersion: null }
}

export const useNoticeSnackbarStore = create<NoticeSnackbarState>(initialState)

/** 공지 한 판의 이름 — 같은 칸(`id`)이라도 문구·주소를 고쳐 저장하면(`updatedAt`) 다른 판이다. */
export function noticeVersion(notice: {
  id: number
  updatedAt: string
}): string {
  return `${notice.id}:${notice.updatedAt}`
}

/** 지금 그릴 공지 — 서버가 껐거나 아직 받지 못했거나 이 판을 닫았으면 `null`. */
export function useVisibleNoticeSnackbar(): NoticeSnackbar | null {
  return useNoticeSnackbarStore(({ notice, dismissedVersion }) =>
    notice !== null && noticeVersion(notice) !== dismissedVersion
      ? notice
      : null,
  )
}

/** 테스트 격리용. */
export function resetNoticeSnackbarStore(): void {
  useNoticeSnackbarStore.setState(initialState())
}
