import { z } from 'zod'

/**
 * 온라인 애니 티어표 어드민 계약 (짝: `api/tier-list.ts` · ARCH-FDH-392 §5 「REST — admin-api」).
 *
 * ARCH가 칸 목록을 적지 않은 곳(작품 한 줄 · 신고 사유별 건수)은 SPEC-FDH-392-admin-web §3 「화면이 기대하는
 * 응답 모양」이 정본이다. 모르는 칸은 버린다(`z.object`).
 */

export const TIER_ITEM_STATUSES = ['ACTIVE', 'ARCHIVED'] as const
export type TierItemStatus = (typeof TIER_ITEM_STATUSES)[number]

export const tierItemSchema = z.object({
  id: z.number().int().positive(),
  title: z.string(),
  posterUrl: z.string().nullable(),
  /** 가이드 작품 참조 — 복사한 제목·포스터의 출처일 뿐 따라가지 않는다. */
  animeId: z.number().int().positive().nullable(),
  /** 연결 칸의 이름. 싣지 않는 서버도 받도록 없으면 null로 읽는다 — 화면은 `#animeId`만 쓴다. */
  animeTitle: z
    .string()
    .nullish()
    .transform((value) => value ?? null),
  status: z.enum(TIER_ITEM_STATUSES),
})

/** 작품 풀 순서, DELETED 제외. `counts`는 상태 거르기와 무관한 작품 풀 전체 건수다. */
export const tierItemPageSchema = z.object({
  items: z.array(tierItemSchema),
  counts: z.object({
    all: z.number().int().nonnegative(),
    active: z.number().int().nonnegative(),
    archived: z.number().int().nonnegative(),
  }),
})

/** 만든 작품 — 화면은 포스터를 올릴 `id`만 읽는다. */
export const createdTierItemSchema = z.object({
  id: z.number().int().positive(),
})

/** 올린 포스터 — 자산 주소(`YRIS_ASSET_BASE_URL`)가 비어 있는 서버는 성공해도 null을 낸다. */
export const tierPosterUploadSchema = z.object({
  posterUrl: z.string().nullable(),
})

/** TMDB 포스터 후보 — `url`은 원본, `thumbnailUrl`은 격자용 작은 그림, `name`은 TMDB 작품 이름. */
export const tierTmdbPosterSchema = z.object({
  url: z.string(),
  thumbnailUrl: z.string(),
  name: z.string(),
})

export const tierTmdbPostersSchema = z.object({
  posters: z.array(tierTmdbPosterSchema),
})

/** 티어표 한 줄 — `boardId`는 사용자 화면 주소의 공개 식별자(`t_…`)다. */
export const tierBoardSchema = z.object({
  boardId: z.string(),
  title: z.string(),
  /** 삭제되지 않은 댓글 + 답글 수. */
  commentCount: z.number().int().nonnegative(),
  createdAt: z.string(),
})

/** 최신순 한 쪽. `total`은 같은 검색어의 전체 건수다. */
export const tierBoardPageSchema = z.object({
  boards: z.array(tierBoardSchema),
  total: z.number().int().nonnegative(),
})

export const TIER_COMMENT_STATUSES = ['VISIBLE', 'DELETED'] as const
export type TierCommentStatus = (typeof TIER_COMMENT_STATUSES)[number]

export const tierCommentSchema = z.object({
  id: z.number().int().positive(),
  boardId: z.string(),
  boardTitle: z.string(),
  parentId: z.number().int().positive().nullable(),
  /** 회원 이름을 못 풀면 null이다. */
  authorName: z.string().nullable(),
  member: z.boolean(),
  body: z.string().nullable(),
  deleted: z.boolean(),
  reportCount: z.number().int().nonnegative(),
  createdAt: z.string(),
})

/** 최신순 한 쪽. `total`은 같은 조건의 전체 건수다. */
export const tierCommentPageSchema = z.object({
  comments: z.array(tierCommentSchema),
  total: z.number().int().nonnegative(),
})

