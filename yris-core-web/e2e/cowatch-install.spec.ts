import { expect, test } from '@playwright/test'
import type { Locator, Page } from '@playwright/test'
// Playwright는 스펙을 Node ESM으로 바로 실행한다 — JSON import에 import attribute가 필요하다.
import ko from '../src/locales/ko.json' with { type: 'json' }

/**
 * 확장 설치 안내 E2E — 설치 뒤 복귀, 업데이트 뒤 복귀, 만들던 방 복귀(SPEC-FDH-234-web-install §4
 * 케이스 84~86).
 *
 * 확장은 `page.addInitScript`로 심은 가짜다. 확인(ping)의 답은 페이지 전역 `__cowatchPing`이 정한다
 * — `'silent'`면 답하지 않고(설치 안 됨), 숫자면 그 규약 번호로 답한다. 테스트가 이 값을 바꿔 설치·업데이트를
 * 흉내 낸다. 업데이트 요청에는 「새 버전을 받음」으로 답하고 규약을 지금 확장 규약(4, 쿠팡플레이까지 앎)으로
 * 올린다. 웹 규약 3은 확장 1을 업데이트 대상으로 보므로 설치된 확장은 4로 답한다. 넘김(open-room)은 페이지
 * 전역 배열에 적는다. 번들 Chromium에는 「Google Chrome」 브랜드가 없어 지원 브라우저 판별 정보도 심는다.
 *
 * 목 세션은 새로고침에 사라진다 — 가입 여정으로 로그인한 뒤 앱 안에서만 이동한다.
 */

declare global {
  interface Window {
    __cowatchPing?: 'silent' | number
    __cowatchSent?: { type?: string; roomId?: string; ottUrl?: string | null }[]
  }
}

async function installFakeExtension(page: Page, ping: 'silent' | number) {
  await page.addInitScript((initialPing) => {
    window.localStorage.setItem('yris.language', 'ko')
    window.__cowatchSent = []
    window.__cowatchPing = initialPing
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
          window.__cowatchSent?.push(message)
          if (message.type === 'ping') {
            const current = window.__cowatchPing
            if (current === 'silent' || current === undefined) return
            setTimeout(
              () => callback?.({ installed: true, protocolVersion: current }),
              20,
            )
            return
          }
          if (message.type === 'request-update') {
            setTimeout(() => {
              callback?.({ status: 'update_available' })
              // 새 버전을 받아 다시 켜진 확장 — 다음 확인부터 지금 규약으로 답한다.
              window.__cowatchPing = 4
            }, 20)
            return
          }
          callback?.(undefined)
        },
      },
    }
  }, ping)
}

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

function title(page: Page, key: keyof typeof ko) {
  return page.getByRole('heading', { level: 1, name: ko[key] })
}

const R1_JOIN = '진격의 거인 2기 같이 봐요 참여하기'

// #84
test('확장 없이 참여하기를 누르면 설치 안내이고, 설치되면 설치 확인을 거쳐 이 방으로 입장이 넘김 한 건을 남긴다', async ({
  page,
}) => {
  await installFakeExtension(page, 'silent')
  await goToLobby(page)

  await page.getByRole('button', { name: R1_JOIN }).click()

  await expect(title(page, 'cowatch.install.missing.title')).toBeVisible()
  await expect(page).toHaveURL(
    /\/cowatch\/install\?room=r_[0-9a-f]{32}&reason=missing$/,
  )
  await expect(
    page.getByRole('heading', { level: 2, name: '진격의 거인 2기 같이 봐요' }),
  ).toBeVisible()

  await page.evaluate(() => {
    window.__cowatchPing = 4
  })

  await expect(title(page, 'cowatch.install.confirmed.title')).toBeVisible()
  await page
    .getByRole('button', { name: ko['cowatch.install.confirmed.join'] })
    .click()

  await expect(page.getByText(ko['cowatch.handoff.done_NETFLIX'])).toBeVisible()
  expect(await openRoomMessages(page)).toHaveLength(1)
})

// #85
test('확장이 뒤처져 업데이트 필요에서 지금 업데이트를 누르면 새로고침 없이 설치 확인이 된다', async ({
  page,
}) => {
  await installFakeExtension(page, -1)
  await goToLobby(page)

  await page.getByRole('button', { name: R1_JOIN }).click()

  await expect(title(page, 'cowatch.install.update.title')).toBeVisible()
  await page
    .getByRole('button', { name: ko['cowatch.install.update.now'] })
    .click()

  await expect(title(page, 'cowatch.install.confirmed.title')).toBeVisible()
})

