import { expect, test } from '@playwright/test'
import type { Page } from '@playwright/test'

/**
 * 챗봇 기록 화면 흐름 (SPEC-FDH-356-admin-web 케이스 1·2·3·8·10·14·16·17).
 *
 * dev 서버 + MSW 목을 대상으로 돈다. 목은 처음 요청을 받은 분을 기준으로 턴을 만들어서, 시계를
 * SPEC의 지금(10-26 22:00:37 KST)에 고정하면 턴 번호·시각이 SPEC 예시와 같다. 실패 상황은 목의
 * 시나리오 스위치 식별번호로 낸다(`src/mocks/chatbot-handlers.ts`). 다시 시도 뒤 200(케이스 16 뒷부분)은
 * vitest가 본다.
 */

const NOW = new Date('2026-10-26T22:00:37+09:00')
const UNAVAILABLE_OWNER = '00000000-0000-4000-8000-000000000503'
const NEXT_PAGE_FAIL_OWNER = '00000000-0000-4000-8000-000000000500'

/** 목 세션은 탭 메모리라 로그인 뒤에는 클라이언트 라우팅으로만 옮긴다. */
async function openChatbot(page: Page) {
  await page.clock.setFixedTime(NOW)
  await page.goto('/login')
  await page.getByLabel('아이디').fill('admin-example')
  await page.getByLabel('비밀번호').fill('yris-admin')
  await page.getByRole('button', { name: '로그인' }).click()
  await page.waitForURL(/\/anime$/)
  await page
    .getByRole('navigation', { name: '어드민 전역 메뉴' })
    .getByRole('link', { name: '챗봇 기록' })
    .click()
  await expect(page.getByRole('table', { name: '턴 목록' })).toBeVisible()
}

