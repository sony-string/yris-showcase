import { beforeEach, describe, expect, it } from 'vitest'
import { screen, waitFor, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { HttpResponse, http } from 'msw'
import {
  EMPTY_NOTICE_SNACKBAR,
  SAMPLE_NOTICE_SNACKBAR,
  resetNoticeSnackbarMocks,
} from '@/mocks/notice-snackbar-handlers'
import { server } from '@/mocks/server'
import {
  isNoticeUrl,
  noticeMessageLength,
  validateNoticeContent,
} from '@/schemas/notice-snackbar'
import { renderAppWithSession } from '@/test/test-utils'

/**
 * 편성 › 공지 스낵바 (#237 · 시안 5848:29 S4).
 *
 * 목은 서버처럼 설정 하나를 메모리에 들고 돈다(`mocks/notice-snackbar-handlers.ts`) — 처음은 켜짐 예시다. 네트워크는
 * MSW에서만 흉내 낸다 — 요청 본문은 기본 핸들러 앞에서 적기만 하고 응답은 목에 넘긴다.
 */

const CONTENT_URL = '*/v1/notice-snackbar'
const ENABLED_URL = '*/v1/notice-snackbar/enabled'
const SWITCH = '사용자 화면에 띄우기'
const SAMPLE_MESSAGE = SAMPLE_NOTICE_SNACKBAR.message

beforeEach(() => {
  resetNoticeSnackbarMocks()
})

/** PUT 본문을 적기만 하고 응답은 목의 기본 핸들러에 넘긴다. */
function recordPuts(url: string) {
  const bodies: unknown[] = []
  server.use(
    http.put(url, async ({ request }) => {
      bodies.push(await request.clone().json())
    }),
  )
  return bodies
}

async function renderLoaded() {
  await renderAppWithSession({ initialPath: '/notice-snackbar' })
  const message = await screen.findByRole('textbox', { name: '설명 문구' })
  return {
    message,
    url: screen.getByRole('textbox', { name: '이동 URL' }),
    save: screen.getByRole('button', { name: '저장' }),
    toggle: screen.getByRole('switch', { name: SWITCH }),
    preview: screen.getByRole('region', { name: '미리보기' }),
  }
}

/** 미리보기 세 모양(PC 카드·폰 카드·띠)이 모두 이 문구를 그리는가. */
function expectPreviewMessage(preview: HTMLElement, message: string) {
  expect(within(preview).getAllByText(message)).toHaveLength(3)
}

function previewStatus() {
  return screen.getByTestId('notice-preview-status')
}

describe('공지 스낵바 화면', () => {
  it('설정을 불러와 입력·스위치·미리보기 세 모양과 마지막 저장 시각을 그린다', async () => {
    const { message, url, toggle, preview } = await renderLoaded()

    expect(
      screen.getByRole('heading', { level: 1, name: '공지 스낵바' }),
    ).toBeInTheDocument()
    expect(message).toHaveValue(SAMPLE_MESSAGE)
    expect(url).toHaveValue(SAMPLE_NOTICE_SNACKBAR.url)
    expect(toggle).toBeChecked()
    expectPreviewMessage(preview, SAMPLE_MESSAGE)
    expect(within(preview).getAllByText('참여하기')).toHaveLength(3)
    expect(previewStatus()).toHaveTextContent(
      '켜짐 · 지금 사용자 화면에 보이는 중',
    )
    expect(
      screen.getByText(/^마지막 저장 · \d{4}-\d{2}-\d{2} \d{2}:\d{2}$/),
    ).toBeInTheDocument()
    expect(
      screen.getByText(`${noticeMessageLength(SAMPLE_MESSAGE)} / 200자`),
    ).toBeInTheDocument()
    // 미리보기는 그림이다 — 누를 수 있는 것이 없다.
    expect(within(preview).queryByRole('link')).not.toBeInTheDocument()
    expect(within(preview).queryByRole('button')).not.toBeInTheDocument()
  })

  it('고치는 문구가 미리보기에 곧바로 얹히고, 저장하면 앞뒤 공백을 지운 문구·URL을 보내고 응답 값으로 맞춘다', async () => {
    const user = userEvent.setup()
    const bodies = recordPuts(CONTENT_URL)
    const { message, url, save, preview } = await renderLoaded()

    await user.clear(message)
    await user.type(message, '  설문에 참여해 주세요  ')
    expectPreviewMessage(preview, '설문에 참여해 주세요')
    expect(previewStatus()).toHaveTextContent(
      '켜짐 · 저장하기 전이라 사용자 화면은 그대로예요',
    )

    await user.clear(url)
    await user.type(url, ' https://forms.gle/new ')
    await user.click(save)

    expect(await screen.findByRole('status')).toHaveTextContent('저장했어요.')
    expect(bodies).toStrictEqual([
      { message: '설문에 참여해 주세요', url: 'https://forms.gle/new' },
    ])
    expect(message).toHaveValue('설문에 참여해 주세요')
    expect(url).toHaveValue('https://forms.gle/new')
    expect(previewStatus()).toHaveTextContent(
      '켜짐 · 지금 사용자 화면에 보이는 중',
    )
  })

  it('문구 저장이 500이면 입력을 그대로 두고 실패 한 줄을 보인다', async () => {
    const user = userEvent.setup()
    server.use(
      http.put(CONTENT_URL, () => new HttpResponse(null, { status: 500 })),
    )
    const { message, save } = await renderLoaded()

    await user.type(message, ' 더')
    await user.click(save)

    expect(await screen.findByRole('alert')).toHaveTextContent(
      '저장하지 못했어요. 다시 시도해 주세요.',
    )
    expect(message).toHaveValue(`${SAMPLE_MESSAGE} 더`)
    expect(save).toBeEnabled()
  })

  it('서버가 400으로 거절하면 규칙 안내 한 줄을 보인다', async () => {
    const user = userEvent.setup()
    server.use(
      http.put(CONTENT_URL, () =>
        HttpResponse.json(
          {
            type: 'invalid-request',
            title: 'invalid-request',
            status: 400,
            detail: 'x',
          },
          { status: 400 },
        ),
      ),
    )
    const { save } = await renderLoaded()

    await user.click(save)

    expect(await screen.findByRole('alert')).toHaveTextContent(
      /서버가 입력을 받지 않았어요/,
    )
  })

  it('스위치를 끄면 곧바로 enabled false 를 보내고 미리보기를 흐리게 「지금은 아무 화면에도 안 보여요」로 바꾸며, 다시 켜면 돌아온다', async () => {
    const user = userEvent.setup()
    const bodies = recordPuts(ENABLED_URL)
    const { toggle, preview } = await renderLoaded()

    await user.click(toggle)

    await waitFor(() => expect(toggle).not.toBeChecked())
    expect(bodies).toStrictEqual([{ enabled: false }])
    await waitFor(() => expect(toggle).toBeEnabled())
    expect(previewStatus()).toHaveTextContent(
      '꺼짐 · 지금은 아무 화면에도 안 보여요',
    )
    expect(preview.querySelector('[data-dimmed]')).not.toBeNull()
    // 끄기는 문구를 지우지 않는다 — 미리보기는 그대로 그 문구다.
    expectPreviewMessage(preview, SAMPLE_MESSAGE)

    await user.click(toggle)

    await waitFor(() => expect(toggle).toBeChecked())
    expect(bodies).toStrictEqual([{ enabled: false }, { enabled: true }])
    expect(preview.querySelector('[data-dimmed]')).toBeNull()
  })

  it('저장된 문구·URL이 비어 있을 때 켜면 409 로 막히고 스위치 아래에 안내 한 줄을 보인다 — 저장하고 나면 켜진다', async () => {
    const user = userEvent.setup()
    resetNoticeSnackbarMocks(EMPTY_NOTICE_SNACKBAR)
    const { message, url, save, toggle } = await renderLoaded()
    expect(toggle).not.toBeChecked()
    expect(screen.getByText('아직 저장한 문구가 없어요')).toBeInTheDocument()

    await user.click(toggle)

    const switchArea = screen.getByRole('region', { name: SWITCH })
    expect(await within(switchArea).findByRole('alert')).toHaveTextContent(
      '저장된 설명 문구나 이동 URL이 없어 켤 수 없어요. 아래에서 먼저 저장해 주세요.',
    )
    await waitFor(() => expect(toggle).toBeEnabled())
    expect(toggle).not.toBeChecked()

    await user.type(message, '설문 부탁해요')
    await user.type(url, 'https://forms.gle/abc')
    await user.click(save)
    expect(await screen.findByRole('status')).toHaveTextContent('저장했어요.')
    expect(within(switchArea).queryByRole('alert')).not.toBeInTheDocument()

    await user.click(toggle)
    await waitFor(() => expect(toggle).toBeChecked())
  })

  it('URL이 https:// 형식이 아니면 보내지 않고 칸 아래 한 줄로 알리며, 미리보기를 「저장 안 됨」으로 흐리게 둔다 — 고치면 걷힌다', async () => {
    const user = userEvent.setup()
    const bodies = recordPuts(CONTENT_URL)
    const { url, save, preview } = await renderLoaded()

    await user.clear(url)
    await user.type(url, 'forms.gle/yrisSurvey')
    await user.click(save)

    expect(await screen.findByRole('alert')).toHaveTextContent(
      'https://로 시작하는 주소를 넣어 주세요.',
    )
    expect(url).toHaveAttribute('aria-invalid', 'true')
    expect(url).toHaveAccessibleDescription(
      'https://로 시작하는 주소를 넣어 주세요.',
    )
    expect(bodies).toStrictEqual([])
    expect(previewStatus()).toHaveTextContent(
      '저장 안 됨 · 칸을 고치면 미리보기가 다시 보여요',
    )
    expect(preview.querySelector('[data-dimmed]')).not.toBeNull()

    await user.clear(url)
    await user.type(url, 'https://forms.gle/yrisSurvey')

    expect(screen.queryByRole('alert')).not.toBeInTheDocument()
    expect(url).toHaveAttribute('aria-invalid', 'false')
    expect(preview.querySelector('[data-dimmed]')).toBeNull()
  })

  it('설명 문구를 비우고 저장하면 보내지 않고 「설명 문구를 넣어 주세요.」를 보이며, 미리보기는 마지막 저장 문구를 흐리게 보인다', async () => {
    const user = userEvent.setup()
    const bodies = recordPuts(CONTENT_URL)
    const { message, save, preview } = await renderLoaded()

    await user.clear(message)
    await user.click(save)

    expect(await screen.findByRole('alert')).toHaveTextContent(
      '설명 문구를 넣어 주세요.',
    )
    expect(message).toHaveAttribute('aria-invalid', 'true')
    expect(bodies).toStrictEqual([])
    expectPreviewMessage(preview, SAMPLE_MESSAGE)
    expect(screen.getByText('0 / 200자')).toBeInTheDocument()
  })

  it('200자를 넘으면 저장 전에도 글자 수를 오류색으로 알리고, 저장하면 보내지 않는다', async () => {
    const user = userEvent.setup()
    const bodies = recordPuts(CONTENT_URL)
    const { message, save } = await renderLoaded()

    await user.clear(message)
    await user.click(message)
    await user.paste('가'.repeat(201))

    expect(screen.getByText('201 / 200자')).toHaveClass('text-error')
    expect(screen.getByRole('alert')).toHaveTextContent(
      '200자까지 넣을 수 있어요.',
    )

    await user.click(save)
    expect(bodies).toStrictEqual([])
  })

  it('불러오는 동안은 불러오는 중을 보이고, 조회가 실패하면 그 자리에 다시 시도를 보인다', async () => {
    const user = userEvent.setup()
    let fail = true
    server.use(
      http.get(CONTENT_URL, () =>
        fail ? new HttpResponse(null, { status: 500 }) : undefined,
      ),
    )
    await renderAppWithSession({ initialPath: '/notice-snackbar' })

    const retry = await screen.findByRole('button', {
      name: '공지 스낵바 설정 다시 시도',
    })
    expect(screen.queryByRole('textbox')).not.toBeInTheDocument()

    fail = false
    await user.click(retry)

    expect(
      await screen.findByRole('textbox', { name: '설명 문구' }),
    ).toHaveValue(SAMPLE_MESSAGE)
  })
})

describe('공지 스낵바 입력 규칙 (서버 400 규칙과 같다)', () => {
  it.each([
    'https://forms.gle/example',
    'http://example.com/a?b=1#c',
    'HTTPS://EXAMPLE.COM',
  ])('%s 는 받는다', (value) => {
    expect(isNoticeUrl(value)).toBe(true)
  })

  it.each([
    'forms.gle/example',
    'ftp://example.com',
    'https:example.com',
    'https://',
    'https://exa mple.com',
    'javascript:alert(1)',
  ])('%s 는 받지 않는다', (value) => {
    expect(isNoticeUrl(value)).toBe(false)
  })

  it('2048자를 넘는 주소는 받지 않고 「too-long」으로 가른다', () => {
    const long = `https://example.com/${'a'.repeat(2048)}`
    expect(isNoticeUrl(long)).toBe(false)
    expect(validateNoticeContent({ message: 'a', url: long })).toStrictEqual({
      url: 'too-long',
    })
  })

  it('문구는 앞뒤 공백을 지우고 코드 포인트로 세어 1~200자다', () => {
    expect(
      validateNoticeContent({ message: '   ', url: 'https://a.b' }),
    ).toStrictEqual({ message: 'empty' })
    expect(
      validateNoticeContent({ message: '😀'.repeat(200), url: 'https://a.b' }),
    ).toStrictEqual({})
    expect(
      validateNoticeContent({ message: 'a'.repeat(201), url: 'https://a.b' }),
    ).toStrictEqual({ message: 'too-long' })
    expect(validateNoticeContent({ message: 'a', url: '  ' })).toStrictEqual({
      url: 'empty',
    })
  })
})
