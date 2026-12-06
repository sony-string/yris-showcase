import { describe, expect, it } from 'vitest'
import {
  holdEventsUntilPageView,
  markLoginStart,
  setUserProperties,
  takeLoginStart,
  track,
} from '@/lib/analytics'

describe('track', () => {
  it('정보를 비운 뒤 이벤트를 넣고 값이 없는 정보는 싣지 않는다', () => {
    track('guide_report_submit', {
      anime_id: 3,
      season: 1,
      episode: 2,
      block_type: undefined,
    })

    expect(window.dataLayer).toEqual([
      { event_params: null },
      {
        event: 'guide_report_submit',
        event_params: { anime_id: 3, season: 1, episode: 2 },
      },
    ])
  })
})

describe('setUserProperties', () => {
  it('값이 바뀔 때만 넣는다', () => {
    setUserProperties({ ui_language: 'ko' })
    setUserProperties({ ui_language: 'ko' })
    setUserProperties({ ui_language: 'ko', login_state: 'member' })

    expect(window.dataLayer).toEqual([
      { user_properties: { ui_language: 'ko' } },
      { user_properties: { ui_language: 'ko', login_state: 'member' } },
    ])
  })
})

describe('로그인 시작 표시', () => {
  it('시작한 안내를 남기고 한 번만 꺼내 준다', () => {
    markLoginStart('guide_chat')

    expect(window.dataLayer).toContainEqual({
      event: 'login_start',
      event_params: { entry_point: 'guide_chat' },
    })
    expect(takeLoginStart()).toEqual({ entryPoint: 'guide_chat' })
    expect(takeLoginStart()).toBeNull()
  })

  it.each(['guide_scroll', 'cowatch'] as const)(
    '케이스 33 — %s에서 시작한 로그인이 돌아오면 그 출처를 꺼내 준다',
    (entryPoint) => {
      markLoginStart(entryPoint)

      expect(takeLoginStart()).toEqual({ entryPoint })
    },
  )

  it('안내를 모르고 시작해도 표시는 남는다', () => {
    markLoginStart(undefined)

    expect(takeLoginStart()).toEqual({ entryPoint: undefined })
  })
})

describe('holdEventsUntilPageView', () => {
  it('첫 페이지 조회 전의 이벤트는 조회 바로 뒤로 미룬다', () => {
    holdEventsUntilPageView()
    track('guide_view', {
      anime_id: 3,
      anime_title: '진격의 거인',
      season: 1,
      episode: 1,
      guide_state: 'ready',
    })
    track('page_view', {
      page_type: 'guide',
      page_location: 'https://yris.live/anime/3/guide/1/1',
      page_title: 'Yris',
    })
    track('progress_declare', { anime_id: 3, season: 1, episode: 1 })

    expect(
      (window.dataLayer ?? []).flatMap((entry) =>
        typeof entry === 'object' && entry !== null && 'event' in entry
          ? [entry.event]
          : [],
      ),
    ).toEqual(['page_view', 'guide_view', 'progress_declare'])
  })
})
