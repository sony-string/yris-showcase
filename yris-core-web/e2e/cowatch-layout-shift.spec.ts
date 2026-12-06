import { expect, test } from '@playwright/test'
import type { Page } from '@playwright/test'
import ko from '../src/locales/ko.json' with { type: 'json' }

/**
 * 같이보기 레이아웃 흔들림 E2E — 요소의 위치·폭은 레이아웃을 계산해야 보인다.
 *
 * 로비 검색에 글자를 쳐도 입력칸 폭이 그대로이고, 좁은 폭의 정렬 목록이 트리거 왼쪽 끝에서 열려 화면
 * 안에 있으며, 완료 모달의 링크 복사 안내가 떠도 모달이 움직이지 않는다.
 */

test.beforeEach(async ({ page }) => {
  await page.addInitScript(() => {
    window.localStorage.setItem('yris.language', 'ko')
    // 편성표 안내 말풍선(#180)은 닫기 전까지 정렬 트리거 위에 떠 누름을 가로챈다 — 이 파일은 배치만 보므로 닫아 둔다.
    window.localStorage.setItem('yris.scheduleCoachmark', 'done')
    Object.defineProperty(Navigator.prototype, 'userAgentData', {
      configurable: true,
      get: () => ({
        brands: [
          { brand: 'Chromium', version: '130' },
          { brand: 'Google Chrome', version: '130' },
        ],
        mobile: false,
      }),
    })
    const target = window as unknown as { chrome?: Record<string, unknown> }
    target.chrome = {
      ...target.chrome,
      runtime: {
        sendMessage: (
          _extensionId: string,
          message: { type?: string },
          callback?: (response: unknown) => void,
        ) => {
          if (message.type === 'ping') {
            setTimeout(
              () => callback?.({ installed: true, protocolVersion: 4 }),
              20,
            )
            return
          }
          callback?.(undefined)
        },
      },
    }
  })
})

async function signUp(page: Page) {
  await page.goto('/?auth=consent_required')
  await page.getByLabel(/^생년월일/).fill('2001-04-16')
  await page
    .getByRole('checkbox', { name: ko['auth.consent.item.privacy'] })
    .check()
  await page
    .getByRole('checkbox', { name: ko['auth.consent.item.terms'] })
    .check()
  await page.getByRole('button', { name: ko['auth.consent.submit'] }).click()
  await page.getByRole('button', { name: ko['funnel.intro.later'] }).click()
  await expect(page.getByRole('dialog')).toBeHidden()
}

for (const width of [390, 1440]) {
  test(`${width} 폭 로비 검색에 글자를 치면 지우기 버튼이 입력칸 안에 생기고 입력칸 폭은 그대로다`, async ({
    page,
  }) => {
    await page.setViewportSize({ width, height: 900 })
    await page.goto('/cowatch')
    await expect(page.getByRole('article').first()).toBeVisible()
    const input = page.getByRole('textbox', {
      name: ko['cowatch.lobby.search.label'],
    })
    // 입력칸의 테두리 상자 — 입력 요소를 감싼 Astryx 입력 틀이다.
    const box = input.locator('xpath=..')
    const before = await box.boundingBox()

    await input.fill('진격')
    const clear = page.getByRole('button', {
      name: ko['cowatch.lobby.search.clear'],
    })
    await expect(clear).toBeVisible()
    const after = await box.boundingBox()
    const clearBox = await clear.boundingBox()
    const inputBox = await input.boundingBox()

    expect(after?.width).toBe(before?.width)
    expect(after?.x).toBe(before?.x)
    if (after === null || clearBox === null || inputBox === null) {
      throw new Error('상자를 재지 못했다')
    }
    // 지우기 버튼은 입력칸 테두리 안 오른쪽에 있고, 글자 영역과 겹치지 않는다.
    expect(clearBox.x).toBeGreaterThanOrEqual(after.x)
    expect(clearBox.x + clearBox.width).toBeLessThanOrEqual(
      after.x + after.width,
    )
    expect(clearBox.y).toBeGreaterThanOrEqual(after.y)
    expect(clearBox.y + clearBox.height).toBeLessThanOrEqual(
      after.y + after.height,
    )
    expect(inputBox.x + inputBox.width).toBeLessThanOrEqual(clearBox.x)
  })
}

