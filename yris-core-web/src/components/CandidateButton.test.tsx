import { afterEach, describe, expect, it } from 'vitest'
import { screen, waitFor, within } from '@testing-library/react'
import { http, HttpResponse } from 'msw'
import { server } from '@/mocks/server'
import {
  failed,
  inProgress,
  mockGet,
  mockPost,
  openRecallPanel,
  recallInput,
  recallRequests,
  recordRequests,
  sendText,
  stopRecording,
  succeeded,
  type RecallReply,
} from '@/test/recall'
import ko from '@/locales/ko.json'

/**
 * 후보 선택 — 「준비 중」 판정과 클릭 직전 재확인 (SPEC-FDH-112-web §2.8 · 케이스 17~23), 클릭이
 * 상태 알림을 내리지 않음(§5.1).
 *
 * 판정 원천은 회차 목록 응답의 `publishedCeiling`이다(LD-9). 목록은 모달의 폼이 이미 받아 캐시에
 * 두므로(`['episodes', lang, animeId]`), 결과를 받는 순간 그 캐시로 판정한다.
 */

afterEach(() => {
  stopRecording()
})

const acceptQueued: RecallReply = ({ body }) =>
  inProgress('queued', { seq: (body as { seq: number }).seq })

type Ceiling = { seasonNumber: number; episodeNumber: number } | null

/** 2시즌 × 12화 목록 — 상한만 바꿔 준다. `undefined`면 필드 자체를 뺀다(옛 서버). */
function episodeList(ceiling: Ceiling | undefined) {
  return {
    ...(ceiling === undefined ? {} : { publishedCeiling: ceiling }),
    seasons: [1, 2].map((seasonNumber) => ({
      seasonNumber,
      episodes: Array.from({ length: 12 }, (_, index) => ({
        episodeNumber: index + 1,
        title: null,
      })),
    })),
  }
}

function useEpisodeList(ceiling: Ceiling | undefined) {
  server.use(
    http.get('*/v1/anime/:animeId/episodes', () =>
      HttpResponse.json(episodeList(ceiling)),
    ),
  )
}

function candidate(label: string) {
  return screen.getByRole('button', { name: new RegExp(`^${label}`) })
}

const threeCandidates = [
  { seasonNumber: 1, episodeNumber: 3 },
  { seasonNumber: 1, episodeNumber: 7 },
  { seasonNumber: 2, episodeNumber: 1 },
]

async function receiveCandidates(
  candidates = threeCandidates,
  options: { waitForList?: boolean } = {},
) {
  mockPost(acceptQueued)
  mockGet(succeeded({ candidates }))
  const opened = await openRecallPanel()
  if (options.waitForList !== false) {
    // 폼이 목록을 받아 캐시에 둔 뒤라야 결과 수신 시 판정이 선다.
    await waitFor(() =>
      expect(
        opened.queryClient.getQueryData(['episodes', 'ko', 1]),
      ).toBeDefined(),
    )
  }
  await sendText(opened.user, '장면')
  await within(opened.panel).findByText(ko['recall.result.candidates'])
  return opened
}

