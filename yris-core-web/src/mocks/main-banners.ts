import { http, HttpResponse } from 'msw'

/**
 * 메인 공지 배너 목 (SPEC-FDH-391 §3) — 칸(언어 × 기기)마다 1위 방 + 사진 배너 2개를 서로 다른 순서로 둔다.
 *
 * 같이보기 섹션 스위치(`spotlightOn`)의 기본값은 켬이다 — 첫 배포 상태(SD-5)라 테스트의 맨 위 캐러셀은
 * 같이보기 1~5위 방이다. 칸에 넣은 배너를 보는 테스트는 {@link setMockSpotlightOn}로 끈다.
 * dev 화면은 주소의 `?mock-spotlight=off`로 끈다(`mocks/browser.ts`).
 */

type Lang = 'ko' | 'en'
type Device = 'pc' | 'mobile'

const COWATCH_TOP = { id: 1, kind: 'COWATCH_TOP' }

function imageBanner(id: number, lang: Lang) {
  const text = {
    7: {
      ko: {
        title: '나와 닮은 엣지러너는?',
        description: '12문항으로 알아보는 내 애니 성향',
        ctaLabel: '테스트 하러 가기',
      },
      en: {
        title: 'Which Edgerunner are you?',
        description: 'Find your anime type in 12 questions',
        ctaLabel: 'Take the test',
      },
    },
    9: {
      ko: {
        title: '같이보기 편성표가 열렸어요',
        description: '매주 정해진 시간에 같이 볼 방이 자동으로 열려요',
        ctaLabel: '편성표 보기',
      },
      en: {
        title: 'The co-watch schedule is open',
        description: 'Rooms open on their own at set times every week',
        ctaLabel: 'See the schedule',
      },
    },
  } as const
  return {
    id,
    kind: 'IMAGE',
    imageUrl: id === 7 ? '/covers/201.svg' : '/covers/101.svg',
    // 안쪽 링크(같은 탭)와 바깥 링크(새 탭)를 하나씩 둔다.
    linkUrl: id === 7 ? '/anime' : 'https://x.com/yris_live',
    ...text[id as 7 | 9][lang],
  }
}

const SLOT_ORDER: Record<Device, number[]> = {
  pc: [1, 7, 9],
  mobile: [9, 7, 1],
}

let spotlightOn = true

/** 같이보기 섹션 스위치 — 테스트·dev 장면이 바꾼다. */
export function setMockSpotlightOn(value: boolean): void {
  spotlightOn = value
}

export function resetMockMainBanners(): void {
  spotlightOn = true
}

function problem(status: number, detail: string) {
  return HttpResponse.json(
    { type: 'invalid-request', title: 'Bad Request', status, detail },
    { status, headers: { 'Content-Type': 'application/problem+json' } },
  )
}

export const mainBannerHandlers = [
  http.get('*/v1/main-banners', ({ request }) => {
    const device = new URL(request.url).searchParams.get('device')
    if (device !== 'pc' && device !== 'mobile') {
      return problem(400, 'device가 필요합니다')
    }
    // 서버는 Accept-Language로 언어권을 정한다(core-api AcceptLanguages.languageOf — 하나라도 ko면 ko).
    // 목은 브라우저가 실을 그 헤더를 볼 수 없어 같은 원천(브라우저 언어 목록)을 같은 규칙으로 읽는다.
    const header = request.headers.get('accept-language')
    const languages = header ? header.split(',') : [...navigator.languages]
    const lang: Lang = languages.some((tag) =>
      tag.trim().toLowerCase().startsWith('ko'),
    )
      ? 'ko'
      : 'en'
    return HttpResponse.json(
      {
        spotlightOn,
        items: SLOT_ORDER[device].map((id) =>
          id === 1 ? COWATCH_TOP : imageBanner(id, lang),
        ),
      },
      { headers: { 'Cache-Control': 'no-store' } },
    )
  }),
]
