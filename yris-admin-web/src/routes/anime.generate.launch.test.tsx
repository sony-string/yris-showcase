import { describe, expect, it } from 'vitest'
import { screen, waitFor, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { http, HttpResponse } from 'msw'
import { server } from '@/mocks/server'
import { renderAppWithSession } from '@/test/test-utils'
import type { PendingCommand } from '@/schemas/pending-command'
import type { RegisteredAnime } from '@/schemas/registered-anime'

/**
 * 발주 폼 — 명령 범위·미리보기·실행 동선·잠금·영역 격리 (SPEC 케이스 23~33).
 *
 * 발주는 빈 바디 200이라 성공을 확인할 자리가 화면 이동뿐이다. 그래서 라우터째 띄워 검증한다.
 */

const ANIME_ID = 23

function registeredAnime(
  overrides: Partial<RegisteredAnime> = {},
): RegisteredAnime {
  return {
    animeId: ANIME_ID,
    displayTitle: '스파이 패밀리',
    isWithdrawn: false,
    incompleteReasons: [],
    hasActiveJob: false,
    progressedThrough: 7,
    requestedRange: { start: 1, end: 12 },
    ...overrides,
  }
}

const PENDING_COMMANDS: PendingCommand[] = [
  {
    commandId: 'command-a',
    commandType: 'block_regen',
    targetLabel: '7화 · KO · 인물 관계도',
    createdAt: '2026-08-12T01:20:00Z',
    actorName: null,
    sourceFact: null,
    digestFailure: null,
  },
  {
    commandId: 'command-b',
    commandType: 'delta_correct',
    targetLabel: '5화 · KO · 타임라인',
    createdAt: '2026-08-12T04:05:00Z',
    actorName: null,
    sourceFact: null,
    digestFailure: null,
  },
]

function serveRegistered(anime: RegisteredAnime) {
  server.use(
    http.get('*/v1/anime/registered', () =>
      HttpResponse.json({ items: [anime] }),
    ),
  )
}

function servePendingCommands(items: PendingCommand[]) {
  const requestedAnimeIds: string[] = []
  server.use(
    http.get('*/v1/anime/:animeId/pending-commands', ({ params }) => {
      requestedAnimeIds.push(String(params.animeId))
      return HttpResponse.json({ items, hasActiveJob: true })
    }),
  )
  return requestedAnimeIds
}

/** 발주 요청 본문을 잡아 두고 접수 성공을 흉내 낸다. */
function serveLaunchAccepted() {
  const bodies: unknown[] = []
  server.use(
    http.post('*/v1/anime/:animeId/jobs', async ({ request }) => {
      bodies.push(await request.json())
      return new HttpResponse(null, { status: 200 })
    }),
  )
  return bodies
}

function serveLaunchFailure(status: number, type?: string) {
  server.use(
    http.post('*/v1/anime/:animeId/jobs', () =>
      type == null
        ? new HttpResponse(null, { status })
        : HttpResponse.json({ type, title: type, status }, { status }),
    ),
  )
}

async function renderLaunchForm(anime: RegisteredAnime = registeredAnime()) {
  serveRegistered(anime)
  const app = await renderAppWithSession({
    initialPath: `/anime/generate?animeId=${anime.animeId}`,
  })
  await screen.findByRole('region', { name: '실행 작품 카드' })
  return app
}

const formArea = () => screen.getByRole('region', { name: '발주 폼' })
const commandSection = () =>
  screen.getByRole('region', { name: '검수 명령 범위' })
const previewText = () =>
  screen.getByRole('group', { name: '발주 파라미터 미리보기' })
const launchButton = () => screen.getByRole('button', { name: '발주 실행' })

async function chooseSpecificCommands() {
  await userEvent.click(screen.getByRole('radio', { name: '특정 명령만' }))
}

describe('<JobLaunchForm /> — 명령 범위·실행', () => {
  it('증분에서는 미소화 전체가 기본으로 선택된 채 특정 명령만과 함께 제시된다', async () => {
    await renderLaunchForm()

    expect(
      within(commandSection()).getByRole('radio', {
        name: '미소화 전체(기본)',
      }),
    ).toBeChecked()
    expect(
      within(commandSection()).getByRole('radio', { name: '특정 명령만' }),
    ).toBeEnabled()
  })

  it('특정 명령만을 고른 뒤에야 미소화 명령을 조회해 체크 목록을 그린다', async () => {
    const requestedAnimeIds = servePendingCommands(PENDING_COMMANDS)
    await renderLaunchForm()

    expect(requestedAnimeIds).toHaveLength(0)

    await chooseSpecificCommands()

    expect(
      await within(commandSection()).findByRole('checkbox', {
        name: '블록 재생성 · 7화 · KO · 인물 관계도',
      }),
    ).toBeInTheDocument()
    expect(requestedAnimeIds).toStrictEqual([String(ANIME_ID)])
    expect(
      within(commandSection()).getByText('2026. 08. 12. 10:20'),
    ).toBeInTheDocument()
  })

  it('행위자·원천 사실·소화 실패 칸이 없는 옛 응답도 체크 목록을 그린다', async () => {
    server.use(
      http.get('*/v1/anime/:animeId/pending-commands', () =>
        HttpResponse.json({
          items: [
            {
              commandId: 'command-a',
              commandType: 'block_regen',
              targetLabel: '7화 · KO · 인물 관계도',
              createdAt: '2026-08-12T01:20:00Z',
            },
          ],
          hasActiveJob: false,
        }),
      ),
    )
    await renderLaunchForm()

    await chooseSpecificCommands()

    expect(
      await within(commandSection()).findByRole('checkbox', {
        name: '블록 재생성 · 7화 · KO · 인물 관계도',
      }),
    ).toBeInTheDocument()
  })

  it('명령을 하나도 고르지 않으면 전량 소화 안내를 보이고 명령 범위를 싣지 않는다', async () => {
    servePendingCommands(PENDING_COMMANDS)
    const bodies = serveLaunchAccepted()
    await renderLaunchForm()
    await chooseSpecificCommands()
    await within(commandSection()).findByRole('checkbox', {
      name: '블록 재생성 · 7화 · KO · 인물 관계도',
    })

    expect(
      within(commandSection()).getByText(
        '선택한 명령이 없습니다 — 이대로 실행하면 미소화 전체가 소화됩니다',
      ),
    ).toBeInTheDocument()

    await userEvent.click(launchButton())

    await waitFor(() => {
      expect(bodies).toStrictEqual([{}])
    })
  })

  it('고른 명령 두 건이 명령 범위 배열로 실린다', async () => {
    servePendingCommands(PENDING_COMMANDS)
    const bodies = serveLaunchAccepted()
    await renderLaunchForm()
    await chooseSpecificCommands()

    await userEvent.click(
      await within(commandSection()).findByRole('checkbox', {
        name: '블록 재생성 · 7화 · KO · 인물 관계도',
      }),
    )
    await userEvent.click(
      within(commandSection()).getByRole('checkbox', {
        name: '값 교정 · 5화 · KO · 타임라인',
      }),
    )
    await userEvent.click(launchButton())

    await waitFor(() => {
      expect(bodies).toStrictEqual([
        { commandScope: ['command-a', 'command-b'] },
      ])
    })
  })

  it('온보딩에서는 명령 범위가 잠기고 증분 전용임을 알린다', async () => {
    await renderLaunchForm()

    await userEvent.click(screen.getByRole('radio', { name: /Onboarding/ }))

    expect(
      within(commandSection()).getByRole('radio', { name: '특정 명령만' }),
    ).toBeDisabled()
    expect(
      within(commandSection()).getByText('검수 명령 소화는 증분 잡 전용입니다'),
    ).toBeInTheDocument()
  })

  it('미리보기가 유형·회차 구간·명령 범위를 argv 문자열로 조립한다', async () => {
    servePendingCommands(PENDING_COMMANDS)
    await renderLaunchForm()
    await userEvent.click(screen.getByRole('radio', { name: '직접 지정' }))
    await chooseSpecificCommands()
    await userEvent.click(
      await within(commandSection()).findByRole('checkbox', {
        name: '블록 재생성 · 7화 · KO · 인물 관계도',
      }),
    )

    expect(previewText()).toHaveTextContent(
      '--job-type incremental --episode-range 8-17 --command-scope command-a',
    )
  })

  it('발주에 성공하면 그 작품의 개요 탭으로 이동한다', async () => {
    serveLaunchAccepted()
    const { router } = await renderLaunchForm()

    await userEvent.click(launchButton())

    await waitFor(() => {
      expect(router.state.location.pathname).toBe(
        `/anime/${ANIME_ID}/overviews`,
      )
    })
    // 워크스페이스의 h1은 개요 탭 히어로가 그리는 작품 표시명이다(FDH-160).
    expect(
      await screen.findByRole('heading', {
        level: 1,
        name: '스파이 패밀리',
      }),
    ).toBeInTheDocument()
  })

  it('발주가 활성 잡으로 거절되면 이 페이지에 남아 그 사유를 보인다', async () => {
    serveLaunchFailure(409, 'active-job-exists')
    const { router } = await renderLaunchForm()

    await userEvent.click(launchButton())

    expect(
      await within(formArea()).findByText(
        '실행 중인 잡이 있어 발주할 수 없습니다',
      ),
    ).toBeInTheDocument()
    expect(router.state.location.pathname).toBe('/anime/generate')
  })

  it('발주가 서버 오류로 실패하면 일반 실패 문구를 보인다', async () => {
    serveLaunchFailure(500)
    await renderLaunchForm()

    await userEvent.click(launchButton())

    expect(
      await within(formArea()).findByText(
        '발주에 실패했습니다 — 입력을 확인하고 잠시 후 다시 시도하세요',
      ),
    ).toBeInTheDocument()
  })

  it('활성 잡이 있는 작품은 실행이 잠기고 사유가 보인다', async () => {
    await renderLaunchForm(registeredAnime({ hasActiveJob: true }))

    expect(
      within(formArea()).getByText('실행 중인 잡이 있어 발주할 수 없습니다'),
    ).toBeInTheDocument()
    expect(launchButton()).toBeDisabled()
  })

  it('명령 목록 조회만 실패하면 그 영역만 오류·재시도로 서고 나머지 폼은 그대로 동작한다', async () => {
    server.use(
      http.get(
        '*/v1/anime/:animeId/pending-commands',
        () => new HttpResponse(null, { status: 500 }),
      ),
    )
    await renderLaunchForm()
    await chooseSpecificCommands()

    expect(
      await within(commandSection()).findByText('불러오지 못했습니다'),
    ).toBeInTheDocument()
    expect(
      within(commandSection()).getByRole('button', {
        name: '미소화 명령 목록 다시 시도',
      }),
    ).toBeInTheDocument()
    expect(
      within(screen.getByRole('region', { name: '작품 선택 목록' })).getByRole(
        'button',
        { name: /스파이 패밀리/ },
      ),
    ).toBeEnabled()
    expect(launchButton()).toBeEnabled()
  })

  it('명령 목록이 비어 있어도 실행은 막지 않는다', async () => {
    servePendingCommands([])
    await renderLaunchForm()
    await chooseSpecificCommands()

    expect(
      await within(commandSection()).findByText('미소화 명령이 없습니다'),
    ).toBeInTheDocument()
    expect(launchButton()).toBeEnabled()
  })
})
