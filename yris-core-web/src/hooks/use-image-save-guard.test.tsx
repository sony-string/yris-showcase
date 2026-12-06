import { fireEvent, render, screen } from '@testing-library/react'
import { afterEach, describe, expect, it } from 'vitest'
import { useImageSaveGuard } from '@/hooks/use-image-save-guard'

function Page() {
  useImageSaveGuard()
  return (
    <div>
      <p>
        본문 <img src="/cover.png" alt="커버" />
      </p>
      <p>덮개</p>
    </div>
  )
}

/** 선택 영역을 잡고 복사 이벤트를 쏜다 — 클립보드에 실린 값과 기본 동작이 막혔는지를 돌려준다. */
function copySelection(node: Node) {
  const range = document.createRange()
  range.selectNodeContents(node)
  const selection = document.getSelection()
  selection?.removeAllRanges()
  selection?.addRange(range)
  const written: Record<string, string> = {}
  const event = new Event('copy', { bubbles: true, cancelable: true })
  Object.defineProperty(event, 'clipboardData', {
    value: {
      setData: (type: string, value: string) => (written[type] = value),
    },
  })
  const isDefaultKept = document.dispatchEvent(event)
  return { written, isDefaultKept }
}

describe('useImageSaveGuard', () => {
  afterEach(() => {
    Reflect.deleteProperty(document, 'elementsFromPoint')
  })

  it('이미지 위에서는 우클릭 메뉴와 끌기가 막히고, 글 위에서는 그대로다', () => {
    render(<Page />)
    const image = screen.getByAltText('커버')

    // 리스너가 preventDefault를 부르면 false다.
    expect(fireEvent.contextMenu(image)).toBe(false)
    expect(fireEvent.dragStart(image)).toBe(false)
    expect(fireEvent.contextMenu(screen.getByText('덮개'))).toBe(true)
  })

  it('이미지를 다른 요소가 덮고 있어도 그 자리의 우클릭 메뉴는 막힌다', () => {
    render(<Page />)
    const image = screen.getByAltText('커버')
    const cover = screen.getByText('덮개')
    // jsdom은 배치를 하지 않는다 — 누른 자리에 덮개와 이미지가 겹쳐 있다고 알려 준다.
    document.elementsFromPoint = () => [cover, image]

    expect(fireEvent.contextMenu(cover)).toBe(false)
  })

  it('이미지가 낀 선택 영역을 복사하면 글만 나가고, 글만 고른 복사는 건드리지 않는다', () => {
    const { container } = render(<Page />)

    const withImage = copySelection(container)
    expect(withImage.isDefaultKept).toBe(false)
    expect(Object.keys(withImage.written)).toEqual(['text/plain'])
    expect(withImage.written['text/plain']).toContain('본문')

    const textOnly = copySelection(screen.getByText('덮개'))
    expect(textOnly.isDefaultKept).toBe(true)
    expect(textOnly.written).toEqual({})
  })
})
