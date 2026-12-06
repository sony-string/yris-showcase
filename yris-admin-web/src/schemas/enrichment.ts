import { z } from 'zod'

/**
 * 보강 후보 카드 행과 쪽 봉투 (계약 정본은 ARCH-FDH-143 §5 · 칸 18종은 SPEC-FDH-143-api §3).
 *
 * **열거성 두 칸은 `z.string()`으로 받는다** — `blockType`·`harnessStopReason`의 어휘 소유자가
 * 파이프라인이라 값이 늘 수 있고, `z.enum`으로 받으면 계약이 값을 하나 더하는 순간 쪽 전체가
 * 파싱에서 죽는다. 화면은 아는 값만 한국어로 바꾸고 나머지는 원값을 그대로 그린다(ARCH §5).
 *
 * **`decision`만 닫힌 열거다** — 이 축은 계약값이 아니라 **서버가 만든 값**이고 어휘가 `ARCH §5`에
 * 고정돼 있다. 값이 갈리면 카드 자격(버튼·배지·취소 자리)이 통째로 틀어지므로 조용히 통과시키지
 * 않는다.
 *
 * **JSON 세 칸의 안쪽 키는 snake_case 그대로다** — 서버가 계약 JSON을 원문 그대로 통과시키므로
 * (`ARCH §5`) 바깥 응답 칸만 camelCase다.
 */

/** 판정 축 — 저장된 컬럼이 아니라 후보 행과 명령 표면을 맞춰 본 결과다(ARCH §4). */
export const CANDIDATE_DECISIONS = ['none', 'promote', 'reject'] as const

export const candidateDecisionSchema = z.enum(CANDIDATE_DECISIONS)

export type CandidateDecision = z.infer<typeof candidateDecisionSchema>

/**
 * 하네스 지적 한 건 — 채점 기준 · 지적 대상 · 사유 · 근거 줄.
 *
 * `looseObject`라 계약이 키를 더해도 통과한다(레포 선례 `schemas/auth.ts`·`schemas/anime.ts`).
 * `evidence_line`은 **밑줄 이름 그대로**이고 근거 줄이 없는 지적에서는 `null`이다.
 */
export const harnessFindingSchema = z.looseObject({
  criterion: z.string(),
  target: z.string(),
  reason: z.string(),
  evidence_line: z.number().int().nullable(),
})

export type HarnessFinding = z.infer<typeof harnessFindingSchema>

/** 카드 행 18칸 = 뷰 컬럼 16종 + 지목 키 `candidateId` + 판정 축 `decision`. */
export const enrichmentCandidateSchema = z.object({
  /** 조작의 지목 키 — 명령 번호는 오가지 않는다(SD-6). */
  candidateId: z.string().min(1),
  episodeN: z.number().int(),
  /** 회차 제목. 비면 「회차 제목 미확보」다 — 다른 빈 값과 뜻이 다르다(SD-7). */
  targetLabel: z.string().nullable(),
  blockType: z.string().min(1),
  confidenceScore: z.number().nullable(),
  thresholdT: z.number().nullable(),
  /** 승격하면 그대로 본문이 되는 제안 문장. 빈 문자열이면 「구조 파손」이다. */
  candidateContent: z.string(),
  /**
   * 승격 시 저장되는 값 그대로. **화면이 구조를 읽지 않는다** — 형태를 스키마로 못 박으면
   * 계약이 키를 더할 때 응답이 조용히 낡는다(SD-7).
   */
  candidatePayload: z.unknown(),
  citationLines: z.array(z.number().int()),
  /** 각 원소가 `<작품 id>:<종류>:<슬러그>` 꼴이며 화면은 원값을 그대로 나열한다. */
  entityRefs: z.array(z.string()),
  conditionLineCite: z.boolean(),
  conditionConfidence: z.boolean(),
  conditionNoForwardBleed: z.boolean(),
  conditionHarness: z.boolean(),
  conditionNoNewEntity: z.boolean(),
  harnessStopReason: z.string().nullable(),
  harnessFindings: z.array(harnessFindingSchema),
  decision: candidateDecisionSchema,
})

export type EnrichmentCandidate = z.infer<typeof enrichmentCandidateSchema>

/**
 * 쪽 봉투 — 공용 `PageResponse<T>` 그대로다(형제 목록의 `totalCount` 선례와 같은 이름).
 *
 * `size`는 **서버가 접은 실효값**이다. 화면이 그리는 「쪽당 N건」과 마지막 쪽 계산이 이 값을 쓰므로
 * 서버가 기본값을 바꾸면 화면이 따라간다(SPEC §3).
 */
export const enrichmentCandidatePageSchema = z.object({
  items: z.array(enrichmentCandidateSchema),
  page: z.number().int().positive(),
  size: z.number().int().positive(),
  /** 좁힌 뒤의 전체 건수 — 「큐가 실제로 비었다」가 0으로 성립한다(FR-9). */
  totalCount: z.number().int().nonnegative(),
})

export type EnrichmentCandidatePage = z.infer<
  typeof enrichmentCandidatePageSchema
>
