import { afterEach, describe, expect, it, vi } from 'vitest'
import { fireEvent, screen, waitFor, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { http, HttpResponse } from 'msw'
import { resetCurationMocks } from '@/mocks/handlers'
import { server } from '@/mocks/server'
import { renderAppWithSession } from '@/test/test-utils'

/**
 * 큐레이션 설정 — 목록·요약·보류 조립·반영 (SPEC 케이스 1~10·30).
 *
 * 조작은 전부 화면에서 한다. 보류가 서버로 새지 않는다는 사실은 "호출이 없었다"로만
 * 확인할 수 있어, 반영 요청을 세는 핸들러를 세우고 그 수를 본다.
 */

function sectionFixture(
  sectionId: number,
  titleKo: string,
  publishedOrder: number | null,
  updatedAt = '2026-08-12T19:58:00+09:00',
) {
  return {
    sectionId,
    slug: `section-${sectionId}`,
    title: { ko: titleKo, en: null },
    subtitle: { ko: null, en: null },
    publishedOrder,
    updatedAt,
    items: [
      {
        animeId: 23,
        displayTitle: '스파이 패밀리',
        coverUrl: null,
        genreCode: '코미디',
        totalEpisodes: 37,
        isOpened: true,
        displayOrder: 1,
        recommendationReason: { ko: '입문 추천', en: null },
      },
    ],
  }
}

const THREE_SECTIONS = [
  sectionFixture(41, '이번 주 신작 픽', 1),
  sectionFixture(7, '가을 신작 미리보기', 2),
  sectionFixture(12, '여름 명작선', null),
]

function releaseFixture(eventId: number, appliedAt: string) {
  return {
    eventId,
    appliedAt,
    actorName: '김민우',
    composition: [
      { sectionId: 41, titleKo: '이번 주 신작 픽', displayOrder: 1 },
    ],
  }
}

function useSections(sections: unknown[]) {
  server.use(http.get('*/v1/curations', () => HttpResponse.json({ sections })))
}

function useReleases(items: unknown[]) {
  server.use(
    http.get('*/v1/curation-releases', () => HttpResponse.json({ items })),
  )
}

/** 반영 요청이 실제로 나간 본문을 순서대로 모은다. */
function recordPublishRequests() {
  const bodies: { sectionIds: number[] }[] = []
  server.use(
    http.put('*/v1/curations/published-set', async ({ request }) => {
      bodies.push((await request.json()) as { sectionIds: number[] })
      return new HttpResponse(null, { status: 200 })
    }),
  )
  return bodies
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

function publishedRowNames() {
  return within(screen.getByRole('list', { name: '게시 구성 순서' }))
    .getAllByRole('button', { name: /순서 이동$/ })
    .map((handle) => handle.getAttribute('aria-label'))
}

async function stepRowByKeyboard(
  user: ReturnType<typeof userEvent.setup>,
  title: string,
  key: '{ArrowUp}' | '{ArrowDown}',
) {
  await user.click(screen.getByRole('button', { name: `${title} 순서 이동` }))
  await user.keyboard(key)
}

/** 끌기 사건에 실리는 화물칸 — jsdom에는 없어서 필요한 만큼만 세워 준다. */
function dataTransferStub() {
  return { effectAllowed: '', setData: vi.fn(), setDragImage: vi.fn() }
}

afterEach(() => {
  resetCurationMocks()
})

describe('<CurationPage />', () => {
  it('게시 중 섹션을 서버 순서대로, 보관 섹션을 뒤 무리로 그린다', async () => {
    useSections(THREE_SECTIONS)
    await openCurationPage()

    await waitFor(() =>
      expect(publishedRowNames()).toStrictEqual([
        '이번 주 신작 픽 순서 이동',
        '가을 신작 미리보기 순서 이동',
      ]),
    )
    expect(
      within(screen.getByRole('list', { name: '보관 큐레이션' })).getByRole(
        'button',
        { name: '여름 명작선 순서 이동' },
      ),
    ).toBeInTheDocument()
  })

  it('요약 4수치를 게시 중·보관·보류 변경·게시 이력 순으로 표시한다', async () => {
    useSections(THREE_SECTIONS)
    useReleases([
      releaseFixture(55, '2026-08-12T20:15:00+09:00'),
      releaseFixture(54, '2026-08-11T20:15:00+09:00'),
      releaseFixture(53, '2026-08-10T20:15:00+09:00'),
    ])
    await openCurationPage()

    await waitFor(() =>
      expect(screen.getByRole('group', { name: '게시 중' })).toHaveTextContent(
        '2',
      ),
    )
    expect(screen.getByRole('group', { name: '보관' })).toHaveTextContent('1')
    expect(screen.getByRole('group', { name: '보류 변경' })).toHaveTextContent(
      '0',
    )
    expect(screen.getByRole('group', { name: '게시 이력' })).toHaveTextContent(
      '3',
    )
  })

  it('이력이 20건이면 그 위가 더 있다는 뜻으로 20+로 표기한다', async () => {
    useSections(THREE_SECTIONS)
    useReleases(
      Array.from({ length: 20 }, (_, index) =>
        releaseFixture(
          index + 1,
          `2026-08-12T20:${String(index).padStart(2, '0')}:00+09:00`,
        ),
      ),
    )
    await openCurationPage()

    await waitFor(() =>
      expect(
        screen.getByRole('group', { name: '게시 이력' }),
      ).toHaveTextContent('20+'),
    )
  })

  it('섹션이 하나도 없으면 시작 안내와 생성 버튼을 그린다', async () => {
    useSections([])
    await openCurationPage()

    expect(
      await screen.findByText(
        '큐레이션이 없습니다 — 새 큐레이션으로 시작하세요',
      ),
    ).toBeInTheDocument()
    expect(
      screen.getAllByRole('button', { name: '새 큐레이션' }).length,
    ).toBeGreaterThan(0)
  })

  it('행을 끌고 손을 뗄 때 따라오는 클릭으로는 편집기가 열리지 않는다', async () => {
    useSections(THREE_SECTIONS)
    await openCurationPage()
    await screen.findByRole('button', { name: '여름 명작선 순서 이동' })

    const row = within(
      screen.getByRole('list', { name: '게시 구성 순서' }),
    ).getAllByRole('listitem')[0]
    const open = within(row).getByRole('button', {
      name: '이번 주 신작 픽 편집',
    })

    fireEvent.pointerDown(row)
    fireEvent.dragStart(row, { dataTransfer: dataTransferStub() })
    fireEvent.click(open, { detail: 1 })
    fireEvent.dragEnd(row)

    expect(
      screen.getByText('섹션을 선택하면 여기서 편집합니다'),
    ).toBeInTheDocument()

    // 끌지 않고 누른 다음 클릭은 그대로 편집기를 연다.
    fireEvent.pointerDown(row)
    fireEvent.click(open, { detail: 1 })

    expect(
      await screen.findByRole('textbox', { name: '제목(한국어)' }),
    ).toBeInTheDocument()
  })

  it('포함 전환·순서 이동을 해도 반영 전에는 서버를 부르지 않는다', async () => {
    useSections(THREE_SECTIONS)
    const bodies = recordPublishRequests()
    const { user } = await openCurationPage()
    await screen.findByRole('button', { name: '여름 명작선 순서 이동' })

    await stepRowByKeyboard(user, '여름 명작선', '{ArrowUp}')
    await stepRowByKeyboard(user, '가을 신작 미리보기', '{ArrowUp}')

    expect(bodies).toHaveLength(0)
    expect(screen.getByRole('group', { name: '보류 변경' })).toHaveTextContent(
      '3',
    )
  })

  it('포함 전환 1·순서 변경 2를 보류 변경 3건으로 셈한다', async () => {
    useSections(THREE_SECTIONS)
    const { user } = await openCurationPage()
    await screen.findByRole('button', { name: '여름 명작선 순서 이동' })

    await stepRowByKeyboard(user, '여름 명작선', '{ArrowUp}')
    await stepRowByKeyboard(user, '가을 신작 미리보기', '{ArrowUp}')

    expect(
      screen.getByText('보류 변경 3건 — 포함 전환 1 · 순서 변경 2'),
    ).toBeInTheDocument()
  })

  it('보류를 되돌리면 현재 게시 구성으로 돌아간다', async () => {
    useSections(THREE_SECTIONS)
    const { user } = await openCurationPage()
    await screen.findByRole('button', { name: '여름 명작선 순서 이동' })

    await stepRowByKeyboard(user, '여름 명작선', '{ArrowUp}')
    await user.click(screen.getByRole('button', { name: '보류 되돌리기' }))

    expect(screen.getByRole('group', { name: '보류 변경' })).toHaveTextContent(
      '0',
    )
    expect(publishedRowNames()).toStrictEqual([
      '이번 주 신작 픽 순서 이동',
      '가을 신작 미리보기 순서 이동',
    ])
  })

  it('화면을 다시 열면 보류가 사라지고 현재 게시 구성이 보인다', async () => {
    useSections(THREE_SECTIONS)
    const { user, unmount } = await openCurationPage()
    await screen.findByRole('button', { name: '여름 명작선 순서 이동' })
    await stepRowByKeyboard(user, '여름 명작선', '{ArrowUp}')
    unmount()

    await openCurationPage()

    await waitFor(() =>
      expect(
        screen.getByRole('group', { name: '보류 변경' }),
      ).toHaveTextContent('0'),
    )
    expect(publishedRowNames()).toStrictEqual([
      '이번 주 신작 픽 순서 이동',
      '가을 신작 미리보기 순서 이동',
    ])
  })

  it('반영하면 조립한 순서 그대로 실어 보내고 보류를 비운다', async () => {
    const bodies = recordPublishRequests()
    const { user } = await openCurationPage()
    await screen.findByRole('button', { name: '여름 명작선 순서 이동' })

    await stepRowByKeyboard(user, '여름 명작선', '{ArrowUp}')
    await user.click(screen.getByRole('button', { name: /게시 구성 반영/ }))

    await waitFor(() => expect(bodies).toHaveLength(1))
    expect(bodies[0].sectionIds).toStrictEqual([41, 7, 12])
    await waitFor(() =>
      expect(
        screen.getByRole('group', { name: '보류 변경' }),
      ).toHaveTextContent('0'),
    )
  })

  it('게시 구성을 전부 비우는 반영은 확인을 거친 뒤에만 나간다', async () => {
    useSections(THREE_SECTIONS)
    const bodies = recordPublishRequests()
    const { user } = await openCurationPage()
    await screen.findByRole('button', { name: '이번 주 신작 픽 순서 이동' })

    await stepRowByKeyboard(user, '가을 신작 미리보기', '{ArrowDown}')
    await stepRowByKeyboard(user, '이번 주 신작 픽', '{ArrowDown}')
    await user.click(screen.getByRole('button', { name: /게시 구성 반영/ }))

    expect(
      await screen.findByText(
        '반영하면 메인에서 큐레이션이 모두 사라집니다 — 계속할까요?',
      ),
    ).toBeInTheDocument()
    expect(bodies).toHaveLength(0)

    await user.click(screen.getByRole('button', { name: '반영' }))

    await waitFor(() => expect(bodies).toHaveLength(1))
    expect(bodies[0].sectionIds).toStrictEqual([])
  })

  it('낡은 구성으로 거절당하면 안내하고 사라진 섹션을 뺀 채 다시 조립한다', async () => {
    let isRefetched = false
    server.use(
      http.get('*/v1/curations', () =>
        HttpResponse.json({
          sections: isRefetched
            ? THREE_SECTIONS.filter((section) => section.sectionId !== 12)
            : THREE_SECTIONS,
        }),
      ),
      http.put('*/v1/curations/published-set', () => {
        isRefetched = true
        return HttpResponse.json(
          { type: 'invalid-request', title: 'Invalid request', status: 400 },
          { status: 400 },
        )
      }),
    )
    const { user } = await openCurationPage()
    await screen.findByRole('button', { name: '여름 명작선 순서 이동' })

    await stepRowByKeyboard(user, '여름 명작선', '{ArrowUp}')
    await user.click(screen.getByRole('button', { name: /게시 구성 반영/ }))

    expect(
      await screen.findByText(
        '구성이 최신이 아닙니다 — 목록을 새로고침했습니다. 다시 확인 후 반영하세요',
      ),
    ).toBeInTheDocument()
    await waitFor(() =>
      expect(publishedRowNames()).toStrictEqual([
        '이번 주 신작 픽 순서 이동',
        '가을 신작 미리보기 순서 이동',
      ]),
    )
  })

  it('모수 조회가 실패하면 게시 구성 영역만 오류·재시도로 남는다', async () => {
    server.use(
      http.get('*/v1/curations', () => new HttpResponse(null, { status: 500 })),
    )
    await openCurationPage()

    expect(
      await screen.findByRole('button', { name: '게시 구성 다시 시도' }),
    ).toBeInTheDocument()
    expect(screen.getByRole('group', { name: '게시 중' })).toHaveTextContent(
      '—',
    )
    expect(
      screen.getByRole('region', { name: '게시 이력' }),
    ).toBeInTheDocument()
  })

  it('게시 이력 조회만 실패해도 그 영역만 오류로 남고 저작은 그대로 선다', async () => {
    useSections(THREE_SECTIONS)
    server.use(
      http.get(
        '*/v1/curation-releases',
        () => new HttpResponse(null, { status: 500 }),
      ),
    )
    await openCurationPage()

    expect(
      await screen.findByRole('button', { name: '게시 이력 다시 시도' }),
    ).toBeInTheDocument()
    expect(
      screen.getByRole('button', { name: '이번 주 신작 픽 순서 이동' }),
    ).toBeInTheDocument()
    expect(screen.getByRole('group', { name: '게시 이력' })).toHaveTextContent(
      '—',
    )
  })
})
