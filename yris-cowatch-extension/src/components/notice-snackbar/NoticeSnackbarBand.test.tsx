import { act, render, screen, waitFor, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { http, HttpResponse } from 'msw'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { fakeBrowser } from 'wxt/testing/fake-browser'
import { PanelShell } from '@/components/PanelShell'
import {
  NOTICE_DISMISSED_STORAGE_KEY,
  NOTICE_REFRESH_INTERVAL_MS,
  startNoticeSnackbar,
} from '@/lib/notice-snackbar'
import { startBackground } from '@/lib/start-background'
import { server } from '@/mocks/server'
import {
  resetNoticeSnackbarStore,
  useNoticeSnackbarStore,
} from '@/stores/notice-snackbar-store'
import { useOpenRoomsStore } from '@/stores/open-rooms-store'
import { mountRoom } from '@/test/chatbot-panel'
import { R } from '@/test/room-testbed'

/** 계약 정본(temp/survey-237/CONTRACT.md) 200 예시. */
const NOTICE = {
  id: 1,
  message: 'Yris를 쓰면서 느낀 점을 들려주세요. 3분이면 끝나요!',
  url: 'https://forms.gle/example',
  updatedAt: '2026-11-16T12:00:00Z',
}
const VERSION = '1:2026-11-16T12:00:00Z'

type Reply = () => Response

/** 공지 조회에 답한다 — 부른 횟수를 센다. 답은 `calls.reply`를 바꿔 갈아 끼운다. */
function serveNotice(first: Reply = () => HttpResponse.json(NOTICE)) {
  const calls = { count: 0, reply: first }
  server.use(
    http.get('*/v1/notice-snackbar', () => {
      calls.count += 1
      return calls.reply()
    }),
  )
  return calls
}

const noContent: Reply = () => new HttpResponse(null, { status: 204 })

const band = () => screen.queryByRole('complementary', { name: '공지' })
const findBand = () => screen.findByRole('complementary', { name: '공지' })

/** 받은 공지가 스토어에 들어올 때까지 — 그린 뒤 「없음」을 단언할 때 쓴다. */
async function untilNoticeLoaded(): Promise<void> {
  await waitFor(() =>
    expect(useNoticeSnackbarStore.getState().notice).not.toBeNull(),
  )
}

describe('방 밖 화면 — 패널 맨 위 띠', () => {
  let stopBackground: () => void
  beforeEach(() => {
    stopBackground = startBackground()
  })
  afterEach(() => {
    stopBackground()
    vi.restoreAllMocks()
    vi.useRealTimers()
  })

  it('패널을 열면 한 번 조회해 200이면 P00 위, 패널 맨 위에 띠를 그린다', async () => {
    const calls = serveNotice()
    render(<PanelShell />)

    const notice = await findBand()
    const p00 = screen.getByRole('region', { name: 'P00' })
    expect(notice).toHaveTextContent(NOTICE.message)
    expect(notice).toHaveTextContent('참여하기')
    // 본문(main)의 첫 칸이고, 화면은 그 아래 칸에 든다.
    const main = screen.getByRole('main')
    expect(main.firstElementChild).toBe(notice)
    expect(notice.nextElementSibling).toContainElement(p00)
    expect(calls.count).toBe(1)
  })

  it('204면 띠를 그리지 않는다', async () => {
    const calls = serveNotice(noContent)
    render(<PanelShell />)

    await screen.findByRole('region', { name: 'P00' })
    await waitFor(() => expect(calls.count).toBe(1))
    await act(() => Promise.resolve())
    expect(band()).toBeNull()
  })

  it.each([
    ['500', () => new HttpResponse(null, { status: 500 })],
    [
      '계약 밖 주소(javascript:)',
      () => HttpResponse.json({ ...NOTICE, url: 'javascript:alert(1)' }),
    ],
    ['빈 문구', () => HttpResponse.json({ ...NOTICE, message: '' })],
  ])(
    '조회가 실패하면(%s) 경고만 남기고 띠를 그리지 않는다',
    async (_, reply) => {
      const warn = vi.spyOn(console, 'warn').mockImplementation(() => {})
      serveNotice(reply)
      render(<PanelShell />)

      await screen.findByRole('region', { name: 'P00' })
      await waitFor(() =>
        expect(warn).toHaveBeenCalledWith(
          '[yris] 설문 공지 조회 실패',
          expect.anything(),
        ),
      )
      expect(band()).toBeNull()
    },
  )

  it('X로 닫으면 사라지고 판을 저장소에 적는다 — 패널을 다시 열어도 같은 판은 뜨지 않는다', async () => {
    const user = userEvent.setup()
    const calls = serveNotice()
    const first = render(<PanelShell />)

    await user.click(
      within(await findBand()).getByRole('button', { name: '공지 닫기' }),
    )

    expect(band()).toBeNull()
    await waitFor(async () =>
      expect(
        await fakeBrowser.storage.local.get(NOTICE_DISMISSED_STORAGE_KEY),
      ).toEqual({ [NOTICE_DISMISSED_STORAGE_KEY]: VERSION }),
    )

    // 패널을 닫았다 다시 연다 — 새 패널 문서는 메모리가 비어 있다.
    first.unmount()
    resetNoticeSnackbarStore()
    render(<PanelShell />)
    await waitFor(() => expect(calls.count).toBe(2))
    await untilNoticeLoaded()
    expect(band()).toBeNull()
  })

  it('문구·주소를 고쳐 저장해 updatedAt이 바뀐 판이면 닫았어도 다시 뜬다', async () => {
    await fakeBrowser.storage.local.set({
      [NOTICE_DISMISSED_STORAGE_KEY]: VERSION,
    })
    serveNotice(() =>
      HttpResponse.json({
        ...NOTICE,
        message: '설문 마감이 사흘 남았어요. 아직이라면 3분만 내 주세요!',
        updatedAt: '2026-11-18T09:00:00Z',
      }),
    )
    render(<PanelShell />)

    expect(await findBand()).toHaveTextContent('설문 마감이 사흘 남았어요')
  })

  it('띠를 누르면 설문 주소를 새 탭으로 열고 그 판을 닫는다', async () => {
    const user = userEvent.setup()
    const createTab = vi.spyOn(fakeBrowser.tabs, 'create')
    serveNotice()
    render(<PanelShell />)

    const link = within(await findBand()).getByRole('link', {
      name: /Yris를 쓰면서 느낀 점을 들려주세요/,
    })
    expect(link).toHaveAttribute('href', NOTICE.url)
    // 「참여하기」와 새 탭 안내도 링크 이름에 든다(안내는 화면에 보이지 않는 글자).
    expect(link).toHaveTextContent('참여하기')
    expect(link).toHaveTextContent('새 탭에서 열림')
    await user.click(link)

    expect(createTab).toHaveBeenCalledTimes(1)
    expect(createTab).toHaveBeenCalledWith({ url: NOTICE.url })
    expect(band()).toBeNull()
    await waitFor(async () =>
      expect(
        await fakeBrowser.storage.local.get(NOTICE_DISMISSED_STORAGE_KEY),
      ).toEqual({ [NOTICE_DISMISSED_STORAGE_KEY]: VERSION }),
    )
  })

  it('X는 닫기만 한다 — 새 탭을 열지 않는다', async () => {
    const user = userEvent.setup()
    const createTab = vi.spyOn(fakeBrowser.tabs, 'create')
    serveNotice()
    render(<PanelShell />)

    await user.click(
      within(await findBand()).getByRole('button', { name: '공지 닫기' }),
    )

    expect(createTab).not.toHaveBeenCalled()
  })

  it('다른 탭의 패널에서 닫으면 이 패널의 띠도 숨는다', async () => {
    serveNotice()
    render(<PanelShell />)
    await findBand()

    await act(() =>
      fakeBrowser.storage.local.set({
        [NOTICE_DISMISSED_STORAGE_KEY]: VERSION,
      }),
    )

    await waitFor(() => expect(band()).toBeNull())
  })

  it('패널이 다시 보이면 다시 조회한다 — 앞 조회에서 1분이 지나지 않았으면 부르지 않는다', async () => {
    vi.useFakeTimers({ toFake: ['Date'] })
    vi.setSystemTime(Date.parse('2026-11-16T12:00:00Z'))
    const calls = serveNotice()
    render(<PanelShell />)
    await findBand()
    expect(calls.count).toBe(1)

    // 30초 뒤 다시 보임 — 아직 부르지 않는다.
    vi.setSystemTime(Date.parse('2026-11-16T12:00:30Z'))
    act(() => void document.dispatchEvent(new Event('visibilitychange')))
    await act(() => Promise.resolve())
    expect(calls.count).toBe(1)

    // 어드민이 끔 → 1분이 지나 다시 보이면 다시 불러 띠가 사라진다.
    calls.reply = noContent
    vi.setSystemTime(Date.now() + NOTICE_REFRESH_INTERVAL_MS)
    act(() => void document.dispatchEvent(new Event('visibilitychange')))

    await waitFor(() => expect(band()).toBeNull())
    expect(calls.count).toBe(2)
  })
})

describe('방 화면(P01) — 탭 줄 아래 배너 자리', () => {
  let stopNotice = () => {}
  afterEach(() => stopNotice())

  /**
   * 공지 답을 걸고 P01을 띄운다. `mountRoom`은 패널 틀 없이 본문만 띄우므로 패널을 열 때 하는 조회를 직접 건다.
   */
  async function mountRoomWithNotice(reply?: Reply) {
    const calls = serveNotice(reply)
    stopNotice = startNoticeSnackbar()
    await mountRoom()
    return calls
  }

  it('「채팅」·「챗봇」 탭 줄 바로 아래 흐름 안에 띠를 두고 채팅 목록은 그 아래다', async () => {
    await mountRoomWithNotice()

    const notice = await findBand()
    const tablist = screen.getByRole('tablist')
    expect(tablist.nextElementSibling).toBe(notice)
    // 띠는 방 화면 영역 안이고, 채팅 목록은 문서 순서상 띠 뒤다(흐름 안이라 그만큼 밀린다).
    expect(screen.getByRole('region', { name: 'P01' })).toContainElement(notice)
    expect(
      notice.compareDocumentPosition(screen.getByRole('log')) &
        Node.DOCUMENT_POSITION_FOLLOWING,
    ).toBeTruthy()
    // 입력창은 띠 안에 들지 않는다.
    expect(within(notice).queryByRole('textbox')).toBeNull()
  })

  it('종료 띠와 같이 뜨면 종료 띠가 위, 공지가 아래다', async () => {
    await mountRoomWithNotice()
    await findBand()

    act(() => useOpenRoomsStore.getState().markClosed(R, 'ended'))

    const ended = screen.getByRole('status', { name: '방이 끝났어요' })
    const notice = await findBand()
    const tablist = screen.getByRole('tablist')
    expect(tablist.nextElementSibling).toContainElement(ended)
    expect(tablist.nextElementSibling?.nextElementSibling).toBe(notice)
  })

  it('204면 탭 줄 아래에 아무것도 끼우지 않는다', async () => {
    const calls = await mountRoomWithNotice(noContent)
    await waitFor(() => expect(calls.count).toBe(1))
    await act(() => Promise.resolve())

    expect(band()).toBeNull()
  })
})
