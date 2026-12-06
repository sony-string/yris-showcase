import { beforeEach, describe, expect, it } from 'vitest'
import {
  cowatchTitleMockResponse,
  patchCowatchTitleMock,
  resetCowatchTitleMocks,
} from '@/mocks/cowatch-title-handlers'
import { fakeCollectedTitle } from '@/mocks/netflix-extension'
import { ApiError } from '@/lib/fetch-client'
import { NetflixExtensionError } from '@/lib/netflix-extension'
import type { CowatchEpisode, CowatchTitle } from '@/schemas/cowatch-titles'
import {
  assertCollectedKind,
  canRevertNumber,
  canSaveEpisodeRuntime,
  canSaveNumber,
  canSaveRuntime,
  conflictLines,
  isManualNumber,
  nextEpisodeSlot,
  numberConflictsOf,
  pageOfEpisode,
  parseEpisodeAddDraft,
  parseNumberInput,
  tmdbNumberNote,
  detachCounts,
  episodeCode,
  isMovieShape,
  kindAwareCollectFailure,
  formatRanges,
  manualCheckTargets,
  netflixVideoIdsOf,
  posterRejection,
  publishConfirmDescription,
  publishedNotice,
  reviewCards,
  reviewItems,
  runtimeCounts,
  stepMark,
  stepStates,
  titleName,
  toManualChecks,
} from './display'
import { TitleKindError } from './messages'

/**
 * 같이보기 작품 화면의 순수 계산 (SPEC-FDH-230-web §4 케이스 9·34·46·68b·77·104).
 *
 * 바탕은 목 픽스처 프리렌(작품 12)이다 — 화면 테스트가 보는 값과 같은 출발점에서 계산을 본다.
 */

beforeEach(() => {
  resetCowatchTitleMocks()
})

function frieren(): CowatchTitle {
  return cowatchTitleMockResponse(12)
}

/**
 * 넷플릭스 옛 칸으로 와이어 `links`의 NETFLIX 줄을 만든다(SPEC-FDH-409-admin §3.3 — 옛 칸은 NETFLIX 줄과
 * 같은 값). 「링크 있음」 판정이 `links`로 옮겨 가 픽스처도 같은 값을 싣는다.
 */
function netflixLinks(
  episode: Omit<CowatchEpisode, 'links'>,
): CowatchEpisode['links'] {
  if (episode.netflixVideoId === null && episode.goneVideoId === null) return []
  return [
    {
      provider: 'NETFLIX',
      videoId:
        episode.netflixVideoId === null ? null : String(episode.netflixVideoId),
      titleId:
        episode.netflixTitleId === null ? '' : String(episode.netflixTitleId),
      linkSource: episode.netflixVideoId === null ? null : episode.linkSource,
      goneVideoId:
        episode.goneVideoId === null ? null : String(episode.goneVideoId),
      runtimeSec: null,
    },
  ]
}

function episode(
  cumulativeNumber: number,
  patch: Partial<CowatchEpisode>,
): CowatchEpisode {
  const base: Omit<CowatchEpisode, 'links'> = {
    cowatchEpisodeId: 500 + cumulativeNumber,
    cumulativeNumber,
    seasonNumber: 1,
    episodeNumber: cumulativeNumber,
    numberSource: 'TMDB',
    autoSeasonNumber: 1,
    autoEpisodeNumber: cumulativeNumber,
    tmdbSeasonNumber: 1,
    tmdbEpisodeNumber: cumulativeNumber,
    manuallyAdded: false,
    titleKo: null,
    titleEn: null,
    airDate: null,
    tmdbRuntimeMin: 26,
    runtimeSec: 1680,
    runtimeSource: 'TMDB',
    netflixVideoId: null,
    netflixTitleId: null,
    linkSource: null,
    goneVideoId: null,
    tmdbMissing: false,
    episodeId: null,
    ...patch,
  }
  return { ...base, links: patch.links ?? netflixLinks(base) }
}

describe('titleName', () => {
  // 케이스 9
  it('한국어 이름이 없으면 영어 이름, 둘 다 없으면 「TMDB {id}」다', () => {
    expect(
      titleName({ titleKo: null, titleEn: 'Frieren', tmdbId: 209867 }),
    ).toBe('Frieren')
    expect(titleName({ titleKo: null, titleEn: null, tmdbId: 209867 })).toBe(
      'TMDB 209867',
    )
  })
})

