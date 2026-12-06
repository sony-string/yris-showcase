import { beforeEach, describe, expect, it } from 'vitest'
import { screen, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { HttpResponse, http } from 'msw'
import { server } from '@/mocks/server'
import { resetAnimeMetadataMocks } from '@/mocks/anime-metadata-handlers'
import { resetAnimeSeasonMocks } from '@/mocks/anime-season-handlers'
import { renderAppWithSession } from '@/test/test-utils'
import type {
  EpisodeMetadataRow,
  SourceMappingRow,
} from '@/schemas/anime-metadata'

/**
 * 작품 회차 메타 탭 — 잔량 바와 「처리 대상만 보기」 기본 상태 (SPEC-FDH-139-web 케이스 1~4).
 *
 * 다른 케이스는 영역별 파일이 진다. 이 파일이 보는 것은 **탭이 소유한 것**뿐이다 — 잔량 바와
 * 세 영역의 배치, 그리고 접힘이 서버를 다시 부르지 않는다는 사실이다.
 */

const TAB_PATH = '/anime/23/episodes'

function episode(
  episodeOrdinal: number,
  applyState: string,
): EpisodeMetadataRow {
  return {
    episodeOrdinal,
    collected: {
      en: { value: `Episode ${episodeOrdinal}`, provenance: 'collected' },
      ko: { value: `${episodeOrdinal}화 제목`, provenance: 'collected' },
    },
    serving: {
      en: `Episode ${episodeOrdinal}`,
      ko: `${episodeOrdinal}화 제목`,
    },
    applyState,
  }
}

function mapping(
  sourceKey: string,
  mappingState: string,
  episodeOrdinal: number | null,
): SourceMappingRow {
  return {
    source: 'tmdb',
    sourceKey,
    mappingState,
    episodeOrdinal,
    marker:
      mappingState === 'review_required' ? 'tmdb_mapping_unresolved' : null,
    correctionChannel: null,
    sourceTitleEn: `Title ${sourceKey}`,
    sourceTitleKo: null,
    sourceAirDate: '2024-01-01',
    commandPending: false,
    pendingOrdinal: null,
  }
}

/** 반영 완료 8건 + 처리 대상 2건 (케이스 3). */
const EPISODES = [
  ...Array.from({ length: 8 }, (_, index) => episode(index + 1, 'applied')),
  episode(9, 'diverged'),
  episode(10, 'missing-in-serving'),
]

/** 자동으로 붙은 항목 9건 + 검수 필요 2건 (케이스 3). */
const MAPPINGS = [
  ...Array.from({ length: 9 }, (_, index) =>
    mapping(`tmdb:1:${index + 1}`, 'auto_mapped', index + 1),
  ),
  mapping('tmdb:1:10', 'review_required', null),
  mapping('tmdb:1:11', 'review_required', null),
]

function summaryResponse(pending: {
  titleKoMissing: number
  notApplied: number
  sourceMappingUnresolved: number
}) {
  return http.get('*/v1/anime/:animeId/metadata', () =>
    HttpResponse.json({
      titles: {
        ko: { value: '별빛 수집가', provenance: 'collected' },
        native: '星の蒐集家',
        romaji: 'Hoshi no Shuushuuka',
        english: 'The Stargazers',
      },
      pending,
      applyAvailable: true,
    }),
  )
}

function listResponses(onEpisodes?: () => void, onMappings?: () => void) {
  return [
    http.get('*/v1/anime/:animeId/metadata/episodes', () => {
      onEpisodes?.()
      return HttpResponse.json({
        items: EPISODES,
        totalCount: EPISODES.length,
        pendingCount: 2,
      })
    }),
    http.get('*/v1/anime/:animeId/metadata/source-mappings', () => {
      onMappings?.()
      return HttpResponse.json({
        items: MAPPINGS,
        totalCount: MAPPINGS.length,
      })
    }),
  ]
}

const episodeArea = () => screen.getByRole('region', { name: '회차 제목' })
const mappingArea = () =>
  screen.getByRole('region', { name: '회차 제목 소스 매핑' })

describe('<AnimeMetadataTab />', () => {
  beforeEach(() => {
    resetAnimeMetadataMocks()
  })

  it('잔량 3종을 한 줄로 그린다', async () => {
    server.use(
      summaryResponse({
        titleKoMissing: 3,
        notApplied: 4,
        sourceMappingUnresolved: 2,
      }),
      ...listResponses(),
    )

    await renderAppWithSession({ initialPath: TAB_PATH })

    expect(
      await screen.findByText(
        '손댈 것 — KO 제목 미확보 3건 · 운영 DB 미반영 4건 · 소스 매핑 확정 필요 2건',
      ),
    ).toBeInTheDocument()
  })

  it('잔량이 셋 다 0이면 손댈 것이 없다고 그린다', async () => {
    server.use(
      summaryResponse({
        titleKoMissing: 0,
        notApplied: 0,
        sourceMappingUnresolved: 0,
      }),
      ...listResponses(),
    )

    await renderAppWithSession({ initialPath: TAB_PATH })

    expect(await screen.findByText('손댈 것이 없습니다')).toBeInTheDocument()
  })

  it('처리 대상만 보이는 상태로 시작하고 접힘마다 건수를 단다', async () => {
    server.use(
      summaryResponse({
        titleKoMissing: 0,
        notApplied: 2,
        sourceMappingUnresolved: 2,
      }),
      ...listResponses(),
    )

    await renderAppWithSession({ initialPath: TAB_PATH })
    await screen.findByRole('region', { name: '회차 제목' })

    expect(within(episodeArea()).getAllByRole('row')).toHaveLength(3)
    expect(
      within(episodeArea()).getByRole('button', {
        name: '반영이 끝난 회차 8건 보기',
      }),
    ).toBeInTheDocument()
    expect(
      within(mappingArea()).getByRole('button', {
        name: '자동으로 붙은 항목 9건 보기',
      }),
    ).toBeInTheDocument()
    // 작품 제목도 한국어만 서고 나머지 3축은 접혀 있다.
    expect(
      screen.getByRole('button', {
        name: '원어 · 로마자 · 영어 보기 — 읽기 전용',
      }),
    ).toBeInTheDocument()
  })

  it('접힘을 펼쳐도 서버를 다시 부르지 않는다', async () => {
    let episodeCallCount = 0
    let mappingCallCount = 0
    server.use(
      summaryResponse({
        titleKoMissing: 0,
        notApplied: 2,
        sourceMappingUnresolved: 2,
      }),
      ...listResponses(
        () => {
          episodeCallCount += 1
        },
        () => {
          mappingCallCount += 1
        },
      ),
    )

    await renderAppWithSession({ initialPath: TAB_PATH })
    await screen.findByRole('region', { name: '회차 제목' })

    await userEvent.click(
      within(episodeArea()).getByRole('button', {
        name: '반영이 끝난 회차 8건 보기',
      }),
    )
    await userEvent.click(
      within(mappingArea()).getByRole('button', {
        name: '자동으로 붙은 항목 9건 보기',
      }),
    )

    expect(within(episodeArea()).getAllByRole('row')).toHaveLength(11)
    expect(within(mappingArea()).getAllByRole('row')).toHaveLength(12)
    expect(episodeCallCount).toBe(1)
    expect(mappingCallCount).toBe(1)
  })
})

/**
 * 시즌 표시 번호 (SPEC-FDH-371-admin-web 케이스 10·15) — 영역의 자리와, 저장이 회차 제목 표의
 * 병기까지 바꾸는지를 본다. 영역 자체의 케이스는 `SeasonDisplaySection.test.tsx`가 진다.
 */
describe('<AnimeMetadataTab /> 시즌 표시 번호', () => {
  beforeEach(() => {
    resetAnimeMetadataMocks()
    resetAnimeSeasonMocks()
  })

  it('시즌 표시 번호 영역이 회차 제목 영역보다 위에 선다', async () => {
    await renderAppWithSession({ initialPath: TAB_PATH })
    const seasonArea = await screen.findByRole('region', {
      name: '시즌 표시 번호',
    })
    const episodes = await screen.findByRole('region', { name: '회차 제목' })

    expect(
      seasonArea.compareDocumentPosition(episodes) &
        Node.DOCUMENT_POSITION_FOLLOWING,
    ).toBeTruthy()
  })

  it('회차 제목 표의 통산 회차 옆 보이는 번호가 시작 번호 저장을 따라 바뀐다', async () => {
    const user = userEvent.setup()
    await renderAppWithSession({ initialPath: TAB_PATH })
    const episodes = await screen.findByRole('region', { name: '회차 제목' })
    const cell = () => within(episodes).getByText('9화')

    expect(await within(cell()).findByText('S1 · 9화')).toBeInTheDocument()

    await user.click(screen.getByRole('button', { name: '시즌 1 고치기' }))
    const input = screen.getByRole('textbox', { name: '시즌 1 시작 번호' })
    await user.clear(input)
    await user.type(input, '0')
    await user.click(screen.getByRole('button', { name: '시즌 1 저장' }))

    expect(await within(cell()).findByText('S1 · 8화')).toBeInTheDocument()
  })
})
