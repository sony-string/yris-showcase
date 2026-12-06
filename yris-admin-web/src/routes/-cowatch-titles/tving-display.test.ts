import { beforeEach, describe, expect, it } from 'vitest'
import { hasPlayableLink } from '@/lib/cowatch-links'
import { parseTvingInput, requireTvingVideoId } from '@/lib/tving-input'
import { TvingInputError } from '@/lib/tving-input'
import {
  addTvingSceneMock,
  attachTvingMovieMock,
  attachTvingSceneMock,
  cowatchTitleMockResponse,
  patchCowatchTitleMock,
  resetCowatchTitleMocks,
} from '@/mocks/cowatch-title-handlers'
import type { CowatchEpisode } from '@/schemas/cowatch-titles'
import {
  failureTarget,
  reviewItems,
  stepMark,
  stepStates,
  tvingStartDefault,
} from './display'
import { describeFailure } from './messages'
import { attachedTvingTitleIds } from './refresh-flow'

/**
 * TVING 화면 계산 (SPEC-FDH-409-admin §4 케이스 W4·W10·W13·W21·W29·W30).
 *
 * 바탕은 시험 장면 작품 17 「주술회전」(넷플릭스 1기 24화만, TVING 없음)이다.
 */

beforeEach(() => {
  resetCowatchTitleMocks()
  addTvingSceneMock()
})

const scene = () => cowatchTitleMockResponse(17)

/** 넷플릭스 2기(25~47화)도 링크한다 — 두 OTT가 다 찬 작품. */
function linkNetflixSecondSeason() {
  patchCowatchTitleMock(17, (title) => {
    for (const episode of title.episodes) {
      if (episode.netflixVideoId !== null) continue
      episode.netflixVideoId = 81_299_000 + episode.cumulativeNumber
      episode.netflixTitleId = 81234500
      episode.linkSource = 'AUTO'
    }
  })
}

describe('W4 — 시작 회차 기본값(SD-12)', () => {
  it('TVING이 없으면 첫 작품은 4127(1기 1화), 둘째부터 「앞 작품 다음」(null)이다', () => {
    expect(tvingStartDefault(scene().episodes, 0)).toBe(4127)
    expect(tvingStartDefault(scene().episodes, 1)).toBeNull()
  })

  it('1기 24화에 TVING이 붙어 있으면 첫 작품은 4152(2기 1화)다', () => {
    attachTvingSceneMock([['P001336142', 4127]])
    expect(tvingStartDefault(scene().episodes, 0)).toBe(4152)
  })

  it('TMDB에서 빠진 회차는 건너뛴다', () => {
    patchCowatchTitleMock(17, (title) => {
      title.episodes[0].tmdbMissing = true
    })
    expect(tvingStartDefault(scene().episodes, 0)).toBe(4128)
  })
})

describe('W13 — ② 상태와 실패 이동', () => {
  it('두 OTT가 다 차면 완료다', () => {
    linkNetflixSecondSeason()
    attachTvingSceneMock()
    expect(stepMark(stepStates(scene())[1])).toBe('✓')
    expect(stepStates(scene())[1].label).toBe('완료')
  })

  it('붙은 넷플릭스가 누락이면 확인 필요다(TVING이 다 차도)', () => {
    attachTvingSceneMock()
    expect(stepMark(stepStates(scene())[1])).toBe('확인 필요')
  })

  it('붙은 OTT가 없으면 진행 중이다', () => {
    patchCowatchTitleMock(17, (title) => {
      title.netflixTitles = []
      for (const episode of title.episodes) {
        episode.netflixVideoId = null
        episode.netflixTitleId = null
        episode.linkSource = null
      }
    })
    expect(stepMark(stepStates(scene())[1])).toBe('진행 중')
  })

  it('TVING 실패면 실패 이동이 ?step=2&ott=tving이고 「볼 것」 줄도 TVING 탭으로 간다', () => {
    attachTvingSceneMock()
    patchCowatchTitleMock(17, (title) => {
      title.ottErrors.TVING = {
        code: 'tving-unavailable',
        message: 'reported by admin extension: tving-unavailable',
        at: '2026-11-03T05:20:00Z',
      }
    })
    const title = scene()
    expect(failureTarget(title)).toStrictEqual({ step: 2, ott: 'tving' })
    const item = reviewItems(title).find((row) => row.key === 'ott-error-TVING')
    expect(item).toMatchObject({ step: 2, ott: 'tving' })
    expect(item?.text).toBe(
      'TVING · TVING에 연결하지 못했어요. 잠시 뒤 다시 해 주세요.',
    )
    // TMDB 실패(옛 `lastError`)는 ①이다.
    expect(
      failureTarget({
        ...title,
        lastError: {
          stage: 'TMDB',
          code: 'tmdb-unavailable',
          message: 'x',
          at: title.lastCollectedAt,
        },
      }),
    ).toStrictEqual({ step: 1 })
  })
})

