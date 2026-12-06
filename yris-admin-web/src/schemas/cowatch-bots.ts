import { z } from 'zod'

/**
 * 같이보기 시계 봇 관리 계약 (짝: `api/cowatch-bots.ts` · ARCH-FDH-307 §5 ① 어드민 API).
 *
 * 칸 이름은 ARCH §5 그대로다 — 화면이 이름을 새로 짓지 않는다(SPEC-FDH-307-admin-fe §3.2).
 *
 * - 모든 객체는 `z.strictObject`다. 모르는 키(예: `refreshToken`)가 오면 파싱이 실패해 그 값을 그리지
 *   않는다(SC-4). 응답 검증 실패는 조회 실패와 같게 다루고 행을 걸러 내지 않는다.
 * - 값 목록 칸(`status`·`endReason`·`connection`·기록 `type`)은 `z.string()`이다. 서버가 값을 하나
 *   늘렸다고 화면 전체가 오류로 떨어지면 안 된다 — 모르는 값은 회색 「알 수 없음」으로 그린다.
 * - 시각 칸은 `z.string()`이고 화면에서만 바꾼다.
 *
 * 토큰 칸은 어느 응답 스키마에도 없다 — 토큰은 어드민 서버가 core에서 받아 봇 서버에 넘긴다(ARCH-FDH-336 §5 ①).
 */

const int = z.number().int()
const timestamp = z.string()

/** 봇 서버(감독) — 연결 실패면 `instanceId`·`startedAt`이 null이다. 명령 응답은 `startedAt`이 null일 수 있다. */
export const cowatchBotServerSchema = z.strictObject({
  reachable: z.boolean(),
  instanceId: z.string().nullable(),
  startedAt: timestamp.nullable(),
})

/**
 * 회차 조각 — `titleKo`는 admin-api가 작품 DB에서 채운다. 작품 DB에 그 회차가 없으면(지운 작품) 번호도
 * null이다(ARCH §5 ① 공통 조각 주석). 화면은 「—」.
 */
export const cowatchBotEpisodeSchema = z.strictObject({
  cowatchEpisodeId: int,
  seasonNumber: int.nullable(),
  episodeNumber: int.nullable(),
  titleKo: z.string().nullable(),
})

/** 대기 안내 채팅 — 봇이 다음 화로 넘기기 `leadSec`초 전에 방 채팅으로 보내는 두 줄. 빈 글은 보내지 않는다. */
export const cowatchBotWaitNoticeSchema = z.strictObject({
  leadSec: int,
  nextEpisodeText: z.string(),
  finalEpisodeText: z.string(),
})

export const cowatchBotSettingsSchema = z.strictObject({
  cowatchTitleId: int,
  startCowatchEpisodeId: int,
  endCowatchEpisodeId: int,
  roomTitle: z.string(),
  reopenAfterFinal: z.boolean(),
  endTrimSec: int,
  waitNotice: cowatchBotWaitNoticeSchema,
  /**
   * 방 OTT — `NETFLIX`·`TVING`·`COUPANG_PLAY`(SPEC-FDH-409-admin §3.6). 값 목록 칸이라 `z.string()`이다. 모르는 값은 원문으로
   * 그린다(US-7.4). 저장 본문에도 늘 싣는다(봇 바꾸기에서 빠지면 서버는 지금 값을 쓴다).
   */
  provider: z.string(),
})

/** 봇의 계정이 지운 시스템 계정이면 `nickname`·`nicknameCode`가 null이다(ARCH-FDH-307 §5 ①). */
export const cowatchBotAccountSchema = z.strictObject({
  uid: z.string(),
  nickname: z.string().nullable(),
  nicknameCode: z.string().nullable(),
})

/** 진행 — `RUNNING`이고 방이 있을 때만 온다(`OPENING`이면 `run.progress`가 null). */
export const cowatchBotProgressSchema = z.strictObject({
  roomId: z.string(),
  roomTitle: z.string(),
  roomOpenedAt: timestamp,
  episode: cowatchBotEpisodeSchema,
  nextEpisode: cowatchBotEpisodeSchema.nullable(),
  positionMs: int,
  episodeLengthMs: int,
  viewerCount: int,
  roundIndex: int,
  roundTotal: int,
  connection: z.string(),
})

