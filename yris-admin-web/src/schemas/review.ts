import { z } from 'zod'
import { commandRowExtraFields } from './pending-command'

/**
 * 블록 검수 작업대 조회·조작의 스키마.
 *
 * 상태·블록 종류·신호 키·명령 유형처럼 **계약이 값을 늘릴 수 있는 자리는 `z.string()`으로
 * 받는다**(닫힌 열거 금지). 서버가 값을 하나 더하는 순간 화면 전체가 파싱 실패로 죽는 대신,
 * 아는 값만 표시 매핑에서 한국어로 바꾸고 나머지는 받은 문자열을 그대로 그린다.
 */

/** 뷰 4튜플 인코딩 문자열 — `{animeId}:{boundary}:{lang}:{blockType}`. */
const viewKeySchema = z.string().min(1)

/**
 * 「사실만 반영」이 사실을 바꿔 다음 증분 잡에서 다시 만들어질 뷰인가. 승인 판정에는 들지 않는다.
 * 서버가 아직 싣지 않는 응답은 거짓으로 읽는다.
 */
const rebuildPendingFields = {
  rebuildPending: z.boolean().default(false),
  rebuildPendingAt: z.string().nullable().default(null),
  /** 다시 만들어질 까닭 — 사실 교정·공개 회차 변경·둘 다. 옛 응답은 null(사실 교정으로 읽는다). */
  rebuildPendingOrigin: z
    .enum(['fact', 'reveal', 'both'])
    .nullable()
    .default(null),
  /** 대표가 사람이 고친 판이라 다시 만든 새 판을 비교해 골라야 하는 뷰. 신호·승인 판정에는 들지 않는다. */
  revisitView: z.boolean().default(false),
}

/** 탭 스트립·축 바의 모수가 되는 목록 행. 일괄 자격은 서버 판정값이라 화면이 다시 계산하지 않는다. */
export const reviewViewSummarySchema = z.object({
  viewKey: viewKeySchema,
  blockType: z.string(),
  status: z.string(),
  signalCount: z.number().int().nonnegative(),
  isBatchApprovable: z.boolean(),
  ...rebuildPendingFields,
})

/** `maxBoundary`가 null이면 물질화된 뷰가 아직 없다. */
export const reviewQueuePageSchema = z.object({
  maxBoundary: z.number().int().positive().nullable(),
  items: z.array(reviewViewSummarySchema),
})

/** 자동 심판의 지적 하나 — 기준·대상·사유·수리 지침 네 자리. */
export const findingSchema = z.object({
  criterion: z.string(),
  target: z.string(),
  reason: z.string(),
  repairNote: z.string().nullable(),
})

/**
 * 값 교정이 지목할 수 있는 카드. `viewPath`로 렌더한 카드와 짝짓고 명령에 그대로 되돌려 보낸다.
 *
 * 근원 축(접기 키·사실 경로·회차)은 읽기 전용이다 — 근원 방식 적재에도 화면은 싣지 않고 서버가
 * 카드 경로로 다시 읽어 채운다. 근원 방식 칸들은 서버보다 화면이 먼저 배포돼도 상세가 죽지 않게
 * 「닫힘」 기본값을 둔다.
 */
/** 카드를 만든 회차별 사실 하나(읽기 전용). */
const cardSourceSchema = z.object({
  /** 그 사실의 저장 접기 키 — 같은 카드로 접힌 사실끼리 다를 수 있다(읽기 전용). */
  foldKey: z.string(),
  episodeOrdinal: z.number().int(),
  factPath: z.string(),
  fields: z.record(z.string(), z.unknown()),
})

export const cardTargetSchema = z.object({
  viewPath: z.string(),
  /** 빈 배열이면 이 카드는 여기서 고칠 수 없다. */
  editableFields: z.array(z.string()),
  foldKey: z.string().nullable().default(null),
  factPath: z.string().nullable().default(null),
  episodeOrdinal: z.number().int().nullable().default(null),
  /** 이 뷰에서 같은 원천 사실이 낸 카드 수(이 카드 포함) — 카드 삭제가 함께 지우는 수다. */
  factCardCount: z.number().int().positive().default(1),
  /** 원천 사실 고치기가 가능한가 — 고칠 필드와 회차별 사실이 있을 때만 참(언어 무관). */
  sourceEditable: z.boolean().default(false),
  /** 카드 삭제가 가능한가 — 재개전 카드가 아닐 때만 참(언어 무관). */
  removable: z.boolean().default(false),
  /**
   * 카드가 지금 보여 주는 값을 낸 회차별 사실(회차 오름차순) — 원천 사실 고치기가 그중 하나를
   * 순번으로 고른다. `fields`는 그 사실의 값 중 카드에 보이는 필드의 영어 값이다. 출처가 아직
   * 없으면(다음 잡이 채운다) null이고 원천 사실 고치기가 닫힌다.
   */
  sources: z.array(cardSourceSchema).nullable().default(null),
})

/** 하네스 사유 — 지적 목록은 싣지 않는다(마지막 수리 라운드 기록이라 게시본과 어긋날 수 있다). 지적의 단일 소스는 품질 판정이다. */
const harnessReasonSchema = z.object({
  code: z.string(),
  roundsAttempted: z.number().int().nonnegative().nullable(),
  repairAdopted: z.boolean(),
})

const forwardBleedReasonSchema = z.object({
  evidence: z.array(
    z.object({
      line: z.number().int(),
      futureOrdinal: z.number().int(),
      evidenceValid: z.boolean(),
    }),
  ),
  /** 누출 근거의 사실 번역 — 좌표 대신 「미래의 어떤 사실이 앞질러 실렸나」를 읽는다. 결손 허용. */
  evidenceFacts: z
    .array(
      z.object({
        futureOrdinal: z.number().int(),
        source: z.string(),
        content: z.string(),
      }),
    )
    .nullish(),
})

