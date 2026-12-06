import { afterEach, beforeEach, describe, expect, it } from 'vitest'
import { act, waitFor, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import type { UserEvent } from '@testing-library/user-event'
import { http, HttpResponse } from 'msw'
import { server } from '@/mocks/server'
import { controlledNdjson, ndjsonResponse } from '@/mocks/chat'
import {
  CONVERSATION_ID,
  chatConversation,
  chatPage,
  chatTurn,
  deltaLine,
  doneLine,
  onChatLoad,
  onChatSend,
  startLine,
  usageLine,
} from '@/test/chat-fixtures'
import { ask, givenSignedIn, openPanel, renderGuide } from '@/test/chat-page'
import { useChatPanelStore } from '@/stores/chat-panel-store'
import ko from '@/locales/ko.json'

/**
 * 가이드 챗봇 패널 — 실효 기준 표시 · 「회차 변경」 모달 · 폭 조절 키보드
 * (SPEC-FDH-12-fe-panel §4 케이스 11~16 · 49 · 51).
 *
 * 실효 기준 계산의 경우의 수(고른 회차가 밀릴 때의 `kind` 등)는 `chat-rules.test.ts`가 본다.
 */

const ANIME_ID = 501
const QUESTION = '그 검은 지금 어디에 있어?'

let requests: string[]

beforeEach(() => {
  requests = []
  server.events.on('request:start', ({ request }) => {
    requests.push(`${request.method} ${new URL(request.url).pathname}`)
  })
  // 기본 목의 작품은 시즌당 12화다 — 15 · 16 · 18화를 고르는 케이스가 있어 24화로 늘린다.
  server.use(
    http.get('*/v1/anime/:animeId/episodes', () =>
      HttpResponse.json({
        seasons: [1, 2].map((seasonNumber) => ({
          seasonNumber,
          episodes: Array.from({ length: 24 }, (_, index) => ({
            episodeNumber: index + 1,
            title: null,
          })),
        })),
      }),
    ),
  )
})

afterEach(() => {
  server.events.removeAllListeners('request:start')
})

function givenProgress(episode: number) {
  server.use(
    http.get('*/v1/users/me/reading-history', () =>
      HttpResponse.json({
        items: [
          {
            animeId: ANIME_ID,
            title: { ko: '장송의 프리렌', en: 'Frieren' },
            landing: { season: 1, episode: 12 },
            progress: {
              season: 1,
              episode,
              updatedAt: '2026-10-04T12:00:00Z',
            },
            recentView: null,
          },
        ],
      }),
    ),
  )
}

/** 로그인 · 대화 없음으로 패널을 연다(지금 보는 회차 = 시즌 1 · 12화). */
async function openEmptyPanel() {
  givenSignedIn()
  const user = userEvent.setup()
  await renderGuide()
  const panel = await openPanel(user)
  await panel.findByText('시즌 1 · 12화까지의 내용을 물어보세요')
  return { user, panel }
}

/** 이미 15화까지의 내용으로 답한 대화를 연다. */
async function openConversationAnsweredAt15() {
  givenSignedIn()
  useChatPanelStore.getState().rememberConversation(ANIME_ID, CONVERSATION_ID)
  onChatLoad(() =>
    HttpResponse.json(
      chatPage({
        conversation: chatConversation({
          answerBasis: { season: 1, episode: 15 },
        }),
        turns: [chatTurn({ answerBasis: { season: 1, episode: 15 } })],
      }),
    ),
  )
  const user = userEvent.setup()
  await renderGuide()
  const panel = await openPanel(user)
  await panel.findByText(chatTurn().answer)
  return { user, panel }
}

type Panel = Awaited<ReturnType<typeof openPanel>>

function basisBar(panel: Panel) {
  return panel.getByText(ko['chat.basis.label']).parentElement
}

async function openBasisDialog(user: UserEvent, panel: Panel) {
  await user.click(panel.getByRole('button', { name: ko['chat.basis.change'] }))
  const dialog = within(
    panel.getByRole('dialog', { name: ko['chat.basisDialog.title'] }),
  )
  await dialog.findByRole('combobox', { name: ko['chat.basisDialog.episode'] })
  return dialog
}

function episodeSelect(dialog: Panel) {
  return dialog.getByRole<HTMLSelectElement>('combobox', {
    name: ko['chat.basisDialog.episode'],
  })
}

describe('가이드 챗봇 패널 — 실효 기준', () => {
  it('케이스 11 — 실효 기준 계산: 지금 12화 · answerBasis 15화면 헤더 · 기준 줄이 15화이고 전송 basis가 15화 · kind = view다', async () => {
    const { user, panel } = await openConversationAnsweredAt15()
    const sends = onChatSend(() =>
      ndjsonResponse([startLine(8), deltaLine(1, '답.'), doneLine(2)]),
    )

    expect(panel.getByText('S1 · 15화 기준')).toBeInTheDocument()
    expect(basisBar(panel)).toHaveTextContent('해당 화 내용까지 답변15')

    await ask(user, QUESTION)

    await waitFor(() => expect(sends).toHaveLength(1))
    expect(sends[0]?.path).toBe(`${CONVERSATION_ID}/send`)
    expect(sends[0]?.body.basis).toStrictEqual({
      season: 1,
      episode: 15,
      kind: 'view',
    })
  })

  it('케이스 12 — 답변 뒤 기준 갱신: usage.answerBasis가 18화면 헤더 · 기준 줄이 18화로 바뀐다', async () => {
    const { user, panel } = await openEmptyPanel()
    expect(panel.getByText('S1 · 12화 기준')).toBeInTheDocument()
    const stream = controlledNdjson()
    onChatSend(() => stream.response)
    onChatLoad(() =>
      HttpResponse.json(
        chatPage({
          conversation: chatConversation({
            answerBasis: { season: 1, episode: 18 },
          }),
          turns: [
            chatTurn({
              question: QUESTION,
              answer: '답.',
              answerBasis: { season: 1, episode: 18 },
            }),
          ],
        }),
      ),
    )

    await ask(user, QUESTION)
    stream.push(startLine())
    stream.push(deltaLine(1, '답.'))
    stream.push(usageLine(2, 0.9, { season: 1, episode: 18 }))

    // 턴이 끝나기 전에 — 이벤트만으로 바뀐다.
    expect(await panel.findByText('S1 · 18화 기준')).toBeInTheDocument()
    expect(basisBar(panel)).toHaveTextContent('해당 화 내용까지 답변18')
    // 진행 중인 턴의 안내 줄도 받은 답변 기준을 따른다.
    expect(
      panel.getByText('시즌 1 · 18화까지의 내용으로 답하는 중'),
    ).toBeInTheDocument()

    stream.push(doneLine(3))
    stream.close()

    expect(
      await panel.findByText('시즌 1 · 18화 이하 조각 0개 참조'),
    ).toBeInTheDocument()
    expect(panel.getByText('S1 · 18화 기준')).toBeInTheDocument()
  })
})

describe('가이드 챗봇 패널 — 회차 변경', () => {
  it('케이스 13 — 직접 고름: 16화를 고르고 확정하면 실효 기준이 16화이고 다음 전송 basis가 16화 · kind = manual이며, 확정에 서버 호출이 0건이다', async () => {
    const { user, panel } = await openEmptyPanel()
    const sends = onChatSend(() =>
      ndjsonResponse([startLine(), deltaLine(1, '답.'), doneLine(2)]),
    )
    onChatLoad(() =>
      HttpResponse.json(
        chatPage({ turns: [chatTurn({ question: QUESTION, answer: '답.' })] }),
      ),
    )
    const dialog = await openBasisDialog(user, panel)
    // 기본값은 지금의 실효 기준이다.
    expect(episodeSelect(dialog)).toHaveValue('12')

    await user.selectOptions(episodeSelect(dialog), '16')
    const before = requests.length
    await user.click(
      dialog.getByRole('button', { name: ko['chat.basisDialog.confirm'] }),
    )

    expect(panel.queryByRole('dialog')).not.toBeInTheDocument()
    expect(panel.getByText('S1 · 16화 기준')).toBeInTheDocument()
    expect(basisBar(panel)).toHaveTextContent('해당 화 내용까지 답변16')
    expect(requests.slice(before)).toStrictEqual([])

    await ask(user, QUESTION)

    await waitFor(() => expect(sends).toHaveLength(1))
    expect(sends[0]?.body.basis).toStrictEqual({
      season: 1,
      episode: 16,
      kind: 'manual',
    })
  })

  it('케이스 14 — 「내가 본 곳까지」: 진행도가 18화면 회차 선택이 18화로 바뀌고 모달은 열려 있으며, 확정 뒤 전송 kind = progress다', async () => {
    givenProgress(18)
    const { user, panel } = await openEmptyPanel()
    const sends = onChatSend(() =>
      ndjsonResponse([startLine(), deltaLine(1, '답.'), doneLine(2)]),
    )
    onChatLoad(() =>
      HttpResponse.json(
        chatPage({ turns: [chatTurn({ question: QUESTION, answer: '답.' })] }),
      ),
    )
    const dialog = await openBasisDialog(user, panel)
    const useProgress = dialog.getByRole('button', {
      name: ko['chat.basisDialog.useProgress'],
    })
    await waitFor(() => expect(useProgress).toBeEnabled())

    await user.click(useProgress)

    expect(episodeSelect(dialog)).toHaveValue('18')
    expect(
      dialog.getByRole('option', { name: '18화 (내 시청기록)' }),
    ).toBeInTheDocument()
    expect(panel.getByRole('dialog')).toBeInTheDocument()
    // 아직 확정 전이다 — 실효 기준은 그대로다.
    expect(panel.getByText('S1 · 12화 기준')).toBeInTheDocument()

    await user.click(
      dialog.getByRole('button', { name: ko['chat.basisDialog.confirm'] }),
    )
    expect(panel.getByText('S1 · 18화 기준')).toBeInTheDocument()
    await ask(user, QUESTION)

    await waitFor(() => expect(sends).toHaveLength(1))
    expect(sends[0]?.body.basis).toStrictEqual({
      season: 1,
      episode: 18,
      kind: 'progress',
    })
  })

  it('케이스 15 — 하한(답변 기준): 지금 12화 · answerBasis 15화면 15화보다 앞은 고를 수 없고 「새 대화」 안내가 보인다', async () => {
    const { user, panel } = await openConversationAnsweredAt15()

    const dialog = await openBasisDialog(user, panel)

    expect(episodeSelect(dialog)).toHaveValue('15')
    const options = within(
      episodeSelect(dialog),
    ).getAllByRole<HTMLOptionElement>('option')
    expect(
      options.filter((option) => option.disabled).map((option) => option.value),
    ).toStrictEqual(Array.from({ length: 14 }, (_, index) => String(index + 1)))
    expect(options.find((option) => option.value === '15')).toBeEnabled()
    expect(
      dialog.getByText(
        '이 대화는 이미 15화까지의 내용으로 답했어요. 더 앞 회차로 낮추려면 새 대화를 시작하세요.',
      ),
    ).toBeInTheDocument()

    // 막힌 회차는 골라지지 않는다.
    await user.selectOptions(episodeSelect(dialog), '14').catch(() => {})
    expect(episodeSelect(dialog)).toHaveValue('15')
  })

  it('하한이 지금 보는 회차에서 오면 앞 회차만 막고 「새 대화」 안내는 보이지 않는다', async () => {
    const { user, panel } = await openEmptyPanel()

    const dialog = await openBasisDialog(user, panel)

    expect(
      dialog.getByRole<HTMLOptionElement>('option', { name: '11화' }).disabled,
    ).toBe(true)
    expect(
      dialog.getByRole<HTMLOptionElement>('option', { name: '12화' }).disabled,
    ).toBe(false)
    expect(dialog.queryByText(/새 대화를 시작하세요/)).not.toBeInTheDocument()
  })

  it('케이스 16 — 진행도 쓰기 없음: 모달에서 확정해도 PUT /v1/users/me/progress/* 요청이 0건이다', async () => {
    givenProgress(18)
    const { user, panel } = await openEmptyPanel()
    const dialog = await openBasisDialog(user, panel)
    const useProgress = dialog.getByRole('button', {
      name: ko['chat.basisDialog.useProgress'],
    })
    await waitFor(() => expect(useProgress).toBeEnabled())

    await user.click(useProgress)
    await user.click(
      dialog.getByRole('button', { name: ko['chat.basisDialog.confirm'] }),
    )

    expect(panel.getByText('S1 · 18화 기준')).toBeInTheDocument()
    expect(
      requests.filter(
        (request) =>
          request.startsWith('PUT') && request.includes('/users/me/progress'),
      ),
    ).toStrictEqual([])
    // 읽기는 한다 — 「내가 본 곳까지」가 진행도를 읽었다.
    expect(requests).toContain('GET /v1/users/me/reading-history')
  })

  it('케이스 51 — 진행도 없음: 읽음 이력에 이 작품의 progress가 없으면 「내가 본 곳까지」가 비활성이다', async () => {
    const { user, panel } = await openEmptyPanel()
    const before = requests.filter((request) =>
      request.includes('reading-history'),
    ).length

    const dialog = await openBasisDialog(user, panel)

    // 진행도 조회가 끝난 뒤에도 비활성이다(읽는 중이라서가 아니다).
    await waitFor(() =>
      expect(
        requests.filter((request) => request.includes('reading-history')),
      ).toHaveLength(before + 1),
    )
    await act(() => new Promise((resolve) => setTimeout(resolve, 20)))
    expect(
      dialog.getByRole('button', { name: ko['chat.basisDialog.useProgress'] }),
    ).toBeDisabled()
    expect(
      dialog.getByRole('button', { name: ko['chat.basisDialog.confirm'] }),
    ).toBeEnabled()
  })

  it('진행도가 지금의 실효 기준보다 앞이면 「내가 본 곳까지」가 비활성이다', async () => {
    givenProgress(9)
    const { user, panel } = await openEmptyPanel()
    const before = requests.filter((request) =>
      request.includes('reading-history'),
    ).length

    const dialog = await openBasisDialog(user, panel)

    await waitFor(() =>
      expect(
        requests.filter((request) => request.includes('reading-history')),
      ).toHaveLength(before + 1),
    )
    await act(() => new Promise((resolve) => setTimeout(resolve, 20)))
    expect(
      dialog.getByRole('button', { name: ko['chat.basisDialog.useProgress'] }),
    ).toBeDisabled()
  })
})

describe('가이드 챗봇 패널 — 폭 조절', () => {
  it('케이스 49 — 폭 조절 키보드: 손잡이에 초점을 두고 왼쪽 방향키를 누르면 폭이 16px 늘고 aria-valuenow가 바뀐다', async () => {
    const { user, panel } = await openEmptyPanel()
    const handle = panel.getByRole('separator', {
      name: ko['chat.resize.label'],
    })
    expect(handle).toHaveAttribute('aria-orientation', 'vertical')
    expect(handle).toHaveAttribute('aria-valuenow', '420')
    expect(handle).toHaveAttribute('aria-valuemin', '420')
    // jsdom의 화면 폭은 1024다 — 상한 = min(720, 화면 폭의 절반).
    expect(handle).toHaveAttribute('aria-valuemax', '512')

    act(() => handle.focus())
    await user.keyboard('{ArrowLeft}')

    expect(handle).toHaveAttribute('aria-valuenow', '436')
    expect(useChatPanelStore.getState().width).toBe(436)
    // 가이드의 오른쪽 여백과 패널 폭이 같은 변수를 본다.
    expect(
      document.documentElement.style.getPropertyValue('--chat-panel-width'),
    ).toBe('436px')

    // 기본 폭보다 좁힐 수 없고 상한을 넘지 않는다.
    await user.keyboard('{ArrowRight}{ArrowRight}')
    expect(handle).toHaveAttribute('aria-valuenow', '420')
    await user.keyboard('{ArrowLeft>10/}')
    expect(handle).toHaveAttribute('aria-valuenow', '512')
  })
})
