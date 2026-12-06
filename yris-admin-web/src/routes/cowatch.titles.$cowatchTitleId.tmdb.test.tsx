import { beforeEach, describe, expect, it } from 'vitest'
import { screen, waitFor, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { http, HttpResponse } from 'msw'
import { server } from '@/mocks/server'
import {
  cowatchTitleMockResponse,
  patchCowatchTitleMock,
  resetCowatchTitleMocks,
} from '@/mocks/cowatch-title-handlers'
import {
  problem,
  recordCowatchRequests,
  renderTitle,
  rowByNumber,
} from './-cowatch-titles/test-support'

/** ① TMDB 회차 — 러닝타임 고치기·TMDB 다시 받기 (SPEC-FDH-230-web §4 케이스 43~50). */

const recorder = recordCowatchRequests()

beforeEach(() => {
  recorder.clear()
  resetCowatchTitleMocks()
})

function table() {
  return screen.getByRole('table', { name: 'TMDB 회차 표' })
}

async function renderStep1() {
  const rendered = await renderTitle(
    '/cowatch/titles/12?step=1',
    '장송의 프리렌',
  )
  return { ...rendered, user: userEvent.setup() }
}

async function saveRuntime(
  user: ReturnType<typeof userEvent.setup>,
  number: number,
  value: string,
) {
  const input = screen.getByLabelText(`${number}화 저장값(초)`)
  await user.clear(input)
  if (value !== '') await user.type(input, value)
  await user.click(
    screen.getByRole('button', { name: `${number}화 러닝타임 저장` }),
  )
}

describe('러닝타임', () => {
  it('케이스 43 — 1화를 1,700으로 고쳐 저장하면 그 값을 보내고 수동이 된다', async () => {
    const { user } = await renderStep1()

    await saveRuntime(user, 1, '1700')

    await waitFor(() => expect(recorder.to('/runtime', 'PUT')).toHaveLength(1))
    expect(recorder.to('/runtime', 'PUT')[0].body).toStrictEqual({
      runtimeSec: 1700,
    })
    expect(
      await within(rowByNumber(table(), 1)).findByText('수동'),
    ).toBeInTheDocument()
  })

  it('케이스 44 — 수동 1화 입력을 비우고 저장하면 null을 보내고 TMDB 값으로 돌아간다', async () => {
    patchCowatchTitleMock(12, (title) => {
      title.episodes[0].runtimeSec = 1700
      title.episodes[0].runtimeSource = 'MANUAL'
    })
    const { user } = await renderStep1()

    await saveRuntime(user, 1, '')

    await waitFor(() => expect(recorder.to('/runtime', 'PUT')).toHaveLength(1))
    expect(recorder.to('/runtime', 'PUT')[0].body).toStrictEqual({
      runtimeSec: null,
    })
    const row = rowByNumber(table(), 1)
    expect(await within(row).findByText('TMDB +2분')).toBeInTheDocument()
    expect(within(row).getByLabelText('1화 저장값(초)')).toHaveValue('1680')
  })

  it.each(['0', '12.5', 'abc'])(
    '케이스 45 — 「%s」는 요청하지 않고 그 행에 형식 문구를 보인다',
    async (value) => {
      const { user } = await renderStep1()

      await saveRuntime(user, 2, value)

      expect(
        within(table()).getByText('1 이상 정수(초)로 넣는다'),
      ).toBeInTheDocument()
      expect(recorder.to('/runtime', 'PUT')).toHaveLength(0)
    },
  )

  it('케이스 50 — 회차가 없어졌으면(404) 그 행에 문구를 보이고 작품을 다시 읽는다', async () => {
    server.use(
      http.put('*/v1/cowatch-titles/:id/episodes/:episodeId/runtime', () =>
        problem(404, 'cowatch-episode-not-found'),
      ),
    )
    const { user } = await renderStep1()
    const before = recorder.to('/v1/cowatch-titles/12').length

    await saveRuntime(user, 3, '1500')

    expect(
      await screen.findByText('이 회차를 찾을 수 없다. 화면을 새로 읽었다'),
    ).toBeInTheDocument()
    await waitFor(() =>
      expect(recorder.to('/v1/cowatch-titles/12')).toHaveLength(before + 1),
    )
  })
})

describe('TMDB 다시 받기', () => {
  it('케이스 47 — 새 39화를 더하고 빠진 3화를 표시하며 수동 값·링크는 그대로 두고 요약을 보인다', async () => {
    patchCowatchTitleMock(12, (title) => {
      title.episodes[0].runtimeSec = 1700
      title.episodes[0].runtimeSource = 'MANUAL'
    })
    server.use(
      http.post('*/v1/cowatch-titles/:id/tmdb-refresh', () => {
        const result = cowatchTitleMockResponse(12)
        result.episodes[2].tmdbMissing = true
        result.episodes.push({
          ...result.episodes[37],
          cowatchEpisodeId: 539,
          cumulativeNumber: 39,
          episodeNumber: 11,
          titleKo: '새 회차',
          netflixVideoId: null,
          netflixTitleId: null,
          linkSource: null,
          episodeId: null,
        })
        return HttpResponse.json({
          result,
          summary: { added: [39], tmdbMissing: [3], returned: [] },
        })
      }),
    )
    const { user } = await renderStep1()

    await user.click(screen.getByRole('button', { name: 'TMDB 다시 받기' }))

    expect(
      await screen.findByText('새 회차 39화 · TMDB에서 빠짐 3화 · 돌아옴 없음'),
    ).toBeInTheDocument()
    expect(
      within(rowByNumber(table(), 3)).getByText('TMDB에서 빠짐'),
    ).toBeInTheDocument()
    expect(
      within(rowByNumber(table(), 1)).getByText('수동'),
    ).toBeInTheDocument()
    await user.click(screen.getByRole('button', { name: '2페이지' }))
    expect(
      within(rowByNumber(table(), 39)).getByText('새 회차'),
    ).toBeInTheDocument()
  })

  it('케이스 48 — 다시 받기 응답의 작품명이 바뀌면 빵부스러기가 새 이름이다', async () => {
    server.use(
      http.post('*/v1/cowatch-titles/:id/tmdb-refresh', () => {
        const result = cowatchTitleMockResponse(12)
        result.titleKo = '장송의 프리렌 (개정)'
        return HttpResponse.json({
          result,
          summary: { added: [], tmdbMissing: [], returned: [] },
        })
      }),
    )
    const { user } = await renderStep1()

    await user.click(screen.getByRole('button', { name: 'TMDB 다시 받기' }))

    const crumbs = screen.getByRole('navigation', { name: '빵부스러기' })
    expect(
      await within(crumbs).findByText('장송의 프리렌 (개정)'),
    ).toBeInTheDocument()
  })

  it.each([
    [
      502,
      'tmdb-unavailable',
      'TMDB가 응답하지 않거나 TMDB에서 작품이 없어졌다',
    ],
    [504, 'collect-timeout', '제한 시간 안에 끝내지 못해 저장하지 않았다'],
  ])(
    '케이스 49 — 다시 받기가 %s %s면 문구를 보이고 작품을 다시 읽어 실패 배너를 그리며 회차는 그대로다',
    async (status, slug, message) => {
      server.use(
        http.post('*/v1/cowatch-titles/:id/tmdb-refresh', () => {
          // 서버는 실패를 작품에 남긴 뒤 오류로 응답한다(SD-8).
          patchCowatchTitleMock(12, (title) => {
            title.lastError = { stage: 'TMDB', code: slug, message: 'mock' }
          })
          return problem(status, slug)
        }),
      )
      const { user } = await renderStep1()

      await user.click(screen.getByRole('button', { name: 'TMDB 다시 받기' }))

      expect(
        await screen.findByText(message, { selector: '[role="alert"] > p' }),
      ).toBeInTheDocument()
      expect(
        await screen.findByText(
          new RegExp(`^마지막 수집 실패 · TMDB · ${message}`),
        ),
      ).toBeInTheDocument()
      expect(within(table()).getAllByRole('row')).toHaveLength(21)
    },
  )
})