describe('stepStates', () => {
  // 케이스 34
  it('링크 35/38·미연결·비공개면 ① ✓ · ② 확인 필요 · ③ 미연결 · ④ 비공개다', () => {
    // 링크는 목 상태에서 비운다 — 응답의 `links`·`ottStatus`가 함께 바뀐다.
    patchCowatchTitleMock(12, (mock) => {
      mock.episodes[26].netflixVideoId = null
      mock.episodes[26].linkSource = null
    })
    const title = frieren()
    title.anime = null
    title.published = false
    for (const row of title.episodes) row.episodeId = null

    expect(stepStates(title).map(stepMark)).toStrictEqual([
      '✓',
      '확인 필요',
      '미연결',
      '비공개',
    ])
  })

  it('링크가 하나도 없으면 ②는 진행 중이고, 다 이었으면 ③은 ✓다', () => {
    patchCowatchTitleMock(12, (mock) => {
      for (const row of mock.episodes) row.netflixVideoId = null
    })
    const title = frieren()

    const states = stepStates(title)
    expect(stepMark(states[1])).toBe('진행 중')
    expect(stepMark(states[2])).toBe('✓')
    expect(stepMark(states[3])).toBe('✓')
  })
})

describe('canSaveRuntime', () => {
  // 케이스 46
  it('TMDB 행의 빈 입력과 수동 행의 같은 값은 저장을 켜지 않는다', () => {
    expect(
      canSaveRuntime('', { runtimeSec: 1680, runtimeSource: 'TMDB' }),
    ).toBe(false)
    expect(
      canSaveRuntime('1700', { runtimeSec: 1700, runtimeSource: 'MANUAL' }),
    ).toBe(false)
  })

  it('수동 행을 비우거나, TMDB 행에 값을 넣거나, 값을 바꾸면 켠다', () => {
    expect(
      canSaveRuntime('', { runtimeSec: 1700, runtimeSource: 'MANUAL' }),
    ).toBe(true)
    expect(
      canSaveRuntime('1680', { runtimeSec: 1680, runtimeSource: 'TMDB' }),
    ).toBe(true)
    expect(
      canSaveRuntime('1650', { runtimeSec: 1700, runtimeSource: 'MANUAL' }),
    ).toBe(true)
  })
})

describe('detachCounts', () => {
  // 케이스 77
  it('두 작품의 링크·사라짐이 섞여도 그 작품이 출처인 칸만 자동·직접·사라짐으로 센다', () => {
    const episodes = [
      episode(1, {
        netflixVideoId: 1,
        netflixTitleId: 100,
        linkSource: 'AUTO',
      }),
      episode(2, {
        netflixVideoId: 2,
        netflixTitleId: 100,
        linkSource: 'MANUAL',
      }),
      episode(3, { netflixTitleId: 100, goneVideoId: 3 }),
      episode(4, {
        netflixVideoId: 4,
        netflixTitleId: 200,
        linkSource: 'AUTO',
      }),
      episode(5, { netflixTitleId: 200, goneVideoId: 5 }),
      episode(6, {}),
    ]

    expect(detachCounts(episodes, 'NETFLIX', '100')).toStrictEqual({
      linked: 2,
      auto: 1,
      manual: 1,
      gone: 1,
      cumulativeNumbers: [1, 2, 3],
    })
    expect(detachCounts(episodes, 'NETFLIX', '200')).toStrictEqual({
      linked: 1,
      auto: 1,
      manual: 0,
      gone: 1,
      cumulativeNumbers: [4, 5],
    })
  })
})

