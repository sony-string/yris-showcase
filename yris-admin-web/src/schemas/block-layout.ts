import { z } from 'zod'

/**
 * 노출 설정 응답 스키마 (ARCH-FDH-145 §5.1 · SPEC-FDH-145-admin-web §3.2).
 *
 * 표준 10종 밖의 블록이 섞여 오면 **검증이 실패해 그 영역이 오류로 뜬다** — 조용히 무시하지
 * 않는다(SPEC §8). 어휘가 갈리는 것은 파이프라인·서버·화면 중 하나가 틀어졌다는 뜻이고,
 * 그 상태로 반영을 누르면 서버가 400으로 거절할 요청을 화면이 만들어 낸다.
 */

/** 표준 블록 10종. 순서는 서버가 내리는 순서와 같다 — 화면이 다시 정렬하지 않는다. */
export const BLOCK_TYPES = [
  'episode-summary',
  'character-graph',
  'season-summary',
  'clue-board',
  'timeline',
  'music-releases',
  'world-memo',
  'battle-record',
  'deduction-board',
  'ability-table',
] as const

export const blockTypeSchema = z.enum(BLOCK_TYPES)

export type BlockType = z.infer<typeof blockTypeSchema>

/** 블록 한 줄. `displayOrder`는 «지금 나가고 있는 자리»이고 고르지 않은 블록에서는 비어 있다. */
export const blockRowSchema = z.object({
  blockType: blockTypeSchema,
  /** 파이프라인이 만들었나 — 거짓이면 화면이 체크를 막고 서버도 반영을 거절한다. */
  generated: z.boolean(),
  /** 지금 사용자에게 나가고 있나. 편집 중인 값이 아니다 — 편집본은 서버에 없다(SD-14). */
  selected: z.boolean(),
  displayOrder: z.number().int().positive().nullable(),
})

export type BlockRow = z.infer<typeof blockRowSchema>

/** 작품 기본 구성 — 언제나 10행이다. */
export const blockLayoutSchema = z.object({
  /** 마지막 반영 시각. 한 번도 반영되지 않았으면 비어 있다. */
  publishedAt: z.iso.datetime().nullable(),
  blocks: z.array(blockRowSchema).length(BLOCK_TYPES.length),
})

export type BlockLayout = z.infer<typeof blockLayoutSchema>

/** 회차 구성 — 상속 여부가 바깥에 붙고, 상속 중이면 `blocks`가 작품 기본 구성이다. */
export const episodeBlockLayoutSchema = blockLayoutSchema.extend({
  inherited: z.boolean(),
})

export type EpisodeBlockLayout = z.infer<typeof episodeBlockLayoutSchema>

/** 반영 응답 — 확인 메시지가 이 수를 그대로 쓴다(FR-14). */
export const blockLayoutPublishSchema = z.object({
  appliedBlockCount: z.number().int().nonnegative(),
})

/**
 * 어드민 회차 목록의 한 행.
 *
 * `overridden`은 **서버가 아는** 사실이다 — 지금 그 회차만의 구성이 사용자에게 나가고 있는가.
 * 화면에서 방금 만들어 둔 예외는 여기 없고, 그 덧칠은 목록 컴포넌트가 한다(ARCH §6 D-14).
 */
export const adminEpisodeRowSchema = z.object({
  episodeId: z.number().int().positive(),
  /** 통산 회차 번호. 화면 표기는 어느 시즌을 보고 있든 이 값이다(SD-11). */
  absoluteNumber: z.number().int().positive(),
  seasonNumber: z.number().int().positive(),
  /** 시즌 안의 번호. 표기에 쓰지 않는다 — 통산 번호와 바꿔 쓰면 다른 회차를 가리킨다. */
  episodeNumber: z.number().int().positive(),
  title: z.string().nullable(),
  overridden: z.boolean(),
})

export type AdminEpisodeRow = z.infer<typeof adminEpisodeRowSchema>

/** 어드민 목록 공용 봉투. **페이지는 1부터 센다.** */
export const adminEpisodePageSchema = z.object({
  items: z.array(adminEpisodeRowSchema),
  page: z.number().int().positive(),
  size: z.number().int().positive(),
  totalCount: z.number().int().nonnegative(),
})

export type AdminEpisodePage = z.infer<typeof adminEpisodePageSchema>
