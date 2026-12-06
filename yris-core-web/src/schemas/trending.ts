import { z } from 'zod'

/**
 * 지금 많이 보는 가이드 응답 계약 (SPEC-FDH-401 §4 · 짝: `api/trending.ts`, 목: `mocks/trending.ts`).
 *
 * `trend`는 24시간 전 순위와의 비교다 — 비교 대상이 없거나 7일 조회로 채운 줄이면 null이다. 모르는
 * `kind`는 계약 위반으로 목록 전체를 버리지 않고 null(표시 없음)로 읽는다 — 변화 종류가 늘어도 순위는 보인다.
 * `coverUrl`은 작품 목록 카드처럼 커버 없는 작품이 있어 nullable이다.
 */

const trendSchema = z.discriminatedUnion('kind', [
  z.object({ kind: z.literal('UP'), delta: z.number().int().positive() }),
  z.object({ kind: z.literal('DOWN'), delta: z.number().int().positive() }),
  z.object({ kind: z.literal('SAME') }),
  z.object({ kind: z.literal('NEW') }),
])

export const trendingSchema = z.object({
  takenAt: z.string().nullable(),
  items: z.array(
    z.object({
      rank: z.number().int().positive(),
      animeId: z.number().int().positive(),
      title: z.string().min(1),
      coverUrl: z.string().min(1).nullable(),
      trend: trendSchema.nullable().catch(null),
    }),
  ),
})

export type TrendingItem = z.infer<typeof trendingSchema>['items'][number]
export type Trend = NonNullable<TrendingItem['trend']>
