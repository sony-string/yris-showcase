import { z } from 'zod'
import { VIDEO_ID_PATTERN } from '@/lib/ott/providers'

/**
 * 패널 ↔ 플레이어 어댑터 메시지(정본 ARCH-FDH-234 §5.6 · SD-24, 구현 SPEC-FDH-234-ext-player §3.2).
 *
 * 골격 `playerChannel`(패널 쪽)과 넷플릭스 탭 스크립트(`src/player/`)가 함께 쓰고, FDH-233
 * sync-engine이 받는다. 패널과 탭 스크립트는 같은 번들이라 `strictObject`로 둔다 — 확장이 바뀌면
 * 옛 탭 스크립트는 통로가 끊겨 두 판이 섞이지 않는다. 칸은 더하기만 한다(SD-8의 형식 규칙).
 *
 * `tab/revert`(탭 스크립트 → 백그라운드)는 이 파일이 아니라 ext-handoff가 더하는
 * `schemas/messages.ts`의 ARCH §5.5 내부 메시지다.
 */

/**
 * 회차 코드 — 넷플릭스 `/watch/<숫자 1~20자리>`, TVING `/player/E<숫자 9자리>`·영화 `/player/M<숫자 1~9자리>`,
 * 쿠팡플레이 `/play/<소문자 UUID>/…`의 1번 묶음(SPEC-FDH-409-extension §3.4 표 1 · SD-40).
 * 옛 키 `netflixVideoId`는 받지 않는다(같은 번들).
 */
const videoId = z.string().regex(VIDEO_ID_PATTERN)

/** 밀리초 정수. */
const ms = z.number().int().nonnegative()

/**
 * TVING 페이지 구간 `[시작, 끝]` 초 — 0 이상 정수 두 칸이고 끝 > 시작(SPEC-FDH-409-extension §3.4 표 1 ·
 * §3.10 · SD-36). 값이 없으면 키를 뺀다.
 */
const pageSeconds = z
  .tuple([z.number().int().nonnegative(), z.number().int().nonnegative()])
  .refine(([start, end]) => end > start)

export const tabToPanelMessageSchema = z.discriminatedUnion('type', [
  z.strictObject({ type: z.literal('player/ready') }),
  z.strictObject({
    type: z.literal('player/state'),
    videoId,
    positionMs: ms,
    durationMs: ms.positive(),
    paused: z.boolean(),
    ended: z.boolean(),
    seeking: z.boolean(),
    buffering: z.boolean(),
    /**
     * 광고 재생 중 — 넷플릭스(FDH-280)·쿠팡플레이(계약 §8). TVING은 늘 `false`(LD-16). 없으면 `false`로 읽는다
     * — SD-8 칸 더하기.
     */
    adPlaying: z.boolean().optional(),
    /** TVING 페이지 데이터의 오프닝 초(SD-36). 넷플릭스는 키 없음 — 칸 더하기만(`adPlaying` 선례). */
    pageOpeningSec: pageSeconds.optional(),
    /** TVING 페이지 데이터의 요약 초(SD-36). 넷플릭스는 키 없음. */
    pageRecapSec: pageSeconds.optional(),
  }),
  z.strictObject({ type: z.literal('player/lost') }),
  z.strictObject({
    type: z.literal('player/blocked'),
    input: z.enum(['pointer', 'key']),
  }),
  /**
   * 탭이 막은 넷플릭스 「다음 화」 버튼 누름(SPEC-FDH-234-ext-player §2 「회차 바꾸기 막기」).
   * 방장 잠금과 관계없이 보내고, 열지는 받은 패널(FDH-233 sync-engine)이 정한다 — FDH-233 SD-38.
   */
  z.strictObject({ type: z.literal('player/next-pressed') }),
  /** 넷플릭스 오프닝·요약 건너뛰기 버튼 누름(SPEC-FDH-376 §3). 막지 않고 알리기만 한다. */
  z.strictObject({
    type: z.literal('player/skip-pressed'),
    kind: z.enum(['intro', 'recap']),
  }),
])

export const panelToTabMessageSchema = z.discriminatedUnion('type', [
  z.strictObject({ type: z.literal('player/play') }),
  z.strictObject({ type: z.literal('player/pause') }),
  z.strictObject({ type: z.literal('player/seek'), positionMs: ms }),
  z.strictObject({ type: z.literal('player/lock'), on: z.boolean() }),
  z.strictObject({ type: z.literal('player/detach') }),
])

export type TabToPanelMessage = z.infer<typeof tabToPanelMessageSchema>
export type PanelToTabMessage = z.infer<typeof panelToTabMessageSchema>
