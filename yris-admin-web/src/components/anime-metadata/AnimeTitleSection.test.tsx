import { beforeEach, describe, expect, it } from 'vitest'
import { screen, waitFor, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { HttpResponse, http } from 'msw'
import { server } from '@/mocks/server'
import { resetAnimeMetadataMocks } from '@/mocks/anime-metadata-handlers'
import { renderAppWithSession } from '@/test/test-utils'

/**
 * 작품 제목 영역 (SPEC-FDH-139-web 케이스 5·6·6b·10·13·14·15·16).
 *
 * 목 기본값이 이 영역의 정상 응답이라, 케이스가 요구하는 축만 `server.use()`로 갈아 끼운다.
 */

const TAB_PATH = '/anime/23/episodes'

const titleArea = () => screen.getByRole('region', { name: '작품 제목' })

function summaryResponse(
  ko: {
    value: string | null
    provenance: string | null
  },
  english: {
    english?: string | null
    englishServing?: string | null
    englishDiverged?: boolean
  } = {},
) {
  return http.get('*/v1/anime/:animeId/metadata', () =>
    HttpResponse.json({
      titles: {
        ko,
        native: '星の蒐集家',
        romaji: 'Hoshi no Shuushuuka',
        english: 'The Stargazers',
        englishServing: 'The Stargazers',
        englishDiverged: false,
        ...english,
      },
      pending: { titleKoMissing: 0, notApplied: 0, sourceMappingUnresolved: 0 },
      applyAvailable: true,
    }),
  )
}

const EMPTY_EPISODES = http.get('*/v1/anime/:animeId/metadata/episodes', () =>
  HttpResponse.json({ items: [], totalCount: 0, pendingCount: 0 }),
)

async function openTitleEditor() {
  await renderAppWithSession({ initialPath: TAB_PATH })
  await screen.findByRole('region', { name: '작품 제목' })
  await userEvent.click(
    within(titleArea()).getByRole('button', { name: '작품 한국어 제목 교정' }),
  )
}

describe('<AnimeTitleSection />', () => {
  beforeEach(() => {
    resetAnimeMetadataMocks()
  })

  it('한국어 제목에만 수집 방식 배지를 달고 나머지 3축은 펼쳐야 보인다', async () => {
    server.use(
      summaryResponse({ value: '별빛 수집가', provenance: 'collected' }),
    )

    await renderAppWithSession({ initialPath: TAB_PATH })
    const area = await screen.findByRole('region', { name: '작품 제목' })

    expect(within(area).getByText('별빛 수집가')).toBeInTheDocument()
    expect(within(area).getByText('자동 수집')).toBeInTheDocument()
    expect(within(area).queryByText('星の蒐集家')).not.toBeInTheDocument()

    await userEvent.click(
      within(area).getByRole('button', {
        name: '원어 · 로마자 · 영어 보기 — 읽기 전용',
      }),
    )
    expect(within(area).getByText('星の蒐集家')).toBeInTheDocument()
    expect(within(area).getByText('Hoshi no Shuushuuka')).toBeInTheDocument()
    expect(within(area).getByText('The Stargazers')).toBeInTheDocument()
  })

  it('비한국어 3축에는 입력칸을 두지 않고 이유를 설명에 적으며 영어 줄만 작품 관리로 보낸다', async () => {
    server.use(
      summaryResponse({ value: '별빛 수집가', provenance: 'collected' }),
    )

    await renderAppWithSession({ initialPath: TAB_PATH })
    const area = await screen.findByRole('region', { name: '작품 제목' })
    await userEvent.click(
      within(area).getByRole('button', {
        name: '원어 · 로마자 · 영어 보기 — 읽기 전용',
      }),
    )

    expect(within(area).queryAllByRole('textbox')).toHaveLength(0)
    expect(area).toHaveTextContent(
      '이 탭에서는 한국어 제목만 교정합니다 — 영어 제목은 작품 관리에서 고치고, 원어·로마자는 고치는 곳이 없습니다',
    )
    expect(within(area).getAllByText('교정할 수 없음')).toHaveLength(2)
    expect(
      within(area).getByRole('link', { name: '작품 관리에서 고치기' }),
    ).toHaveAttribute('href', '/anime/manage/23')
  })

  /** 케이스 6b — 갈림은 서버 판정을 그대로 그린다. 접힌 채로도 띠에 보인다. */
  it('영어가 갈리면 두 값과 갈림 칩을 그리고 접힘 띠에도 영어 갈림을 단다', async () => {
    server.use(
      summaryResponse(
        { value: '별빛 수집가', provenance: 'collected' },
        {
          english: 'The Stargazers',
          englishServing: 'Star Collectors',
          englishDiverged: true,
        },
      ),
    )

    await renderAppWithSession({ initialPath: TAB_PATH })
    const area = await screen.findByRole('region', { name: '작품 제목' })
    expect(within(area).getByText('영어 갈림')).toBeInTheDocument()

    await userEvent.click(
      within(area).getByRole('button', { name: /원어 · 로마자 · 영어 보기/ }),
    )
    expect(within(area).getByText('수집값 The Stargazers')).toBeInTheDocument()
    expect(
      within(area).getByText('운영 DB Star Collectors'),
    ).toBeInTheDocument()
    expect(within(area).getByText('갈림')).toBeInTheDocument()
  })

  it('영어가 갈리지 않으면 수집값 하나만 그리고 칩이 없다', async () => {
    server.use(
      summaryResponse({ value: '별빛 수집가', provenance: 'collected' }),
    )

    await renderAppWithSession({ initialPath: TAB_PATH })
    const area = await screen.findByRole('region', { name: '작품 제목' })
    await userEvent.click(
      within(area).getByRole('button', {
        name: '원어 · 로마자 · 영어 보기 — 읽기 전용',
      }),
    )

    expect(within(area).getByText('The Stargazers')).toBeInTheDocument()
    expect(within(area).queryByText('갈림')).not.toBeInTheDocument()
    expect(within(area).queryByText('영어 갈림')).not.toBeInTheDocument()
  })

  it('회차 축이 비어 있어도 한국어 제목 입력은 열린다', async () => {
    server.use(
      summaryResponse({ value: null, provenance: null }),
      EMPTY_EPISODES,
    )

    await renderAppWithSession({ initialPath: TAB_PATH })
    const area = await screen.findByRole('region', { name: '작품 제목' })

    expect(
      screen.getByText(
        '수집된 회차가 없습니다 — 가이드 생성 잡을 먼저 실행하세요',
      ),
    ).toBeInTheDocument()
    expect(
      within(area).getByRole('button', { name: '작품 한국어 제목 교정' }),
    ).toBeEnabled()
  })

  it('공백만 입력하면 요청을 보내지 않고 사유를 그린다', async () => {
    let callCount = 0
    server.use(
      summaryResponse({ value: '별빛 수집가', provenance: 'collected' }),
      http.put('*/v1/anime/:animeId/metadata/title-ko', () => {
        callCount += 1
        return new HttpResponse(null, { status: 200 })
      }),
    )

    await openTitleEditor()
    await userEvent.clear(within(titleArea()).getByRole('textbox'))
    await userEvent.type(within(titleArea()).getByRole('textbox'), '   ')
    await userEvent.click(
      within(titleArea()).getByRole('button', { name: '저장' }),
    )

    expect(
      screen.getByText('제목을 입력하세요 — 빈 값으로는 저장할 수 없습니다'),
    ).toBeInTheDocument()
    expect(callCount).toBe(0)
  })

  it('계약 거부는 사유만 그리고 재시도를 권하지 않는다', async () => {
    server.use(
      summaryResponse({ value: '별빛 수집가', provenance: 'collected' }),
      http.put('*/v1/anime/:animeId/metadata/title-ko', () =>
        HttpResponse.json(
          {
            type: 'contract-rejected',
            title: 'contract-rejected',
            status: 409,
            detail: 'rejected',
          },
          { status: 409 },
        ),
      ),
    )

    await openTitleEditor()
    await userEvent.type(within(titleArea()).getByRole('textbox'), ' 개정')
    await userEvent.click(
      within(titleArea()).getByRole('button', { name: '저장' }),
    )

    expect(
      await screen.findByText(
        '이 값을 계약이 받지 않았습니다 — 다시 시도해도 같습니다',
      ),
    ).toBeInTheDocument()
    expect(
      within(titleArea()).queryByRole('button', { name: '다시 시도' }),
    ).not.toBeInTheDocument()
  })

  it('절반 실패는 같은 값으로 다시 저장하라고 알린다', async () => {
    server.use(
      summaryResponse({ value: '별빛 수집가', provenance: 'collected' }),
      http.put('*/v1/anime/:animeId/metadata/title-ko', () =>
        HttpResponse.json(
          {
            type: 'upstream-unavailable',
            title: 'upstream-unavailable',
            status: 503,
            detail: 'serving write failed',
          },
          { status: 503 },
        ),
      ),
    )

    await openTitleEditor()
    await userEvent.type(within(titleArea()).getByRole('textbox'), ' 개정')
    await userEvent.click(
      within(titleArea()).getByRole('button', { name: '저장' }),
    )

    expect(
      await screen.findByText(
        '파이프라인에는 반영됐고 운영 DB 반영이 실패했습니다 — 같은 값으로 다시 저장하세요',
      ),
    ).toBeInTheDocument()
  })

  it('저장이 끝나면 탭바가 읽는 제목 조회까지 다시 읽는다', async () => {
    let headerCallCount = 0
    let titleKo = '별빛 수집가'
    server.use(
      http.get('*/v1/anime/:animeId', ({ params }) => {
        // 형제 리터럴 경로(search·registered)를 삼키지 않게 숫자 세그먼트만 응답한다.
        if (!/^\d+$/.test(String(params.animeId))) return undefined
        headerCallCount += 1
        return HttpResponse.json({
          animeId: 23,
          titleKo,
          titleNative: '星の蒐集家',
          titleRomaji: 'Hoshi no Shuushuuka',
          titleEnglish: 'The Stargazers',
        })
      }),
      http.get('*/v1/anime/:animeId/metadata', () =>
        HttpResponse.json({
          titles: {
            ko: { value: titleKo, provenance: 'collected' },
            native: '星の蒐集家',
            romaji: 'Hoshi no Shuushuuka',
            english: 'The Stargazers',
          },
          pending: {
            titleKoMissing: 0,
            notApplied: 0,
            sourceMappingUnresolved: 0,
          },
          applyAvailable: true,
        }),
      ),
      http.put('*/v1/anime/:animeId/metadata/title-ko', async ({ request }) => {
        const body = (await request.json()) as { value: string }
        titleKo = body.value
        return new HttpResponse(null, { status: 200 })
      }),
    )

    await openTitleEditor()
    const callsBeforeSave = headerCallCount
    await userEvent.type(within(titleArea()).getByRole('textbox'), ' 개정')
    await userEvent.click(
      within(titleArea()).getByRole('button', { name: '저장' }),
    )

    await waitFor(() =>
      expect(headerCallCount).toBeGreaterThan(callsBeforeSave),
    )
    expect(await screen.findAllByText('별빛 수집가 개정')).not.toHaveLength(0)
  })
})
