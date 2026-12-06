import { queryOptions } from '@tanstack/react-query'
import { apiRequest } from '@/lib/api-client'
import {
  readingHistorySchema,
  readingHistorySyncSchema,
  type ReadingHistorySyncResult,
} from '@/schemas/reading-history'
import type { EpisodeRef, ReadingHistorySnapshot } from '@/lib/reading-history'

/**
 * 읽음 이력 계약의 소비부 (SPEC-FDH-121-progress-be §3.2·§3.3 · 짝: `schemas/reading-history.ts`).
 *
 * 판정 규칙을 재구현하지 않는다: 서버 `landing`이 이미 "최근 조회 → 진행도 폴백"을 조립하고,
 * 병합의 "작품별 × 축별 최신 채택"도 서버 파생이다. FE는 올리고 받아 그리기만 한다 — 병합
 * 규칙이 FE에 살면 서버가 그것을 검증할 수 없다(ARCH §6 D-4 기각안).
 */

/** 가이드 착지 입력 — 그 작품의 `landing` 하나만 쓴다(FDH-7 · ARCH-FDH-7 §6 LD-9). */
export async function fetchLanding(
  animeId: number,
): Promise<EpisodeRef | null> {
  const body = await apiRequest('/v1/users/me/reading-history', { auth: true })
  const parsed = readingHistorySchema.parse(body)
  const item = parsed.items.find((entry) => entry.animeId === animeId)
  return item ? item.landing : null
}

/**
 * 작품의 진행도 한 건 — 가이드 챗봇 「회차 변경」 모달의 「내가 본 곳까지」가 읽는다
 * (SPEC-FDH-12-fe-panel §3.2 · SD-11: 패널은 진행도를 읽기만 한다). 선언한 적이 없으면 null이다.
 */
export async function fetchProgress(
  animeId: number,
): Promise<EpisodeRef | null> {
  const body = await apiRequest('/v1/users/me/reading-history', { auth: true })
  const item = readingHistorySchema
    .parse(body)
    .items.find((entry) => entry.animeId === animeId)
  if (!item?.progress) return null
  return { season: item.progress.season, episode: item.progress.episode }
}

/**
 * 모달이 열릴 때마다 다시 읽는다(`staleTime: 0`) — 가이드의 「여기까지 봤어요!」로 방금 바꾼 진행도가
 * 캐시에 가려지면 「내가 본 곳까지」가 옛 회차를 고른다.
 */
export function progressQueryOptions(animeId: number) {
  return queryOptions({
    queryKey: ['reading-history', 'progress', animeId] as const,
    queryFn: () => fetchProgress(animeId),
    staleTime: 0,
  })
}

/**
 * 로컬 스냅샷 업로드 → 병합 결과. **저장분을 그대로 올린다** — 축별 최신 채택도 무효 항목
 * 판정도 서버가 한다(FR-6).
 *
 * 400은 형식 위반이라 전체 거부이며 같은 스냅샷의 재전송은 결과가 같다 — 호출부가 재시도를
 * 주지 않는 근거다(§2 · 케이스 20). 병합은 서버에서 멱등이므로 5xx 재시도는 무해하다.
 */
export async function syncReadingHistory(
  snapshot: ReadingHistorySnapshot,
): Promise<ReadingHistorySyncResult> {
  const body = await apiRequest('/v1/users/me/reading-history/sync', {
    method: 'POST',
    auth: true,
    body: snapshot,
  })
  return readingHistorySyncSchema.parse(body)
}
