import { render, screen } from '@testing-library/react'
import { describe, expect, it } from 'vitest'
import { Markdown } from '@/blocks/Markdown'

describe('Markdown', () => {
  it('빈 줄은 문단을 나누고 굵게·기울임·목록을 그린다', () => {
    const { container } = render(
      <Markdown
        text={
          '첫 문단 **굵게** 그리고 *기울임*.\n둘째 줄.\n\n- 하나\n- 둘\n\n1. 먼저\n2. 다음\n\n## 소제목'
        }
      />,
    )

    expect(container.querySelectorAll('p')).toHaveLength(2)
    expect(screen.getByText('굵게').tagName).toBe('STRONG')
    expect(screen.getByText('기울임').tagName).toBe('EM')
    expect(container.querySelectorAll('ul > li')).toHaveLength(2)
    expect(container.querySelectorAll('ol > li')).toHaveLength(2)
    expect(container.querySelector('br')).not.toBeNull()
    expect(screen.getByText('소제목').tagName).toBe('STRONG')
  })

  it('스포일러 가림 표기와 HTML은 풀지 않고 글자 그대로 둔다', () => {
    const { container } = render(
      <Markdown text="월 로제 위에서 [???](으)로 변신한다. ~~의 거인 <b>굵게</b> 2 * 3 * 4" />,
    )

    expect(container.textContent).toBe(
      '월 로제 위에서 [???](으)로 변신한다. ~~의 거인 <b>굵게</b> 2 * 3 * 4',
    )
    expect(container.querySelector('a, b, del, em')).toBeNull()
  })
})
