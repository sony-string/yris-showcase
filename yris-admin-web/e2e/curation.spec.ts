import { expect, test } from '@playwright/test'
import type { Page } from '@playwright/test'

/**
 * 큐레이션 설정 핵심 여정 (SPEC 케이스 31) + 드래그·미리보기 조작.
 *
 * 드래그와 가로 슬라이드는 브라우저에서만 사실대로 돈다 — 규칙 자체는 순수 함수 유닛이
 * 덮고, 여기서는 "손으로 하면 그 규칙이 실제로 밟힌다"만 본다.
 *
 * 게시 구성 행은 어디를 잡아도 끌리고(입력칸이 없어 글자 선택과 다툴 일이 없다), 작품 행은
 * 추천 이유 칸을 안고 있어 손잡이에서만 끌린다.
 */

/**
 * 세션 가드를 지나 큐레이션 화면에 들어간다 — 전 라우트가 인증 뒤에 있어 여정이 로그인에서
 * 시작한다. 목 세션은 MSW 워커 메모리에 있어 전체 리로드(goto)가 세션을 지우므로, 로그인
 * 뒤에는 클라이언트 라우팅(사이드바 링크)으로만 이동한다. 계정은 목 인증 대역과 같다.
 */
async function openCurationPage(page: Page) {
  await page.goto('/login')
  await page.getByLabel('아이디').fill('admin-example')
  await page.getByLabel('비밀번호').fill('yris-admin')
  await page.getByRole('button', { name: '로그인' }).click()
  await page.waitForURL((url) => !url.pathname.startsWith('/login'))
  await page.getByRole('link', { name: '메인화면 큐레이션 설정' }).click()
  await page.waitForURL(/\/curation$/)
}

test('진입해서 섹션을 고쳐 저장하고, 구성을 조립해 반영한 뒤 이력에서 확인한다', async ({
  page,
}) => {
  await openCurationPage(page)

  await expect(
    page.getByRole('heading', { level: 1, name: '메인화면 큐레이션 설정' }),
  ).toBeVisible()

  await page.getByRole('button', { name: '이번 주 신작 픽 편집' }).click()
  const titleKo = page.getByRole('textbox', { name: '제목(한국어)' })
  await expect(titleKo).toHaveValue('이번 주 신작 픽')
  await titleKo.fill('이번 주 신작 픽 개정')
  await page
    .getByRole('region', { name: '섹션 편집기' })
    .getByRole('button', { name: '저장' })
    .click()
  await expect(
    page
      .getByRole('region', { name: '섹션 편집기' })
      .getByText('저장된 상태입니다'),
  ).toBeVisible()

  // 보관 섹션을 게시 구성으로 올린다 — 반영 전까지는 보류로만 쌓인다.
  await page.getByRole('button', { name: '여름 명작선 순서 이동' }).focus()
  await page.keyboard.press('ArrowUp')
  await expect(page.getByRole('group', { name: '보류 변경' })).toContainText(
    '1',
  )

  await page.getByRole('button', { name: /게시 구성 반영/ }).click()

  await expect(page.getByRole('group', { name: '보류 변경' })).toContainText(
    '0',
  )
  await expect(page.getByRole('group', { name: '게시 중' })).toContainText('3')
  await expect(
    page
      .getByRole('region', { name: '게시 이력' })
      .getByText('3개 섹션')
      .first(),
  ).toBeVisible()
  await expect(page.getByText(/마지막 반영 · 김민우/)).toBeVisible()
})

test('행 본문을 잡아 게시 ↔ 보관을 전환하고 작품 행 순서를 바꾼다', async ({
  page,
}) => {
  await page.setViewportSize({ width: 1440, height: 1000 })
  await openCurationPage(page)
  await expect(
    page.getByRole('heading', { level: 1, name: '메인화면 큐레이션 설정' }),
  ).toBeVisible()

  const publishedZone = page.getByRole('list', { name: '게시 구성 순서' })
  const archivedZone = page.getByRole('list', { name: '보관 큐레이션' })

  // 끄는 행과 놓는 구역을 먼저 한 화면에 올린다 — 누른 뒤에 페이지가 스크롤되면
  // 브라우저가 누른 지점의 다른 것을 끌기 시작한다.
  const archivedRow = archivedZone
    .getByRole('listitem')
    .filter({ hasText: '여름 명작선' })
  await archivedRow.scrollIntoViewIfNeeded()
  await publishedZone.scrollIntoViewIfNeeded()
  await archivedRow.dragTo(publishedZone)
  await expect(
    publishedZone.getByRole('listitem').filter({ hasText: '여름 명작선' }),
  ).toContainText('포함 전환')

  // 끌었으면 손을 떼며 따라오는 클릭으로 편집기가 열리지 않는다.
  await expect(
    page.getByText('섹션을 선택하면 여기서 편집합니다'),
  ).toBeVisible()

  // 되돌아가는 쪽은 손잡이로 끈다 — 행이 받는 끌기가 손잡이에서도 시작된다.
  const publishedHandle = publishedZone.getByRole('button', {
    name: '이번 주 신작 픽 순서 이동',
  })
  await publishedHandle.scrollIntoViewIfNeeded()
  await archivedZone.scrollIntoViewIfNeeded()
  await publishedHandle.dragTo(archivedZone)
  await expect(
    archivedZone.getByRole('listitem').filter({ hasText: '이번 주 신작 픽' }),
  ).toContainText('보관 전환')

  await page.getByRole('button', { name: '가을 신작 미리보기 편집' }).click()
  const itemList = page.getByRole('list', { name: '작품 구성 목록' })
  await expect(itemList.getByRole('listitem').first()).toContainText('하이큐!!')

  // 끌 손잡이와 놓을 행을 먼저 한 화면에 올린다.
  const itemHandle = itemList.getByRole('button', {
    name: '주술회전 순서 이동',
  })
  await itemHandle.scrollIntoViewIfNeeded()
  await itemList.getByRole('listitem').first().scrollIntoViewIfNeeded()
  await itemHandle.dragTo(itemList.getByRole('listitem').first())

  await expect(itemList.getByRole('listitem').first()).toContainText('주술회전')
})