const isolationReasonSchema = z.object({
  code: z.string(),
  marker: z.string(),
  /** 격리 실측 근거 — 위반 메시지 목록. 결손 허용. */
  errors: z.array(z.string()).nullish(),
})

export const reviewViewDetailSchema = z.object({
  status: z.string(),
  /** 계약 봉투째 — 프리뷰와 원본 JSON이 같은 값을 쓴다(추가 조회 없음). */
  payload: z.unknown(),
  payloadLen: z.number().int().nonnegative(),
  /** 켜진 신호만 판단 항목이 된다. 모르는 키가 늘어도 항목이 죽지 않도록 레코드로 받는다. */
  signals: z.record(z.string(), z.boolean()),
  /** 게이트 2값은 계약 뷰 가산 전이라 결손이 정상이다 — 미상을 미통과로 읽지 않는다. */
  gate1Passed: z.boolean().nullish(),
  gate2Passed: z.boolean().nullish(),
  /** 켜진 신호의 사유. 없으면 키가 아예 없다 — 결손은 화면이 문구로 드러낸다. */
  reasons: z.object({
    harness: harnessReasonSchema.optional(),
    forwardBleed: forwardBleedReasonSchema.optional(),
    isolation: isolationReasonSchema.optional(),
  }),
  /** 참고 축 — 실패해도 상태를 내리지 않아 차단 항목과 갈라 세운다. */
  quality: z.object({
    decision: z.string().nullable(),
    stopReason: z.string().nullable(),
    /** NULL은 채점 기록 자체가 없다는 뜻 — 빈 배열(지적 없음)과 다르다. */
    findings: z.array(findingSchema).nullable(),
  }),
  /** 원어(EN) 형제 판의 판정 — 번역 행 전용. KO 승인이 EN을 동반 승인한다. 결손 허용. */
  sourceQuality: z
    .object({
      decision: z.string().nullable(),
      stopReason: z.string().nullable(),
      findings: z.array(findingSchema).nullable(),
    })
    .nullish(),
  /** 원어(EN) 형제 활성 판의 상태 — 번역 행 전용 승인 가드 재료. KO 승인이 원어를 동반 승인하므로 원어가 먼저 검증 상태여야 한다. 원어 행·형제 부재는 null. */
  sourceStatus: z.string().nullish(),
  /** 환각 자문(비차단) — 게시를 막지 않아 신호 짝이 없다. 발췌는 파이프라인 영어 추출 서술. 결손 허용. */
  hallucination: z
    .object({
      reasonCode: z.string().nullable(),
      count: z.number().int().nonnegative().nullable(),
      claims: z.array(z.string()),
    })
    .nullish(),
  maskTokenCount: z.number().int().nonnegative(),
  maskedSurfaces: z.array(z.string()),
  /** 승인 가드 판정 재료 — 화면이 자격 규칙을 다시 짜지 않고 이 값을 읽는다. */
  pendingCommandCount: z.number().int().nonnegative(),
  quarantineConfirmedBy: z.string().nullable(),
  quarantineConfirmedAt: z.string().nullable(),
  /** 미래 내용 누출 검역을 푼 이력 — 위험 신호가 아니라 정체 표시다. 결손 허용. */
  releasedBy: z.string().nullish(),
  releasedAt: z.string().nullish(),
  /** 서버가 조립해 내린 완성 URL. null이면 트레이스 버튼을 그리지 않는다. */
  generatedTraceUrl: z.string().nullable(),
  cardTargets: z.array(cardTargetSchema),
  ...rebuildPendingFields,
  /** 사람이 직접 고친 판인가. 정체 표시일 뿐 위험 신호가 아니다. */
  adminEdited: z.boolean().default(false),
})

export const viewVersionSchema = z.object({
  version: z.number().int().positive(),
  isActive: z.boolean(),
  status: z.string(),
  createdAt: z.string().nullable(),
  /** 판 축 게시 시각 — 되돌리기 자격·재생성 배지 판정의 재료다. */
  versionPublishedAt: z.string().nullable(),
  adminEdited: z.boolean().default(false),
})

/** 목록에는 본문이 없다 — 고른 판만 단건으로 읽는다. */
export const viewVersionListSchema = z.object({
  items: z.array(viewVersionSchema),
})

export const viewVersionDetailSchema = z.object({
  payload: z.unknown(),
})

/** 그 뷰 대상 미소화 명령(작품 개요 탭과 공유하는 표면 — `?viewKey`로 좁힌다). */
export const viewCommandSchema = z.object({
  commandId: z.string().min(1),
  commandType: z.string(),
  /** 서버가 조립한 대상 라벨 — 화면이 식별자를 이름으로 푸는 일을 하지 않는다. */
  targetLabel: z.string(),
  createdAt: z.string(),
  ...commandRowExtraFields,
})

export const viewCommandListSchema = z.object({
  items: z.array(viewCommandSchema),
})

export const commandEnqueueResponseSchema = z.object({
  commandId: z.string().min(1),
})

export type ReviewViewSummary = z.infer<typeof reviewViewSummarySchema>
export type ReviewQueuePage = z.infer<typeof reviewQueuePageSchema>
export type ReviewViewDetail = z.infer<typeof reviewViewDetailSchema>
export type Finding = z.infer<typeof findingSchema>
export type CardTarget = z.infer<typeof cardTargetSchema>
export type CardSource = z.infer<typeof cardSourceSchema>
export type ViewVersion = z.infer<typeof viewVersionSchema>
export type ViewVersionList = z.infer<typeof viewVersionListSchema>
export type ViewCommand = z.infer<typeof viewCommandSchema>
