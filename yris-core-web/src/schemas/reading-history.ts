import { z } from 'zod'

/**
 * 읽음 이력 응답 스키마 — 짝: `api/reading-history.ts` (SPEC-FDH-121-progress-be §3.2·§3.3).
 *
 * 착지 전용 최소 스키마를 **전체 응답으로 넓힌 것**이다(progress-fe §3 태스크 3). 서버는
 * 처음부터 이 모양을 보냈고 FE가 필요한 조각만 검증하고 있었다 — 동기화가 두 축과
 * `skipped[]`를 전부 쓰므로 계약 전체를 한 자리에서 검증한다.
 *
 * 시각 표현이 방향마다 다르다: **응답의 `updatedAt`은 ISO-8601 UTC 문자열**이고, 요청(로컬
 * 스냅샷)의 `updatedAt`만 epoch ms 숫자다(ARCH §5 — 이 계약에서 밀리초를 쓰는 필드는 그것뿐).
 */

const episodeRefSchema = z.object({
  season: z.number().int().positive(),
  episode: z.number().int().positive(),
})

/** 축 상태 — 그 축의 이벤트가 없으면 항목에서 `null`이다. */
const axisStateSchema = episodeRefSchema.extend({
  updatedAt: z.string().min(1),
})

export const readingHistoryItemSchema = z.object({
  animeId: z.number().int().positive(),
  /**
   * 작품 축 원본의 2언어 제목. 표시 언어 선택은 소비 화면(FDH-26) 몫이다.
   *
   * **두 언어 모두 nullable이다** — `translation.ko_text`·`en_text`가 DB에서 nullable이고,
   * 서버는 없는 번역을 `null`로 그대로 내린다(실서버 실측 2026-08-12). 한쪽만 번역된 작품은
   * 정상 상태이지 오류가 아니다. 여기서 `z.string()`으로 조이면 그런 작품을 하나라도 가진
   * 사용자의 **이어보기 착지가 1화로 떨어지고 동기화가 영구 실패 루프에 빠진다** — 병합은
   * 서버에서 이미 성공했는데 응답 파싱이 터져 화면은 실패로 보이기 때문이다.
   */
  title: z.object({ ko: z.string().nullable(), en: z.string().nullable() }),
  /** 최근 조회, 없으면 진행도 폴백 — 서버가 조립하므로 **항상 non-null**이다. */
  landing: episodeRefSchema,
  progress: axisStateSchema.nullable(),
  recentView: axisStateSchema.nullable(),
})

export const readingHistorySchema = z.object({
  items: z.array(readingHistoryItemSchema),
})

export const READING_HISTORY_AXES = ['progress', 'recentView'] as const
export const SKIP_REASONS = ['anime-not-found', 'episode-not-found'] as const

/**
 * 병합에서 제외된 항목 — 실존하지 않는 작품·회차다. 무효 항목이 있다는 이유로 4xx를 내지
 * 않으므로, **이 배열이 유일한 통보 경로**다. 노출되지 않은 소멸이 곧 유실이다(FR-6 · US-3.2).
 */
export const skippedItemSchema = z.object({
  axis: z.enum(READING_HISTORY_AXES),
  animeId: z.number().int().positive(),
  season: z.number().int().positive(),
  episode: z.number().int().positive(),
  reason: z.enum(SKIP_REASONS),
})

export const readingHistorySyncSchema = readingHistorySchema.extend({
  skipped: z.array(skippedItemSchema),
})

export type ReadingHistoryItem = z.infer<typeof readingHistoryItemSchema>
export type SkippedItem = z.infer<typeof skippedItemSchema>
export type ReadingHistorySyncResult = z.infer<typeof readingHistorySyncSchema>
