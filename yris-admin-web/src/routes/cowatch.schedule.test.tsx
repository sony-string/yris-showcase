import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { screen, waitFor, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { HttpResponse, http } from 'msw'
import { server } from '@/mocks/server'
import { resetCowatchScheduleMocks } from '@/mocks/cowatch-schedule-handlers'
import {
  addTvingSceneMock,
  attachTvingSceneMock,
  patchCowatchTitleMock,
  resetCowatchTitleMocks,
} from '@/mocks/cowatch-title-handlers'
import { renderAppWithSession } from '@/test/test-utils'
import { problem } from './-cowatch-bots/test-support'

/**
 * 편성표 화면 — 블록 표기, 상세 창의 지우기 조건, 운영 편성 넣기·지우기와 거절 문구.
 *
 * 지금은 2026-10-28(수) 20:10 KST로 고정한다(`Date`만 — 타이머는 실제로 흐른다). 목은 첫 요청 시각을 기준으로
 * 처음 편성을 놓는다: 코타로 17:00 끝남(하늘) · 프리렌 20:00 방송 중(소라) · 프리렌 21:00 방 열림(운영) ·
 * 리틀 위치 23:00 예정(이리스) · 프리렌 목 01:00 예정(운영, 지울 수 있음) · 프리렌 금 23:30~토 00:26(알 수 없는
 * 회원). 시각은 늘 KST로 그리므로 기기 시간대와 상관없이 같은 글이다.
 *
 * 칸·블록은 300개 넘는 버튼이라 `aria-label`로 바로 찾는다(역할 이름 계산을 피한다).
 */

const NOW = new Date('2026-10-28T20:10:00+09:00')
/** 첫 렌더는 라우트 청크를 받은 뒤라 전체 묶음에서 1초를 넘기기도 한다. */
const FIRST_RENDER = { timeout: 5000 }

const BLOCK = {
  ended: '코타로는 1인 가구 수 10/28 17:00~17:52',
  live: '장송의 프리렌 수 10/28 20:00~20:56',
  open: '장송의 프리렌 수 10/28 21:00~21:28',
  member: '리틀 위치 아카데미아 수 10/28 23:00~23:52',
  deletable: '장송의 프리렌 목 10/29 01:00~01:56',
  crossing: '장송의 프리렌 금 10/30 23:30~토 10/31 00:26',
}

beforeEach(() => {
  vi.useFakeTimers({ toFake: ['Date'] })
  vi.setSystemTime(NOW)
  resetCowatchTitleMocks()
  resetCowatchScheduleMocks()
})

afterEach(() => {
  vi.useRealTimers()
})

async function renderPage() {
  const rendered = await renderAppWithSession({
    initialPath: '/cowatch/schedule',
  })
  await screen.findByRole('heading', { level: 1, name: '편성표' }, FIRST_RENDER)
  await screen.findByRole('group', { name: '이번 주 편성표' }, FIRST_RENDER)
  return { ...rendered, user: userEvent.setup() }
}

function block(label: string) {
  return within(screen.getByLabelText(label))
}

async function openDetail(
  user: ReturnType<typeof userEvent.setup>,
  label: string,
) {
  await user.click(screen.getByLabelText(label))
  return within(await screen.findByRole('dialog'))
}

async function openCreate(
  user: ReturnType<typeof userEvent.setup>,
  cell = '수 10/28 22:00 운영 편성 넣기',
) {
  await user.click(screen.getByLabelText(cell))
  const dialog = within(await screen.findByRole('dialog'))
  expect(dialog.getByText('운영 편성 넣기')).toBeInTheDocument()
  return dialog
}

/** 넣기 창에서 프리렌을 고르고 회차 칸이 설 때까지 기다린다. */
async function pickFrieren(
  user: ReturnType<typeof userEvent.setup>,
  dialog: ReturnType<typeof within>,
) {
  await user.click(
    await dialog.findByRole('button', { name: '장송의 프리렌 선택' }),
  )
  await dialog.findByLabelText('시작 회차')
}

describe('편성표 보기', () => {
  it('머리 칩은 이번 주 범위이고 오늘 요일이 표시된다', async () => {
    await renderPage()
    expect(screen.getByText('10/26 월 – 11/1 일')).toBeInTheDocument()
    expect(screen.getByText('수 10/28')).toHaveAttribute('aria-current', 'date')
    expect(screen.getByText('월 10/26')).not.toHaveAttribute('aria-current')
  })

  it('블록에 작품·회차·시각·편성한 사람·상태가 보인다', async () => {
    await renderPage()
    const live = block(BLOCK.live)
    expect(live.getByText('장송의 프리렌')).toBeInTheDocument()
    expect(live.getByText('1~2화 · 20:00~20:56')).toBeInTheDocument()
    expect(live.getByText('소라#555001')).toBeInTheDocument()
    expect(live.getByText('방송 중')).toBeInTheDocument()

    const open = block(BLOCK.open)
    expect(open.getByText('운영 편성')).toBeInTheDocument()
    expect(open.getByText('방 열림')).toBeInTheDocument()

    expect(block(BLOCK.ended).getByText('끝남')).toBeInTheDocument()
    expect(block(BLOCK.member).getByText('이리스#1234')).toBeInTheDocument()
    expect(block(BLOCK.member).getByText('예정')).toBeInTheDocument()
  })

  it('자정을 넘는 편성은 두 요일에 나뉘어 그려진다', async () => {
    await renderPage()
    const parts = screen.getAllByLabelText(BLOCK.crossing)
    expect(parts).toHaveLength(2)
    for (const part of parts) {
      expect(within(part).getByText('알 수 없는 회원')).toBeInTheDocument()
      expect(
        within(part).getByText('S1 28화~S2 1화 · 23:30~00:26'),
      ).toBeInTheDocument()
    }
  })

  it('지금부터 정확히 5분 남은 칸은 버튼이 아니고, 그 다음 칸은 버튼이다', async () => {
    vi.setSystemTime(new Date('2026-10-28T20:25:00+09:00'))
    server.use(
      http.get('*/v1/cowatch-schedule', () =>
        HttpResponse.json({
          weekStart: '2026-10-25T15:00:00Z',
          weekEnd: '2026-11-01T15:00:00Z',
          slots: [],
        }),
      ),
    )
    await renderPage()
    expect(
      screen.getByText(
        '이번 주 편성이 아직 없어요. 빈 칸을 눌러 운영 편성을 넣을 수 있어요.',
      ),
    ).toBeInTheDocument()
    expect(screen.queryByLabelText('수 10/28 20:30 운영 편성 넣기')).toBeNull()
    expect(screen.queryByLabelText('수 10/28 20:00 운영 편성 넣기')).toBeNull()
    expect(screen.getByLabelText('수 10/28 21:00 운영 편성 넣기').tagName).toBe(
      'BUTTON',
    )
  })

  it('편성 안의 칸은 넣기 버튼이 아니다', async () => {
    await renderPage()
    expect(screen.queryByLabelText('수 10/28 23:30 운영 편성 넣기')).toBeNull()
    expect(
      screen.getByLabelText('수 10/28 22:00 운영 편성 넣기'),
    ).toBeInTheDocument()
  })

  it('조회 실패면 영역 오류와 다시 시도가 보인다', async () => {
    server.use(
      http.get('*/v1/cowatch-schedule', () =>
        problem(503, 'upstream-unavailable'),
      ),
    )
    await renderAppWithSession({ initialPath: '/cowatch/schedule' })
    expect(
      await screen.findByText('편성표를 불러오지 못했어요', {}, FIRST_RENDER),
    ).toBeInTheDocument()
    expect(
      screen.getByRole('button', { name: '편성표 다시 시도' }),
    ).toBeInTheDocument()
  })
})

describe('상세 창과 지우기', () => {
  it('회원 편성은 지우기가 없고 보기만 한다는 안내가 있다', async () => {
    const { user } = await renderPage()
    const dialog = await openDetail(user, BLOCK.member)
    expect(dialog.getByText('리틀 위치 아카데미아')).toBeInTheDocument()
    expect(dialog.getByText('S1E1 ~ S1E2')).toBeInTheDocument()
    expect(dialog.getByText('수 10/28 23:00 ~ 23:52')).toBeInTheDocument()
    expect(dialog.getByText('이리스#1234')).toBeInTheDocument()
    expect(
      dialog.getByText('회원 편성은 보기만 할 수 있어요.'),
    ).toBeInTheDocument()
    expect(dialog.queryByRole('button', { name: '지우기' })).toBeNull()
  })

  it('방이 열린 운영 편성은 지우기가 없고 방 여는 시각을 알린다', async () => {
    const { user } = await renderPage()
    const dialog = await openDetail(user, BLOCK.open)
    expect(dialog.getByText('운영 편성')).toBeInTheDocument()
    expect(dialog.getByText(/^r_[0-9a-f]{32}$/)).toBeInTheDocument()
    expect(
      dialog.getByText(
        '방이 열렸거나 열릴 시각(수 10/28 20:00)이 지나 지울 수 없어요.',
      ),
    ).toBeInTheDocument()
    expect(dialog.queryByRole('button', { name: '지우기' })).toBeNull()
  })

  it('지울 수 있는 운영 편성 — 위험 확인 뒤 지우면 블록이 사라진다', async () => {
    const { user } = await renderPage()
    const detail = await openDetail(user, BLOCK.deletable)
    await user.click(detail.getByRole('button', { name: '지우기' }))

    const confirm = within(await screen.findByRole('dialog'))
    expect(confirm.getByText('운영 편성을 지울까요?')).toBeInTheDocument()
    await user.click(confirm.getByRole('button', { name: '지우기' }))

    expect(await screen.findByText('운영 편성을 지웠어요')).toBeInTheDocument()
    await waitFor(() =>
      expect(screen.queryByLabelText(BLOCK.deletable)).toBeNull(),
    )
  })

  it('위험 확인에서 취소하면 지우지 않는다', async () => {
    const { user } = await renderPage()
    const detail = await openDetail(user, BLOCK.deletable)
    await user.click(detail.getByRole('button', { name: '지우기' }))
    const confirm = within(await screen.findByRole('dialog'))
    await user.click(confirm.getByRole('button', { name: '취소' }))
    await waitFor(() => expect(screen.queryByRole('dialog')).toBeNull())
    expect(screen.getByLabelText(BLOCK.deletable)).toBeInTheDocument()
  })

  it('서버가 방이 열렸다고 거절하면 배너로 알리고 블록은 남는다', async () => {
    server.use(
      http.delete('*/v1/cowatch-schedule/slots/:slotId', () =>
        problem(409, 'cowatch-schedule-slot-opened'),
      ),
    )
    const { user } = await renderPage()
    const detail = await openDetail(user, BLOCK.deletable)
    await user.click(detail.getByRole('button', { name: '지우기' }))
    const confirm = within(await screen.findByRole('dialog'))
    await user.click(confirm.getByRole('button', { name: '지우기' }))

    expect(await screen.findByRole('alert')).toHaveTextContent(
      '방이 이미 열려 지울 수 없어요. 방은 시작 1시간 전에 열려요.',
    )
    expect(screen.getByLabelText(BLOCK.deletable)).toBeInTheDocument()
  })
})

describe('운영 편성 넣기', () => {
  it('빈 칸 → 작품·회차 고르기 → 끝 예상 → 넣기 → 새 블록', async () => {
    const { user } = await renderPage()
    const dialog = await openCreate(user)
    expect(dialog.getByLabelText('요일')).toHaveDisplayValue('수 10/28')
    expect(dialog.getByLabelText('시각')).toHaveDisplayValue('22:00')
    expect(dialog.getByRole('button', { name: '넣기' })).toBeDisabled()

    await pickFrieren(user, dialog)
    // 기본값: 시작 = 링크 있는 첫 회차, 끝 = 시작.
    expect(dialog.getByLabelText('시작 회차')).toHaveValue('501')
    expect(dialog.getByLabelText('끝 회차')).toHaveValue('501')
    expect(dialog.getByText('끝 22:28 예상 · 28분')).toBeInTheDocument()

    await user.selectOptions(dialog.getByLabelText('끝 회차'), '502')
    expect(dialog.getByText('끝 22:56 예상 · 56분')).toBeInTheDocument()

    await user.click(dialog.getByRole('button', { name: '넣기' }))
    await waitFor(() => expect(screen.queryByRole('dialog')).toBeNull())
    expect(await screen.findByText('운영 편성을 넣었어요')).toBeInTheDocument()

    const created = within(
      await screen.findByLabelText('장송의 프리렌 수 10/28 22:00~22:56'),
    )
    expect(created.getByText('운영 편성')).toBeInTheDocument()
    expect(created.getByText('예정')).toBeInTheDocument()
  })

  it('다음 편성과 겹치면 사유가 보이고 넣기가 꺼진다', async () => {
    const { user } = await renderPage()
    const dialog = await openCreate(user)
    await pickFrieren(user, dialog)
    await user.selectOptions(dialog.getByLabelText('끝 회차'), '503')
    expect(
      dialog.getByText('다음 편성(23:00 리틀 위치 아카데미아)과 겹쳐요.'),
    ).toBeInTheDocument()
    expect(dialog.getByRole('button', { name: '넣기' })).toBeDisabled()
  })

  it('끝 회차가 시작보다 앞이면 사유가 보인다', async () => {
    const { user } = await renderPage()
    const dialog = await openCreate(user)
    await pickFrieren(user, dialog)
    await user.selectOptions(dialog.getByLabelText('시작 회차'), '503')
    await user.selectOptions(dialog.getByLabelText('끝 회차'), '502')
    expect(
      dialog.getByText('끝 회차가 시작 회차보다 앞이에요.'),
    ).toBeInTheDocument()
    expect(dialog.getByRole('button', { name: '넣기' })).toBeDisabled()
  })

  it('지난 시각으로 바꾸면 5분 안내가 보인다', async () => {
    const { user } = await renderPage()
    const dialog = await openCreate(user)
    await pickFrieren(user, dialog)
    await user.selectOptions(dialog.getByLabelText('시각'), '20:00')
    expect(
      dialog.getByText('지금부터 5분 넘게 남은 이번 주 시각만 넣을 수 있어요.'),
    ).toBeInTheDocument()
    expect(dialog.getByRole('button', { name: '넣기' })).toBeDisabled()
  })

  it('서버가 겹침으로 거절하면 창 안에 문구가 보이고 창은 남는다', async () => {
    server.use(
      http.post('*/v1/cowatch-schedule/slots', () =>
        problem(409, 'cowatch-schedule-slot-overlap'),
      ),
    )
    const { user } = await renderPage()
    const dialog = await openCreate(user)
    await pickFrieren(user, dialog)
    await user.click(dialog.getByRole('button', { name: '넣기' }))
    expect(
      await dialog.findByText(
        '다른 편성과 겹쳐요. 다시 받은 편성표에서 빈 시각을 골라 주세요.',
      ),
    ).toBeInTheDocument()
    expect(screen.getByRole('dialog')).toBeInTheDocument()
  })
})

describe('W17 — 운영 편성 OTT (SPEC-FDH-409-admin §3.11)', () => {
  /** 주술회전(17) — 넷플릭스는 1기만, TVING은 47화 모두. 1기 4화(4130)만 TVING 링크를 뗀다. */
  beforeEach(() => {
    addTvingSceneMock()
    attachTvingSceneMock()
    patchCowatchTitleMock(17, (title) => {
      for (const episode of title.episodes) {
        if (episode.cowatchEpisodeId === 4130) episode.tving = null
      }
    })
  })

  async function pickJujutsu(
    user: ReturnType<typeof userEvent.setup>,
    dialog: ReturnType<typeof within>,
  ) {
    await user.click(
      await dialog.findByRole('button', { name: '주술회전 선택' }),
    )
    await dialog.findByLabelText('시작 회차')
  }

  function option(
    dialog: ReturnType<typeof within>,
    label: string,
    cowatchEpisodeId: number,
  ) {
    const select = dialog.getByLabelText(label) as HTMLSelectElement
    return Array.from(select.options).find(
      (item) => item.value === String(cowatchEpisodeId),
    ) as HTMLOptionElement
  }

  it('TVING — 링크 없는 회차는 「(링크 없음)」 꺼짐, 끝 시각은 TVING 길이, 본문 `provider` TVING, 상세 OTT', async () => {
    let body: unknown
    server.use(
      http.post('*/v1/cowatch-schedule/slots', async ({ request }) => {
        body = await request.clone().json()
        return undefined
      }),
    )
    const { user } = await renderPage()
    const dialog = await openCreate(user)
    const ott = within(dialog.getByRole('group', { name: 'OTT' }))
    expect(ott.getByRole('button', { name: '넷플릭스' })).toHaveAttribute(
      'aria-pressed',
      'true',
    )
    await user.click(ott.getByRole('button', { name: 'TVING' }))
    expect(ott.getByRole('button', { name: 'TVING' })).toHaveAttribute(
      'aria-pressed',
      'true',
    )

    await pickJujutsu(user, dialog)
    expect(
      dialog.getByText(
        '같이보기에 공개된 작품만 고를 수 있어요 · 2시즌 47화 · TVING 링크 46 / 47',
      ),
    ).toBeInTheDocument()
    const unlinked = option(dialog, '시작 회차', 4130)
    expect(unlinked.textContent).toMatch(/ \(링크 없음\)$/)
    expect(unlinked).toBeDisabled()
    // 넷플릭스 링크가 없는 2기도 TVING이면 고를 수 있다.
    expect(option(dialog, '끝 회차', 4152)).toBeEnabled()
    expect(option(dialog, '끝 회차', 4152).textContent).not.toMatch(/링크 없음/)

    // 1기 1~2화 — 1,446 + 1,440초(넷플릭스 길이 1,560초 × 2가 아니다).
    expect(dialog.getByLabelText('시작 회차')).toHaveValue('4127')
    await user.selectOptions(dialog.getByLabelText('끝 회차'), '4128')
    expect(dialog.getByText('끝 22:48 예상 · 48분')).toBeInTheDocument()

    await user.click(dialog.getByRole('button', { name: '넣기' }))
    await waitFor(() => expect(screen.queryByRole('dialog')).toBeNull())
    expect(body).toMatchObject({
      cowatchTitleId: 17,
      episodeRange: { startCowatchEpisodeId: 4127, endCowatchEpisodeId: 4128 },
      provider: 'TVING',
    })

    const detail = await openDetail(user, '주술회전 수 10/28 22:00~22:48')
    expect(detail.getByText('OTT').nextSibling).toHaveTextContent('TVING')
  })

  it('범위 가운데 TVING 링크 없는 회차가 있으면 사유 「TVING 링크가 없는 회차가 있어요.」·넣기 꺼짐', async () => {
    const { user } = await renderPage()
    const dialog = await openCreate(user)
    await user.click(
      within(dialog.getByRole('group', { name: 'OTT' })).getByRole('button', {
        name: 'TVING',
      }),
    )
    await pickJujutsu(user, dialog)
    await user.selectOptions(dialog.getByLabelText('시작 회차'), '4129')
    await user.selectOptions(dialog.getByLabelText('끝 회차'), '4131')
    expect(
      dialog.getByText('TVING 링크가 없는 회차가 있어요.'),
    ).toBeInTheDocument()
    expect(dialog.getByRole('button', { name: '넣기' })).toBeDisabled()
  })

  it('OTT를 바꾸면 새 OTT 링크가 없는 고른 회차를 비우고 기본값으로 돌아간다', async () => {
    const { user } = await renderPage()
    const dialog = await openCreate(user)
    const ott = within(dialog.getByRole('group', { name: 'OTT' }))
    await user.click(ott.getByRole('button', { name: 'TVING' }))
    await pickJujutsu(user, dialog)
    await user.selectOptions(dialog.getByLabelText('시작 회차'), '4152')
    expect(dialog.getByLabelText('끝 회차')).toHaveValue('4152')

    // 2기 1화(4152)는 넷플릭스 링크가 없다 → 시작은 넷플릭스 첫 링크 회차, 끝 = 시작.
    await user.click(ott.getByRole('button', { name: '넷플릭스' }))
    expect(dialog.getByLabelText('시작 회차')).toHaveValue('4127')
    expect(dialog.getByLabelText('끝 회차')).toHaveValue('4127')
    expect(option(dialog, '시작 회차', 4152)).toBeDisabled()
    expect(dialog.getByText('끝 22:26 예상 · 26분')).toBeInTheDocument()
  })
})

describe('W27 — 편성표 블록 OTT 칩 (SPEC-FDH-409-admin §3.11, SD-35)', () => {
  /** 한 편성 블록 응답 — 이번 주 수요일 `hour`:00부터 `minutes`분(기본 48분), 운영 편성, 예정. */
  function slotOf(
    slotId: string,
    provider: string,
    hour: number,
    minutes = 48,
  ) {
    const start = new Date(`2026-10-28T${hour}:00:00+09:00`)
    return {
      slotId,
      startsAt: start.toISOString(),
      endsAt: new Date(start.getTime() + minutes * 60_000).toISOString(),
      opensAt: new Date(start.getTime() - 60 * 60_000).toISOString(),
      anime: { cowatchTitleId: 17, title: '주술회전', coverAssetUrl: null },
      episodeRange: {
        start: { cowatchEpisodeId: 4127, season: 1, episode: 1 },
        end: { cowatchEpisodeId: 4128, season: 1, episode: 2 },
      },
      provider,
      scheduledBy: null,
      status: 'SCHEDULED',
      roomId: null,
      deletable: true,
    }
  }

  it('넷플릭스 편성은 「넷플릭스」 칩, TVING은 「TVING」 칩, 모르는 OTT 값은 칩이 없고 상태 알약은 첫 줄 그대로다', async () => {
    server.use(
      http.get('*/v1/cowatch-schedule', () =>
        HttpResponse.json({
          weekStart: new Date('2026-10-26T00:00:00+09:00').toISOString(),
          weekEnd: new Date('2026-11-02T00:00:00+09:00').toISOString(),
          slots: [
            slotOf('s_netflix', 'NETFLIX', 21),
            slotOf('s_tving', 'TVING', 22),
            slotOf('s_wavve', 'WAVVE', 23),
          ],
        }),
      ),
    )
    await renderPage()

    const netflix = block('주술회전 수 10/28 21:00~21:48')
    expect(netflix.getByText('넷플릭스')).toBeInTheDocument()
    expect(netflix.queryByText('TVING')).toBeNull()
    const tving = block('주술회전 수 10/28 22:00~22:48')
    expect(tving.getByText('TVING')).toBeInTheDocument()
    // 칩과 상태 알약은 블록 첫 줄(작품명 줄)에 함께 있다.
    expect(tving.getByText('TVING').closest('span.flex.w-full')).toBe(
      tving.getByText('예정').closest('span.flex.w-full'),
    )
    const wavve = block('주술회전 수 10/28 23:00~23:48')
    expect(wavve.queryByText('넷플릭스')).toBeNull()
    expect(wavve.queryByText('WAVVE')).toBeNull()
    expect(wavve.getByText('예정')).toBeInTheDocument()
  })

  it('처음 편성(넷플릭스)은 블록에 「넷플릭스」 칩이 있다', async () => {
    await renderPage()
    expect(block(BLOCK.live).getByText('넷플릭스')).toBeInTheDocument()
    expect(block(BLOCK.live).getByText('방송 중')).toBeInTheDocument()
  })

  it('36분보다 짧은 블록은 칩을 그리지 않고, 36분 블록은 그린다 — 상태 알약은 그대로다', async () => {
    server.use(
      http.get('*/v1/cowatch-schedule', () =>
        HttpResponse.json({
          weekStart: new Date('2026-10-26T00:00:00+09:00').toISOString(),
          weekEnd: new Date('2026-11-02T00:00:00+09:00').toISOString(),
          slots: [
            slotOf('s_24', 'TVING', 20, 24),
            slotOf('s_35', 'NETFLIX', 21, 35),
            slotOf('s_36', 'TVING', 22, 36),
          ],
        }),
      ),
    )
    await renderPage()

    const one = block('주술회전 수 10/28 20:00~20:24')
    expect(one.queryByText('TVING')).toBeNull()
    expect(one.getByText('예정')).toBeInTheDocument()
    const short = block('주술회전 수 10/28 21:00~21:35')
    expect(short.queryByText('넷플릭스')).toBeNull()
    expect(short.getByText('예정')).toBeInTheDocument()
    expect(
      block('주술회전 수 10/28 22:00~22:36').getByText('TVING'),
    ).toBeInTheDocument()
  })

  it('처음 편성의 짧은 블록(28분)·자정에서 나뉜 짧은 조각(30분·26분)에도 칩이 없다', async () => {
    await renderPage()
    expect(block(BLOCK.open).queryByText('넷플릭스')).toBeNull()
    expect(block(BLOCK.open).getByText('방 열림')).toBeInTheDocument()
    for (const part of screen.getAllByLabelText(BLOCK.crossing)) {
      expect(within(part).queryByText('넷플릭스')).toBeNull()
    }
  })
})
