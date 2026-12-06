import { describe, expect, it } from 'vitest'
import { placeListbox } from '@/hooks/use-listbox'

/** 「회차 변경」 대화 상자의 회차 선택란 자리(패널 380px 폭 실측) — 다섯 줄 반 목록은 208px이다. */
const FULL = 208

describe('placeListbox', () => {
  it('아래에 다 들어가면 아래로 펴고 높이를 줄이지 않는다', () => {
    expect(
      placeListbox({ top: 440, bottom: 484 }, { top: 262, bottom: 720 }, FULL),
    ).toEqual({ up: false, maxHeight: FULL })
  })

  it('아래가 모자라고 위가 더 넓으면 위로 펴고, 위에 남은 자리에 맞춘다', () => {
    // 패널 높이 560 — 아래 135px, 위(닫기 버튼 아래)는 166px이다.
    expect(
      placeListbox({ top: 369, bottom: 413 }, { top: 191, bottom: 560 }, FULL),
    ).toEqual({ up: true, maxHeight: 166 })
  })

  it('항목이 적어 아래에 다 들어가면 위가 더 넓어도 아래로 편다', () => {
    expect(
      placeListbox({ top: 369, bottom: 413 }, { top: 191, bottom: 560 }, 82),
    ).toEqual({ up: false, maxHeight: 82 })
  })

  it('아래가 모자라도 위가 더 좁으면 아래로 펴고 아래 자리에 맞춘다', () => {
    expect(
      placeListbox({ top: 200, bottom: 244 }, { top: 150, bottom: 400 }, FULL),
    ).toEqual({ up: false, maxHeight: 144 })
  })

  it('어느 쪽도 좁으면 두 줄 높이는 지킨다', () => {
    expect(
      placeListbox({ top: 100, bottom: 144 }, { top: 90, bottom: 180 }, FULL),
    ).toEqual({ up: false, maxHeight: 80 })
  })
})
