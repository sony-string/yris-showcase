import { beforeEach, describe, expect, it } from 'vitest'
import { screen, waitFor, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import type { UserEvent } from '@testing-library/user-event'
import { HttpResponse, http } from 'msw'
import { server } from '@/mocks/server'
import { resetNicknameAiAttemptLimitMocks } from '@/mocks/nickname-ai-attempt-limit-handlers'
import { resetNicknameAiThresholdMocks } from '@/mocks/nickname-ai-threshold-handlers'
import { renderAppWithSession } from '@/test/test-utils'

/**
 * 닉네임 판정 설정 화면 — 기준값 카드 · 거절 시도 한도 카드 (SPEC-FDH-327-admin-web 케이스 일부 —
 * [비공개] 운영 기본값을 단언하는 케이스는 공개 저장소에서 제외).
 *
 * 나간 요청은 MSW `request:start`로 센다 — 화면만 보면 「실패 뒤 다시 받았는가」·「다른 카드를 다시
 * 받았는가」·「보낸 본문이 칸을 다 실었는가」가 드러나지 않는다(닉네임 검토 선례).
 *
 * 목 기본값: 기준값 셋 다 저장값 없음 · 한도 둘 다 저장값 없음 · 계정 `admin-example`.
 */

const THRESHOLDS_PATH = '/v1/nickname-ai/thresholds'
const LIMIT_PATH = '/v1/nickname-ai/attempt-limit'

interface Recorded {
  path: string
  method: string
  body?: unknown
}

const requests: Recorded[] = []

server.events.on('request:start', async ({ request }) => {
  const url = new URL(request.url)
  if (url.pathname !== THRESHOLDS_PATH && url.pathname !== LIMIT_PATH) return
  const entry: Recorded = { path: url.pathname, method: request.method }
  requests.push(entry)
  if (request.method === 'PUT') entry.body = await request.clone().json()
})

beforeEach(() => {
  requests.length = 0
  resetNicknameAiThresholdMocks()
  resetNicknameAiAttemptLimitMocks()
})

const STORE_UNAVAILABLE =
  '설정 저장소에 연결하지 못했어요. 잠시 뒤 다시 시도해 주세요.'
const SAVE_UNKNOWN = '저장 결과를 받지 못했어요. 지금 값을 다시 불러왔어요.'
const THRESHOLDS_INVALID =
  '서버가 이 값을 받지 않았어요. 세 값이 0~1, 소수 둘째 자리까지인지 확인해 주세요.'
const LIMIT_INVALID =
  '서버가 이 값을 받지 않았어요. 횟수는 1~100, 시간 창은 1~1440분 정수인지 확인해 주세요.'

function count(path: string, method: 'GET' | 'PUT') {
  return requests.filter(
    (request) => request.path === path && request.method === method,
  ).length
}

function puts(path: string) {
  return requests.filter(
    (request) => request.path === path && request.method === 'PUT',
  )
}

async function renderSettings() {
  const rendered = await renderAppWithSession({
    initialPath: '/nickname-ai-settings',
  })
  await screen.findByRole('heading', { level: 1, name: '닉네임 판정 설정' })
  return rendered
}

function thresholdForm() {
  return screen.getByRole('form', { name: '닉네임 판정 기준값' })
}

function limitForm() {
  return screen.getByRole('form', { name: '거절 시도 한도' })
}

/** 두 카드가 다 그려질 때까지. */
async function findForms() {
  await screen.findByRole('form', { name: '닉네임 판정 기준값' })
  await screen.findByRole('form', { name: '거절 시도 한도' })
}

type Question = '부적절' | '정치' | '운영진 사칭'
type LimitField = '횟수' | '시간 창'

function field(name: Question): HTMLInputElement {
  return within(thresholdForm()).getByRole('spinbutton', { name })
}

function limitField(name: LimitField): HTMLInputElement {
  return within(limitForm()).getByRole('spinbutton', { name })
}

/** 질문 행 — 칸의 `li`. 칩과 오류 글자를 행 안에서 찾는다. */
function rowOf(name: Question) {
  const row = field(name).closest('li')
  if (!row) throw new Error(`행이 없다: ${name}`)
  return row
}

function thresholdSave() {
  return within(thresholdForm()).getByRole('button', { name: '저장' })
}

function limitSave() {
  return within(limitForm()).getByRole('button', { name: '저장' })
}

/**
 * 칸을 비우고 새로 친다. jsdom 숫자 칸은 끝의 0을 지운 글자로 들고 있어(`0.50` → `0.5`) 친 글자를 다시
 * 볼 때는 `toHaveValue(숫자)`로 본다 — 브라우저는 친 글자 그대로다(e2e).
 */
async function type(user: UserEvent, input: HTMLInputElement, value: string) {
  await user.clear(input)
  if (value !== '') await user.type(input, value)
}

function problem(status: number, type: string, detail?: string) {
  return HttpResponse.json(
    { type, title: type, status, ...(detail ? { detail } : {}) },
    { status },
  )
}

/** 「부적절 0.50」으로 고치고 확인 창을 연다. */
async function editThresholdAndOpenConfirm(user: UserEvent) {
  await type(user, field('부적절'), '0.50')
  await user.click(thresholdSave())
  return screen.findByRole('dialog')
}

/** 「횟수 5 · 시간 창 30」으로 고치고 확인 창을 연다. */
async function editLimitAndOpenConfirm(user: UserEvent) {
  await type(user, limitField('횟수'), '5')
  await type(user, limitField('시간 창'), '30')
  await user.click(limitSave())
  return screen.findByRole('dialog')
}

describe('들어오기', () => {
  it('케이스 3 — 다른 메뉴에 갔다 돌아오면 두 GET을 한 번씩 더 보낸다', async () => {
    const user = userEvent.setup()
    await renderSettings()
    await findForms()
    const sidebar = screen.getByRole('navigation', { name: '어드민 전역 메뉴' })

    await user.click(within(sidebar).getByRole('link', { name: '회원' }))
    await screen.findByRole('heading', { level: 1, name: '회원' })
    await user.click(
      within(sidebar).getByRole('link', { name: '닉네임 판정 설정' }),
    )
    await findForms()

    await waitFor(() => expect(count(THRESHOLDS_PATH, 'GET')).toBe(2))
    expect(count(LIMIT_PATH, 'GET')).toBe(2)
  })

  it('케이스 25 — 세션이 끝났으면(두 GET 401) 로그인 화면으로 간다', async () => {
    server.use(
      http.get(`*${THRESHOLDS_PATH}`, () => problem(401, 'unauthenticated')),
      http.get(`*${LIMIT_PATH}`, () => problem(401, 'unauthenticated')),
    )
    const { router } = await renderAppWithSession({
      initialPath: '/nickname-ai-settings',
    })

    await waitFor(() => expect(router.state.location.pathname).toBe('/login'))
  })
})

describe('기준값 카드', () => {
  it.each([
    ['1.5', '0 이상 1 이하로 넣어 주세요.'],
    ['0.655', '소수 둘째 자리까지만 넣을 수 있어요.'],
    ['', '0~1 사이 숫자를 넣어 주세요.'],
  ])(
    '「%s」면 칸 아래 「%s」를 세우고 칸 설명에 잇는다 — 고치면 걷힌다',
    async (value, message) => {
      const user = userEvent.setup()
      await renderSettings()
      await findForms()

      await type(user, field('부적절'), value)

      expect(within(rowOf('부적절')).getByText(message)).toBeInTheDocument()
      expect(field('부적절')).toHaveAttribute('aria-invalid', 'true')
      expect(field('부적절')).toHaveAccessibleDescription(
        `욕설·비하·혐오·성적 표현 등 ${message}`,
      )

      await type(user, field('부적절'), '0.65')
      expect(
        within(rowOf('부적절')).queryByText(message),
      ).not.toBeInTheDocument()
      expect(field('부적절')).toHaveAttribute('aria-invalid', 'false')
      expect(thresholdSave()).toBeEnabled()
    },
  )

  it('케이스 9 — ESC로 닫아도 보내지 않고 고친 값이 남는다', async () => {
    const user = userEvent.setup()
    await renderSettings()
    await findForms()

    await editThresholdAndOpenConfirm(user)
    await user.keyboard('{Escape}')

    await waitFor(() =>
      expect(screen.queryByRole('dialog')).not.toBeInTheDocument(),
    )
    expect(puts(THRESHOLDS_PATH)).toHaveLength(0)
    expect(field('부적절')).toHaveValue(0.5)
  })

  it('케이스 11 — 400이면 §3.4 문구만 보이고 서버 영문 detail은 없다 · 다시 받지 않고 고친 값을 둔다', async () => {
    const user = userEvent.setup()
    await renderSettings()
    await findForms()
    const detail =
      'inappropriate must be a number from 0 to 1 with at most 2 decimal places'
    server.use(
      http.put(
        `*${THRESHOLDS_PATH}`,
        () => problem(400, 'invalid-request', detail),
        { once: true },
      ),
    )

    const dialog = await editThresholdAndOpenConfirm(user)
    await user.click(within(dialog).getByRole('button', { name: '바꾸기' }))

    expect(await screen.findByText(THRESHOLDS_INVALID)).toBeInTheDocument()
    expect(screen.queryByText(detail)).not.toBeInTheDocument()
    expect(screen.queryByRole('dialog')).not.toBeInTheDocument()
    expect(field('부적절')).toHaveValue(0.5)
    expect(thresholdSave()).toBeEnabled()
    expect(count(THRESHOLDS_PATH, 'GET')).toBe(1)
  })

  it.each([
    ['슬러그 없는 500', () => new HttpResponse(null, { status: 500 })],
    ['본문 없는 503', () => new HttpResponse(null, { status: 503 })],
  ])(
    '케이스 13 — %s면 결과 모름 문구 · 기준값만 한 번 더 받고 고친 값을 둔다',
    async (_label, respond) => {
      const user = userEvent.setup()
      await renderSettings()
      await findForms()
      server.use(http.put(`*${THRESHOLDS_PATH}`, respond, { once: true }))

      const dialog = await editThresholdAndOpenConfirm(user)
      await user.click(within(dialog).getByRole('button', { name: '바꾸기' }))

      expect(await screen.findByText(SAVE_UNKNOWN)).toBeInTheDocument()
      await waitFor(() => expect(count(THRESHOLDS_PATH, 'GET')).toBe(2))
      expect(count(LIMIT_PATH, 'GET')).toBe(1)
      expect(field('부적절')).toHaveValue(0.5)
      expect(thresholdSave()).toBeEnabled()
    },
  )
})

describe('거절 시도 한도 카드', () => {
  it('칸이 틀리면 그 칸 아래 오류를 세우고 「저장」을 끈다 — 범위 문구는 칸마다 다르다', async () => {
    const user = userEvent.setup()
    await renderSettings()
    await findForms()

    await type(user, limitField('횟수'), '5')
    expect(limitSave()).toBeEnabled()
    await type(user, limitField('시간 창'), '1500')

    const message = '1 이상 1440 이하로 넣어 주세요.'
    expect(within(limitForm()).getByText(message)).toBeInTheDocument()
    expect(limitField('시간 창')).toHaveAttribute('aria-invalid', 'true')
    expect(limitField('시간 창')).toHaveAccessibleDescription(
      `1분~24시간(1~1440분) ${message}`,
    )
    expect(limitSave()).toBeDisabled()

    await type(user, limitField('횟수'), '101')
    expect(
      within(limitForm()).getByText('1 이상 100 이하로 넣어 주세요.'),
    ).toBeInTheDocument()

    await type(user, limitField('횟수'), '')
    expect(
      within(limitForm()).getByText('정수를 넣어 주세요.'),
    ).toBeInTheDocument()
    // 기준값 카드는 상관없다.
    expect(field('부적절')).toHaveAttribute('aria-invalid', 'false')
  })

  it('케이스 21 — 400이면 한도 문구 · 다시 받지 않고 고친 값을 둔다', async () => {
    const user = userEvent.setup()
    await renderSettings()
    await findForms()
    server.use(
      http.put(
        `*${LIMIT_PATH}`,
        () =>
          problem(
            400,
            'invalid-request',
            'maxRejections must be an integer from 1 to 100',
          ),
        { once: true },
      ),
    )

    const dialog = await editLimitAndOpenConfirm(user)
    await user.click(within(dialog).getByRole('button', { name: '바꾸기' }))

    expect(await screen.findByText(LIMIT_INVALID)).toBeInTheDocument()
    expect(
      screen.queryByText('maxRejections must be an integer from 1 to 100'),
    ).not.toBeInTheDocument()
    expect(count(LIMIT_PATH, 'GET')).toBe(1)
    expect(limitField('횟수').value).toBe('5')
    expect(limitField('시간 창').value).toBe('30')
    expect(limitSave()).toBeEnabled()
  })

  it.each([
    {
      label: '503 upstream-unavailable',
      respond: () => problem(503, 'upstream-unavailable'),
      message: STORE_UNAVAILABLE,
      gets: 1,
    },
    {
      label: '슬러그 없는 500',
      respond: () => new HttpResponse(null, { status: 500 }),
      message: SAVE_UNKNOWN,
      gets: 2,
    },
  ])(
    '케이스 22 — $label이면 「$message」 · 한도 GET은 모두 $gets번 · 고친 값을 둔다',
    async ({ respond, message, gets }) => {
      const user = userEvent.setup()
      await renderSettings()
      await findForms()
      server.use(http.put(`*${LIMIT_PATH}`, respond, { once: true }))

      const dialog = await editLimitAndOpenConfirm(user)
      await user.click(within(dialog).getByRole('button', { name: '바꾸기' }))

      expect(await screen.findByText(message)).toBeInTheDocument()
      await waitFor(() => expect(count(LIMIT_PATH, 'GET')).toBe(gets))
      expect(count(THRESHOLDS_PATH, 'GET')).toBe(1)
      expect(limitField('횟수').value).toBe('5')
      expect(limitField('시간 창').value).toBe('30')
    },
  )
})

describe('두 카드', () => {
  it('케이스 24 — 기준값을 고친 채 한도를 저장해도 기준값 칸 · 「저장」은 그대로고 기준값 PUT은 없다', async () => {
    const user = userEvent.setup()
    await renderSettings()
    await findForms()

    await type(user, field('부적절'), '0.50')
    expect(thresholdSave()).toBeEnabled()

    const dialog = await editLimitAndOpenConfirm(user)
    await user.click(within(dialog).getByRole('button', { name: '바꾸기' }))

    expect(
      await screen.findByText('거절 시도 한도를 저장했어요'),
    ).toBeInTheDocument()
    expect(field('부적절')).toHaveValue(0.5)
    expect(thresholdSave()).toBeEnabled()
    expect(puts(THRESHOLDS_PATH)).toHaveLength(0)
    expect(screen.queryByText('기준값을 저장했어요')).not.toBeInTheDocument()
  })

  it('배너는 하나다 — 다른 카드 저장을 시작하면 지난 안내가 걷힌다', async () => {
    const user = userEvent.setup()
    await renderSettings()
    await findForms()

    let dialog = await editThresholdAndOpenConfirm(user)
    await user.click(within(dialog).getByRole('button', { name: '바꾸기' }))
    expect(await screen.findByText('기준값을 저장했어요')).toBeInTheDocument()

    dialog = await editLimitAndOpenConfirm(user)
    await user.click(within(dialog).getByRole('button', { name: '바꾸기' }))
    expect(
      await screen.findByText('거절 시도 한도를 저장했어요'),
    ).toBeInTheDocument()
    expect(screen.queryByText('기준값을 저장했어요')).not.toBeInTheDocument()
  })
})
