import { afterEach, describe, expect, it, vi } from 'vitest'
import { useState } from 'react'
import { act, screen, waitFor, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { Outlet, createRootRoute, createRoute } from '@tanstack/react-router'
import { Snackbar, type SnackbarMessage } from '@/components/Snackbar'
import { NoticeSnackbarBand } from '@/components/notice-snackbar/NoticeSnackbarBand'
import { NoticeSnackbarHost } from '@/components/notice-snackbar/NoticeSnackbarHost'
import { useNoticeSnackbarMode } from '@/hooks/use-notice-snackbar'
import { STORAGE_KEYS } from '@/lib/storage'
import {
  MOCK_NOTICE_SNACKBAR,
  setMockNoticeSnackbar,
} from '@/mocks/notice-snackbar'
import { resetNoticeSnackbarStore } from '@/stores/notice-snackbar-store'
import { renderRouteTree } from '@/test/test-utils'

/**
 * 설문 공지 스낵바(GitHub #237) — 셸의 카드(`NoticeSnackbarHost`)·화면이 끼우는 띠(`NoticeSnackbarBand`)·화면이 거는
 * 표시 방식(`useNoticeSnackbarMode`).
 *
 * 앱 셸 전체를 띄우면 화면마다 다른 요청이 섞여 공지만 따로 보기 어렵다 — 셸과 같은 자리에 카드를 둔 시험용
 * 라우트에 화면 넷(일반·숨김을 거는 화면·띠를 끼운 화면·일시 알림을 띄우는 화면)을 얹는다. 데이터는 실제
 * 목(`mocks/notice-snackbar.ts`)이다.
 */

function HiddenScreen() {
  useNoticeSnackbarMode({ mode: 'hidden' })
  return <p>숨김 화면</p>
}

function DelayedScreen() {
  useNoticeSnackbarMode({ mode: 'floating', delayMs: 500 })
  return <p>늦게 띄우는 화면</p>
}

function BandScreen() {
  return <NoticeSnackbarBand />
}

/** 일반 화면에 일시 알림(`Snackbar`)을 띄운다 — 「확인」을 누르면 닫힌다. */
function SnackbarScreen() {
  const [message, setMessage] = useState<SnackbarMessage | null>(null)
  return (
    <>
      <button
        type="button"
        onClick={() =>
          setMessage({
            id: 1,
            text: '저장하지 못했어요',
            actionLabel: '확인',
            onAction: () => {},
          })
        }
      >
        알림 띄우기
      </button>
      <Snackbar message={message} onDismiss={() => setMessage(null)} />
    </>
  )
}

const probeRoot = createRootRoute({
  component: () => (
    <>
      <Outlet />
      <NoticeSnackbarHost />
    </>
  ),
})
const probeTree = probeRoot.addChildren([
  createRoute({
    getParentRoute: () => probeRoot,
    path: '/',
    component: () => <p>일반 화면</p>,
  }),
  createRoute({
    getParentRoute: () => probeRoot,
    path: '/hidden',
    component: HiddenScreen,
  }),
  createRoute({
    getParentRoute: () => probeRoot,
    path: '/delayed',
    component: DelayedScreen,
  }),
  createRoute({
    getParentRoute: () => probeRoot,
    path: '/band',
    component: BandScreen,
  }),
  createRoute({
    getParentRoute: () => probeRoot,
    path: '/snackbar',
    component: SnackbarScreen,
  }),
])

function renderProbe(initialPath = '/') {
  return renderRouteTree(probeTree, { initialPath })
}

function findNotice() {
  return screen.findByRole('complementary', { name: '공지' })
}

function queryNotice() {
  return screen.queryByRole('complementary', { name: '공지' })
}

/** 공지 조회가 끝났는가 — 「안 뜬다」를 단언하기 전에 응답을 기다려 거짓 초록을 막는다. */
async function waitForNoticeResponse(
  queryClient: Awaited<ReturnType<typeof renderProbe>>['queryClient'],
) {
  await waitFor(() =>
    expect(queryClient.getQueryState(['notice-snackbar'])?.status).toBe(
      'success',
    ),
  )
}

describe('설문 공지 스낵바', () => {
  afterEach(() => {
    document.onclick = null
    vi.restoreAllMocks()
  })

  it('어드민이 켠 공지는 일반 화면에 카드로 뜨고, 설명은 서버 문구 그대로다', async () => {
    await renderProbe()
    const notice = await findNotice()
    expect(notice).toHaveAttribute('data-notice-snackbar', 'floating')
    expect(notice).toHaveTextContent(MOCK_NOTICE_SNACKBAR.message)
    const link = within(notice).getByRole('link', { name: /참여하기/ })
    expect(link).toHaveAttribute('href', MOCK_NOTICE_SNACKBAR.url)
    expect(link).toHaveAttribute('target', '_blank')
    expect(link).toHaveAttribute('rel', 'noopener noreferrer')
  })

  it('어드민이 끄면(204) 어느 화면에도 뜨지 않는다', async () => {
    setMockNoticeSnackbar('off')
    const { queryClient } = await renderProbe()
    await waitForNoticeResponse(queryClient)
    expect(queryNotice()).not.toBeInTheDocument()
  })

  it('X를 누르면 닫히고, 새로고침해도 그 공지는 다시 뜨지 않는다', async () => {
    const user = userEvent.setup()
    const first = await renderProbe()
    await user.click(
      within(await findNotice()).getByRole('button', { name: '공지 닫기' }),
    )
    expect(queryNotice()).not.toBeInTheDocument()
    expect(
      window.localStorage.getItem(STORAGE_KEYS.noticeSnackbarDismissed),
    ).toBe(`${MOCK_NOTICE_SNACKBAR.id}:${MOCK_NOTICE_SNACKBAR.updatedAt}`)

    // 새로고침 — 화면과 스토어를 새로 띄우면 닫힘 기억은 저장소에서 다시 읽는다.
    first.unmount()
    resetNoticeSnackbarStore()
    const second = await renderProbe()
    await waitForNoticeResponse(second.queryClient)
    expect(queryNotice()).not.toBeInTheDocument()
  })

  it('어드민이 문구·주소를 고쳐 저장하면(updatedAt이 바뀌면) 닫았던 공지가 다시 뜬다', async () => {
    const user = userEvent.setup()
    const first = await renderProbe()
    await user.click(
      within(await findNotice()).getByRole('button', { name: '공지 닫기' }),
    )
    first.unmount()

    setMockNoticeSnackbar('updated')
    resetNoticeSnackbarStore()
    await renderProbe()
    expect(await findNotice()).toHaveTextContent('설문 마감이 사흘 남았어요')
  })

  it('카드를 누르면 설문을 새 탭으로 열고 그 공지를 닫는다', async () => {
    const user = userEvent.setup()
    await renderProbe()
    // jsdom은 새 탭 이동을 구현하지 않는다 — 브라우저 기본 동작만 막고 화면의 처리는 그대로 본다.
    document.onclick = (event) => event.preventDefault()
    await user.click(
      within(await findNotice()).getByText(MOCK_NOTICE_SNACKBAR.message),
    )
    await waitFor(() => expect(queryNotice()).not.toBeInTheDocument())
    expect(
      window.localStorage.getItem(STORAGE_KEYS.noticeSnackbarDismissed),
    ).not.toBeNull()
  })

  it('화면이 숨김을 걸면 카드가 사라지고, 그 화면을 떠나면 다시 뜬다', async () => {
    const { router, queryClient } = await renderProbe('/hidden')
    await waitForNoticeResponse(queryClient)
    expect(queryNotice()).not.toBeInTheDocument()

    await act(() => router.navigate({ to: '/' }))
    expect(await findNotice()).toBeInTheDocument()
  })

  it('화면이 지연을 걸면 그 시간이 지난 뒤에 뜬다', async () => {
    const { queryClient } = await renderProbe('/delayed')
    await waitForNoticeResponse(queryClient)
    expect(queryNotice()).not.toBeInTheDocument()
    expect(await findNotice()).toBeInTheDocument()
  })

  it('화면이 띠를 끼우면 카드는 숨고, 띠를 닫으면 카드도 다시 뜨지 않는다', async () => {
    const user = userEvent.setup()
    const { router } = await renderProbe('/band')
    const band = await findNotice()
    expect(band).toHaveAttribute('data-notice-snackbar', 'band')
    expect(screen.getAllByRole('complementary', { name: '공지' })).toHaveLength(
      1,
    )

    await user.click(within(band).getByRole('button', { name: '공지 닫기' }))
    expect(queryNotice()).not.toBeInTheDocument()

    await act(() => router.navigate({ to: '/' }))
    expect(await screen.findByText('일반 화면')).toBeInTheDocument()
    expect(queryNotice()).not.toBeInTheDocument()
  })

  it('일시 알림이 공지 카드와 가로로 겹치면 카드는 알림 막대 위 12px로 비켜 올라가고, 알림이 닫히면 제자리로 돌아온다', async () => {
    const user = userEvent.setup()
    stubLayout({ barLeft: 420 })
    await renderProbe('/snackbar')
    const card = await findNotice()
    expect(card.style.transform).toBe('')

    await user.click(screen.getByRole('button', { name: '알림 띄우기' }))
    // 카드 아래 끝(창 아래 768)을 막대 위 끝(700)보다 12px 위(688)로 — 80px 올린다.
    expect(card.style.transform).toBe('translateY(-80px)')

    await user.click(screen.getByRole('button', { name: '확인' }))
    expect(card.style.transform).toBe('')
  })

  it('일시 알림이 공지 카드와 가로로 겹치지 않으면(넓은 화면) 카드는 제자리다', async () => {
    const user = userEvent.setup()
    stubLayout({ barLeft: 500 })
    await renderProbe('/snackbar')
    const card = await findNotice()

    await user.click(screen.getByRole('button', { name: '알림 띄우기' }))
    expect(screen.getByRole('status')).toHaveTextContent('저장하지 못했어요')
    expect(card.style.transform).toBe('')
  })
})

/**
 * jsdom에는 배치가 없다 — 공지 카드와 일시 알림 막대의 창 기준 자리만 정해 준다. 카드는 왼쪽 24·폭 400(오른쪽 끝
 * 424)이고 아래 끝이 창 아래(768 — jsdom은 자리 클래스의 `bottom`을 모르니 0으로 읽는다)다. 막대는 위 끝 700·폭
 * 440이고 왼쪽 끝을 시험이 고른다(420이면 카드와 4px 겹치는 폭 1280 무렵, 500이면 안 겹치는 폭 1440 무렵).
 */
function stubLayout({ barLeft }: { barLeft: number }) {
  vi.spyOn(HTMLElement.prototype, 'getBoundingClientRect').mockImplementation(
    function (this: HTMLElement) {
      if (this.dataset.noticeSnackbar === 'floating')
        return { top: 704, bottom: 768, left: 24, right: 424 } as DOMRect
      if (this.parentElement?.getAttribute('role') === 'status')
        return {
          top: 700,
          bottom: 752,
          left: barLeft,
          right: barLeft + 440,
        } as DOMRect
      return { top: 0, bottom: 0, left: 0, right: 0 } as DOMRect
    },
  )
}
