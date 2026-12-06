import type { RefObject } from 'react'
import { useNoticeSnackbarMode } from '@/hooks/use-notice-snackbar'
import type { NoticeSnackbarModeOptions } from '@/stores/notice-snackbar-store'

/**
 * 이벤트 화면의 단계 — 설문 공지 카드(GitHub #237)를 언제 띄울지 가른다. 이벤트는 표지→문항·게임→결과가 같은
 * 주소 안의 상태 전환이라 화면이 단계를 넘겨 준다.
 * - `cover`: 표지·게임 첫 화면. 들어오자마자 띄운다(일반 화면과 같다).
 * - `playing`: 문항·게임 진행 중. 숨긴다(닫힘으로 치지 않는다 — 결과에서 다시 뜬다).
 * - `result`: 결과(내 결과·친구 결과). 들어오자마자 띄운다.
 */
export type EventNoticeStage = 'cover' | 'playing' | 'result'

/**
 * 이벤트의 공지 자리 — 폰은 셸 기본(좌우 16·아래 76, 상담 버튼 위), PC는 왼쪽 아래 24·폭 358(본문이 가운데라
 * 왼쪽 여백이 좁다). 이벤트 화면은 기기 다크에서도 밝은 자체 색이라 공지도 라이트 색(옅은 보라 면)으로 고정한다
 * (`scheme-light` — 공지 색 토큰이 `light-dark()`라 이 요소의 색 모드를 따른다).
 */
const EVENT_PLACEMENT =
  'inset-x-4 bottom-19 sm:inset-x-auto sm:bottom-6 sm:left-6 sm:w-89.5 scheme-light'

/**
 * PC에서 카드가 설 쪽 — 기본은 왼쪽. 「내 애니 시청 유형」만 오른쪽 아래 24다: 상담 버튼이 없고, 결과 화면 왼쪽 단
 * (머리·공유, sticky)을 낮은 창에서 왼쪽 아래 카드가 덮는다. 폰은 어느 쪽이든 셸 기본 자리다.
 */
export type EventNoticeSide = 'left' | 'right'

const EVENT_PLACEMENT_RIGHT =
  'inset-x-4 bottom-19 sm:inset-x-auto sm:bottom-6 sm:right-6 sm:w-89.5 scheme-light'

const HIDDEN: NoticeSnackbarModeOptions = { mode: 'hidden' }
const SHOWN: NoticeSnackbarModeOptions = {
  mode: 'floating',
  placementClassName: EVENT_PLACEMENT,
}

/**
 * 이벤트 화면이 단계에 맞춰 설문 공지 카드를 건다. 이벤트 주소는 셸 기본이 숨김이라 화면이 이 훅으로 켠다.
 *
 * 표지·결과는 기다림 없이 바로 띄운다(11-17 사용자 결정 — 처음엔 표지 5초·결과 3초를 기다렸고, 표지는 시작
 * 버튼이 공지 자리에 걸려 있으면 스크롤해 비킬 때까지 기다렸다). `_coverAnchorRef`(시작 버튼·게임 고르기 카드)는
 * 그 판정에 쓰던 자리로, 호출처의 ref 연결과 함께 남겨 둔다(다시 켤 때를 위해 — 지금은 읽지 않는다).
 */
export function useEventNoticeSnackbar(
  stage: EventNoticeStage,
  _coverAnchorRef?: RefObject<HTMLElement | null>,
  side: EventNoticeSide = 'left',
): void {
  const options = stage === 'playing' ? HIDDEN : SHOWN
  useNoticeSnackbarMode(
    side === 'right' && options.mode === 'floating'
      ? { ...options, placementClassName: EVENT_PLACEMENT_RIGHT }
      : options,
  )
}
