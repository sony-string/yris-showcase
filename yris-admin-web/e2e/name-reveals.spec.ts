import { expect, test } from '@playwright/test'
import type { Page } from '@playwright/test'

/**
 * 공개 회차 핵심 여정 스모크 (SPEC 케이스 31).
 *
 * dev 서버 + MSW 목을 대상으로 돈다 — 목록에서 값이 서로 다른 이름을 표기별로 고쳐 저장하고, 저장
 * 안내를 본 뒤 자동값으로 되돌리는 한 줄기만 본다. 분기·엣지는 통합 테스트 몫이다.
 */

/**
 * 세션 가드를 지나 공개 회차 탭에 들어간다. 목 세션은 MSW 워커 메모리에 있어 전체 리로드(goto)가
 * 세션을 지우므로, 로그인 뒤에는 클라이언트 라우팅으로만 이동한다.
 */
async function openReveals(page: Page) {
  await page.goto('/login')
  await page.getByLabel('아이디').fill('admin-example')
  await page.getByLabel('비밀번호').fill('yris-admin')
  await page.getByRole('button', { name: '로그인' }).click()
  await page.waitForURL((url) => !url.pathname.startsWith('/login'))

  await page.getByRole('link', { name: '주술회전' }).click()
  await page.waitForURL(/\/anime\/12\/overviews$/)
  await page.getByRole('link', { name: '공개 회차', exact: true }).click()
  await page.waitForURL(/\/anime\/12\/reveals\?kind=person&q=&page=1$/)
}

test('목록에서 이름 하나를 표기별로 고쳐 저장하고 안내를 본 뒤 자동값으로 되돌린다', async ({
  page,
}) => {
  await openReveals(page)
  const zoroRow = page.getByRole('row', { name: /^롤로노아 조로/ })
  await expect(zoroRow.getByText('표기마다 다름')).toBeVisible()

  await page.getByRole('button', { name: '롤로노아 조로 수정' }).click()
  const editor = page.getByRole('group', { name: '롤로노아 조로 수정 칸' })
  await expect(editor.getByRole('radio', { name: '표기별' })).toBeChecked()

  await editor
    .getByRole('textbox', { name: 'Roronoa Zoro · 롤로노아 조로 공개 회차' })
    .fill('1')
  await editor
    .getByRole('textbox', { name: '사유' })
    .fill('1화 자막에서 「조로」로 불림')
  await expect(
    editor.getByText(/^앞당김 · 1~2화 뷰 12개 다시 만듦/),
  ).toBeVisible()
  await editor.getByRole('button', { name: '저장' }).click()

  await expect(page.getByText(/^저장했습니다 · 챗봇은 바로 적용/)).toBeVisible()
  await expect(editor).toHaveCount(0)
  await expect(zoroRow.getByText(/^직접 고침 · admin-example/)).toBeVisible()

  await page
    .getByRole('button', { name: '롤로노아 조로 자동값으로 되돌리기' })
    .click()
  const dialog = page.getByRole('dialog', { name: '자동값으로 되돌릴까요?' })
  await dialog.getByRole('textbox', { name: '사유' }).fill('자동값이 맞음')
  await dialog.getByRole('button', { name: '자동값으로 되돌리기' }).click()

  await expect(dialog).toHaveCount(0)
  await expect(zoroRow.getByText(/^직접 고침/)).toHaveCount(0)
})
