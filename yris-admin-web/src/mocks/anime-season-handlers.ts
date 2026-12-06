import { HttpResponse, http } from 'msw'
import type { RequestHandler } from 'msw'
import type { AnimeSeason } from '@/schemas/anime-seasons'

/**
 * 시즌 표시 번호 목 (SPEC-FDH-371-admin-web §5 · 계약 정본은 ARCH-FDH-371 §5).
 *
 * 작품마다 무직전생 꼴의 두 시즌을 둔다 — S1 통산 1~23(시작 1), S2 통산 24~26(시작 0). 기본값과
 * 바꾼 값이 한 응답에 함께 있어야 「(기본)」 표시와 0화 표기를 dev에서 둘 다 본다. 저장은 목 값을
 * 실제로 고친다 — 재조회가 병기를 바꾸는 구조를 dev에서 확인하려면 그래야 한다.
 */

interface SeasonState {
  seasonNumber: number
  displayStartNumber: number
  absoluteNumbers: number[]
}

function range(from: number, to: number) {
  return Array.from({ length: to - from + 1 }, (_, index) => from + index)
}

function createState(): SeasonState[] {
  return [
    { seasonNumber: 1, displayStartNumber: 1, absoluteNumbers: range(1, 23) },
    { seasonNumber: 2, displayStartNumber: 0, absoluteNumbers: range(24, 26) },
  ]
}

const states = new Map<string, SeasonState[]>()

function stateOf(animeId: string): SeasonState[] {
  const found = states.get(animeId)
  if (found) return found
  const created = createState()
  states.set(animeId, created)
  return created
}

/** 테스트가 목 상태를 되돌린다 — 저장이 값을 고치므로 케이스 사이에 새는 것을 막는다. */
export function resetAnimeSeasonMocks(): void {
  states.clear()
}

/** 표시 번호 식은 서버 SQL과 같다 — 시즌 안 번호 − 1 + 시작 번호(ARCH §4). */
function toSeasonRow(season: SeasonState): AnimeSeason {
  return {
    seasonNumber: season.seasonNumber,
    displayStartNumber: season.displayStartNumber,
    episodes: season.absoluteNumbers.map((absoluteNumber, index) => ({
      absoluteNumber,
      episodeNumber: index + 1,
      displayEpisodeNumber: index + season.displayStartNumber,
    })),
  }
}

function problem(status: number, type: string, detail: string) {
  return HttpResponse.json({ type, title: type, status, detail }, { status })
}

export const animeSeasonHandlers: RequestHandler[] = [
  http.get('*/v1/anime/:animeId/seasons', ({ params }) =>
    HttpResponse.json({
      seasons: stateOf(String(params.animeId)).map(toSeasonRow),
    }),
  ),

  http.put(
    '*/v1/anime/:animeId/seasons/:seasonNumber/display-start',
    async ({ params, request }) => {
      const body: unknown = await request.json().catch(() => null)
      const value =
        typeof body === 'object' && body !== null
          ? (body as Record<string, unknown>).displayStartNumber
          : undefined
      if (typeof value !== 'number' || !Number.isInteger(value) || value < 0) {
        return problem(400, 'invalid-request', 'displayStartNumber is invalid')
      }
      const season = stateOf(String(params.animeId)).find(
        (row) => row.seasonNumber === Number(params.seasonNumber),
      )
      if (!season) {
        return problem(404, 'season-not-found', 'season is not loaded')
      }
      season.displayStartNumber = value
      return HttpResponse.json(toSeasonRow(season))
    },
  ),
]
