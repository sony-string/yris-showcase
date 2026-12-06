import { describe, expect, it } from 'vitest'
import { screen, within } from '@testing-library/react'
import { http, HttpResponse } from 'msw'
import { server } from '@/mocks/server'
import { renderAppWithSession } from '@/test/test-utils'
import type { AnimeRegistration } from '@/schemas/anime-overview'

/** 등록 설정 카드 — 읽기 전용 표시·시즌별 AniList 다건·철회 상태 (SPEC 케이스 22). */

const registrationArea = () => screen.getByRole('region', { name: '등록 설정' })

function registrationResponse(overrides: Partial<AnimeRegistration> = {}) {
  const body: AnimeRegistration = {
    wikiEntrypoint: 'https://namu.wiki/w/스파이 패밀리',
    sourceToggles: { subs: true, anilistImage: true },
    anilistMediaIds: [
      { season: 1, mediaId: 153800 },
      { season: 2, mediaId: 167223 },
    ],
    tmdbSeriesId: 209867,
    blockSelection: ['summary', 'relationship'],
    musicSource: 'youtube',
    withdrawnAt: null,
    withdrawnBy: null,
    ...overrides,
  }
  return http.get('*/v1/anime/:animeId/registration', () =>
    HttpResponse.json(body),
  )
}

describe('<RegistrationCard />', () => {
  it('AniList 매핑을 시즌별로 한 행씩 그린다', async () => {
    server.use(registrationResponse())

    await renderAppWithSession({ initialPath: '/anime/23' })

    expect(await screen.findByText('시즌 1 — 153800')).toBeInTheDocument()
    expect(screen.getByText('시즌 2 — 167223')).toBeInTheDocument()
  })

  it('한 시즌에 AniList 항목이 여럿이면 한 행에 모아 그린다', async () => {
    server.use(
      registrationResponse({
        anilistMediaIds: [
          { season: 3, mediaId: 99147 },
          { season: 3, mediaId: 104578 },
        ],
      }),
    )

    await renderAppWithSession({ initialPath: '/anime/23' })

    expect(
      await screen.findByText('시즌 3 — 99147, 104578'),
    ).toBeInTheDocument()
  })

  it('AniList 매핑이 없으면 미등록으로 그린다', async () => {
    server.use(registrationResponse({ anilistMediaIds: null }))

    await renderAppWithSession({ initialPath: '/anime/23' })

    expect(
      await screen.findByRole('region', { name: '등록 설정' }),
    ).toHaveTextContent('미등록')
    expect(screen.queryByText(/^시즌 /)).not.toBeInTheDocument()
  })

  it('위키 진입점·외부 식별자·어댑터 상태를 읽기 전용으로 그린다', async () => {
    server.use(
      registrationResponse({
        sourceToggles: { subs: true, anilistImage: false },
      }),
    )

    await renderAppWithSession({ initialPath: '/anime/23' })

    expect(
      await within(
        await screen.findByRole('region', { name: '등록 설정' }),
      ).findByRole('link', { name: 'namu.wiki/w/스파이 패밀리' }),
    ).toHaveAttribute('href', 'https://namu.wiki/w/스파이 패밀리')
    expect(registrationArea()).toHaveTextContent('209867')
    expect(registrationArea()).toHaveTextContent(
      '자막 원천 켜짐 · AniList 이미지 꺼짐',
    )
  })

  it('철회된 작품은 철회자와 시각을 함께 그린다', async () => {
    server.use(
      registrationResponse({
        withdrawnAt: '2026-08-02T09:15:00Z',
        withdrawnBy: 'admin@yris.live',
      }),
    )

    await renderAppWithSession({ initialPath: '/anime/23' })

    expect(
      await screen.findByRole('region', { name: '등록 설정' }),
    ).toHaveTextContent(/철회됨 · admin@yris\.live · 2026-08-0[23]/)
  })

  /** 케이스 13(SPEC-FDH-135-plot-basis-ui) — 줄거리 원천은 회차 원천 조회에서 읽는다(D-13). */
  it.each([
    [true, '위키 + 자막 보충'],
    [false, '위키만'],
  ])(
    '자막 보충 %s이면 줄거리 원천 칸에 「%s」를 그린다',
    async (useSubtitle, expected) => {
      server.use(
        registrationResponse(),
        http.get('*/v1/anime/:animeId/plot-basis', () =>
          HttpResponse.json({
            useSubtitle,
            subtitleBasis: { ordinals: [], fromOrdinal: null },
            episodes: [],
          }),
        ),
      )

      await renderAppWithSession({ initialPath: '/anime/23' })

      const cell = await within(
        await screen.findByRole('region', { name: '등록 설정' }),
      ).findByText(expected)
      expect(cell.closest('div')).toHaveTextContent(`줄거리 원천${expected}`)
    },
  )

  it('회차 원천 조회만 실패하면 줄거리 원천 칸만 불러오지 못함이다', async () => {
    server.use(
      registrationResponse(),
      http.get(
        '*/v1/anime/:animeId/plot-basis',
        () => new HttpResponse(null, { status: 500 }),
      ),
    )

    await renderAppWithSession({ initialPath: '/anime/23' })

    expect(
      await within(
        await screen.findByRole('region', { name: '등록 설정' }),
      ).findByText('불러오지 못함'),
    ).toBeInTheDocument()
    expect(registrationArea()).toHaveTextContent('209867')
  })

  it('등록 설정 조회만 실패하면 그 영역만 오류·재시도로 바뀐다', async () => {
    server.use(
      http.get(
        '*/v1/anime/:animeId/registration',
        () => new HttpResponse(null, { status: 500 }),
      ),
    )

    await renderAppWithSession({ initialPath: '/anime/23' })

    expect(
      await screen.findByRole('region', { name: '등록 설정' }),
    ).toHaveTextContent('불러오지 못했습니다')
    expect(
      await screen.findByRole('region', { name: '작품 요약' }),
    ).toHaveTextContent('스파이 패밀리')
  })
})
