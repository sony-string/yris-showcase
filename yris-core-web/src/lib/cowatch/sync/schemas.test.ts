import { describe, expect, it } from 'vitest'
import {
  parseSyncBroadcast,
  parseSyncPosition,
  parseSyncStateFull,
} from '@/lib/cowatch/sync/schemas'

// 고정값(SPEC-FDH-233-sync-engine §4): 방 5화 525, ott.videoId "81234567", 작품 77.
const V = 1_790_769_600_123
const ROOM_ID = 'r_00000000000070008000000000000101'

/** 방송 payload·조회 응답 하나(전체 상태, ARCH §5.2). `syncVersion` v, PLAYING 12:04. 중립 칸 넷은 없음. */
function wirePayload(overrides: Record<string, unknown> = {}) {
  return {
    episode: { cowatchEpisodeId: 525, season: 1, episode: 5 },
    status: 'PLAYING',
    playing: true,
    positionMs: 724_000,
    referenceAt: '2026-09-30T12:00:00.130Z',
    syncVersion: V,
    changeVersion: V,
    reportSeq: 412,
    reportIntervalMs: 5_000,
    hostReporting: true,
    hostGraceMs: 60_000,
    completed: false,
    finalEpisode: false,
    ott: {
      provider: 'NETFLIX',
      videoId: '81234567',
      url: 'https://www.netflix.com/watch/81234567',
      urlStatus: 'OK',
    },
    cause: 'seek',
    ...overrides,
  }
}

/** 칸 몇 개를 뺀 사본 — 빠진 칸을 만든다. */
function omit(source: Record<string, unknown>, ...keys: string[]) {
  return Object.fromEntries(
    Object.entries(source).filter(([key]) => !keys.includes(key)),
  )
}

/** 스냅샷 `sync` 하나(위치 상태 여섯 칸, 계약 4-1·6-2). */
function wirePosition(overrides: Record<string, unknown> = {}) {
  return {
    episode: { cowatchEpisodeId: 525, season: 1, episode: 5 },
    playing: true,
    positionMs: 724_000,
    referenceAt: '2026-09-30T12:00:00.130Z',
    syncVersion: V,
    ott: {
      provider: 'NETFLIX',
      videoId: '81234567',
      url: 'https://www.netflix.com/watch/81234567',
      urlStatus: 'OK',
    },
    ...overrides,
  }
}

/** `/topic/rooms/{id}/sync` 봉투(계약 4-4). */
function envelope(payload: unknown, type = 'sync.state') {
  return {
    eventId: 'e_0192b3c45d6e7f809a1b2c3d4e5f6a7c',
    type,
    roomId: ROOM_ID,
    at: '2026-09-30T12:00:00.124Z',
    payload,
  }
}

