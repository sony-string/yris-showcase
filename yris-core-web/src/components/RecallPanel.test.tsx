import { afterEach, describe, expect, it } from 'vitest'
import { screen, waitFor, within } from '@testing-library/react'
import { http, HttpResponse } from 'msw'
import { server } from '@/mocks/server'
import { readRecallMemo } from '@/lib/recall-session'
import {
  RECALL_ANIME_ID,
  allRecallRequests,
  failed,
  inProgress,
  mockGet,
  mockPost,
  openEpisodeDialog,
  openRecallPanel,
  recallInput,
  recallRequests,
  recordRequests,
  sendButton,
  sendText,
  stopRecording,
  succeeded,
} from '@/test/recall'
import ko from '@/locales/ko.json'

/**
 * 회차 추론 패널 — 열기·비로그인·응답 표시·입력 규칙·대화 초기화
 * (SPEC-FDH-112-web §4 케이스 1·3·5~13·24·57·58·81·82·85·89~91·93~97·102·103).
 *
 * 기본 목(`mocks/handlers.ts`)은 동일 순번 규칙을 지키는 상태 목이다: POST는 `queued`, 다음 GET이
 * 결과를 준다. 응답 모양을 고정해야 하는 케이스만 `mockPost`·`mockGet`으로 덮는다.
 */

afterEach(() => {
  stopRecording()
})

function candidateButtons() {
  return screen.getAllByRole('button', { name: /^시즌 \d+ · \d+화/ })
}

function resetButton() {
  return screen.getByRole('button', { name: ko['recall.reset'] })
}

function resetBand() {
  return screen.queryByRole('group', { name: ko['recall.reset.title'] })
}

/** 첫 대화 한 번(후보 3개)을 끝낸 상태 — [대화 초기화]가 열리는 바탕. */
async function afterFirstAnswer() {
  const opened = await openRecallPanel()
  await sendText(opened.user, '첫 설명')
  await within(opened.panel).findByText('입력 1 / 5')
  return opened
}

describe('패널 열기와 로그인', () => {
  it('케이스 1 — 로그인 사용자가 [장면으로 찾기]를 누르면 첫 안내·게이지 5 / 5·입력 0 / 5와 열린 입력창이 보인다', async () => {
    const { panel } = await openRecallPanel()

    expect(within(panel).getByText(ko['recall.intro.lead'])).toBeInTheDocument()
    expect(within(panel).getByText(ko['recall.intro.body'])).toBeInTheDocument()
    expect(
      await within(panel).findByText('오늘 남은 대화 5 / 5'),
    ).toBeInTheDocument()
    expect(within(panel).getByText('입력 0 / 5')).toBeInTheDocument()
    expect(recallInput()).toBeEnabled()
    expect(recallInput()).toHaveFocus()
  })

  it('케이스 3 — 비로그인이면 로그인 안내·[로그인]·[직접 고르기]·막힌 입력창이고 recall 요청은 0건이다', async () => {
    const requests = recordRequests()
    const { panel } = await openRecallPanel({ uid: null })

    expect(
      within(panel).getByText(ko['recall.login.prompt']),
    ).toBeInTheDocument()
    expect(
      within(panel).getByRole('button', { name: ko['recall.login.signIn'] }),
    ).toBeInTheDocument()
    expect(
      within(panel).getByRole('button', {
        name: ko['recall.login.pickEpisode'],
      }),
    ).toBeInTheDocument()
    expect(recallInput()).toBeDisabled()
    expect(recallInput()).toHaveAttribute(
      'placeholder',
      ko['recall.input.loginRequired'],
    )
    // 첫 안내는 없고 게이지도 없다(한도 조회 없음).
    expect(within(panel).queryByText(ko['recall.intro.lead'])).toBeNull()
    expect(within(panel).queryByText(/오늘 남은 대화/)).toBeNull()
    expect(allRecallRequests(requests)).toHaveLength(0)
  })

  it('케이스 5 — 비로그인 패널의 [직접 고르기]는 폼으로 돌아간다', async () => {
    const { panel, user, dialog } = await openRecallPanel({ uid: null })

    await user.click(
      within(panel).getByRole('button', {
        name: ko['recall.login.pickEpisode'],
      }),
    )

    expect(
      await within(dialog).findByRole('button', {
        name: ko['episodeDialog.confirm'],
      }),
    ).toBeInTheDocument()
    expect(
      within(dialog).queryByRole('region', { name: ko['recall.title'] }),
    ).toBeNull()
  })
})

