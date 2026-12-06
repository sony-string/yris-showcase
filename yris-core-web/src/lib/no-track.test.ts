import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { screen, waitFor, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { http, HttpResponse } from 'msw'
import { server } from '@/mocks/server'
import { guideAnime, setMockSignedIn } from '@/mocks/handlers'
import { MOCK_ROOM_R1_ID } from '@/mocks/cowatch-rooms'
import { fetchGuide } from '@/api/guide'
import { sendChatMessage } from '@/api/chat'
import {
  DEFAULT_LOBBY_SORT,
  fetchLobbyRooms,
  joinRoom,
} from '@/api/cowatch-rooms'
import { refreshSession } from '@/lib/api-client'
import { CONSENT_DENIED_REGIONS } from '@/lib/gtm'
import { NO_TRACK_TIME_ZONES, noTrackHeaders } from '@/lib/no-track'
import { rememberVisitorId } from '@/lib/visitor-id'
import { renderApp } from '@/test/test-utils'
import { useAuthStore } from '@/stores/auth-store'
import ko from '@/locales/ko.json'

/**
 * 기록 거부 표시 — 브라우저 시간대가 유럽 경제 지역·영국·스위스면 공용 호출 함수가 보내는 모든 요청에
 * `X-Yris-No-Track: 1`을 싣는다. 시간대는 `resolvedOptions`를 바꿔 정한다.
 */

const A = '6f1c2a3b-4d5e-4f60-8a7b-9c0d1e2f3a4b'

interface Sent {
  method: string
  path: string
  noTrack: string | null
  entry: string | null
  visitorId: string | null
}

const sent: Sent[] = []

beforeEach(() => {
  sent.length = 0
  server.events.on('request:start', ({ request }) => {
    sent.push({
      method: request.method,
      path: new URL(request.url).pathname,
      noTrack: request.headers.get('X-Yris-No-Track'),
      entry: request.headers.get('X-Yris-Entry'),
      visitorId: request.headers.get('X-Yris-Visitor-Id'),
    })
  })
})

afterEach(() => {
  server.events.removeAllListeners('request:start')
  vi.restoreAllMocks()
})

const realResolvedOptions = Intl.DateTimeFormat.prototype.resolvedOptions

function givenTimeZone(timeZone: string | undefined) {
  vi.spyOn(Intl.DateTimeFormat.prototype, 'resolvedOptions').mockImplementation(
    function (this: Intl.DateTimeFormat) {
      return {
        ...realResolvedOptions.call(this),
        timeZone,
      } as Intl.ResolvedDateTimeFormatOptions
    },
  )
}

function sentTo(method: string, path: string): Sent[] {
  return sent.filter((entry) => entry.method === method && entry.path === path)
}

describe('유럽 시간대 브라우저는 기록 거부를 표시한다', () => {
  it('유럽 시간대는 모든 서버 요청에 거부 표시를 싣는다', async () => {
    givenTimeZone('Europe/Paris')
    setMockSignedIn(true)
    useAuthStore.getState().setAccessToken('test-access-token')
    server.use(
      http.post(
        '*/v1/chat/newChat/:animeId/send',
        () =>
          new HttpResponse('', {
            headers: { 'Content-Type': 'application/x-ndjson' },
          }),
      ),
    )

    await fetchGuide('ko', guideAnime.animeId, 1, 3)
    await sendChatMessage(
      { animeId: guideAnime.animeId },
      {
        question: '질문',
        lang: 'ko',
        basis: { season: 1, episode: 3, kind: 'view' },
        requestId: 'f2a1c3d4-5b6e-4f70-8a9b-0c1d2e3f4a5b',
      },
      new AbortController().signal,
    )
    await fetchLobbyRooms({ sort: DEFAULT_LOBBY_SORT }, null)
    await refreshSession()

    const targets = [
      ...sentTo('GET', `/v1/anime/${guideAnime.animeId}/guide`),
      ...sentTo('POST', `/v1/chat/newChat/${guideAnime.animeId}/send`),
      ...sentTo('GET', '/v1/visitors/rooms'),
      ...sentTo('POST', '/auth/refresh'),
    ]
    expect(targets).toHaveLength(4)
    for (const entry of targets) expect(entry.noTrack).toBe('1')
  })

  it.each(['Asia/Seoul', 'America/New_York'])(
    '그 밖 시간대는 싣지 않는다 — %s',
    async (timeZone) => {
      givenTimeZone(timeZone)

      await fetchGuide('ko', guideAnime.animeId, 1, 3)

      const guide = sentTo('GET', `/v1/anime/${guideAnime.animeId}/guide`)
      expect(guide).toHaveLength(1)
      expect(guide[0]?.noTrack).toBeNull()
    },
  )

  it.each(['Europe/Belfast', 'Atlantic/Canary', 'Asia/Famagusta'])(
    '별칭·부속 지역 시간대도 잡는다 — %s',
    (timeZone) => {
      givenTimeZone(timeZone)

      expect(noTrackHeaders()).toStrictEqual({ 'X-Yris-No-Track': '1' })
    },
  )

  describe('시간대 읽기 실패는 헤더만 뺀다', () => {
    it('resolvedOptions가 예외', async () => {
      vi.spyOn(
        Intl.DateTimeFormat.prototype,
        'resolvedOptions',
      ).mockImplementation(() => {
        throw new Error('시간대를 읽을 수 없다')
      })

      await expect(
        fetchGuide('ko', guideAnime.animeId, 1, 3),
      ).resolves.toBeDefined()

      const guide = sentTo('GET', `/v1/anime/${guideAnime.animeId}/guide`)
      expect(guide).toHaveLength(1)
      expect(guide[0]?.noTrack).toBeNull()
    })

    it('timeZone이 undefined', async () => {
      givenTimeZone(undefined)

      await expect(
        fetchGuide('ko', guideAnime.animeId, 1, 3),
      ).resolves.toBeDefined()

      expect(
        sentTo('GET', `/v1/anime/${guideAnime.animeId}/guide`)[0]?.noTrack,
      ).toBeNull()
    })
  })

  it('시간대 표가 GA 거부 나라를 모두 덮는다', () => {
    const countries = Object.keys(NO_TRACK_TIME_ZONES)

    expect(new Set(countries)).toStrictEqual(new Set(CONSENT_DENIED_REGIONS))
    expect(countries).toHaveLength(32)
    for (const zones of Object.values(NO_TRACK_TIME_ZONES)) {
      expect(zones.length).toBeGreaterThanOrEqual(1)
    }
  })

  it('거부 표시가 다른 헤더를 바꾸지 않는다', async () => {
    givenTimeZone('Europe/Paris')
    rememberVisitorId(A)
    useAuthStore.getState().clear()
    server.use(
      http.get('*/v1/anime', () =>
        HttpResponse.json({
          items: [
            {
              animeId: guideAnime.animeId,
              title: '장송의 프리렌',
              coverAssetUrl: null,
              genreCode: null,
              totalEpisodes: null,
              recentView: null,
              hasViewableGuide: true,
            },
          ],
        }),
      ),
    )
    const { router } = await renderApp({ initialPath: '/anime' })
    const user = userEvent.setup()
    const trigger = await screen.findByRole('button', {
      name: ko['anime.card.viewGuide'],
    })
    await waitFor(() => expect(trigger).toBeEnabled())
    await user.click(trigger)
    const dialog = await screen.findByRole('dialog')
    await within(dialog).findByLabelText(ko['episodeDialog.episodeLabel'])
    await user.click(
      within(dialog).getByRole('button', { name: ko['episodeDialog.confirm'] }),
    )
    await waitFor(() =>
      expect(router.state.location.pathname).toBe(
        `/anime/${guideAnime.animeId}/guide/1/1`,
      ),
    )
    setMockSignedIn(true)
    useAuthStore.getState().setAccessToken('test-access-token')
    await joinRoom(MOCK_ROOM_R1_ID)

    const guide = sentTo('GET', `/v1/anime/${guideAnime.animeId}/guide`)
    const join = sentTo('POST', `/v1/rooms/${MOCK_ROOM_R1_ID}/join`)
    expect(guide).toHaveLength(1)
    expect(guide[0]).toMatchObject({ noTrack: '1', entry: 'picker_list' })
    expect(join).toHaveLength(1)
    expect(join[0]).toMatchObject({ noTrack: '1', visitorId: A })
  })
})