describe('W10 — 직접 넣기 입력 읽기', () => {
  it('회차 코드와 tving.com·www.·m. 주소의 /player/E…를 읽고, 작품 코드·작품 주소·다른 호스트는 못 읽는다', () => {
    expect(parseTvingInput(' E004200018 ')).toBe('E004200018')
    expect(parseTvingInput('https://m.tving.com/player/E004200018')).toBe(
      'E004200018',
    )
    expect(parseTvingInput('www.tving.com/player/E004200018')).toBe(
      'E004200018',
    )
    expect(parseTvingInput('https://tving.com/player/E004200018/')).toBe(
      'E004200018',
    )
    expect(parseTvingInput('P001743574')).toBeNull()
    expect(
      parseTvingInput('https://www.tving.com/contents/P001743574'),
    ).toBeNull()
    expect(parseTvingInput('https://evil.com/player/E004200018')).toBeNull()
    expect(parseTvingInput('E00420001')).toBeNull()
    expect(() => requireTvingVideoId('P001743574')).toThrow(TvingInputError)
  })
})

describe('W29 — 영화 작품은 영화 코드만, TV 작품은 회차 코드만', () => {
  it('영화는 M + 숫자 1~9자리 코드와 tving.com·www.·m.·스킴 없는 /player/M…·/contents/M…를 읽는다(옛 영화의 짧은 코드 포함)', () => {
    expect(parseTvingInput(' M000369589 ', 'movie')).toBe('M000369589')
    expect(parseTvingInput('M38433', 'movie')).toBe('M38433')
    expect(
      parseTvingInput('https://www.tving.com/player/M000369589', 'movie'),
    ).toBe('M000369589')
    expect(parseTvingInput('https://m.tving.com/player/M38433/', 'movie')).toBe(
      'M38433',
    )
    expect(parseTvingInput('tving.com/player/M42630', 'movie')).toBe('M42630')
    // 영화는 콘텐츠 페이지가 곧 작품 하나라 그 주소도 받는다.
    expect(
      parseTvingInput('https://www.tving.com/contents/M000369589', 'movie'),
    ).toBe('M000369589')
    expect(parseTvingInput('tving.com/contents/M38433/', 'movie')).toBe(
      'M38433',
    )
  })

  it('영화는 회차 코드·회차 주소·작품 코드·10자리·숫자 없음·다른 호스트를 못 읽고 「영화 코드를 넣어 주세요」다', () => {
    for (const raw of [
      'E004200018',
      'https://www.tving.com/player/E004200018',
      'P001743574',
      'https://www.tving.com/contents/P001743574',
      'https://www.tving.com/contents/M000369589/info',
      'M0000000001',
      'M',
      'm000369589',
      'https://evil.com/player/M000369589',
    ]) {
      expect(parseTvingInput(raw, 'movie')).toBeNull()
    }
    const error = (() => {
      try {
        requireTvingVideoId('E004200018', 'movie')
      } catch (caught) {
        return caught
      }
      return null
    })()
    expect(error).toBeInstanceOf(TvingInputError)
    expect(describeFailure(error)).toBe('영화 코드를 넣어 주세요')
  })

  it('TV 작품은 지금처럼 회차 코드만 — 영화 코드·영화 주소는 못 읽고 「회차 코드를 넣어 주세요」다', () => {
    expect(parseTvingInput('M000369589')).toBeNull()
    expect(parseTvingInput('https://www.tving.com/player/M38433')).toBeNull()
    expect(parseTvingInput('https://www.tving.com/contents/M38433')).toBeNull()
    expect(
      parseTvingInput('https://www.tving.com/contents/P001743574'),
    ).toBeNull()
    expect(parseTvingInput('E004200018', 'episode')).toBe('E004200018')
    let error: unknown = null
    try {
      requireTvingVideoId('M000369589')
    } catch (caught) {
      error = caught
    }
    expect(describeFailure(error)).toBe('회차 코드를 넣어 주세요')
  })
})