test('390 폭 정렬 목록은 트리거 왼쪽 끝에서 열리고 화면 안에 있다', async ({
  page,
}) => {
  await page.setViewportSize({ width: 390, height: 844 })
  await page.goto('/cowatch')
  await expect(page.getByRole('article').first()).toBeVisible()
  const trigger = page.getByRole('button', {
    name: new RegExp(`^${ko['cowatch.lobby.sort.label']}`),
  })
  await trigger.click()
  const list = page.getByRole('listbox', {
    name: ko['cowatch.lobby.sort.label'],
  })
  await expect(list).toBeVisible()
  const triggerBox = await trigger.boundingBox()
  // 목록 상자는 listbox를 감싼 패널이다.
  const panelBox = await list.locator('xpath=..').boundingBox()
  if (triggerBox === null || panelBox === null) {
    throw new Error('상자를 재지 못했다')
  }
  expect(Math.round(panelBox.x)).toBe(Math.round(triggerBox.x))
  expect(panelBox.x + panelBox.width).toBeLessThanOrEqual(390)
})

test('1440 폭 정렬 목록은 줄 오른쪽 끝의 트리거와 오른쪽 끝을 맞춘다', async ({
  page,
}) => {
  await page.setViewportSize({ width: 1440, height: 900 })
  await page.goto('/cowatch')
  await expect(page.getByRole('article').first()).toBeVisible()
  const trigger = page.getByRole('button', {
    name: new RegExp(`^${ko['cowatch.lobby.sort.label']}`),
  })
  await trigger.click()
  const list = page.getByRole('listbox', {
    name: ko['cowatch.lobby.sort.label'],
  })
  await expect(list).toBeVisible()
  const triggerBox = await trigger.boundingBox()
  const panelBox = await list.locator('xpath=..').boundingBox()
  if (triggerBox === null || panelBox === null) {
    throw new Error('상자를 재지 못했다')
  }
  expect(Math.round(panelBox.x + panelBox.width)).toBe(
    Math.round(triggerBox.x + triggerBox.width),
  )
})

test('완료 모달에서 링크 복사 안내가 떠도 모달이 움직이지 않는다', async ({
  page,
  context,
}) => {
  await context.grantPermissions(['clipboard-read', 'clipboard-write'])
  await signUp(page)
  await page.getByRole('link', { name: ko['nav.cowatch'] }).first().click()
  await page
    .getByRole('button', { name: ko['cowatch.lobby.create'] })
    .first()
    .click()
  const dialog = page.getByRole('dialog')
  await dialog
    .getByRole('combobox', { name: ko['cowatch.create.anime.label'] })
    .click()
  await dialog
    .getByRole('textbox', { name: ko['cowatch.create.anime.placeholder'] })
    .fill('진격')
  await dialog.getByRole('option', { name: /^진격의 거인/ }).click()
  // 진격의 거인은 넷플릭스·TVING 링크가 함께 있어 OTT가 안 골라진 채다 — 「넷플릭스」 카드를 누른다.
  await dialog.getByRole('radio', { name: ko['cowatch.ott.NETFLIX'] }).click()
  const start = dialog.getByRole('combobox', {
    name: ko['cowatch.create.range.startEpisode'],
  })
  await expect(start).toBeEnabled()
  await start.click()
  await page.getByRole('option', { name: '1화', exact: true }).click()
  await dialog
    .getByRole('combobox', { name: ko['cowatch.create.range.endEpisode'] })
    .click()
  await page.getByRole('option', { name: '12화', exact: true }).click()
  await dialog
    .getByLabel(ko['cowatch.create.roomTitle.label'])
    .fill('3기 정주행')
  await dialog
    .getByRole('button', { name: ko['cowatch.create.submit'] })
    .click()
  await expect(
    dialog.getByRole('heading', { name: ko['cowatch.create.done.title'] }),
  ).toBeVisible()

  const before = await dialog.boundingBox()
  await dialog
    .getByRole('button', { name: ko['cowatch.create.done.copy'] })
    .click()
  await expect(dialog.getByText(ko['cowatch.create.done.copied'])).toBeVisible()
  const after = await dialog.boundingBox()

  expect(after?.y).toBe(before?.y)
  expect(after?.height).toBe(before?.height)
})
