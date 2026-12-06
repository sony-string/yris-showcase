import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { screen, waitFor, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { delay, http } from 'msw'
import { server } from '@/mocks/server'
import {
  policyMock,
  resetPolicyMocks,
  setPolicyMockClock,
} from '@/mocks/policy-handlers'
import { renderAppWithSession } from '@/test/test-utils'

/**
 * 약관·처리방침 버전 화면 (SPEC-FDH-289-admin-fe §4 케이스 12~14·16~21·25~28·30~41).
 *
 * 목은 admin-be 규칙대로 돈다 — 경쟁은 `policyMock`으로 «다른 어드민이 한 일»을 목 상태에 넣어 두고
 * 화면이 받은 실제 오류 응답으로 본다. 확인창은 `test/setup.ts`의 `HTMLDialogElement` 스텁 위에서,
 * 떠나기 확인은 `window.confirm` 스파이로 본다.
 */

interface Recorded {
  method: string
  path: string
  body?: unknown
}

const requests: Recorded[] = []

server.events.on('request:start', async ({ request }) => {
  const { pathname } = new URL(request.url)
  if (!pathname.startsWith('/v1/policies')) return
  const entry: Recorded = { method: request.method, path: pathname }
  requests.push(entry)
  if (request.method === 'PUT') entry.body = await request.clone().json()
})

beforeEach(() => {
  requests.length = 0
  resetPolicyMocks()
})

afterEach(() => {
  vi.restoreAllMocks()
})

const PRIVACY_V2 = '/v1/policies/privacy-policy/versions/2'

function sent(method: string, path: string) {
  return requests.filter(
    (request) => request.method === method && request.path === path,
  )
}

function localIso(month: number, day: number, hour: number, minute: number) {
  return new Date(2026, month - 1, day, hour, minute).toISOString()
}

async function renderVersion(path = '/policies/privacy-policy/2') {
  const rendered = await renderAppWithSession({ initialPath: path })
  await screen.findByRole('heading', { level: 1 })
  return rendered
}

function button(name: string) {
  return screen.getByRole('button', { name })
}

function queryButton(name: string) {
  return screen.queryByRole('button', { name })
}

function editorGroup() {
  return screen.getByRole('radiogroup', { name: '본문 언어' })
}

function previewGroup() {
  return screen.getByRole('radiogroup', { name: '미리보기 언어' })
}

function previewRegion() {
  return screen.getByRole('region', { name: '미리보기 · 사용자 화면' })
}

function dialog() {
  return screen.getByRole('dialog')
}

describe('작성 중 편집', () => {
  it('케이스 12 · 빵부스러기·제목·상태·머리 버튼 셋과 마지막 저장 부제를 보인다', async () => {
    await renderVersion()

    expect(
      screen.getByText((_, element) =>
        element?.tagName === 'P'
          ? element.textContent === '약관·처리방침 › 개인정보처리방침'
          : false,
      ),
    ).toBeInTheDocument()
    expect(
      screen.getByRole('heading', { level: 1, name: '개인정보처리방침 v2' }),
    ).toBeInTheDocument()
    expect(screen.getAllByText('작성 중')[0]).toBeInTheDocument()
    expect(button('삭제')).toBeEnabled()
    expect(button('저장')).toBeEnabled()
    expect(button('지금 시행')).toBeEnabled()
    expect(
      screen.getByText('마지막 저장 admin-example · 10월 7일 22:40'),
    ).toBeInTheDocument()
    expect(
      screen.getByText(
        '평문 그대로 저장돼요 · 줄바꿈은 사용자 화면에 그대로 나와요',
      ),
    ).toBeInTheDocument()
  })

  it('케이스 13 · 편집 세그먼트를 영어로 바꾸면 영어 칸·글자 수가 되고 미리보기 언어는 그대로다', async () => {
    const user = userEvent.setup()
    await renderVersion()

    await user.click(within(editorGroup()).getByRole('radio', { name: '영어' }))

    const field = screen.getByRole('textbox', { name: '영어 본문' })
    const value = (field as HTMLTextAreaElement).value
    expect(value).toContain('Effective date: October 7, 2026')
    expect(
      screen.getByText(`영어 ${[...value].length.toLocaleString('ko-KR')}자`),
    ).toBeInTheDocument()
    expect(
      within(previewGroup()).getByRole('radio', { name: '한국어' }),
    ).toHaveAttribute('aria-checked', 'true')
    expect(
      within(previewRegion()).getByRole('heading', {
        name: '개인정보처리방침',
      }),
    ).toBeInTheDocument()
  })

  it('케이스 14 · 한국어 칸에 입력하면 저장 안 한 변경 표시·주황 점·시행 꺼짐과 안내를 보인다', async () => {
    const user = userEvent.setup()
    await renderVersion()
    expect(
      screen.queryByText('저장하지 않은 변경이 있어요'),
    ).not.toBeInTheDocument()

    await user.type(screen.getByRole('textbox', { name: '한국어 본문' }), '!')

    expect(screen.getByText('저장하지 않은 변경이 있어요')).toBeInTheDocument()
    const ko = within(editorGroup()).getByRole('radio', { name: '한국어' })
    expect(ko.querySelector('[data-dot="unsaved"]')).not.toBeNull()
    const en = within(editorGroup()).getByRole('radio', { name: '영어' })
    expect(en.querySelector('[data-dot]')).toBeNull()
    expect(button('지금 시행')).toBeDisabled()
    expect(screen.getByText('저장한 뒤 시행할 수 있어요')).toBeInTheDocument()
  })
})

describe('저장', () => {
  it('케이스 16 · 저장은 두 언어를 함께 PUT 하고 dirty를 풀고 목록을 무효화하고 부제를 갱신한다', async () => {
    setPolicyMockClock(new Date(2026, 9, 8, 9, 30))
    const user = userEvent.setup()
    await renderVersion()
    const field = screen.getByRole('textbox', { name: '한국어 본문' })
    const before = (field as HTMLTextAreaElement).value
    await user.type(field, ' 수정')
    const listCallsBefore = sent('GET', '/v1/policies').length

    await user.click(button('저장'))

    expect(
      await screen.findByText('마지막 저장 admin-example · 10월 8일 09:30'),
    ).toBeInTheDocument()
    const puts = sent('PUT', PRIVACY_V2)
    expect(puts).toHaveLength(1)
    const body = puts[0].body as { bodyKo: string; bodyEn: string }
    expect(Object.keys(body).sort()).toEqual(['bodyEn', 'bodyKo'])
    expect(body.bodyKo).toBe(`${before} 수정`)
    expect(body.bodyEn).toContain('Effective date: October 7, 2026')
    expect(
      screen.queryByText('저장하지 않은 변경이 있어요'),
    ).not.toBeInTheDocument()
    expect(button('지금 시행')).toBeEnabled()
    await waitFor(() =>
      expect(sent('GET', '/v1/policies').length).toBeGreaterThan(
        listCallsBefore,
      ),
    )
  })

  it('케이스 17 · 영어 칸을 비우고 저장하면 "" 를 보내고 응답 null로 빈 본문 배너가 선다', async () => {
    const user = userEvent.setup()
    await renderVersion()
    await user.click(within(editorGroup()).getByRole('radio', { name: '영어' }))
    await user.clear(screen.getByRole('textbox', { name: '영어 본문' }))

    await user.click(button('저장'))

    expect(
      await screen.findByText('영어 본문이 비어 있어 시행할 수 없어요'),
    ).toBeInTheDocument()
    expect((sent('PUT', PRIVACY_V2)[0].body as { bodyEn: string }).bodyEn).toBe(
      '',
    )
    expect(button('지금 시행')).toBeDisabled()
  })
})

describe('떠나기 확인', () => {
  it('케이스 18 · 저장 안 한 변경이 있으면 다른 경로로 가기 전에 묻고, 취소면 남고 확인이면 간다', async () => {
    const ask = vi.spyOn(window, 'confirm').mockReturnValue(false)
    const user = userEvent.setup()
    const { router } = await renderVersion()
    await user.type(screen.getByRole('textbox', { name: '한국어 본문' }), '!')

    await user.click(screen.getByRole('link', { name: /^문의/ }))

    expect(ask).toHaveBeenCalledWith(
      '저장하지 않은 변경이 있어요. 이 화면을 떠나면 사라져요. 나갈까요?',
    )
    expect(router.state.location.pathname).toBe('/policies/privacy-policy/2')
    expect(screen.getByText('저장하지 않은 변경이 있어요')).toBeInTheDocument()

    ask.mockReturnValue(true)
    await user.click(screen.getByRole('link', { name: /^문의/ }))
    await waitFor(() =>
      expect(router.state.location.pathname).toBe('/inquiries'),
    )
  })

  it('케이스 19 · 저장 안 한 변경이 없으면 묻지 않고 간다', async () => {
    const ask = vi.spyOn(window, 'confirm')
    const user = userEvent.setup()
    const { router } = await renderVersion()

    await user.click(screen.getByRole('link', { name: /^문의/ }))

    await waitFor(() =>
      expect(router.state.location.pathname).toBe('/inquiries'),
    )
    expect(ask).not.toHaveBeenCalled()
  })
})

describe('미리보기', () => {
  it('케이스 20 · 저장 전 편집 값을 입력 즉시 비추고 제목·메타는 사용자 화면 꼴이다', async () => {
    const user = userEvent.setup()
    await renderVersion()

    const field = screen.getByRole('textbox', { name: '한국어 본문' })
    await user.clear(field)
    await user.type(field, '제3조 수정')

    const preview = within(previewRegion())
    expect(preview.getByText('제3조 수정')).toBeInTheDocument()
    expect(
      preview.getByRole('heading', { name: '개인정보처리방침' }),
    ).toBeInTheDocument()
    expect(preview.getByText('v2 · 시행 전')).toBeInTheDocument()
    expect(sent('PUT', PRIVACY_V2)).toHaveLength(0)
  })

  it('케이스 21 · 미리보기 세그먼트를 영어로 바꾸면 영어 제목과 영어 편집 값이다', async () => {
    const user = userEvent.setup()
    await renderVersion()

    await user.click(
      within(previewGroup()).getByRole('radio', { name: '영어' }),
    )

    const preview = within(previewRegion())
    expect(
      preview.getByRole('heading', { name: 'Privacy Policy' }),
    ).toBeInTheDocument()
    expect(
      preview.getByText(/Effective date: October 7, 2026/),
    ).toBeInTheDocument()
    // 편집 칸은 그대로 한국어다 — 두 세그먼트는 따로 움직인다.
    expect(
      screen.getByRole('textbox', { name: '한국어 본문' }),
    ).toBeInTheDocument()
  })
})

describe('지금 시행', () => {
  it('케이스 25 · 저장된 영어 본문이 비면 빈 본문 배너 두 줄·영어 빨간 점·시행 꺼짐이다', async () => {
    policyMock.saveDraft('privacy-policy', { bodyKo: '제1조', bodyEn: null })
    await renderVersion()

    expect(
      screen.getByText('영어 본문이 비어 있어 시행할 수 없어요'),
    ).toBeInTheDocument()
    expect(
      screen.getByText(
        '한국어·영어 본문이 모두 있어야 「지금 시행」을 누를 수 있어요. 영어 칸을 채우고 저장하세요.',
      ),
    ).toBeInTheDocument()
    const en = within(editorGroup()).getByRole('radio', { name: '영어' })
    expect(en.querySelector('[data-dot="empty"]')).not.toBeNull()
    expect(button('지금 시행')).toBeDisabled()
  })

  it('케이스 26 · 지금 시행은 공용 확인창에 제목·설명과 취소·지금 시행 두 버튼만 띄운다', async () => {
    const user = userEvent.setup()
    await renderVersion()

    await user.click(button('지금 시행'))

    const modal = within(dialog())
    expect(
      modal.getByRole('heading', {
        name: '개인정보처리방침 v2를 지금 시행할까요?',
      }),
    ).toBeInTheDocument()
    expect(
      modal.getByText(
        '시행하면 본문을 고칠 수 없어요. 가입자 전원이 다음 접속 때 다시 동의해야 합니다.',
      ),
    ).toBeInTheDocument()
    expect(
      modal
        .getAllByRole('button')
        .map((element) => element.textContent)
        .filter((text) => text !== ''),
    ).toEqual(['취소', '지금 시행'])
  })

  it('케이스 27 · 확인창에서 취소하면 요청이 없고 화면이 그대로다', async () => {
    const user = userEvent.setup()
    const { router } = await renderVersion()

    await user.click(button('지금 시행'))
    await user.click(within(dialog()).getByRole('button', { name: '취소' }))

    await waitFor(() =>
      expect(screen.queryByRole('dialog')).not.toBeInTheDocument(),
    )
    expect(sent('POST', `${PRIVACY_V2}/publish`)).toHaveLength(0)
    expect(router.state.location.pathname).toBe('/policies/privacy-policy/2')
  })

  it('케이스 28 · 확인하면 publish 한 번 뒤 목록으로 가서 시행 완료 배너를 보이고, 새로고침에는 없다', async () => {
    const user = userEvent.setup()
    const { router, unmount } = await renderVersion()

    await user.click(button('지금 시행'))
    await user.click(
      within(dialog()).getByRole('button', { name: '지금 시행' }),
    )

    expect(
      await screen.findByText('개인정보처리방침 v2를 시행했어요'),
    ).toBeInTheDocument()
    expect(
      screen.getByText('가입자 전원이 다음 접속 때 v2에 다시 동의해요.'),
    ).toBeInTheDocument()
    expect(router.state.location.pathname).toBe('/policies')
    expect(sent('POST', `${PRIVACY_V2}/publish`)).toHaveLength(1)
    // 목록이 다시 받은 결과 — v2가 시행 중이고 작성 중이 없어 「새 버전」이다.
    expect(
      await within(
        screen.getByRole('region', { name: '개인정보처리방침' }),
      ).findByRole('button', { name: '새 버전' }),
    ).toBeInTheDocument()

    // 새로고침이 되살리는 것은 지금 항목의 history state 다 — 거기서 표식이 빠졌다. 보고 있는 배너는 그대로다.
    await waitFor(() =>
      expect(router.history.location.state.policyPublished).toBeUndefined(),
    )
    expect(
      screen.getByText('개인정보처리방침 v2를 시행했어요'),
    ).toBeInTheDocument()

    // 새로고침 = 그 주소에서 라우터를 새로 세움(test-utils 규약). 표식은 주소에 없다.
    unmount()
    await renderAppWithSession({ initialPath: '/policies' })
    await screen.findByRole('region', { name: '개인정보처리방침' })
    expect(
      screen.queryByText('개인정보처리방침 v2를 시행했어요'),
    ).not.toBeInTheDocument()
  })
})

describe('삭제', () => {
  it('케이스 30 · 위험 확인창을 거쳐 DELETE 한 번, dirty여도 떠나기 확인 없이 목록으로 간다', async () => {
    const ask = vi.spyOn(window, 'confirm')
    const user = userEvent.setup()
    const { router } = await renderVersion()
    await user.type(screen.getByRole('textbox', { name: '한국어 본문' }), '!')

    await user.click(button('삭제'))
    const modal = within(dialog())
    expect(
      modal.getByRole('heading', {
        name: '개인정보처리방침 v2(작성 중)를 삭제할까요?',
      }),
    ).toBeInTheDocument()
    expect(
      modal.getByText(
        '삭제하면 되돌릴 수 없어요. 이 버전의 기록도 함께 사라져요.',
      ),
    ).toBeInTheDocument()
    await user.click(modal.getByRole('button', { name: '삭제' }))

    await waitFor(() =>
      expect(router.state.location.pathname).toBe('/policies'),
    )
    expect(sent('DELETE', PRIVACY_V2)).toHaveLength(1)
    expect(ask).not.toHaveBeenCalled()
    expect(
      await within(
        await screen.findByRole('region', { name: '개인정보처리방침' }),
      ).findByRole('button', { name: '새 버전' }),
    ).toBeInTheDocument()
  })

  it('케이스 31 · 삭제 확인창에서 취소하면 요청이 없고 편집 값이 그대로다', async () => {
    const user = userEvent.setup()
    await renderVersion()
    const field = screen.getByRole('textbox', { name: '한국어 본문' })
    await user.type(field, '!')
    const typed = (field as HTMLTextAreaElement).value

    await user.click(button('삭제'))
    await user.click(within(dialog()).getByRole('button', { name: '취소' }))

    await waitFor(() =>
      expect(screen.queryByRole('dialog')).not.toBeInTheDocument(),
    )
    expect(sent('DELETE', PRIVACY_V2)).toHaveLength(0)
    expect(
      (
        screen.getByRole('textbox', {
          name: '한국어 본문',
        }) as HTMLTextAreaElement
      ).value,
    ).toBe(typed)
    expect(screen.getByText('저장하지 않은 변경이 있어요')).toBeInTheDocument()
  })
})

describe('시행된 버전 보기', () => {
  it('케이스 32 · 시행 중 버전은 편집·저장·시행·삭제 없이 잠금 배너·부제·버전 정보·기록을 보인다', async () => {
    setPolicyMockClock(new Date(2026, 9, 8, 9, 30))
    policyMock.publishDraft('privacy-policy')
    await renderVersion()

    expect(screen.queryByRole('textbox')).not.toBeInTheDocument()
    expect(queryButton('저장')).not.toBeInTheDocument()
    expect(queryButton('지금 시행')).not.toBeInTheDocument()
    expect(queryButton('삭제')).not.toBeInTheDocument()
    expect(
      screen.getByText(
        '시행된 버전은 고칠 수 없어요. 고치려면 새 버전을 만드세요.',
      ),
    ).toBeInTheDocument()
    expect(
      await screen.findByText(
        '새 버전은 시행 중인 v2의 한국어·영어 본문을 복사해 시작해요.',
      ),
    ).toBeInTheDocument()
    expect(button('새 버전')).toBeEnabled()
    expect(
      screen.getByText('시행 2026. 10. 8. 09:30 · 시행한 사람 admin-example2'),
    ).toBeInTheDocument()
    expect(screen.getByText('데스크톱 폭 하나 · 읽기 전용')).toBeInTheDocument()

    const info = within(screen.getByRole('region', { name: '버전 정보' }))
    expect(info.getAllByRole('term').map((term) => term.textContent)).toEqual([
      '상태',
      '시행 시각',
      '시행한 사람',
      '마지막 저장',
    ])
    expect(
      info.getAllByRole('definition').map((value) => value.textContent),
    ).toEqual([
      '시행 중',
      '2026. 10. 8. 09:30',
      'admin-example2',
      'admin-example · 10월 7일 22:40',
    ])
    expect(
      within(screen.getByRole('region', { name: '버전별 기록' })).getByText(
        '4건 · 시간순',
      ),
    ).toBeInTheDocument()
  })

  it('케이스 33 · 작성 중이 있으면 잠금 배너 버튼이 「작성 중 v2 이어서 쓰기」다', async () => {
    await renderVersion('/policies/privacy-policy/1')

    expect(
      await screen.findByRole('link', { name: '작성 중 v2 이어서 쓰기' }),
    ).toHaveAttribute('href', '/policies/privacy-policy/2')
    expect(queryButton('새 버전')).not.toBeInTheDocument()
  })

  it('케이스 34 · 기록 없는 지난 버전은 지난 버전 알약·지난 버전 잠금 문구·SQL 부제·빈 기록이다', async () => {
    policyMock.deleteDraft('privacy-policy')
    policyMock.insertSqlVersion('privacy-policy', {
      version: 2,
      publishedAt: localIso(10, 1, 9, 0),
      bodyKo: '제1조',
      bodyEn: 'Article 1',
    })
    await renderVersion('/policies/privacy-policy/1')

    expect(screen.getAllByText('지난 버전').length).toBeGreaterThan(0)
    expect(
      await screen.findByText(
        '지난 버전은 사용자 화면에 나오지 않아요. 새 버전은 시행 중인 v2의 한국어·영어 본문을 복사해 시작해요.',
      ),
    ).toBeInTheDocument()
    expect(
      screen.getByText('시행 2026. 9. 1. 10:00 · 시행한 사람 — (SQL로 등록)'),
    ).toBeInTheDocument()
    const history = within(screen.getByRole('region', { name: '버전별 기록' }))
    expect(history.getByText('기록이 없어요')).toBeInTheDocument()
    expect(history.getByText('SQL로 등록된 버전')).toBeInTheDocument()
  })

  it('케이스 35 · 기록을 시간순으로 시각·사람·동작 한 줄씩 그리고 「시행」만 초록이다', async () => {
    setPolicyMockClock(new Date(2026, 9, 7, 21, 5))
    policyMock.createDraft('terms', 'admin-example')
    setPolicyMockClock(new Date(2026, 9, 7, 22, 10))
    policyMock.saveDraft(
      'terms',
      { bodyKo: '제1조', bodyEn: 'Article 1' },
      'admin-sej',
    )
    setPolicyMockClock(new Date(2026, 9, 7, 22, 45))
    policyMock.publishDraft('terms', 'admin-example')
    await renderVersion('/policies/terms/2')

    const history = within(screen.getByRole('region', { name: '버전별 기록' }))
    expect(history.getByText('3건 · 시간순')).toBeInTheDocument()
    const rows = history.getAllByRole('listitem')
    expect(rows.map((row) => row.textContent)).toEqual([
      '10월 7일 21:05admin-example만들기',
      '10월 7일 22:10admin-sej저장',
      '10월 7일 22:45admin-example시행',
    ])
    expect(within(rows[2]).getByText('시행')).toHaveClass('text-green-vivid')
    expect(within(rows[0]).getByText('만들기')).not.toHaveClass(
      'text-green-vivid',
    )
    expect(within(rows[1]).getByText('저장')).not.toHaveClass(
      'text-green-vivid',
    )
  })
})

describe('경쟁·오류', () => {
  const ALREADY_PUBLISHED =
    '다른 어드민이 이미 시행했어요. 최신 상태를 불러왔어요.'

  it.each([
    ['저장', null],
    ['지금 시행', '지금 시행'],
    ['삭제', '삭제'],
  ] as const)(
    '케이스 36 · %s가 409 policy-version-published면 배너·다시 받기·편집 값 버림, 시행 중이면 읽기 전용',
    async (action, confirmLabel) => {
      const user = userEvent.setup()
      await renderVersion()
      // 화면이 모르는 사이 다른 어드민이 v2를 시행했다.
      policyMock.publishDraft('privacy-policy')
      const versionCallsBefore = sent('GET', PRIVACY_V2).length
      if (action === '저장') {
        await user.type(
          screen.getByRole('textbox', { name: '한국어 본문' }),
          '!',
        )
      }

      await user.click(button(action))
      if (confirmLabel !== null) {
        await user.click(
          within(dialog()).getByRole('button', { name: confirmLabel }),
        )
      }

      expect(await screen.findByText(ALREADY_PUBLISHED)).toBeInTheDocument()
      expect(sent('GET', PRIVACY_V2).length).toBeGreaterThan(versionCallsBefore)
      // 다시 받은 상태가 시행 중이라 편집 칸이 사라진다 — 편집 값도 함께 버려졌다.
      await waitFor(() =>
        expect(screen.queryByRole('textbox')).not.toBeInTheDocument(),
      )
      expect(
        screen.getByText(
          '시행된 버전은 고칠 수 없어요. 고치려면 새 버전을 만드세요.',
        ),
      ).toBeInTheDocument()
      expect(
        screen.queryByText('저장하지 않은 변경이 있어요'),
      ).not.toBeInTheDocument()
    },
  )

  it.each([
    ['저장', null],
    ['지금 시행', '지금 시행'],
  ] as const)(
    '케이스 37 · %s가 404 policy-version-not-found면 삭제됨 배너·목록 링크·쓰기 잠금이다',
    async (action, confirmLabel) => {
      const user = userEvent.setup()
      await renderVersion()
      policyMock.deleteDraft('privacy-policy')

      await user.click(button(action))
      if (confirmLabel !== null) {
        await user.click(
          within(dialog()).getByRole('button', { name: confirmLabel }),
        )
      }

      const banner = await screen.findByRole('alert')
      expect(banner).toHaveTextContent(
        '이 작성 중 버전이 삭제됐어요. 목록에서 다시 확인하세요.',
      )
      expect(
        within(banner).getByRole('link', { name: '목록' }),
      ).toHaveAttribute('href', '/policies')
      expect(button('저장')).toBeDisabled()
      expect(button('지금 시행')).toBeDisabled()
      expect(button('삭제')).toBeDisabled()
      // 버전도 다시 받았다(404) — 화면은 마지막 응답을 든 채 잠긴다.
      await waitFor(() =>
        expect(sent('GET', PRIVACY_V2).length).toBeGreaterThan(1),
      )
    },
  )

  it('케이스 38 · 시행이 409 policy-version-conflict면 번호 충돌 문구를 보이고 작성본은 그대로다', async () => {
    policyMock.insertSqlVersion('privacy-policy', {
      version: 2,
      publishedAt: localIso(10, 7, 23, 0),
      bodyKo: '운영 SQL이 넣은 다른 본문',
      bodyEn: 'A different body',
    })
    const user = userEvent.setup()
    await renderVersion()
    const before = (
      screen.getByRole('textbox', {
        name: '한국어 본문',
      }) as HTMLTextAreaElement
    ).value

    await user.click(button('지금 시행'))
    await user.click(
      within(dialog()).getByRole('button', { name: '지금 시행' }),
    )

    expect(
      await screen.findByText(
        '같은 번호의 버전이 이미 있어 시행할 수 없어요. 운영 담당에게 정리를 요청하세요.',
      ),
    ).toBeInTheDocument()
    expect(
      (
        screen.getByRole('textbox', {
          name: '한국어 본문',
        }) as HTMLTextAreaElement
      ).value,
    ).toBe(before)
    expect(screen.getAllByText('작성 중')[0]).toBeInTheDocument()
  })

  it('케이스 39 · 시행이 409 policy-body-missing이면 버전을 다시 받아 빈 본문 배너를 보인다', async () => {
    const user = userEvent.setup()
    await renderVersion()
    // 화면이 모르는 사이 다른 어드민이 영어 칸을 비워 저장했다.
    policyMock.saveDraft('privacy-policy', { bodyKo: '제1조', bodyEn: null })
    const versionCallsBefore = sent('GET', PRIVACY_V2).length

    await user.click(button('지금 시행'))
    await user.click(
      within(dialog()).getByRole('button', { name: '지금 시행' }),
    )

    expect(
      await screen.findByText('영어 본문이 비어 있어 시행할 수 없어요'),
    ).toBeInTheDocument()
    expect(sent('GET', PRIVACY_V2).length).toBeGreaterThan(versionCallsBefore)
    expect(button('지금 시행')).toBeDisabled()
  })

  it('케이스 40 · 저장이 진행 중이면 저장·지금 시행이 잠기고 요청은 한 번이다', async () => {
    server.use(
      http.put('*/v1/policies/:slug/versions/:version', async () => {
        await delay(80)
        return undefined
      }),
    )
    const user = userEvent.setup()
    await renderVersion()

    await user.click(button('저장'))

    expect(button('저장')).toBeDisabled()
    expect(button('지금 시행')).toBeDisabled()
    expect(button('삭제')).toBeDisabled()
    await user.click(button('저장'))
    await user.click(button('지금 시행'))

    await waitFor(() => expect(button('저장')).toBeEnabled())
    expect(sent('PUT', PRIVACY_V2)).toHaveLength(1)
    expect(sent('POST', `${PRIVACY_V2}/publish`)).toHaveLength(0)
    expect(screen.queryByRole('dialog')).not.toBeInTheDocument()
  })
})

describe('주소', () => {
  it.each(['/policies/cookies/2', '/policies/terms/abc', '/policies/terms/0'])(
    '케이스 41 · %s 는 서버 요청 없이 없는 페이지다',
    async (path) => {
      await renderAppWithSession({ initialPath: path })

      expect(
        await screen.findByText('페이지를 찾을 수 없습니다'),
      ).toBeInTheDocument()
      expect(requests).toHaveLength(0)
    },
  )
})