describe('manualCheckTargets', () => {
  // 케이스 68b
  it('출처 작품의 이번 목록에 없는 직접 링크와 사라진 링크만 대상이고, 답을 manualChecks로 옮긴다', () => {
    const episodes = [
      episode(1, {
        netflixVideoId: 81700001,
        netflixTitleId: 81726714,
        linkSource: 'AUTO',
      }),
      episode(25, { goneVideoId: 81700025, netflixTitleId: 81726714 }),
      episode(26, {
        netflixVideoId: 81700026,
        netflixTitleId: 81726714,
        linkSource: 'MANUAL',
      }),
      episode(27, {
        netflixVideoId: 81700027,
        netflixTitleId: 81726714,
        linkSource: 'MANUAL',
      }),
      // 이번에 모으지 않은(그사이 뗀) 작품의 직접 링크는 대상이 아니다.
      episode(28, {
        netflixVideoId: 81799928,
        netflixTitleId: 81726799,
        linkSource: 'MANUAL',
      }),
    ]
    const collected = {
      ...fakeCollectedTitle(81726714),
      episodes: fakeCollectedTitle(81726714).episodes.filter(
        (row) => row.videoId === 81700027,
      ),
    }

    const targets = manualCheckTargets(episodes, [collected])

    expect(targets).toStrictEqual([81700025, 81700026])
    expect(
      toManualChecks(targets, [
        {
          videoId: 81700025,
          type: null,
          title: null,
          parentShowId: null,
        },
        {
          videoId: 81700026,
          type: 'Episode',
          title: '26화',
          parentShowId: 81726714,
        },
        // 대상 밖 답은 싣지 않는다.
        { videoId: 81700099, type: 'Episode', title: null, parentShowId: 1 },
      ]),
    ).toStrictEqual([
      { videoId: 81700025, parentShowId: null, type: null },
      { videoId: 81700026, parentShowId: 81726714, type: 'Episode' },
    ])
  })
})

describe('netflixVideoIdsOf', () => {
  it('링크 ID와 남는 회차를 정렬해 한 번씩 준다', () => {
    const title = frieren()
    title.netflixTitles[0].leftoverVideoIds = [81799999, 81700001]

    const ids = netflixVideoIdsOf(title)

    expect(ids).toHaveLength(37)
    expect(ids.at(-1)).toBe(81799999)
    expect(ids).not.toContain(81700025)
  })
})

describe('formatRanges', () => {
  // 케이스 104
  it('이어진 통산 번호를 구간으로 묶고 빈 배열은 「없음」이다', () => {
    expect(formatRanges([25, 26, 27, 30])).toBe('25~27화 · 30화')
    expect(formatRanges([])).toBe('없음')
  })
})

describe('publishConfirmDescription', () => {
  it('링크 없음과 사라짐을 따로 묶고, 둘 다 없으면 모든 회차를 고를 수 있다고 한다', () => {
    expect(publishConfirmDescription(frieren().episodes)).toBe(
      '링크 없음 26화 · 사라짐 25화는 같이보기에서 고를 수 없다',
    )
    expect(publishConfirmDescription([episode(1, { netflixVideoId: 1 })])).toBe(
      '모든 회차를 고를 수 있다',
    )
  })
})

describe('publishedNotice', () => {
  it('응답의 사유별로 묶고 없는 사유는 뺀다', () => {
    expect(
      publishedNotice([
        {
          cowatchEpisodeId: 501,
          cumulativeNumber: 1,
          seasonNumber: 1,
          episodeNumber: 1,
          reason: 'NO_LINK',
        },
        {
          cowatchEpisodeId: 502,
          cumulativeNumber: 2,
          seasonNumber: 1,
          episodeNumber: 2,
          reason: 'NO_LINK',
        },
      ]),
    ).toBe('공개했다. 링크 없음 1~2화는 같이보기에서 고를 수 없다')
    expect(publishedNotice([])).toBe('공개했다. 모든 회차를 고를 수 있다')
  })
})

describe('reviewItems', () => {
  it('러닝타임만 빈 회차와 미연결은 고를 수 없는 회차에 들지 않고 각자 줄을 받는다', () => {
    const title = frieren()
    title.anime = null
    title.episodes[29].runtimeSec = null
    title.episodes[29].runtimeSource = null

    expect(
      reviewItems(title).map((item) => [item.text, item.step]),
    ).toStrictEqual([
      ['26화는 링크가 없어 같이보기에서 고를 수 없다', 2],
      ['25화는 넷플릭스에서 사라져 같이보기에서 고를 수 없다', 2],
      ['30화는 러닝타임이 없다', 1],
      ['우리 회차와 아직 안 이었다', 3],
    ])
  })
})

describe('posterRejection', () => {
  it('형식이 셋 밖이거나 원본이 20MB를 넘으면 파일 이름·형식·크기를 적는다', () => {
    expect(
      posterRejection({ name: 'poster.gif', type: 'image/gif', size: 1000 }),
    ).toBe('포스터를 올리지 못했다 · poster.gif (GIF · 0.0MB)')
    expect(
      posterRejection({
        name: 'big.png',
        type: 'image/png',
        size: 25 * 1024 * 1024,
      }),
    ).toBe('포스터를 올리지 못했다 · big.png (PNG · 25.0MB)')
  })

  it('서버 상한(5MB)보다 커도 20MB까지의 JPEG·PNG·WebP 원본은 받는다', () => {
    expect(
      posterRejection({
        name: 'key-visual.jpg',
        type: 'image/jpeg',
        size: 8 * 1024 * 1024,
      }),
    ).toBeNull()
    expect(
      posterRejection({
        name: 'ok.webp',
        type: 'image/webp',
        size: 20 * 1024 * 1024,
      }),
    ).toBeNull()
  })
})

