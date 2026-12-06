import { useNoticeSnackbarMode } from '@/hooks/use-notice-snackbar'
import type { TierItemSize } from './TierItemCard'

/**
 * 홍보 띠(`TierPromoBanner`, 아래 24·최대 448 가운데)가 떠 있는 동안의 카드 자리 — 띠 위로 올린다(띠 높이 약 62 +
 * 틈 8). 1280 폭에서 왼쪽 아래 카드(24~424)와 가운데 띠(416~864)가 8px 겹치고, 좁은 창은 둘 다 아래에 꽉 차 겹친다.
 * 폭·좌우는 셸 기본과 같다. Tailwind가 찾을 수 있게 클래스를 통째로 적는다.
 */
const ABOVE_PROMO_PLACEMENT =
  'inset-x-4 bottom-23.5 sm:inset-x-auto sm:left-6 sm:w-100'

interface TierNoticeSnackbarOptions {
  size: TierItemSize
  /** 작품을 끄는 중 — 카드가 놓을 자리를 가리지 않게 숨긴다(닫은 것으로 치지 않는다). */
  isDragging: boolean
  /** PC 홍보 띠가 떠 있다. */
  isPromoShown: boolean
}

/**
 * 티어표 보드의 설문 공지 카드(GitHub #237) — 보드는 셸 기본이 숨김이라 화면이 건다.
 *
 * - PC: 왼쪽 아래 카드(셸 기본 자리 · 폭 400). 끄는 동안 숨기고, 홍보 띠가 떠 있으면 그 위로 올린다.
 * - 휴대폰: 카드를 띄우지 않는다 — 아래는 미선정 칸, 위는 놓기 알림이라 머리줄 아래 띠(`NoticeSnackbarBand`)로
 *   보인다(라우트가 끼운다).
 *
 * 보드는 사이트 셸 안이라 색은 기기 테마를 따른다(톤 기본).
 */
export function useTierNoticeSnackbar({
  size,
  isDragging,
  isPromoShown,
}: TierNoticeSnackbarOptions): void {
  useNoticeSnackbarMode(
    size !== 'desktop' || isDragging
      ? { mode: 'hidden' }
      : {
          mode: 'floating',
          placementClassName: isPromoShown ? ABOVE_PROMO_PLACEMENT : undefined,
        },
  )
}
