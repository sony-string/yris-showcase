import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { act, screen, waitFor, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { HttpResponse, delay, http } from 'msw'
import { formatShortTimestamp } from '@/lib/format-timestamp'
import { server } from '@/mocks/server'
import {
  MOCK_BOT_IDS,
  MOCK_BOT_SERVER,
  clearCowatchBotMocks,
  patchCowatchBotMock,
  resetCowatchBotMocks,
  setCowatchBotOrder,
  setMockBotServerReachable,
} from '@/mocks/cowatch-bot-handlers'
import { resetCowatchTitleMocks } from '@/mocks/cowatch-title-handlers'
import { renderApp, renderAppWithSession } from '@/test/test-utils'
import {
  bareFailure,
  botRow,
  botRowNames,
  problem,
  recordBotRequests,
} from './-cowatch-bots/test-support'

/**
 * 봇 방 목록·중지 (SPEC-FDH-307-admin-fe §4 케이스 2~7·9~26·130).
 *
 * 목 처음 상태(§3.8): 진격봇(운영 중) · 프리렌봇(새 방 여는 중) · 체인소봇(꺼짐 · 어드민 중지) ·
 * 주술봇(꺼짐 · 로그인 거절). 중지는 확인 창을 지나야만 나간다(SD-6).
 */

const recorder = recordBotRequests()
const LIST = '/v1/cowatch-bots'

beforeEach(() => {
  recorder.clear()
  resetCowatchTitleMocks()
  resetCowatchBotMocks()
})

afterEach(() => {
  vi.useRealTimers()
})

async function renderList() {
  const rendered = await renderAppWithSession({ initialPath: '/cowatch/bots' })
  await screen.findByRole('heading', { level: 1, name: '봇 방' })
  return { ...rendered, user: userEvent.setup() }
}

async function renderTable() {
  const rendered = await renderList()
  await screen.findByRole('table', { name: '봇 목록' })
  return rendered
}

function listGets() {
  return recorder.to(LIST).length
}

function menuLink(label: string) {
  const sidebar = screen.getByRole('navigation', { name: '어드민 전역 메뉴' })
  return within(sidebar).getByRole('link', { name: new RegExp(`^${label}`) })
}

describe('메뉴', () => {
  it('케이스 2 — 설정 바꾸기 주소에서 「봇 방」만 활성이다', async () => {
    await renderAppWithSession({
      initialPath: `/cowatch/bots/${MOCK_BOT_IDS.attack}/settings`,
    })
    await screen.findByRole('heading', { level: 1, name: '설정 바꾸기' })
    expect(menuLink('봇 방')).toHaveAttribute('aria-current', 'page')
    expect(menuLink('같이보기 작품')).not.toHaveAttribute('aria-current')
    expect(menuLink('정기 갱신')).not.toHaveAttribute('aria-current')
  })
})

describe('목록', () => {
  it('케이스 3 — 기본: GET 1회, 추가한 순서, 칩·도구 카드·안내 배너·표 아래 안내', async () => {
    await renderTable()
    expect(listGets()).toBe(1)
    expect(botRowNames()).toEqual(['진격봇', '프리렌봇', '체인소봇', '주술봇'])
    expect(screen.getByText('운영 중 2')).toBeInTheDocument()
    expect(screen.getByText('봇 4개 · 운영 중 2')).toBeInTheDocument()
    expect(
      screen.getByText(
        `봇 서버 ${formatShortTimestamp(MOCK_BOT_SERVER.startedAt)} 시작`,
      ),
    ).toBeInTheDocument()
    expect(screen.getByText('봇도 시청 인원 1명으로 세요')).toBeInTheDocument()
    expect(
      screen.getByText(/^「실행」은 실행 창을, 「중지」는 확인 창을 거쳐요\./),
    ).toBeInTheDocument()
  })

  it('케이스 4 — 받은 순서 그대로, 상태로 다시 정렬하지 않는다', async () => {
    setCowatchBotOrder([MOCK_BOT_IDS.jujutsu, MOCK_BOT_IDS.attack])
    await renderTable()
    expect(botRowNames()).toEqual(['주술봇', '진격봇'])
  })

  it('케이스 5 — 운영 중 행', async () => {
    await renderTable()
    const cells = within(botRow('진격봇'))
    expect(cells.getByText('진격봇')).toBeInTheDocument()
    expect(cells.getByText('#004213')).toBeInTheDocument()
    expect(cells.getByText('진격의 거인')).toBeInTheDocument()
    expect(cells.getByText('S1E1–S4E35 · 94화')).toBeInTheDocument()
    expect(cells.getByText('진격의 거인 정주행')).toBeInTheDocument()
    expect(cells.getByText('운영 중')).toHaveClass('text-green-vivid')
    expect(cells.getByText('S1E7 · 12:30 / 26:00')).toBeInTheDocument()
    expect(cells.getByText('S1E8까지 13분 30초')).toBeInTheDocument()
    expect(cells.getByText('3명')).toBeInTheDocument()
    expect(cells.getByText('방금')).toBeInTheDocument()
    expect(cells.getByRole('button', { name: '중지' })).toBeInTheDocument()
    expect(cells.getByRole('link', { name: '관리' })).toBeInTheDocument()
  })

  it('케이스 6 — 여는 중 행', async () => {
    await renderTable()
    const cells = within(botRow('프리렌봇'))
    expect(cells.getByText('새 방 여는 중')).toHaveClass('text-orange-vivid')
    expect(cells.queryByText('운영 중')).not.toBeInTheDocument()
    expect(cells.getByText('새 방을 여는 중')).toBeInTheDocument()
    expect(cells.getAllByRole('cell')[5]).toHaveTextContent('—')
    expect(cells.getByRole('button', { name: '중지' })).toBeInTheDocument()
  })

  it('케이스 7 — 꺼진 행: 꺼짐 + 종료 사유 줄, 위치·시청 「—」, 「실행」', async () => {
    await renderTable()
    const chainsaw = within(botRow('체인소봇'))
    expect(chainsaw.getByText('꺼짐')).toHaveClass('text-secondary')
    expect(chainsaw.getByText('어드민이 중지함')).toHaveClass('text-secondary')
    expect(chainsaw.getAllByRole('cell')[4]).toHaveTextContent('—')
    expect(chainsaw.getAllByRole('cell')[5]).toHaveTextContent('—')
    expect(chainsaw.getByRole('button', { name: '실행' })).toHaveClass(
      'bg-accent',
    )
    const jujutsu = within(botRow('주술봇'))
    expect(jujutsu.getByText('로그인 거절로 끝남')).toHaveClass(
      'text-red-vivid',
    )
    expect(jujutsu.getByRole('button', { name: '실행' })).toBeInTheDocument()
  })

  it('케이스 9 — 마지막 화면 아래 줄이 「끝까지 …」', async () => {
    patchCowatchBotMock(MOCK_BOT_IDS.attack, (bot) => {
      if (bot.run.progress) bot.run.progress.nextEpisode = null
    })
    await renderTable()
    expect(
      within(botRow('진격봇')).getByText('끝까지 13분 30초'),
    ).toBeInTheDocument()
  })

  it('케이스 10 — 모르는 상태는 「알 수 없음」, 실행·중지 없음, 관리는 있음', async () => {
    patchCowatchBotMock(MOCK_BOT_IDS.attack, (bot) => {
      bot.run.status = 'PAUSED'
    })
    await renderTable()
    const cells = within(botRow('진격봇'))
    expect(cells.getByText('알 수 없음')).toHaveClass('text-secondary')
    expect(cells.queryByRole('button', { name: '실행' })).toBeNull()
    expect(cells.queryByRole('button', { name: '중지' })).toBeNull()
    expect(cells.getByRole('link', { name: '관리' })).toBeInTheDocument()
  })

  it('케이스 11 — 닉네임 없음·지운 작품도 그 자리만 「—」로 4행', async () => {
    patchCowatchBotMock(MOCK_BOT_IDS.attack, (bot) => {
      bot.account = { ...bot.account, nickname: null, nicknameCode: null }
      bot.titleDeleted = true
    })
    await renderTable()
    expect(botRowNames()).toHaveLength(4)
    const cells = within(botRow('닉네임 없음'))
    expect(cells.queryByText(/^#/)).toBeNull()
    expect(
      within(cells.getAllByRole('cell')[1]).getByText('—'),
    ).toBeInTheDocument()
    expect(cells.getByText('— · 0화')).toBeInTheDocument()
    expect(screen.queryByText('봇 목록을 불러오지 못했어요')).toBeNull()
  })

  it('케이스 12 — 보고 끊김은 「마지막 보고」 칸만 주의 색', async () => {
    const yesterday = new Date()
    yesterday.setDate(yesterday.getDate() - 1)
    yesterday.setHours(18, 0, 0, 0)
    patchCowatchBotMock(MOCK_BOT_IDS.attack, (bot) => {
      bot.run.lastReportAt = new Date(Date.now() - 90_000).toISOString()
    })
    patchCowatchBotMock(MOCK_BOT_IDS.chainsaw, (bot) => {
      bot.run.lastReportAt = yesterday.toISOString()
    })
    await renderTable()
    expect(within(botRow('진격봇')).getByText('1분 전')).toHaveClass(
      'text-orange-vivid',
    )
    expect(within(botRow('체인소봇')).getByText('어제 18:00')).not.toHaveClass(
      'text-orange-vivid',
    )
  })

  it('케이스 13 — 봇 이름·「관리」 둘 다 상세로 간다', async () => {
    const { user, router } = await renderTable()
    const detail = `/cowatch/bots/${MOCK_BOT_IDS.attack}`
    await user.click(within(botRow('진격봇')).getByText('진격봇'))
    await waitFor(() => expect(router.state.location.pathname).toBe(detail))
    await act(async () => {
      await router.navigate({ to: '/cowatch/bots' })
    })
    await screen.findByRole('table', { name: '봇 목록' })
    await user.click(
      within(botRow('진격봇')).getByRole('link', { name: '관리' }),
    )
    await waitFor(() => expect(router.state.location.pathname).toBe(detail))
  })

  it('케이스 14 — 빈 목록: 「봇 0개」·빈 화면·봇 서버 시작 줄, 도구 카드·배너·표 없음', async () => {
    clearCowatchBotMocks()
    const { user, router } = await renderList()
    expect(await screen.findByText('아직 봇이 없어요')).toBeInTheDocument()
    expect(screen.getByText('봇 0개')).toBeInTheDocument()
    for (const line of [
      /^봇이 공개방을 열고 방장으로 회차를 진행해요\./,
      /^로비에 열린 방이 없어 비어 보일 때 실행해 두세요\.$/,
      /^봇 서버가 다시 시작되면 목록이 비어요\./,
      /^「봇 계정」에서 만든 계정이 하나 필요해요\./,
    ]) {
      expect(screen.getByText(line)).toBeInTheDocument()
    }
    expect(
      screen.getByText(
        `봇 서버 ${formatShortTimestamp(MOCK_BOT_SERVER.startedAt)} 시작`,
      ),
    ).toBeInTheDocument()
    expect(screen.queryByRole('table', { name: '봇 목록' })).toBeNull()
    expect(screen.queryByText(/^봇 0개 · 운영 중/)).toBeNull()
    expect(screen.queryByText('봇도 시청 인원 1명으로 세요')).toBeNull()
    await user.click(screen.getByRole('link', { name: '봇 추가' }))
    await waitFor(() =>
      expect(router.state.location.pathname).toBe('/cowatch/bots/new'),
    )
  })

  it('케이스 15 — 봇 서버 연결 실패: 안내와 「새로고침」만', async () => {
    setMockBotServerReachable(false)
    const { user } = await renderList()
    expect(
      await screen.findByText('봇 서버에 연결할 수 없어요'),
    ).toBeInTheDocument()
    expect(screen.queryByText(/^운영 중|^봇 0개/)).toBeNull()
    expect(screen.queryByText(/봇 서버 .* 시작/)).toBeNull()
    expect(screen.queryByText('봇도 시청 인원 1명으로 세요')).toBeNull()
    expect(screen.queryByRole('table')).toBeNull()
    expect(screen.queryByRole('link', { name: '봇 추가' })).toBeNull()
    expect(listGets()).toBe(1)
    await user.click(screen.getByRole('button', { name: '새로고침' }))
    await waitFor(() => expect(listGets()).toBe(2))
  })

  it('케이스 16 — 연결이 돌아오면 다음 다시 받기에서 표 4행', async () => {
    vi.useFakeTimers({ shouldAdvanceTime: true })
    setMockBotServerReachable(false)
    await renderList()
    await screen.findByText('봇 서버에 연결할 수 없어요')
    setMockBotServerReachable(true)
    await act(async () => {
      await vi.advanceTimersByTimeAsync(20_000)
    })
    await screen.findByRole('table', { name: '봇 목록' })
    expect(botRowNames()).toHaveLength(4)
  })
})

describe('다시 받기', () => {
  it('케이스 17 — 20초마다 GET, 받은 시각 줄이 초를 센다', async () => {
    vi.useFakeTimers({ shouldAdvanceTime: true })
    await renderTable()
    expect(listGets()).toBe(1)
    await act(async () => {
      await vi.advanceTimersByTimeAsync(20_000)
    })
    await waitFor(() => expect(listGets()).toBe(2))
    expect(
      await screen.findByText('0초 전 받음 · 20초마다 자동'),
    ).toBeInTheDocument()
    await act(async () => {
      await vi.advanceTimersByTimeAsync(12_000)
    })
    expect(
      await screen.findByText('12초 전 받음 · 20초마다 자동'),
    ).toBeInTheDocument()
  })

  it('케이스 18 — 「새로고침」은 바로 GET 1회', async () => {
    const { user } = await renderTable()
    await user.click(screen.getByRole('button', { name: '새로고침' }))
    await waitFor(() => expect(listGets()).toBe(2))
  })

  it('케이스 19 — 다시 받기가 실패해도 마지막 값을 두고 배너, 다음 성공 때 배너가 사라진다', async () => {
    vi.useFakeTimers({ shouldAdvanceTime: true })
    await renderTable()
    server.use(
      http.get(
        '*/v1/cowatch-bots',
        () => problem(503, 'upstream-unavailable'),
        { once: true },
      ),
    )
    await act(async () => {
      await vi.advanceTimersByTimeAsync(20_000)
    })
    expect(
      await screen.findByText(
        '최신 상태를 받지 못했어요. 마지막으로 받은 값이에요.',
      ),
    ).toBeInTheDocument()
    expect(botRowNames()).toHaveLength(4)
    await act(async () => {
      await vi.advanceTimersByTimeAsync(20_000)
    })
    await waitFor(() =>
      expect(
        screen.queryByText(
          '최신 상태를 받지 못했어요. 마지막으로 받은 값이에요.',
        ),
      ).toBeNull(),
    )
  })

  it.each([
    ['503', () => problem(503, 'upstream-unavailable')],
    ['500 슬러그 없음', () => bareFailure(500)],
  ])(
    '케이스 20 — 첫 조회 실패(%s): 영역 오류·「다시 시도」, 머리 그대로',
    async (_label, reply) => {
      server.use(http.get('*/v1/cowatch-bots', reply, { once: true }))
      const { user } = await renderList()
      expect(
        await screen.findByText('봇 목록을 불러오지 못했어요'),
      ).toBeInTheDocument()
      expect(
        screen.getByRole('heading', { level: 1, name: '봇 방' }),
      ).toBeInTheDocument()
      await user.click(screen.getByRole('button', { name: /다시 시도/ }))
      await waitFor(() => expect(listGets()).toBe(2))
      await screen.findByRole('table', { name: '봇 목록' })
    },
  )

  it('케이스 21 — 응답에 `refreshToken` 키가 더 오면 영역 오류, 그 값이 화면에 없다', async () => {
    server.use(
      http.get('*/v1/cowatch-bots', () =>
        HttpResponse.json({
          botServer: {
            reachable: true,
            instanceId: MOCK_BOT_SERVER.instanceId,
            startedAt: MOCK_BOT_SERVER.startedAt,
          },
          runningCount: 0,
          items: [
            {
              botId: MOCK_BOT_IDS.attack,
              account: { uid: 'u', nickname: '진격봇', nicknameCode: '004213' },
              title: { cowatchTitleId: 51, titleKo: '진격의 거인' },
              range: {
                start: {
                  cowatchEpisodeId: 5001,
                  seasonNumber: 1,
                  episodeNumber: 1,
                  titleKo: null,
                },
                end: {
                  cowatchEpisodeId: 5094,
                  seasonNumber: 4,
                  episodeNumber: 35,
                  titleKo: null,
                },
              },
              playableCount: 94,
              roomTitle: '진격의 거인 정주행',
              refreshToken: 'eyJ.leaked.secret',
              run: {
                status: 'OFF',
                endReason: 'ADMIN',
                startedAt: null,
                endedAt: null,
                lastReportAt: null,
                configVersion: null,
                pendingConfigVersion: null,
                progress: null,
              },
            },
          ],
        }),
      ),
    )
    await renderList()
    expect(
      await screen.findByText('봇 목록을 불러오지 못했어요'),
    ).toBeInTheDocument()
    expect(screen.queryByRole('table')).toBeNull()
    expect(screen.queryByText('진격봇')).toBeNull()
    expect(document.body.textContent).not.toContain('eyJ.leaked.secret')
  })
})

describe('중지', () => {
  it('케이스 22 — 확인 창을 지나 POST stop `{}` 1회, 다시 받은 행이 꺼짐·어드민이 중지함', async () => {
    const { user } = await renderTable()
    await user.click(
      within(botRow('진격봇')).getByRole('button', { name: '중지' }),
    )
    const dialog = await screen.findByRole('dialog')
    expect(within(dialog).getByText('진격봇을 중지할까요?')).toBeInTheDocument()
    const body = within(dialog).getByText(/^방을 바로 닫는 기능은 없어요\./)
    expect(body).toHaveTextContent(
      '중지한 봇은 끝나요. 다시 돌리려면 「실행」을 눌러요.',
    )
    expect(body).toHaveTextContent(
      '지금 「진격의 거인 정주행」 S1E7 · 시청 3명(봇 포함)',
    )
    const stop = `/${MOCK_BOT_IDS.attack}/stop`
    expect(recorder.to(stop, 'POST')).toHaveLength(0)
    await user.click(within(dialog).getByRole('button', { name: '중지' }))
    await waitFor(() => expect(recorder.to(stop, 'POST')).toHaveLength(1))
    expect(recorder.to(stop, 'POST')[0].body).toStrictEqual({})
    await waitFor(() => expect(listGets()).toBe(2))
    const cells = within(botRow('진격봇'))
    expect(await cells.findByText('꺼짐')).toBeInTheDocument()
    expect(cells.getByText('어드민이 중지함')).toBeInTheDocument()
  })

  it('케이스 23 — 확인 창 「취소」면 요청이 없고 행 그대로', async () => {
    const { user } = await renderTable()
    await user.click(
      within(botRow('진격봇')).getByRole('button', { name: '중지' }),
    )
    const dialog = await screen.findByRole('dialog')
    await user.click(within(dialog).getByRole('button', { name: '취소' }))
    await waitFor(() => expect(screen.queryByRole('dialog')).toBeNull())
    expect(recorder.to('/stop', 'POST')).toHaveLength(0)
    expect(within(botRow('진격봇')).getByText('운영 중')).toBeInTheDocument()
  })

  it('케이스 24 — 여는 중인 봇은 작은 줄 없이 제목만', async () => {
    const { user } = await renderTable()
    await user.click(
      within(botRow('프리렌봇')).getByRole('button', { name: '중지' }),
    )
    const dialog = await screen.findByRole('dialog')
    expect(
      within(dialog).getByText('프리렌봇을 중지할까요?'),
    ).toBeInTheDocument()
    expect(within(dialog).queryByText(/지금 「/)).toBeNull()
  })

  it('케이스 25 — 응답 지연 중 그 봇의 「중지」만 잠기고 POST 1회', async () => {
    server.use(
      http.post('*/v1/cowatch-bots/:botId/stop', async () => {
        await delay('infinite')
        return HttpResponse.json({})
      }),
    )
    const { user } = await renderTable()
    const button = within(botRow('진격봇')).getByRole('button', {
      name: '중지',
    })
    await user.click(button)
    const dialog = await screen.findByRole('dialog')
    await user.click(within(dialog).getByRole('button', { name: '중지' }))
    await waitFor(() => expect(button).toBeDisabled())
    expect(
      within(botRow('프리렌봇')).getByRole('button', { name: '중지' }),
    ).toBeEnabled()
    await user.click(button)
    expect(recorder.to('/stop', 'POST')).toHaveLength(1)
  })

  it.each([
    [
      '503 bot-server-unavailable',
      () => problem(503, 'bot-server-unavailable'),
      '봇 서버에 연결할 수 없어 중지하지 못했어요. 잠시 뒤 다시 시도해 주세요.',
      false,
    ],
    [
      '404',
      () => problem(404, 'cowatch-bot-not-found'),
      '봇을 찾을 수 없어요. 지웠거나 봇 서버가 다시 시작됐어요.',
      true,
    ],
    [
      '네트워크 오류',
      () => HttpResponse.error(),
      '처리 결과를 확인하지 못했어요. 다시 받은 상태를 확인해 주세요.',
      true,
    ],
  ])('케이스 26 — 중지 실패 %s', async (_label, reply, text, refetch) => {
    server.use(http.post('*/v1/cowatch-bots/:botId/stop', reply))
    const { user } = await renderTable()
    await user.click(
      within(botRow('진격봇')).getByRole('button', { name: '중지' }),
    )
    const dialog = await screen.findByRole('dialog')
    await user.click(within(dialog).getByRole('button', { name: '중지' }))
    expect(await screen.findByText(text)).toBeInTheDocument()
    if (refetch) await waitFor(() => expect(listGets()).toBe(2))
    else expect(listGets()).toBe(1)
  })
})

describe('인증', () => {
  it.each(['/cowatch/bots', '/cowatch/bots/new'])(
    '케이스 130 — 비로그인 %s는 /login으로, 봇 API 요청 없음',
    async (initialPath) => {
      const { router } = await renderApp({ initialPath })
      await waitFor(() => expect(router.state.location.pathname).toBe('/login'))
      expect(recorder.requests).toHaveLength(0)
    },
  )

  it('케이스 130 — 실행 401이면 세션 종료로 /login', async () => {
    server.use(
      http.post('*/v1/cowatch-bots/:botId/run', () =>
        problem(401, 'unauthenticated'),
      ),
    )
    const { user, router } = await renderTable()
    await user.click(
      within(botRow('체인소봇')).getByRole('button', { name: '실행' }),
    )
    const dialog = await screen.findByRole('dialog')
    await user.click(within(dialog).getByRole('button', { name: '실행' }))
    await waitFor(() => expect(router.state.location.pathname).toBe('/login'))
  })
})
