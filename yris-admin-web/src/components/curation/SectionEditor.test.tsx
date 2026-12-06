import { afterEach, describe, expect, it } from 'vitest'
import { screen, waitFor, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { http, HttpResponse } from 'msw'
import { MOCK_POSTER_HAIKYU, resetCurationMocks } from '@/mocks/handlers'
import { server } from '@/mocks/server'
import { renderAppWithSession } from '@/test/test-utils'

/**
 * 섹션 편집기·작품 구성 (SPEC 케이스 11~20).
 *
 * 목이 조작을 실제로 반영하므로 저장·생성은 목 상태를 그대로 쓰고, 요청 본문이 궁금한
 * 케이스에서만 핸들러를 덮어 본문을 모은다.
 */

interface SectionRequestBody {
  slug: string
  title: { ko: string; en: string | null }
  items: { animeId: number }[]
}

/** 저장 요청 본문을 순서대로 모은다 — 목의 저장 동작은 그대로 살려 둔다. */
function recordSaveRequests() {
  const bodies: SectionRequestBody[] = []
  server.use(
    http.put('*/v1/curations/:sectionId', async ({ request }) => {
      bodies.push((await request.json()) as SectionRequestBody)
      return new HttpResponse(null, { status: 200 })
    }),
  )
  return bodies
}

function sectionRow(title: string) {
  return screen.getByRole('button', { name: `${title} 편집` })
}

async function openEditor(title: string) {
  const user = userEvent.setup()
  const app = await renderAppWithSession({ initialPath: '/curation' })
  await screen.findByRole('heading', {
    level: 1,
    name: '메인화면 큐레이션 설정',
  })
  await screen.findByRole('button', { name: `${title} 순서 이동` })
  await user.click(sectionRow(title))
  await screen.findByRole('textbox', { name: '제목(한국어)' })
  return { user, ...app }
}

function editor() {
  return within(screen.getByRole('region', { name: '섹션 편집기' }))
}

function previewModeButton(label: string) {
  return within(
    screen.getByRole('region', { name: '메인 미리보기' }),
  ).getByRole('button', { name: label })
}

/** 메인 미리보기에서 그 섹션의 카드 줄. */
async function previewRail(title: string) {
  return within(
    screen.getByRole('region', { name: '메인 미리보기' }),
  ).findByRole('region', { name: `${title} 카드 줄` })
}

function titleKoInput() {
  return screen.getByRole('textbox', { name: '제목(한국어)' })
}

afterEach(() => {
  resetCurationMocks()
})

describe('<SectionEditor />', () => {
  it('섹션을 고르면 두 언어 입력에 저장된 값이 실려 열린다', async () => {
    await openEditor('이번 주 신작 픽')

    expect(titleKoInput()).toHaveValue('이번 주 신작 픽')
    expect(screen.getByRole('textbox', { name: '제목(영문)' })).toHaveValue(
      'Weekly Picks',
    )
    expect(
      screen.getByRole('textbox', { name: '보조 문구(한국어)' }),
    ).toHaveValue('이번 주에 새로 올라온 작품 중에서')
  })

  it('게시 중 섹션이면 저장 즉시 반영 안내와 스포일러 주의를 상시 표시한다', async () => {
    await openEditor('이번 주 신작 픽')

    expect(
      editor().getByText(
        '게시 중인 섹션입니다 — 저장하면 바로 메인에 반영됩니다',
      ),
    ).toBeInTheDocument()
    expect(
      editor().getByText(
        '제목·부제·추천 이유에 스포일러를 넣지 마세요 — 시스템이 걸러 주지 않습니다',
      ),
    ).toBeInTheDocument()
  })

  it('제목 한국어가 상한을 넘으면 인라인 오류를 띄우고 저장을 막는다', async () => {
    const { user } = await openEditor('이번 주 신작 픽')

    await user.clear(titleKoInput())
    await user.click(titleKoInput())
    await user.paste('가'.repeat(31))

    expect(
      editor().getByText(
        '제목(한국어) 길이 상한을 넘었습니다 — 30자 이내로 줄이세요',
      ),
    ).toBeInTheDocument()
    expect(editor().getByRole('button', { name: '저장' })).toBeDisabled()
  })

  it('게시 중 섹션은 슬러그 입력과 삭제를 잠그고 사유를 보인다', async () => {
    await openEditor('이번 주 신작 픽')

    expect(screen.getByRole('textbox', { name: '슬러그' })).toBeDisabled()
    expect(editor().getByRole('button', { name: '섹션 삭제' })).toBeDisabled()
    expect(
      editor().getByText(
        '게시 중에는 슬러그를 바꿀 수 없습니다 — 보관 후 수정하세요',
      ),
    ).toBeInTheDocument()
    expect(
      editor().getByText(
        '게시 중인 섹션은 삭제할 수 없습니다 — 보관 후 삭제하세요',
      ),
    ).toBeInTheDocument()
  })

  it('저장하지 않은 편집을 두고 다른 섹션을 열면 확인을 받고, 취소하면 그대로 머문다', async () => {
    const { user } = await openEditor('이번 주 신작 픽')

    await user.type(titleKoInput(), ' 수정')
    await user.click(sectionRow('여름 명작선'))

    expect(
      await screen.findByText(
        '저장하지 않은 변경이 있습니다 — 버리고 이동할까요?',
      ),
    ).toBeInTheDocument()

    await user.click(screen.getByRole('button', { name: '취소' }))

    expect(titleKoInput()).toHaveValue('이번 주 신작 픽 수정')
  })

  it('확인하면 편집을 버리고 고른 섹션으로 이동한다', async () => {
    const { user } = await openEditor('이번 주 신작 픽')

    await user.type(titleKoInput(), ' 수정')
    await user.click(sectionRow('여름 명작선'))
    await user.click(await screen.findByRole('button', { name: '버리고 이동' }))

    await waitFor(() => expect(titleKoInput()).toHaveValue('여름 명작선'))
  })

  it('저장하면 입력값을 실어 보내고 저장된 상태로 돌아온다', async () => {
    const bodies = recordSaveRequests()
    const { user } = await openEditor('이번 주 신작 픽')

    await user.type(titleKoInput(), ' 개정')
    expect(editor().getByText('저장하지 않은 변경이 있습니다')).toBeVisible()

    await user.click(editor().getByRole('button', { name: '저장' }))

    await waitFor(() => expect(bodies).toHaveLength(1))
    expect(bodies[0].title.ko).toBe('이번 주 신작 픽 개정')
    expect(await editor().findByText('저장된 상태입니다')).toBeInTheDocument()
  })

  it('새 큐레이션을 만들면 그 섹션으로 편집기가 열린다', async () => {
    const user = userEvent.setup()
    await renderAppWithSession({ initialPath: '/curation' })
    await screen.findByRole('button', { name: '이번 주 신작 픽 순서 이동' })

    await user.click(screen.getByRole('button', { name: '새 큐레이션' }))

    await waitFor(() => expect(titleKoInput()).toHaveValue('새 큐레이션'))
    expect(editor().getByText('보관')).toBeInTheDocument()
  })

  it('섹션이 상한만큼 있으면 생성을 막고 상한을 안내한다', async () => {
    server.use(
      http.get('*/v1/curations', () =>
        HttpResponse.json({
          sections: Array.from({ length: 20 }, (_, index) => ({
            sectionId: index + 1,
            slug: `section-${index + 1}`,
            title: { ko: `섹션 ${index + 1}`, en: null },
            subtitle: { ko: null, en: null },
            publishedOrder: null,
            updatedAt: '2026-08-12T19:58:00+09:00',
            items: [],
          })),
        }),
      ),
    )
    const user = userEvent.setup()
    await renderAppWithSession({ initialPath: '/curation' })
    await screen.findByRole('button', { name: '섹션 1 순서 이동' })

    await user.click(screen.getByRole('button', { name: '새 큐레이션' }))

    expect(
      await screen.findByText('섹션은 최대 20개입니다'),
    ).toBeInTheDocument()
    expect(
      screen.queryByRole('textbox', { name: '제목(한국어)' }),
    ).not.toBeInTheDocument()
  })

  it('닫힌 작품은 검색 결과와 추가된 행 양쪽에 미노출 배지를 단다', async () => {
    const { user } = await openEditor('이번 주 신작 픽')

    await user.type(screen.getByRole('textbox', { name: '작품 검색' }), '봇치')
    const suggestion = await screen.findByRole('button', {
      name: '봇치 더 록! 추가',
    })
    expect(within(suggestion).getByText('메인 미노출')).toBeInTheDocument()

    await user.click(suggestion)

    const rows = within(screen.getByRole('list', { name: '작품 구성 목록' }))
    expect(rows.getByText('메인 미노출')).toBeInTheDocument()
    expect(
      rows.getByText('작품이 닫혀 있어 메인에서 이 카드만 빠집니다'),
    ).toBeInTheDocument()
  })

  it('검색으로 고른 작품의 포스터가 저장 전부터 행과 선택 섹션 미리보기에 보인다', async () => {
    const { user } = await openEditor('이번 주 신작 픽')

    await user.type(
      screen.getByRole('textbox', { name: '작품 검색' }),
      '하이큐',
    )
    await user.click(
      await screen.findByRole('button', { name: '하이큐!! 추가' }),
    )

    const list = screen.getByRole('list', { name: '작품 구성 목록' })
    expect(
      list.querySelector(`img[src="${MOCK_POSTER_HAIKYU}"]`),
    ).toBeInTheDocument()
    // 「선택 섹션」 미리보기는 저장 전 편집 상태를 그린다 — 게시 중인 다른 섹션의 같은 작품 카드와 섞이지 않게 그 섹션 줄 안에서 본다.
    await user.click(previewModeButton('선택 섹션'))
    const rail = await previewRail('이번 주 신작 픽')
    expect(
      rail.querySelector(`img[src="${MOCK_POSTER_HAIKYU}"]`),
    ).toBeInTheDocument()
  })

  it('표지 없이 들어간 작품도 저장하면 다시 읽은 포스터가 행과 미리보기에 채워진다', async () => {
    // 표지를 싣지 않던 서버 — 추가할 때는 자리표시로 들어간다.
    server.use(
      http.get('*/v1/anime/search', () =>
        HttpResponse.json({
          items: [{ animeId: 99, displayTitle: '하이큐!!', isOpened: true }],
        }),
      ),
    )
    const { user } = await openEditor('이번 주 신작 픽')
    await user.type(
      screen.getByRole('textbox', { name: '작품 검색' }),
      '하이큐',
    )
    await user.click(
      await screen.findByRole('button', { name: '하이큐!! 추가' }),
    )
    await user.click(previewModeButton('선택 섹션'))
    const list = screen.getByRole('list', { name: '작품 구성 목록' })
    const rail = await previewRail('이번 주 신작 픽')
    expect(
      list.querySelector(`img[src="${MOCK_POSTER_HAIKYU}"]`),
    ).not.toBeInTheDocument()
    expect(
      rail.querySelector(`img[src="${MOCK_POSTER_HAIKYU}"]`),
    ).not.toBeInTheDocument()

    await user.click(editor().getByRole('button', { name: '저장' }))

    await waitFor(() =>
      expect(
        list.querySelector(`img[src="${MOCK_POSTER_HAIKYU}"]`),
      ).toBeInTheDocument(),
    )
    expect(
      (await previewRail('이번 주 신작 픽')).querySelector(
        `img[src="${MOCK_POSTER_HAIKYU}"]`,
      ),
    ).toBeInTheDocument()
    expect(editor().getByText('저장된 상태입니다')).toBeInTheDocument()
  })

  it('이미 있는 작품을 다시 추가하면 거부하고 사유를 안내한다', async () => {
    const { user } = await openEditor('이번 주 신작 픽')
    const composer = within(
      screen.getByRole('list', { name: '작품 구성 목록' }),
    )
    expect(composer.getAllByRole('listitem')).toHaveLength(3)

    await user.type(
      screen.getByRole('textbox', { name: '작품 검색' }),
      '스파이',
    )
    await user.click(
      await screen.findByRole('button', { name: '스파이 패밀리 추가' }),
    )

    expect(
      await screen.findByText('이미 이 섹션에 있는 작품입니다'),
    ).toBeInTheDocument()
    expect(
      within(screen.getByRole('list', { name: '작품 구성 목록' })).getAllByRole(
        'listitem',
      ),
    ).toHaveLength(3)
  })

  it('보관 섹션의 슬러그가 이미 쓰이는 값이면 저장이 거절된 사유를 보인다', async () => {
    const { user } = await openEditor('여름 명작선')
    const slug = screen.getByRole('textbox', { name: '슬러그' })

    await user.clear(slug)
    await user.type(slug, 'weekly-picks')
    await user.click(editor().getByRole('button', { name: '저장' }))

    expect(
      await editor().findByText('이미 사용 중인 슬러그입니다'),
    ).toBeInTheDocument()
  })

  it('편집하던 섹션이 이미 사라졌으면 편집기를 닫고 목록을 다시 읽는다', async () => {
    const { user } = await openEditor('이번 주 신작 픽')
    server.use(
      http.put('*/v1/curations/:sectionId', () =>
        HttpResponse.json(
          { type: 'not-found', title: 'Section not found', status: 404 },
          { status: 404 },
        ),
      ),
    )

    await user.type(titleKoInput(), ' 개정')
    await user.click(editor().getByRole('button', { name: '저장' }))

    expect(
      await screen.findByText(
        '섹션을 찾을 수 없습니다 — 목록을 새로고침했습니다',
      ),
    ).toBeInTheDocument()
    expect(
      screen.queryByRole('textbox', { name: '제목(한국어)' }),
    ).not.toBeInTheDocument()
  })

  it('작품 순서를 바꾸고 제거한 결과를 저장 본문에 싣는다', async () => {
    const bodies = recordSaveRequests()
    const { user } = await openEditor('이번 주 신작 픽')

    await user.click(
      screen.getByRole('button', { name: '스파이 패밀리 순서 이동' }),
    )
    await user.keyboard('{ArrowUp}')
    await user.click(
      screen.getByRole('button', { name: '리코리스 리코일 제거' }),
    )
    await user.click(editor().getByRole('button', { name: '저장' }))

    await waitFor(() => expect(bodies).toHaveLength(1))
    expect(bodies[0].items.map((item) => item.animeId)).toStrictEqual([23, 31])
    expect(
      editor().getByText(
        '제거하면 추천 이유도 함께 삭제됩니다 — 다시 추가하면 새로 작성합니다',
      ),
    ).toBeInTheDocument()
  })
})