describe('응답 표시', () => {
  it('케이스 6 — 후보 응답이면 버튼 3개가 응답 순서대로, 입력 1 / 5, 게이지 4 / 5다', async () => {
    const { user, panel } = await openRecallPanel()
    await within(panel).findByText('오늘 남은 대화 5 / 5')

    await sendText(user, '기차 위에서 싸우는 장면')

    expect(
      await within(panel).findByText(ko['recall.result.candidates']),
    ).toBeInTheDocument()
    expect(candidateButtons().map((button) => button.textContent)).toEqual([
      '시즌 1 · 3화',
      '시즌 2 · 5화',
      // 기본 목 상한 (2, 8) 뒤라 NotReady — 번호는 그대로 보인다.
      '시즌 2 · 11화가이드 준비 중',
    ])
    expect(within(panel).getByText('입력 1 / 5')).toBeInTheDocument()
    expect(within(panel).getByText('오늘 남은 대화 4 / 5')).toBeInTheDocument()
    // 보낸 글은 사용자 말풍선으로 남는다.
    expect(
      within(panel).getByText('기차 위에서 싸우는 장면'),
    ).toBeInTheDocument()
  })

  it('케이스 7 — POST 202 queued면 「지금 찾고있어요」, 입력과 모든 버튼 잠금, 게이지 그대로다', async () => {
    mockPost(inProgress('queued', { remaining: 5 }))
    // 조회는 붙잡아 둔다 — 「찾는 중」 구간을 관측하려면 응답이 오지 않아야 한다.
    server.use(
      http.get(
        '*/v1/episode-recall/chats/:chatId',
        () => new Promise(() => {}),
      ),
    )
    const { user, panel } = await openRecallPanel()
    await within(panel).findByText('오늘 남은 대화 5 / 5')

    await sendText(user, '장면')

    expect(
      await within(panel).findByText(ko['recall.searching']),
    ).toBeInTheDocument()
    expect(recallInput()).toBeDisabled()
    expect(sendButton()).toBeDisabled()
    expect(within(panel).getByText('오늘 남은 대화 5 / 5')).toBeInTheDocument()
  })

  it('케이스 97 — 「지금 찾고있어요」 뒤 점 3개는 aria-hidden 요소 안에 있고 스크린리더에는 문구만 읽힌다', async () => {
    mockPost(inProgress('queued', { remaining: 5 }))
    server.use(
      http.get(
        '*/v1/episode-recall/chats/:chatId',
        () => new Promise(() => {}),
      ),
    )
    const { user, panel } = await openRecallPanel()

    await sendText(user, '장면')

    const text = await within(panel).findByText(ko['recall.searching'])
    const dots = text.nextElementSibling
    expect(dots).toHaveAttribute('aria-hidden', 'true')
    expect(dots?.children).toHaveLength(3)
    // 점은 글자가 없어 말풍선의 읽는 문구는 그대로다.
    expect(text.parentElement?.textContent).toBe(ko['recall.searching'])
    // jsdom은 미디어 쿼리를 평가하지 않는다 — 움직임·지연·동작 줄이기 규칙은 클래스로 본다.
    const [first, second, third] = Array.from(dots?.children ?? [])
    expect(first).toHaveClass(
      'animate-recall-dot',
      'motion-reduce:animate-none',
      'motion-reduce:opacity-70',
    )
    expect(second).toHaveClass('[animation-delay:200ms]')
    expect(third).toHaveClass('[animation-delay:400ms]')
  })

  it('케이스 8 — need_more면 문구와 입력창만 있고 버튼이 없다', async () => {
    mockGet(succeeded({ status: 'need_more' }))
    const { user, panel } = await openRecallPanel()

    await sendText(user, '뭔가 있었는데')

    expect(
      await within(panel).findByText(ko['recall.result.needMore']),
    ).toBeInTheDocument()
    expect(screen.queryAllByRole('button', { name: /^시즌/ })).toHaveLength(0)
    expect(recallInput()).toBeEnabled()
  })

  it('케이스 9 — off_topic이면 주제 안내 문구와 입력 1 / 5다', async () => {
    mockGet(succeeded({ status: 'off_topic', turn: 1 }))
    const { user, panel } = await openRecallPanel()

    await sendText(user, '오늘 날씨 어때')

    expect(
      await within(panel).findByText(ko['recall.result.offTopic']),
    ).toBeInTheDocument()
    expect(within(panel).getByText('입력 1 / 5')).toBeInTheDocument()
  })

  it('케이스 10 — 5번째 후보(canSubmit false)면 입력 닫힘 문구, 버튼은 누를 수 있고 [직접 고르기]가 있다', async () => {
    mockGet(succeeded({ canSubmit: false, turn: 5 }))
    const { user, panel } = await openRecallPanel()

    await sendText(user, '다섯 번째')

    expect(
      await within(panel).findByText(ko['recall.inputClosed']),
    ).toBeInTheDocument()
    expect(candidateButtons()[0]).toBeEnabled()
    expect(
      within(panel).getByRole('button', { name: ko['recall.pickEpisode'] }),
    ).toBeInTheDocument()
    expect(screen.queryByRole('textbox')).toBeNull()
  })

  it('케이스 11 — 5번째 후보 없음(exhausted)이면 찾지 못함 문구, 입력 닫힘, [직접 고르기]다', async () => {
    mockGet(succeeded({ status: 'exhausted', canSubmit: false, turn: 5 }))
    const { user, panel } = await openRecallPanel()

    await sendText(user, '마지막')

    expect(
      await within(panel).findByText(ko['recall.result.exhausted']),
    ).toBeInTheDocument()
    expect(
      within(panel).getByText(ko['recall.inputClosed']),
    ).toBeInTheDocument()
    expect(
      within(panel).getByRole('button', { name: ko['recall.pickEpisode'] }),
    ).toBeInTheDocument()
  })

  it('케이스 106 — 입력이 닫힌 뒤 [직접 고르기]를 누르면 폼으로 돌아가고 [회차 직접 고르기] 탭이 고른 상태다', async () => {
    mockGet(succeeded({ status: 'exhausted', canSubmit: false, turn: 5 }))
    const { user, panel, dialog } = await openRecallPanel()
    await sendText(user, '마지막')
    await within(panel).findByText(ko['recall.inputClosed'])

    await user.click(
      within(panel).getByRole('button', { name: ko['recall.pickEpisode'] }),
    )

    expect(
      within(dialog).queryByRole('region', { name: ko['recall.title'] }),
    ).toBeNull()
    expect(
      within(dialog).getByRole('tab', { name: ko['recall.tab.pick'] }),
    ).toHaveAttribute('aria-selected', 'true')
    expect(
      await within(dialog).findByRole('button', {
        name: ko['episodeDialog.confirm'],
      }),
    ).toBeInTheDocument()
  })

  it('케이스 12 — 5회를 다 쓴 뒤 폼에 갔다가 [장면으로 찾기]를 다시 누르면 새 대화(입력 0 / 5, 새 chatId)다', async () => {
    const requests = recordRequests()
    mockGet(succeeded({ status: 'exhausted', canSubmit: false, turn: 5 }))
    const { user, panel, dialog } = await openRecallPanel()
    await sendText(user, '마지막')
    await within(panel).findByText(ko['recall.result.exhausted'])

    await user.click(
      within(panel).getByRole('button', { name: ko['recall.pickEpisode'] }),
    )
    await user.click(
      within(dialog).getByRole('tab', { name: ko['recall.tab.scene'] }),
    )

    const reopened = within(dialog).getByRole('region', {
      name: ko['recall.title'],
    })
    expect(within(reopened).getByText('입력 0 / 5')).toBeInTheDocument()
    expect(
      within(reopened).queryByText(ko['recall.result.exhausted']),
    ).toBeNull()

    mockGet(succeeded({}))
    await sendText(user, '새로 묻기')
    await within(reopened).findByText(ko['recall.result.candidates'])
    const posts = recallRequests(requests, 'POST')
    expect(posts).toHaveLength(2)
    expect(posts[1]?.path).not.toBe(posts[0]?.path)
    expect(posts[1]?.body).toMatchObject({ seq: 1 })
  })

  it('케이스 13 — 후보 뒤 추가 전송으로 새 후보가 오면 이전 버튼은 Stale이고 새 버튼만 누를 수 있다', async () => {
    const { user, panel } = await openRecallPanel()
    await sendText(user, '첫 설명')
    await within(panel).findByText('입력 1 / 5')

    await sendText(user, '더 설명')
    await within(panel).findByText('입력 2 / 5')

    const buttons = candidateButtons()
    expect(buttons).toHaveLength(6)
    expect(
      buttons.slice(0, 3).every((button) => button.hasAttribute('disabled')),
    ).toBe(true)
    expect(buttons.slice(0, 3).map((button) => button.dataset.state)).toEqual([
      'stale',
      'stale',
      'stale',
    ])
    expect(buttons[3]).toBeEnabled()
    expect(buttons[4]).toBeEnabled()
  })

  it('케이스 24 — 후보 버튼에는 시즌·회차 번호만 있고 회차 제목이 없다', async () => {
    const { user, panel } = await openRecallPanel()
    await sendText(user, '마차 장면')
    await within(panel).findByText(ko['recall.result.candidates'])

    // 기본 목의 회차 제목(s1e4 「마차 여정과 휴식」)이 있어도 버튼은 번호뿐이다(SD-9).
    candidateButtons().forEach((button) => {
      expect(button.textContent).toMatch(/^시즌 \d+ · \d+화(가이드 준비 중)?$/)
    })
  })

  it('케이스 81 — 대화 1회 뒤 폼에 다녀오면 같은 chatId·말풍선이 남고 입력 1 / 5다', async () => {
    const requests = recordRequests()
    const { user, panel, dialog } = await openRecallPanel()
    await sendText(user, '첫 설명')
    await within(panel).findByText('입력 1 / 5')

    await user.click(
      within(dialog).getByRole('tab', { name: ko['recall.tab.pick'] }),
    )
    await user.click(
      within(dialog).getByRole('tab', { name: ko['recall.tab.scene'] }),
    )

    const back = within(dialog).getByRole('region', {
      name: ko['recall.title'],
    })
    expect(within(back).getByText('첫 설명')).toBeInTheDocument()
    expect(within(back).getByText('입력 1 / 5')).toBeInTheDocument()
    await sendText(user, '둘째 설명')
    await within(back).findByText('입력 2 / 5')
    const posts = recallRequests(requests, 'POST')
    expect(posts[1]?.path).toBe(posts[0]?.path)
    expect(posts[1]?.body).toMatchObject({ seq: 2 })
  })

  it('케이스 82 — recall-unsupported면 봇 말풍선에 미지원 문구, 서버 실패 문구 없음, 입력 닫힘, [다시 보내기] 없음, 게이지 그대로다', async () => {
    mockGet(failed('failed', 'recall-unsupported', { remaining: 5 }))
    const { user, panel } = await openRecallPanel()
    await within(panel).findByText('오늘 남은 대화 5 / 5')

    await sendText(user, '장면')

    expect(
      await within(panel).findByText(ko['recall.unsupported']),
    ).toBeInTheDocument()
    expect(within(panel).queryByText(ko['recall.notice.failed'])).toBeNull()
    expect(screen.queryByRole('textbox')).toBeNull()
    expect(
      within(panel).queryByRole('button', { name: ko['recall.resend'] }),
    ).toBeNull()
    expect(within(panel).getByText('오늘 남은 대화 5 / 5')).toBeInTheDocument()
  })
})

