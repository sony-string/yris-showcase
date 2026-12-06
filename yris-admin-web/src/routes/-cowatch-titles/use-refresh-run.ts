import { useCallback, useEffect, useRef, useState } from 'react'
import { useQueryClient } from '@tanstack/react-query'
import { cowatchTitleQueryOptions, refreshTmdb } from '@/api/cowatch-titles'
import { NetflixExtensionError, isAbortError } from '@/lib/netflix-extension'
import type {
  CoupangPlayCollect,
  CowatchTitle,
  CowatchTitleRow,
  NetflixCollect,
  TmdbRefresh,
  TvingCollect,
} from '@/schemas/cowatch-titles'
import {
  ReportedRefreshFailure,
  attachedCoupangPlayTitleIds,
  attachedTvingTitleIds,
  refreshCoupangPlayOnce,
  refreshNetflixOnce,
  refreshTvingOnce,
  tmdbDoneOutcome,
  tmdbFailedOutcome,
} from './refresh-flow'
import type { OttStepResult, RefreshOutcome } from './refresh-flow'
import type { NetflixExtension } from './use-netflix-extension'

/**
 * 정기 갱신 실행 상태(SPEC-FDH-230-web §5, SD-40·SD-42, ARCH LD-20) — 정기 갱신 라우트의 지역 상태다.
 *
 * - 「업데이트」를 누른 때의 대상 목록을 고정해 위에서부터 한 작품씩 돌린다. 다음 작품은 앞 작품이
 *   끝난 뒤 시작한다(#6 → 넷플릭스 작품이 있으면 `collect` → #11 → TVING 작품이 있으면 `tving-collect`
 *   → T4 → 쿠팡플레이 작품이 있으면 `coupang-play-collect` → 다시 수집). 앞 OTT가 실패해도 다음 OTT는
 *   이어 간다.
 * - 한 작품이 「확인 필요」·「실패」여도 다음 작품으로 넘어간다. 확장이 꺼지거나(`extension-disabled`)
 *   포트가 끊기면 그 작품을 「실패」로 두고 실행을 멈춘다 — 남은 작품도 같은 확장을 쓰기 때문이다.
 * - 「멈추기」는 지금 작품을 마친 뒤 본다.
 * - 작품마다 끝나면 작품 캐시만 마지막 `result`로 바꾸고, 목록·이력 무효화는 실행이 끝날 때 한 번이다.
 * - 결과는 이 상태에만 있다 — 서버·브라우저 저장소에 남기지 않는다(SD-42). 화면을 떠나면 사라진다.
 */

/** `idle` 실행 전 · `running` 도는 중 · `done` 끝남 · `stopped` 멈춤(멈추기·확장 끊김) */
export type RefreshPhase = 'idle' | 'running' | 'done' | 'stopped'

/**
 * 지금 작품의 단계 — 진행 줄 문구(§3.4). TVING은 넷플릭스 뒤에, 쿠팡플레이는 TVING 뒤에 돈다
 * (SPEC-FDH-409-admin §3.11, cowatch-extension#66).
 */
export type RefreshStage =
  'tmdb' | 'netflix' | 'tving' | 'coupang-play' | 'upload'

/** 실행을 멈추게 한 확장 문제 — 확장 안내를 보인다. */
export type RefreshHalt = 'disabled' | 'disconnected'

export interface RefreshRunState {
  phase: RefreshPhase
  /** 고정한 대상 — 실행 전에는 null(그때 왼쪽은 대상 조회를 그린다). */
  targets: CowatchTitleRow[] | null
  outcomes: Record<number, RefreshOutcome>
  /** 지금 도는 작품의 자리(0부터). 돌지 않으면 null. */
  current: number | null
  stage: RefreshStage | null
  startedAt: number | null
  endedAt: number | null
  halt: RefreshHalt | null
  stopRequested: boolean
}

const INITIAL: RefreshRunState = {
  phase: 'idle',
  targets: null,
  outcomes: {},
  current: null,
  stage: null,
  startedAt: null,
  endedAt: null,
  halt: null,
  stopRequested: false,
}

/** 한 작품을 돈 결과 — 화면을 떠나 버린 작업은 `aborted`다(결과도 이동도 없다). */
type StepResult =
  | { aborted: true }
  | { aborted: false; outcome: RefreshOutcome; halt: RefreshHalt | null }

function haltOf(error: unknown): RefreshHalt | null {
  if (!(error instanceof NetflixExtensionError)) return null
  if (error.code === 'extension-disabled') return 'disabled'
  if (error.code === 'disconnected') return 'disconnected'
  return null
}

