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
  // 목 세션은 MSW 워커 메모리에 있어 전체 리로드(goto)가 세션을 지운다 —
  // 로그인 뒤에는 클라이언트 라우팅으로만 이동한다.
  await page.waitForURL((url) => !url.pathname.startsWith('/login'))
}

/**
 * 대시보드 핵심 여정 스모크 (SPEC 케이스 19).
 *
 * dev 서버 + MSW 목을 대상으로 돈다 — 진입해서 현황을 읽고, 검색으로 작품에 도달하는
 * 한 줄기만 본다. 분기·엣지는 통합 테스트 몫이다.
 */
test('대시보드에 들어가 타일과 목록을 확인하고 검색으로 작품 워크스페이스에 들어간다', async ({
  page,
}) => {
  await login(page)
  // 로그인 리다이렉트(`/` → `/anime`)를 그대로 탄다 — goto 는 리로드라 목 세션이 사라진다.
  await page.waitForURL(/\/anime$/)

  await expect(
    page.getByRole('heading', { level: 1, name: '작품 대시보드' }),
  ).toBeVisible()
  await expect(page.getByRole('group', { name: '등록 작품' })).toContainText(
    '12',
  )
  await expect(
    page.getByRole('table', { name: '작품 워크스페이스 목록' }),
  ).toBeVisible()
  await expect(page.getByRole('link', { name: '스파이 패밀리' })).toBeVisible()

  // 영어 제목 축으로도 한국어 표시명 작품에 도달한다.
  await page.getByRole('combobox', { name: '작품 검색' }).fill('spy')
  await page.getByRole('option', { name: /스파이 패밀리/ }).click()

  await expect(page).toHaveURL(/\/anime\/23\/overviews$/)
  // 워크스페이스의 h1은 개요 탭 히어로가 그리는 작품 표시명이다(FDH-160).
  await expect(
    page.getByRole('heading', { level: 1, name: '스파이 패밀리' }),
  ).toBeVisible()
})
