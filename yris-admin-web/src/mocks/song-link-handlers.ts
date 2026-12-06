import { HttpResponse, http } from 'msw'
import type { RequestHandler } from 'msw'
import type { PendingJudgment, SongRow, SongSlot } from '@/schemas/song-links'

/**
 * 삽입곡 링크 목 (SPEC-FDH-141-web §6 · 계약 정본은 SPEC-FDH-141-api §3).
 *
 * **목이 곧 계약 예시다** — 등록 실패 3사유·소화 대기(승인·수기)·확인 기한 지남·확인 실패·
 * removed·플랫폼 강등·미지 열거값·재수집 대기가 한 응답에 다 들어 있는 것은 그 값마다 화면이
 * 달라야 하기 때문이다. 응답 필드도 전부 채운다: 목과 실서버가 어긋나면 실제로 붙이는 시점에
 * 처음 드러난다.
 *
 * 쓰기는 목 안의 값을 실제로 고친다 — 재조회가 낙관적 업데이트를 대신하는 구조라, 목이 값을 안
 * 고치면 dev에서 그 구조가 검증되지 않는다.
 */

function problem(status: number, type: string, detail: string) {
  // `detail`은 진단용이다 — 단 contract-rejected의 계약 문면만은 화면이 그대로 그린다(SPEC §3).
  return HttpResponse.json({ type, title: type, status, detail }, { status })
}

const ANIME_ID = 23

/** 계약 SQL이 받는 회차 범위 형태 — 목은 이 미러로 `P0001` 거부를 흉내 낸다. */
const EPISODE_RANGE_SHAPE = /^\s*\d+\s*(-\s*\d*)?\s*(,\s*\d+\s*(-\s*\d*)?)*\s*$/

/** 서버 호스트 화이트리스트의 미러(ARCH §6 LD-5) — 화면 사전 검증과 같은 규칙이다. */
const ALLOWED_HOSTS: Record<string, string[]> = {
  youtube: ['youtube.com', 'www.youtube.com', 'youtu.be', 'www.youtu.be'],
  spotify: ['open.spotify.com', 'www.open.spotify.com'],
}

function emptySlot(): SongSlot {
  return { links: [], pending: null }
}

interface LinkOverrides {
  url?: string | null
  matchScore?: number | null
  status?: string
  verifyState?: string
  platformDegraded?: boolean
}

let linkSeq = 0

function link(platform: string, overrides: LinkOverrides = {}) {
  linkSeq += 1
  return {
    linkId: `00000000-0000-4000-8000-${String(linkSeq).padStart(12, '0')}`,
    platform,
    url:
      overrides.url !== undefined
        ? overrides.url
        : platform === 'youtube'
          ? 'https://www.youtube.com/watch?v=4Vk0LItAhwI'
          : 'https://open.spotify.com/track/12MSmLSGPWulxOPvYBy5Ss',
    matchScore: overrides.matchScore !== undefined ? overrides.matchScore : 7.5,
    status: overrides.status ?? 'candidate',
    lastVerifiedAt: '2026-08-30T17:35:45Z',
    verifyDueAt: '2026-09-20T17:35:45Z',
    verifyState: overrides.verifyState ?? 'ok',
    platformDegraded: overrides.platformDegraded ?? false,
  }
}

function song(
  title: string,
  kind: string,
  overrides: Partial<SongRow> = {},
): SongRow {
  return {
    animeId: ANIME_ID,
    title,
    kind,
    artist: '',
    startOrdinal: 1,
    endOrdinal: null,
    episodeRange: '1-',
    provenance: 'collected',
    issue: null,
    actorName: null,
    songKey: `${ANIME_ID}:music-releases:${title.toLowerCase().replace(/[^a-z0-9]+/g, '-')}`,
    slots: { youtube: emptySlot(), spotify: emptySlot() },
    ...overrides,
  }
}

/**
 * 서버가 확정하는 순서 그대로 낸다 — 등록 실패 항목 머리(곡명순) → 곡 통산 오름차순·곡명 동률.
 */