describe('parseSyncStateFull', () => {
  it('방송 값 밖의 status ENDED는 방송·REST 어디로 와도 통째로 버린다 — #8', () => {
    const unknownStatus = wirePayload({
      syncVersion: V + 1,
      status: 'ENDED',
      cause: 'pause',
    })

    expect(parseSyncBroadcast(envelope(unknownStatus))).toBeNull()
    expect(parseSyncStateFull(unknownStatus)).toBeNull()
    // 같은 값에서 status만 아는 값이면 받는다 — 버린 까닭은 status 하나다.
    expect(
      parseSyncStateFull({ ...unknownStatus, status: 'PAUSED' }),
    ).not.toBeNull()
  })

  it('positionMs가 문자열 "724000"이거나 syncVersion이 없으면 전체 상태든 위치 상태든 버린다 — #9', () => {
    const stringPosition = wirePayload({ positionMs: '724000' })
    const noVersion = omit(wirePayload(), 'syncVersion')

    expect(parseSyncStateFull(stringPosition)).toBeNull()
    expect(parseSyncBroadcast(envelope(stringPosition))).toBeNull()
    expect(parseSyncStateFull(noVersion)).toBeNull()
    expect(parseSyncBroadcast(envelope(noVersion))).toBeNull()
    expect(parseSyncPosition(wirePosition({ positionMs: '724000' }))).toBeNull()
    expect(parseSyncPosition(omit(wirePosition(), 'syncVersion'))).toBeNull()
  })

  it('payload에 모르는 칸 foo: 1이 있어도 정상 채택하고 그 칸은 버린다 — #10', () => {
    const accepted = parseSyncBroadcast(envelope(wirePayload({ foo: 1 })))

    expect(accepted).toStrictEqual(wirePayload())
  })

  it('한 릴리스 동안 오는 중립 칸 넷(autoPlayInMs·autoPlayArmed·runtimeMs·requestId)은 있든 없든 받고 버린다 — #54', () => {
    const neutral = wirePayload({
      autoPlayInMs: 10_000,
      autoPlayArmed: true,
      runtimeMs: 1_560_000,
      requestId: 'r1',
    })

    expect(parseSyncStateFull(neutral)).toStrictEqual(wirePayload())
    expect(parseSyncStateFull(wirePayload())).toStrictEqual(wirePayload())
  })

  it('status BUFFERING·AD는 받고, hostGraceMs가 없거나 reportIntervalMs 0이면 버리고, changeVersion·reportSeq null은 받는다 — #171', () => {
    expect(
      parseSyncStateFull(wirePayload({ status: 'BUFFERING' }))?.status,
    ).toBe('BUFFERING')
    expect(parseSyncStateFull(wirePayload({ status: 'AD' }))?.status).toBe('AD')
    expect(parseSyncStateFull(omit(wirePayload(), 'hostGraceMs'))).toBeNull()
    expect(parseSyncStateFull(wirePayload({ reportIntervalMs: 0 }))).toBeNull()
    expect(
      parseSyncStateFull(wirePayload({ changeVersion: null, reportSeq: null })),
    ).toMatchObject({ changeVersion: null, reportSeq: null })
  })

  it('필수 칸 중 하나라도 빠지면 버린다 — 여섯 칸 스냅샷 sync는 전체 상태가 아니다', () => {
    expect(parseSyncStateFull(wirePosition())).toBeNull()
    expect(parseSyncStateFull(omit(wirePayload(), 'cause'))).toBeNull()
    expect(parseSyncStateFull(omit(wirePayload(), 'hostReporting'))).toBeNull()
    expect(parseSyncStateFull(omit(wirePayload(), 'finalEpisode'))).toBeNull()
  })

  it('링크 없는 회차 ott와 ott null도 모양으로는 받는다', () => {
    const missing = {
      provider: 'NETFLIX',
      videoId: null,
      url: null,
      urlStatus: 'MISSING',
    }

    expect(
      parseSyncStateFull(wirePayload({ ott: missing }))?.ott,
    ).toStrictEqual(missing)
    expect(parseSyncStateFull(wirePayload({ ott: null }))?.ott).toBeNull()
    expect(
      parseSyncPosition(wirePosition({ ott: missing }))?.ott,
    ).toStrictEqual(missing)
    expect(parseSyncPosition(wirePosition({ ott: null }))?.ott).toBeNull()
  })
})

describe('parseSyncPosition', () => {
  it('스냅샷 sync 여섯 칸을 위치 상태로 받는다', () => {
    expect(parseSyncPosition(wirePosition())).toStrictEqual(wirePosition())
  })

  it('스냅샷 sync에 여섯 칸 밖의 칸이 있어도 위치 상태로만 받는다 — status·방장 보고 칸도 버린다', () => {
    const accepted = parseSyncPosition(
      wirePayload({ status: 'ENDED', requestId: 'r1Pause0', foo: 1 }),
    )

    expect(accepted).toStrictEqual(wirePosition())
  })
})

describe('parseSyncBroadcast', () => {
  it('봉투 type이 sync.state가 아니거나 봉투가 아니면 버린다', () => {
    expect(
      parseSyncBroadcast(envelope(wirePayload(), 'sync.episode-changed')),
    ).toBeNull()
    expect(parseSyncBroadcast(wirePayload())).toBeNull()
    expect(parseSyncBroadcast(null)).toBeNull()
  })
})
