import { z } from 'zod'

/**
 * 닉네임 검토 계약 (짝: `api/nickname-reviews.ts` · 서버 admin-api와 맞춘 경로·필드 그대로).
 *
 * core-api가 닉네임을 저장할 때 AI가 세 질문(부적절·정치·사칭)에 0~1 점수를 매기고, 기준값 이상이면
 * 저장을 막는다. 여기 오는 행은 **통과해서 저장된** 닉네임의 판정이다 — 어드민이 점수를 보고 문제없음을
 * 확인하거나, 회원 상세에서 닉네임을 바꾼다(그러면 서버가 확인됨으로 돌린다).
 *
 * 성공 응답은 전부 `strictObject`다 — 키 집합이 바뀌면 parse 에서 바로 터지고 화면은 영역 오류로
 * 보인다(회원 화면과 같은 규칙). 점수·시각·이름 칸은 범위·형식을 따로 조이지 않는다 — 값 하나의 모양
 * 때문에 쪽 전체를 잃지 않는다. 상태 두 칸만 열거형이다: 그 값으로 칸 모양과 버튼이 갈린다.
 */

/** 행 상태 — 미확인이면 「문제없음 확인」 버튼이 선다. */
export const NICKNAME_REVIEW_STATUSES = ['UNREVIEWED', 'REVIEWED'] as const

export type NicknameReviewStatus = (typeof NICKNAME_REVIEW_STATUSES)[number]

/** 목록 거르기 — 순서가 곧 화면 거르기 버튼 순서다. 첫 값이 기본이다. */
export const NICKNAME_REVIEW_FILTERS = [
  'UNREVIEWED',
  'REVIEWED',
  'ALL',
] as const

export type NicknameReviewFilter = (typeof NICKNAME_REVIEW_FILTERS)[number]

/** 확인된 길 — 「문제없음 확인」 버튼이거나, 어드민이 회원 상세에서 닉네임을 바꾼 것이다. */
export const NICKNAME_REVIEW_VIAS = ['CONFIRM', 'NICKNAME_CHANGE'] as const

export type NicknameReviewVia = (typeof NICKNAME_REVIEW_VIAS)[number]

/**
 * 목록 한 줄. `nickname`·`nicknameCode`는 **지금** 닉네임이고, `judgedNickname`은 점수가 매겨진
 * 닉네임이다 — 어드민이 바꾼 뒤에는 둘이 다르다(서버는 다시 판정하지 않는다).
 */
export const nicknameReviewRowSchema = z.strictObject({
  uid: z.string(),
  nickname: z.string(),
  /** 0 채움까지 서버 몫이다 — 화면은 앞에 `#`만 붙인다. */
  nicknameCode: z.string(),
  judgedNickname: z.string(),
  inappropriate: z.number(),
  political: z.number(),
  impersonation: z.number(),
  /** 세 점수 중 최댓값 — 목록 정렬 기준이다. */
  maxScore: z.number(),
  /**
   * 이 판정 때의 질문별 기준값 — 그 질문 점수가 이 값 이상이면 저장이 막혔다. 칸 색은 같은 질문의
   * 값 대비로 칠한다(LD-4). 서버 NUMERIC(4,3) 그대로라 `0.700`처럼 올 수 있다.
   */
  thresholds: z.strictObject({
    inappropriate: z.number(),
    political: z.number(),
    impersonation: z.number(),
  }),
  judgedAt: z.string(),
  status: z.enum(NICKNAME_REVIEW_STATUSES),
  reviewedAt: z.string().nullable(),
  /** 확인한 어드민 계정 ID. */
  reviewedBy: z.string().nullable(),
  reviewedVia: z.enum(NICKNAME_REVIEW_VIAS).nullable(),
})

/** 공용 PageResponse — 회원 목록과 같은 꼴이다. */
export const nicknameReviewPageSchema = z.strictObject({
  items: z.array(nicknameReviewRowSchema),
  page: z.number().int().positive(),
  size: z.number().int().positive(),
  totalCount: z.number().int().nonnegative(),
})

export type NicknameReviewRow = z.infer<typeof nicknameReviewRowSchema>
export type NicknameReviewPage = z.infer<typeof nicknameReviewPageSchema>

/** 목록 조회 조건 — 이 값이 그대로 조회 키다. 정렬은 서버 고정이라 싣지 않는다. */
export interface NicknameReviewQuery {
  status: NicknameReviewFilter
  page: number
  size: number
}

/**
 * 「문제없음 확인」 본문 — 화면에 보인 판정의 닉네임이다. 그사이 회원이 닉네임을 바꿔 다시
 * 판정됐으면 서버가 409 `nickname-review-stale`로 막는다.
 */
export interface NicknameReviewConfirmRequest {
  judgedNickname: string
}
