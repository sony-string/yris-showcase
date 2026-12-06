import { describe, expect, it } from 'vitest'
import {
  parseSnapshotTitleId,
  parseSyncBroadcast,
  parseSyncPosition,
  parseSyncStateFull,
  parseTabMessage,
  parseTitleEpisodes,
} from '@/sync/engine/schemas'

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

describe('작품 조회', () => {
  it('방 스냅샷 본문에서 anime.cowatchTitleId를 읽고, 모양이 맞지 않으면 null', () => {
    expect(
      parseSnapshotTitleId({ roomId: ROOM_ID, anime: { cowatchTitleId: 77 } }),
    ).toBe(77)
    expect(parseSnapshotTitleId({})).toBeNull()
    expect(parseSnapshotTitleId(null)).toBeNull()
    expect(parseSnapshotTitleId({ anime: { cowatchTitleId: '77' } })).toBeNull()
  })

  it('작품 조회 응답에서 쓰는 칸만 검사하고 모르는 칸은 남겨 받으며, 회차 칸 모양이 틀리면 null', () => {
    const episode = {
      cowatchEpisodeId: 526,
      number: 6,
      netflixVideoId: '81234568',
      netflixUrl: 'https://www.netflix.com/watch/81234568',
      urlStatus: 'OK',
    }

    expect(
      parseTitleEpisodes({
        title: { ko: '진격의 거인' },
        seasons: [{ number: 1, episodes: [episode] }],
      })?.seasons[0]?.episodes[0],
    ).toMatchObject(episode)
    expect(
      parseTitleEpisodes({
        seasons: [{ number: 1, episodes: [{ ...episode, number: '6' }] }],
      }),
    ).toBeNull()
    expect(parseTitleEpisodes({})).toBeNull()
  })
})

describe('parseTabMessage', () => {
  it('player/state·player/lost·player/blocked를 받고 모르는 칸은 버린다', () => {
    const state = {
      type: 'player/state',
      videoId: '81234567',
      positionMs: 724_000,
      durationMs: 1_485_000,
      paused: false,
      ended: false,
      seeking: false,
      buffering: false,
    }

    expect(parseTabMessage({ ...state, volume: 0.5 })).toStrictEqual(state)
    expect(parseTabMessage({ type: 'player/lost' })).toStrictEqual({
      type: 'player/lost',
    })
    expect(
      parseTabMessage({ type: 'player/blocked', input: 'key' }),
    ).toStrictEqual({
      type: 'player/blocked',
      input: 'key',
    })
  })

  it('영상 ID가 숫자 문자열이 아니거나 player/ready처럼 엔진이 받지 않는 type이면 버린다', () => {
    const state = {
      type: 'player/state',
      positionMs: 0,
      durationMs: 1_485_000,
      paused: true,
      ended: false,
      seeking: false,
      buffering: false,
    }

    expect(parseTabMessage({ ...state, videoId: 'abc' })).toBeNull()
    expect(parseTabMessage({ ...state, videoId: 81234567 })).toBeNull()
    expect(parseTabMessage({ type: 'player/ready' })).toBeNull()
    expect(parseTabMessage({ type: 'player/detach' })).toBeNull()
  })
})

describe('parseTabMessage — TVING(SPEC-FDH-409-extension §3.4 표 1)', () => {
  const base = {
    type: 'player/state',
    positionMs: 0,
    durationMs: 1_446_445,
    paused: false,
    ended: false,
    seeking: false,
    buffering: false,
  }

  it('엔진 소비 검사도 두 OTT 코드 식만 받고 옛 키 netflixVideoId는 버린다 — FDH-409 #24', () => {
    expect(parseTabMessage({ ...base, videoId: 'E003278306' })).not.toBeNull()
    expect(parseTabMessage({ ...base, videoId: '81234567' })).not.toBeNull()
    expect(parseTabMessage({ ...base, videoId: 'E00327830' })).toBeNull()
    expect(parseTabMessage({ ...base, netflixVideoId: '81234567' })).toBeNull()
  })

  it('TVING 영화 코드 M+1~9자리 보고도 받고, 꼴이 다른 M 코드는 버린다 — FDH-409 #88', () => {
    expect(parseTabMessage({ ...base, videoId: 'M000369589' })).toMatchObject({
      videoId: 'M000369589',
    })
    expect(parseTabMessage({ ...base, videoId: 'M38433' })).toMatchObject({
      videoId: 'M38433',
    })
    expect(parseTabMessage({ ...base, videoId: 'M' })).toBeNull()
    expect(parseTabMessage({ ...base, videoId: 'M0003695890' })).toBeNull()
  })

  it('페이지 구간 두 칸은 링크 구간과 같은 검사식, 틀리면 그 칸만 버리고 state는 받는다 — FDH-409 #80 · SD-36', () => {
    const tving = { ...base, videoId: 'E003278306' }

    expect(
      parseTabMessage({
        ...tving,
        pageOpeningSec: [0, 11],
        pageRecapSec: [0, 90],
      }),
    ).toMatchObject({ pageOpeningSec: [0, 11], pageRecapSec: [0, 90] })
    for (const bad of [[0, 0], [11, 0], [-1, 11], [0, 11.5], ['0', '11'], 11]) {
      const parsed = parseTabMessage({
        ...tving,
        pageOpeningSec: bad,
        pageRecapSec: [0, 90],
      })
      expect(parsed).toMatchObject({ videoId: 'E003278306', positionMs: 0 })
      expect(parsed).toMatchObject({ pageRecapSec: [0, 90] })
      expect(
        parsed !== null && 'pageOpeningSec' in parsed
          ? parsed.pageOpeningSec
          : undefined,
      ).toBeUndefined()
    }
    expect(parseTabMessage(tving)).not.toHaveProperty('pageOpeningSec')
  })
})

