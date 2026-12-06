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

function accountTable(page: Page) {
  return page.getByRole('table', { name: '봇 계정 목록' })
}

async function openAccounts(page: Page) {
  await sidebar(page)
    .getByRole('link', { name: /^봇 계정/ })
    .click()
  await expect(
    page.getByRole('heading', { level: 1, name: '봇 계정' }),
  ).toBeVisible()
  await expect(accountTable(page)).toBeVisible()
}

/**
 * 봇 계정 여정 (SPEC-FDH-336-admin-fe §4 케이스 58·59).
 *
 * 목(§3.8): 하이큐봇·귀멸봇은 쓰는 봇이 없고, 진격봇은 운영 중인 봇이 쓴다.
 */
test('케이스 58 — 계정을 만들고 봇 추가에서 골라 실행하면 상세 「새 방 여는 중」, 봇 계정 행에도 그 봇', async ({
  page,
}) => {
  await login(page)
  await openAccounts(page)

  await page.getByRole('button', { name: '계정 만들기' }).click()
  const create = page.getByRole('dialog')
  await create.getByLabel('닉네임').fill('스파이봇')
  await create.getByRole('button', { name: '만들기' }).click()
  await expect(create).toBeHidden()
  const spyRow = accountTable(page).getByRole('row', {
    name: /^스파이봇 #\d{6}$/,
  })
  await expect(spyRow).toContainText('쓰는 봇 없음')

  await sidebar(page)
    .getByRole('link', { name: /^봇 방/ })
    .click()
  await page.getByRole('link', { name: '봇 추가' }).click()

  // 상자 전체 클릭(설명 줄) — 덮개가 라벨을 가로채는 것 자체가 검증 대상이라 좌표 클릭으로 본다
  // (e2e/anime-generate.spec.ts 선례). jsdom에는 레이아웃이 없어 라우트 테스트는 라벨을 누른다.
  const spyRadio = page.getByRole('radio', { name: /^스파이봇 #\d{6}$/ })
  await expect(spyRadio).toBeEnabled()
  const descriptionId = await spyRadio.getAttribute('aria-describedby')
  const description = page.locator(`[id="${descriptionId}"]`)
  await expect(description).toHaveText(/^쓰는 봇 없음 · 만든 날 \d{2}-\d{2}$/)
  await description.click({ force: true })
  await expect(spyRadio).toBeChecked()
  await page.getByRole('button', { name: '다음' }).click()

  await page
    .getByRole('list', { name: '공개 작품' })
    .getByRole('button', { name: '진격의 거인 선택' })
    .click()
  await expect(page.getByLabel('시작 회차')).toBeEnabled()
  await page.getByLabel('방 제목').fill('스파이봇 진격 정주행')
  await page.getByRole('button', { name: '실행' }).click()

  await expect(page).toHaveURL(/\/cowatch\/bots\/[0-9a-f-]{36}$/)
  await expect(
    page.getByRole('heading', { level: 1, name: '스파이봇' }),
  ).toBeVisible()
  await expect(page.getByText('새 방 여는 중').first()).toBeVisible()

  await openAccounts(page)
  await expect(spyRow).toContainText('새 방 여는 중 · 진격의 거인')
})

test('케이스 59 — 쓰는 봇 없는 계정은 지워지고, 운영 중 봇의 계정은 6C 뒤 그대로', async ({
  page,
}) => {
  await login(page)
  await openAccounts(page)

  const haikyu = accountTable(page).getByRole('row', {
    name: '하이큐봇 #640118',
  })
  await haikyu.getByRole('button', { name: '지우기' }).click()
  const confirm = page.getByRole('dialog')
  await expect(confirm.getByText('하이큐봇을 지울까요?')).toBeVisible()
  await confirm.getByRole('button', { name: '지우기' }).click()
  await expect(haikyu).toHaveCount(0)

  const attack = accountTable(page).getByRole('row', {
    name: '진격봇 #004213',
  })
  await attack.getByRole('button', { name: '지우기' }).click()
  await expect(
    page.getByRole('dialog').getByText('진격봇을 지울까요?'),
  ).toBeVisible()
  await page.getByRole('dialog').getByRole('button', { name: '지우기' }).click()
  const blocked = page.getByRole('dialog')
  await expect(blocked.getByText('계정을 지울 수 없어요')).toBeVisible()
  await expect(
    blocked.getByText('쓰는 봇: 운영 중 · 진격의 거인'),
  ).toBeVisible()
  await blocked.getByRole('button', { name: '확인' }).click()
  await expect(blocked).toBeHidden()
  await expect(attack).toBeVisible()
})
