import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { fireEvent, screen, waitFor, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { HttpResponse, http } from 'msw'
import { setPosterCanvas } from '@/components/poster/poster-export'
import { resetMainBannerMocks } from '@/mocks/main-banner-handlers'
import { server } from '@/mocks/server'
import { renderAppWithSession } from '@/test/test-utils'

/**
 * 메인 배너 화면 (SPEC-FDH-391 §5 admin-web · §7 케이스 22).
 *
 * 목은 시안 목록의 여섯 배너로 시작한다 — 1위 방(항상) · 게시 중 셋 · 시작 예정 하나 · 종료됨 하나. 칸은
 * 한국어 PC [1위 방, 엣지러너, 편성표(시작 예정), 프리렌] · 한국어 모바일 [편성표, 엣지러너, 1위 방] ·
 * 영어 PC [1위 방, 엣지러너, 핼러윈] · 영어 모바일 [핼러윈, 엣지러너, 1위 방, 프리렌]이다. 엣지러너는 두 언어
 * 문구, 핼러윈은 영어 문구만, 편성표·프리렌·스파이 패밀리는 한국어 문구만 있다. 스위치는 켜진 채 시작한다(SD-5).
 */

beforeEach(() => {
  resetMainBannerMocks()
  // jsdom에는 이미지 디코더·캔버스·blob 주소가 없다 — 그리는 부분과 주소만 갈아 끼운다.
  setPosterCanvas({
    measure: () => Promise.resolve({ width: 3720, height: 1488 }),
    encode: () =>
      Promise.resolve(new Blob([new Uint8Array(10)], { type: 'image/webp' })),
  })
  URL.createObjectURL = vi.fn(() => 'blob:local-preview')
  URL.revokeObjectURL = vi.fn()
})

afterEach(() => setPosterCanvas(undefined))

describe('배너 목록', () => {
  it('상태 칩이 상태별 개수를 보이고, 고르면 그 상태 배너만 남는다', async () => {
    await renderAppWithSession({ initialPath: '/main-banners' })

    const tabs = screen.getByRole('tablist', { name: '상태' })
    expect(
      await within(tabs).findByRole('tab', { name: '전체 6' }),
    ).toHaveAttribute('aria-selected', 'true')
    expect(
      within(tabs).getByRole('tab', { name: '게시 중 3' }),
    ).toBeInTheDocument()
    expect(
      within(tabs).getByRole('tab', { name: '시작 예정 1' }),
    ).toBeInTheDocument()

    const list = screen.getByRole('region', { name: '배너 목록' })
    expect(within(list).getAllByRole('listitem')).toHaveLength(6)
    // 1위 방은 고칠 수 없어 링크가 아니고, 칸 순서를 보인다.
    expect(
      within(list).queryByRole('link', { name: /같이보기 1위 방/ }),
    ).toBeNull()
    expect(within(list).getByText('한국어 모바일 3')).toBeInTheDocument()

    await userEvent.click(within(tabs).getByRole('tab', { name: '종료됨 1' }))
    const rows = within(list).getAllByRole('listitem')
    expect(rows).toHaveLength(1)
    expect(rows[0]).toHaveTextContent('스파이 패밀리 같이보기 주간')
    // 종료된 배너는 사용자에게 나가지 않아 칸을 보이지 않는다.
    expect(rows[0]).toHaveTextContent('—')
  })

  it('머리 탭으로 「배너」와 「배너 순서 설정」을 오가고, 지금 화면 탭이 켜진다', async () => {
    const { router } = await renderAppWithSession({
      initialPath: '/main-banners',
    })
    const tabs = screen.getByRole('navigation', { name: '메인 배너 메뉴' })
    expect(within(tabs).getByRole('link', { name: '배너' })).toHaveAttribute(
      'aria-current',
      'page',
    )

    await userEvent.click(
      within(tabs).getByRole('link', { name: '배너 순서 설정' }),
    )

    await screen.findByRole('list', { name: '한국어 PC 순서' })
    expect(router.state.location.pathname).toBe('/main-banners/order')
    expect(
      within(
        screen.getByRole('navigation', { name: '메인 배너 메뉴' }),
      ).getByRole('link', { name: '배너 순서 설정' }),
    ).toHaveAttribute('aria-current', 'page')
  })
})

async function openNewBanner() {
  const app = await renderAppWithSession({ initialPath: '/main-banners/new' })
  await screen.findByRole('heading', { name: '새 배너' })
  return app
}

function cropDialog(name: string) {
  return screen.findByRole('dialog', { name: `${name} 자르기` })
}

async function applyCrop(name: string) {
  await userEvent.click(
    within(await cropDialog(name)).getByRole('button', { name: '적용' }),
  )
  await waitFor(() =>
    expect(screen.queryByRole('dialog', { name: `${name} 자르기` })).toBeNull(),
  )
}

/** PC 사진을 고르면 PC 자르기 → (모바일이 비어 있어) 모바일 자르기가 이어 열린다. 둘 다 적용해 올린다. */
async function uploadPhotos() {
  await userEvent.upload(
    screen.getByLabelText('PC 사진 파일'),
    new File(['x'], 'event.png', { type: 'image/png' }),
  )
  await applyCrop('PC 사진')
  await applyCrop('모바일 사진')
  // 올리는 동안 저장 버튼은 「사진 올리는 중…」이다.
  expect(await screen.findByRole('button', { name: '저장' })).toBeEnabled()
}

const LINK_ERROR =
  'https:// 로 시작하는 주소나 / 로 시작하는 사이트 안 경로를 넣어 주세요'

function frontImageSrc() {
  return screen.getByTestId('preview-front').querySelector('img')?.src
}

describe('배너 편집', () => {
  it('사진·링크가 비면 저장하지 않고 그 칸에 이유를 보인다', async () => {
    const posted = vi.fn()
    server.use(
      http.post('*/v1/main-banners', () => {
        posted()
        return HttpResponse.json({}, { status: 500 })
      }),
    )
    await openNewBanner()

    await userEvent.click(screen.getByRole('button', { name: '저장' }))

    expect(await screen.findByText('PC 사진을 올려 주세요')).toBeInTheDocument()
    expect(screen.getByText('모바일 사진을 올려 주세요')).toBeInTheDocument()
    expect(screen.getByText('링크 주소를 넣어 주세요')).toBeInTheDocument()

    await userEvent.type(
      screen.getByRole('textbox', { name: /링크 주소/ }),
      'ftp://yris.live',
    )
    expect(screen.getAllByText(LINK_ERROR).length).toBeGreaterThan(0)

    // `//host`는 다른 사이트로 가는 주소라 사이트 안 경로로 치지 않는다.
    await userEvent.clear(screen.getByRole('textbox', { name: /링크 주소/ }))
    await userEvent.type(
      screen.getByRole('textbox', { name: /링크 주소/ }),
      '//evil.example',
    )
    expect(screen.getAllByText(LINK_ERROR).length).toBeGreaterThan(0)
    expect(posted).not.toHaveBeenCalled()
  })

  it('PC 사진을 적용하면 모바일 자르기가 이어 열리고, 취소하면 모바일이 빈 채라 저장하지 않는다', async () => {
    const posted = vi.fn()
    server.use(
      http.post('*/v1/main-banners', () => {
        posted()
        return HttpResponse.json({}, { status: 500 })
      }),
    )
    await openNewBanner()
    await userEvent.upload(
      screen.getByLabelText('PC 사진 파일'),
      new File(['x'], 'event.png', { type: 'image/png' }),
    )
    const pcDialog = await cropDialog('PC 사진')
    expect(
      within(pcDialog).getByRole('group', { name: '자르기 틀 5:2' }),
    ).toBeInTheDocument()
    expect(pcDialog).toHaveTextContent('1860×744 WebP')
    await applyCrop('PC 사진')

    const mobileDialog = await cropDialog('모바일 사진')
    expect(
      within(mobileDialog).getByRole('group', { name: '자르기 틀 4:3' }),
    ).toBeInTheDocument()
    expect(mobileDialog).toHaveTextContent('1200×900 WebP')
    await userEvent.click(
      within(mobileDialog).getByRole('button', { name: '취소' }),
    )
    await waitFor(() =>
      expect(
        screen.queryByRole('dialog', { name: '모바일 사진 자르기' }),
      ).toBeNull(),
    )

    expect(
      screen.getByRole('button', { name: 'PC 사진 바꾸기' }),
    ).toBeInTheDocument()
    expect(
      screen.getByRole('button', { name: '모바일 사진 고르기' }),
    ).toBeInTheDocument()
    await userEvent.type(
      screen.getByRole('textbox', { name: /링크 주소/ }),
      '/anime/1/guide',
    )
    await waitFor(() =>
      expect(screen.getByRole('button', { name: '저장' })).toBeEnabled(),
    )
    await userEvent.click(screen.getByRole('button', { name: '저장' }))

    expect(
      await screen.findByText('모바일 사진을 올려 주세요'),
    ).toBeInTheDocument()
    expect(screen.queryByText('PC 사진을 올려 주세요')).toBeNull()
    expect(posted).not.toHaveBeenCalled()
  })

  it('모바일 사진이 이미 있으면 PC 사진을 바꿔도 모바일 자르기가 열리지 않는다', async () => {
    await openNewBanner()
    await uploadPhotos()
    await userEvent.upload(
      screen.getByLabelText('PC 사진 파일'),
      new File(['y'], 'other.png', { type: 'image/png' }),
    )
    await applyCrop('PC 사진')
    await waitFor(() =>
      expect(screen.getByRole('button', { name: '저장' })).toBeEnabled(),
    )
    expect(screen.queryByRole('dialog')).toBeNull()
  })

  it('미리보기는 언어·기기를 바꾸면 그 언어 문구와 그 기기 사진으로 그린다', async () => {
    let n = 0
    URL.createObjectURL = vi.fn(() => `blob:local-${++n}`)
    await openNewBanner()
    await uploadPhotos()
    await userEvent.type(
      screen.getByRole('textbox', { name: /한국어 제목/ }),
      '한국어 제목',
    )
    await userEvent.click(
      within(screen.getByRole('radiogroup', { name: '문구 언어' })).getByRole(
        'radio',
        { name: '영어' },
      ),
    )
    await userEvent.type(
      screen.getByRole('textbox', { name: /영어 제목/ }),
      'English title',
    )

    const preview = screen.getByRole('region', { name: '미리보기' })
    const pcSrc = screen.getByAltText('올린 PC 사진').getAttribute('src')
    const mobileSrc = screen
      .getByAltText('올린 모바일 사진')
      .getAttribute('src')
    expect(pcSrc).not.toBe(mobileSrc)
    // 문구 탭을 영어로 옮기면 미리보기 언어도 따라간다.
    expect(within(preview).getByText('English title')).toBeInTheDocument()
    expect(frontImageSrc()).toContain(pcSrc)

    const previewLang = within(preview).getByRole('radiogroup', {
      name: '미리보기 언어',
    })
    await userEvent.click(
      within(previewLang).getByRole('radio', { name: '한국어' }),
    )
    expect(within(preview).getByText('한국어 제목')).toBeInTheDocument()
    expect(within(preview).queryByText('English title')).toBeNull()

    await userEvent.click(
      within(
        within(preview).getByRole('radiogroup', { name: '기기' }),
      ).getByRole('radio', { name: '모바일' }),
    )
    expect(frontImageSrc()).toContain(mobileSrc)
    expect(within(preview).getByText('한국어 제목')).toBeInTheDocument()
  })

  it('종료가 시작보다 앞이면 저장하지 않는다', async () => {
    await openNewBanner()
    await uploadPhotos()
    await userEvent.type(
      screen.getByRole('textbox', { name: /링크 주소/ }),
      '/anime/1/guide',
    )
    const period = screen.getByRole('group', { name: '게시 기간' })
    const [, startAtButton, , endAtButton] =
      within(period).getAllByRole('button')
    await userEvent.click(startAtButton)
    await userEvent.click(endAtButton)
    // datetime-local은 타이핑이 아니라 값으로 넣는다.
    fireEvent.change(screen.getByLabelText('시작 시각'), {
      target: { value: '2026-11-03T10:00' },
    })
    fireEvent.change(screen.getByLabelText('종료 시각'), {
      target: { value: '2026-11-01T10:00' },
    })

    await userEvent.click(screen.getByRole('button', { name: '저장' }))

    expect(
      await screen.findByText('종료는 시작보다 뒤여야 해요'),
    ).toBeInTheDocument()
    expect(screen.getByRole('heading', { name: '새 배너' })).toBeInTheDocument()
  })

  it('칸 토글을 켜면 「N번째로 들어감」을 보이고, 그 칸 언어의 빈 문구를 하나씩 확인받은 뒤 저장 본문에 그 칸·두 사진 키·언어별 문구가 실린다', async () => {
    let body: Record<string, unknown> | null = null
    server.use(
      http.post('*/v1/main-banners', async ({ request }) => {
        body = (await request.json()) as Record<string, unknown>
        return HttpResponse.json(
          {
            id: 77,
            kind: 'IMAGE',
            status: 'LIVE',
            pcImageAssetKey: 'main-banner/p',
            pcImageUrl: 'x',
            mobileImageAssetKey: 'main-banner/m',
            mobileImageUrl: 'y',
            linkUrl: '/a',
            text: {
              ko: { title: null, description: null, ctaLabel: null },
              en: { title: null, description: null, ctaLabel: null },
            },
            startsAt: '2026-10-28T00:00:00Z',
            endsAt: null,
            placements: [],
          },
          { status: 201 },
        )
      }),
    )
    const { router } = await openNewBanner()
    await uploadPhotos()
    await userEvent.type(
      screen.getByRole('textbox', { name: /링크 주소/ }),
      'https://yris.live/event',
    )
    await userEvent.type(
      screen.getByRole('textbox', { name: /한국어 제목/ }),
      '  한국어 제목 ',
    )
    await userEvent.type(
      screen.getByRole('textbox', { name: /한국어 CTA 버튼 문구/ }),
      '보러 가기',
    )
    await userEvent.click(
      within(screen.getByRole('radiogroup', { name: '문구 언어' })).getByRole(
        'radio',
        { name: '영어' },
      ),
    )
    await userEvent.type(
      screen.getByRole('textbox', { name: /영어 오버레이 설명/ }),
      'English only description',
    )

    const enPc = await screen.findByRole('button', { name: /영어 PC/ })
    expect(enPc).toHaveAttribute('aria-pressed', 'false')
    expect(enPc).toHaveTextContent('넣지 않음')
    await userEvent.click(enPc)
    expect(enPc).toHaveAttribute('aria-pressed', 'true')
    // 영어 PC에는 지금 세 장이 들어 있다.
    await waitFor(() => expect(enPc).toHaveTextContent('4번째로 들어감'))

    await userEvent.click(screen.getByRole('button', { name: '저장' }))

    // 영어 칸에 넣는데 영어 제목·CTA가 비었다 — 일부러일 수 있어 확인만 받는다.
    const warning = await screen.findByRole('dialog', {
      name: '비어 있는 게 있어요',
    })
    const checks = within(warning).getAllByRole('checkbox')
    expect(checks).toHaveLength(2)
    within(warning).getByRole('checkbox', { name: '영어 제목이 없어요' })
    within(warning).getByRole('checkbox', {
      name: '영어 CTA 버튼 문구가 없어요',
    })
    expect(warning).toHaveTextContent(
      '게시 기간 · 저장하는 즉시 ~ 종료 없음 · 직접 내림',
    )
    const go = within(warning).getByRole('button', { name: '저장하고 넣기' })
    expect(go).toBeDisabled()
    await userEvent.click(checks[0] as HTMLElement)
    expect(go).toBeDisabled()
    expect(body).toBeNull()
    await userEvent.click(checks[1] as HTMLElement)
    await userEvent.click(go)

    await waitFor(() =>
      expect(router.state.location.pathname).toBe('/main-banners'),
    )
    expect(body).toMatchObject({
      pcImageAssetKey: expect.stringMatching(/^main-banner\//),
      mobileImageAssetKey: expect.stringMatching(/^main-banner\//),
      linkUrl: 'https://yris.live/event',
      text: {
        ko: { title: '한국어 제목', description: null, ctaLabel: '보러 가기' },
        en: {
          title: null,
          description: 'English only description',
          ctaLabel: null,
        },
      },
      endsAt: null,
      addToSlots: [{ lang: 'en', device: 'pc' }],
    })
    // PC·모바일은 따로 올려 키가 다르다.
    const sent = body as unknown as Record<string, string>
    expect(sent.pcImageAssetKey).not.toBe(sent.mobileImageAssetKey)
    // 「즉시」는 시작을 빼서 서버가 저장 시각을 넣게 한다.
    expect(body).not.toHaveProperty('startsAt')
  })
})

async function openOrder() {
  const app = await renderAppWithSession({ initialPath: '/main-banners/order' })
  await screen.findByRole('list', { name: '한국어 PC 순서' })
  await screen.findByRole('button', { name: '나와 닮은 엣지러너는? 미리보기' })
  return app
}

function orderTitles(slotLabel: string) {
  return within(screen.getByRole('list', { name: `${slotLabel} 순서` }))
    .getAllByRole('listitem')
    .map((row) =>
      within(row).getAllByRole('button')[1].getAttribute('aria-label'),
    )
}

describe('순서 설정', () => {
  it('화살표로 옮긴 뒤 「순서 저장」을 누르면 그 순서로 칸을 통째 보낸다', async () => {
    let saved: unknown = null
    server.use(
      http.put('*/v1/main-banner-slots/ko/pc', async ({ request }) => {
        saved = await request.clone().json()
        return undefined
      }),
    )
    await openOrder()
    expect(screen.queryByText('저장 안 한 변경 있음')).toBeNull()

    const handle = screen.getByRole('button', {
      name: '나와 닮은 엣지러너는? 순서 이동',
    })
    handle.focus()
    await userEvent.keyboard('{ArrowUp}')

    expect(orderTitles('한국어 PC')).toEqual([
      '나와 닮은 엣지러너는? 미리보기',
      '같이보기 1위 방 미리보기',
      '같이보기 편성표가 열렸어요 미리보기',
      '장송의 프리렌 2기 가이드 공개 미리보기',
    ])
    expect(screen.getByText('저장 안 한 변경 있음')).toBeInTheDocument()

    await userEvent.click(screen.getByRole('button', { name: '순서 저장' }))

    await waitFor(() =>
      expect(screen.queryByText('저장 안 한 변경 있음')).toBeNull(),
    )
    expect(saved).toEqual({ bannerIds: [2, 1, 4, 5] })
  })

  it('「빼기」로 지우고 「+ 배너 넣기」로 이 칸에 없는 배너를 맨 뒤에 넣는다 — 빈 한국어 문구를 하나씩 확인받고, 넣은 뒤에도 안내한다', async () => {
    await openOrder()

    await userEvent.click(
      screen.getByRole('button', {
        name: '장송의 프리렌 2기 가이드 공개 빼기',
      }),
    )
    await userEvent.click(screen.getByRole('button', { name: '+ 배너 넣기' }))
    const dialog = await screen.findByRole('dialog')
    // 종료된 배너·이미 든 배너는 후보가 아니다.
    expect(within(dialog).queryByText('스파이 패밀리 같이보기 주간')).toBeNull()
    expect(within(dialog).queryByText('나와 닮은 엣지러너는?')).toBeNull()
    await userEvent.click(
      within(dialog).getByRole('button', {
        name: /Halloween watch party/,
      }),
    )

    const warning = await screen.findByRole('dialog', {
      name: '비어 있는 게 있어요',
    })
    const checks = within(warning).getAllByRole('checkbox')
    expect(checks).toHaveLength(3)
    within(warning).getByRole('checkbox', { name: '한국어 제목이 없어요' })
    within(warning).getByRole('checkbox', { name: '한국어 설명이 없어요' })
    within(warning).getByRole('checkbox', {
      name: '한국어 CTA 버튼 문구가 없어요',
    })
    expect(warning).toHaveTextContent(/게시 기간 · \d\d\/\d\d \d\d:\d\d ~/)
    for (const check of checks) await userEvent.click(check)
    await userEvent.click(within(warning).getByRole('button', { name: '넣기' }))

    expect(orderTitles('한국어 PC').at(-1)).toBe(
      'Halloween watch party 미리보기',
    )
    const rows = within(
      screen.getByRole('list', { name: '한국어 PC 순서' }),
    ).getAllByRole('listitem')
    expect(rows.at(-1)).toHaveTextContent('한국어 문구 없음 · 사진만 나가요')
    expect(rows[1]).not.toHaveTextContent('문구 없음')
    expect(orderTitles('한국어 PC')).not.toContain(
      '장송의 프리렌 2기 가이드 공개 미리보기',
    )
  })

  it('저장 전에 칸 탭을 바꾸면 확인을 받고, 취소하면 그 칸과 변경이 그대로다 (케이스 22)', async () => {
    await openOrder()
    const handle = screen.getByRole('button', {
      name: '나와 닮은 엣지러너는? 순서 이동',
    })
    handle.focus()
    await userEvent.keyboard('{ArrowUp}')

    await userEvent.click(screen.getByRole('button', { name: /한국어 모바일/ }))
    const dialog = await screen.findByRole('dialog')
    expect(dialog).toHaveTextContent('저장 안 한 변경이 있어요')

    await userEvent.click(
      within(dialog).getByRole('button', { name: '계속 고치기' }),
    )
    await waitFor(() => expect(screen.queryByRole('dialog')).toBeNull())
    expect(
      screen.getByRole('list', { name: '한국어 PC 순서' }),
    ).toBeInTheDocument()
    expect(orderTitles('한국어 PC')[0]).toBe('나와 닮은 엣지러너는? 미리보기')

    await userEvent.click(screen.getByRole('button', { name: /한국어 모바일/ }))
    await userEvent.click(
      within(await screen.findByRole('dialog')).getByRole('button', {
        name: '버리고 옮기기',
      }),
    )
    expect(
      await screen.findByRole('list', { name: '한국어 모바일 순서' }),
    ).toBeInTheDocument()
    expect(screen.queryByText('저장 안 한 변경 있음')).toBeNull()
  })

  it('변경이 없으면 탭을 바꿀 때 묻지 않는다 — 영어 칸은 영어 문구로 보이고, 영어 문구 없는 배너는 안내한다', async () => {
    await openOrder()
    await userEvent.click(screen.getByRole('button', { name: /영어 모바일/ }))
    const list = await screen.findByRole('list', { name: '영어 모바일 순서' })
    expect(screen.queryByRole('dialog')).toBeNull()

    await waitFor(() =>
      expect(orderTitles('영어 모바일')).toEqual([
        'Halloween watch party 미리보기',
        'Which Edgerunner are you? 미리보기',
        '같이보기 1위 방 미리보기',
        '장송의 프리렌 2기 가이드 공개 미리보기',
      ]),
    )
    const rows = within(list).getAllByRole('listitem')
    expect(rows[3]).toHaveTextContent('영어 문구 없음 · 사진만 나가요')
    expect(
      rows.filter((row) => row.textContent?.includes('문구 없음')),
    ).toHaveLength(1)
  })

  it('저장 전에 화면을 떠나려 하면 확인을 받는다 (케이스 22)', async () => {
    const { router } = await openOrder()
    screen
      .getByRole('button', { name: '나와 닮은 엣지러너는? 순서 이동' })
      .focus()
    await userEvent.keyboard('{ArrowUp}')

    await userEvent.click(
      within(
        screen.getByRole('navigation', { name: '메인 배너 메뉴' }),
      ).getByRole('link', { name: '배너' }),
    )
    const dialog = await screen.findByRole('dialog')
    await userEvent.click(
      within(dialog).getByRole('button', { name: '계속 고치기' }),
    )

    expect(router.state.location.pathname).toBe('/main-banners/order')
  })
})

describe('같이보기 섹션 스위치', () => {
  it('켜져 있으면 안내 띠를 보이고, 끄면 바로 보내고 띠가 사라진다', async () => {
    let sent: unknown = null
    server.use(
      http.put(
        '*/v1/core-settings/main-banner-spotlight',
        async ({ request }) => {
          sent = await request.clone().json()
          return undefined
        },
      ),
    )
    await openOrder()

    const toggle = await screen.findByRole('switch', {
      name: /배너 대신 같이보기 인기 방 1~5위로/,
    })
    await waitFor(() => expect(toggle).toBeEnabled())
    expect(toggle).toBeChecked()
    expect(
      screen.getByText(/아래 배너는 공개방이 하나도 없을 때만 보여요/),
    ).toBeInTheDocument()

    await userEvent.click(toggle)

    await waitFor(() => expect(toggle).not.toBeChecked())
    expect(sent).toEqual({ enabled: false })
    expect(
      screen.queryByText(/아래 배너는 공개방이 하나도 없을 때만 보여요/),
    ).toBeNull()
  })
})
