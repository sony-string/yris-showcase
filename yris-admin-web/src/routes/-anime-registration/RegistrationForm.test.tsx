import { afterEach, describe, expect, it, vi } from 'vitest'
import { HttpResponse, http } from 'msw'
import { screen, waitFor, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { server } from '@/mocks/server'
import { renderWithProviders } from '@/test/test-utils'
import { registerAnime } from '@/api/anime'
import { setPosterCanvas } from '@/components/poster/poster-export'
import type { PlotBasisEpisode } from '@/schemas/anime'
import { RegistrationForm } from './RegistrationForm'
import type { RegistrationFormValues } from './registration-form-state'

/**
 * 등록·설정 편집 폼 (SPEC-FDH-135-form §4 케이스 1~12).
 *
 * 목이 곧 계약 예시라, 실패 케이스도 전부 MSW 응답으로 만든다 — 컴포넌트에 실패를 주입하는
 * 통로를 따로 두지 않는다(그 통로는 실제 계약과 어긋나도 테스트가 통과한다).
 */

const FILLED: RegistrationFormValues = {
  wikiEntrypoint: 'onepiece.fandom.com',
  anilistMediaIds: [{ season: 1, mediaId: 21 }],
  tmdbSeriesId: '37854',
  blockSelection: ['episode-summary'],
  musicSource: 'wiki_catalog',
  sourceToggles: { subs: true, anilistImage: false },
  useSubtitle: false,
  subtitleBasis: { ordinals: [], fromOrdinal: null },
}

/** PUT을 가로채 요청 본문을 남긴다. */
function stubUpdate() {
  const bodies: unknown[] = []
  server.use(
    http.put('*/v1/anime/:animeId/registration', async ({ request }) => {
      bodies.push(await request.json())
      return HttpResponse.json({ animeId: 7, registrationPersisted: true })
    }),
  )
  return bodies
}

/** POST를 가로채 요청 본문과 호출 횟수를 남긴다. */
function stubRegister(
  response: Record<string, unknown> = {
    animeId: 7,
    registrationPersisted: true,
  },
  status = 200,
) {
  const bodies: unknown[] = []
  server.use(
    http.post('*/v1/anime', async ({ request }) => {
      bodies.push(await request.json())
      return HttpResponse.json(response, { status })
    }),
  )
  return bodies
}

/** 등록 모드에서 저장 가능한 최소 입력을 손으로 채운다 — 후보 조회 없이 저장까지 간다(NFR-1). */
async function fillMinimalCreateForm(user: ReturnType<typeof userEvent.setup>) {
  await user.type(screen.getByLabelText('위키 진입점'), 'onepiece.fandom.com')
  await user.type(screen.getByLabelText('AniList 미디어 ID'), '21')
  await user.type(screen.getByLabelText('시즌'), '1')
  await user.click(screen.getByRole('button', { name: 'AniList 식별자 추가' }))
  await user.type(screen.getByLabelText('TMDB 시리즈 ID'), '37854')
  await user.click(screen.getByRole('checkbox', { name: '회차 줄거리' }))
}

function save() {
  return screen.getByRole('button', { name: /^저장/ })
}

describe('RegistrationForm — 등록 모드', () => {
  /** 케이스 1 */
  it('필수 항목을 채워 저장하면 한 번 호출하고 발급된 식별자를 올린다', async () => {
    const bodies = stubRegister()
    const onRegistered = vi.fn()
    const user = userEvent.setup()
    renderWithProviders(
      <RegistrationForm mode="create" onRegistered={onRegistered} />,
    )

    await fillMinimalCreateForm(user)
    await user.click(save())

    expect(await screen.findByText('저장했습니다.')).toBeInTheDocument()
    expect(bodies).toHaveLength(1)
    expect(onRegistered).toHaveBeenCalledWith(7)
  })

  /** 케이스 2 — 커버는 편집 모드에만 있다(ARCH §6 D-6). 등록 시점엔 올릴 대상이 없다. */
  it('등록 모드에는 커버 입력이 없고 편집 모드에는 있다', () => {
    const { unmount } = renderWithProviders(<RegistrationForm mode="create" />)
    expect(
      screen.queryByRole('group', { name: '커버 2:3' }),
    ).not.toBeInTheDocument()
    unmount()

    renderWithProviders(
      <RegistrationForm mode="edit" animeId={7} initialValues={FILLED} />,
    )
    expect(screen.getByRole('group', { name: '커버 2:3' })).toBeInTheDocument()
  })

  /** 케이스 5 */
  it('형식 오류는 그 항목 옆에 붙고 서버를 부르지 않으며 다른 입력이 남는다', async () => {
    const bodies = stubRegister()
    const user = userEvent.setup()
    renderWithProviders(<RegistrationForm mode="create" />)

    await fillMinimalCreateForm(user)
    await user.clear(screen.getByLabelText('위키 진입점'))
    await user.type(
      screen.getByLabelText('위키 진입점'),
      'https://onepiece.fandom.com',
    )
    await user.click(save())

    expect(
      screen.getByText('호스트만 입력해 주세요 (스킴·경로·공백 불가).'),
    ).toBeInTheDocument()
    expect(bodies).toHaveLength(0)
    // 실패해도 값이 남는다 — 여기서 폼을 되감으면 사람이 전부 다시 넣는다(US-1.2).
    expect(screen.getByLabelText('TMDB 시리즈 ID')).toHaveValue(37854)
    expect(screen.getByRole('checkbox', { name: '회차 줄거리' })).toBeChecked()
  })

  /** 케이스 6-1 — 한 시즌에 식별자 여럿은 정상이다(파트 분할 시즌, SD-14). 목록은 시즌으로 묶어 그린다. */
  it('같은 시즌에 다른 식별자를 더 넣으면 시즌으로 묶어 보이고 저장이 통과한다', async () => {
    const bodies = stubRegister()
    const user = userEvent.setup()
    renderWithProviders(<RegistrationForm mode="create" />)

    await fillMinimalCreateForm(user)
    await user.type(screen.getByLabelText('AniList 미디어 ID'), '171630')
    await user.type(screen.getByLabelText('시즌'), '1')
    await user.click(
      screen.getByRole('button', { name: 'AniList 식별자 추가' }),
    )

    expect(screen.getByText('시즌 1 · 미디어 21, 171630')).toBeInTheDocument()

    await user.click(save())

    await screen.findByText('저장했습니다.')
    expect(bodies).toHaveLength(1)
    expect(
      (bodies[0] as { anilistMediaIds: unknown }).anilistMediaIds,
    ).toStrictEqual([
      { season: 1, mediaId: 21 },
      { season: 1, mediaId: 171630 },
    ])
  })

  /** 케이스 6-1b — 같은 (시즌, 식별자) 조합은 두 번 넣지 않는다(계약이 같은 쌍을 거부한다). */
  it('같은 시즌·미디어 ID 조합을 다시 넣어도 목록에 한 번만 남는다', async () => {
    const user = userEvent.setup()
    renderWithProviders(<RegistrationForm mode="create" />)

    await fillMinimalCreateForm(user)
    await user.type(screen.getByLabelText('AniList 미디어 ID'), '21')
    await user.type(screen.getByLabelText('시즌'), '1')
    await user.click(
      screen.getByRole('button', { name: 'AniList 식별자 추가' }),
    )

    expect(screen.getByText('시즌 1 · 미디어 21')).toBeInTheDocument()
    expect(
      screen.getAllByRole('button', { name: '미디어 21 제거' }),
    ).toHaveLength(1)
  })

  /** 케이스 6-2 */
  it('생성 블록이 하나도 없으면 저장이 막힌다', async () => {
    const bodies = stubRegister()
    const user = userEvent.setup()
    renderWithProviders(<RegistrationForm mode="create" />)

    await fillMinimalCreateForm(user)
    await user.click(screen.getByRole('checkbox', { name: '회차 줄거리' }))
    await user.click(save())

    expect(
      screen.getByText('생성 블록을 하나 이상 골라 주세요.'),
    ).toBeInTheDocument()
    expect(bodies).toHaveLength(0)
  })

  /** 케이스 6-3 — 원천 없이 삽입곡 블록을 고르면 잡은 완주하고 그 블록만 빈 채로 남는다(SD-5). */
  it('삽입곡 원천이 «없음»인데 삽입곡 블록을 고르면 막힌다', async () => {
    const bodies = stubRegister()
    const user = userEvent.setup()
    renderWithProviders(<RegistrationForm mode="create" />)

    await fillMinimalCreateForm(user)
    await user.click(screen.getByRole('checkbox', { name: '삽입곡' }))
    await user.selectOptions(screen.getByLabelText('삽입곡 원천'), 'none')
    await user.click(save())

    expect(
      screen.getByText(
        '삽입곡 원천이 «없음»이면 삽입곡 블록을 고를 수 없습니다.',
      ),
    ).toBeInTheDocument()
    expect(bodies).toHaveLength(0)
  })

  /** 케이스 7 */
  it('조작 가능한 소스는 둘뿐이고 나머지는 잠긴 채 보이며 빠지는 것이 적혀 있다', async () => {
    const user = userEvent.setup()
    renderWithProviders(<RegistrationForm mode="create" />)

    const subs = screen.getByRole('checkbox', { name: /자막 수집/ })
    const anilistImage = screen.getByRole('checkbox', {
      name: /AniList 이미지 수집/,
    })
    expect(subs).toBeEnabled()
    expect(anilistImage).toBeEnabled()

    for (const locked of [
      '원작 위키 (Fandom)',
      'TMDB 회차 제목',
      '한국어 위키백과',
    ]) {
      const box = screen.getByRole('checkbox', {
        name: new RegExp(locked.replace(/[()]/g, '\\$&')),
      })
      expect(box).toBeDisabled()
      expect(box).toBeChecked()
    }

    await user.click(anilistImage)

    expect(anilistImage).not.toBeChecked()
    expect(
      screen.getByText('끄면 캐릭터 이미지가 빠집니다.'),
    ).toBeInTheDocument()
  })

  /** 케이스 8 — 작품은 남았고 등록 설정만 안 실렸다(ARCH §6 D-2). 이동하면 이 표시가 사라진다. */
  it('registrationPersisted:false는 미완성 등록으로 그리고 재시도를 준다', async () => {
    stubRegister({ animeId: 9, registrationPersisted: false })
    const onRegistered = vi.fn()
    const user = userEvent.setup()
    renderWithProviders(
      <RegistrationForm mode="create" onRegistered={onRegistered} />,
    )

    await fillMinimalCreateForm(user)
    await user.click(save())

    expect(
      await screen.findByText('등록 설정이 실리지 않았습니다'),
    ).toBeInTheDocument()
    expect(
      screen.getByRole('button', { name: '등록 설정 다시 저장' }),
    ).toBeInTheDocument()
    expect(onRegistered).not.toHaveBeenCalled()
  })

  /** 케이스 9 — 같은 값을 다시 보내면 같은 거부라, 회수만 주고 재시도를 권하지 않는다. */
  it('계약 거부는 실려 온 식별자로 회수 경로를 준다', async () => {
    stubRegister(
      {
        type: 'registration-contract-rejected',
        title: 'registration-contract-rejected',
        status: 500,
        detail: 'contract rejected the payload',
        animeId: 11,
      },
      500,
    )
    const user = userEvent.setup()
    renderWithProviders(<RegistrationForm mode="create" />)

    await fillMinimalCreateForm(user)
    await user.click(save())

    expect(
      await screen.findByText('등록 설정이 거부됐습니다'),
    ).toBeInTheDocument()
    expect(screen.getByText(/작품 #11/)).toBeInTheDocument()
    expect(
      screen.getByRole('button', { name: '이 작품 삭제' }),
    ).toBeInTheDocument()
    expect(
      screen.queryByRole('button', { name: /다시 저장/ }),
    ).not.toBeInTheDocument()
  })

  /** 케이스 11 — 계약과 다른 응답은 조용히 통과하지 않는다(D-36). */
  it('응답이 스키마와 다르면 Zod가 throw 하고 화면은 실패로 남는다', async () => {
    stubRegister({ animeId: 'seven', registrationPersisted: true })
    const user = userEvent.setup()
    renderWithProviders(<RegistrationForm mode="create" />)

    await expect(
      registerAnime({
        wikiEntrypoint: 'onepiece.fandom.com',
        anilistMediaIds: [{ season: 1, mediaId: 21 }],
        tmdbSeriesId: 37854,
        blockSelection: ['episode-summary'],
        musicSource: 'wiki_catalog',
        sourceToggles: { subs: true, anilistImage: true },
        useSubtitle: false,
        subtitleBasis: { ordinals: [], fromOrdinal: null },
      }),
    ).rejects.toThrow()

    await fillMinimalCreateForm(user)
    await user.click(save())

    expect(await screen.findByRole('alert')).toHaveTextContent(
      '저장하지 못했습니다',
    )
  })

  /** 케이스 12 — 제목은 파이프라인이 채운다(PRD NFR-4). 등록자 이름은 서버가 세션에서 꺼낸다. */
  it('저장 본문에 작품 제목도 등록자 이름도 실리지 않는다', async () => {
    const bodies = stubRegister()
    const user = userEvent.setup()
    renderWithProviders(<RegistrationForm mode="create" />)

    await fillMinimalCreateForm(user)
    await user.click(save())

    await screen.findByText('저장했습니다.')
    expect(Object.keys(bodies[0] as object).toSorted()).toStrictEqual([
      'anilistMediaIds',
      'blockSelection',
      'musicSource',
      'sourceToggles',
      'subtitleBasis',
      'tmdbSeriesId',
      'useSubtitle',
      'wikiEntrypoint',
    ])
  })
})

describe('RegistrationForm — 편집 모드', () => {
  /** 케이스 3 — 편집에서도 식별자를 등록 모드와 같은 UI로 고친다(SD-15). */
  it('식별자를 고칠 수 있게 열고 후보 검색을 노출한다', () => {
    renderWithProviders(
      <RegistrationForm mode="edit" animeId={7} initialValues={FILLED} />,
    )

    expect(screen.getByText('시즌 1 · 미디어 21')).toBeInTheDocument()
    expect(screen.getByLabelText('작품 검색어')).toBeInTheDocument()
    expect(screen.getByLabelText('TMDB 시리즈 ID')).toHaveValue(37854)
  })

  /** 케이스 3-3 — 등록된 식별자는 검색 결과와 무관하게 «현재 목록» 박스에 전부 보인다. */
  it('등록된 AniList 식별자를 개수와 함께 현재 목록 박스에 그린다', () => {
    renderWithProviders(
      <RegistrationForm
        mode="edit"
        animeId={7}
        initialValues={{
          ...FILLED,
          anilistMediaIds: [
            { season: 1, mediaId: 21 },
            { season: 1, mediaId: 171630 },
            { season: 2, mediaId: 999 },
          ],
        }}
      />,
    )

    const current = screen.getByRole('group', {
      name: 'AniList 식별자 (현재 3개)',
    })
    expect(
      within(current).getByText('시즌 1 · 미디어 21, 171630'),
    ).toBeInTheDocument()
    expect(within(current).getByText('시즌 2 · 미디어 999')).toBeInTheDocument()
  })

  it('등록 모드에서 식별자가 없으면 현재 목록 박스가 «아직 없음»을 보인다', () => {
    renderWithProviders(<RegistrationForm mode="create" />)

    const current = screen.getByRole('group', {
      name: 'AniList 식별자 (현재 0개)',
    })
    expect(within(current).getByText('아직 없음')).toBeInTheDocument()
  })

  /** 케이스 3-1 — 추가만 있으면 경고 없이 저장한다. */
  it('식별자를 추가만 하면 모달 없이 PUT 본문에 실린다', async () => {
    const bodies = stubUpdate()
    const user = userEvent.setup()
    renderWithProviders(
      <RegistrationForm mode="edit" animeId={7} initialValues={FILLED} />,
    )

    await user.type(screen.getByLabelText('AniList 미디어 ID'), '171630')
    await user.type(screen.getByLabelText('시즌'), '1')
    await user.click(
      screen.getByRole('button', { name: 'AniList 식별자 추가' }),
    )
    await user.click(save())

    await screen.findByText('저장했습니다.')
    expect(screen.queryByRole('dialog')).not.toBeInTheDocument()
    expect(
      (bodies[0] as { anilistMediaIds: unknown }).anilistMediaIds,
    ).toStrictEqual([
      { season: 1, mediaId: 21 },
      { season: 1, mediaId: 171630 },
    ])
  })

  /** 케이스 3-2 — 기존 식별자를 빼면 경고 모달. 취소하면 서버를 부르지 않는다. */
  it('기존 식별자를 빼고 저장하면 경고 모달이 뜨고 취소하면 서버를 부르지 않는다', async () => {
    const bodies = stubUpdate()
    const user = userEvent.setup()
    renderWithProviders(
      <RegistrationForm
        mode="edit"
        animeId={7}
        initialValues={{
          ...FILLED,
          anilistMediaIds: [
            { season: 1, mediaId: 21 },
            { season: 1, mediaId: 171630 },
          ],
        }}
      />,
    )

    await user.click(screen.getByRole('button', { name: '미디어 171630 제거' }))
    await user.click(save())

    const dialog = await screen.findByRole('dialog')
    expect(
      within(dialog).getByText(/시즌 1 · 미디어 171630/),
    ).toBeInTheDocument()
    await user.click(within(dialog).getByRole('button', { name: '취소' }))

    expect(screen.queryByRole('dialog')).not.toBeInTheDocument()
    expect(bodies).toHaveLength(0)
  })

  /** 케이스 3-2 — 확인하면 뺀 채로 저장한다. */
  it('경고 모달을 확인하면 뺀 채로 저장한다', async () => {
    const bodies = stubUpdate()
    const user = userEvent.setup()
    renderWithProviders(
      <RegistrationForm
        mode="edit"
        animeId={7}
        initialValues={{
          ...FILLED,
          anilistMediaIds: [
            { season: 1, mediaId: 21 },
            { season: 1, mediaId: 171630 },
          ],
        }}
      />,
    )

    await user.click(screen.getByRole('button', { name: '미디어 171630 제거' }))
    await user.click(save())
    const dialog = await screen.findByRole('dialog')
    await user.click(
      within(dialog).getByRole('button', { name: '그래도 저장' }),
    )

    await screen.findByText('저장했습니다.')
    expect(
      (bodies[0] as { anilistMediaIds: unknown }).anilistMediaIds,
    ).toStrictEqual([{ season: 1, mediaId: 21 }])
  })

  /** 케이스 4 */
  it('바뀐 항목이 없으면 저장이 비활성이고, 한 곳만 바꿔도 열린다', async () => {
    const user = userEvent.setup()
    renderWithProviders(
      <RegistrationForm mode="edit" animeId={7} initialValues={FILLED} />,
    )

    expect(save()).toBeDisabled()

    await user.click(screen.getByRole('checkbox', { name: '연표' }))

    expect(save()).toBeEnabled()
  })

  /** 케이스 10 — 커버만 실패해도 나머지 설정은 이미 저장돼 있다. */
  it('커버만 실패하면 나머지는 저장됨으로 두고 커버만 재시도한다', async () => {
    server.use(
      http.put('*/v1/anime/:animeId/registration', () =>
        HttpResponse.json({ animeId: 7, registrationPersisted: true }),
      ),
      http.post('*/v1/anime/:animeId/cover', () =>
        HttpResponse.json(
          {
            type: 'cover-upload-failed',
            title: 'cover-upload-failed',
            status: 502,
            detail: 'image store is down',
          },
          { status: 502 },
        ),
      ),
    )
    const user = userEvent.setup()
    renderWithProviders(
      <RegistrationForm mode="edit" animeId={7} initialValues={FILLED} />,
    )

    // 원본을 읽고 그리는 부분만 대역이다 — jsdom에는 이미지 디코더도 캔버스도 없다.
    setPosterCanvas({
      measure: () => Promise.resolve({ width: 1000, height: 1500 }),
      encode: () =>
        Promise.resolve(new Blob([new Uint8Array(16)], { type: 'image/webp' })),
    })
    await user.upload(
      screen.getByLabelText('커버 파일'),
      new File([new Uint8Array([1, 2, 3])], 'cover.png', { type: 'image/png' }),
    )
    const dialog = await screen.findByRole('dialog', { name: '커버 자르기' })
    await user.click(within(dialog).getByRole('button', { name: '적용' }))
    await waitFor(() =>
      expect(screen.queryByRole('dialog')).not.toBeInTheDocument(),
    )
    await user.click(save())
    setPosterCanvas(undefined)

    expect(
      await screen.findByText('커버만 올리지 못했습니다'),
    ).toBeInTheDocument()
    expect(screen.getByText(/나머지 설정은 저장됐습니다/)).toBeInTheDocument()
    expect(
      screen.getByRole('button', { name: '커버 다시 올리기' }),
    ).toBeInTheDocument()
  })

  /** 서버가 항목을 특정한 4xx는 그 항목 옆에 붙는다 — 일반 배너로 뭉개지 않는다(§2). */
  it('서버 400은 응답 슬러그가 가리키는 항목에 붙는다', async () => {
    server.use(
      http.put('*/v1/anime/:animeId/registration', () =>
        HttpResponse.json(
          {
            type: 'invalid-wiki-entrypoint',
            title: 'invalid-wiki-entrypoint',
            status: 400,
            detail: 'host must not contain a scheme',
          },
          { status: 400 },
        ),
      ),
    )
    const user = userEvent.setup()
    renderWithProviders(
      <RegistrationForm mode="edit" animeId={7} initialValues={FILLED} />,
    )

    await user.type(screen.getByLabelText('위키 진입점'), 'x')
    await user.click(save())

    expect(
      await screen.findByText('위키 진입점 형식이 올바르지 않습니다.'),
    ).toBeInTheDocument()
    expect(screen.queryByText(/저장하지 못했습니다/)).not.toBeInTheDocument()
  })
})

/**
 * 작품 제목 (SPEC-FDH-135-form 케이스 17~28).
 *
 * 제목은 등록 설정과 다른 요청이다 — 그래서 요청 기록으로 «무엇이 몇 번 나갔나»를 본다.
 */
describe('RegistrationForm — 작품 제목', () => {
  afterEach(() => {
    server.events.removeAllListeners()
  })

  const titleGroup = () => screen.getByRole('group', { name: '작품 제목' })

  /** 나간 요청을 `METHOD 경로?쿼리`로 남긴다. */
  function recordRequests(): string[] {
    const seen: string[] = []
    server.events.on('request:start', ({ request }) => {
      const url = new URL(request.url)
      seen.push(`${request.method} ${url.pathname}${url.search}`)
    })
    return seen
  }

  function stubTitleSave(status = 200) {
    const bodies: unknown[] = []
    server.use(
      http.put(
        '*/v1/anime/:animeId/presentation/titles',
        async ({ params, request }) => {
          const body = (await request.json()) as {
            titleKo: string | null
            titleEn: string | null
          }
          bodies.push(body)
          if (status !== 200) {
            return HttpResponse.json(
              {
                type: 'upstream-unavailable',
                title: 'upstream-unavailable',
                status,
                detail: 'titleEn',
              },
              { status },
            )
          }
          return HttpResponse.json({
            animeId: Number(params.animeId),
            titleKo: body.titleKo,
            titleEn: body.titleEn,
            collectedTitleEn: null,
            titleEnDiverged: false,
            coverAssetUrl: null,
          })
        },
      ),
    )
    return bodies
  }

  function stubFetchedTitles(blocks: {
    anilist?: { status: 'ok' | 'failed'; titleEn: string | null }
    tmdb?: { status: 'ok' | 'failed'; titleKo: string | null }
  }) {
    server.use(
      http.get('*/v1/external-anime-titles', ({ request }) => {
        const params = new URL(request.url).searchParams
        return HttpResponse.json({
          anilist: params.has('anilistMediaId')
            ? (blocks.anilist ?? { status: 'ok', titleEn: null })
            : null,
          tmdb: params.has('tmdbSeriesId')
            ? (blocks.tmdb ?? { status: 'ok', titleKo: null })
            : null,
        })
      }),
    )
  }

  async function pickCandidates(user: ReturnType<typeof userEvent.setup>) {
    await user.type(screen.getByLabelText('작품 검색어'), 'One Piece')
    await user.click(screen.getByRole('button', { name: '후보 검색' }))
    await user.click(
      await screen.findByRole('checkbox', { name: 'ONE PIECE 선택' }),
    )
    await user.click(screen.getByRole('radio', { name: '원피스 선택' }))
  }

  async function fillRequired(user: ReturnType<typeof userEvent.setup>) {
    await user.type(screen.getByLabelText('위키 진입점'), 'onepiece.fandom.com')
    await user.click(screen.getByRole('checkbox', { name: '회차 줄거리' }))
  }

  async function addAnilist(
    user: ReturnType<typeof userEvent.setup>,
    mediaId: string,
    season: string,
  ) {
    await user.type(screen.getByLabelText('AniList 미디어 ID'), mediaId)
    await user.type(screen.getByLabelText('시즌'), season)
    await user.click(
      screen.getByRole('button', { name: 'AniList 식별자 추가' }),
    )
  }

  /** 케이스 17 — 불러온 값이 곧 적용된 제목이다. 따로 누르는 적용 단계가 없다. */
  it('등록 — 고른 식별자의 제목이 바로 채워지고 등록 뒤 그 값으로 제목을 저장한다', async () => {
    const registered = stubRegister()
    const titleBodies = stubTitleSave()
    const onRegistered = vi.fn()
    const user = userEvent.setup()
    renderWithProviders(
      <RegistrationForm mode="create" onRegistered={onRegistered} />,
    )

    await pickCandidates(user)
    expect(
      await within(titleGroup()).findByText('One Piece'),
    ).toBeInTheDocument()
    expect(await within(titleGroup()).findByText('원피스')).toBeInTheDocument()

    await fillRequired(user)
    await user.click(save())

    await waitFor(() => expect(onRegistered).toHaveBeenCalledWith(7))
    expect(registered).toHaveLength(1)
    expect(titleBodies).toStrictEqual([
      { titleKo: '원피스', titleEn: 'One Piece' },
    ])
  })

  /** 케이스 18 — 파이프라인이 작품 제목을 읽는 항목과 같아야 한다(SD-17). */
  it('불러올 AniList 항목은 고른 순서가 아니라 (시즌, 식별자) 첫 항목이다', async () => {
    const seen = recordRequests()
    const user = userEvent.setup()
    renderWithProviders(<RegistrationForm mode="create" />)

    await addAnilist(user, '171630', '2')
    await addAnilist(user, '21', '1')

    await within(titleGroup()).findByText('One Piece')
    const lookups = seen.filter((entry) =>
      entry.startsWith('GET /v1/external-anime-titles'),
    )
    expect(lookups.at(-1)).toBe(
      'GET /v1/external-anime-titles?anilistMediaId=21',
    )
  })

  /** 케이스 19 — 못 불러온 언어는 빈 칸이고 등록은 막지 않는다. */
  it('TMDB에 한국어가 없으면 빈 칸으로 두고 영어만 저장한다', async () => {
    stubFetchedTitles({
      anilist: { status: 'ok', titleEn: 'One Piece' },
      tmdb: { status: 'ok', titleKo: null },
    })
    stubRegister()
    const titleBodies = stubTitleSave()
    const user = userEvent.setup()
    renderWithProviders(<RegistrationForm mode="create" />)

    await pickCandidates(user)
    await within(titleGroup()).findByText('One Piece')
    expect(
      within(titleGroup()).getByText(
        '비어 있음 — 작품을 공개하려면 필요합니다',
      ),
    ).toBeInTheDocument()

    await fillRequired(user)
    await user.click(save())

    await waitFor(() =>
      expect(titleBodies).toStrictEqual([
        { titleKo: null, titleEn: 'One Piece' },
      ]),
    )
  })

  /** 케이스 20 */
  it('두 제목이 다 비면 제목 요청을 보내지 않는다', async () => {
    stubFetchedTitles({})
    const registered = stubRegister()
    const titleBodies = stubTitleSave()
    const onRegistered = vi.fn()
    const user = userEvent.setup()
    renderWithProviders(
      <RegistrationForm mode="create" onRegistered={onRegistered} />,
    )

    await pickCandidates(user)
    await fillRequired(user)
    await user.click(save())

    await waitFor(() => expect(onRegistered).toHaveBeenCalledWith(7))
    expect(registered).toHaveLength(1)
    expect(titleBodies).toHaveLength(0)
  })

  /** 케이스 21 — 제목만 고친 저장은 등록 설정을 덮어쓰지 않는다. */
  it('편집 — 제목을 눌러 고치면 저장이 켜지고 제목 요청만 나간다', async () => {
    const registrationBodies = stubUpdate()
    const titleBodies = stubTitleSave()
    const user = userEvent.setup()
    renderWithProviders(
      <RegistrationForm
        mode="edit"
        animeId={7}
        initialValues={FILLED}
        initialTitles={{ ko: '원피스', en: 'One Piece' }}
      />,
    )
    expect(save()).toBeDisabled()

    await user.click(screen.getByRole('button', { name: '영어 제목 수정' }))
    const input = screen.getByRole('textbox', { name: '영어 제목' })
    await user.clear(input)
    await user.type(input, 'ONE PIECE')
    expect(save()).toBeEnabled()

    await user.click(save())

    expect(await screen.findByText('저장했습니다.')).toBeInTheDocument()
    expect(titleBodies).toStrictEqual([{ titleKo: null, titleEn: 'ONE PIECE' }])
    expect(registrationBodies).toHaveLength(0)
    // 저장값이 새 기준이 된다 — 다시 «변경 없음»이다.
    expect(save()).toBeDisabled()
  })

  /** 케이스 22 — 사람이 고친 칸은 늦게 온 불러오기가 덮지 않는다(SD-18). */
  it('등록 — 고친 칸은 선택을 바꿔도 그대로이고 다름 안내만 뜬다', async () => {
    const user = userEvent.setup()
    renderWithProviders(<RegistrationForm mode="create" />)

    await pickCandidates(user)
    await within(titleGroup()).findByText('원피스')

    await user.click(screen.getByRole('button', { name: '한국어 제목 수정' }))
    const input = screen.getByRole('textbox', { name: '한국어 제목' })
    await user.clear(input)
    await user.type(input, '원피스 (TV)')
    await user.keyboard('{Enter}')

    await user.click(screen.getByRole('radio', { name: '원피스 실사판 선택' }))

    expect(
      await within(titleGroup()).findByText(
        '선택한 작품의 제목과 다름: 목 작품 111110',
      ),
    ).toBeInTheDocument()
    expect(within(titleGroup()).getByText('원피스 (TV)')).toBeInTheDocument()
    expect(within(titleGroup()).getByText('One Piece')).toBeInTheDocument()
  })

  /** 케이스 23·24 */
  it('편집 — 첫 AniList 항목을 바꿔도 제목은 그대로이고, 바꾸기를 누르면 칸만 바뀐다', async () => {
    const seen = recordRequests()
    const user = userEvent.setup()
    renderWithProviders(
      <RegistrationForm
        mode="edit"
        animeId={7}
        initialValues={FILLED}
        initialTitles={{ ko: '원피스', en: 'One Piece' }}
      />,
    )

    await addAnilist(user, '5', '1')

    expect(
      await within(titleGroup()).findByText(
        '선택한 작품의 제목과 다름: Mock Anime 5',
      ),
    ).toBeInTheDocument()
    expect(within(titleGroup()).getByText('One Piece')).toBeInTheDocument()

    const before = seen.length
    await user.click(
      within(titleGroup()).getByRole('button', { name: '이 제목으로 바꾸기' }),
    )
    expect(within(titleGroup()).getByText('Mock Anime 5')).toBeInTheDocument()
    expect(
      within(titleGroup()).queryByText(/선택한 작품의 제목과 다름/),
    ).not.toBeInTheDocument()
    expect(save()).toBeEnabled()
    expect(seen).toHaveLength(before)
  })

  it('편집 — 불러온 값이 지금 제목과 같으면 안내가 없다', async () => {
    const seen = recordRequests()
    const user = userEvent.setup()
    renderWithProviders(
      <RegistrationForm
        mode="edit"
        animeId={7}
        initialValues={FILLED}
        initialTitles={{ ko: '원피스', en: 'Mock Anime 5' }}
      />,
    )

    await addAnilist(user, '5', '1')

    await waitFor(() =>
      expect(seen).toContain('GET /v1/external-anime-titles?anilistMediaId=5'),
    )
    expect(
      within(titleGroup()).queryByText(/선택한 작품의 제목과 다름/),
    ).not.toBeInTheDocument()
  })

  /** 케이스 25 — 판정은 서버 값이다. */
  it('편집 — 갈림이면 영어 옆에 갈림 배지와 수집값을 보인다', () => {
    renderWithProviders(
      <RegistrationForm
        mode="edit"
        animeId={7}
        initialValues={FILLED}
        initialTitles={{ ko: '장송의 프리렌', en: 'Frieren' }}
        titleDivergence={{ collectedTitleEn: "Frieren: Beyond Journey's End" }}
      />,
    )

    expect(within(titleGroup()).getByText('갈림')).toBeInTheDocument()
    expect(
      within(titleGroup()).getByText(
        "파이프라인 수집값: Frieren: Beyond Journey's End",
      ),
    ).toBeInTheDocument()
  })

  /** 케이스 26 — 불러오기 실패는 저장을 막지 않는다(NFR-1). */
  it('AniList 불러오기가 실패하면 그 언어 옆에만 다시 불러오기를 보이고 칸은 그대로다', async () => {
    const user = userEvent.setup()
    renderWithProviders(
      <RegistrationForm
        mode="edit"
        animeId={7}
        initialValues={FILLED}
        initialTitles={{ ko: '원피스', en: 'One Piece' }}
      />,
    )

    // 목에서 AniList 999는 장애다.
    await addAnilist(user, '999', '0')

    expect(
      await within(titleGroup()).findByText('불러오지 못함'),
    ).toBeInTheDocument()
    expect(
      within(titleGroup()).getByRole('button', { name: '다시 불러오기' }),
    ).toBeInTheDocument()
    expect(within(titleGroup()).getByText('One Piece')).toBeInTheDocument()
    expect(save()).toBeEnabled()
  })

  /** 케이스 27 — 못 저장한 제목을 들고 편집 화면으로 간다. */
  it('등록 뒤 제목 저장이 실패하면 못 저장한 제목을 올린다', async () => {
    stubRegister()
    stubTitleSave(503)
    const onRegistered = vi.fn()
    const user = userEvent.setup()
    renderWithProviders(
      <RegistrationForm mode="create" onRegistered={onRegistered} />,
    )

    await pickCandidates(user)
    await within(titleGroup()).findByText('원피스')
    await within(titleGroup()).findByText('One Piece')
    await fillRequired(user)
    await user.click(save())

    await waitFor(() =>
      expect(onRegistered).toHaveBeenCalledWith(7, {
        ko: '원피스',
        en: 'One Piece',
      }),
    )
  })

  it('편집 화면이 못 저장한 제목을 들고 열리면 저장이 켜져 있고 안내가 뜬다', () => {
    renderWithProviders(
      <RegistrationForm
        mode="edit"
        animeId={7}
        initialValues={FILLED}
        initialTitles={{ ko: '', en: '' }}
        unsavedTitles={{ ko: '원피스', en: 'One Piece' }}
      />,
    )

    expect(within(titleGroup()).getByText('원피스')).toBeInTheDocument()
    expect(save()).toBeEnabled()
    expect(
      screen.getByText(
        '작품은 등록됐지만 제목을 저장하지 못했습니다 — 저장을 눌러 다시 시도하세요.',
      ),
    ).toBeInTheDocument()
  })

  /** 케이스 28 — 한국어만 저장됐을 수 있어 표시 정보를 다시 읽는다. */
  it('편집 — 제목 저장이 실패하면 고친 값을 두고 표시 정보를 한 번 다시 읽는다', async () => {
    stubTitleSave(503)
    const seen = recordRequests()
    const user = userEvent.setup()
    renderWithProviders(
      <RegistrationForm
        mode="edit"
        animeId={7}
        initialValues={FILLED}
        initialTitles={{ ko: '원피스', en: 'One Piece' }}
      />,
    )

    await user.click(screen.getByRole('button', { name: '영어 제목 수정' }))
    await user.type(screen.getByRole('textbox', { name: '영어 제목' }), ' (TV)')
    await user.click(save())

    expect(await screen.findByText('제목 저장 실패')).toBeInTheDocument()
    expect(within(titleGroup()).getByText('One Piece (TV)')).toBeInTheDocument()
    expect(save()).toBeEnabled()
    expect(
      seen.filter((entry) => entry === 'GET /v1/anime/7/presentation'),
    ).toHaveLength(1)
    expect(seen.some((entry) => entry.includes('/cover'))).toBe(false)
  })

  it('제목이 500자를 넘으면 그 칸에 사유를 붙이고 서버를 부르지 않는다', async () => {
    const titleBodies = stubTitleSave()
    const user = userEvent.setup()
    renderWithProviders(
      <RegistrationForm
        mode="edit"
        animeId={7}
        initialValues={FILLED}
        initialTitles={{ ko: '원피스', en: 'One Piece' }}
      />,
    )

    await user.click(screen.getByRole('button', { name: '한국어 제목 수정' }))
    const input = screen.getByRole('textbox', { name: '한국어 제목' })
    await user.clear(input)
    await user.click(input)
    await user.paste('가'.repeat(501))
    await user.click(save())

    expect(
      await within(titleGroup()).findByText('500자 이하로 적어 주세요.'),
    ).toBeInTheDocument()
    expect(titleBodies).toHaveLength(0)
  })
})

/**
 * 자막 보충·회차 지정 (SPEC-FDH-135-plot-basis-ui §4 케이스 1~4·6·8·9·12).
 *
 * 회차 목록의 표시 자체는 `PlotBasisEpisodeList.test.tsx`가 본다. 여기서 보는 것은 폼 값이 되어
 * 저장 본문에 실리는지와, 자막 수집과의 충돌을 어디에서 막는지다.
 */
describe('RegistrationForm — 자막 보충', () => {
  /** 120화 · 94화까지 원천이 정해진 작품 — 53화는 위키가 얇아 자막이다. */
  const EPISODES: PlotBasisEpisode[] = Array.from(
    { length: 120 },
    (_, index): PlotBasisEpisode => {
      const episodeOrdinal = index + 1
      if (episodeOrdinal > 94) {
        return {
          episodeOrdinal,
          state: 'pending',
          reason: null,
          wikiEnglishChars: null,
        }
      }
      return episodeOrdinal === 53
        ? {
            episodeOrdinal,
            state: 'subtitle',
            reason: 'thin_wiki_plot',
            wikiEnglishChars: 112,
          }
        : {
            episodeOrdinal,
            state: 'wiki',
            reason: 'wiki_plot_sufficient',
            wikiEnglishChars: 2400,
          }
    },
  )

  const SUBTITLE_ON: RegistrationFormValues = {
    ...FILLED,
    sourceToggles: { subs: true, anilistImage: false },
    useSubtitle: true,
    subtitleBasis: { ordinals: [], fromOrdinal: null },
  }

  const subtitleOption = () =>
    screen.getByRole('checkbox', { name: '얇은 회차는 자막으로 줄거리 만들기' })
  const subs = () => screen.getByRole('checkbox', { name: /자막 수집/ })
  const sourceGroup = () => screen.getByRole('group', { name: '수집 소스' })

  function renderEdit(initialValues: RegistrationFormValues) {
    return renderWithProviders(
      <RegistrationForm
        mode="edit"
        animeId={7}
        initialValues={initialValues}
        plotBasisEpisodes={EPISODES}
      />,
    )
  }

  /** 케이스 1 */
  it('하위 옵션을 켜면 회차 목록이 보이고 저장 본문에 실린다', async () => {
    const bodies = stubUpdate()
    const user = userEvent.setup()
    renderEdit(FILLED)

    expect(
      screen.queryByRole('group', { name: '회차 목록' }),
    ).not.toBeInTheDocument()

    await user.click(subtitleOption())

    expect(screen.getByRole('group', { name: '회차 목록' })).toBeInTheDocument()
    await user.click(save())
    await screen.findByText('저장했습니다.')
    expect(bodies[0]).toMatchObject({ useSubtitle: true })
  })

  it('ⓘ를 누르면 판정 기준 설명이 펼쳐진다', async () => {
    const user = userEvent.setup()
    renderEdit(FILLED)
    const help = screen.getByRole('button', { name: '자막 보충 설명' })

    expect(help).toHaveAttribute('aria-expanded', 'false')
    await user.click(help)

    expect(help).toHaveAttribute('aria-expanded', 'true')
    expect(
      screen.getByText(/위키 줄거리가 영어 1,500자 미만이면 자막으로 만듭니다/),
    ).toBeVisible()
  })

  /** 케이스 2 */
  it('자막 수집을 끄면 하위 옵션이 잠기고 체크는 그대로다', async () => {
    const user = userEvent.setup()
    renderEdit(SUBTITLE_ON)

    await user.click(subs())

    expect(subtitleOption()).toBeDisabled()
    expect(subtitleOption()).toBeChecked()
  })

  /** 케이스 3 */
  it('하위 옵션이 켜진 채 자막 수집을 끄고 저장하면 서버를 부르지 않고 옵션 옆에 사유를 붙인다', async () => {
    const bodies = stubUpdate()
    const user = userEvent.setup()
    renderEdit(SUBTITLE_ON)

    await user.click(subs())
    await user.click(save())

    expect(within(sourceGroup()).getByRole('alert')).toHaveTextContent(
      '자막으로 줄거리를 만들려면 자막 수집을 켜야 합니다.',
    )
    expect(bodies).toHaveLength(0)
  })

  /** 케이스 4 */
  it('서버가 subtitle-basis-requires-subs로 거부해도 같은 자리에 같은 문구다', async () => {
    server.use(
      http.put('*/v1/anime/:animeId/registration', () =>
        HttpResponse.json(
          {
            type: 'subtitle-basis-requires-subs',
            title: 'subtitle-basis-requires-subs',
            status: 400,
            detail: 'use_subtitle requires subs',
          },
          { status: 400 },
        ),
      ),
    )
    const user = userEvent.setup()
    renderEdit(FILLED)

    await user.click(subtitleOption())
    await user.click(save())

    expect(await within(sourceGroup()).findByRole('alert')).toHaveTextContent(
      '자막으로 줄거리를 만들려면 자막 수집을 켜야 합니다.',
    )
  })

  /** 케이스 6 */
  it('구간을 골라 자막으로 지정하면 수집 전 회차가 지정 목록으로 실린다', async () => {
    const bodies = stubUpdate()
    const user = userEvent.setup()
    renderEdit(SUBTITLE_ON)

    await user.click(screen.getByRole('button', { name: '101화 수집 전 자동' }))
    await user.keyboard('{Shift>}')
    await user.click(screen.getByRole('button', { name: '106화 수집 전 자동' }))
    await user.keyboard('{/Shift}')
    await user.click(
      within(
        screen.getByRole('radiogroup', { name: '수집 때 원천' }),
      ).getByRole('radio', { name: '자막' }),
    )

    expect(
      screen.getByRole('button', { name: '103화 수집 전 자막 지정' }),
    ).toBeInTheDocument()
    await user.click(save())
    await screen.findByText('저장했습니다.')
    expect(bodies[0]).toMatchObject({
      subtitleBasis: {
        ordinals: [101, 102, 103, 104, 105, 106],
        fromOrdinal: null,
      },
    })
  })

  it('지정한 구간을 다시 자동으로 돌리면 지정에서 빠진다', async () => {
    const bodies = stubUpdate()
    const user = userEvent.setup()
    renderEdit({
      ...SUBTITLE_ON,
      subtitleBasis: { ordinals: [101, 102, 103], fromOrdinal: null },
    })

    await user.click(
      screen.getByRole('button', { name: '102화 수집 전 자막 지정' }),
    )
    await user.click(
      within(
        screen.getByRole('radiogroup', { name: '수집 때 원천' }),
      ).getByRole('radio', { name: '자동' }),
    )
    await user.click(save())

    await screen.findByText('저장했습니다.')
    expect(bodies[0]).toMatchObject({
      subtitleBasis: { ordinals: [101, 103], fromOrdinal: null },
    })
  })

  /** 케이스 8 */
  it('끝 줄 「121화 이후」를 자막으로 두면 시작 회차가 실린다', async () => {
    const bodies = stubUpdate()
    const user = userEvent.setup()
    renderEdit(SUBTITLE_ON)

    await user.click(
      within(screen.getByRole('radiogroup', { name: '121화 이후' })).getByRole(
        'radio',
        { name: '자막' },
      ),
    )
    await user.click(save())

    await screen.findByText('저장했습니다.')
    expect(bodies[0]).toMatchObject({
      subtitleBasis: { ordinals: [], fromOrdinal: 121 },
    })
  })

  /** 케이스 9 */
  it('등록 화면은 「1화 이후」 한 줄만 있고 자막이면 1화부터 실린다', async () => {
    const bodies = stubRegister()
    const user = userEvent.setup()
    renderWithProviders(<RegistrationForm mode="create" />)

    await fillMinimalCreateForm(user)
    await user.click(subtitleOption())
    expect(
      screen.queryByRole('group', { name: '회차 목록' }),
    ).not.toBeInTheDocument()
    await user.click(
      within(screen.getByRole('radiogroup', { name: '1화 이후' })).getByRole(
        'radio',
        { name: '자막' },
      ),
    )
    await user.click(save())

    await screen.findByText('저장했습니다.')
    expect(bodies[0]).toMatchObject({
      useSubtitle: true,
      subtitleBasis: { ordinals: [], fromOrdinal: 1 },
    })
  })

  /** 케이스 12 */
  it('하위 옵션을 꺼도 지정은 그대로 실리고 다시 켜면 칸도 그대로다', async () => {
    const bodies = stubUpdate()
    const user = userEvent.setup()
    renderEdit({
      ...SUBTITLE_ON,
      subtitleBasis: { ordinals: [101, 102], fromOrdinal: 121 },
    })

    await user.click(subtitleOption())
    expect(
      screen.queryByRole('group', { name: '회차 목록' }),
    ).not.toBeInTheDocument()
    await user.click(save())

    await screen.findByText('저장했습니다.')
    expect(bodies[0]).toMatchObject({
      useSubtitle: false,
      subtitleBasis: { ordinals: [101, 102], fromOrdinal: 121 },
    })

    await user.click(subtitleOption())
    expect(
      screen.getByRole('button', { name: '102화 수집 전 자막 지정' }),
    ).toBeInTheDocument()
  })
})
