import { useEffect, useState } from 'react'
import { useQuery } from '@tanstack/react-query'
import { revealPreviewQueryOptions } from '@/api/name-reveals'
import type {
  RevealResult,
  RevealRow,
  RevealSaveRow,
} from '@/schemas/name-reveals'
import { previewFingerprint, seenSignature } from './editor-model'
import { classifyWriteFailure } from './use-reveal-commands'

/** 입력이 이만큼 멈춘 뒤에야 미리보기를 부른다 — 회차 칸을 누를 때마다 서버를 두드리지 않게. */
export const PREVIEW_DELAY_MS = 400

export type PreviewState =
  | { status: 'none' }
  | { status: 'loading' }
  | { status: 'error' }
  /** 읽은 뒤 다른 저장이 끼었다 — `rows`는 지금 줄(못 읽었으면 null), `at`은 그 응답을 가르는 시각이다. */
  | { status: 'conflict'; rows: RevealRow[] | null; at: number }
  | { status: 'ready'; result: RevealResult }

/**
 * 미리보기 한 줄의 재료. 바뀐 줄이 없으면 부르지 않는다. 저장 중에는 멈춘다 — 저장이 나가면 미리보기는
 * 쓸모가 없다.
 *
 * 지연은 요청 본문 전체를 기준으로 건다. 사유를 치는 동안은 본문이 그대로라 타이머가 다시 돌지 않는다.
 * 미리보기도 저장과 같은 검사를 거쳐, 읽은 뒤 다른 저장이 끼면 충돌로 돌려준다.
 */
export function useRevealPreview(
  animeId: number,
  groupRef: string,
  rows: RevealSaveRow[],
  isPaused: boolean,
): PreviewState {
  const request = JSON.stringify(rows)
  const [settled, setSettled] = useState(request)

  useEffect(() => {
    const timer = setTimeout(() => setSettled(request), PREVIEW_DELAY_MS)
    return () => clearTimeout(timer)
  }, [request])

  const settledRows = JSON.parse(settled) as RevealSaveRow[]
  const fingerprint = previewFingerprint(settledRows)
  const query = useQuery({
    ...revealPreviewQueryOptions(
      animeId,
      groupRef,
      { fingerprint, seen: seenSignature(settledRows) },
      settledRows,
    ),
    enabled: fingerprint !== '' && !isPaused,
  })

  if (previewFingerprint(rows) === '') return { status: 'none' }
  if (settled !== request || query.isFetching) return { status: 'loading' }
  if (query.isError) {
    const failure = classifyWriteFailure(query.error)
    return failure.kind === 'conflict'
      ? { status: 'conflict', rows: failure.rows, at: query.errorUpdatedAt }
      : { status: 'error' }
  }
  if (query.data) return { status: 'ready', result: query.data }
  return { status: 'loading' }
}
