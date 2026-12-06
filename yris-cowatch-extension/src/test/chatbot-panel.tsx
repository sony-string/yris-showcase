import { act, render, screen } from '@testing-library/react'
import { http, HttpResponse } from 'msw'
import { BlockStoreProvider } from '@/components/chat/BlockStoreProvider'
import { PanelBody } from '@/components/PanelBody'
import { startRoomModule } from '@/lib/room/room-state'
import { server } from '@/mocks/server'
import { RealtimeProvider } from '@/realtime/react'
import type { Account } from '@/schemas/account'
import type { CowatchTitleEpisodes, EpisodeList } from '@/schemas/chatbot'
import { useOpenRoomsStore } from '@/stores/open-rooms-store'
import { makeView } from '@/sync/bar/test-views'
import { useSyncViewStore } from '@/sync/engine/sync-view-store'
import { serveAccessToken } from '@/sync/engine/test-ports'
import { createFakeRealtime } from '@/test/fake-realtime'
import { writeAccount } from '@/test/render-panel'
import { R, enter, snapshotOf } from '@/test/room-testbed'

/**
 * 챗봇 탭 C 케이스 공용(SPEC-ext-chatbot-tab §4) — P01(`PanelBody`)을 가짜 실시간 연결로 띄우고, 요청은
 * 진짜 `apiFetch`로 내 MSW가 받는다. 계정은 U3(방 R의 나)이다.
 *
 * 방 R의 작품은 같이보기 작품 17 · 가이드 작품 9(「진격의 거인」)다. 같이보기 시즌 2의 1 · 5 · 6 · 7화가
 * 가이드 회차 5127 · 5131 · 5132 · 5133에 이어져 있고, 가이드는 시즌 2의 5 · 6화만 공개돼 있다.
 * 방은 5화를 보고 있다.
 */

export const ANIME_ID = 9

/** 같이보기 회차 ID — 방 R의 시작 회차 4127이 시즌 2 · 1화다(`room-testbed`). */
export const EP1 = { cowatchEpisodeId: 4127, season: 2, episode: 1 }
export const EP5 = { cowatchEpisodeId: 4131, season: 2, episode: 5 }
export const EP6 = { cowatchEpisodeId: 4132, season: 2, episode: 6 }

export const TITLE: CowatchTitleEpisodes = {
  seasons: [
    {
      number: 2,
      episodes: [
        { cowatchEpisodeId: 4127, number: 1, episodeId: 5127 },
        { cowatchEpisodeId: 4131, number: 5, episodeId: 5131 },
        { cowatchEpisodeId: 4132, number: 6, episodeId: 5132 },
        { cowatchEpisodeId: 4133, number: 7, episodeId: 5133 },
      ],
    },
  ],
}

export const GUIDE: EpisodeList = {
  seasons: [
    {
      seasonNumber: 2,
      episodes: [
        { episodeNumber: 5, title: null, episodeId: 5131 },
        { episodeNumber: 6, title: null, episodeId: 5132 },
      ],
    },
  ],
  publishedCeiling: { seasonNumber: 2, episodeNumber: 6 },
}

type Reply = () => Response | Promise<Response>

interface RoomOptions {
  /** 방 스냅샷에 덮어쓸 칸(계약 4-1). */
  snapshot?: Record<string, unknown>
  /** 싱크 화면 모델의 방 회차 — 기본은 5화. `null`이면 전체 상태를 아직 받지 못한 것이다. */
  episode?: typeof EP5 | null
  /** 같이보기 작품 조회의 답 — 기본은 `TITLE`. */
  title?: Reply
  /** 가이드 회차 목록의 답 — 기본은 `GUIDE`. */
  guide?: Reply
  /** 계정 — 기본은 회원 U3. 비회원은 `guest('U3')`. */
  account?: Account
}

const viewOf = (episode: typeof EP5 | null) =>
  makeView({ room: episode === null ? null : { episode } })

/** 싱크 화면 모델의 방 회차를 바꾼다(엔진이 전체 상태를 받은 것처럼). `null`이면 방 칸을 비운다. */
export function watchEpisode(episode: typeof EP5 | null): void {
  act(() => useSyncViewStore.setState({ view: viewOf(episode) }))
}

/**
 * 방 R을 열어 P01을 띄운다. 판정이 부른 조회 수(`gets`)와 가짜 연결을 돌려준다. 채팅이 패널에서 읽는
 * 셋(최근 메시지 · 차단 목록 · 클린챗 설정)은 빈 값으로 답한다.
 */
export async function mountRoom({
  snapshot = {},
  episode = EP5,
  title = () => HttpResponse.json(TITLE),
  guide = () => HttpResponse.json(GUIDE),
  account,
}: RoomOptions = {}) {
  const gets = { title: 0, guide: 0 }
  await serveAccessToken()
  if (account) await writeAccount(account)
  server.use(
    http.get('*/v1/rooms/:roomId/messages', () =>
      HttpResponse.json({ messages: [] }),
    ),
    http.get('*/v1/blocked-users', () => HttpResponse.json({ userIds: [] })),
    http.get('*/v1/chat/settings/cleanbot', () =>
      HttpResponse.json({ enabled: true }),
    ),
    http.get('*/v1/cowatch/titles/:cowatchTitleId', () => {
      gets.title += 1
      return title()
    }),
    http.get('*/v1/anime/:animeId/episodes', () => {
      gets.guide += 1
      return guide()
    }),
  )
  useSyncViewStore.setState({ view: viewOf(episode) })
  useOpenRoomsStore.getState().markPicked()
  enter(R, snapshotOf(R, snapshot))
  const fake = createFakeRealtime()
  startRoomModule(fake.connection)
  render(
    <RealtimeProvider connection={fake.connection}>
      <BlockStoreProvider>
        <PanelBody />
      </BlockStoreProvider>
    </RealtimeProvider>,
  )
  act(() => fake.setRoom(R, 'ready'))
  // 차단 목록을 받아 채팅 목록이 그려질 때까지.
  await screen.findByRole('log')
  return { fake, gets }
}

export const chatTab = () => screen.getByRole('tab', { name: '채팅' })
export const chatbotTab = () => screen.getByRole('tab', { name: '챗봇' })
/** 챗봇 본문 자리 — 「챗봇」 탭을 연 적이 없으면 없다. */
export const chatbotBody = () =>
  document.querySelector<HTMLElement>('[data-chatbot-body]')
/** 챗봇 입력창. 같이보기 채팅 입력창의 이름은 「메시지 보내기」다. */
export const question = () =>
  screen.getByRole<HTMLTextAreaElement>('textbox', { name: '질문' })