function createSongs(): SongRow[] {
  return [
    // ── 등록 실패 항목 3사유 — 자리 없이 사유만 싣는다(ARCH §4).
    song("Angel's Ladder", 'IN', {
      issue: 'music_kind_unknown',
      episodeRange: '4',
      startOrdinal: null,
      songKey: null,
      slots: null,
    }),
    song('Sailing Day', 'ED', {
      issue: 'music_range_unparsed',
      episodeRange: '第1話～第47話',
      startOrdinal: null,
      songKey: null,
      slots: null,
    }),
    song('Utae! Jingle Bell', 'insert', {
      issue: 'music_range_off_axis',
      episodeRange: '9999',
      startOrdinal: null,
      songKey: null,
      slots: null,
    }),

    // ── 곡 — 통산 오름차순, 동률(1)은 곡명순.
    song('Memories', 'ED', {
      artist: 'Maki Otsuki',
      startOrdinal: 1,
      endOrdinal: 30,
      episodeRange: '1-30',
      slots: {
        // 후보만 있는 자리 — 사용 중이 아니라 「링크 없음·후보 n」이고, due 행이 기한 지남을 켠다.
        youtube: {
          links: [
            link('youtube', { matchScore: 7.5, verifyState: 'due' }),
            link('youtube', { matchScore: 4.0 }),
          ],
          pending: null,
        },
        spotify: emptySlot(),
      },
    }),
    song('We Are!', 'OP', {
      artist: 'Hiroshi Kitadani',
      startOrdinal: 1,
      endOrdinal: 1000,
      episodeRange: '1-47, 1000',
      slots: {
        // 사용 중 + 후보·반려·수기 대기 혼재 — 펼침이 후보만 그리는지(SD-4)의 재료다.
        youtube: {
          links: [
            link('youtube', { status: 'approved' }),
            link('youtube', { matchScore: 6.2 }),
            link('youtube', { status: 'rejected', matchScore: 3.1 }),
            link('youtube', {
              status: 'manual_pending',
              url: null,
              matchScore: null,
            }),
          ],
          pending: null,
        },
        // 점수 동률 2건 — 서버가 linkId로 끊은 순서를 화면이 다시 세우지 않는다.
        spotify: {
          links: [
            link('spotify', { matchScore: 4.5 }),
            link('spotify', { matchScore: 4.5 }),
          ],
          pending: null,
        },
      },
    }),
    song('Believe', 'OP', {
      artist: 'Folder5',
      startOrdinal: 48,
      endOrdinal: 115,
      episodeRange: '48-115',
      slots: {
        // 소화 대기 두 형태 — 승인 적재와 수기 신규 적재.
        youtube: {
          links: [link('youtube', { matchScore: 8.1 })],
          pending: { commandType: 'song_link_confirm', url: null },
        },
        spotify: {
          links: [],
          pending: {
            commandType: 'song_link_confirm',
            url: 'https://open.spotify.com/track/manual123',
          },
        },
      },
    }),
    song("Bink's Sake", 'insert', {
      artist: 'Straw Hat Pirates',
      provenance: 'manual',
      actorName: '김민우',
      startOrdinal: 380,
      endOrdinal: 380,
      episodeRange: '380',
      // 사람 입력 + 링크 0건 = 재수집 대기(ARCH §7) — 재승인·재입력으로 오판하지 않게 한다.
    }),
    song('Moonlight Serenade', 'character-song', {
      // 미지 종류값 — 계약에 값이 늘어도 목록이 무너지지 않아야 한다(ARCH §5).
      artist: 'Brook',
      startOrdinal: 500,
      endOrdinal: null,
      episodeRange: '500-',
      slots: {
        youtube: {
          links: [link('youtube', { status: 'removed', url: null })],
          pending: null,
        },
        spotify: {
          links: [
            link('spotify', {
              verifyState: 'failed',
              platformDegraded: true,
            }),
          ],
          pending: null,
        },
      },
    }),
  ]
}

const states = new Map<string, SongRow[]>()

function stateOf(animeId: string): SongRow[] {
  const found = states.get(animeId)
  if (found) return found
  const created = createSongs()
  states.set(animeId, created)
  return created
}

/** 테스트 간 격리 — 쓰기가 목 상태를 실제로 고치므로 파일마다 초기 상태에서 시작해야 한다. */
export function resetSongLinkMocks(): void {
  states.clear()
}

function slotOf(
  items: SongRow[],
  songKey: string,
  platform: string,
): SongSlot | null {
  const row = items.find((item) => item.songKey === songKey)
  if (!row?.slots) return null
  if (platform === 'youtube') return row.slots.youtube
  if (platform === 'spotify') return row.slots.spotify
  return null
}

function findLinkSlot(items: SongRow[], linkId: string) {
  for (const item of items) {
    if (!item.slots) continue
    for (const slot of [item.slots.youtube, item.slots.spotify]) {
      if (slot.links.some((row) => row.linkId === linkId)) return slot
    }
  }
  return null
}

function enqueueJudgment(slot: SongSlot | null, pending: PendingJudgment) {
  if (!slot) {
    return problem(404, 'not-found', 'song link does not exist')
  }
  if (slot.pending) {
    return problem(
      409,
      'judgment-pending',
      'slot already has an open judgment command',
    )
  }
  slot.pending = pending
  return new HttpResponse(null, { status: 200 })
}

function hostOf(url: string): string | null {
  try {
    return new URL(url).host.toLowerCase()
  } catch {
    return null
  }
}