/** 봇 실행 — 화면은 `status`·`endReason`을 계산하지 않고 받은 값을 그린다. */
export const cowatchBotRunSchema = z.strictObject({
  status: z.string(),
  endReason: z.string().nullable(),
  startedAt: timestamp.nullable(),
  endedAt: timestamp.nullable(),
  lastReportAt: timestamp.nullable(),
  configVersion: int.nullable(),
  pendingConfigVersion: int.nullable(),
  progress: cowatchBotProgressSchema.nullable(),
})

const summaryShape = {
  botId: z.string(),
  account: cowatchBotAccountSchema,
  title: z.strictObject({
    cowatchTitleId: int,
    /** 지운 작품이면 null — 화면은 「—」. */
    titleKo: z.string().nullable(),
  }),
  range: z.strictObject({
    start: cowatchBotEpisodeSchema,
    end: cowatchBotEpisodeSchema,
  }),
  playableCount: int,
  roomTitle: z.string(),
  run: cowatchBotRunSchema,
}

/** 목록 행 = 봇요약 7칸(ARCH §5 ①). */
export const cowatchBotSummarySchema = z.strictObject(summaryShape)

/** 봇 서버 연결 실패면 `runningCount` null·`items` [](LD-4). 순서는 감독이 정한 추가한 순서다. */
export const cowatchBotListSchema = z.strictObject({
  botServer: cowatchBotServerSchema,
  runningCount: int.nullable(),
  items: z.array(cowatchBotSummarySchema),
})

/** 상세 = 봇요약 + 감독 `Bot` 칸. 명령 응답도 이 모양이다. */
export const cowatchBotDetailSchema = z.strictObject({
  ...summaryShape,
  botServer: cowatchBotServerSchema,
  settings: cowatchBotSettingsSchema,
  configVersion: int,
  createdAt: timestamp,
  createdBy: z.string(),
  updatedAt: timestamp,
  updatedBy: z.string(),
})

/** 상세 조회만 — 봇 서버 연결 실패면 200 `{ botServer }`만 온다(`reachable` false 고정). */
export const cowatchBotUnreachableSchema = z.strictObject({
  botServer: cowatchBotServerSchema.extend({ reachable: z.literal(false) }),
})

export const cowatchBotDetailResultSchema = z.union([
  cowatchBotDetailSchema,
  cowatchBotUnreachableSchema,
])

/** 기록 한 건 — `detail`은 종류마다 칸이 다르다. 글로 바꿀 때 칸이 없거나 모양이 다르면 그 부분만 비운다. */
export const cowatchBotEventSchema = z.strictObject({
  seq: int,
  type: z.string(),
  occurredAt: timestamp,
  detail: z.record(z.string(), z.unknown()),
})

/** 최근 200건 이하, 최신순, 페이지 없음 — 쪽은 화면이 나눈다(LD-14). */
export const cowatchBotEventListSchema = z.strictObject({
  botServer: cowatchBotServerSchema,
  items: z.array(cowatchBotEventSchema),
})

export type CowatchBotServer = z.infer<typeof cowatchBotServerSchema>
export type CowatchBotEpisode = z.infer<typeof cowatchBotEpisodeSchema>
export type CowatchBotWaitNotice = z.infer<typeof cowatchBotWaitNoticeSchema>
export type CowatchBotSettings = z.infer<typeof cowatchBotSettingsSchema>
export type CowatchBotAccount = z.infer<typeof cowatchBotAccountSchema>
export type CowatchBotProgress = z.infer<typeof cowatchBotProgressSchema>
export type CowatchBotRun = z.infer<typeof cowatchBotRunSchema>
export type CowatchBotSummary = z.infer<typeof cowatchBotSummarySchema>
export type CowatchBotList = z.infer<typeof cowatchBotListSchema>
export type CowatchBotDetail = z.infer<typeof cowatchBotDetailSchema>
export type CowatchBotDetailResult = z.infer<
  typeof cowatchBotDetailResultSchema
>
export type CowatchBotEvent = z.infer<typeof cowatchBotEventSchema>
export type CowatchBotEventList = z.infer<typeof cowatchBotEventListSchema>

/** 적용 시점 — 돌고 있는 봇의 설정 바꾸기에만 싣는다(꺼진 봇은 null, ARCH §5 ①). */
export type CowatchBotApplyMode = 'NEXT_ROUND' | 'RESTART_NOW'

/** 상세 조회 결과가 봇 서버 연결 실패 모양인지. */
export function isBotServerUnreachable(
  result: CowatchBotDetailResult,
): result is z.infer<typeof cowatchBotUnreachableSchema> {
  return !('botId' in result)
}
