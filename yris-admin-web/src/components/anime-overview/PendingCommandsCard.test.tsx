import { describe, expect, it } from 'vitest'
import { screen, waitFor, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { http, HttpResponse } from 'msw'
import { server } from '@/mocks/server'
import { renderAppWithSession } from '@/test/test-utils'
import type { PendingCommand } from '@/schemas/anime-overview'

/**
 * 미소화 검수 명령 카드 — 행 표시·사유 필수 취소·409 안내·발주 잠금 (SPEC 케이스 11~14).
 */

const commandArea = () =>
  screen.getByRole('region', { name: '미소화 검수 명령' })

const openCommands: PendingCommand[] = [
  {
    commandId: 'cmd-901',
    commandType: 'block_regen',
    targetLabel: '12화 · KO · 인물 관계도',
    createdAt: '2026-08-13T05:20:00Z',
    actorName: null,
    sourceFact: null,
    digestFailure: null,
  },
  {
    commandId: 'cmd-902',
    commandType: 'delta_correct',
    targetLabel: '5화 · KO · 요약',
    createdAt: '2026-08-13T04:05:00Z',
    actorName: null,
    sourceFact: null,
    digestFailure: null,
  },
]

function commandsResponse(
  items: PendingCommand[],
  hasActiveJob: boolean,
  onRequest?: () => void,
) {
  return http.get('*/v1/anime/:animeId/pending-commands', () => {
    onRequest?.()
    return HttpResponse.json({ items, hasActiveJob })
  })
}

describe('<PendingCommandsCard />', () => {
  it('명령 종류·대상 라벨·적재 시각을 행마다 그린다', async () => {
    server.use(commandsResponse(openCommands, false))

    await renderAppWithSession({ initialPath: '/anime/23' })

    const area = await screen.findByRole('region', { name: '미소화 검수 명령' })
    expect(area).toHaveTextContent('블록 재생성 · 12화 · KO · 인물 관계도')
    expect(area).toHaveTextContent('값 교정 · 5화 · KO · 요약')
    expect(area).toHaveTextContent('2026-08-13')
    expect(area).toHaveTextContent('2건')
  })

  it('사유를 비워 두면 명령 취소를 보내지 않는다', async () => {
    let cancelCallCount = 0
    server.use(
      commandsResponse(openCommands, false),
      http.post('*/v1/commands/:commandId/cancel', () => {
        cancelCallCount += 1
        return new HttpResponse(null, { status: 200 })
      }),
    )

    await renderAppWithSession({ initialPath: '/anime/23' })
    await screen.findByRole('region', { name: '미소화 검수 명령' })

    await userEvent.click(
      within(commandArea()).getByRole('button', {
        name: '블록 재생성 · 12화 · KO · 인물 관계도 취소',
      }),
    )
    await userEvent.click(screen.getByRole('button', { name: '취소 요청' }))

    expect(screen.getByText('취소 사유를 입력해야 합니다')).toBeInTheDocument()
    expect(cancelCallCount).toBe(0)
  })

  it('사유를 적어 취소하면 목록에서 그 명령이 빠진다', async () => {
    let items = openCommands
    server.use(
      http.get('*/v1/anime/:animeId/pending-commands', () =>
        HttpResponse.json({ items, hasActiveJob: false }),
      ),
      http.post('*/v1/commands/:commandId/cancel', () => {
        items = openCommands.filter(
          (command) => command.commandId !== 'cmd-901',
        )
        return new HttpResponse(null, { status: 200 })
      }),
    )

    await renderAppWithSession({ initialPath: '/anime/23' })
    await screen.findByRole('region', { name: '미소화 검수 명령' })

    await userEvent.click(
      within(commandArea()).getByRole('button', {
        name: '블록 재생성 · 12화 · KO · 인물 관계도 취소',
      }),
    )
    await userEvent.type(
      screen.getByRole('textbox', { name: /취소 사유/ }),
      '잘못 적재함',
    )
    await userEvent.click(screen.getByRole('button', { name: '취소 요청' }))

    await waitFor(() =>
      expect(commandArea()).not.toHaveTextContent('인물 관계도'),
    )
    expect(commandArea()).toHaveTextContent('값 교정 · 5화 · KO · 요약')
  })

  it('이미 소화된 명령이면 취소 불가 안내와 함께 목록을 최신화한다', async () => {
    let listRequestCount = 0
    server.use(
      commandsResponse(openCommands, false, () => {
        listRequestCount += 1
      }),
      http.post('*/v1/commands/:commandId/cancel', () =>
        HttpResponse.json(
          { type: 'command-consumed', title: 'Command already consumed' },
          { status: 409 },
        ),
      ),
    )

    await renderAppWithSession({ initialPath: '/anime/23' })
    await screen.findByRole('region', { name: '미소화 검수 명령' })
    const requestsBeforeCancel = listRequestCount

    await userEvent.click(
      within(commandArea()).getByRole('button', {
        name: '블록 재생성 · 12화 · KO · 인물 관계도 취소',
      }),
    )
    await userEvent.type(
      screen.getByRole('textbox', { name: /취소 사유/ }),
      '잘못 적재함',
    )
    await userEvent.click(screen.getByRole('button', { name: '취소 요청' }))

    expect(
      await screen.findByText(
        '이미 반영된 명령입니다 — 되돌리려면 반대 방향 교정을 새로 적재하세요',
      ),
    ).toBeInTheDocument()
    await waitFor(() =>
      expect(listRequestCount).toBeGreaterThan(requestsBeforeCancel),
    )
  })

  it('실행 중인 잡이 있으면 반영 실행을 잠그고 사유를 표시한다', async () => {
    server.use(commandsResponse(openCommands, true))

    await renderAppWithSession({ initialPath: '/anime/23' })
    await screen.findByRole('region', { name: '미소화 검수 명령' })

    expect(
      within(commandArea()).getByRole('button', { name: '반영 실행 (2건)' }),
    ).toBeDisabled()
    expect(commandArea()).toHaveTextContent(
      '실행 중인 잡이 있어 발주할 수 없습니다',
    )
  })

  it('명령이 0건이어도 실행 중인 잡이 있으면 잠금은 그대로다', async () => {
    server.use(commandsResponse([], true))

    await renderAppWithSession({ initialPath: '/anime/23' })
    await screen.findByRole('region', { name: '미소화 검수 명령' })

    expect(commandArea()).toHaveTextContent('미소화 명령이 없습니다')
    expect(
      within(commandArea()).getByRole('button', { name: '반영 실행 (0건)' }),
    ).toBeDisabled()
  })

  // 본문 없이 보내면 서버가 끝을 소스 최신으로 잡아 아직 만들지 않은 회차까지 만든다.
  it('반영 실행은 증분을 명시한 본문으로 발주하고 구간은 싣지 않는다', async () => {
    const user = userEvent.setup()
    let launchBody: unknown = null
    server.use(
      commandsResponse(openCommands, false),
      http.post('*/v1/anime/:animeId/jobs', async ({ request }) => {
        launchBody = await request.json()
        return new HttpResponse(null, { status: 200 })
      }),
    )

    await renderAppWithSession({ initialPath: '/anime/23' })
    await screen.findByRole('region', { name: '미소화 검수 명령' })
    await user.click(
      within(commandArea()).getByRole('button', { name: '반영 실행 (2건)' }),
    )

    await waitFor(() => expect(launchBody).toEqual({ jobType: 'incremental' }))
    expect(
      await within(commandArea()).findByText(
        '발주를 접수했습니다 — 실행 이력에 곧 나타납니다',
      ),
    ).toBeInTheDocument()
  })

  // 이 버튼은 구간을 보내지 않으니 「구간이 올바르지 않다」는 범용 문구는 맞지 않는다.
  it('성공한 실행이 없어 거절되면 반영 실행 전용 문구를 보인다', async () => {
    const user = userEvent.setup()
    server.use(
      commandsResponse(openCommands, false),
      http.post('*/v1/anime/:animeId/jobs', () =>
        HttpResponse.json(
          {
            type: 'invalid-episode-range',
            title: 'invalid-episode-range',
            status: 400,
            detail: 'anime 23 has no succeeded job',
          },
          { status: 400 },
        ),
      ),
    )

    await renderAppWithSession({ initialPath: '/anime/23' })
    await screen.findByRole('region', { name: '미소화 검수 명령' })
    await user.click(
      within(commandArea()).getByRole('button', { name: '반영 실행 (2건)' }),
    )

    expect(
      await within(commandArea()).findByText(
        '반영할 회차가 없습니다 — 성공한 실행이 아직 없습니다',
      ),
    ).toBeInTheDocument()
  })
})

describe('<PendingCommandsCard /> — 원천 사실 명령·다시 만들어질 뷰', () => {
  it('다시 만들어질 뷰를 상태별·사람 수정본 수로, 0인 칸은 빼고 알린다', async () => {
    await renderAppWithSession({ initialPath: '/anime/12' })
    await screen.findByRole('region', { name: '미소화 검수 명령' })

    expect(
      await within(commandArea()).findByText(
        /^다음 증분 잡에서 다시 만들어질 뷰 5개 — 승인 2 · 게시 중 1 · 그 밖 2 · 사람 수정본 1개 포함\(다시 만든 내용이 달라지면 덮입니다\) · 기록 2026-10-19 \d\d:00$/,
      ),
    ).toBeInTheDocument()
    expect(within(commandArea()).queryByText(/숨김/)).not.toBeInTheDocument()
  })

  it('다시 만들어질 뷰가 0이면 안내 줄을 그리지 않는다', async () => {
    await renderAppWithSession({ initialPath: '/anime/23' })
    await screen.findByRole('region', { name: '미소화 검수 명령' })

    expect(
      within(commandArea()).queryByText(/다시 만들어질 뷰/),
    ).not.toBeInTheDocument()
  })

  it('다시 만들어질 뷰 조회가 실패하면 그 줄만 오류를 보이고 행과 반영 실행은 그대로다', async () => {
    server.use(
      http.get(
        '*/v1/anime/:animeId/rebuild-pending',
        () => new HttpResponse(null, { status: 500 }),
      ),
    )
    await renderAppWithSession({ initialPath: '/anime/23' })
    await screen.findByRole('region', { name: '미소화 검수 명령' })

    expect(
      await within(commandArea()).findByText(
        '다시 만들어질 뷰 수를 불러오지 못했습니다',
      ),
    ).toBeInTheDocument()
    expect(
      within(commandArea()).getByRole('button', { name: /반영 실행/ }),
    ).toBeInTheDocument()
    expect(
      within(commandArea()).getAllByRole('listitem').length,
    ).toBeGreaterThan(0)
  })

  it('원천 사실 명령 행에 행위자·소화 실패·사실 보기 링크를 붙인다', async () => {
    await renderAppWithSession({ initialPath: '/anime/23' })
    await screen.findByRole('region', { name: '미소화 검수 명령' })

    const row = within(commandArea())
      .getAllByRole('listitem')
      .find((item) => item.textContent?.includes('원천 사실 고치기'))
    if (!row) throw new Error('source fact row not found')
    expect(row).toHaveTextContent('· admin-example2')
    expect(within(row).getByText('소화 실패')).toBeInTheDocument()
    expect(row).toHaveTextContent('사실이 그사이 바뀌어 대상을 찾지 못함')
    const href =
      within(row)
        .getByRole('link', { name: /— 사실 보기$/ })
        .getAttribute('href') ?? ''
    expect(href).toContain('/anime/23/facts?')
    expect(href).toContain('block=episode-summary')
    expect(href).toContain('episode=5')
    expect(decodeURIComponent(href)).toContain('episode-summary-summaryBase-0')
  })

  it('새 칸이 없는 옛 응답의 행도 그린다', async () => {
    server.use(
      http.get('*/v1/anime/:animeId/pending-commands', () =>
        HttpResponse.json({
          items: [
            {
              commandId: 'cmd-1',
              commandType: 'block_regen',
              targetLabel: '12화 · KO · 인물 관계도',
              createdAt: '2026-08-13T05:20:00Z',
            },
          ],
          hasActiveJob: false,
        }),
      ),
    )
    await renderAppWithSession({ initialPath: '/anime/23' })

    expect(
      await within(
        await screen.findByRole('region', { name: '미소화 검수 명령' }),
      ).findByText('블록 재생성 · 12화 · KO · 인물 관계도'),
    ).toBeInTheDocument()
    expect(
      within(commandArea()).queryByRole('link', { name: /사실 보기/ }),
    ).not.toBeInTheDocument()
  })
})
