import { describe, expect, it } from 'vitest'
import { screen, within } from '@testing-library/react'
import { http, HttpResponse } from 'msw'
import { server } from '@/mocks/server'
import { renderAppWithSession } from '@/test/test-utils'
import type { AnimeJobProgress } from '@/schemas/anime-overview'

/** 히어로 — 표시명·진행·이력 건수·최근 실행 (SPEC 케이스 3·4·5). */

const heroArea = () => screen.getByRole('region', { name: '작품 요약' })

function progressResponse(overrides: Partial<AnimeJobProgress> = {}) {
  const body: AnimeJobProgress = {
    displayTitle: '스파이 패밀리',
    jobCount: 2,
    progressedThrough: 7,
    latestJob: {
      jobType: 'incremental',
      status: 'running',
      traceUrl: 'https://langfuse.example.com/project/yris/traces/job-23-42',
    },
    ...overrides,
  }
  return http.get('*/v1/anime/:animeId/progress', () => HttpResponse.json(body))
}

describe('<AnimeHero />', () => {
  it('표시명·진행 구간·이력 건수·최근 실행을 한 자리에 그린다', async () => {
    server.use(progressResponse())

    await renderAppWithSession({ initialPath: '/anime/23' })

    expect(
      await screen.findByRole('heading', { level: 1, name: '스파이 패밀리' }),
    ).toBeInTheDocument()
    expect(heroArea()).toHaveTextContent('진행 회차 총합 · 1–7화')
    expect(heroArea()).toHaveTextContent('실행 이력 2건')
    expect(heroArea()).toHaveTextContent('incremental')
    expect(within(heroArea()).getByText('실행 중')).toHaveAttribute(
      'data-variant',
      'info',
    )
    expect(
      within(heroArea()).getByRole('link', { name: '트레이스 열기' }),
    ).toHaveAttribute(
      'href',
      'https://langfuse.example.com/project/yris/traces/job-23-42',
    )
  })

  it('진행 총합이 없으면 온보딩 미완 안내를 대신 그린다', async () => {
    server.use(
      progressResponse({
        progressedThrough: null,
        jobCount: 0,
        latestJob: null,
      }),
    )

    await renderAppWithSession({ initialPath: '/anime/23' })

    expect(
      await screen.findByRole('region', { name: '작품 요약' }),
    ).toHaveTextContent('온보딩 미완 — 성공한 실행이 아직 없습니다')
    expect(heroArea()).not.toHaveTextContent('진행 회차 총합')
  })

  it('트레이스 링크가 없는 최근 실행에는 트레이스 버튼을 그리지 않는다', async () => {
    server.use(
      progressResponse({
        latestJob: {
          jobType: 'onboarding',
          status: 'succeeded',
          traceUrl: null,
        },
      }),
    )

    await renderAppWithSession({ initialPath: '/anime/23' })

    expect(
      await screen.findByRole('region', { name: '작품 요약' }),
    ).toHaveTextContent('onboarding')
    expect(
      within(heroArea()).queryByRole('link', { name: '트레이스 열기' }),
    ).not.toBeInTheDocument()
  })

  it('진행 조회만 실패하면 그 영역만 오류·재시도로 바뀐다', async () => {
    server.use(
      http.get(
        '*/v1/anime/:animeId/progress',
        () => new HttpResponse(null, { status: 500 }),
      ),
    )

    await renderAppWithSession({ initialPath: '/anime/23' })

    expect(
      await screen.findByRole('region', { name: '작품 요약' }),
    ).toHaveTextContent('불러오지 못했습니다')
    expect(
      await screen.findByRole('region', { name: '등록 설정' }),
    ).toBeInTheDocument()
  })
})

describe('<AnimeHero /> — 사실만 반영', () => {
  it('최근 실행이 사실만 반영이면 원래 유형 글과 이름을 함께 보인다', async () => {
    server.use(
      progressResponse({
        latestJob: { jobType: 'fact_apply', status: 'queued', traceUrl: null },
      }),
    )

    await renderAppWithSession({ initialPath: '/anime/23' })
    await screen.findByRole('heading', { level: 1, name: '스파이 패밀리' })

    expect(heroArea()).toHaveTextContent('fact_apply · 사실만 반영')
  })
})
