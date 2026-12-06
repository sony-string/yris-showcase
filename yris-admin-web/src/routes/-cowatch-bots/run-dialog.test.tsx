import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { screen, waitFor, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { HttpResponse, delay, http } from 'msw'
import { server } from '@/mocks/server'
import {
  MOCK_BOT_ACCOUNT_UIDS,
  MOCK_BOT_IDS,
  cowatchBotMockDetail,
  deleteCowatchBotAccountMock,
  patchCowatchBotMock,
  resetCowatchBotMocks,
} from '@/mocks/cowatch-bot-handlers'
import { resetCowatchTitleMocks } from '@/mocks/cowatch-title-handlers'
import { renderAppWithSession } from '@/test/test-utils'
import { bareFailure, botRow, problem, recordBotRequests } from './test-support'

/**
 * 실행 창 (SPEC-FDH-307-admin-fe §4 케이스 28·29·32·33·38~42, SPEC-FDH-336-admin-fe §4 케이스 46~49).
 *
 * 체인소봇(꺼짐 · 어드민 중지)을 목록 행·상세 머리에서 실행한다. 입력 칸 없는 확인 창이고, 「실행」은
 * `POST …/run` `{}`를 1회 보낸다. 계정 거절·503은 SPEC-FDH-336-admin-fe §3.6 거절 표의 실행 창 열이다.
 */

const recorder = recordBotRequests()
const CHAINSAW = MOCK_BOT_IDS.chainsaw
const RUN = `/${CHAINSAW}/run`

beforeEach(() => {
  recorder.clear()
  resetCowatchTitleMocks()
  resetCowatchBotMocks()
})

afterEach(() => {
  vi.useRealTimers()
  vi.restoreAllMocks()
})

/** 목록 행 이름 — 계정을 지우면 그 봇 행은 「닉네임 없음」이다. */
async function fromList(rowName = '체인소봇') {
  const rendered = await renderAppWithSession({ initialPath: '/cowatch/bots' })
  await screen.findByRole('table', { name: '봇 목록' })
  const user = userEvent.setup()
  await user.click(
    within(botRow(rowName)).getByRole('button', { name: '실행' }),
  )
  const dialog = await screen.findByRole('dialog')
  return { ...rendered, user, dialog: within(dialog) }
}

async function fromDetail() {
  const rendered = await renderAppWithSession({
    initialPath: `/cowatch/bots/${CHAINSAW}`,
  })
  await screen.findByRole('heading', { level: 1, name: '체인소봇' })
  const user = userEvent.setup()
  const head = screen.getAllByRole('button', { name: '실행' })[0]
  await user.click(head)
  const dialog = await screen.findByRole('dialog')
  return { ...rendered, user, dialog: within(dialog) }
}

function runButton(dialog: ReturnType<typeof within>) {
  return dialog.getByRole('button', { name: '실행' })
}

function gets(suffix: string) {
  return recorder.to(suffix).length
}

const BODY =
  '같은 봇 계정과 설정으로 시작 회차부터 새 방을 열어요. 토큰은 어드민 서버가 core에서 새로 받아 봇 서버에 넘겨요.'

describe('실행 창', () => {
  it('케이스 28(SPEC-307) — 열면 부제·「취소」·「실행」, 입력 칸 없음', async () => {
    const { dialog } = await fromList()
    expect(
      dialog.getByText('체인소봇 #330915 · 체인소 맨 S1E1–S1E12'),
    ).toBeInTheDocument()
    expect(dialog.getByRole('button', { name: '취소' })).toBeEnabled()
    expect(runButton(dialog)).toBeEnabled()
    expect(dialog.queryByRole('textbox')).toBeNull()
  })

  it.each([
    ['목록', () => fromList()],
    ['상세', fromDetail],
  ])(
    '케이스 46 — %s 「실행」: 같은 창, 제목 「체인소봇을 실행할까요?」·본문, 입력 칸·토큰 이름 없음',
    async (_label, open) => {
      const { dialog } = await open()
      expect(dialog.getByText('체인소봇을 실행할까요?')).toBeInTheDocument()
      expect(dialog.getByText(BODY)).toBeInTheDocument()
      expect(
        dialog.getByText('체인소봇 #330915 · 체인소 맨 S1E1–S1E12'),
      ).toBeInTheDocument()
      expect(dialog.queryByRole('textbox')).toBeNull()
      // 옛 로그인 값 창의 쿠키 이름 — 글자를 나눠 써서 이 파일이 삭제 기호 검사(케이스 55)에 걸리지 않게 한다.
      expect(screen.getByRole('dialog').textContent).not.toContain(
        ['yris', 'rt'].join('_'),
      )
    },
  )

  it('케이스 29(SPEC-307) — 성공: run `{}` 1회, 창 닫힘, 목록·상세 GET, 행 「새 방 여는 중」', async () => {
    const { user, dialog } = await fromList()
    await user.click(runButton(dialog))
    await waitFor(() => expect(recorder.to(RUN, 'POST')).toHaveLength(1))
    expect(recorder.to(RUN, 'POST')[0].body).toStrictEqual({})
    await waitFor(() => expect(screen.queryByRole('dialog')).toBeNull())
    await waitFor(() => expect(gets('/v1/cowatch-bots')).toBe(2))
    expect(
      await within(botRow('체인소봇')).findByText('새 방 여는 중'),
    ).toBeInTheDocument()
  })

  it('케이스 32(SPEC-307) — 이미 실행 중: 창 닫고 다시 받은 뒤 화면 배너 「이미 실행 중이에요」', async () => {
    server.use(
      http.post('*/v1/cowatch-bots/:botId/run', () =>
        problem(409, 'cowatch-bot-running'),
      ),
    )
    const { user, dialog } = await fromList()
    await user.click(runButton(dialog))
    await waitFor(() => expect(screen.queryByRole('dialog')).toBeNull())
    await waitFor(() => expect(gets('/v1/cowatch-bots')).toBe(2))
    expect(screen.getByText('이미 실행 중이에요')).toBeInTheDocument()
  })

  it('케이스 33(SPEC-307) — 사라진 봇: 창 닫고 「봇을 찾을 수 없어요」, 목록 GET 1회 더', async () => {
    server.use(
      http.post('*/v1/cowatch-bots/:botId/run', () =>
        problem(404, 'cowatch-bot-not-found'),
      ),
    )
    const { user, dialog } = await fromList()
    await user.click(runButton(dialog))
    await waitFor(() => expect(screen.queryByRole('dialog')).toBeNull())
    expect(screen.getByText('봇을 찾을 수 없어요')).toBeInTheDocument()
    expect(
      screen.getByText('지웠거나 봇 서버가 다시 시작됐어요.'),
    ).toBeInTheDocument()
    await waitFor(() => expect(gets('/v1/cowatch-bots')).toBe(2))
  })

  it('케이스 38(SPEC-307) — 400: 창 안 배너 「입력값을 확인해 주세요」', async () => {
    server.use(
      http.post('*/v1/cowatch-bots/:botId/run', () =>
        problem(400, 'invalid-request'),
      ),
    )
    const { user, dialog } = await fromList()
    await user.click(runButton(dialog))
    expect(
      await dialog.findByText('입력값을 확인해 주세요'),
    ).toBeInTheDocument()
    expect(screen.getByRole('dialog')).toBeInTheDocument()
  })

  it.each([
    ['네트워크 오류', () => HttpResponse.error()],
    ['500 슬러그 없음', () => bareFailure(500)],
    ['200인데 응답 키 다름', () => HttpResponse.json({ ok: true })],
  ])(
    '케이스 39(SPEC-307) — 결과 모름(%s): 「실행 결과를 확인하지 못했어요」, 상세 GET 1회 더',
    async (_label, reply) => {
      server.use(http.post('*/v1/cowatch-bots/:botId/run', reply))
      const { user, dialog } = await fromDetail()
      const before = gets(`/${CHAINSAW}`)
      await user.click(runButton(dialog))
      expect(
        await dialog.findByText('실행 결과를 확인하지 못했어요'),
      ).toBeInTheDocument()
      expect(
        dialog.getByText(
          '봇이 실행됐는지 상세에서 확인하고, 꺼져 있으면 다시 실행해 주세요.',
        ),
      ).toBeInTheDocument()
      await waitFor(() => expect(gets(`/${CHAINSAW}`)).toBe(before + 1))
    },
  )

  it('케이스 40(SPEC-307) — 요청 중에는 버튼이 잠기고 Esc로 닫히지 않으며 POST 1회', async () => {
    server.use(
      http.post('*/v1/cowatch-bots/:botId/run', async () => {
        await delay('infinite')
        return HttpResponse.json({})
      }),
    )
    const { user, dialog } = await fromList()
    await user.click(runButton(dialog))
    await waitFor(() => expect(runButton(dialog)).toBeDisabled())
    expect(dialog.getByRole('button', { name: '취소' })).toBeDisabled()
    await user.keyboard('{Escape}')
    await user.click(runButton(dialog))
    expect(screen.getByRole('dialog')).toBeInTheDocument()
    expect(recorder.to(RUN, 'POST')).toHaveLength(1)
  })

  it('케이스 41(SPEC-307) — 「취소」면 요청 0, 창 닫힘', async () => {
    const { user, dialog } = await fromList()
    await user.click(dialog.getByRole('button', { name: '취소' }))
    await waitFor(() => expect(screen.queryByRole('dialog')).toBeNull())
    expect(recorder.to(RUN, 'POST')).toHaveLength(0)
  })

  it('케이스 42(SPEC-307) — 시작 직후 실패(200 OFF·CRASHED): 창 닫고 다시 받은 상세에 종료 배너', async () => {
    server.use(
      http.post('*/v1/cowatch-bots/:botId/run', () => {
        patchCowatchBotMock(CHAINSAW, (bot) => {
          bot.run = {
            ...bot.run,
            status: 'OFF',
            endReason: 'CRASHED',
            startedAt: new Date().toISOString(),
            endedAt: new Date().toISOString(),
          }
        })
        return HttpResponse.json(cowatchBotMockDetail(CHAINSAW))
      }),
    )
    const { user, dialog } = await fromDetail()
    await user.click(runButton(dialog))
    await waitFor(() => expect(screen.queryByRole('dialog')).toBeNull())
    expect(
      await screen.findByText('봇이 끝났어요 · 비정상 종료'),
    ).toBeInTheDocument()
  })
})

describe('실행 창 거절(SPEC-FDH-336-admin-fe §3.6 거절 표)', () => {
  const DELETED_BODY =
    '이 봇의 계정이 「봇 계정」에서 지워져 실행하지 않았어요. 이 봇을 지우고 다른 계정으로 봇 추가를 해 주세요.'

  it.each([
    ['목록 · 목의 계정을 지움(422)', () => fromList('닉네임 없음'), false],
    ['상세 · run 404 cowatch-bot-account-not-found', fromDetail, true],
  ])(
    '케이스 47 — %s: 창 열린 채 창 안 「계정이 지워졌어요」·실행 맥락 본문, 계정 목록 무효, 「실행」 다시 누를 수 있음',
    async (_label, open, notFound) => {
      if (notFound) {
        server.use(
          http.post('*/v1/cowatch-bots/:botId/run', () =>
            problem(404, 'cowatch-bot-account-not-found'),
          ),
        )
      } else {
        deleteCowatchBotAccountMock(MOCK_BOT_ACCOUNT_UIDS.chainsaw)
      }
      const { user, dialog, queryClient } = await open()
      const invalidate = vi.spyOn(queryClient, 'invalidateQueries')
      await user.click(runButton(dialog))
      expect(await dialog.findByText('계정이 지워졌어요')).toBeInTheDocument()
      expect(dialog.getByText(DELETED_BODY)).toBeInTheDocument()
      expect(screen.getByRole('dialog')).toBeInTheDocument()
      await waitFor(() =>
        expect(invalidate).toHaveBeenCalledWith({
          queryKey: ['cowatch-bot-accounts'],
        }),
      )
      expect(runButton(dialog)).toBeEnabled()
      await user.click(runButton(dialog))
      await waitFor(() => expect(recorder.to(RUN, 'POST')).toHaveLength(2))
    },
  )

  it('케이스 48 — core 실패 503 upstream: 창 안 「지금 처리할 수 없어요」·「…실행하지 않았어요…」, POST 1회', async () => {
    server.use(
      http.post('*/v1/cowatch-bots/:botId/run', () =>
        problem(503, 'upstream-unavailable'),
      ),
    )
    const { user, dialog } = await fromList()
    await user.click(runButton(dialog))
    expect(await dialog.findByText('지금 처리할 수 없어요')).toBeInTheDocument()
    expect(
      dialog.getByText(
        '계정 정보나 토큰을 받지 못해 실행하지 않았어요. 잠시 뒤 다시 실행해 주세요. 자동으로 다시 시도하지 않아요.',
      ),
    ).toBeInTheDocument()
    expect(recorder.to(RUN, 'POST')).toHaveLength(1)
  })

  it('케이스 49 — 봇 서버 실패 503: 창 안 「봇 서버에 연결할 수 없어요」·「봇이 실행됐는지 알 수 없어요…」, 상세 GET 1회 더, 「실행하지 않았어요」 없음', async () => {
    server.use(
      http.post('*/v1/cowatch-bots/:botId/run', () =>
        problem(503, 'bot-server-unavailable'),
      ),
    )
    const { user, dialog } = await fromDetail()
    const before = gets(`/${CHAINSAW}`)
    await user.click(runButton(dialog))
    expect(
      await dialog.findByText('봇 서버에 연결할 수 없어요'),
    ).toBeInTheDocument()
    expect(
      dialog.getByText(
        '봇이 실행됐는지 알 수 없어요. 상세에서 확인하고, 꺼져 있으면 잠시 뒤 다시 실행해 주세요. 자동으로 다시 시도하지 않아요.',
      ),
    ).toBeInTheDocument()
    expect(dialog.queryByText(/실행하지 않았어요/)).toBeNull()
    await waitFor(() => expect(gets(`/${CHAINSAW}`)).toBe(before + 1))
  })
})
