import { HttpResponse, http } from 'msw'
import type { RequestHandler } from 'msw'
import type {
  AnimeMetadataSummary,
  EpisodeMetadataRow,
  SourceMappingRow,
} from '@/schemas/anime-metadata'

/**
 * 작품 회차 메타 목 (SPEC-FDH-139-web §6 · 계약 정본은 SPEC-FDH-139-api).
 *
 * **목이 곧 계약 예시다** — 반영 상태 5종·수집 방식 2종·실패 갈래 3종이 한 응답에 다 들어 있는
 * 것은 그 값마다 화면이 달라야 하기 때문이다. 쓰기는 목 안의 값을 실제로 고친다 — 재조회가
 * 낙관적 업데이트를 대신하는 구조라, 목이 값을 안 고치면 dev에서 그 구조가 검증되지 않는다.
 */

function problem(status: number, type: string, detail: string) {
  // `detail`은 진단용 영문이다 — FE는 이것을 그리지 않는다.
  return HttpResponse.json({ type, title: type, status, detail }, { status })
}

interface MetadataState {
  titles: AnimeMetadataSummary['titles']
  episodes: EpisodeMetadataRow[]
  sourceMappings: SourceMappingRow[]
  /** 운영 DB에 회차 행이 없는 통산 회차 — 반영이 막히는 자리다. */
  absentOrdinals: number[]
  applyAvailable: boolean
}

function title(value: string | null, provenance: 'collected' | 'manual') {
  return { value, provenance: value === null ? null : provenance }
}

function episode(
  episodeOrdinal: number,
  collectedEn: string | null,
  collectedKo: string | null,
  servingEn: string | null,
  servingKo: string | null,
): EpisodeMetadataRow {
  return {
    episodeOrdinal,
    collected: {
      en: title(collectedEn, 'collected'),
      ko: title(collectedKo, 'collected'),
    },
    serving: { en: servingEn, ko: servingKo },
    applyState: 'applied',
  }
}

/** 26화 — 20행 한 쪽을 넘겨야 쪽 나누기를 dev에서 눈으로 볼 수 있다. */
function createEpisodes(): EpisodeMetadataRow[] {
  const rows = Array.from({ length: 26 }, (_, index) => {
    const ordinal = index + 1
    return episode(
      ordinal,
      `Episode ${ordinal}`,
      `${ordinal}화 제목`,
      `Episode ${ordinal}`,
      `${ordinal}화 제목`,
    )
  })
  // 9화는 갈림, 10·11화는 운영 DB 미반영, 12화는 회차 행 없음, 13화는 소스 매핑 미확정이다.
  rows[8] = episode(9, 'Episode 9', '아홉 번째 밤', 'Episode Nine', '9화 제목')
  rows[9] = episode(10, 'Episode 10', '열 번째 밤', null, null)
  rows[10] = episode(11, 'Episode 11', '열한 번째 밤', null, null)
  rows[11] = episode(12, 'Episode 12', '열두 번째 밤', null, null)
  rows[12] = episode(13, null, null, null, null)
  return rows
}

function createSourceMappings(): SourceMappingRow[] {
  const auto: SourceMappingRow[] = Array.from({ length: 9 }, (_, index) => ({
    source: 'tmdb',
    sourceKey: `tmdb:1:${index + 1}`,
    mappingState: 'auto_mapped',
    episodeOrdinal: index + 1,
    marker: null,
    correctionChannel: null,
    sourceTitleEn: `Episode ${index + 1}`,
    sourceTitleKo: `${index + 1}화 제목`,
    sourceAirDate: `2024-01-${String(index + 1).padStart(2, '0')}`,
    commandPending: false,
    pendingOrdinal: null,
  }))

  const reviewRequired: SourceMappingRow[] = [
    {
      source: 'tmdb',
      sourceKey: 'tmdb:1:13',
      mappingState: 'review_required',
      episodeOrdinal: null,
      marker: 'tmdb_mapping_unresolved',
      correctionChannel: 'source_mapping_correct',
      sourceTitleEn: 'The Thirteenth Night',
      sourceTitleKo: null,
      sourceAirDate: '2024-01-13',
      commandPending: false,
      pendingOrdinal: null,
    },
    {
      source: 'tmdb',
      sourceKey: 'tmdb:1:14',
      mappingState: 'review_required',
      episodeOrdinal: null,
      marker: 'tmdb_mapping_air_date_ambiguous',
      correctionChannel: 'source_mapping_correct',
      sourceTitleEn: 'A Long Way Home',
      sourceTitleKo: null,
      sourceAirDate: '2024-01-14',
      commandPending: false,
      pendingOrdinal: null,
    },
    {
      source: 'tmdb',
      sourceKey: 'tmdb:1:15',
      mappingState: 'review_required',
      episodeOrdinal: null,
      marker: 'tmdb_mapping_ordinal_taken',
      correctionChannel: 'source_mapping_correct',
      sourceTitleEn: 'Twice Told',
      sourceTitleKo: null,
      sourceAirDate: '2024-01-15',
      commandPending: true,
      pendingOrdinal: 15,
    },
  ]

  return [...reviewRequired, ...auto]
}

