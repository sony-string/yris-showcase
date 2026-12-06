import { describe, expect, it } from 'vitest'
import { render, screen } from '@testing-library/react'
import { PolicyPreview } from './PolicyPreview'

/** 미리보기 — 사용자 정책 페이지 본문 영역의 재현 (SPEC-FDH-289-admin-fe 케이스 22~24). */

const SEPT_FIRST = new Date(2026, 8, 1, 10, 0).toISOString()

describe('PolicyPreview', () => {
  it('케이스 22 · 본문 요소는 whitespace-pre-line 이고 줄바꿈이 그대로 두 줄이다', () => {
    render(
      <PolicyPreview
        slug="privacy-policy"
        lang="ko"
        version={2}
        publishedAt={null}
        body={'가\n나'}
      />,
    )

    const body = screen.getByTestId('policy-preview-body')
    expect(body).toHaveClass('text-primary', 'whitespace-pre-line')
    expect(body.textContent).toBe('가\n나')
    expect(body.textContent?.split('\n')).toHaveLength(2)
  })

  it('케이스 23 · 값이 비면 점선 빈 상자와 두 줄 문구를 그린다', () => {
    render(
      <PolicyPreview
        slug="privacy-policy"
        lang="en"
        version={2}
        publishedAt={null}
        body=""
      />,
    )

    const box = screen.getByTestId('policy-preview-empty')
    expect(box).toHaveClass('border-dashed')
    expect(screen.getByText('영어 본문이 비어 있어요')).toBeInTheDocument()
    expect(
      screen.getByText(
        '왼쪽 영어 칸을 채우면 여기에 사용자 화면 모양으로 보여요',
      ),
    ).toBeInTheDocument()
    expect(screen.queryByTestId('policy-preview-body')).not.toBeInTheDocument()
    expect(
      screen.getByRole('heading', { name: 'Privacy Policy' }),
    ).toBeInTheDocument()
  })

  it('공백만 있는 본문은 빈 상자가 아니라 공백 본문을 그린다(§8)', () => {
    render(
      <PolicyPreview
        slug="terms"
        lang="ko"
        version={2}
        publishedAt={null}
        body="   "
      />,
    )

    expect(screen.queryByTestId('policy-preview-empty')).not.toBeInTheDocument()
    expect(screen.getByTestId('policy-preview-body')).toBeInTheDocument()
  })

  it('케이스 24 · 시행본 메타는 ko 「v1 · 2026. 9. 1.」, en 은 Intl.DateTimeFormat(en) 꼴이다', () => {
    const { rerender } = render(
      <PolicyPreview
        slug="terms"
        lang="ko"
        version={1}
        publishedAt={SEPT_FIRST}
        body="제1조"
      />,
    )
    expect(screen.getByText('v1 · 2026. 9. 1.')).toBeInTheDocument()
    expect(
      screen.getByRole('heading', { name: '이용약관' }),
    ).toBeInTheDocument()

    rerender(
      <PolicyPreview
        slug="terms"
        lang="en"
        version={1}
        publishedAt={SEPT_FIRST}
        body="Article 1"
      />,
    )
    expect(
      screen.getByText(
        `v1 · ${new Intl.DateTimeFormat('en').format(new Date(SEPT_FIRST))}`,
      ),
    ).toBeInTheDocument()
    expect(
      screen.getByRole('heading', { name: 'Terms of Service' }),
    ).toBeInTheDocument()
  })

  it('작성 중이면 메타가 「v{n} · 시행 전」이고 제목은 보기 1단계·접근성 2단계다', () => {
    render(
      <PolicyPreview
        slug="privacy-policy"
        lang="ko"
        version={3}
        publishedAt={null}
        body="제1조"
      />,
    )

    expect(screen.getByText('v3 · 시행 전')).toBeInTheDocument()
    const heading = screen.getByRole('heading', { name: '개인정보처리방침' })
    expect(heading.tagName).toBe('H1')
    expect(heading).toHaveAttribute('aria-level', '2')
  })
})
