import { beforeEach, describe, expect, it } from 'vitest'
import { fireEvent, render, screen } from '@testing-library/react'
import { i18n } from '@/lib/i18n'
import { AnimeCover } from './AnimeCover'

/**
 * 작품 커버 자리 — 그림이 있을 때, 커버가 아직 없을 때, 그림을 불러오지 못했을 때의 세 모습.
 *
 * 「없음」과 「불러오지 못함」은 다른 사실이라 문구가 갈린다 — 앞은 기다리면 채워지고, 뒤는 주소는
 * 있는데 그림이 오지 않은 것이다.
 */

const PENDING = '커버 준비 중'
const LOAD_FAILED = '커버를 불러오지 못했어요'
const COVER_URL = 'https://cdn.yris.test/covers/6.jpg'

describe('<AnimeCover />', () => {
  beforeEach(async () => {
    await i18n.changeLanguage('ko')
  })

  it('주소가 있으면 그 주소 그대로 그림을 그리고 대체 텍스트는 작품명이다', () => {
    render(
      <AnimeCover
        url={COVER_URL}
        animeTitle="장송의 프리렌"
        className="h-52"
      />,
    )

    const image = screen.getByRole('img', { name: '장송의 프리렌' })
    expect(image).toHaveAttribute('src', COVER_URL)
    expect(screen.queryByText(PENDING)).not.toBeInTheDocument()
    expect(screen.queryByText(LOAD_FAILED)).not.toBeInTheDocument()
  })

  it('주소가 null이면 그림 없이 「커버 준비 중」 자리표시를 그린다', () => {
    const { container } = render(
      <AnimeCover url={null} animeTitle="장송의 프리렌" className="h-52" />,
    )

    expect(screen.getByText(PENDING)).toBeInTheDocument()
    expect(container.querySelector('img')).toBeNull()
    expect(screen.queryByText(LOAD_FAILED)).not.toBeInTheDocument()
  })

  it('그림을 불러오지 못하면 준비 중이 아니라 「커버를 불러오지 못했어요」를 그린다', () => {
    const { container } = render(
      <AnimeCover
        url={COVER_URL}
        animeTitle="장송의 프리렌"
        className="h-52"
      />,
    )

    fireEvent.error(screen.getByRole('img', { name: '장송의 프리렌' }))

    expect(screen.getByText(LOAD_FAILED)).toBeInTheDocument()
    expect(screen.queryByText(PENDING)).not.toBeInTheDocument()
    expect(container.querySelector('img')).toBeNull()
  })

  it('불러오지 못한 뒤 주소가 바뀌면 새 그림을 다시 시도한다', () => {
    const { rerender } = render(
      <AnimeCover
        url={COVER_URL}
        animeTitle="장송의 프리렌"
        className="h-52"
      />,
    )
    fireEvent.error(screen.getByRole('img', { name: '장송의 프리렌' }))

    const nextUrl = 'https://cdn.yris.test/covers/6.v2.jpg'
    rerender(
      <AnimeCover url={nextUrl} animeTitle="장송의 프리렌" className="h-52" />,
    )

    expect(screen.getByRole('img', { name: '장송의 프리렌' })).toHaveAttribute(
      'src',
      nextUrl,
    )
    expect(screen.queryByText(LOAD_FAILED)).not.toBeInTheDocument()
  })

  it('영어에서는 자리표시 문구가 영어 번들 값이다', async () => {
    await i18n.changeLanguage('en')
    render(<AnimeCover url={null} animeTitle="Frieren" className="h-52" />)

    expect(screen.getByText('Cover coming soon')).toBeInTheDocument()
  })

  it('슬롯 상자는 호출자가 준 크기 클래스를 지니고 그림은 그 상자의 직계 자식이다', () => {
    const { container } = render(
      <AnimeCover
        url={COVER_URL}
        animeTitle="장송의 프리렌"
        className="h-52 w-full"
      />,
    )

    const slot = container.firstElementChild
    expect(slot).toHaveClass('h-52', 'w-full', 'overflow-hidden')
    expect(screen.getByRole('img').parentElement).toBe(slot)
  })

  it('옆에 작품명이 따로 있는 자리에서는 대체 텍스트를 비우고 자리표시를 보조 기술에서 숨긴다', () => {
    const { rerender } = render(
      <AnimeCover
        url={COVER_URL}
        animeTitle="장송의 프리렌"
        className="h-40"
        isDecorative
      />,
    )
    expect(screen.getByAltText('')).toHaveAttribute('src', COVER_URL)

    rerender(
      <AnimeCover
        url={null}
        animeTitle="장송의 프리렌"
        className="h-40"
        isDecorative
      />,
    )
    expect(
      screen.getByText(PENDING).closest('[aria-hidden="true"]'),
    ).not.toBeNull()
  })

  it('어두운 바탕 위 자리에서는 자리표시가 밝은 전경 토큰을 쓴다', () => {
    const { container, rerender } = render(
      <AnimeCover url={null} animeTitle="장송의 프리렌" className="h-52" />,
    )
    expect(container.firstElementChild).toHaveClass(
      'bg-muted',
      'text-secondary',
    )

    rerender(
      <AnimeCover
        url={null}
        animeTitle="장송의 프리렌"
        className="h-52"
        isOnDark
      />,
    )
    expect(container.firstElementChild).toHaveClass(
      'bg-white/10',
      'text-on-dark',
    )
    expect(container.firstElementChild).not.toHaveClass('bg-muted')
  })
})
