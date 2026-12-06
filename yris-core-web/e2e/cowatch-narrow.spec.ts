import { expect, test } from '@playwright/test'
import type { Locator, Page } from '@playwright/test'
import en from '../src/locales/en.json' with { type: 'json' }
import ko from '../src/locales/ko.json' with { type: 'json' }
import { MOCK_ROOM_R1_ID } from '../src/mocks/cowatch-rooms'

/**
 * 같이보기 좁은 폭(390) E2E — 줄바꿈 위치와 가로 넘침은 레이아웃을 계산해야 보인다.
 *
 * 한국어는 띄어쓰기에서만 줄을 바꾸고(낱말 가운데서 끊지 않는다), 그 규칙 때문에 화면이 옆으로
 * 넘치지 않아야 한다. 목 세션은 새로고침에 사라진다 — 가입 여정으로 로그인한 뒤 앱 안에서만 이동한다.
 */

test.beforeEach(async ({ page }) => {
  await page.addInitScript(() => {
    window.localStorage.setItem('yris.language', 'ko')
  })
})

type Messages = typeof ko

async function signUp(page: Page, messages: Messages = ko) {
  await page.goto('/?auth=consent_required')
  await page
    .getByLabel(new RegExp(`^${messages['profile.field.birthDateLabel']}`))
    .fill('2001-04-16')
  await page
    .getByRole('checkbox', { name: messages['auth.consent.item.privacy'] })
    .check()
  await page
    .getByRole('checkbox', { name: messages['auth.consent.item.terms'] })
    .check()
  await page
    .getByRole('button', { name: messages['auth.consent.submit'] })
    .click()
  await page
    .getByRole('button', { name: messages['funnel.intro.later'] })
    .click()
  await expect(page.getByRole('dialog')).toBeHidden()
}

/** 로그인한 채로 로비에 가서 방 만들기 모달을 연다. 좁은 폭 메뉴를 피해 넓은 폭에서 연 뒤 폭을 줄인다. */
async function openCreateModal(
  page: Page,
  messages: Messages,
  width: number,
): Promise<Locator> {
  await signUp(page, messages)
  await page
    .getByRole('link', { name: messages['nav.cowatch'] })
    .first()
    .click()
  await page
    .getByRole('button', { name: messages['cowatch.lobby.create'] })
    .first()
    .click()
  const dialog = page.getByRole('dialog')
  await expect(
    dialog.getByRole('heading', { name: messages['cowatch.create.title'] }),
  ).toBeVisible()
  await page.setViewportSize({ width, height: 844 })
  return dialog
}

/**
 * 범위 안 모든 글씨 노드에서 띄어쓰기가 아닌 자리의 줄바꿈을 모은다 — 낱말 가운데서 끊긴 곳이다.
 * 결과는 끊긴 자리 앞뒤 글자를 `/`로 이어 보여 준다(「비밀번/호를」).
 */
function midWordLineBreaks(locator: Locator): Promise<string[]> {
  return locator.evaluate((root) => {
    const found: string[] = []
    const walker = document.createTreeWalker(root, NodeFilter.SHOW_TEXT)
    const range = document.createRange()
    for (
      let node = walker.nextNode();
      node !== null;
      node = walker.nextNode()
    ) {
      const content = node.textContent ?? ''
      let lastTop: number | null = null
      for (let index = 0; index < content.length; index += 1) {
        range.setStart(node, index)
        range.setEnd(node, index + 1)
        const rect = range.getClientRects()[0]
        if (rect === undefined || rect.width === 0) continue
        if (
          lastTop !== null &&
          rect.top > lastTop + 1 &&
          !/\s/.test(content[index - 1] ?? '') &&
          !/\s/.test(content[index] ?? '')
        ) {
          found.push(`${content.slice(0, index)}/${content.slice(index)}`)
        }
        lastTop = rect.top
      }
    }
    return found
  })
}

/** 글씨가 줄을 바꾼 자리마다 바로 앞 글자를 모은다 — 낱말 단위면 모두 띄어쓰기다. */
function charsBeforeLineBreaks(locator: Locator): Promise<string[]> {
  return locator.evaluate((element) => {
    const text = element.firstChild
    if (text === null || text.nodeType !== Node.TEXT_NODE) {
      throw new Error('글씨 노드 하나짜리 요소가 아니다')
    }
    const content = text.textContent ?? ''
    const range = document.createRange()
    const before: string[] = []
    let lastTop: number | null = null
    for (let index = 0; index < content.length; index += 1) {
      range.setStart(text, index)
      range.setEnd(text, index + 1)
      const rect = range.getClientRects()[0]
      if (rect === undefined) continue
      if (lastTop !== null && rect.top > lastTop + 1) {
        before.push(content[index - 1] ?? '')
      }
      lastTop = rect.top
    }
    return before
  })
}

async function expectNoHorizontalOverflow(page: Page) {
  const widths = await page.evaluate(() => ({
    scroll: document.documentElement.scrollWidth,
    client: document.documentElement.clientWidth,
  }))
  expect(widths.scroll).toBeLessThanOrEqual(widths.client)
}

