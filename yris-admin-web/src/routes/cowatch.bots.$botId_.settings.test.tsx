import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { act, screen, waitFor, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { http } from 'msw'
import { server } from '@/mocks/server'
import {
  ATTACK_EPISODE,
  MOCK_BOT_IDS,
  patchCowatchBotMock,
  resetCowatchBotMocks,
  setMockBotServerReachable,
} from '@/mocks/cowatch-bot-handlers'
import {
  addTvingSceneMock,
  attachTvingSceneMock,
  resetCowatchTitleMocks,
} from '@/mocks/cowatch-title-handlers'
import { renderAppWithSession } from '@/test/test-utils'
import { problem, recordBotRequests } from './-cowatch-bots/test-support'

/**
 * 설정 바꾸기 (SPEC-FDH-307-admin-fe §4 케이스 109~118, SD-5·LD-8·LD-15).
 *
 * 진격봇은 운영 중(S1E1–S4E35, 시청 3), 프리렌봇은 여는 중(`progress` null), 체인소봇은 꺼짐이다.
 */

const recorder = recordBotRequests()
const { attack: ATTACK, frieren: FRIEREN, chainsaw: CHAINSAW } = MOCK_BOT_IDS
const FINAL_CLOSE = '마지막 화예요. 곧 방이 닫혀요. 함께 봐 주셔서 고마워요!'

beforeEach(() => {
  recorder.clear()
  resetCowatchTitleMocks()
  resetCowatchBotMocks()
})

afterEach(() => {
  vi.useRealTimers()
})

async function renderSettings(botId: string) {
  const rendered = await renderAppWithSession({
    initialPath: `/cowatch/bots/${botId}/settings`,
  })
  await screen.findByRole('heading', { level: 1, name: '설정 바꾸기' })
  await waitFor(() =>
    expect(screen.getByLabelText('시작 회차')).not.toBeDisabled(),
  )
  return { ...rendered, user: userEvent.setup() }
}

function roomField() {
  return screen.getByLabelText('방 제목') as HTMLInputElement
}

function saveButton() {
  return screen.getByRole('button', { name: '저장' })
}

function changes() {
  return within(screen.getByRole('region', { name: '바뀌는 점' }))
}

function changeValue(label: string) {
  return changes().getByText(label).nextSibling
}

function puts(botId: string) {
  return recorder.to(`/${botId}/settings`, 'PUT')
}

async function retitle(
  user: ReturnType<typeof userEvent.setup>,
  title: string,
) {
  await user.clear(roomField())
  await user.type(roomField(), title)
}

describe('설정 바꾸기', () => {
  it('케이스 109 — 받은 설정으로 채움, 계정은 바꿀 수 없음, 바뀐 것이 없으면 저장 꺼짐', async () => {
    await renderSettings(ATTACK)
    expect(screen.getByText('진격의 거인')).toBeInTheDocument()
    expect(screen.getByLabelText('시작 회차')).toHaveValue(
      String(ATTACK_EPISODE.first),
    )
    expect(screen.getByLabelText('끝 회차')).toHaveValue(
      String(ATTACK_EPISODE.s4e35),
    )
    expect(roomField()).toHaveValue('진격의 거인 정주행')
    expect(screen.getByText('봇 계정은 바꿀 수 없어요')).toBeInTheDocument()
    expect(
      screen.getByText(
        '진격봇 #004213 · 지금 방 「진격의 거인 정주행」 S1E7. 바뀐 설정을 언제부터 쓸지 골라요.',
      ),
    ).toBeInTheDocument()
    expect(saveButton()).toBeDisabled()
    expect(changes().getByText('바뀐 것이 없어요')).toBeInTheDocument()
  })

  it('케이스 110 — 적용 시점 라디오 둘, 기본 「지금 방이 끝난 뒤」, 시청자 문장은 봇을 뺀 수', async () => {
    const first = await renderSettings(ATTACK)
    const next = screen.getByRole('radio', {
      name: /지금 방이 끝난 뒤 다음 바퀴부터/,
    })
    const restart = screen.getByRole('radio', {
      name: /지금 방을 닫고 새로 열기/,
    })
    expect(next).toBeChecked()
    expect(restart).not.toBeChecked()
    expect(
      screen.getByText(/^지금 방은 S4E35까지 그대로 가요\./),
    ).toBeInTheDocument()
    expect(
      screen.getByText(
        '방을 바로 닫는 기능이 없어 새 방은 60초쯤 뒤에 열려요. 지금 시청자 2명에게는 방장이 넘어가요. 봇 프로세스는 그대로예요.',
      ),
    ).toBeInTheDocument()
    first.unmount()

    patchCowatchBotMock(ATTACK, (bot) => {
      if (bot.run.progress) bot.run.progress.viewerCount = 1
    })
    const second = await renderSettings(ATTACK)
    expect(
      screen.getByText(
        '방을 바로 닫는 기능이 없어 새 방은 60초쯤 뒤에 열려요. 지금 방에 다른 시청자가 없어요. 방은 아무도 없으면 60초 뒤 닫혀요. 봇 프로세스는 그대로예요.',
      ),
    ).toBeInTheDocument()
    second.unmount()

    await renderSettings(FRIEREN)
    expect(
      screen.getByText(
        '방을 바로 닫는 기능이 없어 새 방은 60초쯤 뒤에 열려요. 봇 프로세스는 그대로예요.',
      ),
    ).toBeInTheDocument()
    expect(screen.getAllByRole('radio')).toHaveLength(2)
  })

  it('케이스 111 — 바뀌는 점은 바뀐 칸만 「이전 → 새 값」, 방 제목은 카드 아래 전후 줄', async () => {
    const { user } = await renderSettings(ATTACK)
    await user.selectOptions(
      screen.getByLabelText('끝 회차'),
      String(ATTACK_EPISODE.s2e12),
    )
    await retitle(user, '진격의 거인 1·2기 정주행')
    expect(changeValue('끝 회차')).toHaveTextContent('S4E35 → S2E12')
    expect(changeValue('도는 회차')).toHaveTextContent('94화 → 37화')
    expect(changeValue('한 바퀴')).toHaveTextContent(
      '약 40시간 44분 → 약 16시간 2분',
    )
    expect(changeValue('방 제목')).toHaveTextContent('바뀜')
    expect(
      changes().getByText(
        '방 제목: 진격의 거인 정주행 → 진격의 거인 1·2기 정주행',
      ),
    ).toBeInTheDocument()
    expect(changes().queryByText('시작 회차')).toBeNull()
    expect(saveButton()).toBeEnabled()
  })

  it('케이스 112 — 다음 바퀴부터 저장: PUT 두 키·NEXT_ROUND·끝 회차 id, 상세로, 목록·그 봇 무효', async () => {
    const { user, router, queryClient } = await renderSettings(ATTACK)
    await user.selectOptions(
      screen.getByLabelText('끝 회차'),
      String(ATTACK_EPISODE.s2e12),
    )
    await retitle(user, '진격의 거인 1·2기 정주행')
    queryClient.setQueryData(['cowatch-bots'], {
      botServer: { reachable: true, instanceId: null, startedAt: null },
      runningCount: 0,
      items: [],
    })
    await user.click(saveButton())
    await waitFor(() =>
      expect(router.state.location.pathname).toBe(`/cowatch/bots/${ATTACK}`),
    )
    expect(puts(ATTACK)).toHaveLength(1)
    const body = puts(ATTACK)[0].body as Record<string, unknown>
    expect(Object.keys(body).sort()).toEqual(['applyMode', 'settings'])
    expect(body).toMatchObject({
      applyMode: 'NEXT_ROUND',
      settings: {
        endCowatchEpisodeId: ATTACK_EPISODE.s2e12,
        roomTitle: '진격의 거인 1·2기 정주행',
      },
    })
    expect(queryClient.getQueryState(['cowatch-bots'])?.isInvalidated).toBe(
      true,
    )
    await waitFor(() =>
      expect(recorder.to(`/${ATTACK}`).length).toBeGreaterThanOrEqual(2),
    )
  })

  it('케이스 113 — 「지금 방을 닫고 새로 열기」면 RESTART_NOW', async () => {
    const { user, router } = await renderSettings(ATTACK)
    await retitle(user, '진격의 거인 다시 처음부터')
    await user.click(
      screen.getByRole('radio', { name: /지금 방을 닫고 새로 열기/ }),
    )
    await user.click(saveButton())
    await waitFor(() =>
      expect(router.state.location.pathname).toBe(`/cowatch/bots/${ATTACK}`),
    )
    expect(puts(ATTACK)[0].body).toMatchObject({ applyMode: 'RESTART_NOW' })
  })

  it('케이스 114 — 꺼진 봇은 라디오 없이 applyMode null', async () => {
    const { user, router } = await renderSettings(CHAINSAW)
    expect(screen.queryByRole('radio')).toBeNull()
    // 설명 줄은 「닉네임 #코드」만(지금 방 없음), 봇 계정 줄에도 같은 이름.
    expect(screen.getAllByText('체인소봇 #330915')).toHaveLength(2)
    await retitle(user, '체인소 맨 다시')
    await user.click(saveButton())
    await waitFor(() =>
      expect(router.state.location.pathname).toBe(`/cowatch/bots/${CHAINSAW}`),
    )
    expect(puts(CHAINSAW)[0].body).toMatchObject({
      applyMode: null,
      settings: { roomTitle: '체인소 맨 다시' },
    })
  })

  it('케이스 115 — 다시 받은 상세가 폼을 덮지 않고, 꺼졌으면 라디오를 숨기고 null로 보낸다', async () => {
    vi.useFakeTimers({ shouldAdvanceTime: true })
    const { user, router } = await renderSettings(ATTACK)
    await retitle(user, '고친 제목')
    patchCowatchBotMock(ATTACK, (bot) => {
      bot.settings = { ...bot.settings, roomTitle: '서버 쪽 제목' }
      bot.run = {
        ...bot.run,
        status: 'OFF',
        endReason: 'ADMIN',
        endedAt: new Date().toISOString(),
        progress: null,
      }
    })
    await act(async () => {
      await vi.advanceTimersByTimeAsync(20_000)
    })
    await waitFor(() => expect(screen.queryByRole('radio')).toBeNull())
    expect(roomField()).toHaveValue('고친 제목')
    await user.click(saveButton())
    await waitFor(() =>
      expect(router.state.location.pathname).toBe(`/cowatch/bots/${ATTACK}`),
    )
    expect(puts(ATTACK)[0].body).toMatchObject({
      applyMode: null,
      settings: { roomTitle: '고친 제목' },
    })
  })

  it('케이스 116 — 실패: 503 폼 위 배너·입력 유지 / 422 칸 오류 / 404 안내 화면', async () => {
    server.use(
      http.put(
        '*/v1/cowatch-bots/:botId/settings',
        () => problem(503, 'bot-server-unavailable'),
        { once: true },
      ),
    )
    const { user } = await renderSettings(ATTACK)
    await retitle(user, '바꾼 제목')
    await user.click(saveButton())
    expect(
      await screen.findByText(
        '봇 서버에 연결할 수 없어 바꾸지 못했어요. 잠시 뒤 다시 시도해 주세요.',
      ),
    ).toBeInTheDocument()
    expect(roomField()).toHaveValue('바꾼 제목')

    await retitle(user, '금칙어 방')
    await user.click(saveButton())
    const error = await screen.findByText('쓸 수 없는 표현이 있어요.')
    expect(
      within(roomField().parentElement as HTMLElement).getByRole('alert'),
    ).toBe(error)

    server.use(
      http.put('*/v1/cowatch-bots/:botId/settings', () =>
        problem(404, 'cowatch-bot-not-found'),
      ),
    )
    await retitle(user, '사라진 봇')
    await user.click(saveButton())
    expect(
      await screen.findByText(
        '봇을 찾을 수 없어요. 지웠거나 봇 서버가 다시 시작됐어요.',
      ),
    ).toBeInTheDocument()
    expect(screen.queryByLabelText('방 제목')).toBeNull()
  })

  it('케이스 117 — 대기 안내 바꾸기: 시점 전후, 마지막 화 기본 문구는 다시 열기를 따라 바뀐다', async () => {
    const first = await renderSettings(ATTACK)
    const lead = screen.getByLabelText('몇 초 전에 보낼까요')
    await first.user.clear(lead)
    await first.user.type(lead, '60')
    expect(changeValue('대기 안내 시점')).toHaveTextContent('2분 전 → 1분 전')
    await first.user.click(saveButton())
    await waitFor(() => expect(puts(ATTACK)).toHaveLength(1))
    expect(puts(ATTACK)[0].body).toMatchObject({
      settings: { waitNotice: { leadSec: 60 } },
    })
    first.unmount()

    resetCowatchBotMocks()
    const second = await renderSettings(ATTACK)
    await second.user.click(
      screen.getByRole('checkbox', {
        name: /마지막 화가 끝나면 같은 설정으로 다시 열기/,
      }),
    )
    expect(screen.getByLabelText('마지막 화 안내')).toHaveValue(FINAL_CLOSE)
    expect(changeValue('다시 열기')).toHaveTextContent('켬 → 끔')
    expect(changeValue('마지막 화 안내')).toHaveTextContent('바뀜')
  })

  it('케이스 118 — 상세가 연결 실패·404면 폼 없이 상세와 같은 안내', async () => {
    setMockBotServerReachable(false)
    const first = await renderAppWithSession({
      initialPath: `/cowatch/bots/${ATTACK}/settings`,
    })
    expect(
      await screen.findByText('봇 서버에 연결할 수 없어요'),
    ).toBeInTheDocument()
    expect(screen.getByRole('button', { name: '새로고침' })).toBeInTheDocument()
    expect(screen.queryByLabelText('방 제목')).toBeNull()
    first.unmount()

    setMockBotServerReachable(true)
    server.use(
      http.get('*/v1/cowatch-bots/:botId', () =>
        problem(404, 'cowatch-bot-not-found'),
      ),
    )
    await renderAppWithSession({
      initialPath: `/cowatch/bots/${ATTACK}/settings`,
    })
    expect(
      await screen.findByText(
        '봇을 찾을 수 없어요. 지웠거나 봇 서버가 다시 시작됐어요.',
      ),
    ).toBeInTheDocument()
    expect(
      screen.getByRole('link', { name: '봇 방 목록으로' }),
    ).toBeInTheDocument()
    expect(screen.queryByLabelText('방 제목')).toBeNull()
  })
})

describe('W19 — 설정 바꾸기 OTT (SPEC-FDH-409-admin §3.11, SD-25)', () => {
  /** 꺼진 체인소봇을 주술회전(17) 1기 1~24화 넷플릭스 봇으로 — 앞당김 60초·대기 안내 120초. */
  beforeEach(() => {
    addTvingSceneMock()
    attachTvingSceneMock()
    patchCowatchBotMock(CHAINSAW, (bot) => {
      bot.settings.cowatchTitleId = 17
      bot.settings.startCowatchEpisodeId = 4127
      bot.settings.endCowatchEpisodeId = 4150
      bot.settings.endTrimSec = 60
      bot.settings.waitNotice.leadSec = 120
    })
  })

  it('TVING으로 바꿔도 앞당김·대기 안내 초는 그대로, 「바뀌는 점」 OTT 줄, 본문 `settings.provider` TVING', async () => {
    const { user } = await renderSettings(CHAINSAW)
    const ott = within(screen.getByRole('group', { name: 'OTT' }))
    expect(ott.getByRole('button', { name: '넷플릭스' })).toHaveAttribute(
      'aria-pressed',
      'true',
    )
    await user.click(ott.getByRole('button', { name: 'TVING' }))

    // 두 회차 모두 TVING 링크가 있어 그대로다.
    expect(screen.getByLabelText('시작 회차')).toHaveValue('4127')
    expect(screen.getByLabelText('끝 회차')).toHaveValue('4150')
    expect(screen.getByLabelText('몇 초 전에 보낼까요')).toHaveValue('120')
    expect(
      screen.getByRole('button', { name: /회차 끝 앞당기기 60초/ }),
    ).toBeInTheDocument()
    expect(changeValue('OTT')).toHaveTextContent('넷플릭스 → TVING')

    await user.click(saveButton())
    await waitFor(() => expect(puts(CHAINSAW)).toHaveLength(1))
    expect(puts(CHAINSAW)[0].body).toMatchObject({
      settings: {
        provider: 'TVING',
        endTrimSec: 60,
        waitNotice: { leadSec: 120 },
      },
      applyMode: null,
    })
    expect(
      await screen.findByText(/^주술회전 S1E1–S1E24 · TVING · 24화 · /),
    ).toBeInTheDocument()
  })
})
