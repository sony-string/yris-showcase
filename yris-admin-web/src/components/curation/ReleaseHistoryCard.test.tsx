import { afterEach, describe, expect, it } from 'vitest'
import { screen, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { http, HttpResponse } from 'msw'
import { resetCurationMocks } from '@/mocks/handlers'
import { server } from '@/mocks/server'
import { renderAppWithSession } from '@/test/test-utils'
import { formatTimestamp } from './messages'

/**
 * 게시 이력·구성 불러오기 (SPEC 케이스 21~26·23).
 *
 * 불러오기는 서버를 부르지 않는다 — 그때 구성을 보류로 되살리는 것까지가 이 조작이고,
 * 적용은 반영 버튼이 한다.
 */

function sectionFixture(
  sectionId: number,
  titleKo: string,
  publishedOrder: number | null,
) {
  return {
    sectionId,
    slug: `section-${sectionId}`,
    title: { ko: titleKo, en: null },
    subtitle: { ko: null, en: null },
    publishedOrder,
    updatedAt: '2026-08-12T19:58:00+09:00',
    items: [],
  }
}

const SECTIONS = [
  sectionFixture(41, '이번 주 신작 픽', 1),
  sectionFixture(7, '가을 신작 미리보기', 2),
  sectionFixture(12, '여름 명작선', null),
]

interface CompositionEntry {
  sectionId: number
  titleKo: string
  displayOrder: number
}

function releaseFixture(
  eventId: number,
  appliedAt: string,
  actorName: string,
  composition: CompositionEntry[],
) {
  return { eventId, appliedAt, actorName, composition }
}

const RELEASES = [
  releaseFixture(55, '2026-08-12T20:15:00+09:00', '김민우', [
    { sectionId: 7, titleKo: '가을 신작 미리보기', displayOrder: 1 },
    { sectionId: 41, titleKo: '이번 주 신작 픽', displayOrder: 2 },
  ]),
  releaseFixture(54, '2026-08-10T14:02:00+09:00', '송의현', [
    { sectionId: 41, titleKo: '이번 주 신작 픽', displayOrder: 1 },
    { sectionId: 99, titleKo: '여름 특집', displayOrder: 2 },
  ]),
  releaseFixture(53, '2026-08-08T11:30:00+09:00', '김민우', [
    { sectionId: 98, titleKo: '봄 신작선', displayOrder: 1 },
  ]),
]

function useFixtures(releases: unknown[] = RELEASES) {
  server.use(
    http.get('*/v1/curations', () => HttpResponse.json({ sections: SECTIONS })),
    http.get('*/v1/curation-releases', () =>
      HttpResponse.json({ items: releases }),
    ),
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

function historyCard() {
  return within(screen.getByRole('region', { name: '게시 이력' }))
}

function publishedRowNames() {
  return within(screen.getByRole('list', { name: '게시 구성 순서' }))
    .getAllByRole('button', { name: /순서 이동$/ })
    .map((handle) => handle.getAttribute('aria-label'))
}

afterEach(() => {
  resetCurationMocks()
})

describe('<ReleaseHistoryCard />', () => {
  it('반영 이벤트를 시간 역순으로 시각·행위자·구성 요약과 함께 나열한다', async () => {
    useFixtures()
    await openCurationPage()

    const rows = await historyCard().findAllByRole('listitem')
    expect(rows).toHaveLength(3)
    // 시각 문자열은 실행 시간대를 타므로 화면과 같은 포맷터로 기대값을 만든다.
    expect(rows[0]).toHaveTextContent(formatTimestamp(RELEASES[0].appliedAt))
    expect(rows[0]).toHaveTextContent('김민우')
    expect(rows[0]).toHaveTextContent('2개 섹션')
    expect(rows[0]).toHaveTextContent(
      '1. 가을 신작 미리보기 · 2. 이번 주 신작 픽',
    )
    expect(rows[1]).toHaveTextContent('송의현')
  })

  it('이력이 없으면 빈 상태 문구를 그린다', async () => {
    useFixtures([])
    await openCurationPage()

    expect(
      await historyCard().findByText('반영 이력이 없습니다'),
    ).toBeInTheDocument()
  })

  it('이력이 20건이면 그 위는 보이지 않는다는 상한을 안내한다', async () => {
    useFixtures(
      Array.from({ length: 20 }, (_, index) =>
        releaseFixture(
          index + 1,
          `2026-08-12T20:${String(index).padStart(2, '0')}:00+09:00`,
          '김민우',
          [{ sectionId: 41, titleKo: '이번 주 신작 픽', displayOrder: 1 }],
        ),
      ),
    )
    await openCurationPage()

    expect(
      await historyCard().findByText(/최근 20건까지 표시됩니다/),
    ).toBeInTheDocument()
  })

  it('게시 구성 패널 머리에 마지막 반영 시각과 행위자를 표시한다', async () => {
    useFixtures()
    await openCurationPage()

    expect(
      await screen.findByText(
        `마지막 반영 · 김민우 · ${formatTimestamp(RELEASES[0].appliedAt)}`,
      ),
    ).toBeInTheDocument()
  })

  it('이력 조회가 실패하면 마지막 반영 표시만 비고 반영 바는 그대로 선다', async () => {
    server.use(
      http.get('*/v1/curations', () =>
        HttpResponse.json({ sections: SECTIONS }),
      ),
      http.get(
        '*/v1/curation-releases',
        () => new HttpResponse(null, { status: 500 }),
      ),
    )
    await openCurationPage()

    await screen.findByRole('button', { name: '게시 이력 다시 시도' })
    expect(screen.queryByText(/마지막 반영/)).not.toBeInTheDocument()
    expect(
      within(screen.getByRole('region', { name: '게시 구성 반영' })).getByText(
        '현재 게시 구성 · 2개 섹션',
      ),
    ).toBeInTheDocument()
  })

  it('그때 구성을 불러오면 순서까지 보류 상태로 되살린다', async () => {
    useFixtures()
    const { user } = await openCurationPage()

    await user.click(
      await historyCard().findByRole('button', {
        name: `이 구성 불러오기 — ${formatTimestamp(RELEASES[0].appliedAt)}`,
      }),
    )

    expect(publishedRowNames()).toStrictEqual([
      '가을 신작 미리보기 순서 이동',
      '이번 주 신작 픽 순서 이동',
    ])
    expect(screen.getByRole('group', { name: '보류 변경' })).toHaveTextContent(
      '2',
    )
  })

  it('삭제된 섹션이 섞인 구성은 그 섹션을 빼고 무엇이 빠졌는지 그때 이름으로 안내한다', async () => {
    useFixtures()
    const { user } = await openCurationPage()

    await user.click(
      await historyCard().findByRole('button', {
        name: `이 구성 불러오기 — ${formatTimestamp(RELEASES[1].appliedAt)}`,
      }),
    )

    expect(
      screen.getByText('삭제된 섹션은 제외했습니다 — 여름 특집'),
    ).toBeInTheDocument()
    expect(publishedRowNames()).toStrictEqual(['이번 주 신작 픽 순서 이동'])
  })

  it('구성의 섹션이 모두 삭제됐으면 불러오기를 막고 사유를 안내한다', async () => {
    useFixtures()
    const { user } = await openCurationPage()

    await user.click(
      await historyCard().findByRole('button', {
        name: `이 구성 불러오기 — ${formatTimestamp(RELEASES[2].appliedAt)}`,
      }),
    )

    expect(
      screen.getByText('구성의 섹션이 모두 삭제되어 불러올 수 없습니다'),
    ).toBeInTheDocument()
    expect(publishedRowNames()).toStrictEqual([
      '이번 주 신작 픽 순서 이동',
      '가을 신작 미리보기 순서 이동',
    ])
  })
})
