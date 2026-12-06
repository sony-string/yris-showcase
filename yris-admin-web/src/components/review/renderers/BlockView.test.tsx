import { render, screen, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { describe, expect, it, vi } from 'vitest'
import { BLOCK_PAYLOADS, cardTargetsOf } from '@/mocks/review-fixtures'
import { cardTargetSchema } from '@/schemas/review'
import type { CardTarget } from '@/schemas/review'
import { withFallbackCardTargets } from '../card-targets'
import { BlockView } from './BlockView'
import { buildPreviewModel } from './block-renderers'

function renderBlock(
  blockType: string,
  isPicking = false,
  extraTargets: CardTarget[] = [],
) {
  const onCardSelect = vi.fn()
  const payload = BLOCK_PAYLOADS[blockType]
  const model = buildPreviewModel(blockType, payload)
  // 작업대와 같이 상세의 지목 행을 보강해 넘긴다.
  const targets = withFallbackCardTargets(
    [
      ...cardTargetSchema.array().parse(cardTargetsOf(blockType)),
      ...extraTargets,
    ],
    payload,
    model,
  )
  render(
    <BlockView
      model={model}
      targetsByPath={
        new Map(targets.map((target) => [target.viewPath, target]))
      }
      pickMode={isPicking ? 'correction' : null}
      blockLabel={blockType}
      onCardSelect={onCardSelect}
    />,
  )
  return { onCardSelect }
}

describe('<BlockView /> 전투 기록', () => {
  it('안내 문장을 큰 리드가 아니라 작은 캡션으로 세운다', () => {
    renderBlock('battle-record')

    const caption = screen.getByText(/전투가 끝난 뒤 공개됩니다/)
    expect(caption.closest('small')).not.toBeNull()
    expect(caption.closest('header')).not.toBeNull()
  })

  it('교전 세력을 진영 상자로 나란히 세운다', () => {
    renderBlock('battle-record')

    expect(screen.getAllByText('교전 세력')).toHaveLength(2)
    expect(screen.getAllByText('관측대')).toHaveLength(2)
    expect(screen.getByText('세라 · 관측대 항해조')).toBeInTheDocument()
  })

  it('끝난 전투는 영향을 칩으로, 진행 중 전투는 공개 예정 문구를 세운다', () => {
    renderBlock('battle-record')

    expect(screen.getByText('해도 복원 작업 착수')).toBeInTheDocument()
    expect(screen.getByText('종료')).toBeInTheDocument()
    expect(screen.getByText('진행 중')).toBeInTheDocument()
    expect(
      screen.getByText('아직 진행 중입니다 — 전투가 끝난 회차에 공개됩니다.'),
    ).toBeInTheDocument()
  })
})

describe('<BlockView /> 삽입곡 정리', () => {
  it('주소 문자열 대신 링크 단추를 세우고 빈 링크는 비활성으로 눕힌다', () => {
    renderBlock('music-releases')

    expect(screen.queryByText(/youtube\.com/)).not.toBeInTheDocument()
    const youtube = screen.getAllByRole('link', { name: 'YouTube ↗' })
    expect(youtube).toHaveLength(2)
    expect(youtube[0]).toHaveAttribute(
      'href',
      'https://youtube.com/watch?v=mock-op',
    )
    // 링크가 없는 곡은 단추 자리를 지키되 누를 수 없다.
    expect(screen.getAllByText('Spotify ↗')).toHaveLength(3)
    expect(screen.getAllByRole('link', { name: 'Spotify ↗' })).toHaveLength(2)
  })

  it('평시에는 링크 위에 지목 표면이 깔리지 않는다', () => {
    renderBlock('music-releases')

    expect(
      screen.queryAllByRole('button', { name: /값 교정 대상 선택/ }),
    ).toHaveLength(0)
  })

  it('지목 모드에서는 곡 카드가 링크보다 앞서 클릭을 받는다', async () => {
    const user = userEvent.setup()
    const { onCardSelect } = renderBlock('music-releases', true)

    await user.click(
      screen.getByRole('button', { name: '별의 항로 — 값 교정 대상 선택' }),
    )

    expect(onCardSelect).toHaveBeenCalledWith(
      expect.objectContaining({ viewPath: 'music.0' }),
      'music-releases · 별의 항로',
    )
  })
})

describe('<BlockView /> 최근 타임라인', () => {
  it('지목 행이 없는 타임라인 카드도 지목 모드에서 클릭을 받는다', async () => {
    const user = userEvent.setup()
    const { onCardSelect } = renderBlock('timeline', true)

    await user.click(
      screen.getByRole('button', { name: '해협 이탈 — 값 교정 대상 선택' }),
    )

    expect(onCardSelect).toHaveBeenCalledWith(
      expect.objectContaining({ viewPath: 'timeline.0' }),
      'timeline · 해협 이탈',
    )
  })
})

describe('<BlockView /> 인물 관계도', () => {
  it('평시에는 그래프만 세우고 지목 표면을 깔지 않는다', () => {
    renderBlock('character-graph')

    expect(screen.getByLabelText('인물 관계도')).toBeInTheDocument()
    expect(
      screen.queryAllByRole('button', { name: /값 교정 대상 선택/ }),
    ).toHaveLength(0)
  })

  it('지목 모드에서는 그래프 아래에 인물 카드가 교정 대상으로 선다', async () => {
    const user = userEvent.setup()
    const { onCardSelect } = renderBlock('character-graph', true)

    await user.click(
      screen.getByRole('button', { name: '리안 — 값 교정 대상 선택' }),
    )

    expect(onCardSelect).toHaveBeenCalledWith(
      expect.objectContaining({ viewPath: 'characters.0' }),
      'character-graph · 리안',
    )
  })

  it('관계 유형과 감정 선을 범례로 세운다', () => {
    renderBlock('character-graph')

    expect(screen.getByText('관계 유형')).toBeInTheDocument()
    expect(screen.getByText('감정 선')).toBeInTheDocument()
    expect(screen.getByText('항해 동료')).toBeInTheDocument()
    expect(screen.getByText('적대')).toBeInTheDocument()
  })
})

describe('<BlockView /> 안내 문장 지목', () => {
  it('계약이 본문 최상위 행을 내지 않아도 계약 값 캡션은 그 문장의 키부터 고칠 자리가 된다', async () => {
    const user = userEvent.setup()
    const { onCardSelect } = renderBlock('ability-table', true)

    await user.click(
      screen.getByRole('button', { name: '안내 문장 — 값 교정 대상 선택' }),
    )

    expect(onCardSelect).toHaveBeenCalledWith(
      expect.objectContaining({
        viewPath: '',
        editableFields: ['caption', 'block', 'rangeLabel'],
      }),
      'ability-table · 안내 문장',
    )
  })

  it('계약이 본문 최상위 행(빈 자리)을 내면 계약 값 캡션이 고칠 자리가 된다', async () => {
    const user = userEvent.setup()
    const { onCardSelect } = renderBlock('ability-table', true, [
      cardTargetSchema.parse({ viewPath: '', editableFields: ['caption'] }),
    ])

    await user.click(
      screen.getByRole('button', { name: '안내 문장 — 값 교정 대상 선택' }),
    )

    expect(onCardSelect).toHaveBeenCalledWith(
      expect.objectContaining({ viewPath: '' }),
      'ability-table · 안내 문장',
    )
  })

  it('화면 문구로 굳힌 캡션은 본문 최상위 행이 와도 지목 대상이 아니다', () => {
    renderBlock('season-summary', true, [
      cardTargetSchema.parse({ viewPath: '', editableFields: ['caption'] }),
    ])

    const header = screen.getByText('시즌별 요약').closest('header')
    expect(header).not.toBeNull()
    expect(
      within(header as HTMLElement).queryByRole('button', {
        name: /값 교정 대상 선택/,
      }),
    ).not.toBeInTheDocument()
  })
})