describe('입력 규칙', () => {
  it('케이스 57 — 501자 붙여넣기는 500자에서 잘리고, 공백만이면 전송이 막힌다', async () => {
    const { user } = await openRecallPanel()

    await user.click(recallInput())
    await user.paste('가'.repeat(501))
    expect(recallInput().value).toHaveLength(500)

    await user.clear(recallInput())
    await user.type(recallInput(), '   ')
    expect(sendButton()).toBeDisabled()
  })

  it('케이스 58 — 한글 조합 중의 Enter는 전송하지 않는다', async () => {
    const requests = recordRequests()
    const { user } = await openRecallPanel()
    await user.type(recallInput(), '기차')

    // userEvent는 IME 조합을 흉내 내지 못한다 — 조합 중 Enter의 keydown을 그대로 보낸다.
    recallInput().dispatchEvent(
      new KeyboardEvent('keydown', {
        key: 'Enter',
        bubbles: true,
        cancelable: true,
        isComposing: true,
      }),
    )
    await waitFor(() => expect(recallInput().value).toBe('기차'))
    expect(recallRequests(requests, 'POST')).toHaveLength(0)

    // 조합이 끝난 Enter는 보낸다.
    await user.keyboard('{Enter}')
    await waitFor(() =>
      expect(recallRequests(requests, 'POST')).toHaveLength(1),
    )
  })
})