describe('parseTitleEpisodes — links(SPEC-FDH-409-extension §3.4 표 3)', () => {
  const episode = (links: unknown) => ({
    seasons: [
      {
        number: 1,
        episodes: [
          {
            cowatchEpisodeId: 4127,
            number: 1,
            netflixVideoId: '81234567',
            netflixUrl: 'https://www.netflix.com/watch/81234567',
            urlStatus: 'OK',
            runtimeSec: 1560,
            links,
          },
        ],
      },
    ],
  })
  const TVING_LINK = {
    provider: 'TVING',
    videoId: 'E003278306',
    url: 'https://www.tving.com/player/E003278306',
    runtimeSec: 1446,
    openingSec: [0, 11],
    recapSec: null,
  }

  it('틀린 길이·구간 칸은 null, 모르는 OTT·코드 식·주소가 틀린 항목은 버리고 작품은 버리지 않는다 — FDH-409 #26', () => {
    const parsed = parseTitleEpisodes(
      episode([
        { ...TVING_LINK, recapSec: [0, 0], openingSec: [11, 0], runtimeSec: 0 },
        { ...TVING_LINK, videoId: '81234567' },
        { ...TVING_LINK, provider: 'WAVVE' },
        { ...TVING_LINK, url: 'https://evil.example/player/E003278306' },
        'not-a-link',
      ]),
    )

    expect(parsed?.seasons[0]?.episodes[0]?.links).toEqual([
      { ...TVING_LINK, recapSec: null, openingSec: null, runtimeSec: null },
    ])
  })

  it('links 키가 없으면(옛 서버) undefined, 배열이 아니어도 작품은 받는다', () => {
    const oldEpisode: Record<string, unknown> = {
      ...episode(undefined).seasons[0]?.episodes[0],
    }
    delete oldEpisode.links
    const old = parseTitleEpisodes({
      seasons: [{ number: 1, episodes: [oldEpisode] }],
    })
    expect(old?.seasons[0]?.episodes[0]?.links).toBeUndefined()
    expect(old?.seasons[0]?.episodes[0]?.runtimeSec).toBe(1560)

    const broken = parseTitleEpisodes(episode('nope'))
    expect(broken?.seasons[0]?.episodes[0]?.links).toBeUndefined()
  })
})

describe('parseTitleEpisodes — TVING 영화 링크(SD-40)', () => {
  const MOVIE_LINK = {
    provider: 'TVING',
    videoId: 'M000369589',
    url: 'https://www.tving.com/player/M000369589',
    runtimeSec: 4334,
    openingSec: null,
    recapSec: null,
  }
  const movie = (links: unknown) => ({
    seasons: [
      {
        number: 1,
        episodes: [
          {
            cowatchEpisodeId: 4200,
            number: 1,
            netflixVideoId: null,
            netflixUrl: null,
            urlStatus: 'MISSING',
            runtimeSec: 4334,
            links,
          },
        ],
      },
    ],
  })

  it('작품 정보의 TVING 영화 링크(M 코드·/player/M 주소)를 받고, 꼴이 다른 코드·주소가 틀린 항목은 버린다 — FDH-409 #88', () => {
    const parsed = parseTitleEpisodes(
      movie([
        MOVIE_LINK,
        { ...MOVIE_LINK, videoId: 'M0003695890' },
        { ...MOVIE_LINK, videoId: 'P000000001' },
        { ...MOVIE_LINK, url: 'https://evil.example/player/M000369589' },
      ]),
    )

    expect(parsed?.seasons[0]?.episodes[0]?.links).toEqual([MOVIE_LINK])
  })
})
