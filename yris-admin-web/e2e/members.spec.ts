import { expect, test } from '@playwright/test'
import type { Page } from '@playwright/test'

/** 목 인증 대역(handlers.ts)의 계정. */
async function fillLogin(page: Page) {
  await page.getByLabel('아이디').fill('admin-example')
  await page.getByLabel('비밀번호').fill('yris-admin')
  await page.getByRole('button', { name: '로그인' }).click()
  await page.waitForURL((url) => !url.pathname.startsWith('/login'))
}

/**
 * 세션 가드를 지나는 로그인 선행. 목 세션은 탭 메모리(MSW 핸들러)에 있어 전체 리로드·새 탭이
 * 세션을 지운다 — 로그인 뒤에는 클라이언트 라우팅으로만 옮긴다.
 */
async function login(page: Page) {
  await page.goto('/login')
  await fillLogin(page)
}

function sidebar(page: Page) {
  return page.getByRole('navigation', { name: '어드민 전역 메뉴' })
}

function memberTable(page: Page) {
  return page.getByRole('table', { name: '회원 목록' })
}

async function search(page: Page, byLabel: string, text: string) {
  await page.getByRole('combobox', { name: '검색 기준' }).selectOption({
    label: byLabel,
  })
  await page.getByRole('textbox', { name: '검색어' }).fill(text)
  await page.getByRole('button', { name: '검색', exact: true }).click()
}

/**
 * 회원 여정 스모크 (SPEC-FDH-294-admin-fe 케이스 58).
 *
 * 사이드바·검색·상세·변경·목록 무효화가 각자 자기 쪽 끝만 검증하므로 한 줄기로 다시 본다. 뒤로
 * 가기로 돌아왔을 때 검색 조건이 메모리 스토어에서 되살아나는지도 여기서 본다(LD-7).
 */
test('사이드바에서 회원으로 들어가 찾아 열고 닉네임을 바꾼 뒤 목록으로 돌아온다', async ({
  page,
}) => {
  await login(page)
  await page.waitForURL(/\/anime$/)

  await sidebar(page).getByRole('link', { name: '회원', exact: true }).click()
  await expect(
    page.getByRole('heading', { level: 1, name: '회원' }),
  ).toBeVisible()
  await expect(memberTable(page)).toBeVisible()

  await search(page, '닉네임', '길동')
  await expect(page.getByText('검색 결과 1명')).toBeVisible()
  await page.getByRole('link', { name: '길동01012345678 #507311 열기' }).click()
  await expect(
    page.getByRole('heading', { level: 1, name: '길동01012345678 #507311' }),
  ).toBeVisible()

  const card = page.getByRole('region', { name: '닉네임 바꾸기' })
  await card.getByRole('button', { name: '닉네임 바꾸기' }).click()
  await page.getByRole('textbox', { name: '새 닉네임' }).fill('아리스')
  await page.getByRole('textbox', { name: '사유' }).fill('전화번호 포함')
  await card.getByRole('button', { name: '저장' }).click()

  const dialog = page.getByRole('dialog')
  await expect(
    dialog.getByText('길동01012345678 #507311 → 아리스', { exact: false }),
  ).toBeVisible()
  await dialog.getByRole('button', { name: '바꾸기' }).click()

  await expect(
    page.getByRole('heading', { level: 1, name: '아리스 #052781' }),
  ).toBeVisible()
  await expect(page.getByText('닉네임을 바꿨어요')).toBeVisible()
  const history = page.getByRole('table', { name: '닉네임 변경 기록' })
  const firstRow = history.getByRole('row').nth(1)
  await expect(firstRow).toContainText('길동01012345678 #507311')
  await expect(firstRow).toContainText('아리스 #052781')
  await expect(firstRow).toContainText('전화번호 포함')

  await page.goBack()
  await expect(page).toHaveURL(/\/members$/)
  await expect(page.getByRole('combobox', { name: '검색 기준' })).toHaveValue(
    'nickname',
  )
  await expect(page.getByRole('textbox', { name: '검색어' })).toHaveValue(
    '길동',
  )
  // 저장이 목록을 무효로 했다 — 다시 받은 「길동」 결과에 바뀐 회원은 없다.
  await expect(page.getByText('찾는 회원이 없어요')).toBeVisible()

  await page.getByRole('button', { name: '검색어 지우기' }).click()
  await expect(
    page.getByRole('link', { name: '아리스 #052781 열기' }),
  ).toBeVisible()
})

/**
 * 새로고침·새 탭은 기본 목록 (SPEC-FDH-294-admin-fe 케이스 60).
 *
 * 검색 조건은 탭 메모리 스토어에만 있다(LD-7). 목 세션도 탭 메모리라 새로고침·새 탭에서는 로그인을
 * 한 번 더 거친다 — 가드가 원래 주소(`/members`)로 되돌려 보낸 뒤를 본다.
 */
test('검색한 채로 새로고침하거나 새 탭에서 열면 기본 목록이다', async ({
  page,
  context,
}) => {
  await login(page)
  await sidebar(page).getByRole('link', { name: '회원', exact: true }).click()
  await expect(memberTable(page)).toBeVisible()

  await search(page, '이메일', 'yris.user@gmail.com')
  await expect(page.getByText('검색 결과 1명')).toBeVisible()
  await expect(page).toHaveURL(/\/members$/)

  await page.reload()
  // 목 세션도 지워져 가드가 로그인으로 보낸다 — 로그인하면 원래 주소로 돌아온다.
  await page.waitForURL(/\/login/)
  await fillLogin(page)
  await expect(page).toHaveURL(/\/members$/)
  await expect(page.getByRole('combobox', { name: '검색 기준' })).toHaveValue(
    'nickname',
  )
  await expect(page.getByRole('textbox', { name: '검색어' })).toHaveValue('')
  await expect(page.getByText('45명', { exact: true })).toBeVisible()

  // 같은 상태(이메일 검색)에서 새 탭으로 연다.
  await search(page, '이메일', 'yris.user@gmail.com')
  await expect(page.getByText('검색 결과 1명')).toBeVisible()
  const tab = await context.newPage()
  await tab.goto('/members')
  await tab.waitForURL(/\/login/)
  await fillLogin(tab)
  await expect(tab).toHaveURL(/\/members$/)
  await expect(tab.getByRole('combobox', { name: '검색 기준' })).toHaveValue(
    'nickname',
  )
  await expect(tab.getByRole('textbox', { name: '검색어' })).toHaveValue('')
  await expect(tab.getByText('45명', { exact: true })).toBeVisible()
})