export function useRefreshRun(extension: NetflixExtension) {
  const queryClient = useQueryClient()
  const [state, setState] = useState<RefreshRunState>(INITIAL)
  /** 화면이 떠 있는가 — 떠나면 다음 작품을 시작하지 않는다. */
  const alive = useRef(true)
  const stopRequested = useRef(false)
  /** 렌더마다 바뀌는 확장 훅 값 — 도는 동안 최신 것을 쓴다. */
  const extensionRef = useRef(extension)

  useEffect(() => {
    extensionRef.current = extension
  })

  useEffect(() => {
    alive.current = true
    return () => {
      alive.current = false
    }
  }, [])

  const setStage = useCallback((stage: RefreshStage) => {
    setState((previous) => ({ ...previous, stage }))
  }, [])

  const refreshOne = useCallback(
    async (cowatchTitleId: number): Promise<StepResult> => {
      let tmdb: TmdbRefresh
      try {
        tmdb = await refreshTmdb(cowatchTitleId)
      } catch (error) {
        // 409 번호 겹침은 아무것도 저장하지 않았다 — OTT도 건너뛴다(SD-38).
        return { aborted: false, outcome: tmdbFailedOutcome(error), halt: null }
      }
      if (!alive.current) return { aborted: true }
      let latest: CowatchTitle = tmdb.result
      let halt: RefreshHalt | null = null

      let netflix: OttStepResult<NetflixCollect> = null
      if (latest.netflixTitles.length > 0) {
        setStage('netflix')
        try {
          const done = await refreshNetflixOnce(
            cowatchTitleId,
            latest,
            extensionRef.current,
            { onUpload: () => setStage('upload') },
          )
          netflix = { ok: true, response: done.response }
          latest = done.response.result
        } catch (error) {
          // 화면을 떠나 포트를 닫았다 — 모은 것은 올리지 않았다(FR-13).
          if (isAbortError(error)) return { aborted: true }
          netflix = { ok: false, error }
          if (error instanceof ReportedRefreshFailure) latest = error.result
          halt = haltOf(error)
        }
      }
      if (!alive.current) return { aborted: true }

      // 넷플릭스가 실패해도 TVING은 이어 간다 — 확장이 꺼지거나 끊기면 둘 다 멈춘다(§3.11).
      let tving: OttStepResult<TvingCollect> = null
      if (halt === null && attachedTvingTitleIds(latest).length > 0) {
        setStage('tving')
        try {
          const done = await refreshTvingOnce(
            cowatchTitleId,
            latest,
            extensionRef.current,
            { onUpload: () => setStage('upload') },
          )
          tving = { ok: true, response: done.response }
          latest = done.response.result
        } catch (error) {
          if (isAbortError(error)) return { aborted: true }
          tving = { ok: false, error }
          if (error instanceof ReportedRefreshFailure) latest = error.result
          halt = haltOf(error)
        }
      }
      if (!alive.current) return { aborted: true }

      // TVING이 실패해도 쿠팡플레이는 이어 간다 — 확장이 꺼지거나 끊기면 멈춘다.
      let coupangPlay: OttStepResult<CoupangPlayCollect> = null
      if (halt === null && attachedCoupangPlayTitleIds(latest).length > 0) {
        setStage('coupang-play')
        try {
          const done = await refreshCoupangPlayOnce(
            cowatchTitleId,
            latest,
            extensionRef.current,
            { onUpload: () => setStage('upload') },
          )
          coupangPlay = { ok: true, response: done.response }
        } catch (error) {
          if (isAbortError(error)) return { aborted: true }
          coupangPlay = { ok: false, error }
          halt = haltOf(error)
        }
      }
      return {
        aborted: false,
        outcome: tmdbDoneOutcome(tmdb, netflix, tving, coupangPlay),
        halt,
      }
    },
    [setStage],
  )

  const run = useCallback(
    async (targets: CowatchTitleRow[]) => {
      stopRequested.current = false
      setState({
        ...INITIAL,
        phase: 'running',
        targets,
        current: 0,
        stage: 'tmdb',
        startedAt: Date.now(),
      })
      let halt: RefreshHalt | null = null
      let stopped = false
      for (const [index, target] of targets.entries()) {
        if (!alive.current) return
        if (stopRequested.current) {
          stopped = true
          break
        }
        setState((previous) => ({ ...previous, current: index, stage: 'tmdb' }))
        const step = await refreshOne(target.cowatchTitleId)
        if (step.aborted || !alive.current) return
        const { outcome } = step
        if ('result' in outcome) {
          queryClient.setQueryData(
            cowatchTitleQueryOptions(target.cowatchTitleId).queryKey,
            outcome.result,
          )
        }
        setState((previous) => ({
          ...previous,
          outcomes: { ...previous.outcomes, [target.cowatchTitleId]: outcome },
        }))
        if (step.halt !== null) {
          halt = step.halt
          break
        }
      }
      void queryClient.invalidateQueries({ queryKey: ['cowatch-titles'] })
      void queryClient.invalidateQueries({ queryKey: ['cowatch-history'] })
      // 포트가 끊겼으면 확장을 다시 확인해 지금 상태로 안내한다.
      if (halt === 'disconnected') extensionRef.current.recheck()
      setState((previous) => ({
        ...previous,
        phase: halt !== null || stopped ? 'stopped' : 'done',
        current: null,
        stage: null,
        endedAt: Date.now(),
        halt,
      }))
    },
    [queryClient, refreshOne],
  )

  const stop = useCallback(() => {
    stopRequested.current = true
    setState((previous) => ({ ...previous, stopRequested: true }))
  }, [])

  /** 「빼기」 성공 — 고정한 목록에서도 그 행을 뺀다. */
  const removeTarget = useCallback((cowatchTitleId: number) => {
    setState((previous) =>
      previous.targets === null
        ? previous
        : {
            ...previous,
            targets: previous.targets.filter(
              (row) => row.cowatchTitleId !== cowatchTitleId,
            ),
          },
    )
  }, [])

  return { state, run, stop, removeTarget }
}

export type RefreshRun = ReturnType<typeof useRefreshRun>
