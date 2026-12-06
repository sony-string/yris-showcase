import { http, HttpResponse } from 'msw'

/**
 * 이벤트 목록 목 (GitHub #179) — 지금 있는 콘텐츠 다섯 개를 시안(Figma 5590:76) 순서대로 둔다. NEW는 티어표·쿠루미
 * FX 둘만 켠다(`hasNew`가 켜진다). 사진은 `public/` 안 그림을 쓴다 — 넓은 화면용과 좁은 화면용을 일부러 다르게
 * 둬서 화면 폭에 따라 바뀌는 것이 dev 화면에서 보인다.
 *
 * 빈 목록·실패·바깥 링크는 테스트가 `server.use()`로 덮는다.
 */

type Lang = 'ko' | 'en'

interface MockEventText {
  title: string
  description: string
  ctaLabel: string
}

interface MockEvent {
  bannerId: number
  imagePcUrl: string
  imageMobileUrl: string
  linkUrl: string
  isNew: boolean
  text: Record<Lang, MockEventText>
}

const MOCK_EVENTS: readonly MockEvent[] = [
  {
    bannerId: 11,
    imagePcUrl: '/covers/201.svg',
    imageMobileUrl: '/covers/101.svg',
    linkUrl: '/event/tierlists',
    isNew: true,
    text: {
      ko: {
        title: '이번 분기 애니, 내 맘대로 줄 세우기',
        description:
          '남이 만든 티어표를 구경하다가 마음에 안 들면 직접 옮겨 보세요',
        ctaLabel: '티어표 보러 가기',
      },
      en: {
        title: "Rank this season's anime your way",
        description:
          "Browse other people's tier lists, and move things around if you disagree",
        ctaLabel: 'See tier lists',
      },
    },
  },
  {
    bannerId: 12,
    imagePcUrl: '/event/watch-type/og/afterglow-keeper.png',
    imageMobileUrl: '/event/watch-type/types/afterglow-keeper.webp',
    linkUrl: '/event/watch-type',
    isNew: false,
    text: {
      ko: {
        title: '나는 어떤 애니 시청자일까?',
        description:
          '한 번 틀면 밤새 끝까지 달리는 편이야, 재밌는 건 아껴 아껴 보는 편이야? 몇 개만 고르면 바로 나옴',
        ctaLabel: '내 유형 찾기',
      },
      en: {
        title: 'What kind of anime viewer are you?',
        description:
          'Binge all night, or save the good ones for later? Pick a few answers to find out',
        ctaLabel: 'Find my type',
      },
    },
  },
  {
    bannerId: 13,
    imagePcUrl: '/images/event/kurumi/cover-backdrop.webp',
    imageMobileUrl: '/images/event/kurumi/trade/intro.webp',
    linkUrl: '/event/kurumi/trade',
    isNew: true,
    text: {
      ko: {
        title: '청산이냐 개부자냐',
        description:
          '시드 30만 엔, 레버리지 최대 1000배, 손절은 사치. 『FX 전사 쿠루미』 FX 시뮬레이터',
        ctaLabel: '트레이딩 시작',
      },
      en: {
        title: 'Margin call or mega rich?',
        description:
          '¥300,000 to start, up to 1000x leverage, no stop-losses. The FX simulator from "FX Fighter Kurumi-chan"',
        ctaLabel: 'Start trading',
      },
    },
  },
  {
    bannerId: 14,
    imagePcUrl: '/images/event/kurumi/quiz/market-up.webp',
    imageMobileUrl: '/images/event/kurumi/quiz/kurumi.webp',
    linkUrl: '/event/kurumi/quiz',
    isNew: false,
    text: {
      ko: {
        title: '내 투자 성향, 누구랑 닮았을까?',
        description:
          '『FX 전사 쿠루미』 캐릭터 중 나랑 닮은 사람 찾기. 5문항 1분 컷',
        ctaLabel: '테스트 하기',
      },
      en: {
        title: 'Whose investing style matches yours?',
        description:
          'Find your match among the "FX Fighter Kurumi-chan" cast. 5 questions, 1 minute',
        ctaLabel: 'Take the test',
      },
    },
  },
  {
    bannerId: 15,
    imagePcUrl: '/images/event/student-council/key-visual-1280.webp',
    imageMobileUrl: '/images/event/student-council/key-visual-640.webp',
    linkUrl: '/event/student-council',
    isNew: false,
    text: {
      ko: {
        title: '내 취향 히로인은?',
        description:
          '『학생회에도 구멍은 있다!』 7문항이면 끝. 성격·말투·분위기로 골라 드려요',
        ctaLabel: '히로인 찾기',
      },
      en: {
        title: 'Which heroine is your type?',
        description:
          '"Even the Student Council Has Its Holes!" Just 7 questions on personality, speech and vibe',
        ctaLabel: 'Find my heroine',
      },
    },
  },
]

export const eventListHandlers = [
  http.get('*/v1/event-list', ({ request }) => {
    // 서버는 Accept-Language로 언어권을 정한다(메인 배너 목과 같은 규칙 — 하나라도 ko면 ko).
    const header = request.headers.get('accept-language')
    const languages = header ? header.split(',') : [...navigator.languages]
    const lang: Lang = languages.some((tag) =>
      tag.trim().toLowerCase().startsWith('ko'),
    )
      ? 'ko'
      : 'en'
    const items = MOCK_EVENTS.map(({ text, ...item }) => ({
      ...item,
      ...text[lang],
    }))
    return HttpResponse.json(
      { hasNew: items.some((item) => item.isNew), items },
      { headers: { 'Cache-Control': 'no-store' } },
    )
  }),
]
