import { z } from 'zod'

/**
 * 삽입곡 링크 탭 조회의 스키마 (계약 정본은 ARCH-FDH-141 §5 · SPEC-FDH-141-api §3).
 *
 * **`kind`·`status`·`issue`·`verifyState`는 `z.string()`으로 받는다** — 어휘의 소유자가
 * 파이프라인이라 값이 늘 수 있고, 닫힌 열거로 받으면 그 순간 목록 전체가 파싱에서 죽는다.
 * 화면은 아는 값만 한국어로 바꾸고 나머지는 원값을 그대로 그린다(ARCH §5).
 *
 * **`songKey`는 SD-8(계약 개정) 반영 전까지 nullable이다** — 목 데이터가 반영 전·후 두 시점을
 * 다 설 수 있게 한다. 반영 확인 후 필수로 조인다(SPEC-FDH-141-web §5 — 착수 게이트).
 */

/** 링크 한 줄 — `v_song_link` 컬럼에서 곡 행과 중복인 축을 뺀 9종이다. */
export const songLinkRowSchema = z.object({
  /** 승인·반려가 대상을 지목하는 키(UUID). */
  linkId: z.string(),
  platform: z.string(),
  /** 재생 페이지 주소. 사멸(`removed`) 행과 수기 대기 행은 식별자 파기·부재로 `null`이다. */
  url: z.string().nullable(),
  /** 결정론 매칭 점수. 사람이 직접 넣은 행과 수기 대기 행은 점수가 없다. */
  matchScore: z.number().nullable(),
  status: z.string(),
  lastVerifiedAt: z.string(),
  verifyDueAt: z.string(),
  /** 재검증 상태 산출값(`ok`·`due`·`failed`) — `failed`는 확인 실패이지 죽음이 아니다(ARCH §4). */
  verifyState: z.string(),
  /** 플랫폼 접근이 막혀 수기 모드로 돌고 있는가 — Spotify 차단 강등의 표지다. */
  platformDegraded: z.boolean(),
})

/** 그 자리를 가리키는 미소화 판정 — 값이 있으면 자리가 소화 대기다(SD-11 링크 층). */
export const pendingJudgmentSchema = z.object({
  /** `song_link_confirm` 또는 `song_link_reject` — 모르는 값도 행을 죽이지 않는다. */
  commandType: z.string(),
  /** 수기 신규가 적재해 둔 주소. 승인·반려면 `null`이다. */
  url: z.string().nullable(),
})

/** 자리 하나 — 링크 행이 0건이어도 빈 배열로 선다(빈 자리가 이 화면의 첫 처리 대상이다, SD-3). */
export const songSlotSchema = z.object({
  /** 그 자리의 링크 전량(전 status) — 후보만 걸러 그리는 것은 화면 몫이다. */
  links: z.array(songLinkRowSchema),
  pending: pendingJudgmentSchema.nullable(),
})

/** 곡 한 줄 — `v_song_review_queue` 컬럼 10종에 서버가 `songKey`·`slots`를 더한 형태다. */
export const songRowSchema = z.object({
  animeId: z.number().int().positive(),
  /** 곡명 — 행의 정체이자 재등재(교정) 호출의 키다. */
  title: z.string(),
  kind: z.string(),
  /** 미상이면 빈 문자열이며 null이 되지 않는다(계약). */
  artist: z.string(),
  /** 첫 등장 통산 회차. 등록 실패 항목은 좌표를 얻지 못해 `null`이다. */
  startOrdinal: z.number().int().nullable(),
  /** 마지막 등장 통산 회차. `null`이면 열린 범위(방영 중)거나 등록 실패 항목이다. */
  endOrdinal: z.number().int().nullable(),
  /** 소스 원 표기(예: "1-47, 1000") — 파싱 결과와 눈으로 대조하는 축이다. */
  episodeRange: z.string(),
  provenance: z.string(),
  /** 곡이 되지 못한 사유. 비어 있으면 정상 곡 행이다. */
  issue: z.string().nullable(),
  actorName: z.string().nullable(),
  /** 곡·링크 결합 키 — SD-8 반영 전 nullable(§1 동결). 등록 실패 항목은 키가 없다. */
  songKey: z.string().nullable(),
  /** YouTube·Spotify 자리 2개 고정 객체. 등록 실패 항목은 자리 자체가 없어 `null`이다. */
  slots: z
    .object({ youtube: songSlotSchema, spotify: songSlotSchema })
    .nullable(),
})

/** 곡 목록 — **전량**이다. 필터·검색·잔량 계수·쪽 나누기는 화면이 한다(ARCH §6 LD-2). */
export const songLinkListSchema = z.object({
  items: z.array(songRowSchema),
})

export type SongLinkRow = z.infer<typeof songLinkRowSchema>
export type PendingJudgment = z.infer<typeof pendingJudgmentSchema>
export type SongSlot = z.infer<typeof songSlotSchema>
export type SongRow = z.infer<typeof songRowSchema>
export type SongLinkList = z.infer<typeof songLinkListSchema>
