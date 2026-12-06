import { describe, expect, it } from 'vitest'
import {
  cowatchBotDetailResultSchema,
  cowatchBotEventListSchema,
  cowatchBotListSchema,
  isBotServerUnreachable,
} from './cowatch-bots'

/**
 * 봇 방 스키마 (SPEC-FDH-307-admin-fe §4 케이스 127, §3.2 Zod 스키마 범위).
 *
 * 모든 객체가 strict라 모르는 키(예: `refreshToken`)·빠진 키는 실패한다. 값 목록 칸은 문자열이라 모르는
 * 값도 통과한다.
 */

const server = {
  reachable: true,
  instanceId: 'd4e5f6a7-1b2c-4d3e-8f90-a1b2c3d4e5f6',
  startedAt: '2026-10-19T01:05:00Z',
}

const episode = (id: number, season: number | null, number: number | null) => ({
  cowatchEpisodeId: id,
  seasonNumber: season,
  episodeNumber: number,
  titleKo: null,
})

function summary() {
  return {
    botId: '5f0c9a12-6b3e-4d7a-8c21-0e4f7b9d3a15',
    account: { uid: 'u', nickname: '진격봇', nicknameCode: '004213' },
    title: { cowatchTitleId: 51, titleKo: '진격의 거인' },
    range: { start: episode(1, 1, 1), end: episode(94, 4, 35) },
    playableCount: 94,
    roomTitle: '진격의 거인 정주행',
    run: {
      status: 'RUNNING',
      endReason: null,
      startedAt: '2026-10-19T23:38:00Z',
      endedAt: null,
      lastReportAt: '2026-10-20T00:00:00Z',
      configVersion: 3,
      pendingConfigVersion: null,
      progress: {
        roomId: 'r_1',
        roomTitle: '진격의 거인 정주행',
        roomOpenedAt: '2026-10-19T23:40:00Z',
        episode: episode(7, 1, 7),
        nextEpisode: null,
        positionMs: 750_000,
        episodeLengthMs: 1_560_000,
        viewerCount: 3,
        roundIndex: 7,
        roundTotal: 94,
        connection: 'CONNECTED',
      },
    },
  }
}

function detail() {
  return {
    ...summary(),
    botServer: server,
    settings: {
      cowatchTitleId: 51,
      startCowatchEpisodeId: 1,
      endCowatchEpisodeId: 94,
      roomTitle: '진격의 거인 정주행',
      reopenAfterFinal: true,
      endTrimSec: 0,
      waitNotice: { leadSec: 120, nextEpisodeText: 'a', finalEpisodeText: 'b' },
      provider: 'NETFLIX',
    },
    configVersion: 3,
    createdAt: '2026-10-19T02:10:00Z',
    createdBy: 'admin-example',
    updatedAt: '2026-10-19T02:10:00Z',
    updatedBy: 'admin-example',
  }
}

describe('케이스 127 — 스키마 strict·값 목록', () => {
  it('목록·상세·기록 응답의 모르는 키는 실패한다', () => {
    expect(
      cowatchBotListSchema.safeParse({
        botServer: server,
        runningCount: 1,
        items: [{ ...summary(), refreshToken: 'eyJ.secret' }],
      }).success,
    ).toBe(false)
    expect(
      cowatchBotDetailResultSchema.safeParse({
        ...detail(),
        refreshToken: 'x',
      }).success,
    ).toBe(false)
    expect(
      cowatchBotEventListSchema.safeParse({
        botServer: server,
        items: [
          {
            seq: 1,
            type: 'ROOM_OPENED',
            occurredAt: 'x',
            detail: {},
            extra: 1,
          },
        ],
      }).success,
    ).toBe(false)
  })

  it('빠진 키는 실패한다', () => {
    const rest: Record<string, unknown> = summary()
    delete rest.playableCount
    expect(
      cowatchBotListSchema.safeParse({
        botServer: server,
        runningCount: 1,
        items: [rest],
      }).success,
    ).toBe(false)
  })

  it('모르는 상태 값 「PAUSED」는 통과한다', () => {
    const bot = summary()
    bot.run.status = 'PAUSED'
    expect(
      cowatchBotListSchema.safeParse({
        botServer: server,
        runningCount: 0,
        items: [bot],
      }).success,
    ).toBe(true)
  })

  it('상세 `{botServer}`만(`reachable` false)은 통과, `reachable` true면 실패', () => {
    const unreachable = cowatchBotDetailResultSchema.parse({
      botServer: { reachable: false, instanceId: null, startedAt: null },
    })
    expect(isBotServerUnreachable(unreachable)).toBe(true)
    expect(
      cowatchBotDetailResultSchema.safeParse({ botServer: server }).success,
    ).toBe(false)
    expect(
      isBotServerUnreachable(cowatchBotDetailResultSchema.parse(detail())),
    ).toBe(false)
  })

  it('W20 — 설정 `provider`는 값 목록을 닫지 않고(`WAVVE` 통과), 빠지면 실패한다(strict)', () => {
    const wavve = detail()
    wavve.settings.provider = 'WAVVE'
    expect(cowatchBotDetailResultSchema.safeParse(wavve).success).toBe(true)
    const missing = detail()
    const settings: Record<string, unknown> = missing.settings
    delete settings.provider
    expect(cowatchBotDetailResultSchema.safeParse(missing).success).toBe(false)
  })

  it('`range` 두 끝의 시즌·화 번호가 null이어도 통과한다(지운 작품)', () => {
    const bot = detail()
    bot.range = { start: episode(1, null, null), end: episode(94, null, null) }
    bot.title.titleKo = null as unknown as string
    expect(cowatchBotDetailResultSchema.safeParse(bot).success).toBe(true)
  })
})