test('끌 때 커서를 따라오는 그림은 그 행 한 줄 크기다', async ({ page }) => {
  await page.setViewportSize({ width: 1440, height: 1000 })
  await openCurationPage(page)

  const row = page
    .getByRole('list', { name: '게시 구성 순서' })
    .getByRole('listitem')
    .first()
  await expect(row).toContainText('이번 주 신작 픽')
  const box = await row.boundingBox()
  if (!box) throw new Error('행의 자리를 잡지 못했다')

  await page.mouse.move(box.x + 40, box.y + box.height / 2)
  await page.mouse.down()
  await page.mouse.move(box.x + 90, box.y + box.height / 2 + 30, { steps: 10 })

  const ghost = await page.evaluate(() => {
    const node = document.querySelector('[data-row-drag-ghost]')
    if (!node) return null
    const rect = node.getBoundingClientRect()
    return { width: rect.width, height: rect.height }
  })
  await page.mouse.up()

  if (!ghost) throw new Error('끌기 그림을 세우지 못했다')
  expect(Math.abs(ghost.width - box.width)).toBeLessThan(2)
  expect(Math.abs(ghost.height - box.height)).toBeLessThan(2)
  // 화면 전체를 찍은 그림이 매달리던 자리다 — 폭이 패널을 넘으면 그때로 돌아간 것이다.
  expect(ghost.width).toBeLessThan(500)
  await expect(page.locator('[data-row-drag-ghost]')).toHaveCount(0)
})

test('선택 섹션 미리보기가 저장 전 편집을 그리고, 넘치는 줄은 화살표로 민다', async ({
  page,
}) => {
  await page.setViewportSize({ width: 1440, height: 1000 })
  await openCurationPage(page)

  await page.getByRole('button', { name: '가을 신작 미리보기 편집' }).click()
  const preview = page.getByRole('region', { name: '메인 미리보기' })
  await preview.getByRole('button', { name: '선택 섹션' }).click()

  const rail = preview.getByRole('region', {
    name: '가을 신작 미리보기 카드 줄',
  })
  const cardOrder = async () => {
    const text = await rail.innerText()
    return { top: text.indexOf('하이큐!!'), moved: text.indexOf('주술회전') }
  }
  const before = await cardOrder()
  expect(before.top).toBeLessThan(before.moved)

  // 저장하지 않은 순서 변경이 곧바로 카드 줄에 실린다.
  const itemList = page.getByRole('list', { name: '작품 구성 목록' })
  await itemList.getByRole('button', { name: '주술회전 순서 이동' }).focus()
  await page.keyboard.press('ArrowUp')
  await page.keyboard.press('ArrowUp')
  await expect
    .poll(async () => {
      const after = await cardOrder()
      return after.moved < after.top
    })
    .toBe(true)

  // 세 칸까지는 한 화면에 들어간다 — 밀 곳이 없으면 화살표도 없다.
  const slideForward = preview.getByRole('button', {
    name: '가을 신작 미리보기 다음 카드',
  })
  await expect(slideForward).toHaveCount(0)

  await page.getByRole('textbox', { name: '작품 검색' }).fill('코난')
  await page.getByRole('button', { name: '명탐정 코난 추가' }).click()
  await expect(rail).toContainText('명탐정 코난')

  await expect(slideForward).toHaveCount(1)
  await slideForward.click()
  await expect(
    preview.getByRole('button', { name: '가을 신작 미리보기 이전 카드' }),
  ).toHaveCount(1)
})