test('390 폭 방 만들기 모달의 방 종류 설명과 방장 종료 안내는 띄어쓰기에서만 줄을 바꾸고 화면이 옆으로 넘치지 않는다', async ({
  page,
}) => {
  await signUp(page)
  await page.getByRole('link', { name: ko['nav.cowatch'] }).first().click()
  await page
    .getByRole('button', { name: ko['cowatch.lobby.create'] })
    .first()
    .click()
  const dialog = page.getByRole('dialog')
  await expect(
    dialog.getByRole('heading', { name: ko['cowatch.create.title'] }),
  ).toBeVisible()
  await page.setViewportSize({ width: 390, height: 844 })

  for (const key of [
    'cowatch.create.visibility.publicHint',
    'cowatch.create.visibility.privateHint',
    'cowatch.create.hostEndNotice',
  ] as const) {
    const hint = dialog.getByText(ko[key], { exact: true })
    await expect(hint).toBeVisible()
    for (const char of await charsBeforeLineBreaks(hint)) {
      expect(char).toBe(' ')
    }
  }
  const dialogWidths = await dialog.evaluate((element) => ({
    scroll: element.scrollWidth,
    client: element.clientWidth,
  }))
  expect(dialogWidths.scroll).toBeLessThanOrEqual(dialogWidths.client)
  await expectNoHorizontalOverflow(page)
})

test('390 폭 로비와 메인 배너는 옆으로 넘치지 않는다', async ({ page }) => {
  await page.setViewportSize({ width: 390, height: 844 })
  await page.goto('/cowatch')
  await expect(page.getByRole('article').first()).toBeVisible()
  await expectNoHorizontalOverflow(page)

  await page.goto('/')
  await expect(
    page.getByRole('region', { name: ko['mainBanner.label'] }),
  ).toBeVisible()
  await expectNoHorizontalOverflow(page)
})

for (const [language, messages] of [
  ['ko', ko],
  ['en', en],
] as const) {
  for (const width of [320, 390]) {
    test(`${width} 폭 ${language} 방 만들기 모달은 어느 글씨도 낱말 가운데서 끊지 않고 옆으로 넘치지 않는다`, async ({
      page,
    }) => {
      await page.addInitScript((value) => {
        window.localStorage.setItem('yris.language', value)
      }, language)
      const dialog = await openCreateModal(page, messages, width)
      await expect(
        dialog.getByText(messages['cowatch.create.visibility.privateHint'], {
          exact: true,
        }),
      ).toBeVisible()

      expect(await midWordLineBreaks(dialog)).toEqual([])
      const fieldset = dialog.getByRole('group', {
        name: messages['cowatch.create.visibility.label'],
      })
      if (width === 390) {
        // 시안 폭에서는 두 카드가 한 줄에 나란히 있다 — 쌓기는 낱말이 들어가지 않는 폭에서만이다.
        const tops = await fieldset
          .locator('label')
          .evaluateAll((labels) =>
            labels.map((label) => label.getBoundingClientRect().top),
          )
        expect(tops).toHaveLength(2)
        expect(tops[0]).toBe(tops[1])
      }
      for (const element of [dialog, fieldset]) {
        const widths = await element.evaluate((node) => ({
          scroll: node.scrollWidth,
          client: node.clientWidth,
        }))
        expect(widths.scroll).toBeLessThanOrEqual(widths.client)
      }
      await expectNoHorizontalOverflow(page)
    })
  }
}

for (const [language, messages] of [
  ['ko', ko],
  ['en', en],
] as const) {
  for (const width of [320, 390]) {
    test(`${width} 폭 ${language} 공개방 모달은 어느 글씨도 낱말 가운데서 끊지 않고 옆으로 넘치지 않는다`, async ({
      page,
    }) => {
      await page.addInitScript((value) => {
        window.localStorage.setItem('yris.language', value)
      }, language)
      await signUp(page, messages)
      await page.setViewportSize({ width, height: 844 })
      // 주소창 이동은 목 세션을 잃는다 — 기록에 방 주소를 넣고 뒤로 가기처럼 라우터가 따라가게 한다.
      await page.evaluate((path) => {
        window.history.pushState({}, '', path)
        window.dispatchEvent(new PopStateEvent('popstate'))
      }, `/cowatch/rooms/${MOCK_ROOM_R1_ID}`)
      const dialog = page.getByRole('dialog')
      await expect(
        dialog.getByRole('heading', { name: '진격의 거인 2기 같이 봐요' }),
      ).toBeVisible()

      expect(await midWordLineBreaks(dialog)).toEqual([])
      const widths = await dialog.evaluate((node) => ({
        scroll: node.scrollWidth,
        client: node.clientWidth,
      }))
      expect(widths.scroll).toBeLessThanOrEqual(widths.client)
      await expectNoHorizontalOverflow(page)
    })
  }
}
