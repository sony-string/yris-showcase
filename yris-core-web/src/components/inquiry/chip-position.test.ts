import { describe, expect, it } from 'vitest'
import { chipPosition } from '@/components/inquiry/chip-position'
import { buildQuote } from '@/components/inquiry/selection-quote'

/**
 * 칩의 자리와 인용문 — 둘 다 순수 계산이라 화면 없이 본다.
 *
 * 뒤집기와 자르기는 **눈으로 확인하기 어려운 조건**에서만 일어난다(뷰포트 맨 아래 줄 선택,
 * 400자 선택). 여기서 고정해 두지 않으면 회귀가 사람 눈에 띄지 않는다.
 */

const VIEWPORT = { width: 1000, height: 800, scrollX: 0, scrollY: 0 }
const CHIP = { width: 90, height: 32 }

describe('chipPosition', () => {
  it('선택 끝점의 왼쪽 12px · 아래 6px 에 놓는다', () => {
    const position = chipPosition(
      { top: 300, bottom: 320, right: 500 },
      CHIP,
      VIEWPORT,
    )

    expect(position).toEqual({ left: 488, top: 326 })
  })

  it('문서 좌표로 옮긴다 — 스크롤한 만큼 더한다', () => {
    const position = chipPosition({ top: 300, bottom: 320, right: 500 }, CHIP, {
      ...VIEWPORT,
      scrollX: 40,
      scrollY: 1200,
    })

    expect(position).toEqual({ left: 528, top: 1526 })
  })

  // 아래 공간이 모자라면 화면 밖에 놓느니 선택을 가리는 쪽이 낫다.
  it('아래 공간이 모자라면 선택 위로 뒤집는다', () => {
    const position = chipPosition(
      { top: 760, bottom: 790, right: 500 },
      CHIP,
      VIEWPORT,
    )

    expect(position.top).toBe(760 - 6 - CHIP.height)
  })

  // 롱프레스 선택 아래에는 네이티브 복사·공유 메뉴가 뜬다 — 겹치면 칩을 누를 수 없다.
  it('터치로 고른 선택은 위에 세운다', () => {
    const position = chipPosition(
      { top: 300, bottom: 320, right: 500 },
      CHIP,
      VIEWPORT,
      true,
    )

    expect(position.top).toBe(300 - 6 - CHIP.height)
  })

  it('터치라도 위에 자리가 없으면 아래로 내린다', () => {
    const position = chipPosition(
      { top: 10, bottom: 30, right: 500 },
      CHIP,
      VIEWPORT,
      true,
    )

    expect(position.top).toBe(36)
  })

  it('가로는 뷰포트 안으로 민다', () => {
    const right = chipPosition(
      { top: 300, bottom: 320, right: 998 },
      CHIP,
      VIEWPORT,
    )
    const left = chipPosition(
      { top: 300, bottom: 320, right: 4 },
      CHIP,
      VIEWPORT,
    )

    expect(right.left).toBe(VIEWPORT.width - CHIP.width - 8)
    expect(left.left).toBe(8)
  })
})

describe('buildQuote', () => {
  it('연속 공백과 줄바꿈을 한 칸으로 줄인다', () => {
    expect(buildQuote('  용사 힘멜이\n\n  뽑지   못한 검 ')).toBe(
      '용사 힘멜이 뽑지 못한 검',
    )
  })

  // 인용이 본문을 대신하지 않게 한다 — 무엇에 대한 신고인지 짚을 만큼이면 충분하다.
  it('300자를 넘기면 자르고 말줄임을 붙인다', () => {
    const quote = buildQuote('가'.repeat(400))

    expect(quote).toHaveLength(301)
    expect(quote.endsWith('…')).toBe(true)
  })

  it('300자까지는 그대로 둔다', () => {
    expect(buildQuote('가'.repeat(300))).toHaveLength(300)
  })
})