describe('영화 (SD-32)', () => {
  const tv = { kind: 'TV' }
  const movie = { kind: 'MOVIE' }

  it('영화 모양은 회차가 하나이고 그 회차 ID가 작품 ID다', () => {
    expect(isMovieShape(fakeCollectedTitle(70106454))).toBe(true)
    expect(isMovieShape(fakeCollectedTitle(81275353))).toBe(false)
    expect(
      isMovieShape({
        netflixTitleId: 70106454,
        title: null,
        episodes: [
          { videoId: 70106455, seasonName: null, number: 1, title: null },
        ],
      }),
    ).toBe(false)
    expect(
      isMovieShape({ netflixTitleId: 70106454, title: null, episodes: [] }),
    ).toBe(false)
  })

  it('케이스 125 — 종류와 모양이 어긋나면 종류 어긋남으로 던지고 맞으면 통과한다', () => {
    expect(() => assertCollectedKind(tv, fakeCollectedTitle(70106454))).toThrow(
      new TitleKindError('movie-into-tv'),
    )
    expect(() =>
      assertCollectedKind(movie, fakeCollectedTitle(81275353)),
    ).toThrow(new TitleKindError('series-into-movie'))
    expect(() =>
      assertCollectedKind(movie, fakeCollectedTitle(70106454)),
    ).not.toThrow()
    expect(() =>
      assertCollectedKind(tv, fakeCollectedTitle(81275353)),
    ).not.toThrow()
    // 모르는 종류는 TV로 본다.
    expect(() =>
      assertCollectedKind({ kind: 'ANIME' }, fakeCollectedTitle(70106454)),
    ).toThrow(new TitleKindError('movie-into-tv'))
  })

  it('케이스 125 — 영화 작품의 failed MOVIE만 옛 확장 안내로 바뀌고 나머지는 그대로다', () => {
    const movieRejected = new NetflixExtensionError(
      'netflix-input-rejected',
      'MOVIE',
      70106454,
    )
    const unavailable = new NetflixExtensionError(
      'netflix-input-rejected',
      'NOT_AVAILABLE',
      70106454,
    )

    expect(kindAwareCollectFailure(movie, movieRejected)).toStrictEqual(
      new TitleKindError('outdated-extension'),
    )
    expect(kindAwareCollectFailure(tv, movieRejected)).toBe(movieRejected)
    expect(kindAwareCollectFailure(movie, unavailable)).toBe(unavailable)
  })

  it('회차 번호 자리는 TV가 S1E1, 영화가 「영화」다', () => {
    const one = { seasonNumber: 1, episodeNumber: 1 }
    expect(episodeCode(one, false)).toBe('S1E1')
    expect(episodeCode(one, true)).toBe('영화')
  })

  it('케이스 126 — 영화 작품은 ③이 해당 없음이고 참고 줄이 없으며 연결 카드도 해당 없음이다', () => {
    const ponyo = cowatchTitleMockResponse(40)

    expect(stepStates(ponyo)[2]).toStrictEqual({
      step: 3,
      done: false,
      label: '해당 없음',
      notApplicable: true,
    })
    expect(reviewItems(ponyo).map((item) => item.key)).not.toContain('anime')
    expect(reviewCards(ponyo).connection).toBe('해당 없음')
  })
})

