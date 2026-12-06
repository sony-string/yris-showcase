import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { screen, waitFor, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { http, HttpResponse } from 'msw'
import { server } from '@/mocks/server'
import {
  patchCowatchTitleMock,
  resetCowatchTitleMocks,
} from '@/mocks/cowatch-title-handlers'
import type { LinkSuggestionRow } from '@/schemas/cowatch-titles'
import {
  problem,
  recordCowatchRequests,
  renderTitle,
  stepLink,
} from './-cowatch-titles/test-support'

/** ③ 우리 회차 연결 (SPEC-FDH-230-web §4 케이스 80~93·95). */

const recorder = recordCowatchRequests()

beforeEach(() => {
  recorder.clear()
  resetCowatchTitleMocks()
})

afterEach(() => {
  vi.restoreAllMocks()
})

type User = ReturnType<typeof userEvent.setup>

/** 우리 작품 검색·머리 조회 — 대시보드 목에는 프리렌(3)이 없어 이 파일이 덮는다. */
function ourAnimeHandlers() {
  return [
    http.get('*/v1/anime/search', () =>
      HttpResponse.json({
        items: [{ animeId: 3, displayTitle: '장송의 프리렌', isOpened: true }],
      }),
    ),
    http.get('*/v1/anime/:animeId', ({ params }) =>
      HttpResponse.json({
        animeId: Number(params.animeId),
        titleKo: '장송의 프리렌',
        titleNative: null,
        titleRomaji: null,
        titleEnglish: null,
      }),
    ),
  ]
}

function row(absoluteNumber: number, patch: Partial<LinkSuggestionRow> = {}) {
  return {
    episodeId: 4102 + absoluteNumber,
    absoluteNumber,
    seasonNumber: absoluteNumber <= 28 ? 1 : 2,
    episodeNumber: absoluteNumber <= 28 ? absoluteNumber : absoluteNumber - 28,
    suggestedCowatchEpisodeId:
      absoluteNumber <= 38 ? 500 + absoluteNumber : null,
    currentCowatchEpisodeId: null,
    usedByCowatchTitleId: null,
    ...patch,
  }
}

function suggestionsWith(
  rows: LinkSuggestionRow[],
  registrationTmdbId: number | null = 209867,
) {
  return http.get('*/v1/cowatch-titles/:id/episode-link-suggestions', () =>
    HttpResponse.json({ anime: { animeId: 3, registrationTmdbId }, rows }),
  )
}

function unlinkFrieren() {
  patchCowatchTitleMock(12, (title) => {
    title.anime = null
    for (const episode of title.episodes) episode.episodeId = null
  })
}

async function renderStep3() {
  const rendered = await renderTitle(
    '/cowatch/titles/12?step=3',
    '장송의 프리렌',
  )
  return { ...rendered, user: userEvent.setup() }
}

async function pickFrieren(user: User) {
  await user.click(
    await screen.findByRole('button', { name: '장송의 프리렌 선택' }),
  )
  await screen.findByRole('table', { name: '우리 회차 연결 표' })
}

function select(absoluteNumber: number) {
  return screen.getByLabelText(`우리 ${absoluteNumber}화 같이보기 회차`)
}

async function page2(user: User) {
  await user.click(screen.getByRole('button', { name: '2페이지' }))
}

describe('연결안', () => {
  it('케이스 80 — 우리 작품을 고르면 animeId로 연결안을 받아 38줄을 제안한다', async () => {
    unlinkFrieren()
    server.use(...ourAnimeHandlers())
    const { user } = await renderStep3()

    expect(screen.getByLabelText('우리 작품 검색')).toHaveValue('장송의 프리렌')
    await pickFrieren(user)

    const request = recorder.to('/episode-link-suggestions').at(-1)
    expect(request?.url.searchParams.get('animeId')).toBe('3')
    expect(screen.getByText('자동 매칭 38')).toBeInTheDocument()
    expect(select(1)).toHaveValue('501')
  })

  it('케이스 81 — 우리 회차가 40이면 남는 두 줄은 매칭 안 됨이다', async () => {
    unlinkFrieren()
    server.use(
      ...ourAnimeHandlers(),
      suggestionsWith(Array.from({ length: 40 }, (_, index) => row(index + 1))),
    )
    const { user } = await renderStep3()
    await pickFrieren(user)

    expect(screen.getByText('매칭 안 됨 2')).toBeInTheDocument()
    await page2(user)
    expect(select(39)).toHaveValue('')
    expect(select(40)).toHaveValue('')
  })

  it('케이스 82 — 우리 회차가 36이면 표 아래에 남는 같이보기 회차 구간을 보인다', async () => {
    unlinkFrieren()
    server.use(
      ...ourAnimeHandlers(),
      suggestionsWith(Array.from({ length: 36 }, (_, index) => row(index + 1))),
    )
    const { user } = await renderStep3()
    await pickFrieren(user)

    expect(
      screen.getByText('어느 줄도 고르지 않은 같이보기 회차 37~38화'),
    ).toBeInTheDocument()
  })

  it('케이스 86 — 등록 TMDB가 작품 TMDB와 다르면 경고하고 저장은 된다', async () => {
    server.use(
      ...ourAnimeHandlers(),
      suggestionsWith(
        Array.from({ length: 38 }, (_, index) =>
          row(index + 1, { currentCowatchEpisodeId: 501 + index }),
        ),
        999,
      ),
    )
    const { user } = await renderStep3()

    expect(
      await screen.findByText('작품 등록의 TMDB 999와 다르다. 저장은 된다'),
    ).toBeInTheDocument()
    await user.click(screen.getByRole('button', { name: '연결 저장' }))
    await waitFor(() =>
      expect(recorder.to('/episode-links', 'PUT')).toHaveLength(1),
    )
  })

  it('케이스 87 — 우리 회차가 없으면 안내하고 빈 links로 저장한다', async () => {
    server.use(...ourAnimeHandlers(), suggestionsWith([]))
    const { user } = await renderStep3()

    expect(
      await screen.findByText(
        '이 우리 작품에는 연동할 회차가 없다. 공개와 같이보기 조회는 그대로다',
      ),
    ).toBeInTheDocument()
    await user.click(screen.getByRole('button', { name: '연결 저장' }))

    await waitFor(() =>
      expect(recorder.to('/episode-links', 'PUT')).toHaveLength(1),
    )
    expect(recorder.to('/episode-links', 'PUT')[0].body).toStrictEqual({
      animeId: 3,
      links: [],
    })
  })

  it('케이스 88 — 다른 같이보기 작품이 쓴 줄은 고르지 못하고 그 작품을 알리며 29줄부터 제안한다', async () => {
    unlinkFrieren()
    server.use(
      ...ourAnimeHandlers(),
      suggestionsWith(
        Array.from({ length: 38 }, (_, index) =>
          index < 28
            ? row(index + 1, {
                suggestedCowatchEpisodeId: null,
                usedByCowatchTitleId: 7,
              })
            : row(index + 1, { suggestedCowatchEpisodeId: 473 + index }),
        ),
      ),
    )
    const { user } = await renderStep3()
    await pickFrieren(user)

    expect(select(1)).toBeDisabled()
    expect(
      screen.getAllByRole('link', { name: '같이보기 작품 7이 씀' })[0],
    ).toHaveAttribute('href', '/cowatch/titles/7?step=3')
    await page2(user)
    expect(select(29)).toHaveValue('501')
  })

  it('케이스 93 — 저장된 우리 회차가 연결안에 없으면 가리키는 회차가 없다고 안내한다', async () => {
    server.use(
      ...ourAnimeHandlers(),
      suggestionsWith(
        Array.from({ length: 38 }, (_, index) =>
          row(index + 1, { currentCowatchEpisodeId: 501 + index }),
        ).filter((candidate) => candidate.episodeId !== 4127),
      ),
    )
    await renderStep3()

    expect(
      await screen.findByText(
        '우리 회차가 바뀌어 연결 1개가 가리키는 회차가 없다. 다시 이어 저장한다',
      ),
    ).toBeInTheDocument()
  })

  it('케이스 95 — 연결이 저장된 작품은 저장된 연결로 찬 표와 우리 작품 이름을 보이고 바뀐 것이 없다', async () => {
    server.use(...ourAnimeHandlers())
    const confirmSpy = vi.spyOn(window, 'confirm')
    const { user, router } = await renderStep3()

    const picked = await screen.findByRole('group', { name: '고른 우리 작품' })
    expect(await within(picked).findByText('장송의 프리렌')).toBeInTheDocument()
    expect(within(picked).getByText('anime_id 3')).toBeInTheDocument()
    await screen.findByRole('table', { name: '우리 회차 연결 표' })
    expect(select(1)).toHaveValue('501')
    expect(screen.getByText('자동 매칭 38')).toBeInTheDocument()

    await user.click(stepLink(/④ 검토·공개/))
    await waitFor(() =>
      expect(router.state.location.search).toEqual({ step: 4 }),
    )
    expect(confirmSpy).not.toHaveBeenCalled()
  })
})

describe('저장', () => {
  it('케이스 83 — 한 줄을 고쳐 저장하면 그 값을 보내고 저장 뒤 그 줄은 직접 지정이며 연결안을 다시 받는다', async () => {
    const { user } = await renderStep3()
    await screen.findByRole('table', { name: '우리 회차 연결 표' })
    await page2(user)
    const before = recorder.to('/episode-link-suggestions').length

    await user.selectOptions(select(29), '530')
    await user.selectOptions(select(30), '529')
    await user.click(screen.getByRole('button', { name: '연결 저장' }))

    await waitFor(() =>
      expect(recorder.to('/episode-links', 'PUT')).toHaveLength(1),
    )
    const body = recorder.to('/episode-links', 'PUT')[0].body as {
      links: { cowatchEpisodeId: number; episodeId: number }[]
    }
    expect(body.links).toContainEqual({
      cowatchEpisodeId: 530,
      episodeId: 4131,
    })
    expect(body.links).toContainEqual({
      cowatchEpisodeId: 529,
      episodeId: 4132,
    })
    await waitFor(() =>
      expect(recorder.to('/episode-link-suggestions')).toHaveLength(before + 1),
    )
    await waitFor(() =>
      expect(screen.getByText('직접 지정 2')).toBeInTheDocument(),
    )
    expect(select(29)).toHaveValue('530')
  })

  it('케이스 84 — 같은 같이보기 회차가 두 줄이면 두 줄을 표시하고 저장을 끈다', async () => {
    const user = userEvent.setup()
    await renderStep3()
    await screen.findByRole('table', { name: '우리 회차 연결 표' })

    await user.selectOptions(select(1), '502')

    expect(screen.getAllByText('중복')).toHaveLength(2)
    expect(screen.getByRole('button', { name: '연결 저장' })).toBeDisabled()
    expect(recorder.to('/episode-links', 'PUT')).toHaveLength(0)
  })

  it('케이스 85 — 서버가 409 episode-link-conflict면 문구를 보이고 연결안을 다시 받는다', async () => {
    server.use(
      http.put('*/v1/cowatch-titles/:id/episode-links', () =>
        problem(409, 'episode-link-conflict'),
      ),
    )
    const { user } = await renderStep3()
    await screen.findByRole('table', { name: '우리 회차 연결 표' })
    const before = recorder.to('/episode-link-suggestions').length

    await user.click(screen.getByRole('button', { name: '연결 저장' }))

    expect(
      await screen.findByText(
        '같은 같이보기 회차가 두 줄에 있거나 다른 같이보기 작품이 쓴 우리 회차다',
      ),
    ).toBeInTheDocument()
    await waitFor(() =>
      expect(recorder.to('/episode-link-suggestions')).toHaveLength(before + 1),
    )
  })

  it.each([
    [404, 'anime-not-found', '우리 작품을 찾을 수 없다. 다시 고른다'],
    [400, 'invalid-request', '우리 회차가 없거나 다른 우리 작품의 회차다'],
  ])(
    '케이스 92 — 연결 저장이 %s %s면 문구를 보이고 연결안을 다시 받는다',
    async (status, slug, message) => {
      server.use(
        http.put('*/v1/cowatch-titles/:id/episode-links', () =>
          problem(status, slug),
        ),
      )
      const { user } = await renderStep3()
      await screen.findByRole('table', { name: '우리 회차 연결 표' })
      const before = recorder.to('/episode-link-suggestions').length

      await user.click(screen.getByRole('button', { name: '연결 저장' }))

      expect(await screen.findByText(message)).toBeInTheDocument()
      await waitFor(() =>
        expect(recorder.to('/episode-link-suggestions')).toHaveLength(
          before + 1,
        ),
      )
    },
  )

  it('케이스 91 — 연결 끊기를 확인하면 빈 연결을 보내고 미연결이 된다', async () => {
    const { user } = await renderStep3()
    await screen.findByRole('table', { name: '우리 회차 연결 표' })

    await user.click(screen.getByRole('button', { name: '연결 끊기' }))
    const dialog = await screen.findByRole('dialog')
    expect(
      within(dialog).getByText('이 작품의 우리 작품·회차 연결을 모두 풀까요?'),
    ).toBeInTheDocument()
    await user.click(within(dialog).getByRole('button', { name: '확인' }))

    // 미연결이면 우리 작품 고르기(시안 230.3A)로 돌아간다.
    expect(await screen.findByLabelText('우리 작품 검색')).toBeInTheDocument()
    expect(recorder.to('/episode-links', 'PUT')[0].body).toStrictEqual({
      animeId: null,
      links: [],
    })
    await waitFor(() =>
      expect(stepLink(/③ 우리 회차 연결/)).toHaveAccessibleName(/미연결$/),
    )
  })
})

describe('떠날 때 확인', () => {
  it('케이스 89 — 고친 뒤 스테퍼 ④로 가면 묻고, 머무르면 고친 값이 남고, 나가면 옮긴다', async () => {
    const confirmSpy = vi.spyOn(window, 'confirm').mockReturnValue(false)
    const { user, router } = await renderStep3()
    await screen.findByRole('table', { name: '우리 회차 연결 표' })

    await user.selectOptions(select(1), '')
    await user.click(stepLink(/④ 검토·공개/))

    expect(confirmSpy).toHaveBeenCalledWith(
      '저장하지 않은 연결 변경이 있다. 떠나면 사라진다. 나갈까?',
    )
    expect(router.state.location.search).toEqual({ step: 3 })
    expect(select(1)).toHaveValue('')

    confirmSpy.mockReturnValue(true)
    await user.click(
      within(
        screen.getByRole('navigation', { name: '어드민 전역 메뉴' }),
      ).getByRole('link', { name: /^같이보기 작품/ }),
    )
    await waitFor(() =>
      expect(router.state.location.pathname).toBe('/cowatch/titles'),
    )
  })

  it('케이스 90 — 저장 뒤·안 고치고·고쳤다 되돌린 뒤의 이동은 묻지 않는다', async () => {
    const confirmSpy = vi.spyOn(window, 'confirm').mockReturnValue(false)
    const { user, router } = await renderStep3()
    await screen.findByRole('table', { name: '우리 회차 연결 표' })

    // 고쳤다 되돌림
    await user.selectOptions(select(1), '')
    await user.selectOptions(select(1), '501')
    await user.click(stepLink(/② 넷플릭스 링크/))
    await waitFor(() =>
      expect(router.state.location.search).toEqual({ step: 2 }),
    )

    // 안 고치고
    await user.click(stepLink(/③ 우리 회차 연결/))
    await screen.findByRole('table', { name: '우리 회차 연결 표' })
    await user.click(stepLink(/④ 검토·공개/))
    await waitFor(() =>
      expect(router.state.location.search).toEqual({ step: 4 }),
    )

    // 저장 뒤
    await user.click(stepLink(/③ 우리 회차 연결/))
    await screen.findByRole('table', { name: '우리 회차 연결 표' })
    await user.selectOptions(select(2), '')
    await user.click(screen.getByRole('button', { name: '연결 저장' }))
    await waitFor(() =>
      expect(recorder.to('/episode-links', 'PUT')).toHaveLength(1),
    )
    // 저장이 끝나 초안이 다시 받은 연결안으로 새로 설 때까지 기다린다.
    await waitFor(() =>
      expect(screen.getByRole('button', { name: '연결 저장' })).toBeEnabled(),
    )
    await user.click(stepLink(/④ 검토·공개/))
    await waitFor(() =>
      expect(router.state.location.search).toEqual({ step: 4 }),
    )

    expect(confirmSpy).not.toHaveBeenCalled()
  })
})
