import { describe, expect, it } from 'vitest'
import { render, screen } from '@testing-library/react'
import { CowatchCover } from './CowatchCover'
import styles from '@/styles.css?raw'

/**
 * 커버 자리표시 바탕 — 흰 글씨를 커버 위에 얹는 메인 블록 카드와 글씨가 커버 밖에 있는 로비 카드·순위
 * 썸네일은 자리표시 바탕이 다르다.
 *
 * jsdom은 Tailwind를 적용하지 않아 계산된 색을 볼 수 없다. 그래서 어느 토큰 유틸을 쓰는지와, 그
 * 토큰이 styles.css에서 모드와 무관하게 accent의 라이트 값으로 고정돼 있는지를 나눠 본다.
 */

/** styles.css에서 변수 선언 값을 모두 찾는다. */
function declarations(name: string): string[] {
  const pattern = new RegExp(`${name}:\\s*([^;]+);`, 'g')
  return [...styles.matchAll(pattern)].map((match) => (match[1] ?? '').trim())
}

/** `light-dark(라이트, 다크)`의 라이트 값. */
function lightValue(name: string): string {
  const [value] = declarations(name)
  const light = value?.match(/^light-dark\(\s*([^,]+),/)?.[1]
  if (light === undefined) {
    throw new Error(`${name}이 light-dark 선언이 아니다`)
  }
  return light.trim()
}

describe('<CowatchCover /> 자리표시', () => {
  it('글씨를 얹는 카드의 자리표시는 모드 무관 어두운 바탕 토큰이고 accent 바탕을 쓰지 않는다', () => {
    const { container } = render(
      <CowatchCover
        url={null}
        animeTitle="진격의 거인"
        className="absolute inset-0"
        hasTextOverlay
      />,
    )
    const slot = container.firstElementChild
    expect(slot).toHaveClass('bg-cover-under-text')
    expect(slot).not.toHaveClass('bg-accent')
  })

  it('글씨를 얹는 카드에 자리표시 작품명을 적으면 그 글씨도 어두운 바탕용 전경 토큰이다', () => {
    render(
      <CowatchCover
        url={null}
        animeTitle="진격의 거인"
        className="absolute inset-0"
        hasTextOverlay
        hasPlaceholderLabel
      />,
    )
    const label = screen.getByText('진격의 거인')
    expect(label).toHaveClass('text-on-cover-under-text')
    expect(label).not.toHaveClass('text-on-accent')
  })

  it('글씨가 커버 밖에 있는 카드의 자리표시는 지금대로 accent 바탕과 그 전경이다', () => {
    const { container } = render(
      <CowatchCover
        url={null}
        animeTitle="진격의 거인"
        className="aspect-video w-full"
      />,
    )
    expect(container.firstElementChild).toHaveClass('bg-accent')
    expect(container.firstElementChild).not.toHaveClass('bg-cover-under-text')
    expect(screen.getByText('진격의 거인')).toHaveClass('text-on-accent')
  })

  it('어두운 바탕·전경 토큰은 한 번만 고정값으로 선언되고 accent·on-accent의 라이트 값과 같다', () => {
    // 라이트 모드 화면이 픽셀 단위로 그대로여야 하고, 다크에서 뒤집히면 흰 글씨가 묻힌다.
    expect(declarations('--color-cover-under-text')).toStrictEqual([
      lightValue('--color-accent'),
    ])
    expect(declarations('--color-on-cover-under-text')).toStrictEqual([
      lightValue('--color-on-accent'),
    ])
  })
})
