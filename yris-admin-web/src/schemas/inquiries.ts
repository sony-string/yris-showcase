import { z } from 'zod'

/**
 * 문의 처리 계약 (짝: `api/inquiries.ts`).
 *
 * 성공 응답에 `strictObject`를 거는 것은 다른 어드민 화면과 같은 규율이다 — 서버가 필드를
 * 얹거나 이름을 바꾸면 화면 깊은 곳이 아니라 이 parse 에서 즉시 터진다.
 */

/** 처리 상태 4종. 전이 판정은 서버가 하고 화면은 이 값으로 조작만 고른다. */
export const INQUIRY_STATUSES = [
  'received',
  'in-progress',
  'completed',
  'no-reply-needed',
] as const

export type InquiryStatus = (typeof INQUIRY_STATUSES)[number]

/** 상태 이름 — 계약값과 1:1이라 값이 늘면 컴파일이 깨진다. */
export const INQUIRY_STATUS_LABELS: Record<InquiryStatus, string> = {
  received: '접수',
  'in-progress': '처리중',
  completed: '완료',
  'no-reply-needed': '답변 불필요',
}

/** 종결 상태 — 더 바꿀 수 없는 두 값이다. */
export function isClosingStatus(status: InquiryStatus): boolean {
  return status === 'completed' || status === 'no-reply-needed'
}

/** 신고 유형 5종. 사용자 웹의 선택지와 같은 어휘다. */
export const REPORT_TYPE_LABELS: Record<string, string> = {
  'fact-error': '사실 오류',
  spoiler: '스포일러',
  omission: '누락',
  'expression-translation': '표현·번역',
  other: '기타',
}

/**
 * 제출자 — 회원·비회원이 채우는 칸이 다르고, 값이 없어도 키는 남는다.
 *
 * 탈퇴 대기와 계정 파기를 구분하지 않는 것은 서버의 결정이다: 화면이 그 구분을 요구하지 않고,
 * 남겨 두면 파기 뒤에도 이름·주소가 어드민 화면에 계속 보인다.
 */
export const inquirySubmitterSchema = z.strictObject({
  type: z.enum(['member', 'visitor']),
  uid: z.string().nullable(),
  name: z.string().nullable(),
  email: z.string().nullable(),
  emailVerified: z.boolean().nullable(),
  /** 비회원만 값이 있다 — 이메일을 지금도 들고 있는지, 파기했는지, 애초에 없었는지. */
  emailStatus: z.enum(['present', 'purged', 'not-provided']).nullable(),
})

/**
 * 신고 맥락 — 가이드 오류 신고가 아니면 이 객체 자체가 없다.
 *
 * 좌표 넷(작품·시즌·회차·신고 유형)은 값이 있다. 서버가 접수 때 회차를 실제로 찾아 그 행을
 * 가리키게 하고(못 찾으면 400), 그 참조는 회차 삭제를 막는다 — 신고가 남아 있는 한 좌표도
 * 남는다. 신고 유형이 비면 서버는 이 객체를 통째로 싣지 않는다.
 *
 * 시즌·회차에 양수 제약은 걸지 않는다. 서버도 DB도 그 제약을 두지 않아 0번(특별편 번호 매김)이
 * 저장될 수 있는데, 표시용 숫자 하나를 엄히 보다가 그 행이 낀 쪽 전부를 날리면 남는 장사가 아니다.
 */
export const inquiryReportSchema = z.strictObject({
  animeId: z.number().int().positive(),
  seasonNumber: z.number().int(),
  episodeNumber: z.number().int(),
  /** 이름만 비는 경우는 있다 — 번역 행이 아직 없는 작품이다. */
  animeTitle: z.string().nullable(),
  /** 「모르겠음」으로 접수하면 비어 있다. */
  blockType: z.string().nullable(),
  reportType: z.string(),
  lang: z.string().nullable(),
})

/** 목록 한 줄 — 본문이 없다. 목록이 보여 주는 것은 표시 제목이고 본문은 상세의 몫이다. */
export const inquiryRowSchema = z.strictObject({
  id: z.number().int().positive(),
  category: z.string(),
  categoryLabel: z.string(),
  status: z.enum(INQUIRY_STATUSES),
  displayTitle: z.string(),
  submitter: inquirySubmitterSchema,
  assigneeAdminId: z.string().nullable(),
  report: inquiryReportSchema.nullable(),
  createdAt: z.string(),
  closedAt: z.string().nullable(),
})

export const inquiryPageSchema = z.strictObject({
  items: z.array(inquiryRowSchema),
  page: z.number().int().positive(),
  size: z.number().int().positive(),
  totalCount: z.number().int().nonnegative(),
})

/** 상세 — 목록 한 줄에 본문과 처리 기록을 더한 형태다(중첩 없이 편다). */
export const inquiryDetailSchema = inquiryRowSchema.extend({
  title: z.string().nullable(),
  content: z.string().nullable(),
  requestedAnimeTitle: z.string().nullable(),
  inProgressAt: z.string().nullable(),
  closingNote: z.string().nullable(),
  updatedAt: z.string(),
})

/** 필터 선택지 — 숨긴 카테고리도 실리고 그 사실을 값으로 알려 준다. */
export const inquiryCategoryRowSchema = z.strictObject({
  slug: z.string(),
  label: z.string(),
  hidden: z.boolean(),
  displayOrder: z.number().int().nullable(),
})

export const inquiryCategoryListSchema = z.strictObject({
  items: z.array(inquiryCategoryRowSchema),
})

export type InquirySubmitter = z.infer<typeof inquirySubmitterSchema>
export type InquiryReport = z.infer<typeof inquiryReportSchema>
export type InquiryRow = z.infer<typeof inquiryRowSchema>
export type InquiryPage = z.infer<typeof inquiryPageSchema>
export type InquiryDetail = z.infer<typeof inquiryDetailSchema>
export type InquiryCategoryRow = z.infer<typeof inquiryCategoryRowSchema>
