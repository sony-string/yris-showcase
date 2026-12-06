import { render, screen, waitFor, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { afterEach, beforeAll, describe, expect, it, vi } from 'vitest'
import { PHONE_LAYOUT_QUERY } from '@/hooks/use-phone-layout'
import { i18n } from '@/lib/i18n'
import { siteImageFeed } from '@/lib/kakao-share'
import { setMatchingMediaQueries } from '@/test/match-media'
import { useEventShare } from '../use-event-share'
import { heroineById } from './quiz-data'
import type { Heroine } from './quiz-data'
import type { CreateResultImage, ResultCard } from './share/result-card'
import { ShareCard } from './ShareCard'

/**
 * 결과 화면 공유 카드의 「결과 이미지 저장」 — jsdom은 canvas로 그림을 그리지 못해, 이미지 만들기는 가짜
 * (`createImage`)를 넘긴다. 공유 창·파일 공유 가능 여부·내려받기는 브라우저 API라 테스트마다 달았다가 걷는다.
 */

const URL_TEXT = 'https://yris.moe/event/student-council?t=hisako'
const TITLE = '학생회에도 구멍은 있다! 내 취향 히로인은?'
const PNG = new Blob(['png'], { type: 'image/png' })
const HISAKO = heroineById('hisako')

function Harness({
  heroine,
  createImage,
}: {
  heroine: Heroine
  createImage: CreateResultImage
}) {
  const share = useEventShare({
    url: URL_TEXT,
    title: TITLE,
    text: TITLE,
    kakaoFeed: siteImageFeed({
      title: TITLE,
      description: '',
      url: URL_TEXT,
      buttons: [],
    }),
    analytics: { eventId: 'student_council', resultType: heroine.id },
  })

  return (
    <ShareCard
      url={URL_TEXT}
      share={share}
      heroine={heroine}
      createImage={createImage}
    />
  )
}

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

const IMAGE_SHARED = {
  event_id: 'student_council',
  result_type: 'hisako',
  share_method: 'image',
}

function region() {
  return within(screen.getByRole('region', { name: '친구에게 공유하기' }))
}

function saveButton() {
  return region().getByRole('button', {
    name: /결과 이미지 저장|이미지 만드는 중/,
  })
}

/** 파일을 실을 수 있는 휴대폰처럼 — 공유 창에 실린 값을 남긴다. */
function givenFileShare() {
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
    value: () => 'blob:student-council-result',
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

describe('ShareCard 결과 이미지 저장', () => {
  it('결과 공유 카드가 뜨면 결과 카드 이미지를 한 번 만들고, 다 만들 때까지 「이미지 만드는 중…」 바쁨 표시로 못 누른다', async () => {
    let finish: (blob: Blob) => void = () => {}
    const createImage = vi.fn<CreateResultImage>(
      () =>
        new Promise((resolve) => {
          finish = resolve
        }),
    )
    render(<Harness heroine={HISAKO} createImage={createImage} />)

    expect(saveButton()).toHaveTextContent('이미지 만드는 중…')
    expect(saveButton()).toBeDisabled()
    expect(saveButton()).toHaveAttribute('aria-busy', 'true')
    expect(createImage).toHaveBeenCalledOnce()
    expect(createImage.mock.calls[0][0]).toMatchObject<Partial<ResultCard>>({
      heroineId: 'hisako',
      stillSrc: '/images/event/student-council/still-hisako-320.webp',
      work: '학생회에도 구멍은 있다!',
      heading: '당신의 취향 히로인은',
      name: '코토부키 히사코!',
      role: '학생회장',
      weakFor: '당신은 다 잘하는데 다정하기까지 한 타입에 약한 사람',
      url: 'yris.moe/event/student-council',
    })

    finish(PNG)

    await waitFor(() => expect(saveButton()).toBeEnabled())
    expect(saveButton()).toHaveTextContent('결과 이미지 저장')
  })

  it('반전 문구가 있는 오토리 탄은 카드에도 「(참고: 남자입니다)」와 한 줄을 싣는다', () => {
    const createImage = vi.fn<CreateResultImage>(() => Promise.resolve(PNG))
    render(<Harness heroine={heroineById('tan')} createImage={createImage} />)

    expect(createImage.mock.calls[0][0].twist).toEqual({
      note: '(참고: 남자입니다)',
      line: '취향에 성별은 상관없죠!',
    })
  })

  it('PC에서 「결과 이미지 저장」을 누르면 yris-student-council-<히로인>.png로 내려받고 「결과 이미지를 저장했어요」를 알리며 event_share(image)로 센다', async () => {
    const user = userEvent.setup()
    const downloads = givenDownload()
    render(
      <Harness heroine={HISAKO} createImage={() => Promise.resolve(PNG)} />,
    )
    await waitFor(() => expect(saveButton()).toBeEnabled())

    await user.click(saveButton())

    expect(downloads).toEqual([
      {
        href: 'blob:student-council-result',
        download: 'yris-student-council-hisako.png',
      },
    ])
    expect(region().getByRole('status')).toHaveTextContent(
      '결과 이미지를 저장했어요',
    )
    expect(shares()).toStrictEqual([IMAGE_SHARED])
  })

  it('파일을 실을 수 있는 휴대폰에서는 공유 창에 PNG 파일과 제목을 실어 연다(내려받지 않는다)', async () => {
    const user = userEvent.setup()
    const share = givenFileShare()
    const downloads = givenDownload()
    render(
      <Harness heroine={HISAKO} createImage={() => Promise.resolve(PNG)} />,
    )
    await waitFor(() => expect(saveButton()).toBeEnabled())

    await user.click(saveButton())

    expect(share).toHaveBeenCalledOnce()
    const data = share.mock.calls[0][0]
    expect(data.title).toBe(TITLE)
    expect(data.files).toHaveLength(1)
    expect(data.files?.[0].name).toBe('yris-student-council-hisako.png')
    expect(data.files?.[0].type).toBe('image/png')
    expect(downloads).toEqual([])
    await waitFor(() => expect(shares()).toStrictEqual([IMAGE_SHARED]))
  })

  it('휴대폰에서 공유 창을 닫으면 안내 없이 끝나고 내려받지 않으며 공유로 세지 않는다', async () => {
    const user = userEvent.setup()
    const share = givenFileShare()
    share.mockRejectedValue(new DOMException('닫음', 'AbortError'))
    const downloads = givenDownload()
    render(
      <Harness heroine={HISAKO} createImage={() => Promise.resolve(PNG)} />,
    )
    await waitFor(() => expect(saveButton()).toBeEnabled())

    await user.click(saveButton())

    await waitFor(() => expect(share).toHaveBeenCalledOnce())
    expect(downloads).toEqual([])
    expect(region().getByRole('status')).toBeEmptyDOMElement()
    expect(shares()).toStrictEqual([])
  })

  it('이미지를 만들지 못했으면 누를 때 「한 번 더 눌러 주세요」를 알리고 다시 만든다', async () => {
    const user = userEvent.setup()
    const createImage = vi
      .fn<CreateResultImage>()
      .mockRejectedValueOnce(new Error('글꼴 없음'))
      .mockResolvedValue(PNG)
    render(<Harness heroine={HISAKO} createImage={createImage} />)
    await waitFor(() => expect(saveButton()).toBeEnabled())

    await user.click(saveButton())

    expect(region().getByRole('status')).toHaveTextContent(
      '이미지를 만들지 못했어요. 한 번 더 눌러 주세요',
    )
    await waitFor(() => expect(createImage).toHaveBeenCalledTimes(2))
    await waitFor(() => expect(saveButton()).toBeEnabled())
  })
})
