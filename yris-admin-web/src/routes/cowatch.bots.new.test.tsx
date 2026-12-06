import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { screen, waitFor, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { HttpResponse, delay, http } from 'msw'
import { server } from '@/mocks/server'
import {
  MOCK_BOT_ACCOUNT_UIDS,
  addCowatchBotMock,
  clearCowatchBotMocks,
  cowatchBotAccountMockList,
  deleteCowatchBotAccountMock,
  resetCowatchBotMocks,
  setMockBotServerReachable,
} from '@/mocks/cowatch-bot-handlers'
import {
  addTvingSceneMock,
  attachTvingSceneMock,
  patchCowatchTitleMock,
  resetCowatchTitleMocks,
} from '@/mocks/cowatch-title-handlers'
import { renderAppWithSession } from '@/test/test-utils'
import { monthDay } from './-cowatch-bots/display'
import { problem, recordBotRequests } from './-cowatch-bots/test-support'

/**
 * 봇 추가 ①·② (SPEC-FDH-336-admin-fe §4 케이스 31~45, SPEC-FDH-307-admin-fe §4 케이스 54~56·59·61~63·
 * 66~76·81~83).
 *
 * ① 「봇 계정」에서 만든 시스템 계정을 고르고(「다음」은 요청 없음), ② 「실행」이 고른 계정 `uid`와 방 설정을
 * 한 번에 보낸다. 계정 목(§3.8): 하이큐봇·귀멸봇만 쓰는 봇이 없고, 나머지 넷은 처음 봇 넷이 쓴다.
 * 작품은 같이보기 작품 목의 공개 작품(진격의 거인 51 등)을 쓴다.
 *
 * 행 상자 어디를 눌러도 고르는 동작(설명 줄 클릭)은 레이아웃이 없는 jsdom에서 덮개에 닿지 않아 E2E 58이
 * 맡는다 — 여기서는 라벨을 누른다(`e2e/anime-generate.spec.ts` 선례).
 */

const recorder = recordBotRequests()
const ACCOUNTS = '/v1/cowatch-bot-accounts'
const NEXT = '곧 다음 화가 시작돼요. 잠시만 기다려 주세요!'
const FINAL_REOPEN =
  '마지막 화예요. 곧 방이 닫히고 로비에 처음부터 새 방이 열려요.'
const FINAL_CLOSE = '마지막 화예요. 곧 방이 닫혀요. 함께 봐 주셔서 고마워요!'

const DEMON = '귀멸봇 #221007'
const HAIKYU = '하이큐봇 #640118'
const ORDER = [
  HAIKYU,
  DEMON,
  '주술봇 #072254',
  '체인소봇 #330915',
  '프리렌봇 #118207',
  '진격봇 #004213',
]

beforeEach(() => {
  recorder.clear()
  resetCowatchTitleMocks()
  resetCowatchBotMocks()
})

afterEach(() => {
  vi.restoreAllMocks()
})

type User = ReturnType<typeof userEvent.setup>

async function renderAdd() {
  const rendered = await renderAppWithSession({
    initialPath: '/cowatch/bots/new',
  })
  await screen.findByRole('heading', { level: 1, name: '봇 추가' })
  return { ...rendered, user: userEvent.setup() }
}

/** ① 라디오 행이 그려질 때까지. */
async function radios() {
  await screen.findByRole('radio', { name: DEMON })
  return screen.getAllByRole('radio') as HTMLInputElement[]
}

function radio(name: string) {
  return screen.getByRole('radio', { name }) as HTMLInputElement
}

/** 라벨을 눌러 고른다(사람이 행 이름을 누르는 것과 같다). */
async function pickAccount(user: User, name = DEMON) {
  await screen.findByRole('radio', { name })
  await user.click(screen.getByText(name, { selector: 'label' }))
  await waitFor(() => expect(radio(name)).toBeChecked())
}

function button(name: string) {
  return screen.getByRole('button', { name })
}

function roomField() {
  return screen.getByLabelText('방 제목') as HTMLInputElement
}

async function pickTitle(user: User, name: string) {
  const list = await screen.findByRole('list', { name: '공개 작품' })
  await user.click(
    await within(list).findByRole('button', { name: `${name} 선택` }),
  )
  await waitFor(() =>
    expect(screen.getByLabelText('시작 회차')).not.toBeDisabled(),
  )
}

/** ① 계정 고름 → 다음 → 진격의 거인 → 방 제목. */
async function toSettings(
  user: User,
  room = '진격의 거인 정주행',
  account = DEMON,
) {
  await pickAccount(user, account)
  await user.click(button('다음'))
  await pickTitle(user, '진격의 거인')
  await user.type(roomField(), room)
}

function creates() {
  return recorder.to('/v1/cowatch-bots', 'POST')
}

function accountGets() {
  return recorder.to(ACCOUNTS).length
}

function stepper() {
  return screen.getByRole('navigation', { name: '단계' })
}

/** ② 봇 계정 줄 — 「봇 계정」 라벨 아래의 이름·알약. */
function accountRow() {
  return screen.getByText('봇 계정', { selector: 'p' })
    .parentElement as HTMLElement
}

describe('봇 추가 ① 계정 고르기', () => {
  it('케이스 31 — 기본: 계정 GET 1회, 라디오 6행 받은 순서, 개수 줄, 단계 카드 ①, 「다음」 꺼짐, 입력 칸 없음', async () => {
    await renderAdd()
    const rows = await radios()
    expect(accountGets()).toBe(1)
    expect(rows.map((row) => row.labels?.[0]?.textContent)).toEqual(ORDER)
    expect(
      screen.getByText('시스템 계정', { selector: 'p' }),
    ).toBeInTheDocument()
    expect(screen.getByText('6개 · 고를 수 있는 계정 2')).toBeInTheDocument()
    expect(
      within(stepper()).getByRole('listitem', { name: '① 계정 고르기' }),
    ).toHaveAttribute('aria-current', 'step')
    expect(within(stepper()).getByText('시스템 계정 선택')).toBeInTheDocument()
    expect(
      within(stepper()).getByRole('listitem', { name: '② 방 설정' }),
    ).not.toHaveAttribute('aria-current')
    expect(button('다음')).toBeDisabled()
    expect(screen.queryByRole('textbox')).toBeNull()
    expect(
      screen.getByText(/^봇 계정을 고르고, 봇이 열 방을 정해요\./),
    ).toBeInTheDocument()
    expect(
      screen.getByText(
        '「봇 계정」에서 만든 시스템 계정 중 하나를 골라요. 봇이 쓰는 계정은 그 봇이 꺼져 있어도 고를 수 없어요(계정 하나 = 봇 하나 = 방 하나).',
      ),
    ).toBeInTheDocument()
    expect(
      screen.getByText(
        '「다음」을 누르면 방 설정으로 가요. 토큰은 「실행」 때 어드민 서버가 core에서 받아 봇 서버에 넘기고, 어디에도 보관하지 않아요.',
      ),
    ).toBeInTheDocument()
    expect(
      screen.getByText('계정이 없으면 「봇 계정」에서 만들어요'),
    ).toBeInTheDocument()
    const about = screen.getByRole('region', { name: '시스템 계정이란' })
    expect(within(about).getAllByRole('listitem')).toHaveLength(4)
  })

  it('케이스 32 — 봇이 쓰는 넷은 클릭·화살표 키로 골라지지 않고 꼬리표·아래 줄이 §3.4 글', async () => {
    const { user } = await renderAdd()
    await radios()
    const blocked = [
      ['진격봇 #004213', '운영 중 · 진격의 거인', '2026-10-15T01:00:00.000Z'],
      [
        '프리렌봇 #118207',
        '새 방 여는 중 · 장송의 프리렌',
        '2026-10-15T09:40:00.000Z',
      ],
      ['체인소봇 #330915', '꺼짐 · 체인소 맨', '2026-10-16T02:05:00.000Z'],
      ['주술봇 #072254', '꺼짐 · 주술회전', '2026-10-16T17:50:00.000Z'],
    ] as const
    for (const [name, line, createdAt] of blocked) {
      expect(radio(name)).toBeDisabled()
      expect(radio(name)).toHaveAccessibleDescription(
        `${line} · 만든 날 ${monthDay(createdAt)}`,
      )
      await user.click(screen.getByText(name, { selector: 'label' }))
      expect(radio(name)).not.toBeChecked()
    }
    expect(screen.getAllByText('다른 봇이 쓰는 중')).toHaveLength(4)
    // 화살표 키는 막힌 행을 지나친다 — 고를 수 있는 둘 사이만 오간다.
    await pickAccount(user, DEMON)
    for (let i = 0; i < 4; i += 1) {
      await user.keyboard('{ArrowDown}')
      const checked = screen
        .getAllByRole('radio')
        .filter((element) => (element as HTMLInputElement).checked)
        .map((element) => element.getAttribute('value'))
      expect(checked).toHaveLength(1)
      expect([
        MOCK_BOT_ACCOUNT_UIDS.haikyu,
        MOCK_BOT_ACCOUNT_UIDS.demonSlayer,
      ]).toContain(checked[0])
    }
    for (const [name] of blocked) expect(radio(name)).not.toBeChecked()
  })

  it('케이스 33 — 귀멸봇 고르고 「다음」: 꼬리표·「다음」 켜짐, 요청 0, ② 단계 카드 ✓·봇 계정 줄', async () => {
    const { user } = await renderAdd()
    await pickAccount(user, DEMON)
    expect(screen.getByText('이 계정으로 방을 열어요')).toBeInTheDocument()
    expect(button('다음')).toBeEnabled()
    const before = recorder.requests.length
    await user.click(button('다음'))
    expect(recorder.requests).toHaveLength(before)
    const first = within(stepper()).getByRole('listitem', {
      name: '① 계정 고르기 · 완료',
    })
    expect(first).toHaveTextContent('✓')
    expect(first).toHaveTextContent(DEMON)
    expect(accountRow()).toHaveTextContent(DEMON)
    expect(within(accountRow()).getByText('시스템 계정')).toBeInTheDocument()
    expect(roomField()).toBeVisible()
  })

  it('케이스 34 — 「취소」면 /cowatch/bots', async () => {
    const { user, router } = await renderAdd()
    await radios()
    await user.click(button('취소'))
    await waitFor(() =>
      expect(router.state.location.pathname).toBe('/cowatch/bots'),
    )
  })

  it('케이스 35 — 계정 없음: 안내·「봇 계정으로」 링크, 「다음」 꺼짐', async () => {
    server.use(
      http.get('*/v1/cowatch-bot-accounts', () =>
        HttpResponse.json({
          botServer: cowatchBotAccountMockList().botServer,
          items: [],
        }),
      ),
    )
    const { user, router } = await renderAdd()
    expect(await screen.findByText('아직 봇 계정이 없어요')).toBeInTheDocument()
    expect(
      screen.getByText('「봇 계정」에서 닉네임만 넣어 먼저 만들어 주세요.'),
    ).toBeInTheDocument()
    expect(button('다음')).toBeDisabled()
    await user.click(screen.getByRole('link', { name: '봇 계정으로' }))
    await waitFor(() =>
      expect(router.state.location.pathname).toBe('/cowatch/bot-accounts'),
    )
  })

  it('케이스 36 — 고를 계정 없음: 귀멸봇·하이큐봇에도 봇이 있으면 6행 모두 막힘·꼬리표 6개', async () => {
    addCowatchBotMock(MOCK_BOT_ACCOUNT_UIDS.demonSlayer)
    addCowatchBotMock(MOCK_BOT_ACCOUNT_UIDS.haikyu)
    await renderAdd()
    const rows = await radios()
    expect(rows.every((row) => row.disabled)).toBe(true)
    expect(screen.getAllByText('다른 봇이 쓰는 중')).toHaveLength(6)
    expect(
      screen.getByText(
        '고를 수 있는 계정이 없어요. 「봇 계정」에서 새로 만들거나 쓰지 않는 봇을 지워 주세요.',
      ),
    ).toBeInTheDocument()
    expect(screen.getByText('6개 · 고를 수 있는 계정 0')).toBeInTheDocument()
  })

  it('케이스 37 — 봇 서버 연결 실패: 6행 모두 막힘·「알 수 없음」·꼬리표 없음, 안내·「새로고침」이면 GET 1회 더', async () => {
    setMockBotServerReachable(false)
    const { user } = await renderAdd()
    const rows = await radios()
    expect(rows.every((row) => row.disabled)).toBe(true)
    // 막힌 6행 모두 아래 줄이 「알 수 없음 · 만든 날 {MM-DD}」다(만든 시각은 목 §3.8 표).
    const created: Record<string, string> = {
      [HAIKYU]: '2026-10-18T07:20:00.000Z',
      [DEMON]: '2026-10-18T00:12:00.000Z',
      '주술봇 #072254': '2026-10-16T17:50:00.000Z',
      '체인소봇 #330915': '2026-10-16T02:05:00.000Z',
      '프리렌봇 #118207': '2026-10-15T09:40:00.000Z',
      '진격봇 #004213': '2026-10-15T01:00:00.000Z',
    }
    for (const name of ORDER) {
      expect(radio(name)).toHaveAccessibleDescription(
        `알 수 없음 · 만든 날 ${monthDay(created[name])}`,
      )
    }
    // 연결 실패로만 막힌 행은 꼬리표가 없다 — 이유는 위 안내가 말한다(§3.6 ① 행).
    expect(screen.queryByText('다른 봇이 쓰는 중')).toBeNull()
    expect(
      screen.getByText('봇 서버에 연결할 수 없어 지금은 고를 수 없어요'),
    ).toBeInTheDocument()
    const before = accountGets()
    await user.click(button('새로고침'))
    await waitFor(() => expect(accountGets()).toBe(before + 1))
  })

  it('케이스 38 — 계정 GET 503: 영역 오류·「다시 시도」, 「다음」 꺼짐', async () => {
    server.use(
      http.get('*/v1/cowatch-bot-accounts', () =>
        problem(503, 'upstream-unavailable'),
      ),
    )
    await renderAdd()
    expect(
      await screen.findByText('봇 계정을 불러오지 못했어요'),
    ).toBeInTheDocument()
    expect(
      screen.getByRole('button', { name: /다시 시도/ }),
    ).toBeInTheDocument()
    expect(button('다음')).toBeDisabled()
  })

  it.each([
    [
      '귀멸봇 `bot`이 OFF가 됨',
      () => {
        addCowatchBotMock(MOCK_BOT_ACCOUNT_UIDS.demonSlayer)
      },
    ],
    [
      '귀멸봇이 빠짐',
      () => deleteCowatchBotAccountMock(MOCK_BOT_ACCOUNT_UIDS.demonSlayer),
    ],
  ])(
    '케이스 39 — 고른 채 다시 받은 목록에서 %s: 고른 값 없음, 「다음」 꺼짐',
    async (_label, change) => {
      const { user, queryClient } = await renderAdd()
      await pickAccount(user, DEMON)
      expect(button('다음')).toBeEnabled()
      change()
      await queryClient.refetchQueries({ queryKey: ['cowatch-bot-accounts'] })
      await waitFor(() => expect(button('다음')).toBeDisabled())
      expect(
        screen
          .getAllByRole('radio')
          .some((element) => (element as HTMLInputElement).checked),
      ).toBe(false)
    },
  )

  it('케이스 40 — 봇 서버 재시작 뒤: 6행 모두 고를 수 있고 입력 칸 없음', async () => {
    clearCowatchBotMocks()
    await renderAdd()
    const rows = await radios()
    expect(rows.every((row) => !row.disabled)).toBe(true)
    expect(screen.getByText('6개 · 고를 수 있는 계정 6')).toBeInTheDocument()
    expect(screen.queryByText('다른 봇이 쓰는 중')).toBeNull()
    expect(screen.queryByRole('textbox')).toBeNull()
  })

  it('케이스 54 — ①→② · 이전: ② 단계 카드 ✓, 다시 ②에서 고른 작품 그대로', async () => {
    const { user } = await renderAdd()
    await pickAccount(user, DEMON)
    await user.click(button('다음'))
    const first = within(stepper()).getByRole('listitem', {
      name: '① 계정 고르기 · 완료',
    })
    expect(first).toHaveTextContent('✓')
    expect(first).toHaveTextContent(DEMON)
    await pickTitle(user, '진격의 거인')
    await user.click(button('이전'))
    expect(radio(DEMON)).toBeChecked()
    await user.click(button('다음'))
    expect(screen.getByText('진격의 거인')).toBeVisible()
    expect(screen.getByLabelText('시작 회차')).toHaveValue('5001')
  })
})

describe('봇 추가 ② 방 설정', () => {
  async function renderSettings() {
    const rendered = await renderAdd()
    await pickAccount(rendered.user)
    await rendered.user.click(button('다음'))
    return rendered
  }

  it('케이스 55 — 작품 고르기에 공개 작품만', async () => {
    await renderSettings()
    const list = await screen.findByRole('list', { name: '공개 작품' })
    await within(list).findByText('진격의 거인')
    expect(within(list).getByText('장송의 프리렌')).toBeInTheDocument()
    expect(within(list).queryByText('코타로는 1인 가구')).toBeNull()
    expect(within(list).queryByText('약사의 혼잣말')).toBeNull()
  })

  it('케이스 56 — 진격의 거인: 시작 S1E1·끝 S4E35·작품 도움말', async () => {
    const { user } = await renderSettings()
    await pickTitle(user, '진격의 거인')
    expect(screen.getByLabelText('시작 회차')).toHaveValue('5001')
    expect(screen.getByLabelText('끝 회차')).toHaveValue('5094')
    expect(
      screen.getByText(
        '같이보기에 공개된 작품만 고를 수 있어요 · 4시즌 94화 · 넷플릭스 링크 94 / 94',
      ),
    ).toBeInTheDocument()
    const summary = within(screen.getByRole('region', { name: '한 바퀴 요약' }))
    expect(summary.getByText('도는 회차').nextSibling).toHaveTextContent('94화')
    expect(summary.getByText('한 바퀴').nextSibling).toHaveTextContent(
      '약 40시간 44분',
    )
    expect(summary.getByText('대기 안내').nextSibling).toHaveTextContent(
      '다음 화 2분 전',
    )
  })

  it('케이스 59 — 링크 없는 회차 2개·러닝타임 없는 회차 1개', async () => {
    patchCowatchTitleMock(51, (title) => {
      title.episodes[10].netflixVideoId = null
      title.episodes[11].netflixVideoId = null
      title.episodes[12].runtimeSec = null
    })
    const { user } = await renderSettings()
    await pickTitle(user, '진격의 거인')
    const summary = within(screen.getByRole('region', { name: '한 바퀴 요약' }))
    expect(summary.getByText('링크 없어 건너뜀').nextSibling).toHaveTextContent(
      '2화',
    )
    expect(
      summary.getByText('러닝타임 없는 회차 1화는 24분으로 쳐요'),
    ).toBeInTheDocument()
  })

  it('케이스 61 — 링크 없는 회차를 시작으로 고르면 사유·「실행」 꺼짐', async () => {
    patchCowatchTitleMock(51, (title) => {
      title.episodes[0].netflixVideoId = null
    })
    const { user } = await renderSettings()
    await pickTitle(user, '진격의 거인')
    // 첫 링크 회차가 시작으로 채워진다.
    expect(screen.getByLabelText('시작 회차')).toHaveValue('5002')
    await user.type(roomField(), '진격')
    await user.selectOptions(screen.getByLabelText('시작 회차'), '5001')
    expect(
      screen.getByText('시작 회차에 넷플릭스 링크가 없어요.'),
    ).toBeInTheDocument()
    expect(button('실행')).toBeDisabled()
  })

  it('케이스 62 — 시작 S2E1·끝 S1E5면 끝 회차 칸 사유·「실행」 꺼짐', async () => {
    const { user } = await renderSettings()
    await pickTitle(user, '진격의 거인')
    await user.type(roomField(), '진격')
    await user.selectOptions(screen.getByLabelText('시작 회차'), '5026')
    await user.selectOptions(screen.getByLabelText('끝 회차'), '5005')
    expect(
      screen.getByText('끝 회차가 시작 회차보다 앞이에요.'),
    ).toBeInTheDocument()
    expect(button('실행')).toBeDisabled()
  })

  it('케이스 63 — 방 제목 51자·빈칸은 사유·꺼짐, 50자는 「50 / 50」 통과', async () => {
    const { user } = await renderSettings()
    await pickTitle(user, '진격의 거인')
    await user.type(roomField(), '가'.repeat(51))
    expect(screen.getByText('방 제목은 1~50자예요.')).toBeInTheDocument()
    expect(button('실행')).toBeDisabled()
    await user.clear(roomField())
    expect(screen.getByText('방 제목은 1~50자예요.')).toBeInTheDocument()
    await user.type(roomField(), '   ')
    expect(screen.getByText('방 제목은 1~50자예요.')).toBeInTheDocument()
    await user.clear(roomField())
    await user.type(roomField(), '가'.repeat(50))
    expect(screen.queryByText('방 제목은 1~50자예요.')).toBeNull()
    expect(screen.getByText('50 / 50')).toBeInTheDocument()
    expect(button('실행')).toBeEnabled()
  })

  it('케이스 66 — 대기 초가 정수가 아니면 사유, 설명은 「몇 초」', async () => {
    const { user } = await renderSettings()
    const lead = screen.getByLabelText('몇 초 전에 보낼까요')
    await user.clear(lead)
    await user.type(lead, '1.5')
    expect(
      screen.getByText('10~600 사이 정수(초)로 넣어 주세요.'),
    ).toBeInTheDocument()
    expect(
      screen.getByText(/^봇이 다음 화로 넘기기 몇 초 전에/),
    ).toBeInTheDocument()
    await user.clear(lead)
    await user.type(lead, '600')
    expect(
      screen.getByText(/^봇이 다음 화로 넘기기 600초 전에/),
    ).toBeInTheDocument()
  })

  it('케이스 67 — 처음 연 ②의 대기 안내 기본값과 글자 수', async () => {
    await renderSettings()
    expect(screen.getByLabelText('몇 초 전에 보낼까요')).toHaveValue('120')
    expect(screen.getByLabelText('다음 화 안내')).toHaveValue(NEXT)
    expect(screen.getByLabelText('마지막 화 안내')).toHaveValue(FINAL_REOPEN)
    expect(screen.getByText('26 / 200')).toBeInTheDocument()
    expect(screen.getByText('36 / 200')).toBeInTheDocument()
  })

  it('케이스 68 — 손대지 않은 마지막 화 문구는 다시 열기를 따라 바뀐다', async () => {
    const { user } = await renderSettings()
    const reopen = screen.getByRole('checkbox', {
      name: /마지막 화가 끝나면 같은 설정으로 다시 열기/,
    })
    await user.click(reopen)
    expect(screen.getByLabelText('마지막 화 안내')).toHaveValue(FINAL_CLOSE)
    await user.click(reopen)
    expect(screen.getByLabelText('마지막 화 안내')).toHaveValue(FINAL_REOPEN)
  })

  it('케이스 70 — 다음 화 문구를 비우면 오류 없이 보내지 않음, 본문 `""`', async () => {
    const { user } = await renderAdd()
    await toSettings(user)
    const next = screen.getByLabelText('다음 화 안내')
    await user.clear(next)
    await user.type(next, '   ')
    expect(
      within(next.parentElement as HTMLElement).queryByRole('alert'),
    ).toBeNull()
    expect(screen.getAllByText('비우면 보내지 않아요').length).toBeGreaterThan(
      0,
    )
    expect(button('실행')).toBeEnabled()
    await user.click(button('실행'))
    await waitFor(() => expect(creates()).toHaveLength(1))
    expect(creates()[0].body).toMatchObject({
      settings: { waitNotice: { nextEpisodeText: '' } },
    })
  })

  it('케이스 71 — 문구 201자는 사유·「201 / 200」·꺼짐, 200자 통과, 줄 바꿈 문자는 사유', async () => {
    const { user } = await renderAdd()
    await toSettings(user)
    const final = screen.getByLabelText('마지막 화 안내')
    await user.clear(final)
    await user.click(final)
    await user.paste('가'.repeat(201))
    expect(screen.getByText('안내 문구는 200자까지예요.')).toBeInTheDocument()
    expect(screen.getByText('201 / 200')).toBeInTheDocument()
    expect(button('실행')).toBeDisabled()
    await user.clear(final)
    await user.click(final)
    await user.paste('가'.repeat(200))
    expect(screen.queryByText('안내 문구는 200자까지예요.')).toBeNull()
    expect(button('실행')).toBeEnabled()
    await user.clear(final)
    await user.click(final)
    await user.paste('마지막 화 곧 끝나요')
    expect(
      screen.getByText('줄 바꿈이나 보이지 않는 문자는 쓸 수 없어요.'),
    ).toBeInTheDocument()
  })
})

describe('봇 추가 ② 실행', () => {
  it('케이스 72(SPEC-307) — 실행 성공: POST 1회(두 키), 고른 계정 uid·제목, 상세로 바꿔 감, 목록 무효', async () => {
    const { user, router, queryClient } = await renderAdd()
    await toSettings(user, '  진격의 거인 정주행 ')
    queryClient.setQueryData(['cowatch-bots'], {
      botServer: { reachable: true, instanceId: null, startedAt: null },
      runningCount: 0,
      items: [],
    })
    const historyLength = router.history.length
    await user.click(button('실행'))
    await waitFor(() =>
      expect(router.state.location.pathname).toMatch(/^\/cowatch\/bots\/e7/),
    )
    expect(creates()).toHaveLength(1)
    const body = creates()[0].body as Record<string, unknown>
    expect(Object.keys(body).sort()).toEqual(['accountUid', 'settings'])
    expect(body.accountUid).toBe(MOCK_BOT_ACCOUNT_UIDS.demonSlayer)
    const settings = body.settings as Record<string, unknown>
    expect(settings).toMatchObject({
      cowatchTitleId: 51,
      startCowatchEpisodeId: 5001,
      endCowatchEpisodeId: 5094,
      roomTitle: '진격의 거인 정주행',
      reopenAfterFinal: true,
      endTrimSec: 0,
    })
    expect(Object.keys(settings.waitNotice as object).sort()).toEqual([
      'finalEpisodeText',
      'leadSec',
      'nextEpisodeText',
    ])
    expect(router.history.length).toBe(historyLength)
    expect(await screen.findByText('새 방 여는 중')).toBeInTheDocument()
    expect(queryClient.getQueryState(['cowatch-bots'])?.isInvalidated).toBe(
      true,
    )
  })

  it('케이스 73(SPEC-307) — 실행 중에는 입력·버튼이 잠기고 POST 1회', async () => {
    server.use(
      http.post('*/v1/cowatch-bots', async () => {
        await delay('infinite')
        return HttpResponse.json({})
      }),
    )
    const { user } = await renderAdd()
    await toSettings(user)
    await user.click(button('실행'))
    await waitFor(() => expect(roomField()).toBeDisabled())
    expect(button('실행')).toBeDisabled()
    await user.click(button('실행'))
    expect(creates()).toHaveLength(1)
  })

  it('케이스 74(SPEC-307) — 금칙어 제목: 칸 아래 사유, ② 유지, 입력 그대로', async () => {
    const { user } = await renderAdd()
    await toSettings(user, '금칙어 방')
    await user.click(button('실행'))
    const error = await screen.findByText('쓸 수 없는 표현이 있어요.')
    expect(
      within(roomField().parentElement as HTMLElement).getByRole('alert'),
    ).toBe(error)
    expect(roomField()).toHaveValue('금칙어 방')
    expect(roomField()).toBeVisible()
  })

  it('케이스 75(SPEC-307) — 마지막 화 문구 금칙어: 그 칸 아래 사유, 값 유지', async () => {
    const { user } = await renderAdd()
    await toSettings(user)
    const final = screen.getByLabelText('마지막 화 안내') as HTMLInputElement
    await user.clear(final)
    await user.type(final, '금칙어 안내')
    await user.click(button('실행'))
    await screen.findByText('쓸 수 없는 표현이 있어요.')
    expect(
      within(final.parentElement as HTMLElement).getByRole('alert'),
    ).toHaveTextContent('쓸 수 없는 표현이 있어요.')
    expect(final).toHaveValue('금칙어 안내')
  })

  it.each([
    [
      { field: 'endTrimSec', reason: 'END_TRIM_RANGE' },
      '0~180 사이 정수(초)로 넣어 주세요.',
    ],
    [{ field: 'roomTitle', reason: 'NEW_REASON' }, '이 값은 쓸 수 없어요.'],
    [{ reason: 'ROOM_TITLE_LENGTH' }, '입력값을 확인해 주세요.'],
  ])('케이스 76(SPEC-307) — 422 %o → 「%s」, 값 유지', async (extra, text) => {
    server.use(
      http.post('*/v1/cowatch-bots', () =>
        problem(422, 'cowatch-bot-settings-invalid', extra),
      ),
    )
    const { user } = await renderAdd()
    await toSettings(user)
    await user.click(button('실행'))
    expect(await screen.findByText(text)).toBeInTheDocument()
    expect(roomField()).toHaveValue('진격의 거인 정주행')
    if ('field' in extra && extra.field === 'endTrimSec') {
      expect(screen.getByLabelText('회차 끝 앞당기기(초)')).toBeInTheDocument()
    }
  })

  it('케이스 41 — 같은 계정 409: ①·고른 값 없음·복귀 배너·계정 GET 1회 더, 다른 계정·「다음」이면 ② 입력 그대로', async () => {
    server.use(
      http.post(
        '*/v1/cowatch-bots',
        () => problem(409, 'cowatch-bot-account-in-use'),
        { once: true },
      ),
    )
    const { user } = await renderAdd()
    await toSettings(user)
    const before = accountGets()
    await user.click(button('실행'))
    expect(
      await screen.findByText('이미 다른 봇이 쓰는 계정이에요'),
    ).toBeInTheDocument()
    expect(
      screen.getByText(
        '계정 하나는 봇 하나만 쓸 수 있어요. 다른 계정을 골라 주세요.',
      ),
    ).toBeInTheDocument()
    expect(
      within(stepper()).getByRole('listitem', { name: '① 계정 고르기' }),
    ).toHaveAttribute('aria-current', 'step')
    expect(
      screen
        .getAllByRole('radio')
        .some((element) => (element as HTMLInputElement).checked),
    ).toBe(false)
    expect(button('다음')).toBeDisabled()
    await waitFor(() => expect(accountGets()).toBe(before + 1))
    await pickAccount(user, HAIKYU)
    await user.click(button('다음'))
    expect(roomField()).toHaveValue('진격의 거인 정주행')
    expect(accountRow()).toHaveTextContent(HAIKYU)
  })

  it('케이스 42 — 지운 계정: 422, ② 머묾·알약 「지워진 계정」·바닥 배너·입력 그대로·계정 GET 1회 더, 「이전」이면 ①에 귀멸봇 없음', async () => {
    const { user } = await renderAdd()
    await toSettings(user)
    deleteCowatchBotAccountMock(MOCK_BOT_ACCOUNT_UIDS.demonSlayer)
    const before = accountGets()
    await user.click(button('실행'))
    expect(await screen.findByText('계정이 지워졌어요')).toBeInTheDocument()
    expect(
      screen.getByText(
        '고른 계정이 「봇 계정」에서 지워져 봇을 만들지 않았어요. 「이전」으로 돌아가 다른 계정을 골라 주세요.',
      ),
    ).toBeInTheDocument()
    const pill = within(accountRow()).getByText('지워진 계정')
    expect(pill).toHaveClass('bg-red-subtle')
    expect(within(accountRow()).queryByText('시스템 계정')).toBeNull()
    expect(roomField()).toHaveValue('진격의 거인 정주행')
    expect(roomField()).toBeVisible()
    await waitFor(() => expect(accountGets()).toBe(before + 1))
    await user.click(button('이전'))
    await screen.findByRole('radio', { name: HAIKYU })
    expect(screen.queryByRole('radio', { name: DEMON })).toBeNull()
    expect(
      screen
        .getAllByRole('radio')
        .some((element) => (element as HTMLInputElement).checked),
    ).toBe(false)
    expect(button('다음')).toBeDisabled()
  })

  it('케이스 43 — 없는 계정 404도 42와 같은 알약·배너', async () => {
    server.use(
      http.post('*/v1/cowatch-bots', () =>
        problem(404, 'cowatch-bot-account-not-found'),
      ),
    )
    const { user } = await renderAdd()
    await toSettings(user)
    await user.click(button('실행'))
    expect(await screen.findByText('계정이 지워졌어요')).toBeInTheDocument()
    expect(
      screen.getByText(
        '고른 계정이 「봇 계정」에서 지워져 봇을 만들지 않았어요. 「이전」으로 돌아가 다른 계정을 골라 주세요.',
      ),
    ).toBeInTheDocument()
    expect(within(accountRow()).getByText('지워진 계정')).toHaveClass(
      'bg-red-subtle',
    )
  })

  it('케이스 44 — core 실패 503 upstream: 알약 그대로·「…봇을 만들지 않았어요…」·입력 그대로·POST 1회', async () => {
    server.use(
      http.post('*/v1/cowatch-bots', () =>
        problem(503, 'upstream-unavailable'),
      ),
    )
    const { user } = await renderAdd()
    await toSettings(user)
    await user.click(button('실행'))
    expect(await screen.findByText('지금 처리할 수 없어요')).toBeInTheDocument()
    expect(
      screen.getByText(
        '계정·작품 정보나 토큰을 받지 못해 봇을 만들지 않았어요. 설정은 그대로예요. 잠시 뒤 「실행」을 다시 눌러 주세요. 자동으로 다시 시도하지 않아요.',
      ),
    ).toBeInTheDocument()
    expect(within(accountRow()).getByText('시스템 계정')).toHaveClass(
      'bg-green-subtle',
    )
    expect(roomField()).toHaveValue('진격의 거인 정주행')
    expect(creates()).toHaveLength(1)
  })

  it('케이스 45 — 봇 서버 실패 503: 「봇이 만들어졌는지 알 수 없어요…」·「만들지 않았어요」 없음·POST 1회·봇 목록 무효', async () => {
    server.use(
      http.post('*/v1/cowatch-bots', () =>
        problem(503, 'bot-server-unavailable'),
      ),
    )
    const { user, queryClient } = await renderAdd()
    await toSettings(user)
    const invalidate = vi.spyOn(queryClient, 'invalidateQueries')
    await user.click(button('실행'))
    expect(
      await screen.findByText('봇 서버에 연결할 수 없어요'),
    ).toBeInTheDocument()
    expect(
      screen.getByText(
        '봇이 만들어졌는지 알 수 없어요. 목록에 이 봇이 생겼는지 먼저 확인하고, 없으면 잠시 뒤 다시 실행해 주세요. 자동으로 다시 시도하지 않아요.',
      ),
    ).toBeInTheDocument()
    expect(screen.queryByText(/만들지 않았어요/)).toBeNull()
    expect(roomField()).toHaveValue('진격의 거인 정주행')
    expect(creates()).toHaveLength(1)
    expect(invalidate).toHaveBeenCalledWith({ queryKey: ['cowatch-bots'] })
  })

  it('케이스 81(SPEC-307) — 결과 모름(네트워크): 입력 그대로, 목록 확인 안내', async () => {
    server.use(http.post('*/v1/cowatch-bots', () => HttpResponse.error()))
    const { user } = await renderAdd()
    await toSettings(user)
    await user.click(button('실행'))
    expect(
      await screen.findByText('실행 결과를 확인하지 못했어요'),
    ).toBeInTheDocument()
    expect(
      screen.getByText(
        '목록에 이 봇이 생겼는지 먼저 확인하고, 없으면 다시 실행해 주세요.',
      ),
    ).toBeInTheDocument()
    expect(roomField()).toHaveValue('진격의 거인 정주행')
    expect(button('실행')).toBeEnabled()
  })

  it('케이스 82(SPEC-307) — 방 설정을 손댄 채 나가면 확인 창, 계정만 고른 상태면 바로 이동', async () => {
    const first = await renderAdd()
    await toSettings(first.user)
    const sidebar = screen.getByRole('navigation', { name: '어드민 전역 메뉴' })
    await first.user.click(
      within(sidebar).getByRole('link', { name: /^같이보기 작품/ }),
    )
    const dialog = await screen.findByRole('dialog')
    expect(
      within(dialog).getByText('봇 추가를 그만둘까요?'),
    ).toBeInTheDocument()
    await first.user.click(within(dialog).getByRole('button', { name: '취소' }))
    await waitFor(() => expect(screen.queryByRole('dialog')).toBeNull())
    expect(first.router.state.location.pathname).toBe('/cowatch/bots/new')
    first.unmount()

    const second = await renderAdd()
    await pickAccount(second.user, DEMON)
    const sidebar2 = screen.getByRole('navigation', {
      name: '어드민 전역 메뉴',
    })
    await second.user.click(
      within(sidebar2).getByRole('link', { name: /^같이보기 작품/ }),
    )
    await waitFor(() =>
      expect(second.router.state.location.pathname).toBe('/cowatch/titles'),
    )
    expect(screen.queryByText('봇 추가를 그만둘까요?')).toBeNull()
  })

  it('케이스 83(SPEC-307) — 작품 회차 조회 실패: 회차 자리 오류·「다시 시도」, 「실행」 꺼짐', async () => {
    server.use(
      http.get('*/v1/cowatch-titles/51', () =>
        problem(503, 'upstream-unavailable'),
      ),
    )
    const { user } = await renderAdd()
    await pickAccount(user, DEMON)
    await user.click(button('다음'))
    const list = await screen.findByRole('list', { name: '공개 작품' })
    await user.click(
      await within(list).findByRole('button', { name: '진격의 거인 선택' }),
    )
    expect(
      await screen.findByText('작품 회차를 불러오지 못했어요'),
    ).toBeInTheDocument()
    expect(button('다시 시도')).toBeInTheDocument()
    expect(button('실행')).toBeDisabled()
  })
})

describe('W19 — 봇 OTT (SPEC-FDH-409-admin §3.11, SD-22)', () => {
  /**
   * 시험 장면 주술회전(17) — 넷플릭스는 1기만, TVING은 47화 모두(1화 1,446초 · 회옥·옥절 1,436초 · 나머지
   * 1,440초). 1기 2화(4128)만 TVING 링크를 뗀다. 봇 목의 다른 「주술회전」(53)은 비공개로 돌려 고르기 목록에서
   * 뺀다.
   */
  beforeEach(() => {
    addTvingSceneMock()
    attachTvingSceneMock()
    patchCowatchTitleMock(17, (title) => {
      for (const episode of title.episodes) {
        if (episode.cowatchEpisodeId === 4128) episode.tving = null
      }
    })
    patchCowatchTitleMock(53, (title) => {
      title.published = false
    })
  })

  function ott() {
    return within(screen.getByRole('group', { name: 'OTT' }))
  }

  it('TVING을 고를 수 있고(「준비 중」 없음), 시작 회차에 TVING 링크가 없으면 칸 오류·「실행」 꺼짐', async () => {
    const { user } = await renderAdd()
    await pickAccount(user)
    await user.click(button('다음'))
    expect(ott().getByRole('button', { name: '넷플릭스' })).toHaveAttribute(
      'aria-pressed',
      'true',
    )
    expect(ott().getByRole('button', { name: 'TVING' })).toBeEnabled()
    expect(ott().queryByText(/준비 중/)).toBeNull()
    await user.click(ott().getByRole('button', { name: 'TVING' }))
    await pickTitle(user, '주술회전')
    await user.type(roomField(), '주술회전 정주행')

    expect(
      screen.getByText(
        '같이보기에 공개된 작품만 고를 수 있어요 · 2시즌 47화 · TVING 링크 46 / 47',
      ),
    ).toBeInTheDocument()
    expect(
      screen.getByText(
        'TVING 링크가 없는 회차는 서버와 같이 건너뛰어요. 시작 회차에 링크가 없으면 실행할 수 없어요.',
      ),
    ).toBeInTheDocument()
    // 시계 봇은 링크 없는 회차도 고를 수 있고 칸 오류로 막는다.
    const start = screen.getByLabelText('시작 회차') as HTMLSelectElement
    const unlinked = Array.from(start.options).find(
      (option) => option.value === '4128',
    ) as HTMLOptionElement
    expect(unlinked.textContent).toMatch(/ \(링크 없음\)$/)
    expect(unlinked).toBeEnabled()
    await user.selectOptions(start, '4128')
    expect(
      screen.getByText('시작 회차에 TVING 링크가 없어요.'),
    ).toBeInTheDocument()
    expect(button('실행')).toBeDisabled()
  })

  it('TVING 봇 — 한 바퀴는 TVING 길이, 본문 `settings.provider` TVING, 상세에 「TVING」', async () => {
    const { user } = await renderAdd()
    await pickAccount(user)
    await user.click(button('다음'))
    await user.click(ott().getByRole('button', { name: 'TVING' }))
    await pickTitle(user, '주술회전')
    await user.type(roomField(), '주술회전 정주행')
    expect(screen.getByLabelText('시작 회차')).toHaveValue('4127')
    expect(screen.getByLabelText('끝 회차')).toHaveValue('4174')

    const summary = within(screen.getByRole('region', { name: '한 바퀴 요약' }))
    expect(summary.getByText('도는 회차').nextSibling).toHaveTextContent('46화')
    expect(summary.getByText('링크 없어 건너뜀').nextSibling).toHaveTextContent(
      '1화',
    )
    expect(summary.getByText('화당 길이').nextSibling).toHaveTextContent(
      '23:56~24:06',
    )
    // 러닝타임 설명 셋은 봇 OTT를 따른다(SD-30) — 넷플릭스 글(「TMDB에 2분을 더한 추정치」)이 없다.
    expect(
      summary.getByText('러닝타임은 TVING 회차 정보의 초 값이에요.'),
    ).toBeInTheDocument()
    expect(screen.queryByText(/TMDB에 2분을 더한 추정치/)).toBeNull()
    expect(
      screen.getByText(
        /TVING 러닝타임은 TVING 회차 정보의 초 값이라 실제보다 길지 않아요\.$/,
      ),
    ).toBeInTheDocument()
    expect(
      screen.getByText(/TVING은 보통 앞당김을 0초로 둬요$/),
    ).toBeInTheDocument()

    await user.click(button('실행'))
    await screen.findByRole('heading', { level: 1, name: '귀멸봇' })
    expect(creates()).toHaveLength(1)
    expect(creates()[0].body).toMatchObject({
      accountUid: MOCK_BOT_ACCOUNT_UIDS.demonSlayer,
      settings: {
        cowatchTitleId: 17,
        startCowatchEpisodeId: 4127,
        endCowatchEpisodeId: 4174,
        provider: 'TVING',
      },
    })
    expect(
      await screen.findByText(
        '주술회전 S1E1–S2E23 · TVING · 46화 · 마지막 화가 끝나면 같은 설정으로 다시 열기',
      ),
    ).toBeInTheDocument()
  })
})