describe('W30 — 영화는 TVING 다시 수집 대상이 아니다', () => {
  it('TVING 영화 링크가 있는 영화 작품의 다시 수집 대상은 비고, TV 작품은 붙인 순 그대로다', () => {
    attachTvingMovieMock(40, 'M000369589')
    const movie = cowatchTitleMockResponse(40)
    expect(
      movie.ottTitles.filter((row) => row.provider === 'TVING'),
    ).toHaveLength(1)
    expect(attachedTvingTitleIds(movie)).toStrictEqual([])

    attachTvingSceneMock()
    expect(attachedTvingTitleIds(scene())).toStrictEqual([
      'P001336142',
      'P001733984',
      'P001743574',
    ])
  })
})

/** 링크 줄만 다른 회차. */
function withLinks(
  links: CowatchEpisode['links'],
): Pick<CowatchEpisode, 'links'> {
  return { links }
}

const link = (
  provider: string,
  videoId: string | null,
  goneVideoId: string | null = null,
) => ({
  provider,
  videoId,
  titleId: 'T',
  linkSource: videoId === null ? null : 'AUTO',
  goneVideoId,
  runtimeSec: null,
})

describe('W21 — 「링크 있음」 공용 함수', () => {
  it('빈 배열은 둘 다 거짓, 넷플릭스 사라짐만이면 넷플릭스 거짓, TVING 링크만이면 TVING만 참이다', () => {
    const empty = withLinks([])
    expect(hasPlayableLink(empty, 'NETFLIX')).toBe(false)
    expect(hasPlayableLink(empty, 'TVING')).toBe(false)
    expect(
      hasPlayableLink(
        withLinks([link('NETFLIX', null, '81700025')]),
        'NETFLIX',
      ),
    ).toBe(false)
    const tvingOnly = withLinks([link('TVING', 'E003278306')])
    expect(hasPlayableLink(tvingOnly, 'TVING')).toBe(true)
    expect(hasPlayableLink(tvingOnly, 'NETFLIX')).toBe(false)
  })

  it('화면 소스에 netflixVideoId로 「링크 있음」을 가르는 곳이 없다', () => {
    // 목(가짜 서버 상태)과 테스트는 뺀다 — 화면 판정은 `hasPlayableLink` 하나다(§3.11).
    const sources = import.meta.glob<string>(
      ['/src/**/*.{ts,tsx}', '!/src/**/*.test.{ts,tsx}', '!/src/mocks/**'],
      { query: '?raw', import: 'default', eager: true },
    )
    expect(Object.keys(sources).length).toBeGreaterThan(100)
    const offenders = Object.entries(sources)
      .filter(([, source]) => /netflixVideoId\s*[!=]==?\s*null/.test(source))
      .map(([path]) => path)
    expect(offenders).toStrictEqual([])
  })
})
