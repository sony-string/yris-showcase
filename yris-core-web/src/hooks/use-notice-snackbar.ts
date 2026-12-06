import { useCallback, useLayoutEffect, useState, type RefObject } from 'react'
import { useQuery } from '@tanstack/react-query'
import { noticeSnackbarQueryOptions } from '@/api/notice-snackbar'
import type { NoticeSnackbar } from '@/schemas/notice-snackbar'
import {
  noticeVersion,
  useNoticeSnackbarStore,
  type NoticeSnackbarModeOptions,
} from '@/stores/notice-snackbar-store'

/**
 * 지금 띄울 설문 공지(GitHub #237) — 서버가 끔(204)·조회 실패·이 브라우저에서 이미 닫은 판이면 `null`이다.
 *
 * 셸의 카드와 화면의 띠가 같이 쓴다. `dismiss`는 둘 다 닫는다(닫힘 기억은 스토어 한 곳). 공지를 누른 것도 닫은
 * 것으로 친다 — 누른 쪽이 `dismiss`를 부른다.
 */
export function useNoticeSnackbar(): {
  notice: NoticeSnackbar | null
  dismiss: () => void
} {
  const { data } = useQuery(noticeSnackbarQueryOptions())
  const dismissedVersion = useNoticeSnackbarStore(
    (state) => state.dismissedVersion,
  )
  const dismissVersion = useNoticeSnackbarStore((state) => state.dismiss)
  const version = data ? noticeVersion(data) : null
  const notice = data && version !== dismissedVersion ? data : null

  const dismiss = useCallback(() => {
    if (version !== null) dismissVersion(version)
  }, [version, dismissVersion])

  return { notice, dismiss }
}

/** 표시 방식을 건 화면마다 받는 번호 — 쌓인 설정에서 제 것을 찾아 바꾸고 걷는 데 쓴다. */
let nextModeToken = 0

/**
 * 화면이 셸의 떠 있는 공지 카드를 다룬다 — 숨기거나, 늦게 띄우거나, 톤·자리를 바꾼다. 화면이 내려가면 걷혀 셸
 * 기본으로 돌아간다. 여러 화면(부모·자식 라우트)이 걸면 가장 나중에 건 것이 이긴다.
 *
 * 그리기 전에(`useLayoutEffect`) 걸어 숨겨야 할 화면에서 카드가 한 프레임 비치지 않게 한다. 지연은 이 설정의
 * `mode`·`delayMs`가 바뀔 때마다 다시 잰다 — 이벤트 표지(5초 뒤)→문항(숨김)→결과(3초 뒤)처럼 단계마다 다시 걸면 된다.
 *
 * @example
 * // 문항·게임 중에는 숨기고, 결과 화면에서는 3초 뒤에 띄운다.
 * useNoticeSnackbarMode(
 *   stage === 'result' ? { mode: 'floating', delayMs: 3000 } : { mode: 'hidden' },
 * )
 */
export function useNoticeSnackbarMode(
  options: NoticeSnackbarModeOptions,
): void {
  const [token] = useState(() => ++nextModeToken)
  const setMode = useNoticeSnackbarStore((state) => state.setMode)
  const clearMode = useNoticeSnackbarStore((state) => state.clearMode)
  const { mode, delayMs, tone, placementClassName } = options

  useLayoutEffect(() => {
    setMode(token, { mode, delayMs, tone, placementClassName })
  }, [token, mode, delayMs, tone, placementClassName, setMode])

  useLayoutEffect(() => () => clearMode(token), [token, clearMode])
}

/** 일시 알림을 그리는 자리마다 받는 번호 — 막대 자리를 적고 걷는 데 쓴다. */
let nextSnackbarToken = 0

/**
 * 일시 알림(`Snackbar`)이 떠 있는 동안 그 막대의 창 기준 자리를 스토어에 적는다 — 떠 있는 공지 카드가 겹치면 그
 * 위로 비키게(`useAvoidSnackbar`). 막대 크기가 바뀌거나(문구 줄 수·폭 기준) 창 크기가 바뀌면 다시 재고, 알림이
 * 사라지거나 화면이 내려가면 걷는다.
 *
 * 막대가 서는 높이를 바꾸는 다른 부품(가이드 챗봇 입력바가 숨고 나타남)은 따라 재지 않는다 — 그 화면은 공지를 카드
 * 대신 띠로 그린다.
 */
export function useReportSnackbarArea(
  barRef: RefObject<HTMLElement | null>,
  messageId: number | null,
): void {
  const [token] = useState(() => ++nextSnackbarToken)
  const setSnackbarArea = useNoticeSnackbarStore(
    (state) => state.setSnackbarArea,
  )

  useLayoutEffect(() => {
    const bar = barRef.current
    if (messageId === null || bar === null) return
    function report() {
      if (bar === null) return
      const { top, left, right } = bar.getBoundingClientRect()
      setSnackbarArea(token, { top, left, right })
    }
    report()
    const observer = new ResizeObserver(report)
    observer.observe(bar)
    window.addEventListener('resize', report)
    return () => {
      observer.disconnect()
      window.removeEventListener('resize', report)
      setSnackbarArea(token, null)
    }
  }, [barRef, messageId, token, setSnackbarArea])
}

/** 공지 카드와 그 아래 일시 알림 사이 간격(px). */
const SNACKBAR_GAP = 12

/**
 * 떠 있는 공지 카드를 일시 알림 막대 위로 비킨다 — 둘이 가로로 겹칠 때만 카드 아래 끝이 막대 위 끝에서 12px 위에
 * 서도록 올린다(겹치지 않거나 이미 그만큼 떨어져 있으면 제자리). 폭 640~1290px에서 아래 가운데 막대가 왼쪽 아래
 * 카드의 오른쪽을 덮던 것과, 폰에서 두 줄 막대가 카드 바로 밑에 붙던 것을 함께 푼다.
 *
 * 카드의 자리 클래스(`bottom`)는 그대로 두고 `transform`으로만 올린다 — 화면이 바꾼 자리(`placementClassName`)도
 * 같은 규칙을 탄다.
 */
export function useAvoidSnackbar(cardRef: RefObject<HTMLElement | null>): void {
  const areas = useNoticeSnackbarStore((state) => state.snackbarAreas)

  useLayoutEffect(() => {
    const card = cardRef.current
    if (card === null) return
    function place() {
      if (card === null) return
      const { left, right } = card.getBoundingClientRect()
      const blockingTop = Math.min(
        ...areas
          .filter(({ area }) => area.left < right && area.right > left)
          .map(({ area }) => area.top),
      )
      // 올리기 전 카드 아래 끝 — 올린 값(`transform`)이 섞이지 않게 자리 클래스의 `bottom`으로 잰다.
      const bottom = Number.parseFloat(getComputedStyle(card).bottom) || 0
      const cardBottom = window.innerHeight - bottom
      // 올림값은 정수로 — 반 픽셀에 걸치면 글자가 번진다.
      const lift = Math.ceil(
        Math.max(0, cardBottom - (blockingTop - SNACKBAR_GAP)),
      )
      card.style.transform = lift > 0 ? `translateY(-${lift}px)` : ''
    }
    place()
    window.addEventListener('resize', place)
    return () => window.removeEventListener('resize', place)
  }, [cardRef, areas])
}
