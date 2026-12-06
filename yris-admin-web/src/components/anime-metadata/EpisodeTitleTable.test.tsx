import { beforeEach, describe, expect, it } from 'vitest'
import { screen, waitFor, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { HttpResponse, http } from 'msw'
import { server } from '@/mocks/server'
import { resetAnimeMetadataMocks } from '@/mocks/anime-metadata-handlers'
import { renderAppWithSession } from '@/test/test-utils'
import type { EpisodeMetadataRow } from '@/schemas/anime-metadata'

/**
 * 회차 제목 목록 (SPEC-FDH-139-web 케이스 7~9·11~13·15·17~19·24·24b).
 *
 * 상태 배지는 **서버가 판정해 내린 값**을 그대로 옮긴 것이라, 픽스처가 상태 문자열을 직접
 * 싣는다 — 화면이 두 값을 비교해 상태를 만들지 않는 것이 이 표의 계약이다(ARCH §5).
 */

const TAB_PATH = '/anime/23/episodes'

function episode(
  episodeOrdinal: number,
  applyState: string,
  overrides: Partial<EpisodeMetadataRow> = {},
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
    ...overrides,
  }
}

function episodesResponse(items: EpisodeMetadataRow[], onRequest?: () => void) {
  return http.get('*/v1/anime/:animeId/metadata/episodes', () => {
    onRequest?.()
    return HttpResponse.json({
      items,
      totalCount: items.length,
      pendingCount: items.filter((row) => row.applyState !== 'applied').length,
    })
  })
}

function summaryResponse(applyAvailable: boolean) {
  return http.get('*/v1/anime/:animeId/metadata', () =>
    HttpResponse.json({
      titles: {
        ko: { value: '별빛 수집가', provenance: 'collected' },
        native: '星の蒐集家',
        romaji: 'Hoshi no Shuushuuka',
        english: 'The Stargazers',
      },
      pending: { titleKoMissing: 0, notApplied: 2, sourceMappingUnresolved: 0 },
      applyAvailable,
    }),
  )
}

const NO_MAPPINGS = http.get(
  '*/v1/anime/:animeId/metadata/source-mappings',
  () => HttpResponse.json({ items: [], totalCount: 0 }),
)

async function renderEpisodes(...handlers: Parameters<typeof server.use>) {
  server.use(...handlers, NO_MAPPINGS)
  await renderAppWithSession({ initialPath: TAB_PATH })
  return screen.findByRole('region', { name: '회차 제목' })
}

