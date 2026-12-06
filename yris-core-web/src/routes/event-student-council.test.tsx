import { afterEach, describe, expect, it, vi } from 'vitest'
import { act, screen, waitFor, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import type { UserEvent } from '@testing-library/user-event'
import { TMDB_LOGO_SRC, TMDB_NOTICE } from '@/components/Footer'
import { PHONE_LAYOUT_QUERY } from '@/hooks/use-phone-layout'
import { setMatchingMediaQueries } from '@/test/match-media'
import { renderApp } from '@/test/test-utils'
import type { HeroineId } from '@/routes/-event/student-council/quiz-data'
import ko from '@/locales/ko.json'
import en from '@/locales/en.json'

/**
 * 「내 취향 히로인은?」 퀴즈(`/event/student-council`) — 시작부터 결과·공유·친구의 결과까지 화면 흐름을 본다.
 *
 * 공유 창(`navigator.share`)은 jsdom에 없어 테스트가 직접 단다. 클립보드는 `userEvent.setup()`이 다는 가짜를
 * 쓴다. 기본은 PC 배치이고, 휴대폰 갈래는 렌더 전에 터치 기기 쿼리를 맞춘다. 그림은 jsdom이 받지 않으므로
 * 실패는 테스트가 그림에 `error`를 보내 흉내 낸다.
 */

const PATH = '/event/student-council'
const SHARE_URL = 'https://yris.moe/event/student-council'
const MESSAGES = ko as Record<string, string>
const EN_MESSAGES = en as Record<string, string>
const IMAGE_DIR = '/images/event/student-council'
const QUESTION_COUNT = 7

function text(key: string, messages = MESSAGES): string {
  const value = messages[key]
  if (value === undefined) throw new Error(`없는 번역 키예요: ${key}`)
  return value
}

const name = (id: HeroineId, messages = MESSAGES) =>
  text(`event.studentCouncil.heroine.${id}.name`, messages)
const prompt = (number: number) =>
  text(`event.studentCouncil.q${number}.prompt`)
const option = (number: number, id: HeroineId) =>
  text(`event.studentCouncil.q${number}.option.${id}`)

/** 히사코 4점·아리스 2점·코마로 1점 — 결과 코토부키 히사코, 2위 테루이 아리스. */
const HISAKO_ANSWERS: readonly HeroineId[] = [
  'hisako',
  'arisu',
  'hisako',
  'arisu',
  'hisako',
  'komaro',
  'hisako',
]

/** 탄 4점·히사코·아리스·코마로 1점 — 결과 오토리 탄, 2위는 1점 동점 중 가장 나중(7번)에 고른 코마로. */
const TAN_ANSWERS: readonly HeroineId[] = [
  'tan',
  'tan',
  'hisako',
  'tan',
  'arisu',
  'tan',
  'komaro',
]

/** 사토미 3점·탄 2점·히사코·코마로 1점 — 결과 히라츠카 사토미, 2위 오토리 탄. */
const SATOMI_THEN_TAN_ANSWERS: readonly HeroineId[] = [
  'satomi',
  'tan',
  'satomi',
  'tan',
  'satomi',
  'hisako',
  'komaro',
]

const TWIST_NOTE = '(참고: 남자입니다)'
const TWIST_LINE = '취향에 성별은 상관없죠!'

afterEach(() => {
  Reflect.deleteProperty(navigator, 'share')
  vi.restoreAllMocks()
})

async function startQuiz(user: UserEvent, messages = MESSAGES) {
  await renderApp({
    initialPath: PATH,
    language: messages === EN_MESSAGES ? 'en' : 'ko',
  })
  await user.click(
    screen.getByRole('button', {
      name: text('event.studentCouncil.start', messages),
    }),
  )
}

/** `from`번 문항부터 차례로 답한다. 보기는 `messages` 언어의 문구로 찾는다. */
async function answer(
  user: UserEvent,
  answers: readonly HeroineId[],
  from = 1,
  messages = MESSAGES,
) {
  for (const [offset, id] of answers.entries()) {
    const number = from + offset
    await user.click(
      screen.getByRole('button', {
        name: text(`event.studentCouncil.q${number}.option.${id}`, messages),
      }),
    )
  }
}

function questionHeading(number: number) {
  return screen.getByRole('heading', { level: 2, name: prompt(number) })
}

function progress() {
  return screen.getByRole('progressbar', {
    name: text('event.studentCouncil.progressLabel'),
  })
}

function resultHeading(messages = MESSAGES) {
  return screen.getByRole('heading', {
    level: 2,
    name: new RegExp(
      `^${text('event.studentCouncil.result.heading', messages)}`,
    ),
  })
}

function guideCta(messages = MESSAGES) {
  return screen.getByRole('link', {
    name: text('event.studentCouncil.guideCta.title', messages),
  })
}

function shareRegion() {
  return screen.getByRole('region', { name: ko['event.share.heading'] })
}

function shareButton() {
  return within(shareRegion()).getByRole('button', {
    name: ko['event.share.share'],
  })
}

/** 데이터 영역(`window.dataLayer`)에 마지막으로 들어간 `event_share`의 값 — 방문 분석은 GTM이 GA로 넘긴다. */
function lastShare(): unknown {
  return (window.dataLayer ?? [])
    .flatMap((entry) =>
      typeof entry === 'object' &&
      entry !== null &&
      'event' in entry &&
      entry.event === 'event_share' &&
      'event_params' in entry
        ? [entry.event_params]
        : [],
    )
    .at(-1)
}

function copyButton() {
  return within(shareRegion()).getByRole('button', {
    name: ko['event.share.copy'],
  })
}

function queryShareButton() {
  return within(shareRegion()).queryByRole('button', {
    name: ko['event.share.share'],
  })
}

function xLink() {
  return within(shareRegion()).getByRole('link', {
    name: ko['event.share.x'],
  })
}

/** X 글쓰기 창 주소에 실린 문구·주소. */
function xParams() {
  const href = new URL(xLink().getAttribute('href') ?? '')
  return {
    intent: `${href.origin}${href.pathname}`,
    text: href.searchParams.get('text'),
    url: href.searchParams.get('url'),
  }
}

function shareAddress() {
  return within(shareRegion()).getByRole('textbox', {
    name: ko['event.share.address'],
  })
}

function queryShareAddress() {
  return within(shareRegion()).queryByRole('textbox', {
    name: ko['event.share.address'],
  })
}

function querySaveImageButton() {
  return within(shareRegion()).queryByRole('button', {
    name: ko['event.share.saveImage'],
  })
}

/** 공유 카드의 안내 줄 — 복사했는지·막혔는지를 알린다. */
function shareStatus() {
  return within(shareRegion()).getByRole('status')
}

function givenShareSheet(result: () => Promise<void>) {
  const share = vi.fn(result)
  Object.defineProperty(navigator, 'share', {
    configurable: true,
    writable: true,
    value: share,
  })
  return share
}

describe('/event/student-council', () => {
  it('시작 화면에 작품 이름·제목·설명·개그 한 줄·복선 한 줄·후보 5명 그림과 「시작하기」를 보이고 공유 영역을 그린다', async () => {
    await renderApp({ initialPath: PATH })

    expect(
      screen.getByRole('heading', {
        level: 1,
        name: '내 취향 히로인은?',
      }),
    ).toBeVisible()
    expect(screen.getByText(text('event.studentCouncil.work'))).toBeVisible()
    expect(
      screen.getByText(text('event.studentCouncil.description')),
    ).toBeVisible()
    expect(
      screen.getByText('주의: 당신의 취향, 이미 학생회에 다 들켰습니다'),
    ).toBeVisible()
    expect(
      screen.getByText('※ 히로인이 전부 여자라고는 안 했습니다'),
    ).toBeVisible()
    for (const id of ['hisako', 'arisu', 'komaro', 'satomi', 'tan'] as const) {
      const image = screen.getByRole('img', { name: name(id) })
      expect(image).toHaveAttribute('width')
      expect(image).toHaveAttribute('height')
    }
    expect(
      screen.getByRole('button', { name: text('event.studentCouncil.start') }),
    ).toBeVisible()
    expect(xLink()).toBeVisible()
    expect(copyButton()).toBeVisible()
    expect(queryShareAddress()).not.toBeInTheDocument()
  })

  it('주인공 미즈노에 우메는 시작 화면 그림에 없고 오토리 탄은 후보로 있으며 반전 문구는 아직 없다', async () => {
    await renderApp({ initialPath: PATH })

    expect(
      screen.queryByRole('img', { name: '미즈노에 우메' }),
    ).not.toBeInTheDocument()
    expect(screen.getByRole('img', { name: '오토리 탄' })).toBeVisible()
    expect(screen.queryByText(TWIST_NOTE)).not.toBeInTheDocument()
  })

  it('시작 화면에 작품 공식 키 비주얼을 설명 아래 16:9 표지로 보인다', async () => {
    await renderApp({ initialPath: PATH })

    const keyVisual = screen.getByRole('img', {
      name: text('event.studentCouncil.keyVisualAlt'),
    })
    expect(keyVisual).toBeVisible()
    expect(keyVisual).toHaveAttribute(
      'src',
      `${IMAGE_DIR}/key-visual-1280.webp`,
    )
    expect(keyVisual).toHaveAttribute(
      'srcset',
      `${IMAGE_DIR}/key-visual-640.webp 640w, ${IMAGE_DIR}/key-visual-1280.webp 1280w`,
    )
    expect(keyVisual).toHaveAttribute('width', '1280')
    expect(keyVisual).toHaveAttribute('height', '720')
    expect(keyVisual).toHaveAttribute('loading', 'eager')
    // 설명 다음, 히로인 판 앞이다.
    const description = screen.getByText(
      text('event.studentCouncil.description'),
    )
    const board = screen.getByRole('img', { name: name('hisako') })
    expect(
      description.compareDocumentPosition(keyVisual) &
        Node.DOCUMENT_POSITION_FOLLOWING,
    ).toBeTruthy()
    expect(
      keyVisual.compareDocumentPosition(board) &
        Node.DOCUMENT_POSITION_FOLLOWING,
    ).toBeTruthy()
  })

  it('사이트 머리줄·바닥줄 없이 구석 로고와 「Yris로 가기」가 메인으로 이어지고 맨 아래 출처 줄이 보인다', async () => {
    await renderApp({ initialPath: PATH })

    expect(screen.queryByRole('banner')).not.toBeInTheDocument()
    expect(screen.queryByRole('contentinfo')).not.toBeInTheDocument()
    expect(screen.queryByRole('navigation')).not.toBeInTheDocument()
    expect(
      screen.queryByRole('searchbox', { name: ko['nav.searchPlaceholder'] }),
    ).not.toBeInTheDocument()

    expect(screen.getByRole('link', { name: 'YRIS' })).toHaveAttribute(
      'href',
      '/',
    )
    expect(
      screen.getByRole('link', { name: text('event.studentCouncil.goToYris') }),
    ).toHaveAttribute('href', '/')
    expect(
      screen.getByText(text('event.studentCouncil.credit.artwork')),
    ).toBeVisible()
  })

  it('맨 아래 출처 줄에 작품 그림(TMDB)·캐릭터 그림 출처와 TMDB 로고·고지 원문을 보이고 자리표시 문구는 없다', async () => {
    await renderApp({ initialPath: PATH })

    expect(
      screen.getByText('작품 그림: TMDB · 저작권은 각 권리사에 있어요'),
    ).toBeVisible()
    expect(screen.getByText('캐릭터 그림: Yris 가이드 관계도')).toBeVisible()
    const notice = screen.getByText(TMDB_NOTICE)
    expect(notice).toBeVisible()
    expect(notice).toHaveAttribute('lang', 'en')
    expect(screen.getByRole('img', { name: 'TMDB' })).toHaveAttribute(
      'src',
      TMDB_LOGO_SRC,
    )
    expect(screen.queryByText('출처 표시 자리')).not.toBeInTheDocument()
    expect(screen.queryByText(/TMDB 자료는 쓰지 않음/)).not.toBeInTheDocument()
  })

  it.each([
    [
      '한국어',
      MESSAGES,
      'Yris는 『학생회에도 구멍은 있다!』의 원작자·제작사·권리사와 제휴·후원·승인 관계가 없습니다. 『학생회에도 구멍은 있다!』와 등장인물의 권리는 각 권리사에 있습니다.',
    ],
    [
      '영어',
      EN_MESSAGES,
      'Yris is not affiliated with, sponsored by, or endorsed by the creators, producers, or rights holders of Even the Student Council Has Its Holes! Even the Student Council Has Its Holes! and its characters belong to their respective rights holders.',
    ],
  ])(
    '%s 화면의 시작·결과 화면 맨 아래 출처 줄에 Yris가 작품 권리사와 관계없다는 고지가 TMDB 고지 아래에 보인다',
    async (_language, messages, disclaimer) => {
      const user = userEvent.setup()
      await renderApp({
        initialPath: PATH,
        language: messages === EN_MESSAGES ? 'en' : 'ko',
      })

      const expectDisclaimerBelowTmdbNotice = () => {
        const line = screen.getByText(disclaimer)
        expect(line).toBeVisible()
        expect(
          screen.getByText(TMDB_NOTICE).compareDocumentPosition(line) &
            Node.DOCUMENT_POSITION_FOLLOWING,
        ).toBeTruthy()
      }

      expectDisclaimerBelowTmdbNotice()

      await user.click(
        screen.getByRole('button', {
          name: text('event.studentCouncil.start', messages),
        }),
      )
      await answer(user, HISAKO_ANSWERS, 1, messages)
      expect(resultHeading(messages)).toBeVisible()

      expectDisclaimerBelowTmdbNotice()
    },
  )

  it('문서 제목·설명·대표 주소를 이벤트 값으로 단다', async () => {
    await renderApp({ initialPath: PATH })

    await waitFor(() => {
      expect(document.title).toBe(
        `학생회에도 구멍은 있다! 내 취향 히로인은? | ${ko['meta.siteName']}`,
      )
    })
    expect(
      document.head
        .querySelector('meta[name="description"]')
        ?.getAttribute('content'),
    ).toBe(ko['meta.eventStudentCouncil.description'])
    expect(
      document.head.querySelector<HTMLLinkElement>('link[rel="canonical"]')
        ?.href,
    ).toBe(`${window.location.origin}${PATH}`)
  })

  it('「시작하기」를 누르면 1 / 7 문항이 보이고 포커스가 질문 제목으로 옮겨 간다', async () => {
    const user = userEvent.setup()
    await startQuiz(user)

    expect(questionHeading(1)).toHaveFocus()
    expect(progress()).toHaveAttribute(
      'aria-valuetext',
      `1 / ${QUESTION_COUNT}`,
    )
    expect(screen.getAllByRole('button', { pressed: false })).toHaveLength(5)
    expect(
      screen.queryByRole('button', { name: text('event.studentCouncil.back') }),
    ).not.toBeInTheDocument()
  })

  it('보기를 고르면 다음 문항으로 넘어가고 7문항에 답하면 점수가 가장 높은 히로인이 「당신의 취향 히로인은 ○○!」로 나온다', async () => {
    const user = userEvent.setup()
    await startQuiz(user)

    await answer(user, HISAKO_ANSWERS.slice(0, 2))
    expect(questionHeading(3)).toHaveFocus()
    expect(progress()).toHaveAttribute(
      'aria-valuetext',
      `3 / ${QUESTION_COUNT}`,
    )

    await answer(user, HISAKO_ANSWERS.slice(2), 3)

    expect(resultHeading()).toHaveTextContent(
      `당신의 취향 히로인은 ${name('hisako')}!`,
    )
    expect(resultHeading()).toHaveFocus()
    expect(screen.getByText('학생회장')).toBeVisible()
    expect(screen.getByRole('img', { name: name('hisako') })).toBeVisible()
    expect(
      screen.getByRole('img', { name: `${name('hisako')} 애니 장면 컷` }),
    ).toHaveAttribute('src', `${IMAGE_DIR}/still-hisako-320.webp`)
    expect(screen.queryByRole('progressbar')).not.toBeInTheDocument()
  })

  it('결과 화면에 「당신은 ~한 타입에 약한 사람」 3줄과 그 히로인의 매력 포인트 3줄을 보인다', async () => {
    const user = userEvent.setup()
    await startQuiz(user)
    await answer(user, HISAKO_ANSWERS)

    const weakFor = screen.getByRole('region', {
      name: '당신은 다 잘하는데 다정하기까지 한 타입에 약한 사람',
    })
    expect(within(weakFor).getAllByRole('listitem')).toHaveLength(3)
    expect(
      within(weakFor).getByText(
        text('event.studentCouncil.heroine.hisako.weak1'),
      ),
    ).toBeVisible()

    const charm = screen.getByRole('region', {
      name: `${name('hisako')}의 매력 포인트`,
    })
    expect(within(charm).getAllByRole('listitem')).toHaveLength(3)
    expect(
      within(charm).getByText(
        text('event.studentCouncil.heroine.hisako.charm2'),
      ),
    ).toBeVisible()
  })

  it('결과 화면에 2위 히로인을 보인다', async () => {
    const user = userEvent.setup()
    await startQuiz(user)
    await answer(user, HISAKO_ANSWERS)

    const runnerUp = screen.getByRole('region', {
      name: text('event.studentCouncil.result.runnerUp'),
    })
    expect(within(runnerUp).getByText(name('arisu'))).toBeVisible()
    expect(
      within(runnerUp).getByRole('img', { name: name('arisu') }),
    ).toBeVisible()
    expect(
      within(runnerUp).getByText(
        text('event.studentCouncil.heroine.arisu.role'),
      ),
    ).toBeVisible()
  })

  it('탄이 1위인 답이면 「오토리 탄!」 결과에 반전 문구와 탄 그림·장면 컷·풀이를 보이고 공유 주소는 ?t=tan이다', async () => {
    const user = userEvent.setup()
    await startQuiz(user)
    await answer(user, TAN_ANSWERS)

    expect(resultHeading()).toHaveTextContent(
      `당신의 취향 히로인은 ${name('tan')}!`,
    )
    expect(resultHeading()).toHaveTextContent('오토리 탄!')
    expect(screen.getByText(TWIST_NOTE)).toBeVisible()
    expect(screen.getByText(TWIST_LINE)).toBeVisible()
    // 반전 문구는 이름 바로 다음, 직책 알약 앞이다.
    expect(
      resultHeading().compareDocumentPosition(screen.getByText(TWIST_NOTE)) &
        Node.DOCUMENT_POSITION_FOLLOWING,
    ).toBeTruthy()
    expect(
      screen
        .getByText(TWIST_LINE)
        .compareDocumentPosition(screen.getByText('홍보')) &
        Node.DOCUMENT_POSITION_FOLLOWING,
    ).toBeTruthy()
    expect(screen.getByRole('img', { name: name('tan') })).toHaveAttribute(
      'src',
      expect.stringContaining('25:character:tan-otori.'),
    )
    expect(
      screen.getByRole('img', { name: `${name('tan')} 애니 장면 컷` }),
    ).toHaveAttribute('src', `${IMAGE_DIR}/still-tan-320.webp`)
    expect(
      screen.getByRole('region', {
        name: text('event.studentCouncil.heroine.tan.weakFor'),
      }),
    ).toBeVisible()
    const charm = screen.getByRole('region', {
      name: `${name('tan')}의 매력 포인트`,
    })
    expect(within(charm).getAllByRole('listitem')).toHaveLength(3)
    const runnerUp = screen.getByRole('region', {
      name: text('event.studentCouncil.result.runnerUp'),
    })
    expect(within(runnerUp).getByText(name('komaro'))).toBeVisible()
    expect(xParams().url).toBe(`${SHARE_URL}?t=tan`)
  })

  it('영어 화면의 탄 결과도 반전 문구를 보인다', async () => {
    const user = userEvent.setup()
    await startQuiz(user, EN_MESSAGES)
    await answer(user, TAN_ANSWERS, 1, EN_MESSAGES)

    expect(resultHeading(EN_MESSAGES)).toHaveTextContent(
      'Your type of heroine is Tan Otori!',
    )
    expect(screen.getByText("(FYI: he's a boy)")).toBeVisible()
    expect(screen.getByText('Your type knows no gender!')).toBeVisible()
  })

  it('다른 후보가 1위면 반전 문구가 없다', async () => {
    const user = userEvent.setup()
    await startQuiz(user)
    await answer(user, HISAKO_ANSWERS)

    expect(screen.queryByText(TWIST_NOTE)).not.toBeInTheDocument()
    expect(screen.queryByText(TWIST_LINE)).not.toBeInTheDocument()
  })

  it('탄이 2위면 2위 카드에 탄 이름·직책·그림을 보이고 1위 카드에 반전 문구는 없다', async () => {
    const user = userEvent.setup()
    await startQuiz(user)
    await answer(user, SATOMI_THEN_TAN_ANSWERS)

    expect(resultHeading()).toHaveTextContent(name('satomi'))
    const runnerUp = screen.getByRole('region', {
      name: text('event.studentCouncil.result.runnerUp'),
    })
    expect(within(runnerUp).getByText(name('tan'))).toBeVisible()
    expect(within(runnerUp).getByText('홍보')).toBeVisible()
    expect(
      within(runnerUp).getByRole('img', { name: name('tan') }),
    ).toBeVisible()
    expect(screen.queryByText(TWIST_NOTE)).not.toBeInTheDocument()
  })

  it('결과 화면 맨 아래 Yris 안내 카드가 작품 1화 가이드로 이어지고 한 줄 설명과 한국어 포스터를 보인다', async () => {
    const user = userEvent.setup()
    await startQuiz(user)
    await answer(user, HISAKO_ANSWERS)

    const cta = guideCta()
    expect(cta).toHaveTextContent(
      'Yris에서 『학생회에도 구멍은 있다!』 1화 가이드 보기 →',
    )
    expect(cta).toHaveAttribute('href', '/anime/25/guide/1/1')
    expect(cta).toHaveAccessibleDescription(
      '1화에서 무슨 일이 있었는지, 등장인물 관계까지 정리돼 있어요',
    )
    expect(cta.querySelector('img')).toHaveAttribute(
      'src',
      `${IMAGE_DIR}/poster-ko-400.webp`,
    )
    // 옛 「가이드 보러 가기」 버튼은 이 카드로 바뀌었다.
    expect(
      screen.queryByRole('link', { name: '가이드 보러 가기' }),
    ).not.toBeInTheDocument()
    // 결과 화면의 마지막 링크다(공유 카드 앞).
    expect(
      cta.compareDocumentPosition(shareRegion()) &
        Node.DOCUMENT_POSITION_FOLLOWING,
    ).toBeTruthy()
  })

  it('영어 화면의 결과는 영어 문구이고 Yris 안내 카드 포스터는 영어 제목 로고판이다', async () => {
    const user = userEvent.setup()
    await startQuiz(user, EN_MESSAGES)
    await answer(user, HISAKO_ANSWERS, 1, EN_MESSAGES)

    expect(resultHeading(EN_MESSAGES)).toHaveTextContent(
      `Your type of heroine is ${name('hisako', EN_MESSAGES)}!`,
    )
    const cta = guideCta(EN_MESSAGES)
    expect(cta).toHaveAttribute('href', '/anime/25/guide/1/1')
    expect(cta.querySelector('img')).toHaveAttribute(
      'src',
      `${IMAGE_DIR}/poster-en-400.webp`,
    )
  })

  it('이전 문항으로 돌아가면 고른 보기가 표시되고 다시 고르면 그 문항의 점수가 바뀐다', async () => {
    const user = userEvent.setup()
    await startQuiz(user)
    // 1번을 사토미로 고른 채 아래처럼 끝내면 사토미 3점으로 사토미가 결과다.
    await answer(user, ['satomi'])

    await user.click(
      screen.getByRole('button', { name: text('event.studentCouncil.back') }),
    )

    expect(questionHeading(1)).toHaveFocus()
    expect(
      screen.getByRole('button', { name: option(1, 'satomi') }),
    ).toHaveAttribute('aria-pressed', 'true')

    // 코마로로 바꾸면 코마로·사토미·히사코 2점씩 동점 — 가장 나중(7번)에 고른 코마로가 이긴다. 1번 점수가
    // 덮이지 않고 쌓였다면 사토미 3점이 이긴다.
    await answer(user, [
      'komaro',
      'satomi',
      'hisako',
      'satomi',
      'arisu',
      'hisako',
      'komaro',
    ])

    expect(resultHeading()).toHaveTextContent(name('komaro'))
  })

  it('앞 문항으로 돌아가면 전에 고른 보기에만 「✔」가 붙는다', async () => {
    const user = userEvent.setup()
    await startQuiz(user)
    await answer(user, ['hisako', 'arisu', 'komaro'])

    await user.click(
      screen.getByRole('button', { name: text('event.studentCouncil.back') }),
    )

    expect(questionHeading(3)).toHaveFocus()
    const chosen = screen.getByRole('button', { name: option(3, 'komaro') })
    expect(chosen).toHaveAttribute('aria-pressed', 'true')
    expect(chosen).toHaveTextContent('✔')
    for (const id of ['hisako', 'arisu', 'satomi', 'tan'] as const) {
      const other = screen.getByRole('button', { name: option(3, id) })
      expect(other).toHaveAttribute('aria-pressed', 'false')
      expect(other).not.toHaveTextContent('✔')
    }
  })

  it('「다시 하기」를 누르면 고른 답을 비우고 1번 문항부터 다시 시작한다', async () => {
    const user = userEvent.setup()
    await startQuiz(user)
    await answer(user, HISAKO_ANSWERS)

    await user.click(
      screen.getByRole('button', {
        name: text('event.studentCouncil.result.retry'),
      }),
    )

    expect(questionHeading(1)).toHaveFocus()
    expect(progress()).toHaveAttribute(
      'aria-valuetext',
      `1 / ${QUESTION_COUNT}`,
    )
    expect(
      screen.queryByRole('button', { pressed: true }),
    ).not.toBeInTheDocument()
  })

  it('그림을 받지 못하면 이름 첫 글자 칸으로 바꾸고 이름은 그대로 읽힌다', async () => {
    await renderApp({ initialPath: PATH })
    const image = screen.getByRole('img', { name: name('hisako') })

    act(() => {
      image.dispatchEvent(new Event('error'))
    })

    const fallback = screen.getByRole('img', { name: name('hisako') })
    expect(fallback.tagName).not.toBe('IMG')
    expect(fallback).toHaveTextContent('코')
  })

  it('결과 장면 컷을 받지 못하면 컷만 빠지고 관계도 그림은 남는다', async () => {
    const user = userEvent.setup()
    await startQuiz(user)
    await answer(user, HISAKO_ANSWERS)
    const still = screen.getByRole('img', {
      name: `${name('hisako')} 애니 장면 컷`,
    })

    act(() => {
      still.dispatchEvent(new Event('error'))
    })

    expect(
      screen.queryByRole('img', { name: `${name('hisako')} 애니 장면 컷` }),
    ).not.toBeInTheDocument()
    expect(screen.getAllByRole('img', { name: name('hisako') })).toHaveLength(1)
  })
})

describe('/event/student-council 친구의 결과', () => {
  it('공유 주소(?t=)로 들어오면 키 비주얼 자리에 「친구의 결과」와 「나도 해 보기」를 보인다', async () => {
    await renderApp({ initialPath: `${PATH}?t=arisu` })

    const friend = screen.getByRole('region', {
      name: text('event.studentCouncil.friend.heading'),
    })
    expect(
      within(friend).getByText(`친구의 취향 히로인은 ${name('arisu')}!`),
    ).toBeVisible()
    expect(
      within(friend).getByRole('img', { name: name('arisu') }),
    ).toBeVisible()
    expect(
      screen.queryByRole('img', {
        name: text('event.studentCouncil.keyVisualAlt'),
      }),
    ).not.toBeInTheDocument()
    expect(
      screen.queryByRole('button', {
        name: text('event.studentCouncil.start'),
      }),
    ).not.toBeInTheDocument()
    expect(screen.getByRole('button', { name: '나도 해 보기' })).toBeVisible()
  })

  it('친구 결과가 탄(?t=tan)이면 「친구의 취향 히로인은 오토리 탄!」에 「(참고: 남자입니다)」를 덧붙인다', async () => {
    await renderApp({ initialPath: `${PATH}?t=tan` })

    const friend = screen.getByRole('region', {
      name: text('event.studentCouncil.friend.heading'),
    })
    expect(
      within(friend).getByText('친구의 취향 히로인은 오토리 탄!'),
    ).toBeVisible()
    expect(within(friend).getByText(TWIST_NOTE)).toBeVisible()
    expect(within(friend).getByRole('img', { name: name('tan') })).toBeVisible()
    expect(screen.getByRole('button', { name: '나도 해 보기' })).toBeVisible()
  })

  it('다른 친구 결과에는 반전 문구가 없다', async () => {
    await renderApp({ initialPath: `${PATH}?t=hisako` })

    const friend = screen.getByRole('region', {
      name: text('event.studentCouncil.friend.heading'),
    })
    expect(within(friend).queryByText(TWIST_NOTE)).not.toBeInTheDocument()
  })

  it('「나도 해 보기」를 누르면 1번 문항부터 시작한다', async () => {
    const user = userEvent.setup()
    await renderApp({ initialPath: `${PATH}?t=komaro` })

    await user.click(screen.getByRole('button', { name: '나도 해 보기' }))

    expect(questionHeading(1)).toHaveFocus()
    expect(progress()).toHaveAttribute(
      'aria-valuetext',
      `1 / ${QUESTION_COUNT}`,
    )
  })

  it('등록하지 않은 결과 값이면 평소 시작 화면을 보인다', async () => {
    await renderApp({ initialPath: `${PATH}?t=ume` })

    expect(
      screen.queryByRole('region', {
        name: text('event.studentCouncil.friend.heading'),
      }),
    ).not.toBeInTheDocument()
    expect(
      screen.getByRole('button', { name: text('event.studentCouncil.start') }),
    ).toBeVisible()
  })
})

describe('/event/student-council 공유', () => {
  it('휴대폰에서 「공유하기」는 이벤트 제목·설명·공유 주소를 실어 공유 창을 연다', async () => {
    setMatchingMediaQueries([PHONE_LAYOUT_QUERY])
    const user = userEvent.setup()
    const share = givenShareSheet(() => Promise.resolve())
    const writeText = vi.spyOn(navigator.clipboard, 'writeText')
    await renderApp({ initialPath: PATH })

    await user.click(shareButton())

    expect(share).toHaveBeenCalledWith({
      title: ko['meta.eventStudentCouncil.title'],
      text: ko['meta.eventStudentCouncil.description'],
      url: SHARE_URL,
    })
    expect(writeText).not.toHaveBeenCalled()
    expect(shareStatus()).toBeEmptyDOMElement()
  })

  it('결과가 나오면 공유 창에 그 히로인 이름이 든 공유 문구와 결과 쿼리(?t=)를 붙인 주소를 싣는다', async () => {
    setMatchingMediaQueries([PHONE_LAYOUT_QUERY])
    const user = userEvent.setup()
    const share = givenShareSheet(() => Promise.resolve())
    await startQuiz(user)
    await answer(user, HISAKO_ANSWERS)

    await user.click(shareButton())

    expect(share).toHaveBeenCalledWith({
      title: ko['meta.eventStudentCouncil.title'],
      text: `학생회에도 구멍은 있다! 내 취향 히로인은 ${name('hisako')}! 너는?`,
      url: `${SHARE_URL}?t=hisako`,
    })
  })

  it('결과 화면의 「링크 복사」는 결과 쿼리(?t=)를 붙인 주소를 복사하고 주소 칸은 펼치지 않으며, 결과 히로인과 함께 event_share로 센다', async () => {
    const user = userEvent.setup()
    await startQuiz(user)
    await answer(user, HISAKO_ANSWERS)

    await user.click(copyButton())

    expect(await navigator.clipboard.readText()).toBe(`${SHARE_URL}?t=hisako`)
    expect(shareStatus()).toHaveTextContent(ko['event.share.copied'])
    expect(queryShareAddress()).not.toBeInTheDocument()
    expect(lastShare()).toStrictEqual({
      event_id: 'student_council',
      result_type: 'hisako',
      share_method: 'copy',
    })
  })

  it('「X에 올리기」는 X 글쓰기 창을 새 창으로 열고 결과 전에는 이벤트 제목과 시작 주소를 싣는다', async () => {
    await renderApp({ initialPath: PATH })

    expect(xLink()).toHaveAttribute('target', '_blank')
    expect(xLink()).toHaveAttribute('rel', 'noopener noreferrer')
    expect(xParams()).toEqual({
      intent: 'https://x.com/intent/tweet',
      text: ko['meta.eventStudentCouncil.title'],
      url: SHARE_URL,
    })
  })

  it('결과가 나오면 「X에 올리기」에 그 히로인 이름이 든 공유 문구와 결과 쿼리(?t=)를 붙인 주소를 싣는다', async () => {
    const user = userEvent.setup()
    await startQuiz(user)
    await answer(user, HISAKO_ANSWERS)

    expect(xParams()).toEqual({
      intent: 'https://x.com/intent/tweet',
      text: `학생회에도 구멍은 있다! 내 취향 히로인은 ${name('hisako')}! 너는?`,
      url: `${SHARE_URL}?t=hisako`,
    })
  })

  it('카카오 키가 없는 빌드(테스트·목 dev)에서는 「카카오톡」 버튼을 두지 않는다', async () => {
    await renderApp({ initialPath: PATH })

    expect(
      within(shareRegion()).queryByRole('button', {
        name: ko['event.share.kakao'],
      }),
    ).not.toBeInTheDocument()
  })

  it('「결과 이미지 저장」은 결과 화면에만 있고 시작·문항 화면에는 없다', async () => {
    const user = userEvent.setup()
    await renderApp({ initialPath: PATH })
    expect(querySaveImageButton()).not.toBeInTheDocument()

    await user.click(
      screen.getByRole('button', { name: text('event.studentCouncil.start') }),
    )
    expect(querySaveImageButton()).not.toBeInTheDocument()

    await answer(user, HISAKO_ANSWERS)
    expect(
      await screen.findByRole('button', { name: ko['event.share.saveImage'] }),
    ).toBeVisible()
  })

  it('결과 카드 이미지를 만들지 못하면 「결과 이미지 저장」을 누를 때 다시 눌러 달라고 알린다', async () => {
    // jsdom은 canvas로 그리지 못해 진짜 그리기가 실패한다.
    const user = userEvent.setup()
    await startQuiz(user)
    await answer(user, HISAKO_ANSWERS)

    await user.click(
      await screen.findByRole('button', { name: ko['event.share.saveImage'] }),
    )

    expect(shareStatus()).toHaveTextContent(ko['event.share.imageFailed'])
  })

  it('공유 창을 닫으면 안내 없이 끝나고 복사하지 않는다', async () => {
    setMatchingMediaQueries([PHONE_LAYOUT_QUERY])
    const user = userEvent.setup()
    givenShareSheet(() =>
      Promise.reject(new DOMException('닫음', 'AbortError')),
    )
    const writeText = vi.spyOn(navigator.clipboard, 'writeText')
    await renderApp({ initialPath: PATH })

    await user.click(shareButton())

    expect(writeText).not.toHaveBeenCalled()
    expect(shareStatus()).toBeEmptyDOMElement()
  })

  it('PC에서는 공유 창이 있어도 「공유하기」를 두지 않는다(「링크 복사」와 같은 일이라서)', async () => {
    givenShareSheet(() => Promise.resolve())
    await renderApp({ initialPath: PATH })

    expect(queryShareButton()).not.toBeInTheDocument()
    expect(copyButton()).toBeVisible()
  })

  it('공유 창이 없는 휴대폰 브라우저에서는 「공유하기」를 두지 않는다', async () => {
    setMatchingMediaQueries([PHONE_LAYOUT_QUERY])
    await renderApp({ initialPath: PATH })

    expect(queryShareButton()).not.toBeInTheDocument()
    expect(copyButton()).toBeVisible()
  })

  it('「링크 복사」는 공유 창이 있어도 공유 주소를 복사하고 「링크를 복사했어요」를 알리며, 결과 전이라 결과 없이 event_share로 센다', async () => {
    setMatchingMediaQueries([PHONE_LAYOUT_QUERY])
    const user = userEvent.setup()
    const share = givenShareSheet(() => Promise.resolve())
    await renderApp({ initialPath: PATH })

    await user.click(copyButton())

    expect(shareStatus()).toHaveTextContent(ko['event.share.copied'])
    expect(await navigator.clipboard.readText()).toBe(SHARE_URL)
    expect(share).not.toHaveBeenCalled()
    expect(lastShare()).toStrictEqual({
      event_id: 'student_council',
      share_method: 'copy',
    })
  })

  it('복사가 거부되면 안내와 함께 주소 칸 전체를 선택한다', async () => {
    const user = userEvent.setup()
    vi.spyOn(navigator.clipboard, 'writeText').mockRejectedValue(
      new Error('거부'),
    )
    await renderApp({ initialPath: PATH })

    await user.click(copyButton())

    expect(shareStatus()).toHaveTextContent(ko['event.share.copyFailed'])
    const address = shareAddress()
    expect(address).toHaveFocus()
    expect((address as HTMLInputElement).selectionStart).toBe(0)
    expect((address as HTMLInputElement).selectionEnd).toBe(SHARE_URL.length)
  })
})

describe('/event', () => {
  // 이벤트 목록(#179)이 생겼다 — 이벤트 화면과 달리 머리줄·바닥줄이 있는 평범한 화면이다. 맞는 라우트가 없는
  // `/event/` 아래 주소의 404는 `__root.test.tsx`가 본다.
  it('이벤트 목록은 이벤트 화면이 아니라 셸(머리줄·바닥줄) 안에 뜬다', async () => {
    await renderApp({ initialPath: '/event' })

    expect(
      await screen.findByRole('heading', {
        level: 1,
        name: ko['eventList.title'],
      }),
    ).toBeVisible()
    expect(screen.getByRole('banner')).toBeVisible()
    expect(screen.getByRole('contentinfo')).toBeVisible()
  })
})

describe('/event/student-council 설문 공지', () => {
  async function openAndWaitForNotice() {
    const rendered = await renderApp({ initialPath: PATH })
    await waitFor(() =>
      expect(
        rendered.queryClient.getQueryState(['notice-snackbar'])?.status,
      ).toBe('success'),
    )
    return rendered
  }

  function queryNotice() {
    return screen.queryByRole('complementary', {
      name: ko['noticeSnackbar.label'],
    })
  }

  function findNotice() {
    return screen.findByRole('complementary', {
      name: ko['noticeSnackbar.label'],
    })
  }

  function startButton() {
    return screen.getByRole('button', {
      name: text('event.studentCouncil.start'),
    })
  }

  it('시작 화면은 「시작하기」가 공지 자리에 걸려 있는지 보지 않고 들어오자마자 설문 공지를 띄운다', async () => {
    await openAndWaitForNotice()

    expect(await findNotice()).toBeInTheDocument()
  })

  it('문항을 푸는 동안에는 설문 공지를 숨기고, 결과가 나오자마자 다시 띄운다', async () => {
    const user = userEvent.setup()
    await openAndWaitForNotice()
    await user.click(startButton())

    expect(questionHeading(1)).toBeInTheDocument()
    expect(queryNotice()).not.toBeInTheDocument()

    await answer(user, HISAKO_ANSWERS)
    expect(resultHeading()).toBeInTheDocument()
    expect(await findNotice()).toBeInTheDocument()
  })
})
