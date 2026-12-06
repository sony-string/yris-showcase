import { beforeEach, describe, expect, it } from 'vitest'
import { screen, waitFor, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { http } from 'msw'
import { server } from '@/mocks/server'
import {
  patchCowatchTitleMock,
  resetCowatchTitleMocks,
} from '@/mocks/cowatch-title-handlers'
import {
  problem,
  recordCowatchRequests,
  renderTitle,
  stepLink,
} from './-cowatch-titles/test-support'

/** ④ 검토·공개·삭제 — 화면 명세의 케이스 96~103이다. 포스터 칸은 `….poster.test.tsx`에 있다. */

const recorder = recordCowatchRequests()

beforeEach(() => {
  recorder.clear()
  resetCowatchTitleMocks()
})

type User = ReturnType<typeof userEvent.setup>

async function renderStep4(id = 12, heading = '장송의 프리렌') {
  const rendered = await renderTitle(`/cowatch/titles/${id}?step=4`, heading)
  return { ...rendered, user: userEvent.setup() }
}

async function confirmDialog(user: User, button: string) {
  const dialog = await screen.findByRole('dialog')
  const text = dialog.textContent
  await user.click(within(dialog).getByRole('button', { name: button }))
  return text
}

/** 공개 체크(시안 publish-option) — 누르면 켜기·끄기 확인창이 뜬다. */
function publishCheckbox() {
  return screen.getByRole('checkbox', {
    name: '같이보기 지원 작품으로 공개한다',
  })
}

describe('볼 것', () => {
  it('케이스 96 — 링크 없음·사라짐·러닝타임 없음·참고 줄을 단계 링크와 함께 보인다', async () => {
    patchCowatchTitleMock(12, (title) => {
      title.episodes[29].runtimeSec = null
      title.episodes[29].runtimeSource = null
      title.anime = null
      for (const episode of title.episodes) episode.episodeId = null
    })
    await renderStep4()

    const list = screen.getByRole('list', { name: '볼 것' })
    const lines = within(list)
      .getAllByRole('listitem')
      .map((item) => [
        within(item).getByText(/고를 수 없다$|러닝타임이 없다$|안 이었다$/)
          .textContent,
        within(item).getByRole('link').getAttribute('href'),
      ])
    expect(lines).toStrictEqual([
      [
        '26화는 링크가 없어 같이보기에서 고를 수 없다',
        '/cowatch/titles/12?step=2',
      ],
      [
        '25화는 넷플릭스에서 사라져 같이보기에서 고를 수 없다',
        '/cowatch/titles/12?step=2',
      ],
      ['30화는 러닝타임이 없다', '/cowatch/titles/12?step=1'],
      ['우리 회차와 아직 안 이었다', '/cowatch/titles/12?step=3'],
    ])
  })
})

describe('공개', () => {
  it('케이스 97 — 공개 켜기는 고를 수 없는 회차를 담은 확인창을 거쳐 보내고 응답으로 안내한다', async () => {
    patchCowatchTitleMock(12, (title) => {
      title.published = false
    })
    const { user } = await renderStep4()

    await user.click(publishCheckbox())
    const text = await confirmDialog(user, '확인')

    expect(text).toContain(
      '링크 없음 26화 · 사라짐 25화는 같이보기에서 고를 수 없다',
    )
    expect(
      await screen.findByText(
        '공개했다. 링크 없음 26화 · 사라짐 25화는 같이보기에서 고를 수 없다',
      ),
    ).toBeInTheDocument()
    expect(recorder.to('/publication', 'PUT')[0].body).toStrictEqual({
      published: true,
    })
  })

  it('케이스 98 — 링크가 0개인 작품도 켜지고 응답의 링크 없음 구간을 안내한다', async () => {
    const { user } = await renderStep4(15, '약사의 혼잣말')

    await user.click(publishCheckbox())
    await confirmDialog(user, '확인')

    expect(
      await screen.findByText(
        '공개했다. 링크 없음 1~48화는 같이보기에서 고를 수 없다',
      ),
    ).toBeInTheDocument()
    await waitFor(() => expect(publishCheckbox()).toBeChecked())
  })

  it('케이스 98 — 수집 실패 작품도 켜진다', async () => {
    const { user } = await renderStep4(9, '리틀 위치 아카데미아')

    await user.click(publishCheckbox())
    await confirmDialog(user, '확인')

    expect(
      await screen.findByText('공개했다. 모든 회차를 고를 수 있다'),
    ).toBeInTheDocument()
  })

  it('케이스 99 — 공개 끄기는 확인창을 거쳐 false를 보내고 비공개가 된다', async () => {
    const { user } = await renderStep4()

    expect(publishCheckbox()).toBeChecked()
    await user.click(publishCheckbox())
    const text = await confirmDialog(user, '확인')

    expect(text).toContain('같이보기 조회와 방 만들기 목록에서 바로 빠진다')
    await waitFor(() => expect(publishCheckbox()).not.toBeChecked())
    expect(stepLink(/④ 검토·공개/)).toHaveAccessibleName(/비공개$/)
    expect(recorder.to('/publication', 'PUT')[0].body).toStrictEqual({
      published: false,
    })
  })

  it('케이스 100 — 미연결은 고를 수 없는 회차에 들지 않고 참고 줄만 남는다', async () => {
    const { user } = await renderStep4(13, '코타로는 1인 가구')

    expect(
      within(screen.getByRole('list', { name: '볼 것' })).getAllByRole(
        'listitem',
      ),
    ).toHaveLength(1)
    await user.click(publishCheckbox())
    const text = await confirmDialog(user, '확인')

    expect(text).toContain('모든 회차를 고를 수 있다')
    expect(
      await screen.findByText('공개했다. 모든 회차를 고를 수 있다'),
    ).toBeInTheDocument()
  })

  it('케이스 101 — 켜기 확인창에서 취소하면 요청하지 않는다', async () => {
    const { user } = await renderStep4(13, '코타로는 1인 가구')

    await user.click(publishCheckbox())
    await confirmDialog(user, '취소')

    await waitFor(() =>
      expect(screen.queryByRole('dialog')).not.toBeInTheDocument(),
    )
    expect(recorder.to('/publication', 'PUT')).toHaveLength(0)
    // 체크는 확인해야만 바뀐다 — 취소하면 그대로 비어 있다.
    expect(publishCheckbox()).not.toBeChecked()
  })
})

describe('삭제', () => {
  it('케이스 102 — 공개 중이면 작품 지우기가 꺼지고 사유를 보인다', async () => {
    await renderStep4()

    expect(screen.getByRole('button', { name: '작품 지우기' })).toBeDisabled()
    expect(
      screen.getByText('공개 중인 작품은 지울 수 없다. 먼저 공개를 끈다'),
    ).toBeInTheDocument()
  })

  it('케이스 102 — 경합으로 409 cowatch-title-published가 와도 같은 문면이다', async () => {
    server.use(
      http.delete('*/v1/cowatch-titles/:id', () => {
        patchCowatchTitleMock(13, (title) => {
          title.published = true
        })
        return problem(409, 'cowatch-title-published')
      }),
    )
    const { user } = await renderStep4(13, '코타로는 1인 가구')

    await user.click(screen.getByRole('button', { name: '작품 지우기' }))
    await confirmDialog(user, '확인')

    await waitFor(() =>
      expect(
        screen.getAllByText('공개 중인 작품은 지울 수 없다. 먼저 공개를 끈다'),
      ).toHaveLength(2),
    )
    expect(screen.getByRole('button', { name: '작품 지우기' })).toBeDisabled()
  })

  it('케이스 103 — 비공개 작품을 지우면 목록으로 기록 없이 옮겨 지웠다고 알리고 목록에 없다', async () => {
    const { user, router } = await renderStep4(13, '코타로는 1인 가구')

    await user.click(screen.getByRole('button', { name: '작품 지우기' }))
    const text = await confirmDialog(user, '확인')

    expect(text).toContain('변경 이력은 남는다')
    expect(
      await screen.findByText('코타로는 1인 가구를 지웠다'),
    ).toBeInTheDocument()
    expect(router.state.location.pathname).toBe('/cowatch/titles')
    expect(router.history.canGoBack()).toBe(false)
    expect(recorder.to('/v1/cowatch-titles/13', 'DELETE')).toHaveLength(1)
    await waitFor(() =>
      expect(
        within(
          screen.getByRole('table', { name: '같이보기 작품 목록' }),
        ).getAllByRole('row'),
      ).toHaveLength(6),
    )
    expect(
      screen.queryByRole('link', { name: /코타로는 1인 가구 관리/ }),
    ).not.toBeInTheDocument()
  })
})