describe('대화 초기화 (SD-19)', () => {
  it('케이스 85 — 대화를 시작하기 전(첫 안내만)에는 [대화 초기화]가 보이고 비활성이다', async () => {
    const { panel } = await openRecallPanel()
    await within(panel).findByText('오늘 남은 대화 5 / 5')

    expect(resetButton()).toBeVisible()
    expect(resetButton()).toBeDisabled()
  })

  it('케이스 85 — 비로그인 패널에서도 [대화 초기화]는 보이고 비활성이다', async () => {
    await openRecallPanel({ uid: null })

    expect(resetButton()).toBeVisible()
    expect(resetButton()).toBeDisabled()
  })

  it('케이스 89 — 미지원 작품이면 [대화 초기화]는 비활성이다', async () => {
    mockGet(failed('failed', 'recall-unsupported', { remaining: 5 }))
    const { user, panel } = await openRecallPanel()

    await sendText(user, '장면')

    await within(panel).findByText(ko['recall.unsupported'])
    expect(resetButton()).toBeDisabled()
  })

  it('케이스 90~92 — 결과를 받으면 활성이고, 누르면 알림 자리에 확인 띠(제목·본문·[취소]·[초기화])가 뜨며 [취소]는 대화를 그대로 둔다', async () => {
    const { user, panel } = await afterFirstAnswer()
    expect(resetButton()).toBeEnabled()

    await user.click(resetButton())

    const band = resetBand()
    expect(band).not.toBeNull()
    const inBand = within(band as HTMLElement)
    expect(inBand.getByText(ko['recall.reset.body'])).toBeInTheDocument()
    expect(
      inBand.getByRole('button', { name: ko['recall.reset.confirm'] }),
    ).toBeInTheDocument()
    const cancel = inBand.getByRole('button', {
      name: ko['recall.reset.cancel'],
    })
    expect(cancel).toHaveFocus()
    // 창을 겹치지 않는다 — 열린 대화상자는 회차 모달 하나다.
    expect(document.querySelectorAll('dialog[open]')).toHaveLength(1)

    await user.click(cancel)

    expect(resetBand()).toBeNull()
    expect(resetButton()).toHaveFocus()
    expect(within(panel).getByText('첫 설명')).toBeInTheDocument()
    expect(within(panel).getByText('입력 1 / 5')).toBeInTheDocument()
    expect(readRecallMemo(RECALL_ANIME_ID)?.bubbles).toHaveLength(2)
  })

  it('케이스 93 — [초기화]면 말풍선을 지우고 첫 안내·입력 0 / 5·빈 입력창(포커스)으로 돌아가며 메모를 지우고 요청 없이 게이지는 그대로다', async () => {
    const { user, panel } = await afterFirstAnswer()
    await within(panel).findByText('오늘 남은 대화 4 / 5')
    await user.type(recallInput(), '쓰던 글')
    const requests = recordRequests()

    await user.click(resetButton())
    await user.click(
      within(panel).getByRole('button', { name: ko['recall.reset.confirm'] }),
    )

    expect(within(panel).queryByText('첫 설명')).toBeNull()
    expect(within(panel).queryByText(ko['recall.result.candidates'])).toBeNull()
    expect(within(panel).getByText(ko['recall.intro.lead'])).toBeInTheDocument()
    expect(within(panel).getByText('입력 0 / 5')).toBeInTheDocument()
    expect(within(panel).getByText('오늘 남은 대화 4 / 5')).toBeInTheDocument()
    expect(recallInput()).toHaveValue('')
    expect(recallInput()).toHaveFocus()
    expect(resetBand()).toBeNull()
    expect(panel.querySelector('[data-notice]')).toBeNull()
    expect(readRecallMemo(RECALL_ANIME_ID)).toBeNull()
    expect(requests).toHaveLength(0)
    // 새 대화는 시작 전이다.
    expect(resetButton()).toBeDisabled()
  })

  it('케이스 94 — 초기화 뒤 다음 전송은 새 chatId의 seq 1이다', async () => {
    const requests = recordRequests()
    const { user, panel } = await afterFirstAnswer()
    await user.click(resetButton())
    await user.click(
      within(panel).getByRole('button', { name: ko['recall.reset.confirm'] }),
    )

    await sendText(user, '새 설명')

    await within(panel).findByText('입력 1 / 5')
    const posts = recallRequests(requests, 'POST')
    expect(posts).toHaveLength(2)
    expect(posts[1]?.path).not.toBe(posts[0]?.path)
    expect(posts[1]?.body).toMatchObject({ seq: 1, text: '새 설명' })
  })

  it('케이스 95 — 확인 띠가 떠 있는 동안 Enter로 보내면 띠가 닫히고 같은 chatId로 이어진다', async () => {
    const requests = recordRequests()
    const { user, panel } = await afterFirstAnswer()
    await user.click(resetButton())
    expect(resetBand()).not.toBeNull()

    await user.type(recallInput(), '둘째 설명{Enter}')

    expect(resetBand()).toBeNull()
    await within(panel).findByText('입력 2 / 5')
    expect(within(panel).getByText('첫 설명')).toBeInTheDocument()
    const posts = recallRequests(requests, 'POST')
    expect(posts).toHaveLength(2)
    expect(posts[1]?.path).toBe(posts[0]?.path)
    expect(posts[1]?.body).toMatchObject({ seq: 2, text: '둘째 설명' })
    // 결과가 와서 다시 누를 수 있게 돼도 띠는 저절로 다시 뜨지 않는다.
    expect(resetButton()).toBeEnabled()
    expect(resetBand()).toBeNull()
  })

  it('케이스 96 — 초기화 뒤 새로고침하면 메모가 없어 폼으로 열리고 복귀 요청이 없다', async () => {
    const { user, panel, unmount } = await afterFirstAnswer()
    await user.click(resetButton())
    await user.click(
      within(panel).getByRole('button', { name: ko['recall.reset.confirm'] }),
    )
    // 새로고침에는 모달 닫힘 정리가 없다 — 남는 것은 초기화 직후의 탭 저장소뿐이다.
    expect(readRecallMemo(RECALL_ANIME_ID)).toBeNull()
    unmount()
    const requests = recordRequests()

    const { dialog } = await openEpisodeDialog()

    expect(
      within(dialog).getByRole('tab', { name: ko['recall.tab.scene'] }),
    ).toBeInTheDocument()
    expect(
      within(dialog).queryByRole('region', { name: ko['recall.title'] }),
    ).toBeNull()
    expect(recallRequests(requests)).toHaveLength(0)
  })

  it('케이스 102 — 확인 띠가 떠 있는 동안 후보를 눌러 목록을 다시 확인하면 띠가 닫히고 버튼은 비활성이다', async () => {
    const { user } = await afterFirstAnswer()
    server.use(
      http.get(
        '*/v1/anime/:animeId/episodes',
        () => new Promise<never>(() => {}),
      ),
    )
    await user.click(resetButton())
    expect(resetBand()).not.toBeNull()

    await user.click(candidateButtons()[0] as HTMLElement)

    await waitFor(() => expect(resetBand()).toBeNull())
    expect(resetButton()).toBeDisabled()
  })

  it('케이스 103 — 확인 띠를 띄운 채 폼에 다녀오면 띠는 없고 말풍선은 그대로이며 버튼은 활성이다', async () => {
    const { user, dialog } = await afterFirstAnswer()
    await user.click(resetButton())
    expect(resetBand()).not.toBeNull()

    await user.click(
      within(dialog).getByRole('tab', { name: ko['recall.tab.pick'] }),
    )
    await user.click(
      within(dialog).getByRole('tab', { name: ko['recall.tab.scene'] }),
    )

    const reopened = within(dialog).getByRole('region', {
      name: ko['recall.title'],
    })
    expect(resetBand()).toBeNull()
    expect(within(reopened).getByText('첫 설명')).toBeInTheDocument()
    expect(resetButton()).toBeEnabled()
  })
})

// 목 기본 핸들러가 recall 경로를 모두 잡는지 — 빠지면 onUnhandledRequest가 테스트를 깬다.
it('기본 목은 한도 조회에 계약 모양으로 답한다', async () => {
  const response = await fetch(
    'http://localhost:3000/v1/episode-recall/quota',
    {
      headers: { Authorization: 'Bearer x' },
    },
  )
  expect(await response.json()).toEqual({
    remaining: 5,
    limit: 5,
    resetsAt: null,
  })
  expect(HttpResponse).toBeDefined()
})