describe('<EpisodeTitleTable />', () => {
  beforeEach(() => {
    resetAnimeMetadataMocks()
  })

  it('수집값과 운영 DB 값이 다르면 두 값을 나란히 그린다', async () => {
    const diverged = episode(6, 'diverged', {
      collected: {
        en: { value: 'The Sixth Night', provenance: 'collected' },
        ko: { value: '여섯 번째 밤', provenance: 'manual' },
      },
      serving: { en: 'Episode 6', ko: '6화 제목' },
    })
    const area = await renderEpisodes(
      summaryResponse(true),
      episodesResponse([diverged]),
    )

    expect(within(area).getByText('수집값 The Sixth Night')).toBeInTheDocument()
    expect(within(area).getByText('운영 DB Episode 6')).toBeInTheDocument()
    expect(within(area).getByText('수집값 여섯 번째 밤')).toBeInTheDocument()
    expect(within(area).getByText('운영 DB 6화 제목')).toBeInTheDocument()
    expect(within(area).getByText('값이 갈림')).toBeInTheDocument()
    expect(within(area).getByText('수기 교정')).toBeInTheDocument()
  })

  it('반영 상태 5종을 표기 표대로 그리고, 표에 없는 값은 문자열 그대로 그린다', async () => {
    const area = await renderEpisodes(
      summaryResponse(true),
      episodesResponse([
        episode(1, 'applied'),
        episode(2, 'missing-in-serving'),
        episode(3, 'diverged'),
        episode(4, 'episode-absent'),
        episode(5, 'source-mapping-unresolved'),
        episode(6, 'half-applied'),
      ]),
    )

    // 반영됨 행은 접혀 있어 펼쳐야 보인다.
    await userEvent.click(
      within(area).getByRole('button', { name: '반영이 끝난 회차 1건 보기' }),
    )

    for (const label of [
      '반영됨',
      '운영 DB에 없음',
      '값이 갈림',
      '회차가 없어 반영 불가',
      '소스 매핑 미확정',
      'half-applied',
    ]) {
      expect(within(area).getByText(label)).toBeInTheDocument()
    }
  })

  it('소스 매핑 미확정 행에는 원인을 닫는 자리로 가는 수단을 붙인다', async () => {
    const area = await renderEpisodes(
      summaryResponse(true),
      episodesResponse([episode(5, 'source-mapping-unresolved')]),
    )

    expect(
      within(area).getByRole('button', { name: '5화 소스 매핑에서 확정' }),
    ).toBeInTheDocument()
  })

  it('한 칸만 고치면 요청도 한 건만 나간다', async () => {
    const sent: { field: string; value: string }[] = []
    const area = await renderEpisodes(
      summaryResponse(true),
      episodesResponse([episode(6, 'missing-in-serving')]),
      http.put(
        '*/v1/anime/:animeId/metadata/episodes/:episodeOrdinal',
        async ({ request }) => {
          sent.push((await request.json()) as { field: string; value: string })
          return new HttpResponse(null, { status: 200 })
        },
      ),
    )

    await userEvent.click(
      within(area).getByRole('button', { name: '6화 교정' }),
    )
    await userEvent.clear(within(area).getByLabelText('6화 KO 제목'))
    await userEvent.type(
      within(area).getByLabelText('6화 KO 제목'),
      '여섯 번째 밤',
    )
    await userEvent.click(
      within(area).getByRole('button', { name: '6화 저장' }),
    )

    await waitFor(() => expect(sent).toHaveLength(1))
    expect(sent[0]).toEqual({ field: 'ko', value: '여섯 번째 밤' })
  })

  it('두 칸을 고치면 요청 두 건이 나가고 실패한 칸만 사유를 단다', async () => {
    const sentFields: string[] = []
    const area = await renderEpisodes(
      summaryResponse(true),
      episodesResponse([episode(6, 'missing-in-serving')]),
      http.put(
        '*/v1/anime/:animeId/metadata/episodes/:episodeOrdinal',
        async ({ request }) => {
          const body = (await request.json()) as { field: string }
          sentFields.push(body.field)
          if (body.field === 'en') {
            return HttpResponse.json(
              {
                type: 'contract-rejected',
                title: 'contract-rejected',
                status: 409,
                detail: 'rejected',
              },
              { status: 409 },
            )
          }
          return new HttpResponse(null, { status: 200 })
        },
      ),
    )

    await userEvent.click(
      within(area).getByRole('button', { name: '6화 교정' }),
    )
    await userEvent.type(within(area).getByLabelText('6화 EN 제목'), ' Revised')
    await userEvent.type(within(area).getByLabelText('6화 KO 제목'), ' 개정')
    await userEvent.click(
      within(area).getByRole('button', { name: '6화 저장' }),
    )

    await waitFor(() => expect(sentFields.sort()).toEqual(['en', 'ko']))
    expect(
      await within(area).findByText(
        '이 값을 계약이 받지 않았습니다 — 다시 시도해도 같습니다',
      ),
    ).toBeInTheDocument()
    // KO는 성공했으므로 그 칸에는 사유가 붙지 않는다.
    const koCell = within(area).getByLabelText('6화 KO 제목').closest('td')
    expect(koCell).not.toHaveTextContent('계약이 받지 않았습니다')
  })

  it('공백만 남기면 그 칸은 요청을 보내지 않고 사유를 그린다', async () => {
    let callCount = 0
    const area = await renderEpisodes(
      summaryResponse(true),
      episodesResponse([episode(6, 'missing-in-serving')]),
      http.put('*/v1/anime/:animeId/metadata/episodes/:episodeOrdinal', () => {
        callCount += 1
        return new HttpResponse(null, { status: 200 })
      }),
    )

    await userEvent.click(
      within(area).getByRole('button', { name: '6화 교정' }),
    )
    await userEvent.clear(within(area).getByLabelText('6화 KO 제목'))
    await userEvent.type(within(area).getByLabelText('6화 KO 제목'), '  ')
    await userEvent.click(
      within(area).getByRole('button', { name: '6화 저장' }),
    )

    expect(
      await within(area).findByText(
        '제목을 입력하세요 — 빈 값으로는 저장할 수 없습니다',
      ),
    ).toBeInTheDocument()
    expect(callCount).toBe(0)
  })

  it('절반 실패를 알리고 다시 읽어 그 행을 갈린 상태로 그린다', async () => {
    let servedRows = [episode(6, 'missing-in-serving')]
    const area = await renderEpisodes(
      summaryResponse(true),
      http.get('*/v1/anime/:animeId/metadata/episodes', () =>
        HttpResponse.json({
          items: servedRows,
          totalCount: servedRows.length,
          pendingCount: 1,
        }),
      ),
      http.put('*/v1/anime/:animeId/metadata/episodes/:episodeOrdinal', () => {
        // 파이프라인에는 반영됐고 운영 DB 쓰기만 실패한 상태다.
        servedRows = [
          episode(6, 'diverged', {
            collected: {
              en: { value: 'Episode 6', provenance: 'collected' },
              ko: { value: '여섯 번째 밤', provenance: 'manual' },
            },
            serving: { en: 'Episode 6', ko: '6화 제목' },
          }),
        ]
        return HttpResponse.json(
          {
            type: 'upstream-unavailable',
            title: 'upstream-unavailable',
            status: 503,
            detail: 'serving write failed',
          },
          { status: 503 },
        )
      }),
    )

    await userEvent.click(
      within(area).getByRole('button', { name: '6화 교정' }),
    )
    await userEvent.clear(within(area).getByLabelText('6화 KO 제목'))
    await userEvent.type(
      within(area).getByLabelText('6화 KO 제목'),
      '여섯 번째 밤',
    )
    await userEvent.click(
      within(area).getByRole('button', { name: '6화 저장' }),
    )

    expect(
      await within(area).findByText(
        '파이프라인에는 반영됐고 운영 DB 반영이 실패했습니다 — 같은 값으로 다시 저장하세요',
      ),
    ).toBeInTheDocument()
    expect(await within(area).findByText('값이 갈림')).toBeInTheDocument()
  })

  it('반영 실행 전에 덮이는 값과 반영 불가 건수를 세운다', async () => {
    const area = await renderEpisodes(
      summaryResponse(true),
      episodesResponse([
        episode(1, 'missing-in-serving', {
          serving: { en: null, ko: null },
        }),
        episode(2, 'missing-in-serving', {
          serving: { en: null, ko: null },
        }),
        episode(3, 'diverged', {
          collected: {
            en: { value: 'The Third Night', provenance: 'collected' },
            ko: { value: '3화 제목', provenance: 'collected' },
          },
          serving: { en: 'Episode 3', ko: '3화 제목' },
        }),
        episode(4, 'episode-absent'),
      ]),
    )

    await userEvent.click(
      within(area).getByRole('button', { name: '수집분 운영 DB 반영 · 3건' }),
    )

    const dialog = await screen.findByRole('dialog')
    expect(
      within(dialog).getByText(
        '새로 채울 2건 · 덮어쓸 1건 · 회차가 없어 반영 불가 1건',
      ),
    ).toBeInTheDocument()
    expect(
      within(dialog).getByText('3화 · EN Episode 3 → The Third Night'),
    ).toBeInTheDocument()
  })

  it('반영을 실행하면 행별 결과를 요약하고 목록을 다시 읽는다', async () => {
    let servedRows = [
      episode(1, 'missing-in-serving', { serving: { en: null, ko: null } }),
      episode(2, 'episode-absent'),
    ]
    const area = await renderEpisodes(
      summaryResponse(true),
      http.get('*/v1/anime/:animeId/metadata/episodes', () =>
        HttpResponse.json({
          items: servedRows,
          totalCount: servedRows.length,
          pendingCount: servedRows.filter((row) => row.applyState !== 'applied')
            .length,
        }),
      ),
      http.post('*/v1/anime/:animeId/metadata/episodes/apply', () => {
        servedRows = [episode(1, 'applied'), episode(2, 'episode-absent')]
        return HttpResponse.json({
          results: [
            { episodeOrdinal: 1, outcome: 'applied', reason: null },
            {
              episodeOrdinal: 2,
              outcome: 'skipped',
              reason: 'episode-absent',
            },
          ],
        })
      }),
    )

    await userEvent.click(
      within(area).getByRole('button', { name: '수집분 운영 DB 반영 · 1건' }),
    )
    const dialog = await screen.findByRole('dialog')
    await userEvent.click(
      within(dialog).getByRole('button', { name: '1건 반영' }),
    )

    expect(
      await within(area).findByText('1건을 반영하고 1건은 반영하지 못했습니다'),
    ).toBeInTheDocument()
    // 반영된 행은 「반영 완료」 접힘으로 내려간다.
    expect(
      await within(area).findByRole('button', {
        name: '반영이 끝난 회차 1건 보기',
      }),
    ).toBeInTheDocument()
  })

  it('반영 실행이 잠기면 수단을 그리지 않고 게시가 먼저임을 안내한다', async () => {
    const area = await renderEpisodes(
      summaryResponse(false),
      episodesResponse([episode(1, 'missing-in-serving')]),
    )

    expect(
      within(area).queryByRole('button', { name: /수집분 운영 DB 반영/ }),
    ).not.toBeInTheDocument()
    expect(
      within(area).getByText(
        '작품 게시 후에 반영할 수 있습니다 — 운영 DB에 회차가 아직 없습니다',
      ),
    ).toBeInTheDocument()
  })

  it('보이는 행만 세어 쪽을 나누고, 접힘을 펼치면 쪽을 다시 만든다', async () => {
    const rows = Array.from({ length: 60 }, (_, index) =>
      episode(index + 1, index < 25 ? 'missing-in-serving' : 'applied'),
    )
    const area = await renderEpisodes(
      summaryResponse(true),
      episodesResponse(rows),
    )

    // 처리 대상 25건 → 20 + 5.
    expect(within(area).getAllByRole('row')).toHaveLength(21)
    expect(
      within(area).getByText('처리 대상 25건 · 반영 완료 35건 / 전체 60건'),
    ).toBeInTheDocument()
    expect(
      within(area).queryByRole('button', { name: '3페이지' }),
    ).not.toBeInTheDocument()

    await userEvent.click(within(area).getByRole('button', { name: '2페이지' }))
    expect(within(area).getAllByRole('row')).toHaveLength(6)

    // 접힘을 펼치면 전량 60건이 모수가 된다 — 쪽이 셋으로 늘어난다.
    await userEvent.click(
      within(area).getByRole('button', { name: '반영이 끝난 회차 35건 보기' }),
    )
    expect(
      within(area).getByRole('button', { name: '3페이지' }),
    ).toBeInTheDocument()
    expect(within(area).getAllByRole('row')).toHaveLength(21)
  })

  it('1,000화를 받아도 첫 쪽 20행만 그리고 쪽 이동이 재조회를 부르지 않는다', async () => {
    let callCount = 0
    const rows = Array.from({ length: 1000 }, (_, index) =>
      episode(index + 1, 'missing-in-serving'),
    )
    const area = await renderEpisodes(
      summaryResponse(true),
      episodesResponse(rows, () => {
        callCount += 1
      }),
    )

    expect(within(area).getAllByRole('row')).toHaveLength(21)
    await userEvent.click(within(area).getByRole('button', { name: '2페이지' }))

    expect(within(area).getByText('21화')).toBeInTheDocument()
    expect(callCount).toBe(1)
  })
})
