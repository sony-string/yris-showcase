import { afterEach, describe, expect, it } from 'vitest'
import { screen, waitFor, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { http, HttpResponse } from 'msw'
import { resetCurationMocks } from '@/mocks/handlers'
import { server } from '@/mocks/server'
import { renderAppWithSession } from '@/test/test-utils'

/**
 * 메인 미리보기 — 3모드와 소비 규칙 재현 (SPEC 케이스 27~29).
 *
 * 숨김도 사실대로 그린다 — 닫힌 작품 카드가 빠지고, 그래서 빈 섹션은 통째로 사라진다.
 */

function itemFixture(animeId: number, displayTitle: string, isOpened: boolean) {
  return {
    animeId,
    displayTitle,
    coverUrl: null,
    genreCode: '액션',
    totalEpisodes: 12,
    isOpened,
    displayOrder: 1,
    recommendationReason: { ko: `${displayTitle} 추천 이유`, en: null },
  }
}

function sectionFixture(
  sectionId: number,
  titleKo: string,
  publishedOrder: number | null,
  items: ReturnType<typeof itemFixture>[],
) {
  return {
    sectionId,
    slug: `section-${sectionId}`,
    title: { ko: titleKo, en: null },
    subtitle: { ko: `${titleKo} 부제`, en: null },
    publishedOrder,
    updatedAt: '2026-08-12T19:58:00+09:00',
    items,
  }
}

const SECTIONS = [
  sectionFixture(41, '이번 주 신작 픽', 1, [
    itemFixture(23, '스파이 패밀리', true),
    itemFixture(77, '리코리스 리코일', true),
    itemFixture(55, '봇치 더 록!', false),
  ]),
  sectionFixture(7, '가을 신작 미리보기', 2, [
    itemFixture(99, '하이큐!!', true),
  ]),
  sectionFixture(12, '여름 명작선', null, [itemFixture(66, '바이올렛', false)]),
]

function useSections() {
  server.use(
    http.get('*/v1/curations', () => HttpResponse.json({ sections: SECTIONS })),
    http.get('*/v1/curation-releases', () => HttpResponse.json({ items: [] })),
  )
}

async function openCurationPage() {
  const user = userEvent.setup()
  const app = await renderAppWithSession({ initialPath: '/curation' })
  await screen.findByRole('heading', {
    level: 1,
    name: '메인화면 큐레이션 설정',
  })
  return { user, ...app }
}

function preview() {
  return within(screen.getByRole('region', { name: '메인 미리보기' }))
}

afterEach(() => {
  resetCurationMocks()
})

describe('<MainPreview />', () => {
  it('현재 게시 구성·선택 섹션·조립 중 구성 세 모드를 갈아 그린다', async () => {
    useSections()
    const { user } = await openCurationPage()

    expect(
      await preview().findByRole('region', { name: /이번 주 신작 픽/ }),
    ).toBeInTheDocument()

    await user.click(preview().getByRole('button', { name: '선택 섹션' }))
    expect(
      preview().getByText('섹션을 선택하면 그 섹션만 미리 봅니다'),
    ).toBeInTheDocument()

    await user.click(screen.getByRole('button', { name: '여름 명작선 편집' }))
    await user.click(preview().getByRole('button', { name: '조립 중 구성' }))

    await waitFor(() =>
      expect(
        preview().getByRole('region', { name: '이번 주 신작 픽 카드 줄' }),
      ).toBeInTheDocument(),
    )
    expect(
      preview().getByRole('region', { name: '가을 신작 미리보기 카드 줄' }),
    ).toBeInTheDocument()
  })

  it('섹션마다 카드를 한 줄로 늘어놓고 추천 이유를 카드에 싣는다', async () => {
    useSections()
    await openCurationPage()

    const first = within(
      await preview().findByRole('region', {
        name: '이번 주 신작 픽 카드 줄',
      }),
    )
    expect(first.getByText('스파이 패밀리')).toBeInTheDocument()
    expect(first.getByText('스파이 패밀리 추천 이유')).toBeInTheDocument()

    const second = within(
      preview().getByRole('region', { name: '가을 신작 미리보기 카드 줄' }),
    )
    expect(second.getByText('하이큐!!')).toBeInTheDocument()
  })

  it('닫힌 작품 카드는 빠지고, 카드가 모두 빠진 섹션은 통째로 숨는다', async () => {
    useSections()
    const { user } = await openCurationPage()

    expect(
      await preview().findByRole('region', { name: '이번 주 신작 픽 카드 줄' }),
    ).toBeInTheDocument()
    expect(preview().queryByText('봇치 더 록!')).not.toBeInTheDocument()

    await user.click(screen.getByRole('button', { name: '여름 명작선 편집' }))
    await user.click(preview().getByRole('button', { name: '선택 섹션' }))

    expect(
      await preview().findByText('메인에 나갈 섹션이 없습니다'),
    ).toBeInTheDocument()
    expect(preview().queryByText('바이올렛')).not.toBeInTheDocument()
  })

  it('선택 섹션 모드는 저장하지 않은 순서·추천 이유를 그대로 그린다', async () => {
    useSections()
    const { user } = await openCurationPage()

    await user.click(
      await screen.findByRole('button', { name: '이번 주 신작 픽 편집' }),
    )
    await user.click(preview().getByRole('button', { name: '선택 섹션' }))

    const rail = await preview().findByRole('region', {
      name: '이번 주 신작 픽 카드 줄',
    })
    const order = () => [
      rail.textContent?.indexOf('스파이 패밀리') ?? -1,
      rail.textContent?.indexOf('리코리스 리코일') ?? -1,
    ]
    expect(order()[0]).toBeLessThan(order()[1])

    await user.click(
      screen.getByRole('button', { name: '리코리스 리코일 순서 이동' }),
    )
    await user.keyboard('{ArrowUp}')
    await waitFor(() => expect(order()[1]).toBeLessThan(order()[0]))

    const reason = screen.getByRole('textbox', {
      name: '스파이 패밀리 추천 이유(한국어)',
    })
    await user.clear(reason)
    await user.type(reason, '저장 전에도 카드에 보인다')

    expect(
      within(rail).getByText('저장 전에도 카드에 보인다'),
    ).toBeInTheDocument()
  })

  it('조립 중 구성 모드도 편집 중 섹션의 저장 전 상태를 겹쳐 그린다', async () => {
    useSections()
    const { user } = await openCurationPage()

    await user.click(
      await screen.findByRole('button', { name: '이번 주 신작 픽 편집' }),
    )
    const reason = screen.getByRole('textbox', {
      name: '스파이 패밀리 추천 이유(한국어)',
    })
    await user.clear(reason)
    await user.type(reason, '조립 중 구성에도 보인다')

    await user.click(preview().getByRole('button', { name: '조립 중 구성' }))

    const rail = await preview().findByRole('region', {
      name: '이번 주 신작 픽 카드 줄',
    })
    expect(
      within(rail).getByText('조립 중 구성에도 보인다'),
    ).toBeInTheDocument()
    // 편집하지 않은 다른 섹션은 서버 값 그대로 함께 선다.
    expect(
      preview().getByRole('region', { name: '가을 신작 미리보기 카드 줄' }),
    ).toBeInTheDocument()
  })
})
