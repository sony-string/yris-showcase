import { useEffect, useState } from 'react'
import { useRouterState } from '@tanstack/react-router'
import { NoticeSnackbarFloating } from '@/components/notice-snackbar/NoticeSnackbarFloating'
import { useNoticeSnackbar } from '@/hooks/use-notice-snackbar'
import { isEventPagePath } from '@/routes/-event/events'
import {
  useNoticeSnackbarStore,
  type NoticeSnackbarModeOptions,
} from '@/stores/notice-snackbar-store'

const SHELL_FLOATING: NoticeSnackbarModeOptions = { mode: 'floating' }
const SHELL_HIDDEN: NoticeSnackbarModeOptions = { mode: 'hidden' }

/**
 * 셸 기본으로는 카드를 띄우지 않는 화면 — 자리를 화면이 직접 정한다(#237 다음 단계). 회차 가이드(본문 맨 위 띠)·
 * 같이보기 웹 채팅 방(PC 카드 · 폰 띠)·티어표 보드(폰 띠)·이벤트 화면(결과·표지에서만 늦게)이다. 이 화면들은
 * `useNoticeSnackbarMode`로 카드를 켜거나 `NoticeSnackbarBand`를 끼운다. 가르는 기준은 맞은 라우트의 경로다.
 */
const OWN_PLACEMENT_PATHS: ReadonlySet<string> = new Set([
  '/anime/$animeId/guide/$season/$episode',
  '/cowatch/rooms/$roomId/chat',
  '/event/tierlists/$boardId',
])

function hasOwnPlacement(fullPath: string): boolean {
  return OWN_PLACEMENT_PATHS.has(fullPath) || isEventPagePath(fullPath)
}

/**
 * 기본 자리 — 좁은 화면은 좌우 16·아래 76(상담 버튼 48 + 아래 16 위로 12, 아래 가운데 일시 알림 자리도 비킨다),
 * `sm` 이상은 왼쪽 아래 24·폭 400(오른쪽 아래는 상담 버튼, 아래 가운데는 일시 알림·챗봇 입력바 자리).
 * 일시 알림(`Snackbar`)과 같은 폭 기준(`sm`)으로 가른다.
 */
const DEFAULT_PLACEMENT =
  'inset-x-4 bottom-19 sm:inset-x-auto sm:bottom-6 sm:left-6 sm:w-100'

/**
 * 설문 공지 카드의 전역 자리(GitHub #237) — 셸이 한 번 그린다. 일반 화면(헤더 있는 화면)에는 기본으로 뜨고, 화면이
 * `useNoticeSnackbarMode`로 건 설정이 있으면 그것을 따른다. 띠(`NoticeSnackbarBand`)가 그려져 있는 동안은 숨는다.
 *
 * 층은 상담 버튼과 같은 `z-20`이다 — 일시 알림(`z-50`)보다 낮고, 모달·창이 열리면 그 아래에 깔린다.
 */
export function NoticeSnackbarHost() {
  const { notice, dismiss } = useNoticeSnackbar()
  const active = useNoticeSnackbarStore(
    (state) => state.modeStack.at(-1) ?? null,
  )
  const hasBand = useNoticeSnackbarStore((state) => state.bandCount > 0)
  const isOwnPlacement = useRouterState({
    select: (state) =>
      state.matches.some((match) => hasOwnPlacement(match.fullPath)),
  })
  const options =
    active?.options ?? (isOwnPlacement ? SHELL_HIDDEN : SHELL_FLOATING)
  const isDelayOver = useDelayOver(
    `${active?.token ?? 'shell'}:${options.mode}:${options.delayMs ?? 0}`,
    options.delayMs,
  )

  if (notice === null || hasBand || options.mode === 'hidden') return null
  if (!isDelayOver) return null

  return (
    <NoticeSnackbarFloating
      notice={notice}
      onDismiss={dismiss}
      tone={options.tone}
      className={`fixed z-20 ${options.placementClassName ?? DEFAULT_PLACEMENT}`}
    />
  )
}

/** 설정(`key`)이 걸린 뒤 `delayMs`가 지났는가 — 설정이 바뀌면 처음부터 다시 잰다. 지연이 없으면 늘 참이다. */
function useDelayOver(key: string, delayMs: number | undefined): boolean {
  const [doneKey, setDoneKey] = useState<string | null>(null)
  const hasDelay = delayMs !== undefined && delayMs > 0

  useEffect(() => {
    if (!hasDelay) return
    const timer = setTimeout(() => setDoneKey(key), delayMs)
    return () => clearTimeout(timer)
  }, [key, hasDelay, delayMs])

  return !hasDelay || doneKey === key
}
