import { afterEach, describe, expect, it, vi } from 'vitest'
import { screen, waitFor, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { http, HttpResponse } from 'msw'
import { server } from '@/mocks/server'
import { readStored, STORAGE_KEYS } from '@/lib/storage'
import { useAuthStore } from '@/stores/auth-store'
import { renderApp } from '@/test/test-utils'
import {
  openEpisodeDialog,
  openRecallPanel,
  RECALL_ANIME_ID,
  seedMemo,
  signInAs,
} from '@/test/recall'
import ko from '@/locales/ko.json'

/**
 * 회차 선택 모달의 추론 패널 자리 (SPEC-FDH-112-web §2.1·§2.2·§2.12 · 케이스 2·4·5·104~114).
 *
 * 모달 자체의 폼 동작은 `EpisodePickerHost.test.tsx`(SPEC-FDH-26-episode-dialog)가 본다. 말풍선 자리·링 움직임·탭
 * 자리 고정은 jsdom이 레이아웃·CSS를 계산하지 않아 E2E(`e2e/episode-recall.spec.ts` 케이스 115~119)가 본다.
 */

afterEach(() => {
  vi.useRealTimers()
  vi.restoreAllMocks()
})

function sceneTab(dialog: HTMLElement): HTMLElement {
  return within(dialog).getByRole('tab', { name: ko['recall.tab.scene'] })
}

function pickTab(dialog: HTMLElement): HTMLElement {
  return within(dialog).getByRole('tab', { name: ko['recall.tab.pick'] })
}

function dialogClose(dialog: HTMLElement): HTMLElement {
  return within(dialog).getByRole('button', {
    name: ko['episodeDialog.close'],
  })
}

/** 말풍선의 ✕ — 말풍선은 창 애니메이션이 끝난 뒤(jsdom에선 한 박자 뒤) 보인다. */
function findCoachmarkClose(dialog: HTMLElement): Promise<HTMLElement> {
  return within(dialog).findByRole('button', {
    name: ko['recall.coachmark.close'],
  })
}

function coachmarkTitle(): HTMLElement | null {
  return screen.queryByText(ko['recall.coachmark.title'])
}

function hasRing(tab: HTMLElement): boolean {
  return tab.querySelector('.border-brand-violet') !== null
}

/** 데이터 영역에 쌓인 `chat_open` 매개변수. */
function chatOpenEvents(): unknown[] {
  return (window.dataLayer ?? []).flatMap((entry) =>
    typeof entry === 'object' &&
    entry !== null &&
    'event' in entry &&
    entry.event === 'chat_open' &&
    'event_params' in entry
      ? [entry.event_params]
      : [],
  )
}

async function closeAndReopen(user: ReturnType<typeof userEvent.setup>) {
  await user.click(dialogClose(screen.getByRole('dialog')))
  await waitFor(() => expect(screen.queryByRole('dialog')).toBeNull())
  await user.click(
    screen.getAllByRole('button', { name: '가이드 보기' })[0] as HTMLElement,
  )
  return screen.findByRole('dialog')
}

describe('모달 자리 (§2.1)', () => {
  it('케이스 2 — 모달 폭은 min(720px, calc(100vw - 2rem))이고 표지 칸은 그대로다', async () => {
    const { dialog, user } = await openEpisodeDialog()

    // Astryx Dialog는 폭을 인라인 스타일(stylex 동적 값)로 싣는다.
    const sized = [dialog, ...dialog.querySelectorAll<HTMLElement>('[style]')]
    expect(
      sized.some((element) =>
        element
          .getAttribute('style')
          ?.includes('min(720px, calc(100vw - 2rem))'),
      ),
    ).toBe(true)
    // 표지 칸(240px — sm:w-60)은 폼·패널 어느 쪽이든 남는다.
    const cover = dialog.querySelector('img')
    expect(cover?.parentElement).toHaveClass('sm:w-60')
    await user.click(sceneTab(dialog))
    await within(dialog).findByRole('region', { name: ko['recall.title'] })
    expect(dialog.querySelector('img')?.parentElement).toHaveClass('sm:w-60')
  })

  it('모달 높이는 폼·패널 어느 쪽이든 같은 오른쪽 칸 높이로 고정되고 패널은 대화 목록만 스크롤한다', async () => {
    const { dialog, user } = await openEpisodeDialog()

    // jsdom에는 레이아웃이 없다 — 높이 규칙(클래스)과 모달 maxHeight를 본다. 실제 높이가 대화
    // 길이·상태 띠와 무관한지는 브라우저에서 확인했다.
    const sized = [dialog, ...dialog.querySelectorAll<HTMLElement>('[style]')]
    expect(
      sized.some((element) =>
        element.getAttribute('style')?.includes('calc(100dvh - 2rem)'),
      ),
    ).toBe(true)
    const confirm = await within(dialog).findByRole('button', {
      name: ko['episodeDialog.confirm'],
    })
    const column = confirm.closest('[role="tabpanel"]')?.parentElement
    expect(column).toHaveClass(
      'h-[min(30rem,calc(100dvh-14rem))]',
      'sm:h-[min(30rem,calc(100dvh-4rem))]',
    )

    await user.click(sceneTab(dialog))
    const panel = await within(dialog).findByRole('region', {
      name: ko['recall.title'],
    })
    // 폼과 패널이 같은 칸 안에서 바뀐다 — 높이를 쥔 칸과 맨 위 탭은 그대로다.
    expect(panel.closest('[role="tabpanel"]')?.parentElement).toBe(column)
    expect(within(column as HTMLElement).getByRole('tablist')).toBeVisible()
    expect(panel.querySelector('[aria-live]')).toHaveClass(
      'min-h-0',
      'flex-1',
      'overflow-y-auto',
    )
  })

  it('닫기 ✕는 폼·패널 모두 같은 「닫기」 칩이고 다크 모드에서도 보이는 accent 토큰 쌍을 쓴다', async () => {
    const { dialog, user } = await openEpisodeDialog()

    // bg-inverted·text-on-dark는 다크에서 흰 배경에 흰 X가 된다 — 모드마다 뒤집히는 accent 쌍이다.
    const formClose = dialogClose(dialog)
    expect(formClose).toHaveClass('bg-accent', 'text-on-accent')

    await user.click(sceneTab(dialog))
    await within(dialog).findByRole('region', { name: ko['recall.title'] })
    // 패널에 따로 ✕를 두지 않는다 — 같은 칩이 같은 자리에 남는다.
    expect(
      within(dialog).getAllByRole('button', {
        name: ko['episodeDialog.close'],
      }),
    ).toHaveLength(1)
    expect(dialogClose(dialog)).toBe(formClose)

    await user.click(formClose)
    await waitFor(() => expect(screen.queryByRole('dialog')).toBeNull())
  })

  it.each([
    ['로그인', 'uid-a'],
    ['비로그인', null],
  ] as const)(
    '케이스 104 — 모달을 열면(%s) 탭 2개가 보이고 [회차 직접 고르기]가 고른 상태로 폼이며 CTA 아래 글자 진입점이 없다',
    async (_, uid) => {
      const { dialog } = await openEpisodeDialog({ uid })

      const tablist = within(dialog).getByRole('tablist')
      expect(within(tablist).getAllByRole('tab')).toHaveLength(2)
      expect(pickTab(dialog)).toHaveAttribute('aria-selected', 'true')
      expect(sceneTab(dialog)).toHaveAttribute('aria-selected', 'false')
      // 내용 칸은 고른 탭을 이름으로 쓴다.
      expect(
        within(dialog).getByRole('tabpanel', { name: ko['recall.tab.pick'] }),
      ).toBeInTheDocument()
      await within(dialog).findByRole('button', {
        name: ko['episodeDialog.confirm'],
      })
      expect(dialog.textContent).not.toContain('앗, 어디까지 봤더라?')
    },
  )

  it.each([
    ['로딩 중', () => new Promise<never>(() => {})],
    ['오류', () => HttpResponse.json({}, { status: 500 })],
  ] as const)(
    '케이스 104 — 회차 목록이 %s이어도 탭 2개가 보인다',
    async (_, reply) => {
      server.use(http.get('*/v1/anime/:animeId/episodes', reply))
      const { dialog } = await openEpisodeDialog()

      expect(within(dialog).getAllByRole('tab')).toHaveLength(2)
      expect(pickTab(dialog)).toHaveAttribute('aria-selected', 'true')
    },
  )

  it('케이스 105 — [장면으로 찾기]를 누르면 chat_open 1건, 패널에서 다시 눌러도 추가 0건이고 화면은 그대로다', async () => {
    const before = chatOpenEvents().length
    const { dialog, user } = await openEpisodeDialog()

    await user.click(sceneTab(dialog))
    const panel = await within(dialog).findByRole('region', {
      name: ko['recall.title'],
    })
    expect(chatOpenEvents().slice(before)).toEqual([
      { chat_type: 'recall', anime_id: RECALL_ANIME_ID },
    ])
    expect(sceneTab(dialog)).toHaveAttribute('aria-selected', 'true')

    await user.click(sceneTab(dialog))
    expect(chatOpenEvents().slice(before)).toHaveLength(1)
    expect(
      within(dialog).getByRole('region', { name: ko['recall.title'] }),
    ).toBe(panel)
  })

  it('탭은 화살표·Home·End로 초점을 옮기고 Enter로 고른다', async () => {
    const { dialog, user } = await openEpisodeDialog()

    pickTab(dialog).focus()
    await user.keyboard('{ArrowRight}')
    expect(sceneTab(dialog)).toHaveFocus()
    // 화살표로 지나가기만 해서는 패널이 열리지 않는다(수동 활성화).
    expect(pickTab(dialog)).toHaveAttribute('aria-selected', 'true')
    await user.keyboard('{Home}')
    expect(pickTab(dialog)).toHaveFocus()
    await user.keyboard('{End}')
    expect(sceneTab(dialog)).toHaveFocus()

    await user.keyboard('{Enter}')
    expect(
      await within(dialog).findByRole('region', { name: ko['recall.title'] }),
    ).toBeInTheDocument()
    expect(sceneTab(dialog)).toHaveAttribute('aria-selected', 'true')
    // 고른 탭만 탭 순서에 든다.
    expect(sceneTab(dialog)).toHaveAttribute('tabindex', '0')
    expect(pickTab(dialog)).toHaveAttribute('tabindex', '-1')
  })
})

describe('로그인 (§2.2)', () => {
  it('케이스 4 — 비로그인 패널의 [로그인]은 회차 모달을 닫은 뒤 로그인 창을 열고, 두 대화상자가 함께 열린 순간이 없다', async () => {
    const { user, panel } = await openRecallPanel({ uid: null })
    let maxOpenDialogs = 0
    const observer = new MutationObserver(() => {
      maxOpenDialogs = Math.max(
        maxOpenDialogs,
        document.querySelectorAll('dialog[open]').length,
      )
    })
    observer.observe(document.body, {
      subtree: true,
      childList: true,
      attributes: true,
      attributeFilter: ['open'],
    })

    await user.click(
      within(panel).getByRole('button', { name: ko['recall.login.signIn'] }),
    )

    // 로그인 창(Default 상태)이 떴다 — 회차 모달의 패널은 사라졌다.
    expect(
      await screen.findByRole('button', { name: ko['auth.login.google'] }),
    ).toBeInTheDocument()
    expect(
      screen.queryByRole('region', { name: ko['recall.title'] }),
    ).toBeNull()
    await waitFor(() =>
      expect(document.querySelectorAll('dialog[open]')).toHaveLength(1),
    )
    observer.disconnect()
    expect(maxOpenDialogs).toBe(1)
  })

  it('케이스 5 — 비로그인 패널의 [직접 고르기]는 폼으로 돌아가고 [회차 직접 고르기] 탭이 고른 상태다', async () => {
    const { user, panel, dialog } = await openRecallPanel({ uid: null })

    await user.click(
      within(panel).getByRole('button', {
        name: ko['recall.login.pickEpisode'],
      }),
    )

    expect(
      within(dialog).queryByRole('region', { name: ko['recall.title'] }),
    ).toBeNull()
    expect(pickTab(dialog)).toHaveAttribute('aria-selected', 'true')
    // 누른 버튼이 사라지므로 초점은 첫 탭으로 간다.
    expect(pickTab(dialog)).toHaveFocus()
  })
})

describe('첫 방문 말풍선 (§2.12)', () => {
  it.each([
    ['회원', 'uid-a'],
    ['비회원', null],
  ] as const)(
    '케이스 107 — 닫힘 기록이 없으면(%s) 말풍선 제목·보조 줄과 「안내 닫기」 ✕가 뜨고 강조 링은 [장면으로 찾기]에만 있다',
    async (_, uid) => {
      const { dialog } = await openEpisodeDialog({ uid })

      expect(await findCoachmarkClose(dialog)).toBeVisible()
      expect(coachmarkTitle()).toBeInTheDocument()
      expect(screen.getByText(ko['recall.coachmark.hint'])).toBeInTheDocument()
      expect(hasRing(sceneTab(dialog))).toBe(true)
      expect(hasRing(pickTab(dialog))).toBe(false)
      // 두 줄은 가리키는 탭의 설명으로 읽힌다 — 말풍선은 초점을 가져가지 않는다.
      expect(sceneTab(dialog)).toHaveAccessibleDescription(
        `${ko['recall.coachmark.title']} ${ko['recall.coachmark.hint']}`,
      )
      expect(await findCoachmarkClose(dialog)).not.toHaveFocus()
    },
  )

  it('케이스 108 — 말풍선 ✕를 누르면 말풍선만 사라지고 모달은 열린 채이며 기록이 남아 다시 열어도 뜨지 않는다', async () => {
    const { dialog, user } = await openEpisodeDialog()

    await user.click(await findCoachmarkClose(dialog))

    expect(coachmarkTitle()).toBeNull()
    expect(hasRing(sceneTab(dialog))).toBe(false)
    expect(screen.getByRole('dialog')).toBe(dialog)
    expect(readStored(STORAGE_KEYS.recallCoachmark)).toBe('done')
    // ✕가 사라지므로 초점은 가리키던 탭으로 간다.
    expect(sceneTab(dialog)).toHaveFocus()

    const reopened = await closeAndReopen(user)
    expect(sceneTab(reopened)).toBeInTheDocument()
    expect(coachmarkTitle()).toBeNull()
  })

  it('케이스 109 — [장면으로 찾기]를 열면 말풍선이 끝나 폼으로 돌아와도 다시 열어도 뜨지 않는다', async () => {
    const { dialog, user } = await openEpisodeDialog()
    await findCoachmarkClose(dialog)

    await user.click(sceneTab(dialog))
    await within(dialog).findByRole('region', { name: ko['recall.title'] })
    expect(coachmarkTitle()).toBeNull()
    expect(readStored(STORAGE_KEYS.recallCoachmark)).toBe('done')

    await user.click(pickTab(dialog))
    expect(coachmarkTitle()).toBeNull()
    expect(hasRing(sceneTab(dialog))).toBe(false)

    await closeAndReopen(user)
    expect(coachmarkTitle()).toBeNull()
  })

  it('케이스 110 — 닫힘 기록이 없어도 복구 정보로 패널이 바로 열리면 말풍선이 없고 기록이 남는다', async () => {
    seedMemo()

    const { dialog } = await openEpisodeDialog()

    expect(
      within(dialog).getByRole('region', { name: ko['recall.title'] }),
    ).toBeInTheDocument()
    expect(sceneTab(dialog)).toHaveAttribute('aria-selected', 'true')
    expect(coachmarkTitle()).toBeNull()
    await waitFor(() =>
      expect(readStored(STORAGE_KEYS.recallCoachmark)).toBe('done'),
    )
  })

  it('케이스 111 — 폼 빈 곳·말풍선 본문을 누르거나 10분이 지나도 말풍선은 그대로이고 모달은 열린 채이며 기록이 없다', async () => {
    vi.useFakeTimers({ shouldAdvanceTime: true })
    const { dialog, user } = await openEpisodeDialog({ fakeTimers: true })
    await findCoachmarkClose(dialog)

    await user.click(within(dialog).getByText(ko['episodeDialog.description']))
    await user.click(screen.getByText(ko['recall.coachmark.title']))
    vi.advanceTimersByTime(10 * 60 * 1000)

    expect(await findCoachmarkClose(dialog)).toBeVisible()
    expect(screen.getByRole('dialog')).toBe(dialog)
    expect(readStored(STORAGE_KEYS.recallCoachmark)).toBeNull()
  })

  it('케이스 112 — 말풍선을 닫지 않고 모달을 닫으면 기록이 없어 다시 열 때 또 뜬다', async () => {
    const { dialog, user } = await openEpisodeDialog()
    await findCoachmarkClose(dialog)

    const reopened = await closeAndReopen(user)

    expect(await findCoachmarkClose(reopened)).toBeVisible()
    expect(readStored(STORAGE_KEYS.recallCoachmark)).toBeNull()
  })

  it('케이스 113 — 닫힘 기록이 있는 채 로그아웃해도 기록이 남아 모달을 열면 말풍선이 뜨지 않는다', async () => {
    window.localStorage.setItem(STORAGE_KEYS.recallCoachmark, 'done')
    signInAs()
    await renderApp({ initialPath: '/anime' })
    const user = userEvent.setup()
    await screen.findAllByRole('article')
    await waitFor(() =>
      expect(useAuthStore.getState().accessToken).not.toBeNull(),
    )

    await user.click(await screen.findByRole('button', { name: 'meowing' }))
    await user.click(
      screen.getByRole('menuitem', { name: ko['account.logout'] }),
    )
    await waitFor(() => expect(useAuthStore.getState().accessToken).toBeNull())
    // 같은 일괄 삭제가 지우는 키는 지워졌다 — 말풍선 기록만 예외다.
    expect(readStored(STORAGE_KEYS.profile)).toBeNull()
    expect(readStored(STORAGE_KEYS.recallCoachmark)).toBe('done')

    const viewGuide = screen.getAllByRole('button', { name: '가이드 보기' })[0]
    await waitFor(() => expect(viewGuide).toBeEnabled())
    await user.click(viewGuide as HTMLElement)
    const dialog = await screen.findByRole('dialog')
    expect(sceneTab(dialog)).toBeInTheDocument()
    expect(coachmarkTitle()).toBeNull()
  })

  it('케이스 114 — 저장소를 읽고 쓸 수 없어도 말풍선이 보이고 ✕로 닫히며 오류가 없다', async () => {
    const { getItem, setItem } = Storage.prototype
    vi.spyOn(Storage.prototype, 'getItem').mockImplementation(function (
      this: Storage,
      key: string,
    ) {
      if (key === STORAGE_KEYS.recallCoachmark) throw new Error('blocked')
      return getItem.call(this, key)
    })
    vi.spyOn(Storage.prototype, 'setItem').mockImplementation(function (
      this: Storage,
      key: string,
      value: string,
    ) {
      if (key === STORAGE_KEYS.recallCoachmark) throw new Error('blocked')
      setItem.call(this, key, value)
    })
    const { dialog, user } = await openEpisodeDialog()

    await user.click(await findCoachmarkClose(dialog))

    expect(coachmarkTitle()).toBeNull()
    expect(screen.getByRole('dialog')).toBe(dialog)
  })
})
