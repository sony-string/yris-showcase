import { z } from 'zod'

/**
 * 온라인 애니 티어표 응답·실시간 이벤트 스키마 — 짝: `api/tier-list.ts`, 목: `mocks/tier-list.ts`
 * (ARCH-FDH-392 §5 · SPEC-FDH-392-board-web · SPEC-FDH-392-social-web).
 *
 * 같이보기 계약과 같이 `z.object`(비엄격)다 — cowatch-api가 필드를 더해도 웹이 깨지지 않는다. 줄 값만
 * 닫는다: 모르는 줄은 그릴 자리가 없다.
 */

export const TIERS = ['S', 'A', 'B', 'C', 'D'] as const
export const tierSchema = z.enum(TIERS)
export type Tier = z.infer<typeof tierSchema>

/** 줄 다섯 개 + 미선정(`U`). 미선정은 정렬 키가 없다. */
export const LANES = [...TIERS, 'U'] as const
export const laneSchema = z.enum(LANES)
export type Lane = z.infer<typeof laneSchema>

export const TIER_BOARD_SORTS = ['recommended', 'newest', 'oldest'] as const
export type TierBoardSort = (typeof TIER_BOARD_SORTS)[number]

export const tierItemSchema = z.object({
  id: z.number().int(),
  title: z.string(),
  /** 서버가 CDN 주소를 붙인 절대 URL. 없으면 글자 자리표시다. */
  posterUrl: z.string().nullable(),
  /**
   * 어드민이 이은 가이드 작품 ID — 홍보 띠만 쓴다(ARCH LD-16). 없으면 null이고, 칸이 없는 옛 서버와도 맞게
   * `nullish`다(배포 순서를 묶지 않는다).
   */
  animeId: z.number().int().nullish(),
  /** 보관 항목 — 이 티어표의 S~D에 놓여 있을 때만 온다. 미선정 칸에는 그리지 않는다. */
  archived: z.boolean(),
  // 미선정 칸 탭·연도 칩·인기순의 근거. 빠져 와도 null로 읽는다 — cowatch-api가 먼저 나가지만 배포 순서를 묶지 않는다.
  firstAiredYear: z.number().int().nullable().default(null),
  /** 1~4. */
  firstAiredQuarter: z.number().int().nullable().default(null),
  popularity: z.number().int().nullable().default(null),
})
export type TierItem = z.infer<typeof tierItemSchema>

export const tierPlacementSchema = z.object({
  itemId: z.number().int(),
  tier: tierSchema,
  key: z.string().min(1),
  seq: z.number().int().nonnegative(),
})

export const tierBoardSnapshotSchema = z.object({
  boardId: z.string(),
  title: z.string(),
  isMine: z.boolean(),
  /** 목록에 주소를 내지 않는다 — 주소를 아는 사람은 누구나 들어온다. 칸이 없는 옛 서버와 맞게 기본값을 둔다. */
  isPrivate: z.boolean().default(false),
  /** 주인까지 모두 옮기지 못한다. */
  isLocked: z.boolean().default(false),
  likeCount: z.number().int().nonnegative(),
  liked: z.boolean(),
  commentCount: z.number().int().nonnegative(),
  viewerCount: z.number().int().nonnegative(),
  createdAt: z.string(),
  epoch: z.string(),
  seq: z.number().int().nonnegative(),
  /** ACTIVE 항목(작품 풀 순서) + 이 티어표의 S~D에 놓인 보관 항목. */
  items: z.array(tierItemSchema),
  /** S~D에 놓인 작품만. 없으면 미선정이다. */
  placements: z.array(tierPlacementSchema),
})
export type TierBoardSnapshot = z.infer<typeof tierBoardSnapshotSchema>

export const tierBoardSummarySchema = z.object({
  /** 카드를 가르는 번호 — 주소가 아니다. `boardId`가 없는 카드도 이 값으로 가른다. */
  listId: z.number().int(),
  /** 비공개 티어표는 내 티어표 목록이 아니면 null이다 — 주소가 곧 초대장이라 서버가 내리지 않는다. */
  boardId: z.string().nullable(),
  title: z.string(),
  isPrivate: z.boolean().default(false),
  viewerCount: z.number().int().nonnegative(),
  likeCount: z.number().int().nonnegative(),
  commentCount: z.number().int().nonnegative(),
  lastActiveAt: z.string(),
  createdAt: z.string(),
  /** S·A·B 줄마다 앞에서 최대 4개의 포스터. */
  preview: z.array(
    z.object({ tier: tierSchema, posterUrls: z.array(z.string()) }),
  ),
})
export type TierBoardSummary = z.infer<typeof tierBoardSummarySchema>

export const tierBoardPageSchema = z.object({
  boards: z.array(tierBoardSummarySchema),
  nextCursor: z.string().nullable(),
})
export type TierBoardPage = z.infer<typeof tierBoardPageSchema>