function createState(): MetadataState {
  return {
    titles: {
      ko: title('별빛 수집가', 'collected'),
      native: '星の蒐集家',
      romaji: 'Hoshi no Shuushuuka',
      english: 'The Stargazers',
      englishServing: 'The Stargazers',
      englishDiverged: false,
    },
    episodes: createEpisodes(),
    sourceMappings: createSourceMappings(),
    absentOrdinals: [12],
    applyAvailable: true,
  }
}

const states = new Map<string, MetadataState>()

function stateOf(animeId: string): MetadataState {
  const found = states.get(animeId)
  if (found) return found
  const created = createState()
  states.set(animeId, created)
  return created
}

/** 테스트가 목 상태를 되돌린다 — 쓰기가 값을 실제로 고치므로 케이스 사이에 새는 것을 막는다. */
export function resetAnimeMetadataMocks(): void {
  states.clear()
}

/** 반영 상태는 서버가 판정한다 — 목도 같은 규칙으로 매긴다(ARCH §4). */
function judge(state: MetadataState, row: EpisodeMetadataRow): string {
  if (state.absentOrdinals.includes(row.episodeOrdinal)) return 'episode-absent'
  const hasCollected =
    row.collected.en.value !== null || row.collected.ko.value !== null
  if (!hasCollected) {
    const unresolved = state.sourceMappings.some(
      (mapping) => mapping.mappingState === 'review_required',
    )
    return unresolved ? 'source-mapping-unresolved' : 'applied'
  }
  const diverged = (['en', 'ko'] as const).some(
    (field) =>
      row.collected[field].value !== null &&
      row.serving[field] !== null &&
      row.collected[field].value !== row.serving[field],
  )
  if (diverged) return 'diverged'
  const missing = (['en', 'ko'] as const).some(
    (field) =>
      row.collected[field].value !== null && row.serving[field] === null,
  )
  return missing ? 'missing-in-serving' : 'applied'
}

function episodeList(state: MetadataState) {
  const items = state.episodes.map((row) => ({
    ...row,
    applyState: judge(state, row),
  }))
  return {
    items,
    totalCount: items.length,
    pendingCount: items.filter((row) => row.applyState !== 'applied').length,
  }
}

function summary(state: MetadataState): AnimeMetadataSummary {
  const list = episodeList(state)
  return {
    titles: state.titles,
    pending: {
      titleKoMissing: list.items.filter(
        (row) => row.collected.ko.value === null,
      ).length,
      notApplied: list.items.filter((row) =>
        ['missing-in-serving', 'diverged'].includes(row.applyState),
      ).length,
      sourceMappingUnresolved: state.sourceMappings.filter(
        (mapping) =>
          mapping.mappingState === 'review_required' && !mapping.commandPending,
      ).length,
    },
    applyAvailable: state.applyAvailable,
  }
}

async function readBody(request: Request): Promise<Record<string, unknown>> {
  const body: unknown = await request.json().catch(() => null)
  return typeof body === 'object' && body !== null
    ? (body as Record<string, unknown>)
    : {}
}

