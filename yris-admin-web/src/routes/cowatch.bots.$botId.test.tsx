import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { act, screen, waitFor, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { HttpResponse, http } from 'msw'
import { formatShortTimestamp } from '@/lib/format-timestamp'
import { server } from '@/mocks/server'
import {
  MOCK_BOT_IDS,
  cowatchBotMockDetail,
  patchCowatchBotMock,
  pushCowatchBotEventMock,
  resetCowatchBotMocks,
  setCowatchBotEventsMock,
  setMockBotServerReachable,
} from '@/mocks/cowatch-bot-handlers'
import { resetCowatchTitleMocks } from '@/mocks/cowatch-title-handlers'
import { renderAppWithSession } from '@/test/test-utils'
import {
  botRow,
  botRowNames,
  problem,
  recordBotRequests,
} from './-cowatch-bots/test-support'

/**
 * 봇 상세·최근 기록·지우기 (SPEC-FDH-307-admin-fe §4 케이스 84~85·87~102·105~108·119~122·134·135).
 *
 * 목 처음 상태(§3.8): 진격봇 운영 중(S1E7 12:30 / 26:00, 시청 3, 기록 25건) · 프리렌봇 여는 중 ·
 * 체인소봇 꺼짐(어드민 중지) · 주술봇 꺼짐(로그인 거절, 기록 7건).
 */

const recorder = recordBotRequests()
const {
  attack: ATTACK,
  frieren: FRIEREN,
  chainsaw: CHAINSAW,
  jujutsu: JUJUTSU,
} = MOCK_BOT_IDS

beforeEach(() => {
  recorder.clear()
  resetCowatchTitleMocks()
  resetCowatchBotMocks()
})

afterEach(() => {
  vi.useRealTimers()
  vi.unstubAllEnvs()
})

async function renderDetail(botId: string, name: string) {
  const rendered = await renderAppWithSession({
    initialPath: `/cowatch/bots/${botId}`,
  })
  await screen.findByRole('heading', { level: 1, name })
  return { ...rendered, user: userEvent.setup() }
}

function main() {
  return within(screen.getByRole('main'))
}

function card(name: string) {
  return within(screen.getByRole('region', { name }))
}

function statusValue(label: string) {
  const term = card('상태').getByText(label)
  return term.nextSibling as HTMLElement
}

function detailGets(botId: string) {
  return recorder.to(`/${botId}`).length
}

function eventGets(botId: string) {
  return recorder.to(`/${botId}/events`).length
}

function eventRows() {
  return within(screen.getByRole('table', { name: '최근 기록' }))
    .getAllByRole('row')
    .slice(1)
}

describe('상세', () => {
  it('케이스 84 — 운영 중: 머리·지금 방·상태·봇 계정, 계약 밖 글 없음', async () => {
    vi.useFakeTimers({ shouldAdvanceTime: true })
    vi.setSystemTime(new Date(2026, 9, 20, 14, 0, 0))
    await renderDetail(ATTACK, '진격봇')
    const page = main()
    expect(page.getByText('#004213')).toBeInTheDocument()
    expect(page.getByText('운영 중')).toBeInTheDocument()
    expect(
      page.getByText(
        '진격의 거인 S1E1–S4E35 · 넷플릭스 · 94화 · 마지막 화가 끝나면 같은 설정으로 다시 열기',
      ),
    ).toBeInTheDocument()
    expect(page.getByRole('button', { name: '새로고침' })).toBeInTheDocument()
    expect(page.getByRole('link', { name: '설정 바꾸기' })).toBeInTheDocument()
    expect(page.getByRole('button', { name: '중지' })).toBeInTheDocument()

    const room = card('지금 방')
    expect(room.getByText('진격의 거인 정주행')).toBeInTheDocument()
    expect(
      room.getByText(
        `공개방 · ${formatShortTimestamp('2026-10-19T23:40:00.000Z')}에 열림 · 방 r_01a1…4d7e`,
      ),
    ).toBeInTheDocument()
    expect(
      room.getByText('S1E7 · 작은 칼날: 트로스트 구 공방전 Pt. 3'),
    ).toBeInTheDocument()
    expect(room.getByText('12:30 / 26:00')).toBeInTheDocument()
    expect(room.getByText('다음 화 S1E8까지 13분 30초')).toBeInTheDocument()

    await waitFor(() => expect(eventRows().length).toBeGreaterThan(0))
    expect(statusValue('시청 인원')).toHaveTextContent('3명봇 포함')
    expect(statusValue('한 바퀴 진행')).toHaveTextContent(
      `7 / 94화이번 바퀴 ${formatShortTimestamp('2026-10-19T23:40:00.000Z')}부터`,
    )
    expect(statusValue('로그인')).toHaveTextContent('정상')
    expect(statusValue('연결')).toHaveTextContent(
      '연결됨마지막 보고 방금 · 오늘 끊김 1번',
    )
    expect(
      card('봇 계정').getByText(
        `이번 실행 ${formatShortTimestamp('2026-10-19T23:38:00.000Z')}`,
      ),
    ).toBeInTheDocument()
    expect(page.queryByText(/로그인 갱신 \d|마지막 갱신/)).toBeNull()
    expect(page.queryByText(/admin-example/)).toBeNull()
  })

  it('케이스 85 — 다시 받기 사이에도 위치가 흐른다(30초 뒤 13:00)', async () => {
    vi.useFakeTimers({ shouldAdvanceTime: true })
    await renderDetail(ATTACK, '진격봇')
    await act(async () => {
      await vi.advanceTimersByTimeAsync(30_000)
    })
    const room = card('지금 방')
    expect(await room.findByText('13:00 / 26:00')).toBeInTheDocument()
    expect(room.getByText('다음 화 S1E8까지 13분')).toBeInTheDocument()
  })

  it('케이스 87 — 다시 붙는 중: 연결 「다시 붙는 중」(주황), 위치 고정', async () => {
    vi.useFakeTimers({ shouldAdvanceTime: true })
    patchCowatchBotMock(ATTACK, (bot) => {
      if (bot.run.progress) bot.run.progress.connection = 'RECONNECTING'
    })
    await renderDetail(ATTACK, '진격봇')
    expect(card('상태').getByText('다시 붙는 중')).toHaveClass(
      'text-orange-vivid',
    )
    await act(async () => {
      await vi.advanceTimersByTimeAsync(10_000)
    })
    expect(card('지금 방').getByText('12:30 / 26:00')).toBeInTheDocument()
  })

  it('케이스 88 — 보고 끊김 배너는 운영 중에만', async () => {
    const twoMinutesAgo = new Date(Date.now() - 120_000).toISOString()
    patchCowatchBotMock(ATTACK, (bot) => {
      bot.run.lastReportAt = twoMinutesAgo
    })
    patchCowatchBotMock(CHAINSAW, (bot) => {
      bot.run.lastReportAt = twoMinutesAgo
    })
    const first = await renderDetail(ATTACK, '진격봇')
    expect(
      screen.getByText('봇 상태 보고가 1분 넘게 없어요 · 마지막 보고 2분 전'),
    ).toBeInTheDocument()
    first.unmount()
    await renderDetail(CHAINSAW, '체인소봇')
    expect(screen.queryByText(/봇 상태 보고가 1분 넘게 없어요/)).toBeNull()
  })

  it('케이스 89 — 여는 중: 「새 방을 여는 중」 한 줄, 시청·한 바퀴·연결 「—」, 로그인 정상, 「중지」', async () => {
    await renderDetail(FRIEREN, '프리렌봇')
    expect(card('지금 방').getByText('새 방을 여는 중')).toBeInTheDocument()
    expect(card('지금 방').queryByText('지금 회차')).toBeNull()
    expect(statusValue('시청 인원')).toHaveTextContent(/^—$/)
    expect(statusValue('한 바퀴 진행')).toHaveTextContent(/^—$/)
    expect(statusValue('연결').firstChild).toHaveTextContent(/^—$/)
    expect(statusValue('로그인')).toHaveTextContent('정상')
    expect(main().getByRole('button', { name: '중지' })).toBeInTheDocument()
  })

  it('케이스 90 — 로그인 거절로 끝남: 알약 둘·종료 배너·방 없음·종료 사유, 계약 밖 글 없음', async () => {
    await renderDetail(JUJUTSU, '주술봇')
    const page = main()
    expect(page.getAllByText('꺼짐')[0]).toBeInTheDocument()
    expect(
      page.getAllByText('로그인 거절로 끝남').length,
    ).toBeGreaterThanOrEqual(2)
    expect(page.getByText('봇이 끝났어요 · 로그인 거절')).toBeInTheDocument()
    expect(
      page.getByText(/^봇은 1회용이에요\. 다시 붙으려다/),
    ).toBeInTheDocument()
    expect(page.getAllByRole('button', { name: '실행' })).toHaveLength(2)
    const room = card('지금 방')
    expect(room.getByText('방 없음')).toBeInTheDocument()
    expect(
      room.getByText('꺼져 있어요. 「실행」하면 시작 회차부터 새 방을 열어요.'),
    ).toBeInTheDocument()
    expect(room.getByText('지금 회차').nextSibling).toHaveTextContent('—')
    expect(statusValue('시청 인원')).toHaveTextContent(/^—$/)
    expect(statusValue('한 바퀴 진행')).toHaveTextContent(/^—$/)
    expect(statusValue('종료 사유')).toHaveTextContent(
      `로그인 거절로 끝남${formatShortTimestamp('2026-10-20T15:26:01.000Z')}`,
    )
    expect(statusValue('연결')).toHaveTextContent(/^끝남마지막 보고/)
    expect(
      card('봇 계정').getByText(
        `마지막 실행 ${formatShortTimestamp('2026-10-20T08:58:00.000Z')}`,
      ),
    ).toBeInTheDocument()
    expect(page.queryByText(/화에서 멈춤|S1E9에서|admin-example/)).toBeNull()
  })

  it.each([
    ['ADMIN', '어드민 중지', /^어드민이 중지했어요\./, 'bg-blue-subtle'],
    [
      'FINAL_EPISODE_ENDED',
      '마지막 화',
      /^마지막 화가 끝났고 다시 열기가/,
      'bg-blue-subtle',
    ],
    ['LOGIN_REJECTED', '로그인 거절', /^봇은 1회용이에요\./, 'bg-red-subtle'],
    [
      'LOGIN_EXPIRED',
      '로그인 만료',
      /^로그인 값이 만료돼 끝났고/,
      'bg-red-subtle',
    ],
    [
      'RECONSENT_REQUIRED',
      '재동의 필요',
      /^봇 계정에 약관 재동의가 필요해/,
      'bg-red-subtle',
    ],
    [
      'CRASHED',
      '비정상 종료',
      /^봇 프로세스가 비정상으로 끝났고/,
      'bg-red-subtle',
    ],
  ])('케이스 91 — 종료 배너 %s', async (reason, name, body, tone) => {
    patchCowatchBotMock(CHAINSAW, (bot) => {
      bot.run.endReason = reason
    })
    await renderDetail(CHAINSAW, '체인소봇')
    const title = screen.getByText(`봇이 끝났어요 · ${name}`)
    expect(title.parentElement).toHaveClass(tone)
    expect(screen.getByText(body)).toBeInTheDocument()
  })

  it('케이스 92 — 배너 「실행」·머리 「실행」 둘 다 같은 실행 창', async () => {
    const { user } = await renderDetail(JUJUTSU, '주술봇')
    const [head, banner] = main().getAllByRole('button', { name: '실행' })
    for (const trigger of [banner, head]) {
      await user.click(trigger)
      const dialog = within(await screen.findByRole('dialog'))
      expect(dialog.getByText('주술봇을 실행할까요?')).toBeInTheDocument()
      expect(
        dialog.getByText('주술봇 #072254 · 주술회전 S1E1–S1E24'),
      ).toBeInTheDocument()
      await user.click(dialog.getByRole('button', { name: '취소' }))
      await waitFor(() => expect(screen.queryByRole('dialog')).toBeNull())
    }
  })

  it('케이스 93 — 바뀐 설정 대기 줄은 상세에만', async () => {
    const line =
      '바뀐 설정은 새 방부터 써요. 지금 방은 바꾸기 전 설정으로 끝까지 가요.'
    patchCowatchBotMock(ATTACK, (bot) => {
      bot.run.pendingConfigVersion = 4
    })
    const first = await renderDetail(ATTACK, '진격봇')
    expect(screen.getByText(line)).toBeInTheDocument()
    first.unmount()
    const list = await renderAppWithSession({ initialPath: '/cowatch/bots' })
    await screen.findByRole('table', { name: '봇 목록' })
    expect(screen.queryByText(line)).toBeNull()
    list.unmount()
    patchCowatchBotMock(ATTACK, (bot) => {
      bot.run.pendingConfigVersion = null
    })
    await renderDetail(ATTACK, '진격봇')
    expect(screen.queryByText(line)).toBeNull()
  })

  it('케이스 94 — 로비 링크는 사용자 웹 주소가 있을 때만 새 탭', async () => {
    vi.stubEnv('VITE_WEB_BASE_URL', 'https://yris.example')
    const first = await renderDetail(ATTACK, '진격봇')
    const link = card('지금 방').getByRole('link', { name: '로비에서 보기 ↗' })
    expect(link).toHaveAttribute('href', 'https://yris.example/cowatch')
    expect(link).toHaveAttribute('target', '_blank')
    first.unmount()
    vi.stubEnv('VITE_WEB_BASE_URL', '')
    await renderDetail(ATTACK, '진격봇')
    expect(card('지금 방').queryByRole('link')).toBeNull()
  })

  it('케이스 95 — 대기 안내 카드: 보내는 때·빈 문구 「보내지 않음」', async () => {
    const first = await renderDetail(ATTACK, '진격봇')
    const notice = card('대기 안내 채팅')
    expect(notice.getByText('보내는 때').nextSibling).toHaveTextContent(
      '다음 화 2분 전',
    )
    first.unmount()
    const second = await renderDetail(CHAINSAW, '체인소봇')
    const chainsaw = card('대기 안내 채팅')
    expect(chainsaw.getByText('다음 화').nextSibling).toHaveTextContent(
      '보내지 않음',
    )
    expect(chainsaw.getByText('다음 화').nextSibling).toHaveClass(
      'text-secondary/70',
    )
    second.unmount()
    patchCowatchBotMock(CHAINSAW, (bot) => {
      bot.settings.waitNotice = {
        ...bot.settings.waitNotice,
        nextEpisodeText: '',
        finalEpisodeText: '',
      }
    })
    await renderDetail(CHAINSAW, '체인소봇')
    expect(
      card('대기 안내 채팅').getByText('보내는 때').nextSibling,
    ).toHaveTextContent('보내지 않음')
  })

  it('케이스 96 — 404: 안내·「봇 방 목록으로」, 20초 뒤 GET 없음', async () => {
    vi.useFakeTimers({ shouldAdvanceTime: true })
    server.use(
      http.get('*/v1/cowatch-bots/:botId', () =>
        problem(404, 'cowatch-bot-not-found'),
      ),
    )
    await renderAppWithSession({ initialPath: `/cowatch/bots/${ATTACK}` })
    expect(
      await screen.findByText(
        '봇을 찾을 수 없어요. 지웠거나 봇 서버가 다시 시작됐어요.',
      ),
    ).toBeInTheDocument()
    expect(
      screen.getByRole('link', { name: '봇 방 목록으로' }),
    ).toBeInTheDocument()
    const count = detailGets(ATTACK)
    await act(async () => {
      await vi.advanceTimersByTimeAsync(20_000)
    })
    expect(detailGets(ATTACK)).toBe(count)
  })

  it('케이스 97 — 봇 서버 연결 실패: 안내·「새로고침」·「봇 방 목록으로」만', async () => {
    setMockBotServerReachable(false)
    await renderAppWithSession({ initialPath: `/cowatch/bots/${ATTACK}` })
    expect(
      await screen.findByText('봇 서버에 연결할 수 없어요'),
    ).toBeInTheDocument()
    expect(screen.getByRole('button', { name: '새로고침' })).toBeInTheDocument()
    expect(
      screen.getByRole('link', { name: '봇 방 목록으로' }),
    ).toBeInTheDocument()
    expect(screen.queryByRole('heading', { level: 1 })).toBeNull()
    expect(screen.queryByRole('region', { name: '지금 방' })).toBeNull()
  })

  it.each(['/cowatch/bots/12', '/cowatch/bots/12/settings'])(
    '케이스 98 — %s는 요청 없이 없는 페이지',
    async (initialPath) => {
      await renderAppWithSession({ initialPath })
      expect(
        await screen.findByText('페이지를 찾을 수 없습니다'),
      ).toBeInTheDocument()
      expect(recorder.requests).toHaveLength(0)
    },
  )

  it('케이스 99 — 20초마다 상세·기록 GET', async () => {
    vi.useFakeTimers({ shouldAdvanceTime: true })
    await renderDetail(ATTACK, '진격봇')
    await waitFor(() => expect(eventGets(ATTACK)).toBe(1))
    expect(detailGets(ATTACK)).toBe(1)
    await act(async () => {
      await vi.advanceTimersByTimeAsync(20_000)
    })
    await waitFor(() => expect(detailGets(ATTACK)).toBe(2))
    await waitFor(() => expect(eventGets(ATTACK)).toBe(2))
  })

  it('케이스 100 — 명령 응답의 이름이 null이어도 화면은 다시 받은 상세로 그린다', async () => {
    server.use(
      http.post('*/v1/cowatch-bots/:botId/stop', () => {
        patchCowatchBotMock(ATTACK, (bot) => {
          bot.run = {
            ...bot.run,
            status: 'OFF',
            endReason: 'ADMIN',
            endedAt: new Date().toISOString(),
            progress: null,
          }
        })
        const detail = cowatchBotMockDetail(ATTACK)
        return HttpResponse.json({
          ...detail,
          account: { ...detail.account, nickname: null },
          title: { ...detail.title, titleKo: null },
        })
      }),
    )
    const { user } = await renderDetail(ATTACK, '진격봇')
    await user.click(main().getByRole('button', { name: '중지' }))
    const dialog = within(await screen.findByRole('dialog'))
    await user.click(dialog.getByRole('button', { name: '중지' }))
    expect(
      await screen.findByText('봇이 끝났어요 · 어드민 중지'),
    ).toBeInTheDocument()
    expect(
      screen.getByRole('heading', { level: 1, name: '진격봇' }),
    ).toBeInTheDocument()
    expect(main().getByText(/^진격의 거인 S1E1–S4E35/)).toBeInTheDocument()
    expect(main().queryByText('닉네임 없음')).toBeNull()
  })

  it('케이스 101 — 기록만 실패하면 기록 카드만 영역 오류', async () => {
    server.use(
      http.get('*/v1/cowatch-bots/:botId/events', () =>
        problem(503, 'upstream-unavailable'),
      ),
    )
    await renderDetail(ATTACK, '진격봇')
    expect(
      await screen.findByText('최근 기록을 불러오지 못했어요'),
    ).toBeInTheDocument()
    expect(
      screen.getByRole('button', { name: '최근 기록 다시 시도' }),
    ).toBeInTheDocument()
    expect(card('지금 방').getByText('진격의 거인 정주행')).toBeInTheDocument()
    expect(card('상태').getByText('시청 인원')).toBeInTheDocument()
  })
})

describe('최근 기록', () => {
  it('케이스 102 — 25건: 머리 안내, 1페이지 20행(받은 순서), 2페이지 5행', async () => {
    const { user } = await renderDetail(ATTACK, '진격봇')
    const events = screen.getByRole('group', { name: '최근 기록' })
    expect(
      within(events).getByText('봇 서버 메모리 · 최신순 · 최근 200건'),
    ).toBeInTheDocument()
    await waitFor(() => expect(eventRows()).toHaveLength(20))
    expect(eventRows()[0]).toHaveTextContent('다음 화로S1E6 → S1E7')
    expect(eventRows()[12]).toHaveTextContent('방 열림')
    expect(eventRows()[19]).toHaveTextContent(
      '로그인 거절로그인 갱신이 거절됐어요',
    )
    const pager = screen.getByRole('navigation', { name: '최근 기록 페이지' })
    await user.click(within(pager).getByRole('button', { name: '2페이지' }))
    await waitFor(() => expect(eventRows()).toHaveLength(5))
    expect(eventRows()[4]).toHaveTextContent(
      '방 열림「진격의 거인 정주행」 S1E1부터',
    )
  })

  it('케이스 105 — 이어진 기록도 한 건 한 줄', async () => {
    setCowatchBotEventsMock(ATTACK, [
      { type: 'DISCONNECTED', detail: { code: 1006, cause: 'NETWORK' } },
      { type: 'RECONNECTED', detail: { afterMs: 2000 } },
    ])
    await renderDetail(ATTACK, '진격봇')
    await waitFor(() => expect(eventRows()).toHaveLength(2))
    expect(eventRows()[0]).toHaveTextContent('다시 붙음2초 뒤 다시 연결')
    expect(eventRows()[1]).toHaveTextContent('연결 끊김네트워크 끊김(1006)')
  })

  it('케이스 106 — 0건이면 「기록이 없어요」, 모르는 종류는 「기타」·빈 내용', async () => {
    const first = await renderDetail(FRIEREN, '프리렌봇')
    expect(await screen.findByText('기록이 없어요')).toBeInTheDocument()
    first.unmount()
    setCowatchBotEventsMock(ATTACK, [{ type: 'UNKNOWN', detail: { x: 1 } }])
    await renderDetail(ATTACK, '진격봇')
    await waitFor(() => expect(eventRows()).toHaveLength(1))
    const cells = within(eventRows()[0]).getAllByRole('cell')
    expect(cells[1]).toHaveTextContent('기타')
    expect(cells[2]).toHaveTextContent(/^$/)
  })

  it('케이스 107 — 2페이지를 보는 중에도 20초 다시 받기, 쪽 유지, 줄이 밀림', async () => {
    vi.useFakeTimers({ shouldAdvanceTime: true })
    const { user } = await renderDetail(ATTACK, '진격봇')
    await waitFor(() => expect(eventRows()).toHaveLength(20))
    const shifted = [eventRows()[18].textContent, eventRows()[19].textContent]
    const pager = screen.getByRole('navigation', { name: '최근 기록 페이지' })
    await user.click(within(pager).getByRole('button', { name: '2페이지' }))
    await waitFor(() => expect(eventRows()).toHaveLength(5))
    pushCowatchBotEventMock(ATTACK, 'LOGIN_REFRESHED', {})
    pushCowatchBotEventMock(ATTACK, 'LOGIN_REFRESHED', {})
    await act(async () => {
      await vi.advanceTimersByTimeAsync(20_000)
    })
    await waitFor(() => expect(eventGets(ATTACK)).toBe(2))
    await waitFor(() => expect(eventRows()).toHaveLength(7))
    expect(
      within(
        screen.getByRole('navigation', { name: '최근 기록 페이지' }),
      ).getByRole('button', { name: '2페이지' }),
    ).toHaveAttribute('aria-current', 'page')
    expect([eventRows()[0].textContent, eventRows()[1].textContent]).toEqual(
      shifted,
    )
  })

  it('케이스 108 — 2페이지를 보는 중 기록이 15건으로 줄면 1페이지로', async () => {
    const { user } = await renderDetail(ATTACK, '진격봇')
    await waitFor(() => expect(eventRows()).toHaveLength(20))
    const pager = screen.getByRole('navigation', { name: '최근 기록 페이지' })
    await user.click(within(pager).getByRole('button', { name: '2페이지' }))
    await waitFor(() => expect(eventRows()).toHaveLength(5))
    setCowatchBotEventsMock(
      ATTACK,
      Array.from({ length: 15 }, () => ({
        type: 'LOGIN_REFRESHED',
        detail: {},
      })),
    )
    await user.click(main().getByRole('button', { name: '새로고침' }))
    await waitFor(() => expect(eventRows()).toHaveLength(15))
    expect(
      screen.queryByRole('navigation', { name: '최근 기록 페이지' }),
    ).toBeNull()
  })
})

describe('지우기', () => {
  it('케이스 119 — 돌고 있는 봇은 「봇 지우기」가 꺼지고 안내 줄', async () => {
    await renderDetail(ATTACK, '진격봇')
    const account = card('봇 계정')
    expect(account.getByRole('button', { name: '봇 지우기' })).toBeDisabled()
    expect(
      account.getByText(
        '지우기는 꺼진 봇만 할 수 있어요. 설정과 기록도 함께 지워져요.',
      ),
    ).toBeInTheDocument()
  })

  it('케이스 120 — 지우기 성공: 위험 확인 창 → DELETE 1회 → 목록, 목록에서 빠지고 상세 캐시 없음', async () => {
    const { user, router, queryClient } = await renderDetail(
      CHAINSAW,
      '체인소봇',
    )
    await user.click(card('봇 계정').getByRole('button', { name: '봇 지우기' }))
    const dialog = within(await screen.findByRole('dialog'))
    expect(dialog.getByText('체인소봇을 지울까요?')).toBeInTheDocument()
    expect(
      dialog.getByText(/^봇 서버에서 이 봇의 설정과 최근 기록이 지워져요\./),
    ).toBeInTheDocument()
    await user.click(dialog.getByRole('button', { name: '지우기' }))
    await waitFor(() =>
      expect(router.state.location.pathname).toBe('/cowatch/bots'),
    )
    expect(recorder.to(`/${CHAINSAW}`, 'DELETE')).toHaveLength(1)
    await screen.findByRole('table', { name: '봇 목록' })
    expect(botRowNames()).not.toContain('체인소봇')
    expect(queryClient.getQueryData(['cowatch-bot', CHAINSAW])).toBeUndefined()
    expect(
      queryClient.getQueryData(['cowatch-bot', CHAINSAW, 'events']),
    ).toBeUndefined()
  })

  it('케이스 121 — 확인 창 「취소」면 요청 0', async () => {
    const { user } = await renderDetail(CHAINSAW, '체인소봇')
    await user.click(card('봇 계정').getByRole('button', { name: '봇 지우기' }))
    const dialog = within(await screen.findByRole('dialog'))
    await user.click(dialog.getByRole('button', { name: '취소' }))
    await waitFor(() => expect(screen.queryByRole('dialog')).toBeNull())
    expect(recorder.to(`/${CHAINSAW}`, 'DELETE')).toHaveLength(0)
  })

  it.each([
    [
      '409 running',
      () => problem(409, 'cowatch-bot-running'),
      '돌고 있는 봇은 지울 수 없어요. 먼저 중지해 주세요.',
      true,
    ],
    [
      '503',
      () => problem(503, 'bot-server-unavailable'),
      '봇 서버에 연결할 수 없어 지우지 못했어요. 잠시 뒤 다시 시도해 주세요.',
      false,
    ],
    [
      '404',
      () => problem(404, 'cowatch-bot-not-found'),
      '봇을 찾을 수 없어요. 지웠거나 봇 서버가 다시 시작됐어요.',
      true,
    ],
  ])('케이스 122 — 지우기 실패 %s', async (_label, reply, text, refetch) => {
    server.use(http.delete('*/v1/cowatch-bots/:botId', reply))
    const { user } = await renderDetail(CHAINSAW, '체인소봇')
    const before = detailGets(CHAINSAW)
    await user.click(card('봇 계정').getByRole('button', { name: '봇 지우기' }))
    const dialog = within(await screen.findByRole('dialog'))
    await user.click(dialog.getByRole('button', { name: '지우기' }))
    expect(await screen.findByText(text)).toBeInTheDocument()
    if (refetch) {
      await waitFor(() => expect(detailGets(CHAINSAW)).toBe(before + 1))
    } else {
      expect(detailGets(CHAINSAW)).toBe(before)
    }
  })
})

describe('지운 작품·닉네임 없음', () => {
  it('케이스 134 — 지운 작품의 봇도 상세·중지·지우기가 그대로', async () => {
    patchCowatchBotMock(ATTACK, (bot) => {
      bot.titleDeleted = true
    })
    const { user, router } = await renderDetail(ATTACK, '진격봇')
    expect(
      main().getByText(
        '— — · 넷플릭스 · 0화 · 마지막 화가 끝나면 같은 설정으로 다시 열기',
      ),
    ).toBeInTheDocument()
    expect(screen.queryByText('봇 정보를 불러오지 못했어요')).toBeNull()

    await user.click(main().getByRole('button', { name: '중지' }))
    const stopDialog = within(await screen.findByRole('dialog'))
    await user.click(stopDialog.getByRole('button', { name: '중지' }))
    await waitFor(() =>
      expect(recorder.to(`/${ATTACK}/stop`, 'POST')).toHaveLength(1),
    )
    expect(
      await screen.findByText('봇이 끝났어요 · 어드민 중지'),
    ).toBeInTheDocument()
    expect(screen.queryByText(/처리 결과를 확인하지 못했어요/)).toBeNull()

    await user.click(card('봇 계정').getByRole('button', { name: '봇 지우기' }))
    const deleteDialog = within(await screen.findByRole('dialog'))
    await user.click(deleteDialog.getByRole('button', { name: '지우기' }))
    await waitFor(() =>
      expect(router.state.location.pathname).toBe('/cowatch/bots'),
    )
    expect(recorder.to(`/${ATTACK}`, 'DELETE')).toHaveLength(1)
    await screen.findByRole('table', { name: '봇 목록' })
    expect(botRowNames()).not.toContain('진격봇')
  })

  it('케이스 135 — 닉네임 없음: 빵부스러기·머리·봇 계정 카드·실행 창 부제', async () => {
    patchCowatchBotMock(CHAINSAW, (bot) => {
      bot.account = { ...bot.account, nickname: null, nicknameCode: null }
    })
    const { user } = await renderDetail(CHAINSAW, '닉네임 없음')
    expect(screen.getByRole('navigation', { name: '경로' })).toHaveTextContent(
      '봇 방 › 닉네임 없음',
    )
    expect(main().queryByText(/^#\d+/)).toBeNull()
    expect(card('봇 계정').getByText('닉네임 없음')).toBeInTheDocument()
    await user.click(main().getAllByRole('button', { name: '실행' })[0])
    const dialog = within(await screen.findByRole('dialog'))
    expect(
      dialog.getByText('닉네임 없음 · 체인소 맨 S1E1–S1E12'),
    ).toBeInTheDocument()
  })

  it('목록에서도 지운 작품 봇의 행이 그대로다(케이스 134 목록 쪽)', async () => {
    patchCowatchBotMock(ATTACK, (bot) => {
      bot.titleDeleted = true
    })
    await renderAppWithSession({ initialPath: '/cowatch/bots' })
    await screen.findByRole('table', { name: '봇 목록' })
    expect(within(botRow('진격봇')).getByText('— · 0화')).toBeInTheDocument()
  })
})
