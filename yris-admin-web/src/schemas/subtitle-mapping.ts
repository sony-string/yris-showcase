import { z } from 'zod'

/**
 * 자막 매핑 탭 조회 응답의 스키마 (SPEC-FDH-142-api §3 — Zod 수기 소비, D-36).
 *
 * `status`만 닫힌 열거다 — SPEC이 와이어 값 4종을 리터럴 union으로 수기 작성하라고 확정했다
 * (행 상태는 서버 판정 결과라 어휘가 계약이다). 그 밖의 문자열(소스·마커·엔트리)은 열어 둔다.
 */

/** 행 상태 — 서버가 판정해 내린 값 그대로다. 화면이 표면을 대조해 상태를 만들지 않는다(ARCH D-1). */
export const subtitleMappingStatusSchema = z.enum([
  'auto',
  'manual',
  'none',
  'absence_suspected',
])

/**
 * 부재 의심 행의 보조 값 — `status`가 `absence_suspected`일 때만 실린다.
 *
 * 빈 문자열은 값 부재의 정상 표기다(계약 §3.6) — `null`로 바꾸지 않고 그대로 받는다.
 */
export const subtitleAbsenceSchema = z.object({
  candidateCount: z.number().int().nonnegative(),
  marker: z.string(),
  sourceEntry: z.string(),
  sourceEntryUrl: z.string(),
})

/** 회차 한 행 — 대표 매핑 행의 값과 그 회차의 매핑 행 수. */
export const subtitleMappingRowSchema = z.object({
  episodeOrdinal: z.number().int().positive(),
  status: subtitleMappingStatusSchema,
  file: z.string().nullable(),
  /** 사람이 매단 주소 — 수기 유래만 실린다(자동 행은 계약상 `null` 고정). */
  fileUrl: z.string().nullable(),
  entry: z.string().nullable(),
  entryUrl: z.string().nullable(),
  /** 그 회차의 매핑 행 수 — 2 이상이면 대표 외 파일이 있다. */
  fileCount: z.number().int().nonnegative(),
  absence: subtitleAbsenceSchema.nullable(),
})

/** 회차 축 전량 — 쪽 나누기는 화면이 한다(ARCH §6 D-4). */
export const subtitleMappingListSchema = z.object({
  /** 매핑·부재 행에서 관측된 소스 어댑터 이름. 행이 없으면 `null`. */
  source: z.string().nullable(),
  axisSize: z.number().int().nonnegative(),
  unmappedCount: z.number().int().nonnegative(),
  rows: z.array(subtitleMappingRowSchema),
})

export type SubtitleMappingStatus = z.infer<typeof subtitleMappingStatusSchema>
export type SubtitleAbsence = z.infer<typeof subtitleAbsenceSchema>
export type SubtitleMappingRow = z.infer<typeof subtitleMappingRowSchema>
export type SubtitleMappingList = z.infer<typeof subtitleMappingListSchema>
