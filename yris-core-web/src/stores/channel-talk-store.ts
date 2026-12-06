import { create } from 'zustand'

/**
 * 채널톡 연결 상태.
 * - `off`: 싣지 않았거나 부팅에 실패했다(키 오류·스크립트 차단) — 상담 버튼을 그리지 않는다.
 * - `deferred`: 유럽 방문자라 아직 싣지 않았다 — 버튼은 서고, 누르면 그때 싣는다.
 * - `booting`: 싣는 중이다.
 * - `booted`: 부팅에 성공했다.
 */
export type ChannelTalkStatus = 'off' | 'deferred' | 'booting' | 'booted'

/**
 * 채널톡(상담 채팅)의 화면 상태 — `lib/channel-talk.ts`가 SDK 콜백을 받아 옮겨 적고, 상담 버튼이 읽는다.
 *
 * 메모리에만 산다(`persist` 없음). 안 읽은 수의 정본은 채널톡 서버라 새로고침하면 부팅이 다시 받아 온다.
 */
interface ChannelTalkState {
  status: ChannelTalkStatus
  isMessengerOpen: boolean
  /** 안 읽은 메시지 수 — `alert`가 0인데 이것만 있으면 숫자 없이 점만 찍는다(채널톡 기본 버튼과 같은 규칙). */
  unread: number
  /** 숫자로 알릴 안 읽은 메시지 수. */
  alert: number
  setStatus: (status: ChannelTalkStatus) => void
  setMessengerOpen: (isOpen: boolean) => void
  setBadge: (unread: number, alert: number) => void
}

const initialState = {
  status: 'off',
  isMessengerOpen: false,
  unread: 0,
  alert: 0,
} satisfies Pick<
  ChannelTalkState,
  'status' | 'isMessengerOpen' | 'unread' | 'alert'
>

export const useChannelTalkStore = create<ChannelTalkState>((set) => ({
  ...initialState,
  setStatus: (status) => set({ status }),
  setMessengerOpen: (isOpen) => set({ isMessengerOpen: isOpen }),
  setBadge: (unread, alert) => set({ unread, alert }),
}))

/** 테스트 격리용 — `setState(_, true)`가 아니라 전용 리셋이라 액션 참조가 날아가지 않는다. */
export function resetChannelTalkStore(): void {
  useChannelTalkStore.setState(initialState)
}
