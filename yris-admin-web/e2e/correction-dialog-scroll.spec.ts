import { expect, test } from '@playwright/test'
import type { Locator, Page } from '@playwright/test'

/**
 * 값 교정 대화창이 화면보다 길어져도 끝까지 닿는가 — 레이아웃이라 jsdom이 아니라 실제 브라우저에서 본다.
 *
 * 원천 사실 고치기에 회차가 여럿인 카드를 고르면 방식 설명·회차 선택지·안내가 더해져 폼이 화면보다
 * 길어진다. 대화창은 넘친 내용을 자르고 스스로 스크롤하지 않으므로, 본문은 안쪽 스크롤 영역에서
 * 휠로 사유 칸까지 닿아야 하고 버튼 줄은 스크롤과 무관하게 늘 대화창 안에 보여야 한다.
 *
 * 「화면 안에 있나」로는 잡히지 않는다 — 잘린 칸도 화면 좌표로는 안쪽일 수 있다. 그래서 대화창
 * 상자 안에 들어와 있는지를 본다. 높이 650은 창 812에서 브라우저 툴바를 뺀 실제 보이는 높이 근사다.
 */

async function openEnglishEpisodeSummary(page: Page) {
  await page.goto('/login')
  await page.getByLabel('아이디').fill('admin-example')
  await page.getByLabel('비밀번호').fill('yris-admin')
  await page.getByRole('button', { name: '로그인' }).click()
  await page.waitForURL((url) => !url.pathname.startsWith('/login'))

  await page.getByRole('link', { name: '주술회전' }).click()
  await page.getByRole('link', { name: '블록 뷰' }).click()
  await page.waitForURL(/\/anime\/12\/blocks\/views/)
  await page.getByRole('radio', { name: 'EN' }).click()
  await expect(page.getByText('12:12:en:episode-summary')).toBeVisible()
}

/** 대상이 대화창 상자 안에 다 보이는가 — 잘린 영역 밖으로 나가 있으면 거짓이다. */
async function isInsideDialog(dialog: Locator, target: Locator) {
  const outer = await dialog.boundingBox()
  const inner = await target.boundingBox()
  if (!outer || !inner) return false
  return (
    inner.y >= outer.y - 1 &&
    inner.y + inner.height <= outer.y + outer.height + 1
  )
}

for (const viewport of [
  { width: 1280, height: 720 },
  { width: 1481, height: 812 },
  { width: 1481, height: 650 },
]) {
  test.describe(`${viewport.width}x${viewport.height}`, () => {
    test.use({ viewport })

    test('원천 사실 고치기의 긴 폼도 휠로 사유 칸까지 닿고 버튼은 늘 대화창 안에 보인다', async ({
      page,
    }) => {
      await openEnglishEpisodeSummary(page)
      await page.getByRole('button', { name: '값 교정' }).click()
      await page
        .getByRole('button', { name: '누락된 좌표 — 값 교정 대상 선택' })
        .click()

      const dialog = page.getByRole('dialog')
      await dialog.getByRole('radio', { name: '원천 사실 고치기' }).click()
      await expect(dialog.getByRole('radio', { name: '4화' })).toBeVisible()

      const body = dialog.getByRole('group', { name: '값 교정 입력' })
      const submit = dialog.getByRole('button', { name: '원천 사실 교정 확인' })
      const cancel = dialog.getByRole('button', { name: '취소' })
      // 버튼 줄은 스크롤 영역 밖이다.
      await expect(
        body.getByRole('button', { name: '원천 사실 교정 확인' }),
      ).toHaveCount(0)
      expect(await isInsideDialog(dialog, submit)).toBe(true)

      // 사용자처럼 휠로 내린다 — 프로그램 스크롤은 잘린 영역도 끌어내려 버그를 가린다.
      const box = await body.boundingBox()
      await page.mouse.move((box?.x ?? 0) + 40, (box?.y ?? 0) + 40)
      await page.mouse.wheel(0, 2000)

      const reason = dialog.getByLabel('사유 (필수)')
      await expect.poll(() => isInsideDialog(dialog, reason)).toBe(true)
      expect(await isInsideDialog(dialog, submit)).toBe(true)
      expect(await isInsideDialog(dialog, cancel)).toBe(true)

      await reason.fill('원문 오기')
      await submit.click()
      const confirm = dialog.getByRole('button', { name: '확인하고 적재' })
      await expect(
        dialog.getByRole('group', { name: '적재 전 확인 내용' }),
      ).toBeVisible()
      expect(await isInsideDialog(dialog, confirm)).toBe(true)
    })
  })
}