export const TIER_REPORT_REASONS = [
  'ABUSE',
  'SPOILER',
  'ADVERTISING',
  'FLOOD',
  'OTHER',
] as const
export type TierReportReason = (typeof TIER_REPORT_REASONS)[number]

export const TIER_REPORT_STATUSES = ['PENDING', 'RESOLVED'] as const
export type TierReportStatus = (typeof TIER_REPORT_STATUSES)[number]

/** 댓글 하나에 모인 신고 — 처리는 댓글 단위다(ARCH §4 상태 전이). */
export const tierReportGroupSchema = z.object({
  commentId: z.number().int().positive(),
  boardId: z.string(),
  boardTitle: z.string(),
  authorName: z.string().nullable(),
  member: z.boolean(),
  body: z.string().nullable(),
  deleted: z.boolean(),
  reportCount: z.number().int().nonnegative(),
  /** 사유 → 건수. 0건 사유는 빠져 와도 된다. */
  reasonCounts: z.partialRecord(
    z.enum(TIER_REPORT_REASONS),
    z.number().int().nonnegative(),
  ),
  /** 「기타」 사유로 적은 글. */
  otherReasons: z.array(z.string()),
  lastReportedAt: z.string(),
})

export const tierReportPageSchema = z.object({
  groups: z.array(tierReportGroupSchema),
  total: z.number().int().nonnegative(),
  /** 처리 대기 묶음 수 — 「신고」 탭 숫자다. */
  pendingTotal: z.number().int().nonnegative(),
})

export const TIER_CHAT_REPORT_RESOLUTIONS = ['DISMISSED', 'CONFIRMED'] as const
export type TierChatReportResolution =
  (typeof TIER_CHAT_REPORT_RESOLUTIONS)[number]

/**
 * 메시지 하나에 모인 채팅 신고 — 처리는 메시지 단위다. 채팅 원본이 남지 않아 `body`는 신고 행의 복사본이고,
 * 보낸 사람은 이름 복사본뿐이다(방문자 번호·회원 ID는 서버가 내리지 않는다).
 */
export const tierChatReportGroupSchema = z.object({
  messageId: z.string(),
  boardId: z.string(),
  boardTitle: z.string(),
  authorName: z.string().nullable(),
  body: z.string(),
  sentAt: z.string(),
  reportCount: z.number().int().nonnegative(),
  /** 사유 → 건수. 0건 사유는 빠져 와도 된다. */
  reasonCounts: z.partialRecord(
    z.enum(TIER_REPORT_REASONS),
    z.number().int().nonnegative(),
  ),
  /** 「기타」 사유로 적은 글. */
  otherReasons: z.array(z.string()),
  lastReportedAt: z.string(),
  /** 마지막 처리 결과 — 처리 대기 묶음이면 null이다. */
  resolution: z.enum(TIER_CHAT_REPORT_RESOLUTIONS).nullable(),
})

export const tierChatReportPageSchema = z.object({
  groups: z.array(tierChatReportGroupSchema),
  total: z.number().int().nonnegative(),
  /** 처리 대기 묶음 수 — 「신고」 탭 숫자에 더해진다. */
  pendingTotal: z.number().int().nonnegative(),
})

export type TierItem = z.infer<typeof tierItemSchema>
export type TierItemPage = z.infer<typeof tierItemPageSchema>
export type TierTmdbPoster = z.infer<typeof tierTmdbPosterSchema>
export type TierBoard = z.infer<typeof tierBoardSchema>
export type TierComment = z.infer<typeof tierCommentSchema>
export type TierCommentPage = z.infer<typeof tierCommentPageSchema>
export type TierReportGroup = z.infer<typeof tierReportGroupSchema>
export type TierReportPage = z.infer<typeof tierReportPageSchema>
export type TierChatReportGroup = z.infer<typeof tierChatReportGroupSchema>
export type TierChatReportPage = z.infer<typeof tierChatReportPageSchema>
