import { beforeEach, describe, expect, it } from 'vitest'
import { screen, waitFor, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { HttpResponse, http } from 'msw'
import { server } from '@/mocks/server'
import { resetAnimeMetadataMocks } from '@/mocks/anime-metadata-handlers'
import { renderAppWithSession } from '@/test/test-utils'
import type { SourceMappingRow } from '@/schemas/anime-metadata'

/**
 * 소스 매핑 영역 (SPEC-FDH-139-web 케이스 20~23·24c·25).
 *
 * 회차 후보는 회차 목록 조회의 전량 건수에서 나온다 — 그래서 이 파일도 회차 목록을 함께 세운다.
 */

const TAB_PATH = '/anime/23/episodes'

function mapping(
  sourceKey: string,
  overrides: Partial<SourceMappingRow> = {},
): SourceMappingRow {
  return {
    source: 'tmdb',
    sourceKey,
    mappingState: 'review_required',
    episodeOrdinal: null,
    marker: 'tmdb_mapping_unresolved',
    correctionChannel: 'source_mapping_correct',
    sourceTitleEn: `Title ${sourceKey}`,
    sourceTitleKo: null,
    sourceAirDate: '2024-01-13',
    commandPending: false,
    pendingOrdinal: null,
    ...overrides,
  }
}

function mappingsResponse(items: SourceMappingRow[]) {
  return http.get('*/v1/anime/:animeId/metadata/source-mappings', () =>
    HttpResponse.json({ items, totalCount: items.length }),
  )
}

/** 회차 후보 6개짜리 축. 케이스가 고르는 값(6화)이 축 안에 있어야 확정이 성립한다. */
const EPISODES = http.get('*/v1/anime/:animeId/metadata/episodes', () =>
  HttpResponse.json({
    items: Array.from({ length: 6 }, (_, index) => ({
      episodeOrdinal: index + 1,
      collected: {
        en: { value: `Episode ${index + 1}`, provenance: 'collected' },
        ko: { value: `${index + 1}화 제목`, provenance: 'collected' },
      },
      serving: { en: `Episode ${index + 1}`, ko: `${index + 1}화 제목` },
      applyState: 'applied',
    })),
    totalCount: 6,
    pendingCount: 0,
  }),
)

async function renderMappings(...handlers: Parameters<typeof server.use>) {
  server.use(...handlers, EPISODES)
  await renderAppWithSession({ initialPath: TAB_PATH })
  return screen.findByRole('region', { name: '회차 제목 소스 매핑' })
}

describe('<SourceMappingTable />', () => {
  beforeEach(() => {
    resetAnimeMetadataMocks()
  })

  it('실패 갈래 3종을 사람 말로 옮기고 소스 값에는 정본이 아니라는 표시를 붙인다', async () => {
    const area = await renderMappings(
      mappingsResponse([
        mapping('tmdb:1:13', { marker: 'tmdb_mapping_unresolved' }),
        mapping('tmdb:1:14', { marker: 'tmdb_mapping_air_date_ambiguous' }),
        mapping('tmdb:1:15', { marker: 'tmdb_mapping_ordinal_taken' }),
      ]),
    )

    expect(within(area).getByText(/회차 후보 없음/)).toBeInTheDocument()
    expect(
      within(area).getByText(/같은 방영일에 후보가 여럿/),
    ).toBeInTheDocument()
    expect(
      within(area).getByText(/그 회차에 이미 다른 항목이 붙어 있음/),
    ).toBeInTheDocument()
    // 정본이 아니라는 표시는 행마다가 아니라 그 열의 머리글이 진다.
    expect(
      within(area).getByRole('columnheader', {
        name: '소스가 준 제목 · 방영일 (정본 아님)',
      }),
    ).toBeInTheDocument()
  })

  it('표에 없는 실패 갈래 코드는 문자열 그대로 그리고 행은 그대로 선다', async () => {
    const area = await renderMappings(
      mappingsResponse([
        mapping('tmdb:1:16', { marker: 'tmdb_mapping_future_case' }),
      ]),
    )

    expect(
      within(area).getByText(/tmdb_mapping_future_case/),
    ).toBeInTheDocument()
    expect(
      within(area).getByRole('button', { name: 'tmdb:1:16 확정' }),
    ).toBeInTheDocument()
  })

  it('회차를 골라 확정하면 즉시 반영이 아님을 알린다', async () => {
    let sent: { source: string; episodeOrdinal: number } | null = null
    const area = await renderMappings(
      mappingsResponse([mapping('tmdb:1:13')]),
      http.post(
        '*/v1/anime/:animeId/metadata/source-mappings/:sourceKey/confirm',
        async ({ request }) => {
          sent = (await request.json()) as {
            source: string
            episodeOrdinal: number
          }
          return new HttpResponse(null, { status: 200 })
        },
      ),
    )

    await userEvent.selectOptions(
      within(area).getByLabelText('tmdb:1:13 회차 선택'),
      '6',
    )
    await userEvent.click(
      within(area).getByRole('button', { name: 'tmdb:1:13 확정' }),
    )

    await waitFor(() =>
      expect(sent).toEqual({ source: 'tmdb', episodeOrdinal: 6 }),
    )
    expect(
      await within(area).findByText(
        '확정을 적재했습니다 — 다음 증분 잡이 소화합니다',
      ),
    ).toBeInTheDocument()
  })

  it('소화 대기 행은 몇 화로 확정했는지 적고 확정 수단을 닫는다', async () => {
    const area = await renderMappings(
      mappingsResponse([
        mapping('tmdb:1:15', { commandPending: true, pendingOrdinal: 15 }),
      ]),
    )

    expect(
      within(area).getByText('15화로 확정함 · 다음 증분 잡이 소화'),
    ).toBeInTheDocument()
    expect(
      within(area).queryByRole('button', { name: 'tmdb:1:15 확정' }),
    ).not.toBeInTheDocument()
  })

  it('검수 필요 행만 세어 쪽을 나누고 자동 항목을 펼치면 다시 만든다', async () => {
    const items = [
      ...Array.from({ length: 25 }, (_, index) =>
        mapping(`tmdb:1:${index + 100}`),
      ),
      ...Array.from({ length: 35 }, (_, index) =>
        mapping(`tmdb:1:${index + 1}`, {
          mappingState: 'auto_mapped',
          marker: null,
          episodeOrdinal: index + 1,
        }),
      ),
    ]
    const area = await renderMappings(mappingsResponse(items))

    expect(within(area).getAllByRole('row')).toHaveLength(21)
    expect(
      within(area).getByText('확정 필요 25건 · 소화 대기 0건 / 전체 60건'),
    ).toBeInTheDocument()
    expect(
      within(area).queryByRole('button', { name: '3페이지' }),
    ).not.toBeInTheDocument()

    await userEvent.click(
      within(area).getByRole('button', {
        name: '자동으로 붙은 항목 35건 보기',
      }),
    )
    expect(
      within(area).getByRole('button', { name: '3페이지' }),
    ).toBeInTheDocument()
  })

  it('소스 매핑 조회만 실패하면 그 영역만 오류로 서고 나머지는 그대로다', async () => {
    const area = await renderMappings(
      http.get('*/v1/anime/:animeId/metadata/source-mappings', () =>
        HttpResponse.json(
          { type: 'internal-error', title: 'internal-error', status: 500 },
          { status: 500 },
        ),
      ),
    )

    expect(
      await within(area).findByText('불러오지 못했습니다'),
    ).toBeInTheDocument()
    expect(
      within(area).getByRole('button', {
        name: '회차 제목 소스 매핑 다시 시도',
      }),
    ).toBeInTheDocument()
    // 회차 제목 영역은 그대로 선다.
    expect(
      within(screen.getByRole('region', { name: '회차 제목' })).getByRole(
        'table',
      ),
    ).toBeInTheDocument()
  })
})
