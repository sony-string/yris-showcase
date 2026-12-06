import { beforeEach, describe, expect, it, vi } from 'vitest'
import { fireEvent, screen, waitFor, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { HttpResponse, http } from 'msw'
import { resetEventListMocks } from '@/mocks/event-list-handlers'
import { resetMainBannerMocks } from '@/mocks/main-banner-handlers'
import { server } from '@/mocks/server'
import { renderAppWithSession } from '@/test/test-utils'

/**
 * 편성 › 이벤트 목록 (#179 · 시안 ⑦ 5601:373 · ⑧ 5603:505).
 *
 * 배너는 메인 배너 목의 여섯이다 — 1위 방(사진 없음) · 엣지러너(게시 중, 두 언어 문구) · 핼러윈(게시 중, 영어
 * 문구만) · 편성표(시작 예정) · 프리렌(게시 중) · 스파이 패밀리(종료됨). 배너 목록 순서는 1위 방 다음 만든
 * 시각 역순이라 편성표 · 핼러윈 · 엣지러너 · 프리렌 · 스파이 패밀리다. 이벤트 목록 목은 [엣지러너(NEW 켬) ·
 * 프리렌 · 스파이 패밀리]로 시작한다.
 */

const EDGE = '나와 닮은 엣지러너는?'
const HALLOWEEN = 'Halloween watch party'
const SCHEDULE = '같이보기 편성표가 열렸어요'
const FRIEREN = '장송의 프리렌 2기 가이드 공개'
const SPY = '스파이 패밀리 같이보기 주간'

beforeEach(() => {
  resetMainBannerMocks()
  resetEventListMocks()
})

async function openEventList() {
  const app = await renderAppWithSession({ initialPath: '/event-list' })
  await screen.findByRole('list', { name: '이벤트 목록 순서' })
  return app
}

const orderList = () => screen.getByRole('list', { name: '이벤트 목록 순서' })
const rows = () => within(orderList()).getAllByRole('listitem')

/** 줄 제목 — 손잡이 이름 「<제목> 순서 이동」에서 읽는다. */
function rowTitles() {
  return rows().map((row) =>
    within(row)
      .getByRole('button', { name: /순서 이동$/ })
      .getAttribute('aria-label')
      ?.replace(/ 순서 이동$/, ''),
  )
}

const handle = (title: string) =>
  screen.getByRole('button', { name: `${title} 순서 이동` })
const rowOf = (title: string) => handle(title).closest('li') as HTMLElement
const newSwitch = (title: string) =>
  screen.getByRole('switch', { name: `${title} NEW` })
const saveButton = () => screen.getByRole('button', { name: '순서 저장' })

/** 「순서 저장」이 보낸 본문을 모은다 — 응답은 기본 목이 그대로 준다. */
function capturePut() {
  const bodies: unknown[] = []
  server.use(
    http.put('*/v1/event-list', async ({ request }) => {
      bodies.push(await request.clone().json())
      return undefined
    }),
  )
  return bodies
}

function dataTransferStub() {
  return { effectAllowed: '', setData: vi.fn(), setDragImage: vi.fn() }
}

async function saveAndSettle() {
  await userEvent.click(saveButton())
  await waitFor(() =>
    expect(screen.queryByText('저장 안 한 변경 있음')).toBeNull(),
  )
}

describe('메뉴', () => {
  it('사이드바 「편성」에서 「메인 배너」 바로 다음 칸이고, 누르면 /event-list로 가서 그 메뉴만 켜진다', async () => {
    const { router } = await renderAppWithSession({
      initialPath: '/main-banners',
    })
    const sidebar = screen.getByRole('navigation', { name: '어드민 전역 메뉴' })
    const labels = within(sidebar)
      .getAllByRole('link')
      .map((link) => link.textContent)
    expect(labels.indexOf('이벤트 목록')).toBe(labels.indexOf('메인 배너') + 1)

    await userEvent.click(
      within(sidebar).getByRole('link', { name: '이벤트 목록' }),
    )

    expect(router.state.location.pathname).toBe('/event-list')
    await screen.findByRole('heading', { level: 1, name: '이벤트 목록' })
    const active = within(sidebar)
      .getAllByRole('link')
      .filter((link) => link.getAttribute('aria-current') === 'page')
    expect(active.map((link) => link.textContent)).toEqual(['이벤트 목록'])
  })
})

describe('목록', () => {
  it('배너 목록과 bannerId로 합쳐 순서·PC 사진·제목·링크·배너 상태·NEW를 그리고, 안내 띠가 켜진 수·전체 수를 보인다', async () => {
    await openEventList()

    expect(rowTitles()).toEqual([EDGE, FRIEREN, SPY])
    const [edge, frieren, spy] = rows()
    expect(within(edge).getByText('1')).toBeInTheDocument()
    expect(within(spy).getByText('3')).toBeInTheDocument()
    expect(edge).toHaveTextContent('yris.live/event/edgerunner')
    expect(frieren).toHaveTextContent('/anime/1/guide')
    expect(edge.querySelector('img')).toHaveAttribute(
      'src',
      expect.stringMatching(/^data:image\/svg\+xml/),
    )
    expect(edge).toHaveTextContent('게시 중')
    // 게시 기간이 끝나도 카드는 남는다 — 배너 상태만 「종료됨」이다.
    expect(spy).toHaveTextContent('종료됨')

    expect(newSwitch(EDGE)).toBeChecked()
    expect(newSwitch(FRIEREN)).not.toBeChecked()
    expect(
      screen.getByText(/지금 1장 켜짐 · 사용자 웹에 3장 보여요/),
    ).toBeInTheDocument()
    expect(screen.queryByText('저장 안 한 변경 있음')).toBeNull()
    expect(saveButton()).toBeDisabled()
  })

  it('배너 목록에 없는 id·사진 배너가 아닌 id는 조용히 건너뛰고, 저장 본문에도 싣지 않는다', async () => {
    server.use(
      http.get('*/v1/event-list', () =>
        HttpResponse.json([
          { bannerId: 5, position: 1, isNew: false },
          // 그새 지워진 배너.
          { bannerId: 999, position: 2, isNew: true },
          // 1위 방 — 사진 배너가 아니다.
          { bannerId: 1, position: 4, isNew: false },
          { bannerId: 2, position: 7, isNew: true },
        ]),
      ),
    )
    const bodies = capturePut()
    await openEventList()

    expect(rowTitles()).toEqual([FRIEREN, EDGE])
    expect(within(rows()[1]).getByText('2')).toBeInTheDocument()
    expect(
      screen.getByText(/지금 1장 켜짐 · 사용자 웹에 2장 보여요/),
    ).toBeInTheDocument()
    expect(screen.queryByText('저장 안 한 변경 있음')).toBeNull()

    // 손잡이에 초점을 두고 화살표로도 옮긴다.
    handle(EDGE).focus()
    await userEvent.keyboard('{ArrowUp}')
    expect(rowTitles()).toEqual([EDGE, FRIEREN])
    await saveAndSettle()

    expect(bodies).toEqual([
      {
        items: [
          { bannerId: 2, isNew: true },
          { bannerId: 5, isNew: false },
        ],
      },
    ])
  })

  it('목록이 비어 있으면 빈 목록 안내를 보이고 「순서 저장」은 눌리지 않는다', async () => {
    server.use(http.get('*/v1/event-list', () => HttpResponse.json([])))
    await openEventList()

    expect(
      within(orderList()).getByText(/이벤트 목록에 든 배너가 없어요/),
    ).toBeInTheDocument()
    expect(
      screen.getByText(/지금 0장 켜짐 · 사용자 웹에 0장 보여요/),
    ).toBeInTheDocument()
    expect(saveButton()).toBeDisabled()
  })
})

describe('순서 저장', () => {
  it('줄을 끌어 순서를 바꾸면 「저장 안 한 변경 있음」이 뜨고, 「순서 저장」이 그 순서로 목록을 통째 보낸다', async () => {
    const bodies = capturePut()
    await openEventList()

    fireEvent.dragStart(rowOf(SPY), { dataTransfer: dataTransferStub() })
    fireEvent.dragOver(rowOf(EDGE))
    fireEvent.dragEnd(rowOf(SPY))

    expect(rowTitles()).toEqual([SPY, EDGE, FRIEREN])
    expect(within(rows()[0]).getByText('1')).toBeInTheDocument()
    expect(screen.getByText('저장 안 한 변경 있음')).toBeInTheDocument()
    // 저장 전에는 아무것도 보내지 않는다.
    expect(bodies).toEqual([])

    await saveAndSettle()

    expect(bodies).toEqual([
      {
        items: [
          { bannerId: 6, isNew: false },
          { bannerId: 2, isNew: true },
          { bannerId: 5, isNew: false },
        ],
      },
    ])
    expect(rowTitles()).toEqual([SPY, EDGE, FRIEREN])
    expect(saveButton()).toBeDisabled()
  })

  it('NEW 스위치는 화면에서만 바뀌어 안내 띠 수가 따라가고, 되돌리면 변경 표시가 사라지며, 켠 채 저장하면 그 값이 실린다', async () => {
    const bodies = capturePut()
    await openEventList()

    await userEvent.click(newSwitch(FRIEREN))
    expect(newSwitch(FRIEREN)).toBeChecked()
    expect(
      screen.getByText(/지금 2장 켜짐 · 사용자 웹에 3장 보여요/),
    ).toBeInTheDocument()
    expect(screen.getByText('저장 안 한 변경 있음')).toBeInTheDocument()

    await userEvent.click(newSwitch(FRIEREN))
    expect(screen.queryByText('저장 안 한 변경 있음')).toBeNull()

    await userEvent.click(newSwitch(FRIEREN))
    await saveAndSettle()

    expect(bodies).toEqual([
      {
        items: [
          { bannerId: 2, isNew: true },
          { bannerId: 5, isNew: true },
          { bannerId: 6, isNew: false },
        ],
      },
    ])
    expect(newSwitch(FRIEREN)).toBeChecked()
  })

  it('「빼기」는 그 줄을 화면에서 빼고, 모두 빼면 빈 목록 안내를 보이고 빈 배열로 저장한다', async () => {
    const bodies = capturePut()
    await openEventList()

    await userEvent.click(
      screen.getByRole('button', { name: `${FRIEREN} 빼기` }),
    )
    expect(rowTitles()).toEqual([EDGE, SPY])
    expect(within(rows()[1]).getByText('2')).toBeInTheDocument()
    expect(
      screen.getByText(/지금 1장 켜짐 · 사용자 웹에 2장 보여요/),
    ).toBeInTheDocument()
    expect(screen.getByText('저장 안 한 변경 있음')).toBeInTheDocument()

    await userEvent.click(screen.getByRole('button', { name: `${EDGE} 빼기` }))
    await userEvent.click(screen.getByRole('button', { name: `${SPY} 빼기` }))
    expect(
      within(orderList()).getByText(/이벤트 목록에 든 배너가 없어요/),
    ).toBeInTheDocument()

    await saveAndSettle()

    expect(bodies).toEqual([{ items: [] }])
    expect(
      within(orderList()).getByText(/이벤트 목록에 든 배너가 없어요/),
    ).toBeInTheDocument()
  })

  it('저장이 실패하면 「저장하지 못했어요」를 보이고 고친 순서와 「저장 안 한 변경 있음」은 그대로다', async () => {
    server.use(
      http.put('*/v1/event-list', () =>
        HttpResponse.json(
          {
            type: 'invalid-request',
            title: 'invalid-request',
            status: 400,
            detail: 'banner 5 not found',
            field: 'items[2].bannerId',
          },
          { status: 400 },
        ),
      ),
    )
    await openEventList()

    handle(SPY).focus()
    await userEvent.keyboard('{ArrowUp}')
    await userEvent.click(saveButton())

    expect(await screen.findByRole('alert')).toHaveTextContent(
      '저장하지 못했어요',
    )
    expect(screen.getByText('저장 안 한 변경 있음')).toBeInTheDocument()
    expect(rowTitles()).toEqual([EDGE, SPY, FRIEREN])
    expect(saveButton()).toBeEnabled()
  })

  it('저장 안 한 변경이 있으면 화면을 떠날 때 확인을 받고, 「계속 고치기」면 그대로 남고 「버리고 옮기기」면 옮긴다', async () => {
    const { router } = await openEventList()
    await userEvent.click(
      screen.getByRole('button', { name: `${FRIEREN} 빼기` }),
    )
    const sidebar = screen.getByRole('navigation', { name: '어드민 전역 메뉴' })

    await userEvent.click(
      within(sidebar).getByRole('link', { name: '메인 배너' }),
    )
    const dialog = await screen.findByRole('dialog')
    expect(dialog).toHaveTextContent('저장 안 한 변경이 있어요')
    await userEvent.click(
      within(dialog).getByRole('button', { name: '계속 고치기' }),
    )
    await waitFor(() => expect(screen.queryByRole('dialog')).toBeNull())
    expect(router.state.location.pathname).toBe('/event-list')
    expect(rowTitles()).toEqual([EDGE, SPY])

    await userEvent.click(
      within(sidebar).getByRole('link', { name: '메인 배너' }),
    )
    await userEvent.click(
      within(await screen.findByRole('dialog')).getByRole('button', {
        name: '버리고 옮기기',
      }),
    )
    await waitFor(() =>
      expect(router.state.location.pathname).toBe('/main-banners'),
    )
  })
})

describe('배너에서 추가', () => {
  it('사진 배너만 보이고, 이미 든 배너는 「추가됨」으로 고를 수 없으며, 여러 개 고르면 창 순서대로 목록 맨 뒤에 붙는다', async () => {
    const bodies = capturePut()
    await openEventList()

    await userEvent.click(screen.getByRole('button', { name: /배너에서 추가/ }))
    const dialog = await screen.findByRole('dialog', { name: '배너에서 추가' })
    expect(dialog).toHaveTextContent('사진 배너만 고를 수 있어요')

    // 고를 수 있는 배너가 먼저, 이미 든 배너가 뒤 — 1위 방은 없다. 영어 문구만 있는 핼러윈은 영어 제목으로 부른다.
    expect(
      within(dialog)
        .getAllByRole('checkbox')
        .map((box) => box.getAttribute('aria-label')),
    ).toEqual([SCHEDULE, HALLOWEEN, EDGE, FRIEREN, SPY])
    for (const title of [EDGE, FRIEREN, SPY]) {
      expect(
        within(dialog).getByRole('checkbox', { name: title }),
      ).toBeDisabled()
    }
    expect(within(dialog).getAllByText('추가됨')).toHaveLength(3)
    expect(
      within(dialog).getByRole('checkbox', { name: SCHEDULE }),
    ).toBeEnabled()
    const add = within(dialog).getByRole('button', { name: '추가' })
    expect(add).toBeDisabled()

    await userEvent.click(
      within(dialog).getByRole('checkbox', { name: HALLOWEEN }),
    )
    expect(dialog).toHaveTextContent('1개 고름 · 목록 맨 뒤(4번)에 들어가요')
    await userEvent.click(
      within(dialog).getByRole('checkbox', { name: SCHEDULE }),
    )
    expect(dialog).toHaveTextContent('2개 고름 · 목록 맨 뒤(4~5번)에 들어가요')
    await userEvent.click(add)

    await waitFor(() => expect(screen.queryByRole('dialog')).toBeNull())
    expect(rowTitles()).toEqual([EDGE, FRIEREN, SPY, SCHEDULE, HALLOWEEN])
    expect(rowOf(SCHEDULE)).toHaveTextContent('시작 예정')
    expect(newSwitch(SCHEDULE)).not.toBeChecked()
    expect(newSwitch(HALLOWEEN)).not.toBeChecked()
    expect(screen.getByText('저장 안 한 변경 있음')).toBeInTheDocument()
    expect(bodies).toEqual([])

    // 저장 전에 붙인 배너도 다시 열면 「추가됨」이다. 「취소」는 아무것도 바꾸지 않는다.
    await userEvent.click(screen.getByRole('button', { name: /배너에서 추가/ }))
    const again = await screen.findByRole('dialog', { name: '배너에서 추가' })
    expect(within(again).getAllByRole('checkbox')).toHaveLength(5)
    for (const box of within(again).getAllByRole('checkbox')) {
      expect(box).toBeDisabled()
    }
    await userEvent.click(within(again).getByRole('button', { name: '취소' }))
    await waitFor(() => expect(screen.queryByRole('dialog')).toBeNull())
    expect(rowTitles()).toHaveLength(5)

    await saveAndSettle()

    expect(bodies).toEqual([
      {
        items: [
          { bannerId: 2, isNew: true },
          { bannerId: 5, isNew: false },
          { bannerId: 6, isNew: false },
          { bannerId: 4, isNew: false },
          { bannerId: 3, isNew: false },
        ],
      },
    ])
  })
})
