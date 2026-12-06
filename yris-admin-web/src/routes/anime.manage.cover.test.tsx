import { afterEach, beforeEach, describe, expect, it } from 'vitest'
import { screen, waitFor, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { HttpResponse, http } from 'msw'
import { resetAnimeMocks } from '@/mocks/anime-handlers'
import { server } from '@/mocks/server'
import { renderAppWithSession } from '@/test/test-utils'
import { setPosterCanvas } from '@/components/poster/poster-export'
import type { Size } from '@/components/poster/poster-export'

/**
 * 가이드 작품 커버 칸 — 파일·TMDB 포스터 고르기와 등록 직후 기본 커버(SPEC-FDH-135-form 케이스
 * 13~16, SD-4).
 *
 * jsdom에는 이미지 디코더도 캔버스도 없다. 같이보기 포스터 테스트처럼 원본을 읽고 그리는 부분만
 * 대역으로 갈아 끼우고, 자르기 창·내보내기·올리기·안내는 실물 그대로 지난다.
 */

interface Recorded {
  method: string
  url: URL
  fileType?: string
}

const requests: Recorded[] = []
server.events.on('request:start', async ({ request }) => {
  const url = new URL(request.url)
  if (!url.pathname.includes('/v1/') && url.hostname !== 'image.tmdb.org') {
    return
  }
  const contentType = request.headers.get('content-type') ?? ''
  const text = contentType.includes('multipart/form-data')
    ? await request
        .clone()
        .text()
        .catch(() => '')
    : ''
  requests.push({
    method: request.method,
    url,
    fileType: /name="file"[^\r\n]*\r\nContent-Type: ([^\r\n]+)/.exec(text)?.[1],
  })
})

function sent(suffix: string, method = 'GET') {
  return requests.filter(
    (request) =>
      request.method === method && request.url.pathname.endsWith(suffix),
  )
}

/** 원본 크기를 정하고, 그린 크기를 기록한다. */
function installPosterCanvas(image: Size = { width: 4000, height: 3000 }) {
  const encoded: Size[] = []
  setPosterCanvas({
    measure: () => Promise.resolve(image),
    encode: (_file, _area, size) => {
      encoded.push({ width: size.width, height: size.height })
      return Promise.resolve(
        new Blob([new Uint8Array(2048)], { type: 'image/webp' }),
      )
    },
  })
  return encoded
}

beforeEach(() => {
  requests.length = 0
  resetAnimeMocks()
})

afterEach(() => setPosterCanvas(undefined))

async function openEditPage() {
  const rendered = await renderAppWithSession({
    initialPath: '/anime/manage/7',
  })
  await screen.findByRole('heading', { name: '작품 설정 편집' })
  return rendered
}

function coverGroup() {
  return screen.getByRole('group', { name: '커버 2:3' })
}

describe('현재 커버', () => {
  // 등록 설정 응답에는 커버가 없다 — 그쪽에서 읽던 화면은 커버가 있는 작품도 「없음」이었다.
  it('편집 화면은 표시 정보의 커버를 현재 커버로 그린다', async () => {
    server.use(
      http.get('*/v1/anime/:animeId/presentation', ({ params }) =>
        HttpResponse.json({
          animeId: Number(params.animeId),
          titleKo: '목 작품 7',
          titleEn: 'Mock Anime 7',
          collectedTitleEn: null,
          titleEnDiverged: false,
          coverAssetUrl: 'https://asset.yris.live/anime/7/cover.webp',
        }),
      ),
    )
    await openEditPage()

    expect(
      within(coverGroup()).getByRole('img', { name: '현재 커버' }),
    ).toHaveAttribute('src', 'https://asset.yris.live/anime/7/cover.webp')
    expect(within(coverGroup()).queryByText('없음')).not.toBeInTheDocument()
  })

  it('커버를 저장하면 표시 정보를 다시 받아 새 커버를 현재 커버로 그린다', async () => {
    const savedUrl = 'https://asset.yris.live/anime/7/cover-new.webp'
    let saved: string | null = null
    server.use(
      http.post('*/v1/anime/:animeId/cover', ({ params }) => {
        saved = savedUrl
        return HttpResponse.json({
          animeId: Number(params.animeId),
          coverAssetUrl: savedUrl,
        })
      }),
      http.get('*/v1/anime/:animeId/presentation', ({ params }) =>
        HttpResponse.json({
          animeId: Number(params.animeId),
          titleKo: '목 작품 7',
          titleEn: 'Mock Anime 7',
          collectedTitleEn: null,
          titleEnDiverged: false,
          coverAssetUrl: saved,
        }),
      ),
    )
    installPosterCanvas()
    const user = userEvent.setup()
    await openEditPage()
    expect(within(coverGroup()).getByText('없음')).toBeInTheDocument()

    await user.upload(
      screen.getByLabelText('커버 파일'),
      new File([new Uint8Array(1024)], 'cover.png', { type: 'image/png' }),
    )
    const dialog = await screen.findByRole('dialog', { name: '커버 자르기' })
    await user.click(within(dialog).getByRole('button', { name: '적용' }))
    await user.click(screen.getByRole('button', { name: /^저장/ }))
    await waitFor(() => expect(sent('/cover', 'POST')).toHaveLength(1))

    expect(
      await within(coverGroup()).findByRole('img', { name: '현재 커버' }),
    ).toHaveAttribute('src', savedUrl)
    expect(sent('/presentation').length).toBeGreaterThanOrEqual(2)
  })
})

describe('커버 칸', () => {
  it('케이스 13 — 파일을 고르면 2:3 자르기 창을 거쳐 저장 대기 커버가 되고, 저장하면 설정 뒤에 WebP 한 번을 올린다', async () => {
    const encoded = installPosterCanvas()
    const user = userEvent.setup()
    await openEditPage()

    await user.upload(
      screen.getByLabelText('커버 파일'),
      new File([new Uint8Array(1024)], 'cover.png', { type: 'image/png' }),
    )
    const dialog = await screen.findByRole('dialog', { name: '커버 자르기' })
    expect(
      within(dialog).getByRole('group', { name: '자르기 틀 2:3' }),
    ).toBeInTheDocument()
    await user.click(within(dialog).getByRole('button', { name: '적용' }))

    expect(
      await within(coverGroup()).findByRole('img', { name: '저장할 커버' }),
    ).toBeInTheDocument()
    expect(encoded).toStrictEqual([{ width: 800, height: 1200 }])
    // 고르기만으로는 서버를 부르지 않는다 — 「저장」이 등록 설정 뒤에 올린다(FR-5).
    expect(sent('/cover', 'POST')).toHaveLength(0)

    await user.click(screen.getByRole('button', { name: /^저장/ }))

    await waitFor(() => expect(sent('/cover', 'POST')).toHaveLength(1))
    expect(sent('/cover', 'POST')[0].fileType).toBe('image/webp')
    const order = requests
      .filter((request) => request.method !== 'GET')
      .map((request) => `${request.method} ${request.url.pathname}`)
    expect(order).toStrictEqual([
      'PUT /v1/anime/7/registration',
      'POST /v1/anime/7/cover',
    ])
  })

  it('케이스 14 — TMDB에서 고르면 포스터 목록을 한 번 받고, 고른 원본을 image.tmdb.org에서 받아 자르기 창으로 넘긴다', async () => {
    installPosterCanvas()
    const user = userEvent.setup()
    await openEditPage()

    await user.click(
      within(coverGroup()).getByRole('button', { name: 'TMDB에서 고르기' }),
    )
    const picker = await screen.findByRole('dialog', {
      name: 'TMDB 포스터에서 고르기 · 커버 2:3',
    })
    await user.click(
      await within(picker).findByRole('button', {
        name: '포스터 1 · 2000×3000',
      }),
    )

    const dialog = await screen.findByRole('dialog', { name: '커버 자르기' })
    await user.click(within(dialog).getByRole('button', { name: '적용' }))

    expect(
      await within(coverGroup()).findByRole('img', { name: '저장할 커버' }),
    ).toBeInTheDocument()
    expect(sent('/tmdb-posters')).toHaveLength(1)
    expect(
      requests
        .filter((request) => request.url.hostname === 'image.tmdb.org')
        .map((request) => request.url.pathname),
    ).toContain('/t/p/original/mock-anime-7-poster-1.jpg')
  })

  it('케이스 14 — 고를 포스터가 없으면 창 안에 안내만 두고 커버는 그대로다', async () => {
    server.use(
      http.get('*/v1/anime/:animeId/tmdb-posters', () =>
        HttpResponse.json({ posters: [] }),
      ),
    )
    const user = userEvent.setup()
    await openEditPage()

    await user.click(
      within(coverGroup()).getByRole('button', { name: 'TMDB에서 고르기' }),
    )

    expect(
      await screen.findByText('TMDB에 고를 포스터가 없습니다'),
    ).toBeInTheDocument()
    await user.click(screen.getByRole('button', { name: '취소' }))
    // 목 프리필에는 커버가 없다 — 고르기 전 그대로 «없음»이고 저장 대기 커버도 생기지 않는다.
    expect(within(coverGroup()).getByText('없음')).toBeInTheDocument()
    expect(
      within(coverGroup()).queryByRole('img', { name: '저장할 커버' }),
    ).not.toBeInTheDocument()
    expect(sent('/cover', 'POST')).toHaveLength(0)
  })
})

describe('기본 커버', () => {
  async function registerAnime() {
    const user = userEvent.setup()
    const rendered = await renderAppWithSession({
      initialPath: '/anime/manage/new',
    })
    await user.type(screen.getByLabelText('위키 진입점'), 'onepiece.fandom.com')
    await user.type(screen.getByLabelText('AniList 미디어 ID'), '21')
    await user.type(screen.getByLabelText('시즌'), '1')
    await user.click(
      screen.getByRole('button', { name: 'AniList 식별자 추가' }),
    )
    await user.type(screen.getByLabelText('TMDB 시리즈 ID'), '37854')
    await user.click(screen.getByRole('checkbox', { name: '회차 줄거리' }))
    await user.click(screen.getByRole('button', { name: /^저장/ }))
    await screen.findByRole('heading', { name: '작품 설정 편집' })
    return rendered
  }

  it('케이스 15 — 등록이 성공하면 편집 화면이 첫 포스터를 가운데 2:3으로 잘라 자르기 창 없이 한 번 올린다', async () => {
    const encoded = installPosterCanvas()
    const { router } = await registerAnime()

    await waitFor(() => expect(sent('/cover', 'POST')).toHaveLength(1))
    expect(sent('/cover', 'POST')[0].url.pathname).toBe('/v1/anime/7/cover')
    expect(sent('/cover', 'POST')[0].fileType).toBe('image/webp')
    expect(encoded).toStrictEqual([{ width: 800, height: 1200 }])
    expect(screen.queryByRole('dialog')).not.toBeInTheDocument()
    // 표시는 한 번짜리다 — 기록에서 지워 새로고침에 다시 만들지 않는다.
    await waitFor(() =>
      expect(router.state.location.state.animeAutoCover).toBeUndefined(),
    )
  })

  it('케이스 15 — 표시 없이 들어온 편집 화면은 기본 커버를 만들지 않는다', async () => {
    installPosterCanvas()
    await openEditPage()

    expect(sent('/tmdb-posters')).toHaveLength(0)
    expect(sent('/cover', 'POST')).toHaveLength(0)
  })

  it('케이스 16 — 포스터가 없으면 올리지 않고 「포스터 없음」을 안내한다', async () => {
    server.use(
      http.get('*/v1/anime/:animeId/tmdb-posters', () =>
        HttpResponse.json({ posters: [] }),
      ),
    )
    installPosterCanvas()
    await registerAnime()

    expect(
      await screen.findByText(
        /TMDB에 고를 포스터가 없어 기본 커버를 만들지 않았습니다/,
      ),
    ).toBeInTheDocument()
    expect(sent('/cover', 'POST')).toHaveLength(0)
  })

  it('케이스 16 — 원본을 받지 못하면 올리지 않고 「만들지 못했다」를 안내한다', async () => {
    server.use(
      http.get(
        'https://image.tmdb.org/t/p/:size/:fileName',
        () => new HttpResponse(null, { status: 404 }),
      ),
    )
    installPosterCanvas()
    await registerAnime()

    expect(
      await screen.findByText(/TMDB 포스터로 기본 커버를 만들지 못했습니다/),
    ).toBeInTheDocument()
    expect(sent('/cover', 'POST')).toHaveLength(0)
  })
})
