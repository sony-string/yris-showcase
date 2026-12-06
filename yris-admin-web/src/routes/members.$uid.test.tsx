import { afterEach, beforeEach, describe, expect, it } from 'vitest'
import { fireEvent, screen, waitFor, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { HttpResponse, http } from 'msw'
import { server } from '@/mocks/server'
import {
  MOCK_GILDONG_UID,
  MOCK_WITHDRAWN_UID,
  mockMemberChangeCount,
  mockMemberNickname,
  resetMemberMocks,
  runMockNicknameChange,
  setMockMemberNickname,
  withdrawMockMember,
} from '@/mocks/member-handlers'
import { useMemberSearchStore } from '@/stores/member-search-store'
import { renderApp, renderAppWithSession } from '@/test/test-utils'

/**
 * 회원 상세·닉네임 변경 (SPEC-FDH-294-admin-fe §4 케이스 21~55·62).
 *
 * 상세 GET 한 번이 열람 기록 한 행이라(SD-5) GET 수를 정확히 센다. 경쟁(그사이 바뀜·탈퇴·응답 없이
 * 커밋됨)은 목 상태를 «다른 사람이 한 일»로 고쳐 두고 화면이 받은 실제 응답으로 본다. 확인창은
 * `test/setup.ts`의 `HTMLDialogElement` 스텁 위에서 돈다.
 *
 * 목 기본값: 상세 대상 `길동01012345678 #507311`(gildong.yris@gmail.com, 인증됨, 가입 2026-09-12,
 * 기록 0건) · 계정 `admin-example`.
 */

interface Recorded {
  method: string
  path: string
  body?: unknown
}

const requests: Recorded[] = []

server.events.on('request:start', async ({ request }) => {
  const { pathname } = new URL(request.url)
  if (!pathname.startsWith('/v1/members')) return
  const entry: Recorded = { method: request.method, path: pathname }
  requests.push(entry)
  if (request.method === 'POST') {
    entry.body = await request
      .clone()
      .json()
      .catch(() => undefined)
  }
})

beforeEach(() => {
  requests.length = 0
  resetMemberMocks()
})

afterEach(() => {
  useMemberSearchStore.getState().reset()
})

const DETAIL_PATH = `/v1/members/${MOCK_GILDONG_UID}`
const CHANGE_PATH = `${DETAIL_PATH}/nickname-changes`
const GILDONG = '길동01012345678 #507311'

function detailGets(path = DETAIL_PATH) {
  return requests.filter(
    (request) => request.method === 'GET' && request.path === path,
  )
}

function changePosts() {
  return requests.filter(
    (request) => request.method === 'POST' && request.path === CHANGE_PATH,
  )
}

/** ProblemDetail — `detail`은 실서버 문구 그대로 싣는다. 화면은 이것으로 가르지 않는다. */
function problem(status: number, type: string, detail = '') {
  return HttpResponse.json({ type, title: type, status, detail }, { status })
}

/** 로컬 시각을 실서버 꼴(마이크로초 6자리 `Instant`)로 — 표시는 분까지만 쓴다. */
function localIso(month: number, day: number, hour: number, minute: number) {
  return new Date(2026, month - 1, day, hour, minute)
    .toISOString()
    .replace(/\.\d{3}Z$/, '.999999Z')
}

/** 처리하지 못한 500 — `type` 없는 Spring 기본 오류 본문(실서버 모양). */
function springDefaultError() {
  return HttpResponse.json(
    {
      timestamp: '2026-10-16T01:00:00.000+00:00',
      status: 500,
      error: 'Internal Server Error',
      path: CHANGE_PATH,
    },
    { status: 500 },
  )
}

/** 상세 응답을 통째로 바꿔 끼운다 — 목 기본 회원의 모양에서 칸만 덮는다. */
function serveDetail(overrides: Record<string, unknown>) {
  server.use(
    http.get('*/v1/members/:uid', () =>
      HttpResponse.json({
        uid: MOCK_GILDONG_UID,
        nickname: '길동01012345678',
        nicknameCode: '507311',
        joinedAt: '2026-09-12T03:00:00Z',
        provider: 'GOOGLE',
        email: 'gildong.yris@gmail.com',
        emailVerified: true,
        nicknameChanges: [],
        ...overrides,
      }),
    ),
  )
}

/** 풀어 줄 때까지 붙잡는 문 — 지나면 `undefined`로 다음 핸들러(목)에 넘긴다. */
function holdRequests(method: 'get' | 'post', path: string) {
  let release: () => void = () => {}
  const gate = new Promise<void>((resolve) => {
    release = resolve
  })
  server.use(
    http[method](path, async () => {
      await gate
      return undefined
    }),
  )
  return () => release()
}

async function renderDetail(uid = MOCK_GILDONG_UID) {
  return renderAppWithSession({ initialPath: `/members/${uid}` })
}

async function findLoaded(name = GILDONG) {
  return screen.findByRole('heading', { level: 1, name })
}

function heading() {
  return screen.getByRole('heading', { level: 1 })
}

function panel() {
  return screen.getByRole('region', { name: '닉네임 바꾸기' })
}

function queryPanel() {
  return screen.queryByRole('region', { name: '닉네임 바꾸기' })
}

function newNickname() {
  return screen.getByRole('textbox', { name: '새 닉네임' }) as HTMLInputElement
}

function reasonField() {
  return screen.getByRole('textbox', { name: '사유' }) as HTMLTextAreaElement
}

function button(name: string) {
  return screen.getByRole('button', { name })
}

function queryButton(name: string) {
  return screen.queryByRole('button', { name })
}

function dialog() {
  return screen.getByRole('dialog')
}

type User = ReturnType<typeof userEvent.setup>

async function openForm(user: User) {
  await user.click(
    within(panel()).getByRole('button', { name: '닉네임 바꾸기' }),
  )
}

async function fill(user: User, nickname: string, reason: string) {
  await user.clear(newNickname())
  if (nickname !== '') await user.type(newNickname(), nickname)
  await user.clear(reasonField())
  if (reason !== '') await user.type(reasonField(), reason)
}

/** 「저장」 → 확인창 「바꾸기」. */
async function saveAndConfirm(user: User) {
  await user.click(button('저장'))
  await user.click(within(dialog()).getByRole('button', { name: '바꾸기' }))
}

function breadcrumbText() {
  return screen.getByText((_, element) =>
    element?.tagName === 'P'
      ? (element.textContent ?? '').startsWith('회원 › ')
      : false,
  ).textContent
}

/** 「요청이 더 나가지 않음」을 볼 때 흘려보낼 짧은 틈. */
async function settle() {
  await new Promise((resolve) => setTimeout(resolve, 50))
}

describe('상세', () => {
  it('케이스 21 · 머리·여섯 항목·빵부스러기·부제 — SD-3 밖 항목 없음', async () => {
    await renderDetail()
    await findLoaded()

    expect(breadcrumbText()).toBe('회원 › 길동01012345678')
    expect(
      screen.getByText('회원 정보 중 닉네임만 바꿀 수 있어요.'),
    ).toBeInTheDocument()

    const info = screen.getByRole('region', { name: '회원 정보' })
    const terms = within(info)
      .getAllByRole('term')
      .map((term) => term.textContent)
    const values = within(info)
      .getAllByRole('definition')
      .map((value) => value.textContent)
    expect(terms).toEqual([
      '회원 식별번호',
      '닉네임',
      '식별 코드',
      '가입일',
      '로그인 수단',
      '이메일',
    ])
    expect(values).toEqual([
      MOCK_GILDONG_UID,
      '길동01012345678',
      '#507311',
      '2026-09-12',
      'Google',
      'gildong.yris@gmail.com인증됨',
    ])
    for (const hidden of ['이름', '생년월일', '성별', '국가']) {
      expect(screen.queryByText(hidden)).not.toBeInTheDocument()
    }
  })

  it('케이스 22 · 미인증 이메일은 「인증 안 됨」, 모르는 로그인 수단은 받은 값 그대로', async () => {
    serveDetail({ emailVerified: false, provider: 'KAKAO' })
    await renderDetail()
    await findLoaded()

    const info = screen.getByRole('region', { name: '회원 정보' })
    expect(within(info).getByText('인증 안 됨')).toBeInTheDocument()
    expect(within(info).getByText('KAKAO')).toBeInTheDocument()
  })

  it('케이스 23 · 상세 응답에 모르는 키(birthDate)면 영역 오류 — 생년월일·닉네임 바꾸기 카드 없음', async () => {
    serveDetail({ birthDate: '2000-01-01' })
    await renderDetail()

    expect(
      await screen.findByText('회원 정보를 불러오지 못했어요.'),
    ).toBeInTheDocument()
    expect(button('회원 상세 다시 시도')).toBeInTheDocument()
    expect(screen.queryByText('2000-01-01')).not.toBeInTheDocument()
    expect(screen.queryByText('생년월일')).not.toBeInTheDocument()
    expect(queryPanel()).not.toBeInTheDocument()
  })

  it('케이스 24 · 응답 전에는 「불러오는 중」만 — 제목 「회원 상세」, 회원 값·카드 없음', async () => {
    const release = holdRequests('get', '*/v1/members/:uid')
    await renderDetail()

    expect(screen.getByText('불러오는 중')).toBeInTheDocument()
    expect(heading()).toHaveTextContent('회원 상세')
    expect(breadcrumbText()).toBe('회원 › 회원 상세')
    expect(screen.queryByText(/길동01012345678/)).not.toBeInTheDocument()
    expect(queryPanel()).not.toBeInTheDocument()

    release()
    await findLoaded()
  })

  it('케이스 25 · 목록 「열기」로 들어오면 상세 GET은 정확히 1회', async () => {
    const user = userEvent.setup()
    await renderAppWithSession({ initialPath: '/members' })
    await user.click(
      await screen.findByRole('link', { name: '길동01012345678 #507311 열기' }),
    )
    await findLoaded()
    await settle()

    expect(detailGets()).toHaveLength(1)
  })

  it('케이스 26 · 다시 들어오면 캐시 없이 한 번 더 받고, 포커스로는 받지 않는다', async () => {
    const user = userEvent.setup()
    await renderDetail()
    await findLoaded()
    expect(detailGets()).toHaveLength(1)

    await user.click(screen.getByRole('link', { name: '회원', current: false }))
    const open = await screen.findByRole('link', {
      name: '길동01012345678 #507311 열기',
    })

    const release = holdRequests('get', '*/v1/members/:uid')
    await user.click(open)
    await waitFor(() => expect(detailGets()).toHaveLength(2))
    // 두 번째 진입도 응답 전에는 회원 값이 없다 — 캐시를 먼저 그리지 않는다.
    expect(screen.getByText('불러오는 중')).toBeInTheDocument()
    expect(heading()).toHaveTextContent('회원 상세')
    release()
    await findLoaded()

    fireEvent.focus(window)
    window.dispatchEvent(new Event('visibilitychange'))
    await settle()
    expect(detailGets()).toHaveLength(2)
  })

  it('케이스 27 · 상세 503은 일시 장애 문구 — 값·카드 없음, 「다시 시도」로 1회 더', async () => {
    const user = userEvent.setup()
    server.use(
      http.get(
        '*/v1/members/:uid',
        () =>
          problem(
            503,
            'upstream-unavailable',
            'database unavailable: CannotCreateTransactionException',
          ),
        {
          once: true,
        },
      ),
    )
    await renderDetail()

    expect(
      await screen.findByText('일시 장애예요. 잠시 후 다시 시도하세요.'),
    ).toBeInTheDocument()
    expect(heading()).toHaveTextContent('회원 상세')
    expect(queryPanel()).not.toBeInTheDocument()
    expect(screen.queryByText('gildong.yris@gmail.com')).not.toBeInTheDocument()

    await user.click(button('회원 상세 다시 시도'))
    await findLoaded()
    expect(detailGets()).toHaveLength(2)
  })

  it('케이스 28 · 없는 회원은 안내와 목록 링크만, 「다시 시도」 없음', async () => {
    await renderDetail('01990000-0000-7000-8000-999999999999')

    expect(await screen.findByText('회원을 찾을 수 없어요')).toBeInTheDocument()
    expect(screen.getByRole('link', { name: '회원 목록으로' })).toHaveAttribute(
      'href',
      '/members',
    )
    expect(queryButton('회원 상세 다시 시도')).not.toBeInTheDocument()
  })

  it('케이스 29 · 탈퇴한 회원은 안내와 목록 링크만 — 제목 「회원 상세」, 부제·항목·기록·카드 없음', async () => {
    await renderDetail(MOCK_WITHDRAWN_UID)

    expect(await screen.findByText('탈퇴한 회원이에요')).toBeInTheDocument()
    expect(
      screen.getByRole('link', { name: '회원 목록으로' }),
    ).toBeInTheDocument()
    expect(heading()).toHaveTextContent('회원 상세')
    expect(
      screen.queryByText('회원 정보 중 닉네임만 바꿀 수 있어요.'),
    ).not.toBeInTheDocument()
    expect(
      screen.queryByRole('region', { name: '회원 정보' }),
    ).not.toBeInTheDocument()
    expect(
      screen.queryByRole('region', { name: '닉네임 변경 기록' }),
    ).not.toBeInTheDocument()
    expect(queryPanel()).not.toBeInTheDocument()
    expect(queryButton('회원 상세 다시 시도')).not.toBeInTheDocument()
    expect(screen.queryByText('left.user@gmail.com')).not.toBeInTheDocument()
  })

  it('케이스 30 · uid가 UUID 꼴이 아니면 요청 없이 없는 페이지', async () => {
    await renderAppWithSession({ initialPath: '/members/abc' })

    expect(
      await screen.findByRole('heading', {
        level: 1,
        name: '페이지를 찾을 수 없습니다',
      }),
    ).toBeInTheDocument()
    expect(requests).toHaveLength(0)
  })
})

describe('닉네임 변경 기록', () => {
  const FIRST = {
    actorName: 'admin-example',
    changedAt: localIso(10, 20, 10, 5),
    beforeNickname: '길동01012345678',
    beforeNicknameCode: '507311',
    afterNickname: '아리스',
    afterNicknameCode: '052781',
    reason: '전화번호 포함',
  }
  const SECOND = {
    actorName: 'admin-example2',
    changedAt: localIso(10, 2, 14, 30),
    beforeNickname: '하늘이실명',
    beforeNicknameCode: '330981',
    afterNickname: '산들바람',
    afterNicknameCode: '771204',
    reason: '실명 포함',
  }

  function historyTable() {
    return screen.getByRole('table', { name: '닉네임 변경 기록' })
  }

  it('케이스 31 · 열 머리 순서·받은 순서 두 행·첫 행 값 · 재변경 안내 없음', async () => {
    serveDetail({
      nickname: '아리스',
      nicknameCode: '052781',
      nicknameChanges: [FIRST, SECOND],
    })
    await renderDetail()
    await findLoaded('아리스 #052781')

    expect(
      within(historyTable())
        .getAllByRole('columnheader')
        .map((head) => head.textContent),
    ).toEqual(['시각', '계정', '바꾸기 전', '바꾼 뒤', '사유'])
    const rows = within(historyTable()).getAllByRole('row').slice(1)
    expect(rows).toHaveLength(2)
    expect(
      within(rows[0])
        .getAllByRole('cell')
        .map((cell) => cell.textContent),
    ).toEqual([
      '2026-10-20 10:05',
      'admin-example',
      '길동01012345678 #507311',
      '아리스 #052781',
      '전화번호 포함',
    ])
    expect(within(rows[1]).getAllByRole('cell')[1]).toHaveTextContent(
      'admin-example2',
    )
    expect(screen.getByText('어드민이 바꾼 기록만 보여요')).toBeInTheDocument()
    expect(
      screen.queryByText('마지막 변경 뒤에 닉네임이 다시 바뀌었어요'),
    ).not.toBeInTheDocument()
  })

  it('케이스 32 · 기록이 없으면 빈 기록 문구 — 표 없음', async () => {
    await renderDetail()
    await findLoaded()

    expect(screen.getByText('어드민이 바꾼 기록이 없어요')).toBeInTheDocument()
    expect(
      screen.queryByRole('table', { name: '닉네임 변경 기록' }),
    ).not.toBeInTheDocument()
  })

  it('케이스 33 · 첫 기록의 바꾼 뒤 값이 지금과 다르면 재변경 안내', async () => {
    serveDetail({
      nickname: '길동01012345678',
      nicknameCode: '771204',
      nicknameChanges: [FIRST],
    })
    await renderDetail()
    await findLoaded('길동01012345678 #771204')

    expect(
      screen.getByText('마지막 변경 뒤에 닉네임이 다시 바뀌었어요'),
    ).toBeInTheDocument()
  })
})

describe('닉네임 바꾸기 카드', () => {
  it('케이스 34 · 진입 때는 제목·설명 두 줄·「닉네임 바꾸기」 버튼만', async () => {
    await renderDetail()
    await findLoaded()

    const card = within(panel())
    expect(
      card.getByRole('heading', { name: '닉네임 바꾸기' }),
    ).toBeInTheDocument()
    expect(card.getByText('규칙을 어긴 닉네임만 바꿔요.')).toBeInTheDocument()
    expect(
      card.getByText('저장하면 식별 코드가 새로 정해져요.'),
    ).toBeInTheDocument()
    expect(card.getByRole('button', { name: '닉네임 바꾸기' })).toBeEnabled()
    expect(
      screen.queryByRole('textbox', { name: '새 닉네임' }),
    ).not.toBeInTheDocument()
    expect(
      screen.queryByRole('textbox', { name: '사유' }),
    ).not.toBeInTheDocument()
  })

  it('케이스 35 · 폼을 열면 버튼 자리에 폼 · 새 닉네임 칸에 포커스 · 사유 0/200 · 저장 꺼짐', async () => {
    const user = userEvent.setup()
    await renderDetail()
    await findLoaded()

    await openForm(user)

    const card = within(panel())
    expect(
      card.queryByRole('button', { name: '닉네임 바꾸기' }),
    ).not.toBeInTheDocument()
    const current = card.getByRole('textbox', { name: '지금 닉네임' })
    expect(current).toHaveTextContent(GILDONG)
    expect(current).toHaveAttribute('aria-readonly', 'true')
    expect(newNickname()).toHaveFocus()
    expect(newNickname()).not.toHaveAttribute('aria-describedby')
    expect(newNickname().value).toBe('')
    expect(card.queryByText(/20자/)).not.toBeInTheDocument()
    expect(card.getByText('사유')).toBeInTheDocument()
    expect(
      card.getByText('회원에게 알릴 사유를 적어 주세요'),
    ).toBeInTheDocument()
    expect(card.getByText('0/200')).toBeInTheDocument()
    // 식별 코드 입력칸은 없다 — 칸은 읽기 전용 하나와 입력 둘뿐이다.
    expect(
      card
        .getAllByRole('textbox')
        .map((box) => box.getAttribute('aria-readonly')),
    ).toEqual(['true', null, null])
    expect(card.getByRole('button', { name: '취소' })).toBeEnabled()
    expect(card.getByRole('button', { name: '저장' })).toBeDisabled()
    expect(card.getByText('사유를 넣어야 저장할 수 있어요')).toBeInTheDocument()
  })

  it('케이스 36 · 「취소」는 요청 없이 폼을 닫고 입력을 지우고 「닉네임 바꾸기」에 포커스', async () => {
    const user = userEvent.setup()
    await renderDetail()
    await findLoaded()
    await openForm(user)
    await fill(user, '아리스', '전화번호 포함')

    await user.click(within(panel()).getByRole('button', { name: '취소' }))

    const reopen = within(panel()).getByRole('button', {
      name: '닉네임 바꾸기',
    })
    expect(reopen).toHaveFocus()
    expect(
      screen.queryByRole('textbox', { name: '새 닉네임' }),
    ).not.toBeInTheDocument()
    expect(changePosts()).toHaveLength(0)

    await user.click(reopen)
    expect(newNickname().value).toBe('')
    expect(reasonField().value).toBe('')
    expect(within(panel()).getByText('0/200')).toBeInTheDocument()
  })
})

describe('닉네임 변경 입력', () => {
  it.each([
    ['아리스', '', false, ['사유를 넣어야 저장할 수 있어요'], false],
    ['아리스', '   ', false, ['사유를 넣어야 저장할 수 있어요'], false],
    [
      '길동01012345678',
      'x',
      false,
      ['지금과 다른 닉네임을 넣어야 저장할 수 있어요'],
      true,
    ],
    [
      '길동01012345678',
      '',
      false,
      [
        '지금과 다른 닉네임을 넣어야 저장할 수 있어요',
        '사유를 넣어야 저장할 수 있어요',
      ],
      true,
    ],
    ['', 'x', false, [], false],
    ['아리스', '전화번호 포함', true, [], false],
  ])(
    '케이스 37·38 · (%s, %s) → 저장 %s · 꺼진 이유 %j · 같은 닉네임 힌트 %s',
    async (nickname, reason, enabled, blocked, same) => {
      const user = userEvent.setup()
      await renderDetail()
      await findLoaded()
      await openForm(user)
      await fill(user, nickname, reason)

      const save = button('저장')
      if (enabled) expect(save).toBeEnabled()
      else expect(save).toBeDisabled()
      const blockedLines = [
        '지금과 다른 닉네임을 넣어야 저장할 수 있어요',
        '사유를 넣어야 저장할 수 있어요',
      ].filter((line) => screen.queryByText(line) !== null)
      expect(blockedLines).toEqual(blocked)
      if (same) {
        expect(screen.getByText('지금 닉네임과 같아요')).toBeInTheDocument()
      } else {
        expect(
          screen.queryByText('지금 닉네임과 같아요'),
        ).not.toBeInTheDocument()
      }
    },
  )

  it('케이스 39 · 사유 201자면 글자 수가 오류색이 되고 상한 문구 · 저장 꺼짐', async () => {
    const user = userEvent.setup()
    await renderDetail()
    await findLoaded()
    await openForm(user)
    await user.type(newNickname(), '아리스')
    await user.click(reasonField())
    await user.paste('가'.repeat(200))

    expect(screen.getByText('200/200')).not.toHaveClass('text-error')
    expect(button('저장')).toBeEnabled()

    await user.type(reasonField(), '가')
    expect(screen.getByText('201/200')).toHaveClass('text-error')
    expect(screen.getByText('사유는 200자까지예요')).toBeInTheDocument()
    expect(button('저장')).toBeDisabled()
  })

  it('케이스 40 · 닉네임 형식은 화면이 검사하지 않는다 — 공백 든 닉네임도 저장이 켜진다', async () => {
    const user = userEvent.setup()
    await renderDetail()
    await findLoaded()
    await openForm(user)
    await fill(user, '아리스 왕자', '공백 포함')

    expect(button('저장')).toBeEnabled()
    expect(
      screen.queryByText(/쓸 수 없는 닉네임|지금 닉네임과 같아요/),
    ).not.toBeInTheDocument()
  })
})

describe('저장', () => {
  it('케이스 41 · 「저장」은 확인창 — 전후 닉네임과 알림 안내, 「취소」·「바꾸기」', async () => {
    const user = userEvent.setup()
    await renderDetail()
    await findLoaded()
    await openForm(user)
    await fill(user, '아리스', '전화번호 포함')

    await user.click(button('저장'))

    const modal = within(dialog())
    expect(
      modal.getByRole('heading', { name: '닉네임을 바꿀까요?' }),
    ).toBeInTheDocument()
    expect(
      modal.getByText(
        '길동01012345678 #507311 → 아리스. 식별 코드는 새로 정해져요. 회원의 계정 이메일로 사유와 이의 신청 방법을 알려야 해요.',
      ),
    ).toBeInTheDocument()
    expect(modal.getByRole('button', { name: '취소' })).toBeInTheDocument()
    expect(modal.getByRole('button', { name: '바꾸기' })).toBeInTheDocument()
  })

  it('케이스 42 · 확인창 「취소」면 요청 없이 폼과 입력값을 둔다', async () => {
    const user = userEvent.setup()
    await renderDetail()
    await findLoaded()
    await openForm(user)
    await fill(user, '아리스', '전화번호 포함')

    await user.click(button('저장'))
    await user.click(within(dialog()).getByRole('button', { name: '취소' }))

    expect(screen.queryByRole('dialog')).not.toBeInTheDocument()
    expect(changePosts()).toHaveLength(0)
    expect(newNickname().value).toBe('아리스')
    expect(reasonField().value).toBe('전화번호 포함')
  })

  it('케이스 43 · 성공하면 네 키 본문 1회 · 성공 배너 · 폼 닫힘 · 상세 다시 받음 · 기록 맨 위 · 목록 무효', async () => {
    const user = userEvent.setup()
    const { queryClient } = await renderAppWithSession({
      initialPath: '/members',
    })
    await user.click(
      await screen.findByRole('link', { name: '길동01012345678 #507311 열기' }),
    )
    await findLoaded()
    await openForm(user)
    await fill(user, '아리스', '전화번호 포함')

    await saveAndConfirm(user)

    await findLoaded('아리스 #052781')
    expect(changePosts()).toHaveLength(1)
    expect(changePosts()[0].body).toStrictEqual({
      nickname: '아리스',
      reason: '전화번호 포함',
      expectedNickname: '길동01012345678',
      expectedNicknameCode: '507311',
    })
    expect(screen.getByText('닉네임을 바꿨어요')).toBeInTheDocument()
    expect(screen.getByText('아리스 #052781')).toBeInTheDocument()
    expect(detailGets()).toHaveLength(2)

    const history = screen.getByRole('table', { name: '닉네임 변경 기록' })
    const firstRow = within(history).getAllByRole('row')[1]
    expect(
      within(firstRow)
        .getAllByRole('cell')
        .slice(1)
        .map((cell) => cell.textContent),
    ).toEqual([
      'admin-example',
      '길동01012345678 #507311',
      '아리스 #052781',
      '전화번호 포함',
    ])

    expect(
      queryClient.getQueryState([
        'members',
        { by: 'nickname', q: '', page: 1, size: 20 },
      ])?.isInvalidated,
    ).toBe(true)

    expect(
      screen.queryByRole('textbox', { name: '새 닉네임' }),
    ).not.toBeInTheDocument()
    await openForm(user)
    expect(newNickname().value).toBe('')
    expect(reasonField().value).toBe('')
  })

  it('케이스 43 · 성공 뒤 상세를 다시 받는 동안에도 성공 배너가 남는다', async () => {
    const user = userEvent.setup()
    await renderDetail()
    await findLoaded()
    await openForm(user)
    await fill(user, '아리스', '전화번호 포함')

    const release = holdRequests('get', '*/v1/members/:uid')
    await saveAndConfirm(user)

    expect(await screen.findByText('불러오는 중')).toBeInTheDocument()
    expect(screen.getByText('닉네임을 바꿨어요')).toBeInTheDocument()
    release()
    await findLoaded('아리스 #052781')
  })

  it('케이스 44 · 사유는 앞뒤 공백을 빼고 보낸다', async () => {
    const user = userEvent.setup()
    await renderDetail()
    await findLoaded()
    await openForm(user)
    await fill(user, '아리스', '  전화번호 포함 ')

    await saveAndConfirm(user)

    await waitFor(() => expect(changePosts()).toHaveLength(1))
    await waitFor(() =>
      expect(changePosts()[0].body).toMatchObject({ reason: '전화번호 포함' }),
    )
  })

  it('케이스 45 · 요청 중에는 칸·「취소」·「저장」이 잠기고 POST는 1회', async () => {
    const user = userEvent.setup()
    await renderDetail()
    await findLoaded()
    await openForm(user)
    await fill(user, '아리스', '전화번호 포함')

    const release = holdRequests('post', '*/v1/members/:uid/nickname-changes')
    await saveAndConfirm(user)

    await waitFor(() => expect(button('저장')).toBeDisabled())
    expect(newNickname()).toBeDisabled()
    expect(reasonField()).toBeDisabled()
    expect(within(panel()).getByRole('button', { name: '취소' })).toBeDisabled()
    await user.click(button('저장'))
    expect(screen.queryByRole('dialog')).not.toBeInTheDocument()

    release()
    await findLoaded('아리스 #052781')
    expect(changePosts()).toHaveLength(1)
  })

  it('케이스 62 · 성공 배너는 폼을 다시 열면 사라지고, 다음 저장의 배너는 새 결과만 보인다', async () => {
    const user = userEvent.setup()
    await renderDetail()
    await findLoaded()
    await openForm(user)
    await fill(user, '아리스', '전화번호 포함')
    await saveAndConfirm(user)
    await findLoaded('아리스 #052781')
    expect(screen.getByText('닉네임을 바꿨어요')).toBeInTheDocument()

    await openForm(user)

    expect(screen.queryByText('닉네임을 바꿨어요')).not.toBeInTheDocument()

    // 폼을 닫아도 지운 배너는 돌아오지 않는다.
    await user.click(within(panel()).getByRole('button', { name: '취소' }))
    expect(screen.queryByText('닉네임을 바꿨어요')).not.toBeInTheDocument()

    await openForm(user)
    await fill(user, '메오', '욕설 포함')
    await saveAndConfirm(user)

    await findLoaded('메오 #663920')
    const titles = screen.getAllByText('닉네임을 바꿨어요')
    expect(titles).toHaveLength(1)
    const banner = titles[0].closest('[role="status"]')
    expect(banner).toHaveTextContent('메오 #663920')
    expect(banner).not.toHaveTextContent('아리스')
  })
})

describe('저장 실패', () => {
  it.each(['아리스 왕자', '1108'])(
    '케이스 46 · 형식 400(%s)은 칸 아래 형식 문구 · 입력값 유지 · 상세 GET 없음 · 칸을 고치면 사라진다',
    async (bad) => {
      const user = userEvent.setup()
      await renderDetail()
      await findLoaded()
      await openForm(user)
      await fill(user, bad, '전화번호 포함')

      await saveAndConfirm(user)

      const message =
        '쓸 수 없는 닉네임이에요. 한글·영문·숫자로 20자까지, 글자를 하나 이상 넣어 주세요.'
      expect(await screen.findByText(message)).toBeInTheDocument()
      expect(newNickname()).toHaveAttribute('aria-invalid', 'true')
      expect(newNickname().value).toBe(bad)
      expect(reasonField().value).toBe('전화번호 포함')
      expect(detailGets()).toHaveLength(1)

      await user.type(newNickname(), '가')
      expect(screen.queryByText(message)).not.toBeInTheDocument()
    },
  )

  it('케이스 47 · 503은 폼 위 저장 실패 · 「저장」 그대로 · 다시 저장하면 같은 본문 1회 더', async () => {
    const user = userEvent.setup()
    server.use(
      http.post(
        '*/v1/members/:uid/nickname-changes',
        () =>
          problem(
            503,
            'upstream-unavailable',
            'database unavailable: CannotCreateTransactionException',
          ),
        { once: true },
      ),
    )
    await renderDetail()
    await findLoaded()
    await openForm(user)
    await fill(user, '아리스', '전화번호 포함')

    await saveAndConfirm(user)

    expect(
      await screen.findByText(
        '일시 장애로 저장하지 못했어요. 잠시 후 다시 저장하세요.',
      ),
    ).toBeInTheDocument()
    expect(button('저장')).toBeEnabled()
    expect(queryButton('다시 불러오기')).not.toBeInTheDocument()
    expect(newNickname().value).toBe('아리스')
    expect(reasonField().value).toBe('전화번호 포함')
    expect(detailGets()).toHaveLength(1)

    await saveAndConfirm(user)
    await findLoaded('아리스 #052781')
    expect(changePosts()).toHaveLength(2)
    expect(changePosts()[1].body).toStrictEqual(changePosts()[0].body)
  })

  it('케이스 48 · 400 invalid-request는 폼 위 입력 오류 · 「저장」 그대로', async () => {
    const user = userEvent.setup()
    server.use(
      http.post('*/v1/members/:uid/nickname-changes', () =>
        problem(400, 'invalid-request', 'reason is invalid'),
      ),
    )
    await renderDetail()
    await findLoaded()
    await openForm(user)
    await fill(user, '아리스', '전화번호 포함')

    await saveAndConfirm(user)

    expect(
      await screen.findByText(
        '저장할 수 없는 입력이에요. 새 닉네임과 사유를 확인하세요.',
      ),
    ).toBeInTheDocument()
    expect(newNickname().value).toBe('아리스')
    expect(button('저장')).toBeEnabled()
    expect(queryButton('다시 불러오기')).not.toBeInTheDocument()
  })

  it('케이스 49·50 · 그사이 바뀌면 409 안내와 「다시 불러오기」 → 다시 받은 값으로 다시 저장한다', async () => {
    const user = userEvent.setup()
    await renderDetail()
    await findLoaded()
    await openForm(user)
    await fill(user, '아리스', '전화번호 포함')
    setMockMemberNickname(MOCK_GILDONG_UID, '메오')

    await saveAndConfirm(user)

    // 케이스 49
    expect(
      await screen.findByText('그사이 닉네임이 바뀌었어요'),
    ).toBeInTheDocument()
    const card = within(panel())
    expect(card.getByRole('button', { name: '취소' })).toBeInTheDocument()
    expect(
      card.getByRole('button', { name: '다시 불러오기' }),
    ).toBeInTheDocument()
    expect(card.queryByRole('button', { name: '저장' })).not.toBeInTheDocument()
    expect(newNickname().value).toBe('아리스')
    expect(reasonField().value).toBe('전화번호 포함')
    expect(heading()).toHaveTextContent(GILDONG)

    // 케이스 50
    await user.click(card.getByRole('button', { name: '다시 불러오기' }))
    await findLoaded('메오 #771204')
    expect(detailGets()).toHaveLength(2)
    expect(
      within(panel()).getByRole('textbox', { name: '지금 닉네임' }),
    ).toHaveTextContent('메오 #771204')
    expect(newNickname().value).toBe('아리스')
    expect(reasonField().value).toBe('전화번호 포함')
    expect(
      screen.queryByText('그사이 닉네임이 바뀌었어요'),
    ).not.toBeInTheDocument()

    await user.click(button('저장'))
    expect(
      within(dialog()).getByText(/^메오 #771204 → 아리스\./),
    ).toBeInTheDocument()
    await user.click(within(dialog()).getByRole('button', { name: '바꾸기' }))
    await findLoaded('아리스 #052781')
    expect(changePosts().at(-1)?.body).toMatchObject({
      expectedNickname: '메오',
      expectedNicknameCode: '771204',
    })
  })

  it('케이스 51 · 저장 404 member-withdrawn이면 상세 영역 전체가 탈퇴 안내', async () => {
    const user = userEvent.setup()
    await renderDetail()
    await findLoaded()
    await openForm(user)
    await fill(user, '아리스', '전화번호 포함')
    withdrawMockMember(MOCK_GILDONG_UID)

    await saveAndConfirm(user)

    expect(await screen.findByText('탈퇴한 회원이에요')).toBeInTheDocument()
    expect(
      screen.getByRole('link', { name: '회원 목록으로' }),
    ).toBeInTheDocument()
    expect(queryPanel()).not.toBeInTheDocument()
    expect(
      screen.queryByRole('region', { name: '회원 정보' }),
    ).not.toBeInTheDocument()
    expect(heading()).toHaveTextContent('회원 상세')
    // 저장 404 뒤에는 상세를 다시 받지 않는다.
    expect(detailGets()).toHaveLength(1)
  })

  it('케이스 51 · 저장 404 member-not-found이면 상세 영역 전체가 없음 안내', async () => {
    const user = userEvent.setup()
    server.use(
      http.post('*/v1/members/:uid/nickname-changes', () =>
        problem(404, 'member-not-found'),
      ),
    )
    await renderDetail()
    await findLoaded()
    await openForm(user)
    await fill(user, '아리스', '전화번호 포함')

    await saveAndConfirm(user)

    expect(await screen.findByText('회원을 찾을 수 없어요')).toBeInTheDocument()
    expect(queryPanel()).not.toBeInTheDocument()
  })

  it.each([
    ['500 슬러그 없음(Spring 기본 본문)', springDefaultError],
    [
      '500 ProblemDetail about:blank',
      () =>
        HttpResponse.json(
          { type: 'about:blank', title: 'Internal Server Error', status: 500 },
          { status: 500 },
        ),
    ],
    ['502 본문 없음', () => new HttpResponse(null, { status: 502 })],
    ['네트워크 오류', () => HttpResponse.error()],
    [
      '200인데 응답 키 다름',
      () => HttpResponse.json({ nickname: '아리스', code: '052781' }),
    ],
  ])(
    '케이스 52 · %s → 폼 위 결과 모름 · 「취소」·「다시 불러오기」 · 입력값·상세 값 그대로',
    async (_, respond) => {
      const user = userEvent.setup()
      server.use(http.post('*/v1/members/:uid/nickname-changes', respond))
      await renderDetail()
      await findLoaded()
      await openForm(user)
      await fill(user, '아리스', '전화번호 포함')

      await saveAndConfirm(user)

      expect(
        await screen.findByText(
          '저장 결과를 확인하지 못했어요. 다시 불러와 지금 닉네임을 확인하세요.',
        ),
      ).toBeInTheDocument()
      const card = within(panel())
      expect(card.getByRole('button', { name: '취소' })).toBeInTheDocument()
      expect(
        card.getByRole('button', { name: '다시 불러오기' }),
      ).toBeInTheDocument()
      expect(
        card.queryByRole('button', { name: '저장' }),
      ).not.toBeInTheDocument()
      expect(newNickname().value).toBe('아리스')
      expect(reasonField().value).toBe('전화번호 포함')
      expect(heading()).toHaveTextContent(GILDONG)
      expect(detailGets()).toHaveLength(1)
    },
  )

  it('케이스 52 · 목에서 식별 코드가 5번 겹친 500도 결과 모름이다 — 아무것도 바뀌지 않았다', async () => {
    const user = userEvent.setup()
    // 다른 회원 다섯이 「아리스」로 발급 순서의 앞 다섯 코드를 차지하고 있다.
    for (const [uid, code] of [
      ['01990000-0000-7000-8000-000000000003', '052781'],
      ['01990000-0000-7000-8000-000000000004', '663920'],
      ['01990000-0000-7000-8000-000000000005', '118405'],
      ['01990000-0000-7000-8000-000000000007', '940263'],
      ['01990000-0000-7000-8000-000000000008', '307518'],
    ]) {
      setMockMemberNickname(uid, '아리스', code)
    }
    await renderDetail()
    await findLoaded()
    await openForm(user)
    await fill(user, '아리스', '전화번호 포함')

    await saveAndConfirm(user)

    expect(
      await screen.findByText(
        '저장 결과를 확인하지 못했어요. 다시 불러와 지금 닉네임을 확인하세요.',
      ),
    ).toBeInTheDocument()
    await user.click(
      within(panel()).getByRole('button', { name: '다시 불러오기' }),
    )
    await waitFor(() => expect(detailGets()).toHaveLength(2))
    expect(heading()).toHaveTextContent(GILDONG)
    expect(mockMemberChangeCount()).toBe(0)
    await waitFor(() => expect(button('저장')).toBeEnabled())
  })

  /** 목이 변경을 커밋한 뒤 응답을 끊는다 — 화면은 결과를 모른다. */
  function commitThenDrop() {
    server.use(
      http.post(
        '*/v1/members/:uid/nickname-changes',
        async ({ params, request }) => {
          runMockNicknameChange(String(params.uid), await request.json())
          return HttpResponse.error()
        },
        { once: true },
      ),
    )
  }

  it('케이스 53 · 응답 없이 커밋됐으면 다시 불러온 값이 새 닉네임이고 같은 입력으로는 저장이 꺼진다', async () => {
    const user = userEvent.setup()
    commitThenDrop()
    await renderDetail()
    await findLoaded()
    await openForm(user)
    await fill(user, '아리스', '전화번호 포함')

    await saveAndConfirm(user)
    await user.click(
      await screen.findByRole('button', { name: '다시 불러오기' }),
    )

    await findLoaded('아리스 #052781')
    expect(
      within(panel()).getByRole('textbox', { name: '지금 닉네임' }),
    ).toHaveTextContent('아리스 #052781')
    expect(screen.getByText('지금 닉네임과 같아요')).toBeInTheDocument()
    expect(
      screen.getByText('지금과 다른 닉네임을 넣어야 저장할 수 있어요'),
    ).toBeInTheDocument()
    expect(button('저장')).toBeDisabled()
    const history = screen.getByRole('table', { name: '닉네임 변경 기록' })
    expect(within(history).getAllByRole('row')[1]).toHaveTextContent(
      '길동01012345678 #507311',
    )
    expect(within(history).getAllByRole('row')[1]).toHaveTextContent(
      '아리스 #052781',
    )
  })

  it('케이스 54 · 다시 불러오기 전에 같은 입력으로 다시 저장하면 409 — 두 번 바뀌지 않는다', async () => {
    const user = userEvent.setup()
    commitThenDrop()
    await renderDetail()
    await findLoaded()
    await openForm(user)
    await fill(user, '아리스', '전화번호 포함')
    await saveAndConfirm(user)
    await screen.findByRole('button', { name: '다시 불러오기' })

    await user.click(within(panel()).getByRole('button', { name: '취소' }))
    await openForm(user)
    await fill(user, '아리스', '전화번호 포함')
    await saveAndConfirm(user)

    expect(
      await screen.findByText('그사이 닉네임이 바뀌었어요'),
    ).toBeInTheDocument()
    expect(
      within(panel()).getByRole('button', { name: '다시 불러오기' }),
    ).toBeInTheDocument()
    expect(mockMemberChangeCount()).toBe(1)
    expect(mockMemberNickname(MOCK_GILDONG_UID)).toEqual({
      nickname: '아리스',
      nicknameCode: '052781',
    })
  })
})

describe('인증', () => {
  it('케이스 55 · 비로그인으로 /members에 오면 로그인으로 간다', async () => {
    const { router } = await renderApp({ initialPath: '/members' })

    expect(router.state.location.pathname).toBe('/login')
    expect(requests).toHaveLength(0)
  })

  it('케이스 55 · 저장이 401이면 세션 종료로 로그인 화면에 간다', async () => {
    const user = userEvent.setup()
    server.use(
      http.post('*/v1/members/:uid/nickname-changes', () =>
        problem(401, 'unauthenticated'),
      ),
    )
    const { router } = await renderDetail()
    await findLoaded()
    await openForm(user)
    await fill(user, '아리스', '전화번호 포함')

    await saveAndConfirm(user)

    await waitFor(() => expect(router.state.location.pathname).toBe('/login'))
  })
})