/** 만들기·내 티어표 응답. */
export const tierBoardRefSchema = z.object({ boardId: z.string() })

export const tierBoardTitleSchema = z.object({ title: z.string() })

export const tierBoardSettingsSchema = z.object({
  isPrivate: z.boolean(),
  isLocked: z.boolean(),
})

export const tierBoardLikeSchema = z.object({
  liked: z.boolean(),
  likeCount: z.number().int().nonnegative(),
})

const tierCommentAuthorSchema = z.object({
  /** 회원 이름을 풀지 못하면 null — 화면은 「알 수 없는 사용자」다. */
  name: z.string().nullable(),
  member: z.boolean(),
})

export const tierReplySchema = z.object({
  id: z.number().int(),
  parentId: z.number().int().nullable(),
  /** 삭제된 최상위 댓글은 null. */
  author: tierCommentAuthorSchema.nullable(),
  body: z.string().nullable(),
  deleted: z.boolean(),
  /** 회원 댓글이고 요청한 회원이 쓴 것. 비회원 댓글은 늘 거짓이다. */
  mine: z.boolean(),
  createdAt: z.string(),
})
export type TierReply = z.infer<typeof tierReplySchema>

export const tierCommentSchema = tierReplySchema.extend({
  replyCount: z.number().int().nonnegative().default(0),
  /** 오래된순 최대 3개. */
  replies: z.array(tierReplySchema).default([]),
})
export type TierComment = z.infer<typeof tierCommentSchema>

export const tierCommentPageSchema = z.object({
  comments: z.array(tierCommentSchema),
  nextBefore: z.number().int().nullable(),
})
export type TierCommentPage = z.infer<typeof tierCommentPageSchema>

export const tierNewCommentsSchema = z.object({
  comments: z.array(tierCommentSchema),
  hasMore: z.boolean(),
})

export const tierRepliesSchema = z.object({
  replies: z.array(tierReplySchema),
  hasMore: z.boolean(),
})

export const TIER_REPORT_REASONS = [
  'ABUSE',
  'SPOILER',
  'ADVERTISING',
  'FLOOD',
  'OTHER',
] as const
export type TierReportReason = (typeof TIER_REPORT_REASONS)[number]

/** core-api 비회원 기본 이름(SPEC-FDH-392-nickname-api). */
export const visitorNicknameSchema = z.object({ nickname: z.string() })

// ── 실시간 (`/topic/tier-boards/{boardId}` · `/user/queue/errors`) ──
// null일 수 있는 필드는 빠져 와도 null로 읽는다 — 모양이 다르면 이벤트를 통째로 버리므로(§3), 직렬화가 null을 빼는
// 경로가 생겨도 이동·댓글을 잃지 않게 한다.

export const tierMoveEventSchema = z.object({
  t: z.literal('move'),
  itemId: z.number().int(),
  tier: laneSchema,
  /** 서버가 저장한 키 그대로 — 동점이면 꼬리가 붙어 있다. 미선정이면 null. */
  key: z.string().nullable().default(null),
  seq: z.number().int(),
  epoch: z.string(),
  by: z.string().nullable().optional(),
})
export type TierMoveEvent = z.infer<typeof tierMoveEventSchema>

export const tierDragEventSchema = z.object({
  t: z.literal('drag'),
  itemId: z.number().int().nullable().default(null),
  by: z.string().nullable().optional(),
  sid: z.string(),
})

export const tierCommentEventSchema = z.object({
  t: z.literal('comment'),
  id: z.number().int(),
  parentId: z.number().int().nullable().default(null),
})
export type TierCommentEvent = z.infer<typeof tierCommentEventSchema>

/** 채팅 한 줄 — `sender`는 재접속해도 같아 브라우저의 차단이 이 값을 본다. `nonce`는 보낸 쪽이 자기 글을 알아보는 값이다. */
export const tierChatEventSchema = z.object({
  t: z.literal('chat'),
  id: z.string().min(1),
  sender: z.string().min(1),
  by: z.string().nullish(),
  text: z.string(),
  nonce: z.string().nullish(),
})
export type TierChatEvent = z.infer<typeof tierChatEventSchema>

export const tierBoardEventSchema = z.discriminatedUnion('t', [
  tierMoveEventSchema,
  tierDragEventSchema,
  tierCommentEventSchema,
  tierChatEventSchema,
  z.object({ t: z.literal('title'), title: z.string() }),
  tierBoardSettingsSchema.extend({ t: z.literal('settings') }),
  z.object({ t: z.literal('viewers'), count: z.number().int().nonnegative() }),
])
export type TierBoardEvent = z.infer<typeof tierBoardEventSchema>

/** 거절된 이동 — 그 작품을 서버가 확인한 자리로 돌린다. */
export const tierMoveRejectionSchema = z.object({
  type: z.string(),
  itemId: z.number().int().nullable().optional(),
})
export type TierMoveRejection = z.infer<typeof tierMoveRejectionSchema>