// #86
test('확장 없이 방 만들기를 누르면 만들던 방 설치 안내이고, 설치 뒤 만들기 이어 하기가 입력값 그대로인 만들기 모달을 연다', async ({
  page,
}) => {
  await installFakeExtension(page, 'silent')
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
  await page.getByRole('option', { name: '4화', exact: true }).click()
  await dialog
    .getByLabel(ko['cowatch.create.roomTitle.label'])
    .fill('3기 정주행')

  await dialog
    .getByRole('button', { name: ko['cowatch.create.submit'] })
    .click()

  await expect(title(page, 'cowatch.install.missing.title')).toBeVisible()
  // 「만들던 방으로 이어서 가요.」 안내 문장과 겹치지 않게 카드 이름표만 잡는다.
  await expect(
    page.getByText(ko['cowatch.handoffTarget.creating'], { exact: true }),
  ).toBeVisible()
  await expect(page.getByText('3기 정주행')).toBeVisible()
  await expect(page.getByText('시즌 2 · 1~4화')).toBeVisible()

  await page.evaluate(() => {
    window.__cowatchPing = 4
  })
  await page
    .getByRole('link', { name: ko['cowatch.install.confirmed.resumeCreate'] })
    .click()

  const reopened = page.getByRole('dialog')
  await expect(
    reopened.getByRole('heading', { name: ko['cowatch.create.title'] }),
  ).toBeVisible()
  await expect(
    reopened.getByLabel(ko['cowatch.create.roomTitle.label']),
  ).toHaveValue('3기 정주행')
})

test('설치 안내는 버튼 줄 → 16px → 또는 → 12px → 채팅방만 이용하기 → 6px → 설명 → 20px → 크롬 최적화 안내이고, 다시 확인 결과가 생기면 버튼 줄 바로 아래에 들어온다', async ({
  page,
}) => {
  await installFakeExtension(page, 'silent')
  await page.goto(
    '/cowatch/install?room=r_00000000000070008000000000000101&reason=missing',
  )
  await expect(title(page, 'cowatch.install.missing.title')).toBeVisible()
  const recheck = page.getByRole('button', {
    name: ko['cowatch.install.missing.recheck'],
  })
  const or = page.getByText(ko['cowatch.install.chatOnly.or'], {
    exact: true,
  })
  const chatOnly = page.getByRole('button', {
    name: ko['cowatch.install.chatOnly.button'],
  })
  const description = page.getByText(ko['cowatch.install.chatOnly.description'])
  const footnote = page.getByText(ko['cowatch.install.missing.footnote'])

  await expectGap(recheck, or, 16)
  await expectGap(or, chatOnly, 12)
  await expectGap(chatOnly, description, 6)
  await expectGap(description, footnote, 20)

  await recheck.click()
  const notice = page.getByText(ko['cowatch.install.notFound'])
  await expect(notice).toBeVisible()

  await expectGap(recheck, notice, 16)
  await expectGap(notice, or, 12)
})

/** 두 요소 사이 세로 간격이 기대값 ±1px이다. */
async function expectGap(upper: Locator, lower: Locator, expected: number) {
  const gap = await verticalGap(upper, lower)
  expect(gap).toBeGreaterThanOrEqual(expected - 1)
  expect(gap).toBeLessThanOrEqual(expected + 1)
}

/** 위 요소의 아래 끝에서 아래 요소의 위 끝까지(px). */
async function verticalGap(upper: Locator, lower: Locator): Promise<number> {
  const top = await upper.boundingBox()
  const bottom = await lower.boundingBox()
  if (top === null || bottom === null) throw new Error('보이지 않는 요소')
  return Math.round(bottom.y - (top.y + top.height))
}

test('비회원이 비회원을 모르는 규약 1 예전 확장이면 업데이트 안내와 채팅방만 이용하기가 보이고, 확장이 규약 2가 되면 설치 확인이 된다', async ({
  page,
}) => {
  await installFakeExtension(page, 1)
  await page.goto(
    '/cowatch/install?room=r_00000000000070008000000000000101&reason=missing',
  )

  await expect(title(page, 'cowatch.install.update.title')).toBeVisible()
  await expect(
    page.getByRole('button', { name: ko['cowatch.install.chatOnly.button'] }),
  ).toBeVisible()

  await page.evaluate(() => {
    window.__cowatchPing = 2
  })

  await expect(title(page, 'cowatch.install.confirmed.title')).toBeVisible()
})
