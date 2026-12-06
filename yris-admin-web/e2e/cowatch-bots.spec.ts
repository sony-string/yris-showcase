import { expect, test } from '@playwright/test'
import type { Page } from '@playwright/test'

/**
 * 세션 가드를 지나는 로그인 선행 — 전 라우트가 인증 뒤에 있어 여정이 여기서 시작한다.
 * 계정은 목 인증 대역(handlers.ts)의 것과 같아야 한다.
 */
async function login(page: Page) {
  await page.goto('/login')
  await page.getByLabel('아이디').fill('admin-example')
  await page.getByLabel('비밀번호').fill('yris-admin')
  await page.getByRole('button', { name: '로그인' }).click()
  // 목 상태는 MSW 워커 메모리에 있어 전체 리로드(goto)가 지운다 — 뒤로는 클라이언트 라우팅만 쓴다.
  await page.waitForURL((url) => !url.pathname.startsWith('/login'))
}

function sidebar(page: Page) {
  return page.getByRole('navigation', { name: '어드민 전역 메뉴' })
}

function botTable(page: Page) {
  return page.getByRole('table', { name: '봇 목록' })
}

async function openBotList(page: Page) {
  await sidebar(page)
    .getByRole('link', { name: /^봇 방/ })
    .click()
  await expect(
    page.getByRole('heading', { level: 1, name: '봇 방' }),
  ).toBeVisible()
  await expect(botTable(page)).toBeVisible()
}

/**
 * 봇 방 여정 (SPEC-FDH-307-admin-fe §4 케이스 131~133).
 *
 * 봇 추가 ①은 「봇 계정」에서 만든 시스템 계정을 고른다(목 §3.8 — 귀멸봇·하이큐봇은 쓰는 봇이 없다). 실행
 * 창은 입력 칸 없는 확인 창이다(SPEC-FDH-336-admin-fe §2).
 */
test('케이스 131 — 사이드바에서 봇을 추가해 실행하면 상세가 「새 방 여는 중」이고 목록 마지막 행이다', async ({
  page,
}) => {
  await login(page)
  await openBotList(page)
  await page.getByRole('link', { name: '봇 추가' }).click()

  await page.getByText('귀멸봇 #221007', { exact: true }).click()
  await expect(
    page.getByRole('radio', { name: '귀멸봇 #221007' }),
  ).toBeChecked()
  await page.getByRole('button', { name: '다음' }).click()

  await page
    .getByRole('list', { name: '공개 작품' })
    .getByRole('button', { name: '진격의 거인 선택' })
    .click()
  await expect(page.getByLabel('시작 회차')).toBeEnabled()
  await page.getByLabel('방 제목').fill('진격의 거인 e2e 정주행')
  await page.getByRole('button', { name: '실행' }).click()

  await expect(page).toHaveURL(/\/cowatch\/bots\/[0-9a-f-]{36}$/)
  await expect(
    page.getByRole('heading', { level: 1, name: '귀멸봇' }),
  ).toBeVisible()
  await expect(page.getByText('새 방 여는 중').first()).toBeVisible()

  await page
    .getByRole('navigation', { name: '경로' })
    .getByRole('link', { name: '봇 방' })
    .click()
  await expect(botTable(page)).toBeVisible()
  const rows = botTable(page).getByRole('row')
  await expect(rows.last()).toHaveAttribute('aria-label', '귀멸봇')
  await expect(rows.last()).toContainText('#221007')
  await expect(rows.last()).toContainText('진격의 거인 e2e 정주행')
})

test('케이스 132 — 끝난 봇을 목록에서 실행하면 창이 닫히고 행이 「새 방 여는 중」', async ({
  page,
}) => {
  await login(page)
  await openBotList(page)
  const row = botTable(page).getByRole('row', { name: '주술봇' })
  await expect(row.getByText('로그인 거절로 끝남')).toBeVisible()
  await row.getByRole('button', { name: '실행' }).click()

  const dialog = page.getByRole('dialog')
  await expect(dialog.getByText('주술봇을 실행할까요?')).toBeVisible()
  await expect(dialog.getByRole('textbox')).toHaveCount(0)
  await dialog.getByRole('button', { name: '실행' }).click()

  await expect(dialog).toBeHidden()
  await expect(row.getByText('새 방 여는 중')).toBeVisible()
  await expect(row.getByRole('button', { name: '중지' })).toBeVisible()
})

test('케이스 133 — 운영 중인 봇을 중지하고 지우면 목록에서 빠진다', async ({
  page,
}) => {
  await login(page)
  await openBotList(page)
  await botTable(page)
    .getByRole('row', { name: '진격봇' })
    .getByRole('link', { name: '관리' })
    .click()
  await expect(
    page.getByRole('heading', { level: 1, name: '진격봇' }),
  ).toBeVisible()

  await page.getByRole('main').getByRole('button', { name: '중지' }).click()
  const stopDialog = page.getByRole('dialog')
  await expect(stopDialog.getByText('진격봇을 중지할까요?')).toBeVisible()
  await stopDialog.getByRole('button', { name: '중지' }).click()

  await expect(page.getByText('봇이 끝났어요 · 어드민 중지')).toBeVisible()
  await expect(
    page.getByRole('main').getByText('어드민이 중지함').first(),
  ).toBeVisible()
  await expect(page.getByRole('main').getByText('꺼짐').first()).toBeVisible()

  await page.getByRole('button', { name: '봇 지우기' }).click()
  const deleteDialog = page.getByRole('dialog')
  await expect(deleteDialog.getByText('진격봇을 지울까요?')).toBeVisible()
  await deleteDialog.getByRole('button', { name: '지우기' }).click()

  await expect(page).toHaveURL(/\/cowatch\/bots$/)
  await expect(botTable(page)).toBeVisible()
  await expect(botTable(page).getByRole('row', { name: '진격봇' })).toHaveCount(
    0,
  )
  await expect(
    botTable(page).getByRole('row', { name: '프리렌봇' }),
  ).toBeVisible()
})