describe('후보 선택 (§2.8)', () => {
  it('케이스 17 — Default 버튼을 누르고 다시 받은 목록으로 열 수 있으면 onSelect로 가이드 URL로 이동하고 진행도 요청은 0건이다', async () => {
    useEpisodeList({ seasonNumber: 2, episodeNumber: 12 })
    const requests = recordRequests()
    const { user, router } = await receiveCandidates()
    const listRequestsBefore = requests.filter((request) =>
      request.path.endsWith('/episodes'),
    ).length

    await user.click(candidate('시즌 1 · 7화'))

    await waitFor(() =>
      expect(router.state.location.pathname).toBe('/anime/1/guide/1/7'),
    )
    expect(screen.queryByRole('dialog')).toBeNull()
    // 클릭 직전 목록을 다시 받았다(§2.8 4).
    expect(
      requests.filter((request) => request.path.endsWith('/episodes')).length,
    ).toBe(listRequestsBefore + 1)
    expect(
      requests.filter((request) => request.path.includes('/progress')),
    ).toHaveLength(0)
  })

  it('케이스 18 — 상한 뒤 후보는 「가이드 준비 중」이고 누를 수 없으며 다른 후보는 누를 수 있다', async () => {
    useEpisodeList({ seasonNumber: 1, episodeNumber: 5 })

    await receiveCandidates()

    expect(candidate('시즌 1 · 3화')).toBeEnabled()
    expect(candidate('시즌 1 · 7화')).toBeDisabled()
    expect(candidate('시즌 1 · 7화')).toHaveTextContent(ko['recall.notReady'])
    // 시즌을 먼저 비교한다 — (2, 1)은 (1, 5)보다 뒤다.
    expect(candidate('시즌 2 · 1화')).toBeDisabled()
  })

  it('케이스 19 — 회차 목록에 없는 후보는 NotReady다', async () => {
    useEpisodeList({ seasonNumber: 2, episodeNumber: 12 })

    await receiveCandidates([
      { seasonNumber: 1, episodeNumber: 3 },
      { seasonNumber: 3, episodeNumber: 1 },
    ])

    expect(candidate('시즌 1 · 3화')).toBeEnabled()
    expect(candidate('시즌 3 · 1화')).toBeDisabled()
    expect(candidate('시즌 3 · 1화')).toHaveTextContent(ko['recall.notReady'])
  })

  it.each([
    ['null', null],
    ['필드 없음', undefined],
  ] as const)(
    '케이스 20 — publishedCeiling이 %s이면 모든 후보가 NotReady다',
    async (_label, ceiling) => {
      useEpisodeList(ceiling)

      await receiveCandidates()

      threeCandidates.forEach(({ seasonNumber, episodeNumber }) => {
        expect(
          candidate(`시즌 ${seasonNumber} · ${episodeNumber}화`),
        ).toBeDisabled()
      })
    },
  )

  it('케이스 21 — 클릭 때 받은 목록의 상한이 낮아졌으면 그 버튼만 NotReady가 되고 이동하지 않는다', async () => {
    useEpisodeList({ seasonNumber: 2, episodeNumber: 12 })
    const { user, router } = await receiveCandidates()
    useEpisodeList({ seasonNumber: 1, episodeNumber: 5 })

    await user.click(candidate('시즌 1 · 7화'))

    await waitFor(() =>
      expect(candidate('시즌 1 · 7화')).toHaveTextContent(
        ko['recall.notReady'],
      ),
    )
    expect(candidate('시즌 1 · 7화')).toBeDisabled()
    // 판정은 누른 버튼만 — 나머지는 다음 클릭 때 판정한다.
    expect(candidate('시즌 1 · 3화')).toBeEnabled()
    expect(candidate('시즌 2 · 1화')).toBeEnabled()
    expect(router.state.location.pathname).toBe('/anime')
    expect(screen.getByRole('dialog')).toBeInTheDocument()
  })

  it('케이스 22 — 클릭 때 목록 요청이 네트워크 오류면 이동하지 않고 서버 실패 알림(다시 보내기 없음), 버튼은 다시 누를 수 있다', async () => {
    useEpisodeList({ seasonNumber: 2, episodeNumber: 12 })
    const { user, router, panel } = await receiveCandidates()
    server.use(
      http.get('*/v1/anime/:animeId/episodes', () => HttpResponse.error(), {
        once: true,
      }),
    )

    await user.click(candidate('시즌 1 · 3화'))

    expect(
      await within(panel).findByText(ko['recall.notice.failed']),
    ).toBeInTheDocument()
    expect(
      within(panel).queryByRole('button', { name: ko['recall.resend'] }),
    ).toBeNull()
    expect(router.state.location.pathname).toBe('/anime')
    expect(candidate('시즌 1 · 3화')).toBeEnabled()

    // 다시 누르면(목록 복구) 이동한다.
    await user.click(candidate('시즌 1 · 3화'))
    await waitFor(() =>
      expect(router.state.location.pathname).toBe('/anime/1/guide/1/3'),
    )
  })

  it('케이스 23 — 목록 로딩 중에 succeeded가 오면 Default로 보이고 클릭 때 판정한다', async () => {
    let releaseList: () => void = () => {}
    const listGate = new Promise<void>((resolve) => {
      releaseList = resolve
    })
    let listCalls = 0
    server.use(
      http.get('*/v1/anime/:animeId/episodes', async () => {
        listCalls += 1
        // 폼의 첫 조회만 붙잡는다 — 클릭 때 다시 받는 목록은 곧바로 준다.
        if (listCalls === 1) await listGate
        return HttpResponse.json(
          episodeList({ seasonNumber: 1, episodeNumber: 5 }),
        )
      }),
    )

    const { user } = await receiveCandidates(threeCandidates, {
      waitForList: false,
    })

    // 상한 뒤 후보도 아직 판정 전이라 Default다.
    expect(candidate('시즌 1 · 7화')).toBeEnabled()
    await user.click(candidate('시즌 1 · 7화'))
    await waitFor(() => expect(candidate('시즌 1 · 7화')).toBeDisabled())
    expect(candidate('시즌 1 · 7화')).toHaveTextContent(ko['recall.notReady'])
    releaseList()
  })

  it('후보 클릭은 상태 알림을 내리지 않는다 — 서버 실패 뒤 직전 후보를 눌러 NotReady로 끝나면 알림과 [다시 보내기]가 그대로이고, 확인 중에는 [다시 보내기]만 잠긴다(§5.1 · §2.8 4·6)', async () => {
    useEpisodeList({ seasonNumber: 2, episodeNumber: 12 })
    const requests = recordRequests()
    const { user, panel } = await receiveCandidates()
    mockGet(failed('failed', 'recall-upstream-failed', { seq: 2 }))
    await sendText(user, '둘째 설명')
    await within(panel).findByText(ko['recall.notice.failed'])
    // 클릭 때 다시 받는 목록은 붙잡아 두고, 풀면 상한이 낮아진 목록을 준다.
    let releaseList: () => void = () => {}
    const listGate = new Promise<void>((resolve) => {
      releaseList = resolve
    })
    server.use(
      http.get('*/v1/anime/:animeId/episodes', async () => {
        await listGate
        return HttpResponse.json(
          episodeList({ seasonNumber: 1, episodeNumber: 5 }),
        )
      }),
    )

    // 서버 실패의 버튼은 직전 응답만 활성이다(§5.1).
    await user.click(candidate('시즌 1 · 7화'))

    expect(within(panel).getByText(ko['recall.notice.failed'])).toBeVisible()
    expect(
      within(panel).getByRole('button', { name: ko['recall.resend'] }),
    ).toBeDisabled()
    releaseList()
    await waitFor(() =>
      expect(candidate('시즌 1 · 7화')).toHaveTextContent(
        ko['recall.notReady'],
      ),
    )
    expect(within(panel).getByText(ko['recall.notice.failed'])).toBeVisible()
    const resend = within(panel).getByRole('button', {
      name: ko['recall.resend'],
    })
    expect(resend).toBeEnabled()
    expect(recallInput()).toHaveValue('둘째 설명')

    // 남은 [다시 보내기]는 같은 글을 그때의 nextSeq로 보낸다(§2.5 10).
    mockGet(succeeded({}, { seq: 3 }))
    await user.click(resend)
    await within(panel).findByText('입력 3 / 5')
    expect(
      recallRequests(requests, 'POST').map((request) => request.body),
    ).toEqual([
      expect.objectContaining({ seq: 1, text: '장면' }),
      expect.objectContaining({ seq: 2, text: '둘째 설명' }),
      expect.objectContaining({ seq: 3, text: '둘째 설명' }),
    ])
  })
})
