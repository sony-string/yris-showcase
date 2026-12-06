import { afterEach, beforeEach, describe, expect, it } from 'vitest'
import { act, screen, waitFor, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { HttpResponse, delay, http } from 'msw'
import { server } from '@/mocks/server'
import {
  cowatchTitleMockResponse,
  patchCowatchTitleMock,
  resetCowatchTitleMocks,
} from '@/mocks/cowatch-title-handlers'
import { fakeCollectedTitle } from '@/mocks/netflix-extension'
import {
  installTestNetflixExtension,
  resetTestNetflixExtension,
} from '@/test/fake-netflix-extension'
import type { TestNetflixExtension } from '@/test/fake-netflix-extension'
import { renderAppWithSession } from '@/test/test-utils'
import {
  detachAllNetflix,
  recordCowatchRequests,
  renderTitle,
  rowByNumber,
  stepLink,
  stepper,
} from './-cowatch-titles/test-support'
import { setPosterCanvas } from '@/components/poster/poster-export'

/**
 * 영화 작품 (SPEC-FDH-230-web §4 케이스 124~126, SD-32).
 *
 * 영화는 회차 하나(시즌 1·1화)인 작품이다. 픽스처 작품 40 = 벼랑 위의 포뇨(TMDB 12429, 회차 601,
 * Wikidata 짝 70106454). 확장이 모은 모양이 작품 종류와 다르면 화면이 서버에 올리지 않는다.
 */

const recorder = recordCowatchRequests()
let fake: TestNetflixExtension

beforeEach(() => {
  recorder.clear()
  resetCowatchTitleMocks()
  fake = installTestNetflixExtension()
})

afterEach(() => {
  resetTestNetflixExtension()
  setPosterCanvas(undefined)
})

const PONYO = '벼랑 위의 포뇨'
const KOTARO = '코타로는 1인 가구'
const PONYO_NETFLIX = 70106454
const KIND_MESSAGES = {
  movieIntoTv: '영화라 붙이지 않는다',
  seriesIntoMovie: 'TV 작품이라 이 영화에 붙이지 않는다',
  outdated: '이 영화를 읽으려면 어드민 확장을 새 버전으로 다시 로드해 주세요',
} as const

function table() {
  return screen.getByRole('table', { name: '넷플릭스 회차 표' })
}

async function renderStep(step: number, id = 40, name = PONYO) {
  const rendered = await renderTitle(`/cowatch/titles/${id}?step=${step}`, name)
  return { ...rendered, user: userEvent.setup() }
}

async function waitForReady() {
  await waitFor(() =>
    expect(
      screen.getByRole('button', { name: '주소로 불러오기' }),
    ).toBeEnabled(),
  )
}

/** 서버에 올리는 넷플릭스 쓰기 넷 — 종류가 어긋나면 하나도 나가지 않는다. */
function netflixWrites() {
  return [
    ...recorder.to('/netflix-previews', 'POST'),
    ...recorder.to('/netflix-titles', 'POST'),
    ...recorder.to('/netflix-refresh', 'POST'),
    ...recorder.to('/netflix-refresh-failures', 'POST'),
  ]
}

/** 포뇨에 넷플릭스 영화가 붙어 한 회차가 자동으로 이어진 상태. */
function attachPonyo() {
  patchCowatchTitleMock(40, (title) => {
    title.netflixTitles = [
      {
        netflixTitleId: PONYO_NETFLIX,
        foundBy: 'WIKIDATA',
        titleMismatch: false,
        leftoverVideoIds: [],
      },
    ]
    const [episode] = title.episodes
    episode.netflixVideoId = PONYO_NETFLIX
    episode.netflixTitleId = PONYO_NETFLIX
    episode.linkSource = 'AUTO'
  })
}

describe('② 넷플릭스 링크', () => {
  it('케이스 124 — 영화 작품은 짝 하나를 한 번 모아 회차 하나로 미리 보고, 끼우면 「영화」 행이 watch/70106454 자동이다', async () => {
    const { user } = await renderStep(2)

    const card = await screen.findByRole('region', { name: '미리 모은 결과' })
    expect(fake.jobsOf('collect')).toHaveLength(1)
    const previews = recorder.to('/netflix-previews', 'POST')
    expect(previews).toHaveLength(1)
    expect(previews[0].body).toMatchObject({
      collected: {
        netflixTitleId: PONYO_NETFLIX,
        episodes: [{ videoId: PONYO_NETFLIX, seasonName: null, number: 1 }],
      },
    })
    expect(within(card).getByText('영화')).toBeInTheDocument()
    expect(
      within(card).getByText('넷플릭스 1화 → 빈 회차 1개'),
    ).toBeInTheDocument()
    // 끼우기 전 빈 칸에도 입력칸·「확인하고 넣기」가 없다.
    const emptyRow = rowByNumber(table(), 1)
    expect(within(emptyRow).getByText('영화')).toBeInTheDocument()
    expect(
      within(emptyRow).getByText('넷플릭스 영화를 붙여 끼운다'),
    ).toBeInTheDocument()
    expect(within(emptyRow).queryByRole('textbox')).not.toBeInTheDocument()
    expect(
      within(emptyRow).queryByRole('button', { name: /확인하고 넣기/ }),
    ).not.toBeInTheDocument()

    await user.click(screen.getByRole('button', { name: '빈 회차에 끼우기' }))

    expect(await screen.findByText(/^새로 끼움 1 · /)).toBeInTheDocument()
    const row = rowByNumber(table(), 1)
    expect(within(row).getByText('영화')).toBeInTheDocument()
    expect(
      within(row).getByRole('link', { name: `watch/${PONYO_NETFLIX}` }),
    ).toHaveAttribute('href', `https://www.netflix.com/watch/${PONYO_NETFLIX}`)
    expect(within(row).getByText('자동')).toBeInTheDocument()
    expect(fake.jobsOf('collect')).toHaveLength(1)
  })
})

describe('종류 어긋남', () => {
  it('케이스 125 — TV 작품에 영화 모양을 모으면 영화라 붙이지 않는다고 하고 서버에 올리지 않는다', async () => {
    detachAllNetflix(14)
    const { user } = await renderStep(2, 14, '전생 귀족, 감정 스킬로 성공하다')
    await screen.findByText('Wikidata에 이 작품의 넷플릭스 ID가 없다')
    await waitForReady()

    await user.type(
      screen.getByLabelText('넷플릭스 주소나 ID'),
      String(PONYO_NETFLIX),
    )
    await user.click(screen.getByRole('button', { name: '주소로 불러오기' }))

    expect(
      await screen.findByText(KIND_MESSAGES.movieIntoTv),
    ).toBeInTheDocument()
    expect(fake.jobsOf('collect')).toHaveLength(1)
    expect(netflixWrites()).toHaveLength(0)
    expect(
      screen.queryByRole('region', { name: '미리 모은 결과' }),
    ).not.toBeInTheDocument()
  })

  it('케이스 125 — 영화 작품에 시리즈 모양을 모으면 TV 작품이라 붙이지 않는다고 하고 서버에 올리지 않는다', async () => {
    fake.on('collect', (job) =>
      job.send({
        type: 'collected',
        title: {
          netflixTitleId: PONYO_NETFLIX,
          title: '벼랑 위의 포뇨',
          episodes: [
            { videoId: 70106455, seasonName: '시즌 1', number: 1, title: null },
            { videoId: 70106456, seasonName: '시즌 1', number: 2, title: null },
          ],
        },
      }),
    )
    await renderStep(2)

    expect(
      await screen.findByText(KIND_MESSAGES.seriesIntoMovie),
    ).toBeInTheDocument()
    expect(fake.jobsOf('collect')).toHaveLength(1)
    expect(netflixWrites()).toHaveLength(0)
  })

  it('케이스 125 — 영화 작품에서 옛 확장이 failed MOVIE면 새 버전으로 다시 로드하라고 하고 서버에 올리지 않는다', async () => {
    fake.rejectMoviesAsLegacy()
    await renderStep(2)

    expect(await screen.findByText(KIND_MESSAGES.outdated)).toBeInTheDocument()
    expect(fake.jobsOf('collect')).toHaveLength(1)
    expect(netflixWrites()).toHaveLength(0)
  })

  it('케이스 125 — 다시 수집 중 TV 작품의 붙은 작품이 영화 모양이면 올리지도 보고하지도 않는다', async () => {
    fake.on('collect', (job) =>
      job.send({
        type: 'collected',
        title: {
          netflixTitleId: 81275353,
          title: KOTARO,
          episodes: [
            { videoId: 81275353, seasonName: null, number: 1, title: KOTARO },
          ],
        },
      }),
    )
    const { user } = await renderStep(2, 13, KOTARO)
    await waitForReady()

    await user.click(screen.getByRole('button', { name: '넷플릭스 다시 수집' }))

    expect(
      await screen.findByText(KIND_MESSAGES.movieIntoTv),
    ).toBeInTheDocument()
    expect(netflixWrites()).toHaveLength(0)
  })

  it.each([
    ['옛 확장 failed MOVIE', 'legacy', KIND_MESSAGES.outdated],
    ['시리즈 모양', 'series', KIND_MESSAGES.seriesIntoMovie],
  ] as const)(
    '케이스 125 — 영화 작품 다시 수집이 %s면 그 문구이고 올리지도 보고하지도 않는다',
    async (_label, mode, message) => {
      attachPonyo()
      if (mode === 'legacy') fake.rejectMoviesAsLegacy()
      else {
        fake.on('collect', (job) =>
          job.send({
            type: 'collected',
            title: {
              ...fakeCollectedTitle(PONYO_NETFLIX),
              episodes: [
                { videoId: 1, seasonName: '시즌 1', number: 1, title: null },
              ],
            },
          }),
        )
      }
      const { user } = await renderStep(2)
      await waitForReady()

      await user.click(
        screen.getByRole('button', { name: '넷플릭스 다시 수집' }),
      )

      expect(await screen.findByText(message)).toBeInTheDocument()
      expect(netflixWrites()).toHaveLength(0)
      // 링크는 그대로다.
      expect(
        within(rowByNumber(table(), 1)).getByRole('link', {
          name: `watch/${PONYO_NETFLIX}`,
        }),
      ).toBeInTheDocument()
    },
  )
})

describe('③·④·목록', () => {
  it('케이스 126 — ③은 영화는 연결이 없다는 한 줄뿐이고 연결안·우리 작품 검색을 부르지 않으며 스테퍼 ③은 해당 없음이다', async () => {
    await renderStep(3)

    expect(screen.getByText('영화는 우리 회차 연결이 없다')).toBeInTheDocument()
    expect(screen.queryByLabelText('우리 작품 검색')).not.toBeInTheDocument()
    expect(stepLink(/③ 우리 회차 연결/)).toHaveAccessibleName(
      '③ 우리 회차 연결 · 해당 없음',
    )
    expect(within(stepper()).getByText('해당 없음')).toBeInTheDocument()
    expect(screen.getByText('③ 해당 없음')).toBeInTheDocument()
    expect(
      within(screen.getByRole('navigation', { name: '빵부스러기' })).getByText(
        '영화',
      ),
    ).toBeInTheDocument()
    expect(screen.getByRole('link', { name: '다음 단계' })).toHaveAttribute(
      'href',
      '/cowatch/titles/40?step=4',
    )
    expect(
      recorder.requests.filter(
        (request) =>
          request.url.pathname.includes('/episode-link-suggestions') ||
          request.url.pathname.includes('/v1/anime'),
      ),
    ).toHaveLength(0)
  })

  it('케이스 126 — ④는 우리 회차 참고 줄이 없고 연결 카드는 해당 없음이다', async () => {
    await renderStep(4)

    const list = screen.getByRole('list', { name: '볼 것' })
    expect(within(list).queryByText(/우리 회차/)).not.toBeInTheDocument()
    expect(within(list).queryByText('참고')).not.toBeInTheDocument()
    expect(
      screen.getAllByText('영화는 우리 회차 연결이 없다').length,
    ).toBeGreaterThan(0)
  })

  it('케이스 126 — 목록에서 영화 행은 이름 옆에 영화 칩이고 회차 연결 열은 해당 없음이다', async () => {
    await renderAppWithSession({ initialPath: '/cowatch/titles' })
    const list = await screen.findByRole('table', {
      name: '같이보기 작품 목록',
    })
    await waitFor(() =>
      expect(within(list).getAllByRole('row')).toHaveLength(7),
    )

    const row = within(list)
      .getAllByRole('row')
      .find((candidate) => within(candidate).queryByText(PONYO))
    if (!row) throw new Error('포뇨 행이 없다')
    const cells = within(row).getAllByRole('cell')
    expect(within(cells[0]).getByText('영화')).toBeInTheDocument()
    // 「넷플릭스 작품」·「회차 링크」 두 칸이 「OTT 링크」 한 칸이 됐다(SPEC-FDH-409-admin §3.11).
    expect(within(cells[3]).getByText('해당 없음')).toBeInTheDocument()
  })
})

describe('작품 추가 직후', () => {
  it('케이스 122·127 — 영화를 저장해 ②에 들어서면 짝 하나를 미리 모으고, 기본 포스터 올리기가 그 결과를 치우지 않는다', async () => {
    setPosterCanvas({
      measure: () => Promise.resolve({ width: 3840, height: 2160 }),
      encode: () =>
        Promise.resolve(
          new Blob([new Uint8Array(2048)], { type: 'image/webp' }),
        ),
    })
    // 확장이 모으는 동안 기본 포스터가 올라가게 — 배경 목록을 늦추고 collect를 붙잡는다.
    let releaseBackdrops = () => {}
    const backdropsReleased = new Promise<void>((resolve) => {
      releaseBackdrops = resolve
    })
    server.use(
      http.post('*/v1/cowatch-titles', () =>
        HttpResponse.json({ result: cowatchTitleMockResponse(40) }),
      ),
      http.get('*/v1/cowatch-titles/:id/tmdb-backdrops', async () => {
        await backdropsReleased
        await delay(0)
        return undefined
      }),
    )
    fake.hold('collect')
    const user = userEvent.setup()
    await renderAppWithSession({
      initialPath: '/cowatch/titles/new?query=포뇨&kind=MOVIE&tmdbId=12429',
    })
    await screen.findByRole('table', { name: '저장 전 회차 표' })

    await user.click(screen.getByRole('button', { name: '저장하고 ②단계로' }))

    await waitFor(() => expect(fake.jobsOf('collect')).toHaveLength(1))
    releaseBackdrops()
    await screen.findByRole('img', { name: '지금 메인 배너' })
    expect(recorder.to('/cover', 'POST')).toHaveLength(1)
    expect(recorder.to('/banner', 'POST')).toHaveLength(1)
    const [job] = fake.jobsOf('collect')
    expect(job.isClosed).toBe(false)
    act(() => job.replyDefault())
    const card = await screen.findByRole('region', { name: '미리 모은 결과' })
    expect(
      within(card).getByText('넷플릭스 1화 → 빈 회차 1개'),
    ).toBeInTheDocument()
    await waitFor(() =>
      expect(
        screen.getByRole('button', { name: '빈 회차에 끼우기' }),
      ).toBeEnabled(),
    )
    expect(fake.jobsOf('collect')).toHaveLength(1)
  })
})
