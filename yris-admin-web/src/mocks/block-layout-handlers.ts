import { HttpResponse, http } from 'msw'
import type { RequestHandler } from 'msw'
import { BLOCK_TYPES } from '@/schemas/block-layout'
import type { AdminEpisodeRow, BlockType } from '@/schemas/block-layout'
import {
  isPublishMockMissingAnime,
  mockEpisodeId,
  publishMockDefaultStatus,
  publishMockRoster,
} from './publish-handlers'

/**
 * 블록 노출 설정 목 (SPEC-FDH-145-admin-web §3.2 · 계약 정본은 ARCH-FDH-145 §5.1).
 *
 * **목이 곧 계약 예시다** — 어드민 API가 서기 전까지 이 화면을 세우는 대역이고, 어긋나면 화면이
 * 실서버에서 처음 깨진다. 그래서 목도 서버와 같은 규율을 지킨다: 조회는 언제나 10행, 반영은
 * 전량 교체, 회차 층은 «행의 존재»가 상속 여부를 가른다.
 */

/** 아직 만들어지지 않은 두 종 — 체크 잠금과 409 거절을 dev에서 그대로 볼 수 있어야 한다. */
const UNGENERATED: BlockType[] = ['deduction-board', 'ability-table']

const TOTAL_EPISODES = 1000
const SEASON_COUNT = 4
const EPISODES_PER_SEASON = TOTAL_EPISODES / SEASON_COUNT

interface MockLayer {
  blockTypes: BlockType[]
  publishedAt: string
}

/** 작품 층. 작품 하나만 든다 — 목의 목적은 조합이 아니라 계약 형태다. */
const animeLayers = new Map<number, MockLayer>()

/** 회차 층. **키가 있다는 것 자체가 「상속 아님」이다** — 항목이 0개여도 그렇다. */
const episodeLayers = new Map<number, MockLayer>()

function nowIso(): string {
  return new Date().toISOString()
}

/** dev 첫 진입에서 「이미 반영된 작품」을 보려면 하나는 채워져 있어야 한다. */
function seed() {
  animeLayers.set(23, {
    blockTypes: ['episode-summary', 'character-graph', 'timeline'],
    publishedAt: '2026-08-14T02:11:00.000Z',
  })
}
seed()

/** 테스트가 상태를 되돌린다 — 목 상태가 클래스를 넘어 새면 순서 의존이 생긴다. */
export function resetBlockLayoutMocks() {
  animeLayers.clear()
  episodeLayers.clear()
  seed()
}

function blocksOf(layer: MockLayer | undefined) {
  return BLOCK_TYPES.map((blockType) => {
    const index = layer?.blockTypes.indexOf(blockType) ?? -1
    return {
      blockType,
      generated: !UNGENERATED.includes(blockType),
      selected: index >= 0,
      displayOrder: index >= 0 ? index + 1 : null,
    }
  })
}

function problemResponse(
  status: number,
  type: string,
  detail: string,
  extra: Record<string, unknown> = {},
) {
  return HttpResponse.json(
    { type, title: type, status, detail, ...extra },
    { status },
  )
}

interface PublishBody {
  items?: { blockType: BlockType; displayOrder: number }[]
}

/** 서버의 검증 순서를 그대로 흉내 낸다 — 어휘·자리 번호가 먼저이고 생성 여부가 그 뒤다. */
function validate(body: PublishBody) {
  const items = body.items
  if (!Array.isArray(items)) {
    return problemResponse(400, 'invalid-request', 'items is required')
  }
  const orders = items.map((item) => item.displayOrder).sort((a, b) => a - b)
  const contiguous = orders.every((order, index) => order === index + 1)
  if (!contiguous) {
    return problemResponse(
      400,
      'invalid-request',
      'displayOrder must run 1..n without gaps',
    )
  }
  const ungenerated = items
    .map((item) => item.blockType)
    .filter((blockType) => UNGENERATED.includes(blockType))
  if (ungenerated.length > 0) {
    return problemResponse(
      409,
      'block-not-generated',
      `blocks not generated yet: ${ungenerated.join(', ')}`,
      { blockTypes: ungenerated },
    )
  }
  return null
}

function orderedBlockTypes(body: PublishBody): BlockType[] {
  return [...(body.items ?? [])]
    .sort((a, b) => a.displayOrder - b.displayOrder)
    .map((item) => item.blockType)
}

/**
 * 회차 한 줄.
 *
 * ⚠ **`publishStatus`는 작품 게시 슬라이스(FDH-146)가 더한 1필드다** — 같은 경로 핸들러를 새로
 * 만들면 `handlers.ts`의 배열 순서상 앞선 것만 살아 둘 중 하나가 조용히 죽는다. 그래서 가산으로
 * 두고, 회차 명부(회차 수·가려진 회차)도 그쪽 목이 쥔 작품이면 그쪽 값을 따른다
 * (SPEC-FDH-146-publish-web §6.4). 기존 6필드는 이름도 형태도 그대로다.
 */