describe('시즌·화 번호 (SD-35~SD-38)', () => {
  const manualAdded = (
    cumulativeNumber: number,
    patch: Partial<CowatchEpisode> = {},
  ) =>
    episode(cumulativeNumber, {
      numberSource: 'MANUAL',
      autoSeasonNumber: null,
      autoEpisodeNumber: null,
      tmdbSeasonNumber: null,
      tmdbEpisodeNumber: null,
      manuallyAdded: true,
      tmdbRuntimeMin: null,
      runtimeSec: 1500,
      runtimeSource: 'MANUAL',
      ...patch,
    })

  it('케이스 130 — TMDB 원래 번호가 다르면 흐린 줄 「TMDB S1E29」, 같거나 직접 추가면 없다', () => {
    const grouped = episode(29, { seasonNumber: 2, episodeNumber: 1 })
    expect(tmdbNumberNote(grouped)).toBe('TMDB S1E29')
    expect(tmdbNumberNote(episode(3, {}))).toBeNull()
    expect(
      tmdbNumberNote(manualAdded(39, { seasonNumber: 2, episodeNumber: 11 })),
    ).toBeNull()
  })

  it('케이스 130 — 「직접 번호」·되돌리기는 직접 고친 TMDB 회차만이다', () => {
    const manual = episode(30, {
      seasonNumber: 2,
      episodeNumber: 1,
      numberSource: 'MANUAL',
      autoSeasonNumber: 1,
      autoEpisodeNumber: 30,
    })
    expect(isManualNumber(manual)).toBe(true)
    expect(canRevertNumber(manual)).toBe(true)
    expect(isManualNumber(episode(1, {}))).toBe(false)
    expect(canRevertNumber(episode(1, {}))).toBe(false)
    const added = manualAdded(39)
    expect(isManualNumber(added)).toBe(false)
    expect(canRevertNumber(added)).toBe(false)
  })

  it('케이스 131 — 번호 입력은 정수 1~100,000만 받는다', () => {
    expect(parseNumberInput(' 2 ')).toBe(2)
    expect(parseNumberInput('100000')).toBe(100_000)
    for (const value of ['0', '1.5', 'abc', '', '100001']) {
      expect(parseNumberInput(value), value).toBe('invalid')
    }
  })

  it('케이스 145 — 번호 「저장」은 두 칸이 차고 지금 번호와 다를 때만 켜진다', () => {
    const row = episode(25, {})
    expect(canSaveNumber('1', '25', row)).toBe(false)
    expect(canSaveNumber('2', '', row)).toBe(false)
    expect(canSaveNumber('2', '1', row)).toBe(true)
    // 형식이 틀리면 켜 두고 누를 때 문구를 보인다.
    expect(canSaveNumber('0', '1', row)).toBe(true)
  })

  it('케이스 132 — 추가 폼 처음 번호는 가장 큰 시즌의 다음 화, 회차가 없으면 S1E1이다', () => {
    expect(
      nextEpisodeSlot([
        episode(1, {}),
        episode(2, {}),
        episode(3, { seasonNumber: 2, episodeNumber: 1 }),
      ]),
    ).toStrictEqual({ seasonNumber: 2, episodeNumber: 2 })
    expect(nextEpisodeSlot([])).toStrictEqual({
      seasonNumber: 1,
      episodeNumber: 1,
    })
  })

  it('케이스 132 — 추가 폼은 제목을 다듬어 비면 null로, 형식이 틀리면 첫 문구 하나를 준다', () => {
    const draft = {
      seasonNumber: '2',
      episodeNumber: '11',
      runtimeSec: '1500',
      titleKo: '  특별 회차 ',
      titleEn: '',
      airDate: '',
    }
    expect(parseEpisodeAddDraft(draft)).toStrictEqual({
      input: {
        seasonNumber: 2,
        episodeNumber: 11,
        runtimeSec: 1500,
        titleKo: '특별 회차',
        titleEn: null,
        airDate: null,
      },
    })
    expect(
      parseEpisodeAddDraft({ ...draft, airDate: '2026-10-12' }),
    ).toMatchObject({ input: { airDate: '2026-10-12' } })
    expect(
      parseEpisodeAddDraft({ ...draft, episodeNumber: '0' }),
    ).toStrictEqual({ error: '시즌·화는 1 이상 정수로 넣는다' })
    expect(parseEpisodeAddDraft({ ...draft, runtimeSec: '' })).toStrictEqual({
      error: '1 이상 정수(초)로 넣는다',
    })
    for (const airDate of ['2026-13-01', '2026-02-30', '20261012']) {
      expect(
        parseEpisodeAddDraft({ ...draft, airDate }),
        airDate,
      ).toStrictEqual({ error: '방영일은 YYYY-MM-DD로 넣는다' })
    }
  })

  it('케이스 132 — 새 회차가 든 쪽은 20화씩 센다', () => {
    const rows = Array.from({ length: 45 }, (_, index) =>
      episode(index + 1, {}),
    )
    expect(pageOfEpisode(rows, 501)).toBe(1)
    expect(pageOfEpisode(rows, 521)).toBe(2)
    expect(pageOfEpisode(rows, 545)).toBe(3)
    expect(pageOfEpisode(rows, 999)).toBe(1)
  })

  it('케이스 133 — 겹침 목록은 겹친 번호마다 한 줄이고 회차를 통산·제목·출처로 읽는다', () => {
    const rows = [
      episode(29, { titleKo: '29화', seasonNumber: 1, episodeNumber: 29 }),
      episode(30, {
        titleKo: '30화',
        seasonNumber: 2,
        episodeNumber: 1,
        numberSource: 'MANUAL',
      }),
      manualAdded(39, { titleKo: null, seasonNumber: 2, episodeNumber: 11 }),
    ]
    const error = new ApiError(409, 'cowatch-episode-number-conflict', {
      type: 'cowatch-episode-number-conflict',
      conflicts: [
        {
          seasonNumber: 2,
          episodeNumber: 1,
          episodes: [
            {
              cowatchEpisodeId: 530,
              tmdbSeasonNumber: 1,
              tmdbEpisodeNumber: 30,
            },
            {
              cowatchEpisodeId: 529,
              tmdbSeasonNumber: 1,
              tmdbEpisodeNumber: 29,
            },
          ],
        },
        {
          seasonNumber: 2,
          episodeNumber: 11,
          episodes: [
            {
              cowatchEpisodeId: 539,
              tmdbSeasonNumber: null,
              tmdbEpisodeNumber: null,
            },
            {
              cowatchEpisodeId: null,
              tmdbSeasonNumber: 1,
              tmdbEpisodeNumber: 39,
            },
          ],
        },
      ],
    })
    const conflicts = numberConflictsOf(error)
    expect(conflicts).not.toBeNull()
    expect(conflictLines(conflicts ?? [], rows)).toStrictEqual([
      'S2E1: 통산 30화 30화 (직접 번호 · TMDB S1E30) · 통산 29화 29화 (TMDB S1E29)',
      'S2E11: 통산 39화 제목 없음 (직접 추가) · 새 TMDB 회차 (TMDB S1E39)',
    ])
  })

  it('케이스 133 — 겹침 칸이 없거나 모양이 어긋나면 목록 없이 문구만이다', () => {
    expect(
      numberConflictsOf(
        new ApiError(409, 'cowatch-episode-number-conflict', {
          type: 'cowatch-episode-number-conflict',
          conflicts: 'oops',
        }),
      ),
    ).toBeNull()
    expect(
      numberConflictsOf(new ApiError(409, 'cowatch-title-exists', {})),
    ).toBeNull()
    expect(numberConflictsOf(new Error('x'))).toBeNull()
  })

  it('케이스 149 — 직접 추가한 회차는 러닝타임을 비워 저장할 수 없다', () => {
    const added = manualAdded(39)
    expect(canSaveEpisodeRuntime('', added)).toBe(false)
    expect(canSaveEpisodeRuntime('1600', added)).toBe(true)
    // TMDB 회차의 수동 값은 지금처럼 비워 되돌린다.
    expect(
      canSaveEpisodeRuntime('', episode(1, { runtimeSource: 'MANUAL' })),
    ).toBe(true)
  })

  it('④ 「손으로 고친 값」은 TMDB 회차의 수동 러닝타임만 세고 직접 추가한 회차는 뺀다', () => {
    const title: CowatchTitle = {
      ...frieren(),
      episodes: [
        episode(1, {}),
        episode(2, { runtimeSec: 1500, runtimeSource: 'MANUAL' }),
        manualAdded(3, { seasonNumber: 2, episodeNumber: 11 }),
      ],
    }
    expect(reviewCards(title).manualRuntime).toBe(1)
  })

  it('케이스 157 — ① 머리 알약 「수동」은 직접 추가한 회차를 빼고, 직접 추가한 회차는 「직접 추가」로 센다', () => {
    const counts = runtimeCounts([
      episode(1, {}),
      episode(2, { runtimeSec: 1500, runtimeSource: 'MANUAL' }),
      episode(3, { runtimeSec: null, runtimeSource: null }),
      manualAdded(4, { seasonNumber: 2, episodeNumber: 11 }),
      manualAdded(5, { seasonNumber: 2, episodeNumber: 12 }),
    ])
    expect(counts).toStrictEqual({ tmdb: 1, manual: 1, added: 2, empty: 1 })
    expect(
      runtimeCounts([manualAdded(1, { seasonNumber: 2, episodeNumber: 11 })]),
    ).toStrictEqual({ tmdb: 0, manual: 0, added: 1, empty: 0 })
  })
})
