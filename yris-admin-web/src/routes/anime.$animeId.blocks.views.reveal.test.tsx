import { beforeEach, describe, expect, it } from 'vitest'
import { screen, within } from '@testing-library/react'
import { markMockViewRebuild, resetReviewMocks } from '@/mocks/review-handlers'
import { renderAppWithSession } from '@/test/test-utils'

/**
 * 블록 뷰 — 공개 회차 변경이 남긴 표시: 다시 만들어질 까닭과 「다시 볼 뷰」(SPEC 케이스 26~28).
 * 두 표시 모두 신호 수·승인 판정에 넣지 않는다.
 */

async function openEpisodeSummary() {
  await renderAppWithSession({
    initialPath: '/anime/12/blocks/views?boundary=11&block=episode-summary',
  })
  return screen.findByRole('region', { name: '뷰 식별' })
}

beforeEach(() => {
  resetReviewMocks()
})

describe('블록 뷰 — 공개 회차 표시', () => {
  it('다시 볼 뷰는 탭 이름 꼬리를 더하고 신호 수와 승인은 그대로다', async () => {
    markMockViewRebuild(11, 'ko', 'episode-summary', {
      rebuildPending: true,
      rebuildPendingAt: '2026-10-27T03:00:00Z',
      rebuildPendingOrigin: 'reveal',
      revisitView: true,
    })

    await openEpisodeSummary()

    expect(
      screen.getByRole('button', {
        name: '회차별 요약 — 다음 증분 잡에서 다시 만들어짐 — 사람이 고친 뷰라 다시 확인 필요',
      }),
    ).toBeInTheDocument()
    expect(screen.getByRole('button', { name: /^승인/ })).toBeEnabled()
  })

  it.each([
    ['fact', '사실 교정 반영됨', '사실 교정만으로 바뀌면 승인은 이어집니다'],
    [
      'reveal',
      '공개 회차 변경 반영됨',
      '공개 회차를 앞당긴 이름만 바뀌면 승인은 이어지고, 늦춘 이름이 있으면 다시 승인해야 합니다',
    ],
    [
      'both',
      '사실 교정·공개 회차 변경 반영됨',
      '사실 교정과 공개 회차 앞당김만으로 바뀌면 승인은 이어지고, 늦춘 이름이 있으면 다시 승인해야 합니다',
    ],
  ] as const)(
    '다시 만들어질 까닭이 %s이면 상세 머리 문구가 「%s」로 시작해 그 까닭의 승인 영향으로 끝난다',
    async (origin, prefix, approval) => {
      markMockViewRebuild(11, 'ko', 'episode-summary', {
        rebuildPending: true,
        rebuildPendingOrigin: origin,
      })

      const header = await openEpisodeSummary()

      const line = within(header).getByText(new RegExp(`^${prefix}\\(`))
      expect(line).toHaveTextContent(`다시 만들어집니다. ${approval}`)
    },
  )

  it('다시 볼 뷰이면 상세 머리에 배지와 새 판을 비교해 고르라는 안내를 보인다', async () => {
    markMockViewRebuild(11, 'ko', 'episode-summary', {
      rebuildPending: true,
      rebuildPendingOrigin: 'reveal',
      revisitView: true,
    })

    const header = await openEpisodeSummary()

    expect(within(header).getByText('다시 볼 뷰')).toBeInTheDocument()
    expect(
      within(header).getByText(
        '대표가 사람이 고친 판이라 바꾸지 않았습니다 — 새 판을 비교해 고르세요',
      ),
    ).toBeInTheDocument()
  })

  it('다시 볼 뷰가 아니면 배지도 안내도 없다', async () => {
    const header = await openEpisodeSummary()

    expect(within(header).queryByText('다시 볼 뷰')).not.toBeInTheDocument()
    expect(within(header).getByText(/^사실 교정 반영됨\(/)).toBeInTheDocument()
  })
})
