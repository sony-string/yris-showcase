import { z } from 'zod'

/**
 * 작품 회차 메타 탭 조회 3종·반영 실행 응답의 스키마.
 *
 * **열거값은 전부 `z.string()`으로 받는다** — 반영 상태·수집 방식·매핑 갈래·실패 갈래 코드는
 * 계약이 값을 늘릴 수 있다. 닫힌 열거로 검증하면 서버가 값 하나를 더하는 순간 목록 전체가 파싱
 * 실패로 죽는다. 알려진 값만 표시 매핑에서 한국어로 바꾸고 나머지는 받은 문자열을 그대로 그린다.
 */

/** 제목 한 칸과 그 수집 방식. 값이 없으면 미확보이고, 유래는 값과 함께 서거나 함께 빈다. */
export const metadataTitleSchema = z.object({
  value: z.string().nullable(),
  provenance: z.string().nullable(),
})

/** 탭 상단 한 장 — 제목 4축·잔량 3종·반영 실행 가능 여부. */
export const animeMetadataSummarySchema = z.object({
  titles: z.object({
    /** 유일하게 교정 입력이 서는 축 — 계약이 유래를 싣는 작품 축 값이 이것 하나다. */
    ko: metadataTitleSchema,
    native: z.string().nullable(),
    romaji: z.string().nullable(),
    /** 파이프라인이 수집한 영어 제목. */
    english: z.string().nullable(),
    /**
     * 운영 DB 영어 제목 — 작품 관리에서 정한 값이다(FDH-135 SD-17). 갈림 판정은 서버 몫이고 화면은
     * 다시 비교하지 않는다. 두 필드가 빠진 옛 응답은 «갈림 없음»으로 읽는다 — 어드민 서버보다 화면이
     * 먼저 배포돼도 탭 전체가 파싱 실패로 죽지 않게.
     */
    englishServing: z.string().nullable().default(null),
    englishDiverged: z.boolean().default(false),
  }),
  pending: z.object({
    titleKoMissing: z.number().int().nonnegative(),
    notApplied: z.number().int().nonnegative(),
    sourceMappingUnresolved: z.number().int().nonnegative(),
  }),
  /** 거짓이면 반영 실행 수단을 아예 그리지 않는다 — 눌러도 전부 실패하는 버튼을 두지 않는다. */
  applyAvailable: z.boolean(),
})

/** 회차 한 줄 — 수집값과 운영 DB 값이 각각 따로 오고 상태는 서버가 판정해 싣는다. */
export const episodeMetadataRowSchema = z.object({
  episodeOrdinal: z.number().int().positive(),
  collected: z.object({ en: metadataTitleSchema, ko: metadataTitleSchema }),
  /** 운영 DB에 실린 값. 포인터가 비었거나 그 칸이 비었으면 `null`이며 화면은 둘을 같게 다룬다. */
  serving: z.object({ en: z.string().nullable(), ko: z.string().nullable() }),
  applyState: z.string(),
})

/** 회차 목록 — **전량**이다. 쪽 나누기는 화면이 한다(ARCH §5). */
export const episodeMetadataListSchema = z.object({
  items: z.array(episodeMetadataRowSchema),
  totalCount: z.number().int().nonnegative(),
  /** 반영이 끝나지 않은 회차 수 — 「처리 대상 n건 · 반영 완료 m건 / 전체 N건」의 재료다. */
  pendingCount: z.number().int().nonnegative(),
})

/** 소스 항목 한 줄 — 붙은 것과 검수 필요가 같은 모양으로 온다. */
export const sourceMappingRowSchema = z.object({
  source: z.string(),
  sourceKey: z.string(),
  mappingState: z.string(),
  episodeOrdinal: z.number().int().positive().nullable(),
  /** 실패 갈래 코드. 사람 말로 옮기는 것은 화면 몫이고 표에 없는 값은 그대로 그린다. */
  marker: z.string().nullable(),
  correctionChannel: z.string().nullable(),
  /** 소스가 보여 준 스냅샷 — **회차 제목의 정본이 아니다**. 화면이 그 표시를 붙인다. */
  sourceTitleEn: z.string().nullable(),
  sourceTitleKo: z.string().nullable(),
  sourceAirDate: z.string().nullable(),
  commandPending: z.boolean(),
  pendingOrdinal: z.number().int().positive().nullable(),
})

/** 소스 매핑 목록 — 전량. 행 수는 미처리 건수가 아니다. */
export const sourceMappingListSchema = z.object({
  items: z.array(sourceMappingRowSchema),
  totalCount: z.number().int().nonnegative(),
})

/** 반영 실행의 행별 결과 — 한 행이 실패해도 나머지는 반영되므로 성공·실패 하나로 접히지 않는다. */
export const episodeApplyResultSchema = z.object({
  results: z.array(
    z.object({
      episodeOrdinal: z.number().int().positive(),
      outcome: z.string(),
      reason: z.string().nullable(),
    }),
  ),
})

export type MetadataTitle = z.infer<typeof metadataTitleSchema>
export type AnimeMetadataSummary = z.infer<typeof animeMetadataSummarySchema>
export type EpisodeMetadataRow = z.infer<typeof episodeMetadataRowSchema>
export type EpisodeMetadataList = z.infer<typeof episodeMetadataListSchema>
export type SourceMappingRow = z.infer<typeof sourceMappingRowSchema>
export type SourceMappingList = z.infer<typeof sourceMappingListSchema>
export type EpisodeApplyResult = z.infer<typeof episodeApplyResultSchema>