function turnRows(page: Page) {
  return page
    .getByRole('table', { name: '턴 목록' })
    .getByRole('row', { name: /^#\d+$/ })
}

test('첫 진입은 7일로 바꿔 쓰고, 더 보기로 120행까지 받는다 — 뒤로 가기 한 번이면 대시보드다', async ({
  page,
}) => {
  await openChatbot(page)

  const url = new URL(page.url())
  expect(url.pathname).toBe('/chatbot')
  expect(Object.fromEntries(url.searchParams)).toStrictEqual({
    range: '7d',
    from: '2026-10-19T22:01+09:00',
    to: '2026-10-26T22:01+09:00',
  })
  await expect(turnRows(page)).toHaveCount(50)
  await expect(
    page.getByRole('button', {
      name: '기간 7일 · 10-19 22:01 ~ 10-26 22:00',
    }),
  ).toBeVisible()

  await page.getByRole('button', { name: '더 보기' }).click()
  await expect(turnRows(page)).toHaveCount(100)
  await page.getByRole('button', { name: '더 보기' }).click()
  await expect(turnRows(page)).toHaveCount(120)
  await expect(page.getByRole('button', { name: '더 보기' })).toHaveCount(0)

  await page.goBack()
  await expect(page).toHaveURL(/\/anime$/)
})

test('작품 칸에서 「리제」로 리제로를 고르면 주소에 작품 번호가 실리고 새로 고침 뒤에도 이름이 보인다', async ({
  page,
}) => {
  await openChatbot(page)

  const listRequest = page.waitForRequest(
    (request) =>
      request.url().includes('/v1/chatbot/turns?') &&
      new URL(request.url()).searchParams.get('animeId') === '21',
  )
  await page.getByRole('combobox', { name: '작품' }).fill('리제')
  await expect(page.getByRole('option').first()).toContainText('리제로')
  await page.keyboard.press('Enter')

  await listRequest
  await expect(page).toHaveURL(/animeId=21/)
  const filters = page.getByRole('region', { name: '챗봇 기록 필터' })
  await expect(filters.getByText('리제로', { exact: true })).toBeVisible()
  for (const row of await turnRows(page).all()) {
    await expect(row).toContainText('리제로')
  }

  // 새로 고침은 목 세션을 지운다 — 로그인하면 가드가 원래 주소로 돌려보낸다.
  await page.reload()
  await page.getByLabel('아이디').fill('admin-example')
  await page.getByLabel('비밀번호').fill('yris-admin')
  await page.getByRole('button', { name: '로그인' }).click()
  await expect(page).toHaveURL(/\/chatbot\?.*animeId=21/)
  await expect(filters.getByText('리제로', { exact: true })).toBeVisible()
})

test('행 펼침은 행 누르기로 바뀌고, 글자를 드래그해 고르면 바뀌지 않는다 — 복사와 Datadog 링크', async ({
  page,
  context,
}) => {
  await context.grantPermissions(['clipboard-read', 'clipboard-write'])
  await openChatbot(page)
  const row = page.getByRole('row', { name: '#9821', exact: true })
  const expand = page.getByRole('button', { name: '#9821 자세히 보기' })
  const question = row.getByText('그럼 스바루가 죽고 나서', { exact: false })

  await question.click()
  await expect(expand).toHaveAttribute('aria-expanded', 'true')
  const detail = page.getByRole('region', { name: '#9821 자세히 보기' })
  await expect(detail).toBeVisible()

  await question.click()
  await expect(expand).toHaveAttribute('aria-expanded', 'false')

  // 질문 글자를 드래그해 고른 뒤 놓는다 — 클릭이 나도 펼치지 않는다.
  const box = await question.boundingBox()
  if (!box) throw new Error('질문 칸이 보이지 않는다')
  await page.mouse.move(box.x + 2, box.y + box.height / 2)
  await page.mouse.down()
  await page.mouse.move(box.x + box.width - 2, box.y + box.height / 2, {
    steps: 5,
  })
  await page.mouse.up()
  expect(
    await page.evaluate(() => window.getSelection()?.toString() ?? ''),
  ).not.toBe('')
  await expect(expand).toHaveAttribute('aria-expanded', 'false')

  await expand.click()
  await detail.getByRole('button', { name: '복사' }).click()
  await expect(detail.getByRole('button', { name: '복사됨' })).toBeVisible()
  expect(await page.evaluate(() => navigator.clipboard.readText())).toBe(
    'be258cf369d037ae148be259cf369d04',
  )
  await expect(detail.getByRole('button', { name: '복사' })).toBeVisible({
    timeout: 3000,
  })

  const link = detail.getByRole('link', { name: 'Datadog 로그 열기 ↗' })
  await expect(link).toHaveAttribute('target', '_blank')
  const createdAt = Date.parse('2026-10-26T21:44:00+09:00')
  await expect(link).toHaveAttribute(
    'href',
    `https://app.datadoghq.com/logs?query=%40traceId%3Abe258cf369d037ae148be259cf369d04&from_ts=${createdAt - 300_000}&to_ts=${createdAt + 6400 + 600_000}&live=false`,
  )
})

test('「대화 보기」로 대화 화면에 가면 그 턴을 강조·펼치고 화면 가운데로 스크롤한다', async ({
  page,
}) => {
  await page.setViewportSize({ width: 1440, height: 600 })
  await openChatbot(page)

  await page
    .getByRole('row', { name: '#9817', exact: true })
    .getByRole('link', { name: '대화 보기' })
    .click()

  await expect(page).toHaveURL(/\/chatbot\/conversations\/[^?]+\?turn=9817$/)
  const cards = page.getByRole('article')
  await expect(cards).toHaveCount(3)
  await expect(cards.nth(1)).toHaveAttribute('aria-label', '#9817')
  await expect(cards.nth(1)).toHaveAttribute('aria-current', 'true')
  await expect(
    page.getByRole('region', { name: '#9817 자세히 보기' }),
  ).toBeVisible()
  await expect(cards.nth(1)).toBeInViewport()
  expect(await page.evaluate(() => window.scrollY)).toBeGreaterThan(0)

  const info = page.getByRole('complementary', { name: '대화 정보' })
  await expect(info).toContainText('3f9a0c55-1e2b-4d7a-8c66-b20e9f417a03')

  await info.getByRole('link', { name: '이 사용자의 다른 기록 보기' }).click()
  await expect(page).toHaveURL(
    '/chatbot?tab=turns&ownerId=3f9a0c55-1e2b-4d7a-8c66-b20e9f417a03&range=all',
  )
  await expect(
    page.getByRole('textbox', { name: '사용자 식별번호' }),
  ).toHaveValue('3f9a0c55-1e2b-4d7a-8c66-b20e9f417a03')
})

/** 다시 시도 뒤 200으로 목록이 서는 것은 vitest(`chatbot.index.test.tsx`)가 본다 — 목 스위치는 늘 503이다. */
test('목록이 503이면 문구와 다시 시도를 보이고, 다시 시도는 목록을 다시 묻는다', async ({
  page,
}) => {
  await openChatbot(page)

  const owner = page.getByRole('textbox', { name: '사용자 식별번호' })
  await owner.fill(UNAVAILABLE_OWNER)
  await owner.press('Enter')

  await expect(
    page.getByText('챗봇 기록을 지금 불러올 수 없어요'),
  ).toBeVisible()
  const retried = page.waitForRequest((request) =>
    request.url().includes(`ownerId=${UNAVAILABLE_OWNER}`),
  )
  await page.getByRole('button', { name: '턴 목록 다시 시도' }).click()
  await retried
  await expect(
    page.getByText('챗봇 기록을 지금 불러올 수 없어요'),
  ).toBeVisible()
})

test('더 보기가 실패하면 받아 둔 50행 아래에 실패와 다시 시도를 보인다', async ({
  page,
}) => {
  await openChatbot(page)

  const owner = page.getByRole('textbox', { name: '사용자 식별번호' })
  await owner.fill(NEXT_PAGE_FAIL_OWNER)
  await owner.press('Enter')
  await expect(page).toHaveURL(new RegExp(NEXT_PAGE_FAIL_OWNER))
  await expect(turnRows(page)).toHaveCount(50)

  await page.getByRole('button', { name: '더 보기' }).click()

  await expect(page.getByText('불러오지 못했습니다')).toBeVisible()
  await expect(
    page.getByRole('button', { name: '턴 목록 더 보기 다시 시도' }),
  ).toBeVisible()
  await expect(turnRows(page)).toHaveCount(50)
})