export const songLinkHandlers: RequestHandler[] = [
  http.get('*/v1/anime/:animeId/songs', ({ params }) =>
    HttpResponse.json({ items: stateOf(String(params.animeId)) }),
  ),

  http.put('*/v1/anime/:animeId/songs', async ({ params, request }) => {
    const items = stateOf(String(params.animeId))
    const body = (await request.json()) as {
      title?: unknown
      artist?: unknown
      kind?: unknown
      episodeRange?: unknown
    }
    const title = typeof body.title === 'string' ? body.title.trim() : ''
    const artist = typeof body.artist === 'string' ? body.artist.trim() : ''
    const kind = typeof body.kind === 'string' ? body.kind : ''
    const episodeRange =
      typeof body.episodeRange === 'string' ? body.episodeRange.trim() : ''

    if (title === '' || episodeRange === '') {
      return problem(400, 'invalid-request', 'title and episodeRange required')
    }
    if (!['OP', 'ED', 'insert'].includes(kind)) {
      return problem(400, 'invalid-request', 'kind must be OP, ED or insert')
    }
    // 계약 SQL의 형태 거부 미러 — 이 문면이 화면의 입력칸 자리에 그대로 실린다(ARCH §6 LD-4).
    if (!EPISODE_RANGE_SHAPE.test(episodeRange)) {
      return problem(
        409,
        'contract-rejected',
        `회차 범위 해석 불가: ${episodeRange}(형태 = N · N-M · N- · 쉼표 다구간)`,
      )
    }

    const segments = episodeRange.split(',').map((segment) => segment.trim())
    const starts = segments.map((segment) => Number(segment.split('-')[0]))
    const open = segments.some((segment) => /-\s*$/.test(segment))
    const ends = segments
      .map((segment) => segment.split('-'))
      .map((parts) => Number(parts[1] ?? parts[0]))

    // (작품, 곡명) upsert — 실패 항목 수정·교정·직접 등록이 같은 호출이다.
    const issueIndex = items.findIndex(
      (item) => item.issue !== null && item.title === title,
    )
    if (issueIndex >= 0) items.splice(issueIndex, 1)

    const existing = items.find(
      (item) => item.issue === null && item.title === title,
    )
    const registered = {
      kind,
      artist,
      episodeRange,
      startOrdinal: Math.min(...starts),
      endOrdinal: open ? null : Math.max(...ends),
      provenance: 'manual',
      actorName: '김민우',
    }
    if (existing) {
      Object.assign(existing, registered)
    } else {
      items.push(song(title, kind, registered))
    }
    return new HttpResponse(null, { status: 200 })
  }),

  http.post('*/v1/anime/:animeId/songs/links/:linkId/approve', ({ params }) =>
    enqueueJudgment(
      findLinkSlot(stateOf(String(params.animeId)), String(params.linkId)),
      { commandType: 'song_link_confirm', url: null },
    ),
  ),

  http.post('*/v1/anime/:animeId/songs/links/:linkId/reject', ({ params }) =>
    enqueueJudgment(
      findLinkSlot(stateOf(String(params.animeId)), String(params.linkId)),
      { commandType: 'song_link_reject', url: null },
    ),
  ),

  http.put(
    '*/v1/anime/:animeId/songs/:songKey/links/:platform',
    async ({ params, request }) => {
      const platform = String(params.platform)
      const body = (await request.json()) as { url?: unknown }
      const url = typeof body.url === 'string' ? body.url.trim() : ''
      const host = url === '' ? null : hostOf(url)
      if (!host || !(ALLOWED_HOSTS[platform] ?? []).includes(host)) {
        return problem(400, 'invalid-request', 'url host is not allowed')
      }

      return enqueueJudgment(
        slotOf(
          stateOf(String(params.animeId)),
          String(params.songKey),
          platform,
        ),
        { commandType: 'song_link_confirm', url },
      )
    },
  ),

  // 재확인 기록 — 즉시 반영(FR-12, 계약 0163). 기한이 재설정돼 due·failed 표시가 사라진다.
  http.post(
    '*/v1/anime/:animeId/songs/links/:linkId/verification',
    ({ params }) => {
      const linkId = String(params.linkId)
      for (const item of stateOf(String(params.animeId))) {
        if (!item.slots) continue
        for (const slot of [item.slots.youtube, item.slots.spotify]) {
          const row = slot.links.find((entry) => entry.linkId === linkId)
          if (row) {
            row.verifyState = 'ok'
            row.lastVerifiedAt = new Date().toISOString()
            row.verifyDueAt = new Date(
              Date.now() + 21 * 24 * 60 * 60 * 1000,
            ).toISOString()
            return new HttpResponse(null, { status: 200 })
          }
        }
      }
      return problem(404, 'not-found', 'song link does not exist')
    },
  ),

  http.delete(
    '*/v1/anime/:animeId/songs/:songKey/links/:platform/commands',
    ({ params }) => {
      const slot = slotOf(
        stateOf(String(params.animeId)),
        String(params.songKey),
        String(params.platform),
      )
      if (!slot) {
        return problem(404, 'not-found', 'song slot does not exist')
      }
      if (!slot.pending) {
        return problem(
          409,
          'command-consumed',
          'the command was consumed by a job',
        )
      }
      slot.pending = null
      return new HttpResponse(null, { status: 200 })
    },
  ),
]
