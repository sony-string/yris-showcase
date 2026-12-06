import { afterEach, describe, expect, it, vi } from 'vitest'
import { act, screen, waitFor, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { http, HttpResponse } from 'msw'
import { server } from '@/mocks/server'
import { setMockSignedIn } from '@/mocks/handlers'
import { MOCK_BLOCKED_USERS, setMockBlockedUsers } from '@/mocks/blocked-users'
import { renderApp } from '@/test/test-utils'
import { COWATCH_API_BASE_URL } from '@/lib/cowatch-launch'
import type { BlockedUser } from '@/schemas/blocked-users'
import ko from '@/locales/ko.json'

/**
 * 프로필 차단 목록 구역 — SPEC-FDH-243-block-list §4 케이스 11~23 (→FR-9 · FR-11 · US-6 · US-7).
 *
 * 목 기본 목록은 3명이고(`mocks/blocked-users.ts`) 해제 · 차단 목이 그 목록을 실제로 바꾼다.
 */

const PROFILES = '/v1/blocked-users/profiles'
const [FIRST, SECOND, THIRD] = MOCK_BLOCKED_USERS

const requests: { method: string; origin: string; path: string }[] = []

server.events.on('request:start', ({ request }) => {
  const url = new URL(request.url)
  requests.push({
    method: request.method,
    origin: url.origin,
    path: url.pathname,
  })
})

afterEach(() => {
  requests.length = 0
  vi.useRealTimers()
})

function sent(method: string, path: string) {
  return requests.filter((r) => r.method === method && r.path === path)
}

function userPath(user: BlockedUser) {
  return `/v1/blocked-users/${user.userId}`
}

function problem(status: number, type = 'about:blank') {
  return HttpResponse.json(
    { type, title: type, status, detail: type },
    { status },
  )
}

/** 응답을 붙잡아 두는 문 — 요청 중 모습을 본 뒤 `open()`으로 흘려보낸다. */
function gate() {
  let open = () => {}
  const opened = new Promise<void>((resolve) => {
    open = resolve
  })
  return { opened, open }
}

function users(count: number): BlockedUser[] {
  return Array.from({ length: count }, (_, index) => ({
    userId: `00000000-0000-7000-8000-${String(index).padStart(12, '0')}`,
    nickname: `사용자${index + 1}`,
    nicknameCode: String(index + 1).padStart(6, '0'),
  }))
}

async function renderBlockedSection() {
  setMockSignedIn(true)
  const rendered = await renderApp({ initialPath: '/profile' })
  const region = await screen.findByRole('region', {
    name: ko['profile.section.blocked'],
  })
  return { ...rendered, blocked: within(region), user: userEvent.setup() }
}

async function renderBlockedRows() {
  const rendered = await renderBlockedSection()
  await rendered.blocked.findAllByRole('listitem')
  return rendered
}

function unblockName(user: BlockedUser) {
  return `${user.nickname ?? ko['profile.blocked.unknownUser']} 차단 해제`
}

function reblockName(user: BlockedUser) {
  return `${user.nickname ?? ko['profile.blocked.unknownUser']} 다시 차단`
}

function moreName(count: number) {
  return ko['profile.blocked.more'].replace('{{count}}', String(count))
}

describe('구역 표시', () => {
  it('목록이 1명 이상이면 받은 순서대로 행마다 닉네임 · #을 붙인 식별 코드 · 「해제」 버튼을 그리고 카드 맨 아래에 안내를 보인다', async () => {
    const { blocked } = await renderBlockedRows()

    // 「프로필 정보」와 「계정 관리」 사이다.
    const titles = screen
      .getAllByRole('heading', { level: 2 })
      .map((heading) => heading.textContent)
    expect(
      titles.slice(titles.indexOf(ko['profile.section.profile'])),
    ).toStrictEqual([
      ko['profile.section.profile'],
      ko['profile.section.blocked'],
      ko['profile.section.manage'],
    ])

    const rows = blocked.getAllByRole('listitem')
    expect(rows).toHaveLength(3)
    MOCK_BLOCKED_USERS.forEach((user, index) => {
      expect(rows[index]).toHaveTextContent(String(user.nickname))
      expect(rows[index]).toHaveTextContent(`#${user.nicknameCode}`)
      expect(
        within(rows[index]).getByRole('button', { name: unblockName(user) }),
      ).toHaveTextContent(ko['profile.blocked.unblock'])
    })
    expect(blocked.getByText(ko['profile.blocked.notice'])).toBeVisible()

    // 프로필 조회와 별개인 요청 하나가 cowatch 주소로 나간다.
    expect(sent('GET', PROFILES)).toHaveLength(1)
    expect(sent('GET', PROFILES)[0].origin).toBe(COWATCH_API_BASE_URL)
  })

  it('목록이 비었으면 「차단한 사용자가 없어요.」만 보인다', async () => {
    setMockBlockedUsers([])
    const { blocked } = await renderBlockedSection()

    expect(await blocked.findByText(ko['profile.blocked.empty'])).toBeVisible()
    expect(blocked.queryByText(ko['profile.blocked.notice'])).toBeNull()
    expect(blocked.queryAllByRole('listitem')).toHaveLength(0)
  })

  it('행의 nickname이 null이면 닉네임 자리에 「알 수 없는 사용자」를 보이고 식별 코드는 그리지 않는다. 「해제」 버튼은 그대로 둔다', async () => {
    const unknown = { ...SECOND, nickname: null, nicknameCode: null }
    setMockBlockedUsers([FIRST, unknown, THIRD])
    const { blocked, user } = await renderBlockedRows()

    const row = blocked.getAllByRole('listitem')[1]
    expect(row).toHaveTextContent(ko['profile.blocked.unknownUser'])
    expect(row).not.toHaveTextContent('#')

    await user.click(
      within(row).getByRole('button', { name: unblockName(unknown) }),
    )

    expect(
      await within(row).findByText(ko['profile.blocked.released']),
    ).toBeVisible()
    expect(sent('DELETE', userPath(unknown))).toHaveLength(1)
  })

  it('목록 조회가 실패하면 이 구역 카드에만 실패 안내와 「다시 시도」를 보이고 다른 구역은 그대로 둔다. 「다시 시도」는 목록을 다시 받는다', async () => {
    let isDown = true
    server.use(
      // 꺼져 있는 동안만 가로채고, 되살아나면 기본 목으로 흘려보낸다.
      http.get(`*${PROFILES}`, () => (isDown ? problem(503) : undefined)),
    )
    const { blocked, user } = await renderBlockedSection()

    // 5xx는 한 번 다시 보낸 뒤에 실패로 확정된다(재시도 간격 1초).
    const alert = await blocked.findByRole('alert', {}, { timeout: 4_000 })
    expect(alert).toHaveTextContent(ko['common.error.temporary'])
    for (const key of [
      'profile.section.account',
      'profile.section.profile',
      'profile.section.manage',
    ] as const) {
      expect(screen.getByRole('region', { name: ko[key] })).toBeVisible()
    }

    isDown = false
    await user.click(blocked.getByRole('button', { name: ko['common.retry'] }))

    expect(await blocked.findAllByRole('listitem')).toHaveLength(3)
  })
})

describe('해제와 다시 차단', () => {
  it('「해제」를 누르면 확인 없이 DELETE를 보내고 응답이 올 때까지 버튼을 「해제 중」으로 바꿔 누르지 못하게 하며, 200이면 행을 지우지 않고 그 자리에서 해제됨 행으로 바꾼다', async () => {
    const hold = gate()
    server.use(
      http.delete('*/v1/blocked-users/:userId', async () => {
        await hold.opened
        return undefined
      }),
    )
    const { blocked, user } = await renderBlockedRows()
    const row = blocked.getAllByRole('listitem')[1]

    await user.click(
      within(row).getByRole('button', { name: unblockName(SECOND) }),
    )

    const pending = within(row).getByRole('button', {
      name: unblockName(SECOND),
    })
    expect(pending).toHaveTextContent(ko['profile.blocked.unblocking'])
    expect(pending).toBeDisabled()
    expect(screen.queryByRole('alertdialog')).toBeNull()
    expect(screen.queryByRole('dialog')).toBeNull()

    hold.open()

    expect(
      await within(row).findByText(ko['profile.blocked.released']),
    ).toBeVisible()
    expect(
      within(row).getByRole('button', { name: reblockName(SECOND) }),
    ).toHaveTextContent(ko['profile.blocked.reblock'])
    expect(sent('DELETE', userPath(SECOND))).toHaveLength(1)
    // 행 수 · 순서 그대로다.
    expect(
      blocked
        .getAllByRole('listitem')
        .map((item, index) =>
          item.textContent.includes(String(MOCK_BLOCKED_USERS[index].nickname)),
        ),
    ).toStrictEqual([true, true, true])
  })

  it('해제됨 행의 「다시 차단」을 누르면 PUT을 보내고(요청 중 버튼은 「차단 중」), 200이면 행을 해제 전 모습으로 되돌린다', async () => {
    const hold = gate()
    server.use(
      http.put('*/v1/blocked-users/:userId', async () => {
        await hold.opened
        return undefined
      }),
    )
    const { blocked, user } = await renderBlockedRows()
    const row = blocked.getAllByRole('listitem')[1]
    await user.click(
      within(row).getByRole('button', { name: unblockName(SECOND) }),
    )

    await user.click(
      await within(row).findByRole('button', { name: reblockName(SECOND) }),
    )

    const pending = within(row).getByRole('button', {
      name: reblockName(SECOND),
    })
    expect(pending).toHaveTextContent(ko['profile.blocked.reblocking'])
    expect(pending).toBeDisabled()

    hold.open()

    expect(
      await within(row).findByRole('button', { name: unblockName(SECOND) }),
    ).toHaveTextContent(ko['profile.blocked.unblock'])
    expect(within(row).queryByText(ko['profile.blocked.released'])).toBeNull()
    expect(sent('PUT', userPath(SECOND))).toHaveLength(1)
  })

  it('DELETE가 200이 아니면 행을 바꾸지 않고 행 아래에 해제 실패 문구를 보인다. 실패 문구가 있는 행의 버튼을 다시 누르면 문구를 지우고 요청을 다시 보낸다', async () => {
    const hold = gate()
    let attempts = 0
    server.use(
      http.delete('*/v1/blocked-users/:userId', async () => {
        attempts += 1
        if (attempts === 1) return problem(500)
        await hold.opened
        return undefined
      }),
    )
    const { blocked, user } = await renderBlockedRows()
    const row = blocked.getAllByRole('listitem')[0]

    await user.click(
      within(row).getByRole('button', { name: unblockName(FIRST) }),
    )

    expect(
      await within(row).findByText(ko['profile.blocked.unblockFailed']),
    ).toBeVisible()
    const button = within(row).getByRole('button', { name: unblockName(FIRST) })
    expect(button).toHaveTextContent(ko['profile.blocked.unblock'])
    expect(within(row).queryByText(ko['profile.blocked.released'])).toBeNull()

    await user.click(button)

    expect(
      within(row).queryByText(ko['profile.blocked.unblockFailed']),
    ).toBeNull()
    await waitFor(() => expect(sent('DELETE', userPath(FIRST))).toHaveLength(2))
    hold.open()
    expect(
      await within(row).findByText(ko['profile.blocked.released']),
    ).toBeVisible()
  })

  it('PUT이 409 chat-block-list-full이면 행을 해제됨으로 두고 「차단 목록이 가득 찼어요.」를 보인다', async () => {
    server.use(
      http.put('*/v1/blocked-users/:userId', () =>
        problem(409, 'chat-block-list-full'),
      ),
    )
    const { blocked, user } = await renderBlockedRows()
    const row = blocked.getAllByRole('listitem')[2]
    await user.click(
      within(row).getByRole('button', { name: unblockName(THIRD) }),
    )

    await user.click(
      await within(row).findByRole('button', { name: reblockName(THIRD) }),
    )

    expect(
      await within(row).findByText(ko['profile.blocked.full']),
    ).toBeVisible()
    expect(within(row).getByText(ko['profile.blocked.released'])).toBeVisible()
    expect(
      within(row).getByRole('button', { name: reblockName(THIRD) }),
    ).toHaveTextContent(ko['profile.blocked.reblock'])
  })

  it('PUT의 그 밖의 실패는 행을 해제됨으로 두고 차단 실패 문구를 보인다', async () => {
    server.use(http.put('*/v1/blocked-users/:userId', () => problem(500)))
    const { blocked, user } = await renderBlockedRows()
    const row = blocked.getAllByRole('listitem')[2]
    await user.click(
      within(row).getByRole('button', { name: unblockName(THIRD) }),
    )

    await user.click(
      await within(row).findByRole('button', { name: reblockName(THIRD) }),
    )

    expect(
      await within(row).findByText(ko['profile.blocked.blockFailed']),
    ).toBeVisible()
    expect(within(row).getByText(ko['profile.blocked.released'])).toBeVisible()
  })

  it('화면을 떠났다 돌아오면 새로 받은 목록만 그린다. 해제한 사람의 행은 없다', async () => {
    const { blocked, router, user } = await renderBlockedRows()
    await user.click(blocked.getByRole('button', { name: unblockName(SECOND) }))
    await blocked.findByText(ko['profile.blocked.released'])

    await act(async () => {
      await router.navigate({ to: '/' })
    })
    await act(async () => {
      await router.navigate({ to: '/profile' })
    })

    const returned = within(
      await screen.findByRole('region', {
        name: ko['profile.section.blocked'],
      }),
    )
    await waitFor(() =>
      expect(returned.getAllByRole('listitem')).toHaveLength(2),
    )
    expect(returned.queryByText(String(SECOND.nickname))).toBeNull()
    expect(returned.queryByText(ko['profile.blocked.released'])).toBeNull()
    expect(sent('GET', PROFILES)).toHaveLength(2)
  })

  it('머무는 동안에는(창 포커스 · 네트워크 재연결 포함) 목록을 다시 받지 않는다', async () => {
    // 시계만 가짜로 둔다 — 받은 목록이 낡았다고 판정될 만큼 시간을 보낸 뒤에도 다시 받지 않아야 한다.
    vi.useFakeTimers({ toFake: ['Date'] })
    const { blocked, user } = await renderBlockedRows()
    await user.click(blocked.getByRole('button', { name: unblockName(SECOND) }))
    await blocked.findByText(ko['profile.blocked.released'])
    vi.setSystemTime(Date.now() + 10 * 60_000)

    act(() => {
      window.dispatchEvent(new Event('visibilitychange'))
      window.dispatchEvent(new Event('offline'))
      window.dispatchEvent(new Event('online'))
    })
    // 다시 받았다면 이 사이에 요청이 나간다.
    await act(() => new Promise((resolve) => setTimeout(resolve, 50)))

    expect(sent('GET', PROFILES)).toHaveLength(1)
    expect(blocked.getByText(ko['profile.blocked.released'])).toBeVisible()
    expect(blocked.getAllByRole('listitem')).toHaveLength(3)
  })
})

describe('더 보기', () => {
  it('목록이 5명을 넘으면 앞의 5명만 그리고 「N명 더 보기」를 둔다. 누르면 N명을 더 그리고 남은 사람이 없으면 버튼을 없앤다', async () => {
    setMockBlockedUsers(users(48))
    const { blocked, user } = await renderBlockedRows()

    expect(blocked.getAllByRole('listitem')).toHaveLength(5)

    await user.click(blocked.getByRole('button', { name: moreName(20) }))
    expect(blocked.getAllByRole('listitem')).toHaveLength(25)

    await user.click(blocked.getByRole('button', { name: moreName(20) }))
    expect(blocked.getAllByRole('listitem')).toHaveLength(45)

    await user.click(blocked.getByRole('button', { name: moreName(3) }))
    expect(blocked.getAllByRole('listitem')).toHaveLength(48)
    expect(blocked.queryByRole('button', { name: /더 보기/ })).toBeNull()
  })

  it('목록이 5명이면 「N명 더 보기」가 없다', async () => {
    setMockBlockedUsers(users(5))
    const { blocked } = await renderBlockedRows()

    expect(blocked.getAllByRole('listitem')).toHaveLength(5)
    expect(blocked.queryByRole('button', { name: /더 보기/ })).toBeNull()
  })

  it('목록이 6명이면 5명 아래에 「1명 더 보기」를 둔다', async () => {
    setMockBlockedUsers(users(6))
    const { blocked } = await renderBlockedRows()

    expect(blocked.getAllByRole('listitem')).toHaveLength(5)
    expect(blocked.getByRole('button', { name: moreName(1) })).toBeVisible()
  })
})
