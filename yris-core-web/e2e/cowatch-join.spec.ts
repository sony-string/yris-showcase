import { expect, test } from '@playwright/test'
import type { Page } from '@playwright/test'
// Playwright는 스펙을 Node ESM으로 바로 실행한다 — JSON import에 import attribute가 필요하다.
import ko from '../src/locales/ko.json' with { type: 'json' }

/**
 * 같이보기 참여·방 만들기 E2E — 공개방 참여, 방 만들기부터 입장까지, 비번방 비밀번호 재입력.
 *
 * 확장은 `page.addInitScript`로 심은 가짜다: 확인(ping)에 규약 버전 3(TVING을 앎)으로 답하고 넘김(open-room)을
 * 페이지 전역 배열에 적는다. 번들 Chromium에는 「Google Chrome」 브랜드가 없어 지원 브라우저 판별 정보도 함께
 * 심는다. 사용자 활성화는 브라우저 그대로다 — 클릭 뒤 입장 응답을 기다린 다음에도 넘김이 되는지는
 * 실제 브라우저에서만 볼 수 있다. 목 dev의 가짜 확장은 런타임이 이미 있으면 물러난다.
 *
 * 목 세션은 새로고침에 사라진다 — 가입 여정으로 로그인한 뒤 앱 안에서만 이동한다.
 */

declare global {
  interface Window {
    __cowatchSent?: { type?: string; roomId?: string; ottUrl?: string | null }[]
  }
}

test.beforeEach(async ({ page }) => {
  await page.addInitScript(() => {
    window.localStorage.setItem('yris.language', 'ko')
    window.__cowatchSent = []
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
          message: { type?: string; roomId?: string; ottUrl?: string | null },
          callback?: (response: unknown) => void,
        ) => {
          if (message.type === 'ping') {
            setTimeout(
              () => callback?.({ installed: true, protocolVersion: 3 }),
              20,
            )
            return
          }
          window.__cowatchSent?.push(message)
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

/** 로그인한 채 헤더 링크로 로비에 들어간다(주소창 이동은 목 세션을 잃는다). */
async function goToLobby(page: Page) {
  await signUp(page)
  await page.getByRole('link', { name: ko['nav.cowatch'] }).first().click()
  await expect(
    page.getByRole('heading', { name: ko['cowatch.lobby.title'], exact: true }),
  ).toBeVisible()
  await expect(page.getByRole('article').first()).toBeVisible()
}

function openRoomMessages(page: Page) {
  return page.evaluate(() =>
    (window.__cowatchSent ?? []).filter((m) => m.type === 'open-room'),
  )
}

test('로그인 뒤 로비 공개방 카드의 참여하기를 누르면 넘김 기록이 한 건 남고 인계 완료를 보인다', async ({
  page,
}) => {
  await goToLobby(page)

  await page
    .getByRole('button', { name: '진격의 거인 2기 같이 봐요 참여하기' })
    .click()

  await expect(page.getByText(ko['cowatch.handoff.done_NETFLIX'])).toBeVisible()
  await expect(page).toHaveURL(/\/cowatch\/rooms\/r_[0-9a-f]{32}/)
  expect(await openRoomMessages(page)).toHaveLength(1)
})

test('작품·범위·제목을 넣어 방을 만들고 방 입장하기로 인계 완료를 본 뒤 닫으면 만들기 모달 없는 로비다', async ({
  page,
}) => {
  await goToLobby(page)
  await page
    .getByRole('button', { name: ko['cowatch.lobby.create'] })
    .first()
    .click()
  const dialog = page.getByRole('dialog')
  await expect(
    dialog.getByRole('heading', { name: ko['cowatch.create.title'] }),
  ).toBeVisible()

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
  await dialog
    .getByRole('button', { name: ko['cowatch.create.done.enter'] })
    .click()

  await expect(page.getByText(ko['cowatch.handoff.done_NETFLIX'])).toBeVisible()
  await expect(page).toHaveURL(/\/cowatch\/rooms\/r_[0-9a-f]{32}$/)
  expect(await openRoomMessages(page)).toHaveLength(1)

  await page
    .getByRole('dialog')
    .getByRole('button', { name: ko['cowatch.roomModal.toList'] })
    .click()

  await expect(page).toHaveURL(/\/cowatch$/)
  await expect(page.getByRole('dialog')).toBeHidden()
})

test('비번방 모달에 틀린 비밀번호를 넣으면 틀림 안내이고, 맞는 비밀번호로 다시 넣으면 인계 완료다', async ({
  page,
}) => {
  await goToLobby(page)
  // R2 카드 — 비번방이라 입장하지 않고 방 주소 모달이 비밀번호를 묻는다.
  await page.getByRole('button', { name: '예시 작품 비번방 참여하기' }).click()
  await expect(page).toHaveURL(/\/cowatch\/rooms\/r_[0-9a-f]{32}$/)
  const password = page.getByLabel(ko['cowatch.join.password'])
  await expect(password).toBeVisible()

  await password.fill('abc123')
  await page
    .getByRole('dialog')
    .getByRole('button', { name: ko['cowatch.room.join'] })
    .click()
  await expect(page.getByText(ko['cowatch.join.wrong'])).toBeVisible()
  await expect(password).toBeFocused()

  await password.fill('482913')
  await page
    .getByRole('dialog')
    .getByRole('button', { name: ko['cowatch.room.join'] })
    .click()

  await expect(page.getByText(ko['cowatch.handoff.done_NETFLIX'])).toBeVisible()
  expect(await openRoomMessages(page)).toHaveLength(1)
})

// SPEC-FDH-409-web §4 케이스 62
test('진격의 거인을 TVING 카드로 1화~12화 「TVING 정주행」 방을 만들면 완료 요약 끝이 「· TVING」이고, 로비에서 검색하면 그 카드에 「TVING」 배지가 있다', async ({
  page,
}) => {
  await goToLobby(page)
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

  await dialog.getByRole('radio', { name: ko['cowatch.ott.TVING'] }).click()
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
    .fill('TVING 정주행')
  await dialog
    .getByRole('button', { name: ko['cowatch.create.submit'] })
    .click()

  await expect(
    dialog.getByRole('heading', { name: ko['cowatch.create.done.title'] }),
  ).toBeVisible()
  await expect(dialog.getByText(/ · TVING$/)).toBeVisible()
  await dialog
    .getByRole('button', { name: ko['cowatch.create.done.toList'] })
    .click()
  await expect(page.getByRole('dialog')).toBeHidden()

  await page
    .getByRole('textbox', { name: ko['cowatch.lobby.search.label'] })
    .fill('TVING 정주행')
  const card = page
    .getByRole('article')
    .filter({ has: page.getByRole('heading', { name: 'TVING 정주행' }) })
  await expect(card).toHaveCount(1)
  await expect(card.getByText('TVING', { exact: true })).toBeVisible()
})