function episodeRow(
  animeId: number,
  absoluteNumber: number,
  publishStatus: string,
): AdminEpisodeRow & { publishStatus: string } {
  const seasonNumber = Math.ceil(absoluteNumber / EPISODES_PER_SEASON)
  /*
   * ⚠ **인코딩은 작품을 가리지 않는다** — 조건부로 걸면 목록이 준 식별자를 회차 토글이 못
   * 읽는다(명부 밖 작품에서 전부 404). 인코딩 함수도 게시 목과 **한 개를 공유**한다.
   */
  const episodeId = mockEpisodeId(animeId, absoluteNumber)
  return {
    episodeId,
    absoluteNumber,
    seasonNumber,
    episodeNumber: absoluteNumber - (seasonNumber - 1) * EPISODES_PER_SEASON,
    // 제목은 드문드문 있다 — 없는 회차가 정상이라는 것이 화면에 드러나야 한다.
    title: absoluteNumber % 10 === 2 ? `${absoluteNumber}화 제목` : null,
    /*
     * 회차 층 맵의 키와 **같은 값**으로 찾는다 — 저장·조회·삭제가 전부 `episodeId`를 쓰는데
     * (아래 176·194·206) 여기만 통산 번호로 찾으면 반영해 둔 예외가 목록에서 사라진다.
     */
    overridden: episodeLayers.has(episodeId),
    publishStatus,
  }
}

export const blockLayoutHandlers: RequestHandler[] = [
  http.get('*/v1/anime/:animeId/block-layout', ({ params }) => {
    const layer = animeLayers.get(Number(params.animeId))
    return HttpResponse.json({
      publishedAt: layer?.publishedAt ?? null,
      blocks: blocksOf(layer),
    })
  }),

  http.post(
    '*/v1/anime/:animeId/block-layout/publish',
    async ({ params, request }) => {
      const body = (await request.json()) as PublishBody
      const rejected = validate(body)
      if (rejected) return rejected

      const blockTypes = orderedBlockTypes(body)
      animeLayers.set(Number(params.animeId), {
        blockTypes,
        publishedAt: nowIso(),
      })
      return HttpResponse.json({ appliedBlockCount: blockTypes.length })
    },
  ),

  http.get(
    '*/v1/anime/:animeId/episodes/:episodeId/block-layout',
    ({ params }) => {
      const episodeLayer = episodeLayers.get(Number(params.episodeId))
      const layer = episodeLayer ?? animeLayers.get(Number(params.animeId))
      return HttpResponse.json({
        inherited: episodeLayer === undefined,
        publishedAt: layer?.publishedAt ?? null,
        blocks: blocksOf(layer),
      })
    },
  ),

  http.post(
    '*/v1/anime/:animeId/episodes/:episodeId/block-layout/publish',
    async ({ params, request }) => {
      const body = (await request.json()) as PublishBody
      const rejected = validate(body)
      if (rejected) return rejected

      const blockTypes = orderedBlockTypes(body)
      episodeLayers.set(Number(params.episodeId), {
        blockTypes,
        publishedAt: nowIso(),
      })
      return HttpResponse.json({ appliedBlockCount: blockTypes.length })
    },
  ),

  // 상속 복귀 — 되돌릴 구성이 없어도 200이다.
  http.delete(
    '*/v1/anime/:animeId/episodes/:episodeId/block-layout',
    ({ params }) => {
      episodeLayers.delete(Number(params.episodeId))
      return new HttpResponse(null, { status: 200 })
    },
  ),

  http.get('*/v1/anime/:animeId/episodes', ({ params, request }) => {
    const animeId = Number(params.animeId)
    if (isPublishMockMissingAnime(animeId)) {
      return problemResponse(404, 'anime-not-found', 'no such anime')
    }

    const url = new URL(request.url)
    const size = Number(url.searchParams.get('size') ?? 100)
    const seasonParam = url.searchParams.get('season')
    const season = seasonParam === null ? null : Number(seasonParam)
    const startAbsolute = url.searchParams.get('startAbsolute')

    const roster = publishMockRoster(animeId)
    const closed = new Set(roster?.closedEpisodes ?? [])
    const total = roster?.episodeCount ?? TOTAL_EPISODES

    const all = Array.from({ length: total }, (_, index) =>
      episodeRow(
        animeId,
        index + 1,
        closed.has(index + 1) ? 'closed' : publishMockDefaultStatus(),
      ),
    ).filter((row) => season === null || row.seasonNumber === season)

    let page = Number(url.searchParams.get('page') ?? 1)
    if (startAbsolute !== null) {
      const index = all.findIndex(
        (row) => row.absoluteNumber === Number(startAbsolute),
      )
      // 없는 번호는 오류가 아니다 — 빈 목록을 첫 페이지로 내린다.
      if (index < 0) {
        return HttpResponse.json({
          items: [],
          page: 1,
          size,
          totalCount: all.length,
        })
      }
      page = Math.floor(index / size) + 1
    }

    const from = (page - 1) * size
    return HttpResponse.json({
      items: all.slice(from, from + size),
      page,
      size,
      totalCount: all.length,
    })
  }),
]