export const animeMetadataHandlers: RequestHandler[] = [
  http.get('*/v1/anime/:animeId/metadata', ({ params }) =>
    HttpResponse.json(summary(stateOf(String(params.animeId)))),
  ),

  http.get('*/v1/anime/:animeId/metadata/episodes', ({ params }) =>
    HttpResponse.json(episodeList(stateOf(String(params.animeId)))),
  ),

  http.get('*/v1/anime/:animeId/metadata/source-mappings', ({ params }) => {
    const state = stateOf(String(params.animeId))
    return HttpResponse.json({
      items: state.sourceMappings,
      totalCount: state.sourceMappings.length,
    })
  }),

  http.put(
    '*/v1/anime/:animeId/metadata/title-ko',
    async ({ params, request }) => {
      const body = await readBody(request)
      const value = String(body.value ?? '')
      if (value.trim().length === 0) {
        return problem(400, 'invalid-request', 'value must not be blank')
      }
      stateOf(String(params.animeId)).titles.ko = title(value, 'manual')
      return new HttpResponse(null, { status: 200 })
    },
  ),

  http.put(
    '*/v1/anime/:animeId/metadata/episodes/:episodeOrdinal',
    async ({ params, request }) => {
      const body = await readBody(request)
      const field = String(body.field ?? '')
      const value = String(body.value ?? '')
      if (value.trim().length === 0 || !['en', 'ko'].includes(field)) {
        return problem(400, 'invalid-request', 'field/value are invalid')
      }

      const state = stateOf(String(params.animeId))
      const ordinal = Number(params.episodeOrdinal)
      const row = state.episodes.find((item) => item.episodeOrdinal === ordinal)
      if (!row) {
        // 계약이 회차 축 밖의 값을 거부한다 — 재시도해도 같은 결과다.
        return problem(409, 'contract-rejected', 'episode is not on the axis')
      }

      // 교정은 파이프라인과 운영 DB 양쪽에 쓴다 — 목도 두 축을 함께 고쳐야 그 뜻이 산다.
      row.collected[field as 'en' | 'ko'] = title(value, 'manual')
      if (!state.absentOrdinals.includes(ordinal)) {
        row.serving[field as 'en' | 'ko'] = value
      }
      return new HttpResponse(null, { status: 200 })
    },
  ),

  http.post('*/v1/anime/:animeId/metadata/episodes/apply', ({ params }) => {
    const state = stateOf(String(params.animeId))
    if (!state.applyAvailable) {
      return problem(
        409,
        'metadata-not-published',
        'anime metadata is not published',
      )
    }

    const results = state.episodes
      .map((row) => ({ row, applyState: judge(state, row) }))
      .filter(({ applyState }) => applyState !== 'applied')
      .map(({ row, applyState }) => {
        if (
          applyState === 'episode-absent' ||
          applyState === 'source-mapping-unresolved'
        ) {
          return {
            episodeOrdinal: row.episodeOrdinal,
            outcome: 'skipped',
            reason: applyState,
          }
        }
        row.serving = { en: row.collected.en.value, ko: row.collected.ko.value }
        return {
          episodeOrdinal: row.episodeOrdinal,
          outcome: 'applied',
          reason: null,
        }
      })

    return HttpResponse.json({ results })
  }),

  http.post(
    '*/v1/anime/:animeId/metadata/source-mappings/:sourceKey/confirm',
    async ({ params, request }) => {
      const body = await readBody(request)
      const episodeOrdinal = Number(body.episodeOrdinal)
      const state = stateOf(String(params.animeId))
      const row = state.sourceMappings.find(
        (mapping) =>
          mapping.sourceKey === decodeURIComponent(String(params.sourceKey)),
      )
      if (!row) {
        return problem(409, 'contract-rejected', 'source mapping is unknown')
      }
      if (!Number.isInteger(episodeOrdinal) || episodeOrdinal < 1) {
        return problem(409, 'contract-rejected', 'episode is not on the axis')
      }

      // 확정은 즉시 반영이 아니라 명령 적재다 — 다음 증분 잡이 소화한다.
      row.commandPending = true
      row.pendingOrdinal = episodeOrdinal
      return new HttpResponse(null, { status: 200 })
    },
  ),
]
