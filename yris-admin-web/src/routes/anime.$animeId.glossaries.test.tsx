import { beforeEach, describe, expect, it } from 'vitest'
import { fireEvent, screen, waitFor, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { HttpResponse, http } from 'msw'
import { server } from '@/mocks/server'
import { resetGlossaryMocks } from '@/mocks/glossary-handlers'
import type { GlossaryEntry } from '@/schemas/glossary'
import { renderAppWithSession } from '@/test/test-utils'

/**
 * 글로서리 탭 — 목록 표시·잔량 3축·좁히기·쪽 나누기 (SPEC-FDH-140-web 케이스 1~14·27).
 *
 * 조작(교정·회수·철회·수기 사전)은 형제 파일이 진다. 이 파일이 보는 것은 **받은 배열 위의
 * 계산**뿐이다 — 그 계산이 서버를 다시 부르지 않는다는 사실까지 포함해서다.
 */

const TAB_PATH = '/anime/23/glossaries'

function entry(
  entityId: string,
  overrides: Partial<GlossaryEntry> = {},
): GlossaryEntry {
  return {
    entityId,
    animeId: 23,
    surfaceEn: entityId,
    displayKo: '표기',
    isPerson: true,
    provenance: 'exact-match',
    matchStage: 'exact-key',
    exposureCount: 1,
    firstAppearanceOrdinal: 1,
    canonConflict: null,
    needsReview: false,
    isWithdrawn: false,
    withdrawnAt: null,
    withdrawnBy: null,
    withdrawReason: null,
    supersededDisplayKo: [],
    correctionPending: false,
    pendingDisplayKo: null,
    ...overrides,
  }
}

function glossaryResponse(items: GlossaryEntry[], onRequest?: () => void) {
  return http.get('*/v1/anime/:animeId/glossaries', () => {
    onRequest?.()
    return HttpResponse.json({ items })
  })
}

const emptyManualTerms = http.get('*/v1/anime/:animeId/manual-terms', () =>
  HttpResponse.json({ items: [] }),
)

const entryTable = () => screen.getByRole('table', { name: '표기 등재 목록' })
const rowOf = (name: RegExp) => screen.getByRole('row', { name })

describe('<AnimeGlossariesPage />', () => {
  beforeEach(() => {
    resetGlossaryMocks()
  })

  it('서버가 준 순서 그대로 그리고 행마다 여섯 값을 보인다', async () => {
    server.use(
      glossaryResponse([
        entry('21:character:nami', {
          surfaceEn: 'Nami',
          displayKo: '나미',
          exposureCount: 31,
          firstAppearanceOrdinal: 1,
        }),
        entry('21:term:marines', {
          surfaceEn: 'Marines',
          displayKo: '마린즈',
          isPerson: false,
          provenance: 'llm-generated',
          matchStage: 'transliteration',
          needsReview: true,
          exposureCount: 24,
          firstAppearanceOrdinal: 2,
        }),
        entry('21:character:zoro', {
          surfaceEn: 'Zoro',
          displayKo: '조로',
          exposureCount: 7,
        }),
      ]),
      emptyManualTerms,
    )

    await renderAppWithSession({ initialPath: TAB_PATH })

    const rows = within(entryTable()).getAllByRole('row')
    // 첫 행은 머리글이다.
    expect(
      rows.slice(1).map((row) => within(row).getAllByRole('cell')[0]),
    ).toHaveLength(3)
    expect(rows[1]).toHaveTextContent('Nami')
    expect(rows[2]).toHaveTextContent('Marines')
    expect(rows[3]).toHaveTextContent('Zoro')

    const marines = rowOf(/Marines/)
    expect(marines).toHaveTextContent('마린즈')
    expect(marines).toHaveTextContent('용어')
    expect(marines).toHaveTextContent('자동 산출')
    expect(marines).toHaveTextContent('24')
    expect(marines).toHaveTextContent('통산 2화')
    expect(marines).toHaveTextContent('검수 필요')
  })

  it('첫 등장은 통산 회차임이 문면에 드러난다', async () => {
    server.use(
      glossaryResponse([
        entry('21:character:luffy', {
          surfaceEn: 'Luffy',
          firstAppearanceOrdinal: 3,
        }),
      ]),
      emptyManualTerms,
    )

    await renderAppWithSession({ initialPath: TAB_PATH })

    expect(rowOf(/Luffy/)).toHaveTextContent('통산 3화')
  })

  it('표기 미확보 행은 영어 표기로 대신 채우지 않는다', async () => {
    server.use(
      glossaryResponse([
        entry('21:character:zoro', { surfaceEn: 'Zoro', displayKo: null }),
      ]),
      emptyManualTerms,
    )

    await renderAppWithSession({ initialPath: TAB_PATH })

    const row = rowOf(/Zoro/)
    expect(row).toHaveTextContent('표기 미확보 — 음차 유지')
    expect(within(row).getAllByRole('cell')[1]).not.toHaveTextContent('Zoro')
  })

  it('화면이 모르는 유래 값은 원값 그대로 보이고 행이 죽지 않는다', async () => {
    server.use(
      glossaryResponse([
        entry('21:term:future', {
          surfaceEn: 'Future',
          provenance: 'future-provenance',
        }),
      ]),
      emptyManualTerms,
    )

    await renderAppWithSession({ initialPath: TAB_PATH })

    expect(rowOf(/Future/)).toHaveTextContent('future-provenance')
  })

  it('잔량 3축을 각각 세어 칩에 보인다', async () => {
    server.use(
      glossaryResponse([
        ...Array.from({ length: 14 }, (_, index) =>
          entry(`21:term:r${index}`, { needsReview: true }),
        ),
        ...Array.from({ length: 6 }, (_, index) =>
          entry(`21:term:m${index}`, { displayKo: null }),
        ),
        ...Array.from({ length: 3 }, (_, index) =>
          entry(`21:term:p${index}`, {
            correctionPending: true,
            pendingDisplayKo: '후 값',
          }),
        ),
      ]),
      emptyManualTerms,
    )

    await renderAppWithSession({ initialPath: TAB_PATH })

    expect(
      await screen.findByRole('button', { name: '검수 필요 14' }),
    ).toBeInTheDocument()
    expect(
      screen.getByRole('button', { name: '표기 미확보 6' }),
    ).toBeInTheDocument()
    expect(
      screen.getByRole('button', { name: '소화 대기 3' }),
    ).toBeInTheDocument()
  })

  it('철회된 행은 검수 필요 계수에서 빠진다', async () => {
    server.use(
      glossaryResponse([
        entry('21:term:a', { needsReview: true }),
        entry('21:term:b', {
          needsReview: true,
          isWithdrawn: true,
          withdrawnBy: '김민우',
          withdrawnAt: '2026-08-25T11:58:39Z',
          withdrawReason: '이름이 아닌 서술구',
        }),
      ]),
      emptyManualTerms,
    )

    await renderAppWithSession({ initialPath: TAB_PATH })

    expect(
      await screen.findByRole('button', { name: '검수 필요 1' }),
    ).toBeInTheDocument()
  })

  it('철회된 행에 걸린 교정 명령도 소화 대기로 센다', async () => {
    server.use(
      glossaryResponse([
        entry('21:term:a', {
          isWithdrawn: true,
          withdrawnBy: '김민우',
          withdrawnAt: '2026-08-25T11:58:39Z',
          withdrawReason: '이름이 아닌 서술구',
          correctionPending: true,
          pendingDisplayKo: '되살릴 표기',
        }),
      ]),
      emptyManualTerms,
    )

    await renderAppWithSession({ initialPath: TAB_PATH })

    expect(
      await screen.findByRole('button', { name: '소화 대기 1' }),
    ).toBeInTheDocument()
  })

  it('칩을 누르면 그 모수의 행만 남고 계수와 행 수가 일치한다', async () => {
    const user = userEvent.setup()
    server.use(
      glossaryResponse([
        entry('21:term:a', { surfaceEn: 'Alpha', needsReview: true }),
        entry('21:term:b', { surfaceEn: 'Beta', needsReview: true }),
        entry('21:term:c', { surfaceEn: 'Gamma' }),
      ]),
      emptyManualTerms,
    )

    await renderAppWithSession({ initialPath: TAB_PATH })
    await user.click(await screen.findByRole('button', { name: '검수 필요 2' }))

    const rows = within(entryTable()).getAllByRole('row').slice(1)
    expect(rows).toHaveLength(2)
    expect(screen.queryByRole('row', { name: /Gamma/ })).not.toBeInTheDocument()
  })

  it('상태·인물 여부·검색을 함께 걸 수 있다', async () => {
    const user = userEvent.setup()
    server.use(
      glossaryResponse([
        entry('21:term:a', {
          surfaceEn: 'Marines',
          isPerson: false,
          needsReview: true,
        }),
        entry('21:character:b', {
          surfaceEn: 'Marine Captain',
          isPerson: true,
          needsReview: true,
        }),
        entry('21:term:c', { surfaceEn: 'Grand Line', isPerson: false }),
      ]),
      emptyManualTerms,
    )

    await renderAppWithSession({ initialPath: TAB_PATH })
    await user.click(await screen.findByRole('button', { name: '검수 필요 2' }))
    await user.click(screen.getByRole('button', { name: '비인물 용어' }))
    await user.type(
      screen.getByRole('searchbox', { name: '표면 · 표기 검색' }),
      'marin',
    )

    const rows = within(entryTable()).getAllByRole('row').slice(1)
    expect(rows).toHaveLength(1)
    expect(rows[0]).toHaveTextContent('Marines')
  })

  it('한글 조합 중에는 입력값을 유지하고 주소는 조합이 끝난 뒤에만 바뀐다', async () => {
    server.use(
      glossaryResponse([entry('21:term:a', { surfaceEn: 'Alpha' })]),
      emptyManualTerms,
    )

    const { router } = await renderAppWithSession({ initialPath: TAB_PATH })
    const input = screen.getByRole('searchbox', { name: '표면 · 표기 검색' })

    // IME 조합 — compositionstart 뒤 자모가 차례로 들어온다.
    fireEvent.compositionStart(input)
    fireEvent.change(input, { target: { value: 'ㄴ' } })
    fireEvent.change(input, { target: { value: '나' } })

    expect(input).toHaveValue('나')
    expect(router.state.location.search).not.toHaveProperty('q', '나')

    fireEvent.compositionEnd(input, { target: { value: '나' } })

    await waitFor(() => {
      expect(router.state.location.search).toHaveProperty('q', '나')
    })
    expect(input).toHaveValue('나')
  })

  it('필터를 바꿔도 서버를 다시 부르지 않는다', async () => {
    const user = userEvent.setup()
    let requestCount = 0
    server.use(
      glossaryResponse(
        [
          entry('21:term:a', { surfaceEn: 'Alpha', needsReview: true }),
          entry('21:term:b', { surfaceEn: 'Beta' }),
        ],
        () => {
          requestCount += 1
        },
      ),
      emptyManualTerms,
    )

    await renderAppWithSession({ initialPath: TAB_PATH })
    const countAfterLoad = requestCount

    await user.click(await screen.findByRole('button', { name: '검수 필요 1' }))
    await user.click(screen.getByRole('button', { name: '인물' }))

    expect(requestCount).toBe(countAfterLoad)
  })

  it('좁히기가 주소에 남아 새로고침해도 같은 화면이 선다', async () => {
    server.use(
      glossaryResponse([
        entry('21:term:a', { surfaceEn: 'Alpha', needsReview: true }),
        entry('21:term:b', { surfaceEn: 'Beta' }),
      ]),
      emptyManualTerms,
    )

    // 새로고침 = 그 주소에서 라우터를 새로 세우는 것이다(test-utils 규약).
    await renderAppWithSession({
      initialPath: `${TAB_PATH}?status=review&person=all&q=&page=1`,
    })

    const rows = within(entryTable()).getAllByRole('row').slice(1)
    expect(rows).toHaveLength(1)
    expect(rows[0]).toHaveTextContent('Alpha')
  })

  it('주소의 좁히기 값이 어긋나면 기본값으로 접히고 화면이 산다', async () => {
    server.use(
      glossaryResponse([
        entry('21:term:a', { surfaceEn: 'Alpha', needsReview: true }),
        entry('21:term:b', { surfaceEn: 'Beta' }),
      ]),
      emptyManualTerms,
    )

    await renderAppWithSession({
      initialPath: `${TAB_PATH}?status=xxx&page=-3`,
    })

    expect(within(entryTable()).getAllByRole('row').slice(1)).toHaveLength(2)
    const statusGroup = screen.getByRole('group', { name: '상태 좁히기' })
    expect(
      within(statusGroup).getByRole('button', { name: '전체' }),
    ).toHaveAttribute('aria-pressed', 'true')
  })

  it('검수 필요 사유를 자동 산출 표기와 정본 모순으로 갈라 보인다', async () => {
    server.use(
      glossaryResponse([
        entry('21:term:auto', {
          surfaceEn: 'Auto',
          provenance: 'llm-generated',
          needsReview: true,
        }),
        entry('21:term:canon', {
          surfaceEn: 'Canon',
          provenance: 'exact-match',
          needsReview: true,
          canonConflict: '수렴본',
        }),
      ]),
      emptyManualTerms,
    )

    await renderAppWithSession({ initialPath: TAB_PATH })

    expect(rowOf(/Auto/)).toHaveTextContent('사유 — 자동 산출 표기')
    expect(rowOf(/Canon/)).toHaveTextContent(
      '정본 모순 — 관측된 수렴본 「수렴본」',
    )
    expect(rowOf(/Auto/)).not.toHaveTextContent('정본 모순')
  })

  it('두 사유를 다 가진 행은 둘 다 보이고 고쳐도 안 풀릴 수 있음을 적는다', async () => {
    server.use(
      glossaryResponse([
        entry('21:term:both', {
          surfaceEn: 'Both',
          provenance: 'llm-generated',
          needsReview: true,
          canonConflict: '쉘즈타운',
        }),
      ]),
      emptyManualTerms,
    )

    await renderAppWithSession({ initialPath: TAB_PATH })

    const row = rowOf(/Both/)
    expect(row).toHaveTextContent('자동 산출 표기')
    expect(row).toHaveTextContent('정본 모순 — 관측된 수렴본 「쉘즈타운」')
    expect(row).toHaveTextContent(
      '이 행의 표기를 고쳐도 풀리지 않을 수 있습니다',
    )
  })

  it('한 쪽에 50행을 그리고 쪽을 옮길 수 있으며 필터를 바꾸면 첫 쪽으로 돌아간다', async () => {
    const user = userEvent.setup()
    server.use(
      glossaryResponse(
        Array.from({ length: 132 }, (_, index) =>
          entry(`21:term:t${String(index).padStart(3, '0')}`, {
            surfaceEn: `Term ${String(index).padStart(3, '0')}`,
            needsReview: index < 4,
          }),
        ),
      ),
      emptyManualTerms,
    )

    await renderAppWithSession({ initialPath: TAB_PATH })

    expect(within(entryTable()).getAllByRole('row').slice(1)).toHaveLength(50)
    expect(screen.getByText('1 / 3')).toBeInTheDocument()

    await user.click(screen.getByRole('button', { name: '다음' }))
    expect(screen.getByText('2 / 3')).toBeInTheDocument()

    await user.click(screen.getByRole('button', { name: '검수 필요 4' }))
    expect(screen.getByText('1 / 1')).toBeInTheDocument()
    expect(within(entryTable()).getAllByRole('row').slice(1)).toHaveLength(4)
  })

  it('등재 0건과 좁힌 결과 0건의 문면을 가른다', async () => {
    const user = userEvent.setup()
    server.use(
      glossaryResponse([entry('21:term:a', { surfaceEn: 'Alpha' })]),
      emptyManualTerms,
    )

    await renderAppWithSession({ initialPath: TAB_PATH })
    await user.click(await screen.findByRole('button', { name: '검수 필요 0' }))

    expect(screen.getByText('조건에 맞는 표기가 없습니다')).toBeInTheDocument()
    expect(screen.queryByText('등재가 없습니다')).not.toBeInTheDocument()
  })

  it('등재가 하나도 없으면 등재가 없다고 말한다', async () => {
    server.use(glossaryResponse([]), emptyManualTerms)

    await renderAppWithSession({ initialPath: TAB_PATH })

    expect(await screen.findByText('등재가 없습니다')).toBeInTheDocument()
  })
})
