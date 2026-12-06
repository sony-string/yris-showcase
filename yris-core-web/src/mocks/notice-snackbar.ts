import { http, HttpResponse } from 'msw'

/**
 * 설문 공지 스낵바 목 (GitHub #237 · 계약 — `schemas/notice-snackbar.ts`).
 *
 * 장면 넷이다. 기본은 켬(`on`)이라 dev 화면과 셸을 그리는 테스트가 같은 공지를 본다.
 * - `on`: 짧은 문구(PC 카드에서 두 줄 안).
 * - `long`: 긴 문구 — 카드 두 줄·띠 한 줄 말줄임을 보는 장면(고쳐 저장한 판이라 `on`에서 닫았어도 뜬다).
 * - `updated`: `on`과 같은 칸(`id`)을 고쳐 저장한 값 — `updatedAt`이 달라 `on`에서 닫은 공지가 다시 뜬다.
 * - `off`: 어드민이 끔 → 204.
 *
 * 테스트는 {@link setMockNoticeSnackbar}로 바꾸고, dev 화면은 주소의 `?mock-notice=`로 바꾼다(`mocks/browser.ts`).
 */

export type MockNoticeScenario = 'on' | 'long' | 'updated' | 'off'

export const MOCK_NOTICE_SNACKBAR = {
  id: 1,
  message: 'Yris를 쓰면서 느낀 점을 들려주세요. 3분이면 끝나요!',
  url: 'https://forms.gle/example',
  updatedAt: '2026-11-16T12:00:00Z',
} as const

/** 긴 문구 — 문구를 고쳐 저장한 판이라 `on`에서 닫았어도 뜬다. */
const LONG_NOTICE = {
  ...MOCK_NOTICE_SNACKBAR,
  message:
    'Yris를 쓰면서 느낀 점을 들려주세요. 가이드·같이보기·이벤트 어디든 좋아요. 참여해 주신 분 가운데 추첨으로 작은 선물도 드려요. 3분이면 끝나요!',
  updatedAt: '2026-11-16T12:30:00Z',
}

const UPDATED_NOTICE = {
  ...MOCK_NOTICE_SNACKBAR,
  message: '설문 마감이 사흘 남았어요. 아직이라면 3분만 내 주세요!',
  updatedAt: '2026-11-18T09:00:00Z',
}

let scenario: MockNoticeScenario = 'on'

export function setMockNoticeSnackbar(next: MockNoticeScenario): void {
  scenario = next
}

export function resetMockNoticeSnackbar(): void {
  scenario = 'on'
}

export const noticeSnackbarHandlers = [
  http.get('*/v1/notice-snackbar', () => {
    if (scenario === 'off') {
      return new HttpResponse(null, {
        status: 204,
        headers: { 'Cache-Control': 'no-store' },
      })
    }
    const body =
      scenario === 'long'
        ? LONG_NOTICE
        : scenario === 'updated'
          ? UPDATED_NOTICE
          : MOCK_NOTICE_SNACKBAR
    return HttpResponse.json(body, {
      headers: { 'Cache-Control': 'no-store' },
    })
  }),
]
