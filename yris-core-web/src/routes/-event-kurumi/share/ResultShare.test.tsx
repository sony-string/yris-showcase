import { render, screen, waitFor, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { afterEach, beforeAll, describe, expect, it, vi } from 'vitest'
import { Snackbar } from '@/components/Snackbar'
import { PHONE_LAYOUT_QUERY } from '@/hooks/use-phone-layout'
import { i18n } from '@/lib/i18n'
import { setMatchingMediaQueries } from '@/test/match-media'
import { useKurumiSnackbar } from '../use-kurumi-snackbar'
import { ResultShare } from './ResultShare'
import type { CreateShareImage, ShareCard } from './share-card'

/**
 * 결과 공유 창 — jsdom은 canvas로 그림을 그리지 못해, 이미지 만들기는 가짜(`createImage`)를 넘긴다. 공유 시트·
 * 파일 공유 가능 여부·내려받기는 브라우저 API라 테스트마다 달았다가 걷는다. 테스트 빌드는 카카오 키가 비어
 * 카카오톡 버튼이 서지 않는다(`isKakaoShareEnabled`) — 메시지 내용은 `siteImageFeed`가 정한다.
 */

const PATH = '/event/kurumi/quiz?t=kurumi'
const URL_TEXT = `https://yris.moe${PATH}`
const TITLE = '나는 쿠루미형 투자자 · 쿠루미 투자 대작전'
const DESCRIPTION = '손절 버튼 고장 난 물타기 장인'
const FILE_NAME = 'kurumi-quiz-result.png'

const CARD: ShareCard = {
  brand: '쿠루미 투자 대작전',
  eyebrow: 'GAME 2 · 내 투자 성향, 누구랑 닮았을까?',
  caption: '나의 결과',
  image: '/images/event/kurumi/quiz/kurumi.webp',
  headline: '나는 쿠루미형 투자자',
  headlineColor: 'primary',
  tag: '손절 버튼 고장 난 물타기 장인',
  box: { label: '한 줄 독설', text: '손절 버튼, 장식으로 달아 둔 거 아니죠?' },
  stats: [],
  cta: '나도 해 보기 →',
  url: 'yris.moe/event/kurumi/quiz',
  credit: '그림 출처: TMDB · 저작권은 각 권리사',
}

const PNG = new Blob(['png'], { type: 'image/png' })

/** 데이터 영역(`window.dataLayer`)에 들어간 `event_share`의 값 — 방문 분석은 GTM이 GA로 넘긴다. */
function shares(): unknown[] {
  return (window.dataLayer ?? []).flatMap((entry) =>
    typeof entry === 'object' &&
    entry !== null &&
    'event' in entry &&
    entry.event === 'event_share' &&
    'event_params' in entry
      ? [entry.event_params]
      : [],
  )
}

function shared(method: string) {
  return {
    event_id: 'kurumi_quiz',
    result_type: 'kurumi',
    share_method: method,
  }
}

/** 결과 화면처럼 알림 막대를 함께 둔다 — 알림은 막대 글자로 확인한다. */
function Harness({ createImage }: { createImage: CreateShareImage }) {
  const snackbar = useKurumiSnackbar()

  return (
    <>
      <ResultShare
        path={PATH}
        gamePath="/event/kurumi/quiz"
        title={TITLE}
        kakaoDescription={DESCRIPTION}
        analytics={{ eventId: 'kurumi_quiz', resultType: 'kurumi' }}
        fileName={FILE_NAME}
        card={CARD}
        createImage={createImage}
        onNotify={snackbar.notify}
      />
      <Snackbar message={snackbar.message} onDismiss={snackbar.dismiss} />
    </>
  )
}

async function openDialog(createImage: CreateShareImage) {
  const user = userEvent.setup()
  render(<Harness createImage={createImage} />)
  await user.click(screen.getByRole('button', { name: '결과 공유' }))
  const dialog = await screen.findByRole('dialog', { name: '결과 공유하기' })
  return { user, dialog: within(dialog) }
}

/** 공유 시트가 있는 휴대폰처럼 — 공유 시트에 실린 값을 남긴다. 파일도 실을 수 있다. */
function givenPhoneShare() {
  setMatchingMediaQueries([PHONE_LAYOUT_QUERY])
  const share = vi.fn<(data: ShareData) => Promise<void>>(() =>
    Promise.resolve(),
  )
  Object.defineProperty(navigator, 'share', {
    value: share,
    configurable: true,
  })
  Object.defineProperty(navigator, 'canShare', {
    value: (data: ShareData) => (data.files?.length ?? 0) > 0,
    configurable: true,
  })
  return share
}

/** 내려받기 — jsdom에는 파일 주소 만들기가 없고 `<a download>`를 누르면 이동을 시도해, 누른 링크만 남긴다. */
function givenDownload() {
  const downloads: { href: string; download: string }[] = []
  Object.defineProperty(URL, 'createObjectURL', {
    value: () => 'blob:kurumi-result',
    configurable: true,
  })
  Object.defineProperty(URL, 'revokeObjectURL', {
    value: () => {},
    configurable: true,
  })
  vi.spyOn(HTMLAnchorElement.prototype, 'click').mockImplementation(function (
    this: HTMLAnchorElement,
  ) {
    downloads.push({ href: this.href, download: this.download })
  })
  return downloads
}

beforeAll(async () => {
  await i18n.changeLanguage('ko')
})

afterEach(() => {
  vi.restoreAllMocks()
  Reflect.deleteProperty(window, 'dataLayer')
  Reflect.deleteProperty(navigator, 'share')
  Reflect.deleteProperty(navigator, 'canShare')
  Reflect.deleteProperty(URL, 'createObjectURL')
  Reflect.deleteProperty(URL, 'revokeObjectURL')
})

describe('ResultShare 결과 공유', () => {
  it('결과 공유를 누르면 「결과 공유하기」 창에 X·링크 복사·이미지 저장이 있고, 그때 결과 카드 이미지를 한 번 만들며 다 만들 때까지 이미지 저장은 바쁨 표시다', async () => {
    let finish: (blob: Blob) => void = () => {}
    const createImage = vi.fn<CreateShareImage>(
      () =>
        new Promise((resolve) => {
          finish = resolve
        }),
    )
    const { dialog } = await openDialog(createImage)

    expect(dialog.getByText('어디로 보낼까요?')).toBeVisible()
    expect(dialog.getByRole('link', { name: 'X에 올리기' })).toBeVisible()
    expect(dialog.getByRole('button', { name: '링크 복사' })).toBeEnabled()
    expect(createImage).toHaveBeenCalledExactlyOnceWith(CARD)
    const save = dialog.getByRole('button', { name: '이미지 저장' })
    expect(save).toBeDisabled()
    expect(save).toHaveAttribute('aria-busy', 'true')

    finish(PNG)

    await waitFor(() => expect(save).toBeEnabled())
    expect(dialog.getByRole('button', { name: '닫기' })).toBeEnabled()
  })

  it('카카오 키가 없는 빌드에서는 카카오톡이, PC에서는 다른 앱(기기 공유 시트)이 없다', async () => {
    givenDownload()
    const { dialog } = await openDialog(() => Promise.resolve(PNG))

    expect(
      dialog.queryByRole('button', { name: '카카오톡' }),
    ).not.toBeInTheDocument()
    expect(
      dialog.queryByRole('button', { name: '다른 앱' }),
    ).not.toBeInTheDocument()
  })

  it('X는 결과 제목과 결과 주소를 실은 글쓰기 창을 새 창으로 여는 링크다', async () => {
    const { dialog } = await openDialog(() => Promise.resolve(PNG))
    const x = dialog.getByRole('link', { name: 'X에 올리기' })

    const href = new URL(x.getAttribute('href') ?? '')
    expect(href.origin + href.pathname).toBe('https://x.com/intent/tweet')
    expect(href.searchParams.get('text')).toBe(TITLE)
    expect(href.searchParams.get('url')).toBe(URL_TEXT)
    expect(x).toHaveAttribute('target', '_blank')
    expect(x).toHaveAttribute('rel', 'noopener noreferrer')
  })

  it('링크 복사는 창을 닫고 결과 주소를 복사해 알림 막대로 알리며, 공유를 게임·결과와 함께 event_share로 센다', async () => {
    const { user, dialog } = await openDialog(() => Promise.resolve(PNG))

    await user.click(dialog.getByRole('button', { name: '링크 복사' }))

    expect(screen.queryByRole('dialog')).not.toBeInTheDocument()
    expect(await navigator.clipboard.readText()).toBe(URL_TEXT)
    expect(
      await screen.findByText(
        '주소를 복사했어요. 원하는 곳에 붙여 넣어 보세요.',
      ),
    ).toBeInTheDocument()
    expect(shares()).toStrictEqual([shared('copy')])
  })

  it('X를 누르면 창을 닫고 event_share로 센다', async () => {
    const { user, dialog } = await openDialog(() => Promise.resolve(PNG))
    const x = dialog.getByRole('link', { name: 'X에 올리기' })
    // jsdom은 새 창을 열지 못한다 — 이동만 막고 누름은 그대로 둔다.
    x.addEventListener('click', (event) => event.preventDefault())

    await user.click(x)

    expect(screen.queryByRole('dialog')).not.toBeInTheDocument()
    expect(shares()).toStrictEqual([shared('x')])
  })

  it('휴대폰에서 다른 앱을 누르면 창을 닫고 기기 공유 시트에 결과 제목과 주소를 싣는다', async () => {
    const share = givenPhoneShare()
    const { user, dialog } = await openDialog(() => Promise.resolve(PNG))

    await user.click(dialog.getByRole('button', { name: '다른 앱' }))

    expect(share).toHaveBeenCalledExactlyOnceWith({
      title: TITLE,
      url: URL_TEXT,
    })
    expect(screen.queryByRole('dialog')).not.toBeInTheDocument()
    await waitFor(() => expect(shares()).toStrictEqual([shared('native')]))
  })

  it('휴대폰에서 파일을 실을 수 있으면 이미지 저장은 공유 시트에 PNG 파일만 싣는다', async () => {
    const share = givenPhoneShare()
    const downloads = givenDownload()
    const { user, dialog } = await openDialog(() => Promise.resolve(PNG))
    const save = dialog.getByRole('button', { name: '이미지 저장' })
    await waitFor(() => expect(save).toBeEnabled())

    await user.click(save)

    expect(share).toHaveBeenCalledOnce()
    const [data] = share.mock.calls[0]
    expect(data.title).toBe(TITLE)
    expect(data.text).toBeUndefined()
    expect(data.url).toBeUndefined()
    expect(data.files).toHaveLength(1)
    expect(data.files?.[0].name).toBe(FILE_NAME)
    expect(data.files?.[0].type).toBe('image/png')
    expect(downloads).toHaveLength(0)
    expect(screen.queryByRole('dialog')).not.toBeInTheDocument()
    await waitFor(() => expect(shares()).toStrictEqual([shared('image')]))
  })

  it('PC에서 이미지 저장을 누르면 PNG를 내려받고 「결과 이미지를 저장했어요.」를 알리며 주소는 복사하지 않는다', async () => {
    const downloads = givenDownload()
    const { user, dialog } = await openDialog(() => Promise.resolve(PNG))
    const save = dialog.getByRole('button', { name: '이미지 저장' })
    await waitFor(() => expect(save).toBeEnabled())
    await navigator.clipboard.writeText('원래 클립보드')

    await user.click(save)

    expect(downloads).toStrictEqual([
      { href: 'blob:kurumi-result', download: FILE_NAME },
    ])
    expect(
      await screen.findByText('결과 이미지를 저장했어요.'),
    ).toBeInTheDocument()
    expect(await navigator.clipboard.readText()).toBe('원래 클립보드')
    expect(shares()).toStrictEqual([shared('image')])
  })

  it('이미지를 만들지 못하면 알림 막대로 알리고 링크 복사는 그대로 되며, 이미지 저장을 다시 누르면 다시 만든다', async () => {
    const createImage = vi.fn<CreateShareImage>(() =>
      Promise.reject(new Error('canvas 없음')),
    )
    const { user, dialog } = await openDialog(createImage)

    expect(
      await screen.findByText(
        '결과 이미지를 만들지 못했어요. 링크로는 공유할 수 있어요.',
      ),
    ).toBeInTheDocument()
    await user.click(dialog.getByRole('button', { name: '이미지 저장' }))
    expect(createImage).toHaveBeenCalledTimes(2)

    await user.click(dialog.getByRole('button', { name: '링크 복사' }))
    expect(await navigator.clipboard.readText()).toBe(URL_TEXT)
  })

  it('같은 결과로 창을 다시 열면 만들어 둔 이미지를 다시 쓴다', async () => {
    const createImage = vi.fn<CreateShareImage>(() => Promise.resolve(PNG))
    const { user, dialog } = await openDialog(createImage)
    await waitFor(() =>
      expect(dialog.getByRole('button', { name: '이미지 저장' })).toBeEnabled(),
    )

    await user.click(dialog.getByRole('button', { name: '닫기' }))
    expect(screen.queryByRole('dialog')).not.toBeInTheDocument()
    await user.click(screen.getByRole('button', { name: '결과 공유' }))

    expect(
      await screen.findByRole('dialog', { name: '결과 공유하기' }),
    ).toBeInTheDocument()
    expect(createImage).toHaveBeenCalledOnce()
  })
})
