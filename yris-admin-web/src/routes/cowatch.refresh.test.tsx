import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { screen, waitFor, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { http, HttpResponse } from 'msw'
import { server } from '@/mocks/server'
import {
  addTvingSceneMock,
  attachTvingMovieMock,
  attachTvingSceneMock,
  cowatchTitleMockResponse,
  patchCowatchTitleMock,
  resetCowatchTitleMocks,
} from '@/mocks/cowatch-title-handlers'
import type { CowatchTitle } from '@/schemas/cowatch-titles'
import {
  installTestNetflixExtension,
  resetTestNetflixExtension,
} from '@/test/fake-netflix-extension'
import type { TestNetflixExtension } from '@/test/fake-netflix-extension'
import { renderAppWithSession } from '@/test/test-utils'
import { problem, recordCowatchRequests } from './-cowatch-titles/test-support'

/**
 * 정기 갱신 (SPEC-FDH-230-web §4 케이스 160~175, SD-40~SD-42, ARCH LD-20).
 *
 * 화면이 작품마다 기존 요청(#6 → 확장 `collect` → #11)을 차례로 부른다 — 서버 요청과 가짜 확장
 * 작업의 **순서와 수**를 케이스로 단언한다. 목은 프리렌(12)·약사의 혼잣말(15)만 정기 갱신을 켰다.
 */

const recorder = recordCowatchRequests()
let fake: TestNetflixExtension

beforeEach(() => {
  recorder.clear()
  resetCowatchTitleMocks()
  fake = installTestNetflixExtension()
})

afterEach(() => {
  vi.restoreAllMocks()
  resetTestNetflixExtension()
})

const FRIEREN = '장송의 프리렌'
const YAKUSA = '약사의 혼잣말'

async function renderRefresh() {
  const rendered = await renderAppWithSession({
    initialPath: '/cowatch/refresh',
  })
  await screen.findByRole('heading', { level: 1, name: '정기 갱신' })
  return { ...rendered, user: userEvent.setup() }
}

function board() {
  return screen.getByRole('table', { name: '정기 갱신 대상' })
}

/** 대상 행(자세히 행 제외) — 왼쪽 칸 첫 줄의 작품 이름. */
function rowNames() {
  return within(board())
    .getAllByRole('row')
    .slice(1)
    .map((row) => within(row).queryAllByRole('cell'))
    .filter((cells) => cells.length === 2)
    .map((cells) => cells[0].querySelector('p')?.textContent ?? '')
}

function rowOf(name: string) {
  const row = within(board())
    .getAllByRole('row')
    .find(
      (candidate) =>
        within(candidate).queryAllByRole('cell').length === 2 &&
        within(candidate).queryAllByRole('cell')[0].querySelector('p')
          ?.textContent === name,
    )
  if (!row) throw new Error(`행이 없다: ${name}`)
  return row
}

function resultOf(name: string) {
  return within(rowOf(name)).getAllByRole('cell')[1]
}

async function waitForReady(label = '업데이트') {
  await waitFor(() =>
    expect(screen.getByRole('button', { name: label })).toBeEnabled(),
  )
}

/** 정기 갱신 대상을 이 작품들만으로 — 나머지는 끈다. */
function onlyTargets(...ids: number[]) {
  for (const id of [9, 12, 13, 14, 15, 40]) {
    patchCowatchTitleMock(id, (title) => {
      title.autoRefresh = ids.includes(id)
    })
  }
}

/** 프리렌을 가장 최근에 추가한 작품으로 — 대상 순서가 프리렌부터다. */
function frierenFirst() {
  patchCowatchTitleMock(12, (title) => {
    title.createdAt = '2026-10-01T00:00:00Z'
  })
}

/** 약사의 혼잣말에 넷플릭스 81735473을 붙인다(링크는 그대로 비어 있다). */
function attachYakusa() {
  patchCowatchTitleMock(15, (title) => {
    title.netflixTitles = [
      {
        netflixTitleId: 81735473,
        foundBy: 'WIKIDATA',
        titleMismatch: false,
        leftoverVideoIds: [],
      },
    ]
  })
}

function tmdbRequests() {
  return recorder
    .to('/tmdb-refresh', 'POST')
    .map((request) => Number(request.url.pathname.split('/').at(-2)))
}

function netflixRequests() {
  return recorder
    .to('/netflix-refresh', 'POST')
    .map((request) => Number(request.url.pathname.split('/').at(-2)))
}

function collectIds() {
  return fake
    .jobsOf('collect')
    .map((job) =>
      job.request.type === 'collect' ? job.request.netflixTitleId : 0,
    )
}

function targetRequests() {
  return recorder
    .to('/v1/cowatch-titles')
    .filter((request) => request.url.searchParams.get('autoRefresh') === 'true')
}

/** 다시 받기 응답을 고정한다 — `added`만큼 회차가 늘어난 것으로 센다. */
function tmdbResponse(id: number, added: number[] = []) {
  return {
    result: cowatchTitleMockResponse(id),
    summary: { added, tmdbMissing: [], returned: [] },
  }
}

function netflixResponse(result: CowatchTitle, linked = 0) {
  return {
    result,
    summary: { linked, gone: [], returned: [], leftover: 0, inUseSkipped: 0 },
    netflixEpisodeTitles: [],
  }
}

/** 두 단계 응답을 고정한다 — 회차·링크 증가를 케이스가 정한다. */
function fixResponses(
  table: Record<number, { added?: number[]; linked?: number }>,
) {
  server.use(
    http.post('*/v1/cowatch-titles/:id/tmdb-refresh', ({ params }) => {
      const id = Number(params.id)
      return table[id]
        ? HttpResponse.json(tmdbResponse(id, table[id].added))
        : undefined
    }),
    http.post('*/v1/cowatch-titles/:id/netflix-refresh', ({ params }) => {
      const id = Number(params.id)
      return table[id]
        ? HttpResponse.json(
            netflixResponse(cowatchTitleMockResponse(id), table[id].linked),
          )
        : undefined
    }),
  )
}

describe('실행 전', () => {
  it('케이스 160 — 대상 둘을 최근 추가 순으로 그리고 결과는 대기, 확장이 준비되면 업데이트를 켜며 작업은 하지 않는다', async () => {
    attachYakusa()
    await renderRefresh()
    await waitForReady()

    expect(rowNames()).toStrictEqual([YAKUSA, FRIEREN])
    expect(within(rowOf(FRIEREN)).getAllByRole('cell')[0]).toHaveTextContent(
      /넷플릭스 1 · 공개 중 · 마지막 수집 /,
    )
    expect(resultOf(FRIEREN)).toHaveTextContent('대기')
    expect(resultOf(YAKUSA)).toHaveTextContent('대기')
    expect(
      // OTT별 붙은 작품 수(SPEC-FDH-409-admin W16) — TVING도 늘 센다.
      screen.getByText('대상 2작품 · 넷플릭스 작품 2개 · TVING 작품 0개'),
    ).toBeInTheDocument()
    expect(screen.getByText('확장 연결됨 · v0.1.0')).toBeInTheDocument()
    expect(screen.getByText('실행 전')).toBeInTheDocument()

    expect(targetRequests()).toHaveLength(1)
    const query = targetRequests()[0].url.searchParams
    expect(query.get('size')).toBe('200')
    expect(query.get('page')).toBe('1')
    expect(recorder.to('/netflix-config')).toHaveLength(1)
    expect(fake.jobsOf('collect')).toHaveLength(0)
    expect(tmdbRequests()).toHaveLength(0)
  })
})

describe('한 작품씩', () => {
  it('케이스 161 — #6 → collect → #11을 작품마다 차례로 부르고, 앞 작품의 #11 전에는 다음 #6이 없다', async () => {
    frierenFirst()
    attachYakusa()
    const order: string[] = []
    server.events.on('request:start', ({ request }) => {
      const url = new URL(request.url)
      if (request.method !== 'POST') return
      const id = url.pathname.split('/').at(-2)
      if (url.pathname.endsWith('/tmdb-refresh')) order.push(`#6:${id}`)
      if (url.pathname.endsWith('/netflix-refresh')) order.push(`#11:${id}`)
    })
    fake.hold('collect')
    const { user } = await renderRefresh()
    await waitForReady()

    await user.click(screen.getByRole('button', { name: '업데이트' }))

    await waitFor(() => expect(fake.jobsOf('collect')).toHaveLength(1))
    const progress = screen.getByRole('status', { name: '정기 갱신 진행' })
    expect(progress).toHaveTextContent('1 / 2 · 장송의 프리렌')
    fake.jobsOf('collect')[0].send({
      type: 'progress',
      stage: 'page',
      lookups: 0,
      found: 28,
    })
    await waitFor(() =>
      expect(progress).toHaveTextContent('넷플릭스 수집 중 · 회차 28개 찾음'),
    )
    expect(resultOf(FRIEREN)).toHaveTextContent('진행 중')
    expect(screen.getByText('진행 중 · 1 / 2')).toBeInTheDocument()
    expect(tmdbRequests()).toStrictEqual([12])

    fake.jobsOf('collect')[0].replyDefault()
    await waitFor(() => expect(fake.jobsOf('collect')).toHaveLength(2))
    fake.jobsOf('collect')[1].replyDefault()

    await waitFor(() => expect(screen.getByText('끝남')).toBeInTheDocument())
    expect(collectIds()).toStrictEqual([81726714, 81735473])
    expect(order).toStrictEqual(['#6:12', '#11:12', '#6:15', '#11:15'])
  })
})

describe('결과 칸', () => {
  it('케이스 162 — 회차 +2·링크 +1이면 완료와 링크 없는 회차 1, 자세히 표는 49화(자동)·50화(비어 있음)이고 작품 캐시는 #11 result다', async () => {
    onlyTargets(15)
    attachYakusa()
    const base = cowatchTitleMockResponse(15)
    const extra = (number: number, id: number) => ({
      ...base.episodes[0],
      cowatchEpisodeId: id,
      cumulativeNumber: number,
      episodeNumber: number,
      titleKo: `약사의 혼잣말 ${number}화`,
      tmdbSeasonNumber: 1,
      tmdbEpisodeNumber: number,
      autoEpisodeNumber: number,
    })
    const afterTmdb: CowatchTitle = {
      ...base,
      episodes: [...base.episodes, extra(49, 1049), extra(50, 1050)],
    }
    const afterNetflix: CowatchTitle = {
      ...afterTmdb,
      episodes: afterTmdb.episodes.map((episode) =>
        episode.cumulativeNumber === 49
          ? {
              ...episode,
              netflixVideoId: 81736049,
              netflixTitleId: 81735473,
              linkSource: 'AUTO',
              // 와이어 `links`의 NETFLIX 줄은 옛 칸과 같은 값이다(SPEC-FDH-409-admin §3.3).
              links: [
                {
                  provider: 'NETFLIX',
                  videoId: '81736049',
                  titleId: '81735473',
                  linkSource: 'AUTO',
                  goneVideoId: null,
                  runtimeSec: null,
                },
              ],
            }
          : episode,
      ),
    }
    server.use(
      http.post('*/v1/cowatch-titles/15/tmdb-refresh', () =>
        HttpResponse.json({
          result: afterTmdb,
          summary: { added: [49, 50], tmdbMissing: [], returned: [] },
        }),
      ),
      http.post('*/v1/cowatch-titles/15/netflix-refresh', () =>
        HttpResponse.json({
          result: afterNetflix,
          summary: {
            linked: 1,
            gone: [],
            returned: [],
            leftover: 0,
            inUseSkipped: 0,
          },
          netflixEpisodeTitles: [
            { netflixVideoId: 81736049, title: '넷플릭스 49화 제목' },
          ],
        }),
      ),
    )
    const { user, queryClient } = await renderRefresh()
    await waitForReady()

    await user.click(screen.getByRole('button', { name: '업데이트' }))

    await waitFor(() => expect(resultOf(YAKUSA)).toHaveTextContent('완료'))
    const cell = within(resultOf(YAKUSA))
    expect(cell.getByText('회차 +2')).toBeInTheDocument()
    // OTT 칩은 「넷플릭스 새 링크 n」이다(SPEC-FDH-409-admin W14). TVING 작품이 없으면 TVING 칩이 없다.
    expect(cell.getByText('넷플릭스 새 링크 1')).toBeInTheDocument()
    expect(cell.queryByText(/^TVING /)).toBeNull()
    expect(
      cell.getByText('링크 없는 회차 1 — 넷플릭스에 아직 없음'),
    ).toBeInTheDocument()

    await user.click(
      screen.getByRole('button', { name: '약사의 혼잣말 자세히' }),
    )
    const detail = screen.getByRole('table', { name: '약사의 혼잣말 자세히' })
    const lines = within(detail)
      .getAllByRole('row')
      .slice(1)
      .map((row) =>
        within(row)
          .getAllByRole('cell')
          .map((td) => td.textContent),
      )
    expect(lines).toStrictEqual([
      ['49', 'S1E49', '약사의 혼잣말 49화', '넷플릭스 49화 제목', '자동'],
      ['50', 'S1E50', '약사의 혼잣말 50화', '—', '비어 있음'],
    ])
    expect(
      screen.getByText('새로 끼운 링크 1 · 링크 없는 회차 1'),
    ).toBeInTheDocument()
    expect(queryClient.getQueryData(['cowatch-title', 15])).toStrictEqual(
      afterNetflix,
    )
  })

  it('케이스 163 — 회차·링크가 늘지 않으면 변화 없음 · 회차 +0 · 넷플릭스 새 링크 0이고 자세히가 없다', async () => {
    onlyTargets(12)
    fixResponses({ 12: { added: [], linked: 0 } })
    const { user } = await renderRefresh()
    await waitForReady()

    await user.click(screen.getByRole('button', { name: '업데이트' }))

    await waitFor(() =>
      expect(resultOf(FRIEREN)).toHaveTextContent('변화 없음'),
    )
    expect(resultOf(FRIEREN)).toHaveTextContent('회차 +0')
    expect(resultOf(FRIEREN)).toHaveTextContent('넷플릭스 새 링크 0')
    expect(
      screen.queryByRole('button', { name: '장송의 프리렌 자세히' }),
    ).not.toBeInTheDocument()
  })

  it('케이스 164 — 첫 작품 #6이 409 번호 겹침이면 그 작품은 넷플릭스를 건너뛰고 확인 필요, 둘째 작품은 이어서 돈다', async () => {
    frierenFirst()
    server.use(
      http.post('*/v1/cowatch-titles/12/tmdb-refresh', () =>
        problem(409, 'cowatch-episode-number-conflict', {
          conflicts: [
            {
              seasonNumber: 1,
              episodeNumber: 3,
              episodes: [
                {
                  cowatchEpisodeId: 503,
                  tmdbSeasonNumber: 1,
                  tmdbEpisodeNumber: 3,
                },
              ],
            },
          ],
        }),
      ),
    )
    const { user } = await renderRefresh()
    await waitForReady()

    await user.click(screen.getByRole('button', { name: '업데이트' }))

    await waitFor(() => expect(screen.getByText('끝남')).toBeInTheDocument())
    expect(resultOf(FRIEREN)).toHaveTextContent('확인 필요')
    expect(resultOf(FRIEREN)).toHaveTextContent(
      '번호가 겹쳐 아무것도 저장하지 않고 넷플릭스는 건너뛰었다',
    )
    expect(
      within(resultOf(FRIEREN)).getByRole('link', {
        name: '작품 화면에서 풀기',
      }),
    ).toHaveAttribute('href', '/cowatch/titles/12?step=1')
    expect(fake.jobsOf('collect')).toHaveLength(0)
    expect(netflixRequests()).not.toContain(12)
    expect(tmdbRequests()).toStrictEqual([12, 15])
    expect(resultOf(YAKUSA)).not.toHaveTextContent('대기')
    expect(screen.queryByText('실패', { exact: true })).not.toBeInTheDocument()
  })

  it('케이스 165 — 첫 작품 #6이 502면 실패 · TMDB 다시 받기 실패 문구이고 둘째 작품은 이어서 돈다', async () => {
    frierenFirst()
    server.use(
      http.post('*/v1/cowatch-titles/12/tmdb-refresh', () =>
        problem(502, 'tmdb-unavailable'),
      ),
    )
    const { user } = await renderRefresh()
    await waitForReady()

    await user.click(screen.getByRole('button', { name: '업데이트' }))

    await waitFor(() => expect(screen.getByText('끝남')).toBeInTheDocument())
    expect(resultOf(FRIEREN)).toHaveTextContent('실패')
    expect(resultOf(FRIEREN)).toHaveTextContent(
      'TMDB 다시 받기 실패: TMDB가 응답하지 않거나 TMDB에서 작품이 없어졌다',
    )
    expect(
      within(resultOf(FRIEREN)).getByRole('link', { name: '작품 화면' }),
    ).toHaveAttribute('href', '/cowatch/titles/12?step=1')
    expect(fake.jobsOf('collect')).toHaveLength(0)
    expect(tmdbRequests()).toStrictEqual([12, 15])
  })

  it('케이스 166 — 붙은 작품 둘 중 첫 collect가 netflix-changed면 보고하고 실패, 둘째 collect·#11은 없고 다음 작품은 이어서 돈다', async () => {
    frierenFirst()
    patchCowatchTitleMock(12, (title) => {
      title.netflixTitles.push({
        netflixTitleId: 81726799,
        foundBy: 'MANUAL',
        titleMismatch: true,
        leftoverVideoIds: [],
      })
    })
    fake.on('collect', (job) => {
      if (
        job.request.type === 'collect' &&
        job.request.netflixTitleId === 81726714
      ) {
        job.send({
          type: 'failed',
          code: 'netflix-changed',
          netflixTitleId: 81726714,
        })
      } else job.replyDefault()
    })
    const { user } = await renderRefresh()
    await waitForReady()

    await user.click(screen.getByRole('button', { name: '업데이트' }))

    await waitFor(() => expect(screen.getByText('끝남')).toBeInTheDocument())
    expect(collectIds()).toStrictEqual([81726714])
    expect(netflixRequests()).toStrictEqual([])
    const reports = recorder.to('/netflix-refresh-failures', 'POST')
    expect(reports).toHaveLength(1)
    expect(reports[0].body).toStrictEqual({
      code: 'netflix-changed',
      reason: null,
      netflixTitleId: 81726714,
      extensionVersion: '0.1.0',
    })
    const cell = within(resultOf(FRIEREN))
    expect(cell.getByText('실패')).toBeInTheDocument()
    expect(cell.getByText(/^회차 \+\d+$/)).toBeInTheDocument()
    // 넷플릭스 실패는 칩 「넷플릭스 실패」다(SPEC-FDH-409-admin §3.11).
    expect(cell.getByText('넷플릭스 실패')).toBeInTheDocument()
    expect(
      cell.getByText(
        '넷플릭스 수집 실패: 페이지 구조 변경 · 기존 링크는 그대로',
      ),
    ).toBeInTheDocument()
    expect(cell.getByRole('link', { name: '작품 화면' })).toHaveAttribute(
      'href',
      '/cowatch/titles/12?step=2',
    )
    expect(tmdbRequests()).toStrictEqual([12, 15])
  })

  it('케이스 167 — 붙은 넷플릭스 작품이 없으면 #6만 부르고 그 결과로 끝낸다', async () => {
    onlyTargets(15)
    const { user } = await renderRefresh()
    await waitForReady()

    await user.click(screen.getByRole('button', { name: '업데이트' }))

    await waitFor(() => expect(screen.getByText('끝남')).toBeInTheDocument())
    expect(tmdbRequests()).toStrictEqual([15])
    expect(fake.jobsOf('collect')).toHaveLength(0)
    expect(netflixRequests()).toStrictEqual([])
    expect(resultOf(YAKUSA)).toHaveTextContent(/완료|변화 없음/)
    // 붙은 작품이 없는 OTT는 칩이 없다(SPEC-FDH-409-admin §3.11 `null`).
    expect(resultOf(YAKUSA)).not.toHaveTextContent('새 링크')
  })
})

describe('멈춤', () => {
  it.each([
    ['확장이 꺼짐(extension-disabled)', 'disabled' as const],
    ['작업 중 포트 끊김', 'drop' as const],
  ])(
    '케이스 168 — %s이면 그 작품은 실패, 보고 없이 실행을 멈추고 남은 작품은 대기, 확장 안내를 보인다',
    async (_label, mode) => {
      frierenFirst()
      fake.on('collect', (job) => {
        if (mode === 'drop') {
          job.drop()
          return
        }
        job.send({
          type: 'failed',
          code: 'extension-disabled',
          netflixTitleId: 81726714,
        })
      })
      const { user } = await renderRefresh()
      await waitForReady()

      await user.click(screen.getByRole('button', { name: '업데이트' }))

      await waitFor(() => expect(screen.getByText('멈춤')).toBeInTheDocument())
      expect(resultOf(FRIEREN)).toHaveTextContent('실패')
      expect(resultOf(YAKUSA)).toHaveTextContent('대기')
      expect(tmdbRequests()).toStrictEqual([12])
      expect(recorder.to('/netflix-refresh-failures', 'POST')).toHaveLength(0)
      expect(
        await screen.findByText(
          mode === 'disabled'
            ? '확장이 꺼져 있어요. 툴바 아이콘에서 켜 주세요'
            : '확장과 연결이 끊겼다. 다시 시도해 주세요',
          { selector: 'p' },
        ),
      ).toBeInTheDocument()
    },
  )

  it('케이스 169 — 첫 작품 collect 중 멈추기를 누르면 그 작품은 #11까지 끝내고 둘째는 대기, 요약은 멈춤이다', async () => {
    frierenFirst()
    fake.hold('collect')
    const { user } = await renderRefresh()
    await waitForReady()

    await user.click(screen.getByRole('button', { name: '업데이트' }))
    await waitFor(() => expect(fake.jobsOf('collect')).toHaveLength(1))
    await user.click(screen.getByRole('button', { name: '멈추기' }))
    expect(screen.getByRole('button', { name: '멈추기' })).toBeDisabled()
    fake.jobsOf('collect')[0].replyDefault()

    await waitFor(() => expect(screen.getByText('멈춤')).toBeInTheDocument())
    expect(netflixRequests()).toStrictEqual([12])
    expect(resultOf(FRIEREN)).not.toHaveTextContent('대기')
    expect(resultOf(YAKUSA)).toHaveTextContent('대기')
    expect(tmdbRequests()).toStrictEqual([12])
    expect(
      screen.getByRole('status', { name: '정기 갱신 요약' }),
    ).toHaveTextContent(/^멈춤 \d{2}:\d{2} · /)
    expect(
      screen.getByRole('button', { name: '다시 업데이트' }),
    ).toBeInTheDocument()
  })

  it('케이스 170 — 도는 중 다른 메뉴로 가려 하면 묻고, 취소면 그대로·확인이면 옮기며 포트를 닫고 #11은 없다', async () => {
    frierenFirst()
    fake.hold('collect')
    const confirmSpy = vi.spyOn(window, 'confirm').mockReturnValue(false)
    const { user, router } = await renderRefresh()
    await waitForReady()

    await user.click(screen.getByRole('button', { name: '업데이트' }))
    await waitFor(() => expect(fake.jobsOf('collect')).toHaveLength(1))

    const sidebar = screen.getByRole('navigation', { name: '어드민 전역 메뉴' })
    await user.click(
      within(sidebar).getByRole('link', { name: /^같이보기 작품/ }),
    )
    expect(confirmSpy).toHaveBeenCalledWith(
      '정기 갱신이 도는 중이다. 떠나면 지금 작품에서 멈추고 저장된 것만 남는다. 나갈까?',
    )
    expect(router.state.location.pathname).toBe('/cowatch/refresh')
    expect(fake.jobsOf('collect')[0].isClosed).toBe(false)

    confirmSpy.mockReturnValue(true)
    await user.click(
      within(sidebar).getByRole('link', { name: /^같이보기 작품/ }),
    )

    await waitFor(() =>
      expect(router.state.location.pathname).toBe('/cowatch/titles'),
    )
    await waitFor(() => expect(fake.jobsOf('collect')[0].isClosed).toBe(true))
    fake.jobsOf('collect')[0].replyDefault()
    expect(netflixRequests()).toStrictEqual([])
    expect(tmdbRequests()).toStrictEqual([12])
  })
})

describe('끝남', () => {
  it('케이스 171 — 넷 작품이 완료 둘·확인 필요 하나·실패 하나면 요약 칩과 합을 보이고 목록을 한 번 다시 받는다', async () => {
    onlyTargets(12, 13, 14, 15)
    fixResponses({ 12: { added: [1], linked: 2 }, 15: { added: [1] } })
    server.use(
      http.post('*/v1/cowatch-titles/13/tmdb-refresh', () =>
        problem(409, 'cowatch-episode-number-conflict', { conflicts: [] }),
      ),
      http.post('*/v1/cowatch-titles/14/tmdb-refresh', () =>
        problem(502, 'tmdb-unavailable'),
      ),
    )
    const { user } = await renderRefresh()
    await waitForReady()
    expect(targetRequests()).toHaveLength(1)

    await user.click(screen.getByRole('button', { name: '업데이트' }))

    await waitFor(() => expect(screen.getByText('끝남')).toBeInTheDocument())
    const summary = screen.getByRole('status', { name: '정기 갱신 요약' })
    expect(summary).toHaveTextContent(/^끝남 \d{2}:\d{2} · (\d+분 )?\d+초/)
    const chips = within(summary)
    expect(chips.getByText('완료 2')).toBeInTheDocument()
    expect(chips.getByText('확인 필요 1')).toBeInTheDocument()
    expect(chips.getByText('실패 1')).toBeInTheDocument()
    expect(chips.queryByText(/^변화 없음/)).not.toBeInTheDocument()
    expect(chips.getByText('새 회차 +2')).toBeInTheDocument()
    expect(chips.getByText('넷플릭스 새 링크 +2')).toBeInTheDocument()
    expect(chips.getByText('TVING 새 링크 +0')).toBeInTheDocument()
    expect(
      chips.getByText('결과는 이 화면에만 · 새로 고치면 사라짐'),
    ).toBeInTheDocument()
    expect(screen.getByRole('button', { name: '다시 업데이트' })).toBeEnabled()
    await waitFor(() => expect(targetRequests()).toHaveLength(2))
  })

  it('케이스 172 — 끝난 뒤 다른 메뉴에 갔다 오면 결과 없이 대기이고 브라우저 저장소에 쓰지 않는다', async () => {
    const setItem = vi.spyOn(Storage.prototype, 'setItem')
    const { user } = await renderRefresh()
    await waitForReady()

    await user.click(screen.getByRole('button', { name: '업데이트' }))
    await waitFor(() => expect(screen.getByText('끝남')).toBeInTheDocument())

    const sidebar = screen.getByRole('navigation', { name: '어드민 전역 메뉴' })
    await user.click(
      within(sidebar).getByRole('link', { name: /^같이보기 작품/ }),
    )
    await screen.findByRole('heading', { level: 1, name: '같이보기 작품' })
    await user.click(within(sidebar).getByRole('link', { name: /^정기 갱신/ }))
    await screen.findByRole('heading', { level: 1, name: '정기 갱신' })

    await waitFor(() => expect(resultOf(FRIEREN)).toHaveTextContent('대기'))
    expect(resultOf(YAKUSA)).toHaveTextContent('대기')
    expect(screen.getByText('실행 전')).toBeInTheDocument()
    expect(setItem).not.toHaveBeenCalled()
  })
})

describe('확장·대상 없음·빼기', () => {
  it.each([
    [
      '응답 없음',
      'missing' as const,
      '확장 응답 없음',
      // 두 OTT를 나열한다(SPEC-FDH-409-admin §3.11, SD-29).
      '넷플릭스·TVING·쿠팡플레이를 읽으려면 어드민 확장이 필요해요',
    ],
    [
      '업데이트 필요',
      // 규약 3(SPEC-FDH-409-admin W22) — 규약 2 확장은 「업데이트 필요」다.
      { protocol: 2 },
      '확장 업데이트 필요',
      '어드민 확장을 새 버전으로 다시 로드해 주세요',
    ],
    [
      '꺼짐',
      'disabled' as const,
      '확장 꺼짐',
      '확장이 꺼져 있어요. 툴바 아이콘에서 켜 주세요',
    ],
  ])(
    '케이스 173 — 확장 %s이면 칩·안내를 보이고 업데이트를 끄며, 다시 확인이 성공하면 켠다',
    async (_label, installation, chip, banner) => {
      fake.setInstallation(installation)
      const { user } = await renderRefresh()

      expect(
        await screen.findByText(chip, {}, { timeout: 3_000 }),
      ).toBeInTheDocument()
      expect(screen.getByText(banner)).toBeInTheDocument()
      expect(screen.getByText('확장 확인 필요')).toBeInTheDocument()
      expect(screen.getByRole('button', { name: '업데이트' })).toBeDisabled()

      fake.setInstallation('ready')
      await user.click(screen.getByRole('button', { name: '다시 확인' }))

      await waitForReady()
      expect(screen.queryByText(banner)).not.toBeInTheDocument()
      expect(screen.getByText('확장 연결됨 · v0.1.0')).toBeInTheDocument()
    },
  )

  it('케이스 174 — 대상이 없으면 빈 상태와 작품 목록으로 링크를 보이고 업데이트를 끈다', async () => {
    onlyTargets()
    await renderRefresh()

    expect(
      await screen.findByText('정기 갱신으로 체크한 작품이 없습니다'),
    ).toBeInTheDocument()
    expect(
      screen.getByText('작품 목록의 「정기 갱신」 칸을 켜면 여기에 모입니다.'),
    ).toBeInTheDocument()
    expect(screen.getByRole('link', { name: '작품 목록으로' })).toHaveAttribute(
      'href',
      '/cowatch/titles?page=1',
    )
    expect(screen.getByText('대상 없음')).toBeInTheDocument()
    expect(screen.getByText('대상 0작품')).toBeInTheDocument()
    expect(screen.getByRole('button', { name: '업데이트' })).toBeDisabled()
  })

  it('케이스 175 — 실행 전 빼기는 {autoRefresh: false}를 보내고 행을 빼며, 도는 중에는 빼기를 끈다', async () => {
    const { user } = await renderRefresh()
    await waitForReady()

    await user.click(screen.getByRole('button', { name: '장송의 프리렌 빼기' }))

    await waitFor(() => expect(rowNames()).toStrictEqual([YAKUSA]))
    const writes = recorder.to('/auto-refresh', 'PUT')
    expect(writes).toHaveLength(1)
    expect(writes[0].url.pathname).toBe('/v1/cowatch-titles/12/auto-refresh')
    expect(writes[0].body).toStrictEqual({ autoRefresh: false })
    expect(screen.getByText(/^대상 1작품 · /)).toBeInTheDocument()

    attachYakusa()
    fake.hold('collect')
    await screen.findByText('대상 1작품 · 넷플릭스 작품 0개 · TVING 작품 0개')
    server.use(
      http.post('*/v1/cowatch-titles/15/tmdb-refresh', () =>
        HttpResponse.json({
          result: cowatchTitleMockResponse(15),
          summary: { added: [], tmdbMissing: [], returned: [] },
        }),
      ),
    )
    await user.click(screen.getByRole('button', { name: '업데이트' }))
    await waitFor(() => expect(fake.jobsOf('collect')).toHaveLength(1))
    expect(
      screen.getByRole('button', { name: '약사의 혼잣말 빼기' }),
    ).toBeDisabled()
    fake.jobsOf('collect')[0].replyDefault()
    await waitFor(() => expect(screen.getByText('끝남')).toBeInTheDocument())
    expect(
      screen.getByRole('button', { name: '약사의 혼잣말 빼기' }),
    ).toBeEnabled()
  })
})

describe('TVING (SPEC-FDH-409-admin W14~W16·W30)', () => {
  const JUJUTSU = '주술회전'

  /** 주술회전(17)만 대상 — 넷플릭스 1기 24화, TVING 셋, 시부야 사변 마지막 화(4174)만 TVING이 빈다. */
  function jujutsuOnly() {
    addTvingSceneMock()
    attachTvingSceneMock()
    onlyTargets()
    patchCowatchTitleMock(17, (title) => {
      title.autoRefresh = true
      for (const episode of title.episodes) {
        if (episode.cowatchEpisodeId === 4174) episode.tving = null
      }
    })
  }

  function postOrder() {
    return recorder.requests
      .filter((request) => request.method === 'POST')
      .map((request) => request.url.pathname.split('/').at(-1))
  }

  function tvingCollectIds() {
    return fake
      .jobsOf('tving-collect')
      .map((job) =>
        job.request.type === 'tving-collect' ? job.request.tvingTitleId : '',
      )
  }

  it('W14 — 두 OTT가 붙은 작품은 TMDB → 넷플릭스 → TVING 차례이고 칩은 「넷플릭스 새 링크 0 · TVING 새 링크 1」이다', async () => {
    jujutsuOnly()
    const { user } = await renderRefresh()
    await waitForReady()

    await user.click(screen.getByRole('button', { name: '업데이트' }))

    await waitFor(() => expect(screen.getByText('끝남')).toBeInTheDocument())
    expect(postOrder()).toStrictEqual([
      'tmdb-refresh',
      'netflix-refresh',
      'tving-refresh',
    ])
    expect(collectIds()).toStrictEqual([81234500])
    expect(tvingCollectIds()).toStrictEqual([
      'P001336142',
      'P001733984',
      'P001743574',
    ])
    const cell = within(resultOf(JUJUTSU))
    expect(cell.getByText('완료')).toBeInTheDocument()
    expect(cell.getByText('넷플릭스 새 링크 0')).toBeInTheDocument()
    expect(cell.getByText('TVING 새 링크 1')).toBeInTheDocument()
    expect(within(rowOf(JUJUTSU)).getAllByRole('cell')[0]).toHaveTextContent(
      /넷플릭스 1 · TVING 3 · 공개 중 · 마지막 수집 /,
    )
  })

  it('W15 — 넷플릭스 collect가 netflix-changed면 보고하고 TVING은 이어 가 「넷플릭스 실패 · TVING 새 링크 1」, 행은 실패다', async () => {
    jujutsuOnly()
    fake.on('collect', (job) =>
      job.send({
        type: 'failed',
        code: 'netflix-changed',
        netflixTitleId: 81234500,
      }),
    )
    const { user } = await renderRefresh()
    await waitForReady()

    await user.click(screen.getByRole('button', { name: '업데이트' }))

    await waitFor(() => expect(screen.getByText('끝남')).toBeInTheDocument())
    expect(postOrder()).toStrictEqual([
      'tmdb-refresh',
      'netflix-refresh-failures',
      'tving-refresh',
    ])
    const cell = within(resultOf(JUJUTSU))
    expect(cell.getByText('실패')).toBeInTheDocument()
    expect(cell.getByText('넷플릭스 실패')).toBeInTheDocument()
    expect(cell.getByText('TVING 새 링크 1')).toBeInTheDocument()
    expect(
      cell.getByText(
        '넷플릭스 수집 실패: 페이지 구조 변경 · 기존 링크는 그대로',
      ),
    ).toBeInTheDocument()
  })

  it('W15 — 확장이 꺼지면 넷플릭스·TVING 둘 다 멈추고 확장 안내를 보인다', async () => {
    jujutsuOnly()
    fake.on('collect', (job) =>
      job.send({
        type: 'failed',
        code: 'extension-disabled',
        netflixTitleId: 81234500,
      }),
    )
    const { user } = await renderRefresh()
    await waitForReady()

    await user.click(screen.getByRole('button', { name: '업데이트' }))

    await waitFor(() => expect(screen.getByText('멈춤')).toBeInTheDocument())
    expect(fake.jobsOf('tving-collect')).toHaveLength(0)
    expect(recorder.to('/tving-refresh', 'POST')).toHaveLength(0)
    expect(
      screen.getAllByText('확장이 꺼져 있어요. 툴바 아이콘에서 켜 주세요')
        .length,
    ).toBeGreaterThan(0)
  })

  it('W30 — TVING 영화 링크가 있는 영화는 TMDB만 다시 받고 TVING 다시 수집(tving-collect·T4·T5)을 건너뛴다', async () => {
    attachTvingMovieMock(40, 'M000369589')
    onlyTargets(40)
    const { user } = await renderRefresh()
    await waitForReady()

    await user.click(screen.getByRole('button', { name: '업데이트' }))

    await waitFor(() => expect(screen.getByText('끝남')).toBeInTheDocument())
    expect(
      recorder.requests
        .filter((request) => request.method === 'POST')
        .map((request) => request.url.pathname.split('/').at(-1)),
    ).toStrictEqual(['tmdb-refresh'])
    expect(fake.jobsOf('tving-collect')).toHaveLength(0)
    expect(recorder.to('/tving-refresh', 'POST')).toHaveLength(0)
    expect(recorder.to('/tving-refresh-failures', 'POST')).toHaveLength(0)
    expect(within(board()).queryByText(/^TVING 실패/)).toBeNull()
  })

  it('W16 — 머리는 「대상 3작품 · 넷플릭스 작품 2개 · TVING 작품 4개」다', async () => {
    addTvingSceneMock()
    attachTvingSceneMock([
      ['P001336142', 4127],
      ['P001733984', 4152],
      ['P001743574', null],
      ['P001781419', null],
    ])
    onlyTargets(12, 15)
    patchCowatchTitleMock(17, (title) => {
      title.autoRefresh = true
    })
    await renderRefresh()

    expect(
      await screen.findByText(
        '대상 3작품 · 넷플릭스 작품 2개 · TVING 작품 4개',
      ),
    ).toBeInTheDocument()
  })
})
