import { afterEach, beforeEach, describe, expect, it } from 'vitest'
import { screen, waitFor, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { HttpResponse, delay, http } from 'msw'
import { server } from '@/mocks/server'
import {
  cowatchTitleMockResponse,
  patchCowatchTitleMock,
  resetCowatchTitleMocks,
} from '@/mocks/cowatch-title-handlers'
import { renderAppWithSession } from '@/test/test-utils'
import {
  MAX_POSTER_UPLOAD_BYTES,
  setPosterCanvas,
} from '@/components/poster/poster-export'
import type {
  PixelArea,
  PosterCanvas,
  Size,
} from '@/components/poster/poster-export'
import {
  problem,
  recordCowatchRequests,
  renderTitle,
  stepLink,
} from './-cowatch-titles/test-support'

/**
 * 포스터 칸 두 개 — 목록 포스터(16:9)·메인 배너(5:2). 화면 명세의 케이스 105~109와 TMDB 배경
 * (기본 포스터 127~127c · 고르기 128~128c, SD-34)다.
 *
 * jsdom에는 이미지 디코더도 캔버스도 없다. 원본을 읽고 그리는 부분(`PosterCanvas`)만 테스트 대역으로
 * 갈아 끼우고, 사전 검사·자르기 창·품질 다시 만들기·올리기·안내는 실물 그대로 지난다.
 */

const recorder = recordCowatchRequests()

interface EncodeCall {
  size: Size
  quality: number
}

/** 원본 크기와 그리기 결과를 테스트가 정한다. 그린 크기·품질을 기록한다. */
function installPosterCanvas(
  overrides: Partial<PosterCanvas> & { image?: Size } = {},
) {
  const encoded: EncodeCall[] = []
  setPosterCanvas({
    measure:
      overrides.measure ??
      (() => Promise.resolve(overrides.image ?? { width: 4000, height: 3000 })),
    encode:
      overrides.encode ??
      ((_file, _area, size, quality) => {
        encoded.push({ size, quality })
        return Promise.resolve(
          new Blob([new Uint8Array(2048)], { type: 'image/webp' }),
        )
      }),
  })
  return encoded
}

beforeEach(() => {
  recorder.clear()
  resetCowatchTitleMocks()
})

afterEach(() => setPosterCanvas(undefined))

const SLOTS = {
  cover: { group: '목록 포스터 16:9', name: '목록 포스터', path: '/cover' },
  banner: { group: '메인 배너 5:2', name: '메인 배너', path: '/banner' },
} as const

type Kind = keyof typeof SLOTS

function slotGroup(kind: Kind) {
  return screen.getByRole('group', { name: SLOTS[kind].group })
}

function pngOf(megabytes: number, name = 'poster.png') {
  return new File([new Uint8Array(Math.round(megabytes * 1024 * 1024))], name, {
    type: 'image/png',
  })
}

async function renderStep4() {
  await renderTitle('/cowatch/titles/12?step=4', '장송의 프리렌')
}

async function pickFile(
  user: ReturnType<typeof userEvent.setup>,
  kind: Kind,
  file: File,
) {
  await user.upload(screen.getByLabelText(`${SLOTS[kind].name} 파일`), file)
}

describe('포스터 자리', () => {
  it('케이스 109 — 포스터 칸은 작품 추가에는 없고 작품 화면 네 단계에는 두 칸 모두 있다', async () => {
    const creating = await renderAppWithSession({
      initialPath: '/cowatch/titles/new',
    })
    await screen.findByRole('heading', { level: 1, name: '같이보기 회차 수집' })
    expect(
      screen.queryByRole('group', { name: SLOTS.cover.group }),
    ).not.toBeInTheDocument()
    expect(
      screen.queryByRole('group', { name: SLOTS.banner.group }),
    ).not.toBeInTheDocument()
    creating.unmount()

    const user = userEvent.setup()
    await renderTitle('/cowatch/titles/13?step=1', '코타로는 1인 가구')
    for (const step of [
      /① TMDB 회차/,
      /② 넷플릭스 링크/,
      /③ 우리 회차 연결/,
      /④ 검토·공개/,
    ]) {
      await user.click(stepLink(step))
      expect(slotGroup('cover')).toBeInTheDocument()
      expect(slotGroup('banner')).toBeInTheDocument()
    }
  })

  it('케이스 109 — 포스터가 없으면 두 칸 모두 없음이고 지우기가 없다', async () => {
    await renderStep4()

    for (const kind of ['cover', 'banner'] as const) {
      expect(within(slotGroup(kind)).getByText('없음')).toBeInTheDocument()
      expect(
        within(slotGroup(kind)).queryByRole('button', {
          name: `${SLOTS[kind].name} 지우기`,
        }),
      ).not.toBeInTheDocument()
    }
  })
})

describe('올리기', () => {
  it('케이스 105 — 목록 포스터에 4MB PNG를 고르면 16:9 자르기 창을 거쳐 WebP 한 번을 올리고 썸네일이 바뀐다', async () => {
    const encoded = installPosterCanvas()
    const user = userEvent.setup()
    await renderStep4()

    await pickFile(user, 'cover', pngOf(4))
    const dialog = await screen.findByRole('dialog', {
      name: '목록 포스터 자르기',
    })
    expect(
      within(dialog).getByRole('group', { name: '자르기 틀 16:9' }),
    ).toBeInTheDocument()
    expect(
      within(dialog).queryByText('모바일에서도 보이는 부분'),
    ).not.toBeInTheDocument()
    expect(
      await within(dialog).findByRole('img', { name: '자를 원본' }),
    ).toBeInTheDocument()
    await user.click(within(dialog).getByRole('button', { name: '적용' }))

    const image = await within(slotGroup('cover')).findByRole('img', {
      name: '지금 목록 포스터',
    })
    expect(image.getAttribute('src')).toMatch(/cowatch-cover\/12\/cover\./)
    expect(screen.queryByRole('dialog')).not.toBeInTheDocument()
    expect(encoded).toStrictEqual([
      { size: { width: 1280, height: 720, isSmall: false }, quality: 0.9 },
    ])
    const posts = recorder.to('/cover', 'POST')
    expect(posts).toHaveLength(1)
    expect(posts[0].url.pathname).toBe('/v1/cowatch-titles/12/cover')
    expect(posts[0].fileType).toBe('image/webp')
    expect(recorder.to('/banner', 'POST')).toHaveLength(0)
    expect(within(slotGroup('banner')).getByText('없음')).toBeInTheDocument()
  })

  it('케이스 105a — 메인 배너는 5:2 틀에 가운데 점선과 안내를 보이고 배너 경로로 한 번 올려 배너 썸네일만 바뀐다', async () => {
    const encoded = installPosterCanvas()
    const user = userEvent.setup()
    await renderStep4()

    await pickFile(user, 'banner', pngOf(4))
    const dialog = await screen.findByRole('dialog', {
      name: '메인 배너 자르기',
    })
    expect(
      within(dialog).getByRole('group', { name: '자르기 틀 5:2' }),
    ).toBeInTheDocument()
    expect(
      within(dialog).getByText('모바일에서도 보이는 부분'),
    ).toBeInTheDocument()
    await user.click(within(dialog).getByRole('button', { name: '적용' }))

    const image = await within(slotGroup('banner')).findByRole('img', {
      name: '지금 메인 배너',
    })
    expect(image.getAttribute('src')).toMatch(/cowatch-cover\/12\/banner\./)
    expect(encoded).toStrictEqual([
      { size: { width: 1860, height: 744, isSmall: false }, quality: 0.9 },
    ])
    const posts = recorder.to('/banner', 'POST')
    expect(posts).toHaveLength(1)
    expect(posts[0].url.pathname).toBe('/v1/cowatch-titles/12/banner')
    expect(posts[0].fileType).toBe('image/webp')
    expect(recorder.to('/cover', 'POST')).toHaveLength(0)
    expect(within(slotGroup('cover')).getByText('없음')).toBeInTheDocument()
  })

  it.each(['취소', 'Esc'])(
    '케이스 105b — 자르기 창을 %s로 닫으면 요청하지 않고 두 썸네일이 그대로다',
    async (how) => {
      installPosterCanvas()
      const user = userEvent.setup()
      await renderStep4()

      await pickFile(user, 'cover', pngOf(4))
      const dialog = await screen.findByRole('dialog', {
        name: '목록 포스터 자르기',
      })
      if (how === 'Esc') {
        await user.keyboard('{Escape}')
      } else {
        await user.click(within(dialog).getByRole('button', { name: '취소' }))
      }

      await waitFor(() =>
        expect(screen.queryByRole('dialog')).not.toBeInTheDocument(),
      )
      expect(recorder.to('/cover', 'POST')).toHaveLength(0)
      expect(recorder.to('/banner', 'POST')).toHaveLength(0)
      expect(within(slotGroup('cover')).getByText('없음')).toBeInTheDocument()
      expect(within(slotGroup('banner')).getByText('없음')).toBeInTheDocument()
      expect(screen.queryByRole('alert')).not.toBeInTheDocument()
    },
  )

  it('케이스 105c — 원본이 출력보다 작으면 창이 흐릴 수 있다고 알리지만 적용은 막지 않고 원본 크기로 올린다', async () => {
    const encoded = installPosterCanvas({ image: { width: 800, height: 450 } })
    const user = userEvent.setup()
    await renderStep4()

    await pickFile(user, 'cover', pngOf(1, 'small.png'))
    const dialog = await screen.findByRole('dialog', {
      name: '목록 포스터 자르기',
    })
    expect(
      within(dialog).getByText('원본이 작아 흐릴 수 있다'),
    ).toBeInTheDocument()
    await user.click(within(dialog).getByRole('button', { name: '적용' }))

    await within(slotGroup('cover')).findByRole('img', {
      name: '지금 목록 포스터',
    })
    expect(encoded).toStrictEqual([
      { size: { width: 800, height: 450, isSmall: true }, quality: 0.9 },
    ])
  })
})

describe('만들기 실패', () => {
  const READ_FAILURE_DETAIL = '다른 파일을 골라 달라. 지금 포스터는 그대로다'

  it('케이스 105d — 깨진 PNG는 자르기 창을 열지 않고 요청 없이 읽지 못했다고 알린다', async () => {
    installPosterCanvas({
      measure: () => Promise.reject(new Error('decode failed')),
    })
    const user = userEvent.setup()
    await renderStep4()

    await pickFile(user, 'cover', pngOf(1, 'broken.png'))

    const alert = await screen.findByRole('alert')
    expect(alert).toHaveTextContent('이미지를 읽지 못했다 · broken.png')
    expect(alert).toHaveTextContent(READ_FAILURE_DETAIL)
    expect(screen.queryByRole('dialog')).not.toBeInTheDocument()
    expect(recorder.to('/cover', 'POST')).toHaveLength(0)
    expect(within(slotGroup('cover')).getByText('없음')).toBeInTheDocument()
  })

  it('케이스 105d — 내보내기가 실패하면 창을 닫고 요청 없이 읽지 못했다고 알리며 포스터는 그대로다', async () => {
    patchCowatchTitleMock(12, (title) => {
      title.bannerAssetUrl =
        'https://asset.yris.live/cowatch-cover/12/banner.0000000000000001.img'
    })
    installPosterCanvas({
      encode: () => Promise.reject(new Error('toBlob null')),
    })
    const user = userEvent.setup()
    await renderStep4()

    await pickFile(user, 'banner', pngOf(1, 'visual.png'))
    const dialog = await screen.findByRole('dialog', {
      name: '메인 배너 자르기',
    })
    await user.click(within(dialog).getByRole('button', { name: '적용' }))

    const alert = await screen.findByRole('alert')
    expect(alert).toHaveTextContent('이미지를 읽지 못했다 · visual.png')
    expect(alert).toHaveTextContent(READ_FAILURE_DETAIL)
    expect(screen.queryByRole('dialog')).not.toBeInTheDocument()
    expect(recorder.to('/banner', 'POST')).toHaveLength(0)
    expect(
      within(slotGroup('banner'))
        .getByRole('img', { name: '지금 메인 배너' })
        .getAttribute('src'),
    ).toMatch(/banner\.0000000000000001/)
  })

  it('케이스 105d — 품질을 0.8로 낮춰도 5MB를 넘으면 요청 없이 거부한다', async () => {
    installPosterCanvas({
      encode: () =>
        Promise.resolve(
          new Blob([new Uint8Array(MAX_POSTER_UPLOAD_BYTES + 1)], {
            type: 'image/webp',
          }),
        ),
    })
    const user = userEvent.setup()
    await renderStep4()

    await pickFile(user, 'cover', pngOf(4))
    const dialog = await screen.findByRole('dialog', {
      name: '목록 포스터 자르기',
    })
    await user.click(within(dialog).getByRole('button', { name: '적용' }))

    expect(
      await screen.findByText(
        '포스터를 올리지 못했다 · poster.webp (WEBP · 5.0MB)',
      ),
    ).toBeInTheDocument()
    expect(recorder.to('/cover', 'POST')).toHaveLength(0)
  })
})

describe('화면이 거름', () => {
  it.each([
    [
      'poster.gif',
      'image/gif',
      7.2,
      '포스터를 올리지 못했다 · poster.gif (GIF · 7.2MB)',
    ],
    [
      'poster.png',
      'image/png',
      25,
      '포스터를 올리지 못했다 · poster.png (PNG · 25.0MB)',
    ],
  ])(
    '케이스 106 — %s %s %sMB는 자르기 창을 열지 않고 요청 없이 거부하며 지금 포스터는 그대로다',
    async (name, type, megabytes, message) => {
      const user = userEvent.setup({ applyAccept: false })
      await renderStep4()

      await pickFile(
        user,
        'cover',
        new File([new Uint8Array(Math.round(megabytes * 1024 * 1024))], name, {
          type,
        }),
      )

      // 머리 아래 빨간 배너(시안 230.6)에 제목·본문, 그 칸에는 짧은 줄이 뜬다.
      expect(await screen.findByText(message)).toBeInTheDocument()
      expect(
        screen.getByText(
          'JPEG·PNG·WebP, 20MB 이하 파일만 고를 수 있다. 지금 포스터는 그대로다',
        ),
      ).toBeInTheDocument()
      expect(
        within(slotGroup('cover')).getByText('거부 — 지금 포스터 그대로'),
      ).toBeInTheDocument()
      expect(
        within(slotGroup('banner')).queryByText('거부 — 지금 포스터 그대로'),
      ).not.toBeInTheDocument()
      expect(screen.queryByRole('dialog')).not.toBeInTheDocument()
      expect(recorder.to('/cover', 'POST')).toHaveLength(0)
      expect(within(slotGroup('cover')).getByText('없음')).toBeInTheDocument()
    },
  )
})

describe('서버 거부', () => {
  it.each([
    [
      'cover',
      400,
      'invalid-cover-file',
      'JPEG·PNG·WebP, 5MB 이하만 올릴 수 있다',
    ],
    ['cover', 400, 'missing-required-field', '올릴 파일이 없다'],
    [
      'cover',
      502,
      'cover-upload-failed',
      '이미지 저장소에 올리지 못했다. 다시 올린다',
    ],
    [
      'banner',
      400,
      'invalid-cover-file',
      'JPEG·PNG·WebP, 5MB 이하만 올릴 수 있다',
    ],
    ['banner', 400, 'missing-required-field', '올릴 파일이 없다'],
    [
      'banner',
      502,
      'cover-upload-failed',
      '이미지 저장소에 올리지 못했다. 다시 올린다',
    ],
  ] as const)(
    '케이스 107 — %s 칸을 서버가 %s %s로 거부하면 문구를 보이고 그 칸 포스터는 그대로다',
    async (kind, status, slug, message) => {
      installPosterCanvas()
      server.use(
        http.post(`*/v1/cowatch-titles/:id${SLOTS[kind].path}`, () =>
          problem(status, slug),
        ),
      )
      const user = userEvent.setup()
      await renderStep4()

      await pickFile(user, kind, pngOf(1))
      const dialog = await screen.findByRole('dialog', {
        name: `${SLOTS[kind].name} 자르기`,
      })
      await user.click(within(dialog).getByRole('button', { name: '적용' }))

      // 서버 거부 문구는 머리 아래 배너로, 그 칸에는 짧은 줄이 뜬다.
      const alert = await screen.findByRole('alert')
      expect(alert).toHaveTextContent(message)
      expect(alert).toHaveTextContent('지금 포스터는 그대로다')
      expect(
        within(slotGroup(kind)).getByText('올리지 못함 — 지금 포스터 그대로'),
      ).toBeInTheDocument()
      expect(within(slotGroup(kind)).getByText('없음')).toBeInTheDocument()
      expect(recorder.to(SLOTS[kind].path, 'POST')).toHaveLength(1)
    },
  )
})

describe('지우기', () => {
  const COVER_URL =
    'https://asset.yris.live/cowatch-cover/12/cover.0000000000000001.img'
  const BANNER_URL =
    'https://asset.yris.live/cowatch-cover/12/banner.0000000000000002.img'

  beforeEach(() => {
    patchCowatchTitleMock(12, (title) => {
      title.coverAssetUrl = COVER_URL
      title.bannerAssetUrl = BANNER_URL
    })
  })

  async function confirmDialog(
    user: ReturnType<typeof userEvent.setup>,
  ): Promise<string | null> {
    const dialog = await screen.findByRole('dialog')
    const text = dialog.textContent
    await user.click(within(dialog).getByRole('button', { name: '확인' }))
    return text
  }

  it('케이스 108 — 목록 포스터 지우기를 확인하면 목록 포스터만 없음이고 배너는 그대로다', async () => {
    const user = userEvent.setup()
    await renderStep4()

    await user.click(screen.getByRole('button', { name: '목록 포스터 지우기' }))
    const text = await confirmDialog(user)

    expect(text).toContain('목록 포스터를 지울까요?')
    expect(text).toContain(
      '로비 카드는 작품명 자리표시로 그린다. 메인 배너는 배너가 없으면 자리표시로 그린다',
    )
    expect(
      await within(slotGroup('cover')).findByText('없음'),
    ).toBeInTheDocument()
    expect(recorder.to('/cover', 'DELETE')).toHaveLength(1)
    expect(recorder.to('/banner', 'DELETE')).toHaveLength(0)
    expect(
      within(slotGroup('banner'))
        .getByRole('img', { name: '지금 메인 배너' })
        .getAttribute('src'),
    ).toBe(BANNER_URL)
  })

  it('케이스 108 — 배너 지우기를 확인하면 배너만 없음이고 목록 포스터는 그대로다', async () => {
    const user = userEvent.setup()
    await renderStep4()

    await user.click(screen.getByRole('button', { name: '메인 배너 지우기' }))
    const text = await confirmDialog(user)

    expect(text).toContain('배너를 지울까요?')
    expect(text).toContain('메인 배너 자리에는 목록 포스터가 대신 나간다')
    expect(
      await within(slotGroup('banner')).findByText('없음'),
    ).toBeInTheDocument()
    expect(recorder.to('/banner', 'DELETE')).toHaveLength(1)
    expect(recorder.to('/cover', 'DELETE')).toHaveLength(0)
    expect(
      within(slotGroup('cover'))
        .getByRole('img', { name: '지금 목록 포스터' })
        .getAttribute('src'),
    ).toBe(COVER_URL)
  })
})

/* ─────────── TMDB 배경 (SD-34) ─────────── */

const FRIEREN = '장송의 프리렌'
const FIRST_BACKDROP = '/rBOnrVlck7BIlGeWVlzYiZeg4l2.jpg'
const SECOND_BACKDROP = '/mock-tv-209867-2.jpg'
const TMDB_ORIGINAL = 'https://image.tmdb.org/t/p/original'

/** 그린 영역까지 기록하는 그리기 대역 — 기본 포스터의 가운데 자르기를 본다. */
function installAreaCanvas(image: Size = { width: 3840, height: 2160 }) {
  const encoded: { area: PixelArea; size: Size }[] = []
  setPosterCanvas({
    measure: () => Promise.resolve(image),
    encode: (_file, area, size) => {
      encoded.push({ area, size: { width: size.width, height: size.height } })
      return Promise.resolve(
        new Blob([new Uint8Array(2048)], { type: 'image/webp' }),
      )
    },
  })
  return encoded
}

/**
 * 작품 추가 → 「저장하고 ②단계로」(케이스 26)로 작품 12의 화면에 기본 포스터 표시를 들고 들어선다.
 * 목의 작품 추가는 이미 있는 프리렌을 409로 거절하므로 저장 응답만 작품 12로 덮는다.
 */
async function createAndLand() {
  server.use(
    http.post('*/v1/cowatch-titles', () =>
      HttpResponse.json({ result: cowatchTitleMockResponse(12) }),
    ),
  )
  const user = userEvent.setup()
  const rendered = await renderAppWithSession({
    initialPath: '/cowatch/titles/new?query=프리렌&kind=TV&tmdbId=209867',
  })
  await screen.findByRole('table', { name: '저장 전 회차 표' })
  await user.click(screen.getByRole('button', { name: '저장하고 ②단계로' }))
  await waitFor(() =>
    expect(rendered.router.state.location.pathname).toBe('/cowatch/titles/12'),
  )
  return { ...rendered, user }
}

function backdropsWith(backdrops: object[]) {
  return http.get('*/v1/cowatch-titles/:id/tmdb-backdrops', () =>
    HttpResponse.json({ backdrops }),
  )
}

const AUTO_FAILED = 'TMDB 배경으로 기본 포스터를 만들지 못했다'

describe('기본 포스터', () => {
  it('케이스 127 — 작품 추가 직후 #27 첫 장을 한 번 받아 가운데 16:9·5:2로 잘라 #18·#25에 올리고 표시를 지운다', async () => {
    const encoded = installAreaCanvas()
    const { router } = await createAndLand()

    await within(slotGroup('banner')).findByRole('img', {
      name: '지금 메인 배너',
    })
    expect(
      within(slotGroup('cover')).getByRole('img', { name: '지금 목록 포스터' }),
    ).toBeInTheDocument()
    expect(recorder.to('/tmdb-backdrops')).toHaveLength(1)
    expect(recorder.images()).toStrictEqual([
      `${TMDB_ORIGINAL}${FIRST_BACKDROP}`,
    ])
    expect(encoded).toStrictEqual([
      {
        area: { x: 0, y: 0, width: 3840, height: 2160 },
        size: { width: 1280, height: 720 },
      },
      {
        area: { x: 0, y: 312, width: 3840, height: 1536 },
        size: { width: 1860, height: 744 },
      },
    ])
    expect(recorder.to('/cover', 'POST')).toHaveLength(1)
    expect(recorder.to('/cover', 'POST')[0].fileType).toBe('image/webp')
    expect(recorder.to('/banner', 'POST')).toHaveLength(1)
    expect(screen.queryByRole('dialog')).not.toBeInTheDocument()
    expect(router.state.location.state.cowatchAutoPoster).toBeUndefined()
    expect(router.state.location.search).toEqual({ step: 2 })
    expect(router.history.canGoBack()).toBe(false)
  })

  it('케이스 127 — 만드는 동안 두 칸에 진행을 보이고 이 작품 쓰기 버튼을 끈다', async () => {
    installAreaCanvas()
    server.use(
      http.get('*/v1/cowatch-titles/:id/tmdb-backdrops', async () => {
        await delay(200)
        return HttpResponse.json({
          backdrops: [
            {
              filePath: FIRST_BACKDROP,
              width: 3840,
              height: 2160,
              imageUrl: `${TMDB_ORIGINAL}${FIRST_BACKDROP}`,
              thumbnailUrl: `https://image.tmdb.org/t/p/w300${FIRST_BACKDROP}`,
            },
          ],
        })
      }),
    )
    await createAndLand()

    expect(await screen.findAllByText('TMDB 배경으로 만드는 중')).toHaveLength(
      2,
    )
    expect(
      within(slotGroup('cover')).getByRole('button', {
        name: '목록 포스터 TMDB에서 고르기',
      }),
    ).toBeDisabled()
    await within(slotGroup('banner')).findByRole('img', {
      name: '지금 메인 배너',
    })
    await waitFor(() =>
      expect(
        within(slotGroup('cover')).getByRole('button', {
          name: '목록 포스터 파일 올리기',
        }),
      ).toBeEnabled(),
    )
    expect(
      screen.queryByText('TMDB 배경으로 만드는 중'),
    ).not.toBeInTheDocument()
  })

  it('케이스 127b — 배경이 없으면 만들지 않았다고 알리고 올리지 않는다', async () => {
    installAreaCanvas()
    server.use(backdropsWith([]))
    await createAndLand()

    expect(
      await screen.findByText('TMDB에 배경이 없어 기본 포스터를 만들지 않았다'),
    ).toBeInTheDocument()
    expect(screen.getByText('포스터 칸에서 파일로 넣는다')).toBeInTheDocument()
    expect(recorder.images()).toHaveLength(0)
    expect(recorder.to('/cover', 'POST')).toHaveLength(0)
    expect(recorder.to('/banner', 'POST')).toHaveLength(0)
  })

  it.each([
    [
      '#27 502',
      http.get('*/v1/cowatch-titles/:id/tmdb-backdrops', () =>
        problem(502, 'tmdb-unavailable'),
      ),
    ],
    [
      '원본 받기 404',
      http.get(
        'https://image.tmdb.org/t/p/:size/:fileName',
        () => new HttpResponse(null, { status: 404 }),
      ),
    ],
  ])(
    '케이스 127b — %s면 기본 포스터를 만들지 못했다고 알리고 올리지 않으며 작품은 그대로다',
    async (_label, handler) => {
      installAreaCanvas()
      server.use(handler)
      await createAndLand()

      const alert = await screen.findByRole('alert')
      expect(alert).toHaveTextContent(AUTO_FAILED)
      expect(alert).toHaveTextContent(
        '포스터 칸에서 TMDB 배경이나 파일로 넣는다',
      )
      expect(recorder.to('/cover', 'POST')).toHaveLength(0)
      expect(recorder.to('/banner', 'POST')).toHaveLength(0)
      expect(within(slotGroup('cover')).getByText('없음')).toBeInTheDocument()
      expect(
        within(slotGroup('cover')).getByRole('button', {
          name: '목록 포스터 파일 올리기',
        }),
      ).toBeEnabled()
    },
  )

  it('케이스 127b — #18이 성공하고 #25가 502면 거기서 멈추고 목록 썸네일만 채워진다', async () => {
    installAreaCanvas()
    server.use(
      http.post('*/v1/cowatch-titles/:id/banner', () =>
        problem(502, 'cover-upload-failed'),
      ),
    )
    await createAndLand()

    const alert = await screen.findByRole('alert')
    expect(alert).toHaveTextContent(AUTO_FAILED)
    expect(
      within(slotGroup('cover')).getByRole('img', { name: '지금 목록 포스터' }),
    ).toBeInTheDocument()
    expect(within(slotGroup('banner')).getByText('없음')).toBeInTheDocument()
    expect(recorder.to('/cover', 'POST')).toHaveLength(1)
    expect(recorder.to('/banner', 'POST')).toHaveLength(1)
    await waitFor(() =>
      expect(
        within(slotGroup('banner')).getByRole('button', {
          name: '메인 배너 파일 올리기',
        }),
      ).toBeEnabled(),
    )
  })

  it('케이스 127c — 표시 없이 들어온 작품 화면은 #27을 부르지 않는다', async () => {
    installAreaCanvas()
    await renderTitle('/cowatch/titles/12?step=2', FRIEREN)
    await waitFor(() =>
      expect(recorder.to('/v1/cowatch-titles/netflix-config')).toHaveLength(1),
    )

    expect(recorder.to('/tmdb-backdrops')).toHaveLength(0)
    expect(recorder.images()).toHaveLength(0)
    expect(
      screen.queryByText('TMDB 배경으로 만드는 중'),
    ).not.toBeInTheDocument()
  })

  it('케이스 127c — 기본 포스터를 만든 뒤 단계를 옮기거나 돌아와도 다시 만들지 않는다', async () => {
    installAreaCanvas()
    const { user, router } = await createAndLand()
    await within(slotGroup('banner')).findByRole('img', {
      name: '지금 메인 배너',
    })

    await user.click(stepLink(/③ 우리 회차 연결/))
    await waitFor(() =>
      expect(router.state.location.search).toEqual({ step: 3 }),
    )
    router.history.back()
    await waitFor(() =>
      expect(router.state.location.search).toEqual({ step: 2 }),
    )

    expect(recorder.to('/tmdb-backdrops')).toHaveLength(1)
    expect(recorder.to('/cover', 'POST')).toHaveLength(1)
    expect(recorder.to('/banner', 'POST')).toHaveLength(1)
  })
})

describe('TMDB 배경 고르기', () => {
  async function openPicker(
    user: ReturnType<typeof userEvent.setup>,
    kind: Kind,
  ) {
    await user.click(
      within(slotGroup(kind)).getByRole('button', {
        name: `${SLOTS[kind].name} TMDB에서 고르기`,
      }),
    )
    return screen.findByRole('dialog', {
      name: `TMDB 배경에서 고르기 · ${SLOTS[kind].group}`,
    })
  }

  it('케이스 128 — 목록 칸에서 둘째 배경을 고르면 원본을 한 번 받아 16:9 자르기 창으로 넘기고 적용하면 #18에 WebP를 올린다', async () => {
    const encoded = installPosterCanvas()
    const user = userEvent.setup()
    await renderStep4()

    const picker = await openPicker(user, 'cover')
    const thumbs = await within(picker).findAllByRole('button', {
      name: /^배경 \d · /,
    })
    expect(thumbs).toHaveLength(3)
    expect(within(picker).getByText('3840×2160')).toBeInTheDocument()
    expect(within(picker).getByText('1920×1080')).toBeInTheDocument()
    expect(within(picker).getByText('1280×720')).toBeInTheDocument()
    expect(within(thumbs[0]).getByRole('presentation')).toHaveAttribute(
      'loading',
      'lazy',
    )
    await user.click(thumbs[1])

    const dialog = await screen.findByRole('dialog', {
      name: '목록 포스터 자르기',
    })
    expect(
      within(dialog).getByRole('group', { name: '자르기 틀 16:9' }),
    ).toBeInTheDocument()
    expect(recorder.images()).toStrictEqual([
      `${TMDB_ORIGINAL}${SECOND_BACKDROP}`,
    ])
    await user.click(within(dialog).getByRole('button', { name: '적용' }))

    await within(slotGroup('cover')).findByRole('img', {
      name: '지금 목록 포스터',
    })
    expect(recorder.to('/tmdb-backdrops')).toHaveLength(1)
    expect(recorder.to('/cover', 'POST')).toHaveLength(1)
    expect(recorder.to('/cover', 'POST')[0].fileType).toBe('image/webp')
    expect(encoded).toStrictEqual([
      { size: { width: 1280, height: 720, isSmall: false }, quality: 0.9 },
    ])
  })

  it('케이스 128 — 배너 칸에서 고르면 5:2 틀에 가운데 점선이 있고 #25에 올린다', async () => {
    installPosterCanvas()
    const user = userEvent.setup()
    await renderStep4()

    const picker = await openPicker(user, 'banner')
    await user.click(
      (await within(picker).findAllByRole('button', { name: /^배경 / }))[0],
    )
    const dialog = await screen.findByRole('dialog', {
      name: '메인 배너 자르기',
    })
    expect(
      within(dialog).getByRole('group', { name: '자르기 틀 5:2' }),
    ).toBeInTheDocument()
    expect(
      within(dialog).getByText('모바일에서도 보이는 부분'),
    ).toBeInTheDocument()
    await user.click(within(dialog).getByRole('button', { name: '적용' }))

    await within(slotGroup('banner')).findByRole('img', {
      name: '지금 메인 배너',
    })
    expect(recorder.to('/banner', 'POST')).toHaveLength(1)
    expect(recorder.to('/cover', 'POST')).toHaveLength(0)
  })

  it('케이스 128b — 배경이 없으면 창 안에 고를 배경이 없다고 하고 올리지 않는다', async () => {
    installPosterCanvas()
    server.use(backdropsWith([]))
    const user = userEvent.setup()
    await renderStep4()

    const picker = await openPicker(user, 'cover')

    expect(
      await within(picker).findByText('TMDB에 고를 배경이 없다'),
    ).toBeInTheDocument()
    expect(recorder.images()).toHaveLength(0)
    expect(recorder.to('/cover', 'POST')).toHaveLength(0)
  })

  it('케이스 128b — #27이 502 tmdb-unavailable이면 창 안에 슬러그 문구이고 올리지 않는다', async () => {
    installPosterCanvas()
    server.use(
      http.get('*/v1/cowatch-titles/:id/tmdb-backdrops', () =>
        problem(502, 'tmdb-unavailable'),
      ),
    )
    const user = userEvent.setup()
    await renderStep4()

    const picker = await openPicker(user, 'cover')

    expect(
      await within(picker).findByText(
        'TMDB가 응답하지 않거나 TMDB에서 작품이 없어졌다',
      ),
    ).toBeInTheDocument()
    expect(recorder.to('/cover', 'POST')).toHaveLength(0)
  })

  it('케이스 128b — 고른 원본을 받지 못하면 자르기 창 없이 받지 못했다고 하고 포스터는 그대로다', async () => {
    installPosterCanvas()
    server.use(
      http.get(
        'https://image.tmdb.org/t/p/:size/:fileName',
        () => new HttpResponse(null, { status: 404 }),
      ),
    )
    const user = userEvent.setup()
    await renderStep4()

    const picker = await openPicker(user, 'cover')
    await user.click(
      (await within(picker).findAllByRole('button', { name: /^배경 / }))[1],
    )

    const alert = await screen.findByRole('alert')
    expect(alert).toHaveTextContent(
      `TMDB 이미지를 받지 못했다 · ${SECOND_BACKDROP}`,
    )
    expect(alert).toHaveTextContent(
      '다른 배경을 고르거나 파일로 올린다. 지금 포스터는 그대로다',
    )
    expect(screen.queryByRole('dialog')).not.toBeInTheDocument()
    expect(recorder.to('/cover', 'POST')).toHaveLength(0)
    expect(within(slotGroup('cover')).getByText('없음')).toBeInTheDocument()
  })

  it('케이스 128c — 고르기 창을 두 번 열어도, 포스터를 올린 뒤에도 #27은 한 번이다', async () => {
    installPosterCanvas()
    const user = userEvent.setup()
    await renderStep4()

    let picker = await openPicker(user, 'cover')
    await within(picker).findAllByRole('button', { name: /^배경 / })
    await user.click(within(picker).getByRole('button', { name: '취소' }))
    await waitFor(() =>
      expect(screen.queryByRole('dialog')).not.toBeInTheDocument(),
    )
    picker = await openPicker(user, 'cover')
    await user.click(
      within(picker).getAllByRole('button', { name: /^배경 / })[0],
    )
    const dialog = await screen.findByRole('dialog', {
      name: '목록 포스터 자르기',
    })
    await user.click(within(dialog).getByRole('button', { name: '적용' }))
    await within(slotGroup('cover')).findByRole('img', {
      name: '지금 목록 포스터',
    })
    picker = await openPicker(user, 'banner')
    await within(picker).findAllByRole('button', { name: /^배경 / })

    expect(recorder.to('/tmdb-backdrops')).toHaveLength(1)
  })
})
