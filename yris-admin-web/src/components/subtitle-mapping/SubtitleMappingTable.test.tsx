import { beforeEach, describe, expect, it } from 'vitest'
import { screen, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { HttpResponse, http } from 'msw'
import { server } from '@/mocks/server'
import { resetSubtitleMappingMocks } from '@/mocks/subtitle-mapping-handlers'
import { renderAppWithSession } from '@/test/test-utils'
import type {
  SubtitleMappingList,
  SubtitleMappingRow,
} from '@/schemas/subtitle-mapping'

/**
 * 자막 매핑 표 (SPEC-FDH-142-web 케이스 1~4·6·12·13).
 *
 * 행 상태를 화면이 판정하지 않는다 — 서버가 내린 값이 그대로 배지가 되는지를 본다(ARCH D-1).
 */

const TAB_PATH = '/anime/23/subtitles'

function row(
  episodeOrdinal: number,
  overrides: Partial<SubtitleMappingRow> = {},
): SubtitleMappingRow {
  return {
    episodeOrdinal,
    status: 'none',
    file: null,
    fileUrl: null,
    entry: null,
    entryUrl: null,
    fileCount: 0,
    absence: null,
    ...overrides,
  }
}

function list(rows: SubtitleMappingRow[]): SubtitleMappingList {
  return {
    source: 'subs',
    axisSize: rows.length,
    unmappedCount: rows.filter(
      (item) => item.status === 'none' || item.status === 'absence_suspected',
    ).length,
    rows,
  }
}

function mappingsResponse(body: SubtitleMappingList) {
  return http.get('*/v1/anime/:animeId/subtitle-mappings', () =>
    HttpResponse.json(body),
  )
}

async function renderTab(...handlers: Parameters<typeof server.use>) {
  server.use(...handlers)
  await renderAppWithSession({ initialPath: TAB_PATH })
  return screen.findByRole('region', { name: '자막 매핑' })
}

describe('<SubtitleMappingTable />', () => {
  beforeEach(() => {
    resetSubtitleMappingMocks()
  })

  it('행 상태 4종이 회차순으로 서고 배지는 서버 값 그대로다', async () => {
    const area = await renderTab(
      mappingsResponse(
        list([
          row(1, {
            status: 'auto',
            file: 'one-piece-01.ja.srt',
            entry: 'ONE PIECE',
            entryUrl: 'https://subs.example/entry/1001',
            fileCount: 1,
          }),
          row(2, {
            status: 'manual',
            file: '',
            fileUrl: 'https://subs.example/files/one-piece-02.ja.srt',
            entry: 'manual:2',
            fileCount: 1,
          }),
          row(3),
          row(4, {
            status: 'absence_suspected',
            absence: {
              candidateCount: 2,
              marker: '배정 자막 0건',
              sourceEntry: 'ONE PIECE',
              sourceEntryUrl: 'https://subs.example/entry/1001',
            },
          }),
        ]),
      ),
    )

    const bodyRows = within(area).getAllByRole('row').slice(1)
    expect(
      bodyRows.map((tr) => within(tr).getAllByRole('cell')[0].textContent),
    ).toEqual(['1화', '2화', '3화', '4화'])
    expect(within(bodyRows[0]).getByText('자동')).toBeInTheDocument()
    expect(within(bodyRows[1]).getByText('수기')).toBeInTheDocument()
    expect(within(bodyRows[2]).getByText('없음')).toBeInTheDocument()
    expect(within(bodyRows[3]).getByText('부재 의심')).toBeInTheDocument()
    // 머리 요약 — 소스·미매핑/축 크기.
    expect(
      within(area).getByText('소스 subs · 미매핑 2건 / 전체 4화'),
    ).toBeInTheDocument()
  })

  it('빈 축은 오류가 아니라 빈 상태 문구다', async () => {
    const area = await renderTab(mappingsResponse(list([])))

    expect(
      within(area).getByText(/처리된 회차 축이 아직 없습니다/),
    ).toBeInTheDocument()
    expect(
      within(area).queryByRole('button', { name: /다시 시도/ }),
    ).not.toBeInTheDocument()
  })

  it('부재 의심 행은 후보 수·사유를 보이고 빈 링크는 「링크 없음」이다', async () => {
    const area = await renderTab(
      mappingsResponse(
        list([
          row(5, {
            status: 'absence_suspected',
            absence: {
              candidateCount: 2,
              marker: '배정 자막 0건',
              sourceEntry: 'ONE PIECE',
              sourceEntryUrl: 'https://subs.example/entry/1001',
            },
          }),
          row(6, {
            status: 'absence_suspected',
            absence: {
              candidateCount: 0,
              marker: '',
              sourceEntry: '',
              sourceEntryUrl: '',
            },
          }),
        ]),
      ),
    )

    expect(
      within(area).getByText(/후보 2건 · 배정 자막 0건/),
    ).toBeInTheDocument()
    expect(
      within(area).getByRole('link', { name: 'ONE PIECE' }),
    ).toHaveAttribute('href', 'https://subs.example/entry/1001')
    expect(within(area).getByText('링크 없음')).toBeInTheDocument()
  })

  it('수기 행은 합성 키를 감추고 주소를 새 탭 링크로 보인다', async () => {
    const area = await renderTab(
      mappingsResponse(
        list([
          row(2, {
            status: 'manual',
            file: '',
            fileUrl: 'https://subs.example/files/one-piece-02.ja.srt',
            entry: 'manual:2',
            fileCount: 1,
          }),
        ]),
      ),
    )

    // 합성 키(`manual:2`)는 정보가 없다 — 표시하지 않는다(SPEC §2).
    expect(within(area).queryByText('manual:2')).not.toBeInTheDocument()
    const link = within(area).getByRole('link', {
      name: 'one-piece-02.ja.srt',
    })
    expect(link).toHaveAttribute(
      'href',
      'https://subs.example/files/one-piece-02.ja.srt',
    )
    expect(link).toHaveAttribute('target', '_blank')
  })

  it('대표 외 파일은 「+n」으로 표기한다', async () => {
    const area = await renderTab(
      mappingsResponse(
        list([
          row(1, {
            status: 'auto',
            file: 'one-piece-01.ja.srt',
            entry: 'ONE PIECE',
            fileCount: 3,
          }),
        ]),
      ),
    )

    expect(within(area).getByText('+2')).toBeInTheDocument()
  })

  it('조회 실패는 영역 오류이고 재시도로 복구된다', async () => {
    const area = await renderTab(
      http.get(
        '*/v1/anime/:animeId/subtitle-mappings',
        () =>
          HttpResponse.json(
            { type: 'upstream-unavailable', status: 503 },
            { status: 503 },
          ),
        { once: true },
      ),
      mappingsResponse(list([row(1)])),
    )

    const retry = await within(area).findByRole('button', {
      name: '자막 매핑 다시 시도',
    })
    await userEvent.click(retry)

    expect(await within(area).findByText('1화')).toBeInTheDocument()
  })

  it('전량 응답을 20행씩 나누고 페이지를 전환한다', async () => {
    const area = await renderTab(
      mappingsResponse(
        list(Array.from({ length: 25 }, (_, index) => row(index + 1))),
      ),
    )

    expect(within(area).getAllByRole('row').slice(1)).toHaveLength(20)

    await userEvent.click(
      within(area).getByRole('button', { name: '다음 페이지' }),
    )

    const bodyRows = within(area).getAllByRole('row').slice(1)
    expect(bodyRows).toHaveLength(5)
    expect(within(bodyRows[0]).getAllByRole('cell')[0]).toHaveTextContent(
      '21화',
    )
  })
})
