import { z } from 'zod'
import { episodeRangeSchema } from './anime'

/**
 * 작품 개요 탭 조회 5종·조작 응답의 스키마.
 *
 * 잡 유형·잡 상태·명령 종류·단계 상태처럼 **계약이 값을 늘릴 수 있는 열거값은 `z.string()`으로
 * 받는다.** 닫힌 열거로 검증하면 서버가 값을 하나 더하는 순간 화면 전체가 파싱 실패로 죽는다 —
 * 알려진 값만 표시 매핑에서 한국어로 바꾸고 나머지는 받은 문자열을 그대로 그린다.
 */

/** 히어로 — 표시명·진행 총합·이력 건수·최근 실행. */
export const animeJobProgressSchema = z.object({
  displayTitle: z.string().min(1),
  jobCount: z.number().int().nonnegative(),
  /** 1화부터 이 회차까지 만들어졌다. null = 성공한 실행이 아직 없다. */
  progressedThrough: z.number().int().positive().nullable(),
  latestJob: z
    .object({
      jobType: z.string(),
      status: z.string(),
      /** 서버가 조립해 내린 완성 URL. null이면 트레이스 버튼을 그리지 않는다. */
      traceUrl: z.string().nullable(),
    })
    .nullable(),
})

/** 등록 설정 카드 — 읽기 전용. 수정 동선은 이 화면에 없다. */
export const animeRegistrationSchema = z.object({
  /** 빈 값 = 필수 재료 결손 */
  wikiEntrypoint: z.string().nullable(),
  /** 토글 축이 아직 없는 등록은 null — 서버가 빈 객체를 지어내지 않는다. */
  sourceToggles: z
    .object({
      subs: z.boolean().optional(),
      anilistImage: z.boolean().optional(),
    })
    .nullable(),
  /** 시즌별 다건. 한 작품이 시즌마다 다른 AniList 작품에 대응한다. */
  anilistMediaIds: z
    .array(
      z.object({
        season: z.number().int().positive(),
        mediaId: z.number().int().positive(),
      }),
    )
    .nullable(),
  tmdbSeriesId: z.number().int().positive().nullable(),
  /** 게시 대상 블록 키 — 카드는 그리지 않지만 응답 형태는 계약대로 받는다. */
  blockSelection: z.array(z.string()).nullable(),
  /** 삽입곡 원천 — 카드 표시 제외 항목(등록 편집 프리필과 응답을 공유한다). */
  musicSource: z.string().nullable(),
  withdrawnAt: z.string().nullable(),
  withdrawnBy: z.string().nullable(),
})

/** 차단 배너 — 둘 다 0이면 화면이 배너를 숨긴다. */
export const blockingSignalsSchema = z.object({
  subtitleMappingUnresolvedCount: z.number().int().nonnegative(),
  subtitleAbsenceUnconfirmedCount: z.number().int().nonnegative(),
})

// 미소화 명령 스키마는 발주 폼과 한 벌이다 — 정본은 선착한 pending-command 모듈.
export {
  pendingCommandSchema,
  pendingCommandListSchema,
} from './pending-command'

const stageStateSchema = z.object({
  status: z.string(),
  unitCount: z.number().int().nonnegative(),
  isolatedCount: z.number().int().nonnegative(),
  succeededCount: z.number().int().nonnegative(),
})

export const jobRowSchema = z.object({
  jobId: z.string().min(1),
  jobType: z.string(),
  status: z.string(),
  /** 계약이 고정한 9키. 키가 늘어도 행이 죽지 않도록 레코드로 받는다. */
  stageStates: z.record(z.string(), stageStateSchema),
  failureReason: z.string().nullable(),
  /** 구간은 값과 표식 한 쌍이다 — 정상 구간 / null(아직 말할 수 없음) / 공집합. */
  requestedRange: episodeRangeSchema.nullable(),
  requestedIsEmpty: z.boolean(),
  effectiveRange: episodeRangeSchema.nullable(),
  effectiveIsEmpty: z.boolean().nullable(),
  traceUrl: z.string().nullable(),
  queuedAt: z.string(),
  cancelRequestedAt: z.string().nullable(),
  cancelRequestedBy: z.string().nullable(),
})

/** 실행 이력 — 시간 역순 전량. 페이징 없음. */
export const jobListSchema = z.object({
  items: z.array(jobRowSchema),
})

/** 잡 취소 접수 스탬프. 멱등이라 재요청에도 최초 스탬프가 온다. */
export const jobCancelResponseSchema = z.object({
  cancelRequestedAt: z.string(),
  cancelRequestedBy: z.string(),
})

export type AnimeJobProgress = z.infer<typeof animeJobProgressSchema>
export type AnimeRegistration = z.infer<typeof animeRegistrationSchema>
export type BlockingSignals = z.infer<typeof blockingSignalsSchema>
export type { PendingCommand, PendingCommandList } from './pending-command'
export type StageState = z.infer<typeof stageStateSchema>
export type JobRow = z.infer<typeof jobRowSchema>
export type JobList = z.infer<typeof jobListSchema>
export type JobCancelResponse = z.infer<typeof jobCancelResponseSchema>
