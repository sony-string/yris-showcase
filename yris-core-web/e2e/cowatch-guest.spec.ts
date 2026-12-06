import { expect, test } from '@playwright/test'
// Playwright는 스펙을 Node ESM으로 바로 실행한다 — JSON import에 import attribute가 필요하다.
import ko from '../src/locales/ko.json' with { type: 'json' }

/**
 * 같이보기 비회원 참여 E2E — 비회원으로 방에 들어가 채팅 화면까지, 비회원이 방을 만들다 로그인하고 돌아오면
 * 만들기 모달과 입력값이 되살아나는 여정.
 *
 * 확장을 쓸 수 없는 환경은 `navigator.userAgentData`를 없앤 번들 Chromium이다(사파리·파이어폭스와 같다). 비회원
 * 쿠키·토큰은 목 core가 흉내 낸다. 목 세션은 새로고침에 사라지지만 같은 탭 저장소(복귀 기록·만들기 입력값)는
 * 남는다 — 로그인 왕복은 OAuth 콜백 착지(`?auth=consent_required`)로 같은 탭을 옮겨 흉내 낸다.
 */

const R1_TITLE = '진격의 거인 2기 같이 봐요'

test.beforeEach(async ({ page }) => {
  await page.addInitScript(() => {
    window.localStorage.setItem('yris.language', 'ko')
    Object.defineProperty(Navigator.prototype, 'userAgentData', {
      configurable: true,
      get: () => undefined,
    })
  })
})

test('비회원이 로비 카드의 참여하기를 누르고 만 14세 이상인가요에 네라고 답하면 비회원으로 채팅 화면에 들어가 비회원 안내 띠가 보인다', async ({
  page,
}) => {
  await page.goto('/cowatch')
  await expect(
    page.getByRole('heading', { name: ko['cowatch.lobby.title'], exact: true }),
  ).toBeVisible()
  // 로비에 들어와도 로그인 창이 뜨지 않는다.
  await expect(page.getByRole('dialog')).toHaveCount(0)

  await page
    .getByRole('button', {
      name: ko['cowatch.room.joinLabel'].replace('{{title}}', R1_TITLE),
    })
    .click()
  const question = page.getByRole('dialog', {
    name: ko['cowatch.guest.age.title'],
  })
  await expect(question).toBeVisible()
  await expect(question.getByRole('checkbox')).toHaveCount(0)
  // 처음 포커스는 제목이다 — 어느 답도 미리 골라 두지 않는다. Tab은 위 버튼(네) → 아래 버튼(아니요) 순서다.
  await expect(
    question.getByRole('heading', { name: ko['cowatch.guest.age.title'] }),
  ).toBeFocused()
  await page.keyboard.press('Tab')
  await expect(
    question.getByRole('button', { name: ko['cowatch.guest.age.confirm'] }),
  ).toBeFocused()
  await page.keyboard.press('Tab')
  await expect(
    question.getByRole('button', { name: ko['cowatch.guest.age.under'] }),
  ).toBeFocused()
  await question
    .getByRole('button', { name: ko['cowatch.guest.age.confirm'] })
    .click()

  await expect(page).toHaveURL(/\/cowatch\/rooms\/r_[0-9a-f]{32}\/chat$/)
  await page
    .getByRole('dialog', { name: ko['cowatch.chat.syncNotice.title'] })
    .getByRole('button', { name: ko['cowatch.chat.syncNotice.ok'] })
    .click()
  await expect(page.getByText(ko['cowatch.guest.band.message'])).toBeVisible()
})

test('비회원이 채팅 화면 안내 카드의 로그인을 누르고 처음 가입하면 클릭 없이 같은 채팅 화면으로 돌아오고 프로필 안내는 뜨지 않는다', async ({
  page,
}) => {
  await page.goto('/cowatch')
  await page
    .getByRole('button', {
      name: ko['cowatch.room.joinLabel'].replace('{{title}}', R1_TITLE),
    })
    .click()
  await page
    .getByRole('dialog', { name: ko['cowatch.guest.age.title'] })
    .getByRole('button', { name: ko['cowatch.guest.age.confirm'] })
    .click()
  await expect(page).toHaveURL(/\/cowatch\/rooms\/r_[0-9a-f]{32}\/chat$/)
  const chatUrl = page.url()
  await page
    .getByRole('dialog', { name: ko['cowatch.chat.syncNotice.title'] })
    .getByRole('button', { name: ko['cowatch.chat.syncNotice.ok'] })
    .click()
  await page
    .getByRole('button', {
      name: ko['cowatch.guest.band.login'],
      exact: true,
    })
    .and(
      page.getByRole('button', {
        description: ko['cowatch.guest.band.message'],
      }),
    )
    .click()
  await expect(page.getByText(ko['auth.login.cowatch.title'])).toBeVisible()

  // Google에서 돌아온 신규 가입자 착지 — 같은 탭이라 복귀 기록과 자동 참여 표시가 남아 있다.
  await page.goto('/?auth=consent_required')
  await page.getByLabel(/^생년월일/).fill('2001-04-16')
  await page
    .getByRole('checkbox', { name: ko['auth.consent.item.privacy'] })
    .check()
  await page
    .getByRole('checkbox', { name: ko['auth.consent.item.terms'] })
    .check()
  await page.getByRole('button', { name: ko['auth.consent.submit'] }).click()

  await expect(page).toHaveURL(chatUrl)
  // 확장을 쓸 수 없는 브라우저의 채팅 화면 진입이라 영상 동기화 안내가 먼저 뜬다(회원으로 새로 들어왔다).
  await page
    .getByRole('dialog', { name: ko['cowatch.chat.syncNotice.title'] })
    .getByRole('button', { name: ko['cowatch.chat.syncNotice.ok'] })
    .click()
  await expect(
    page.getByRole('textbox', { name: ko['panel.chat.placeholder'] }),
  ).toBeVisible()
  await expect(page.getByText(ko['cowatch.guest.band.message'])).toHaveCount(0)
  await expect(
    page.getByRole('heading', { name: ko['funnel.intro.title'] }),
  ).toHaveCount(0)
})

test('비회원이 방 만들기 모달에서 방 만들기를 누르면 로그인 창이 뜨고, 로그인하고 돌아오면 모달과 입력값이 되살아나고 비밀번호만 비어 있다', async ({
  page,
}) => {
  await page.goto('/cowatch')
  await page
    .getByRole('button', { name: ko['cowatch.lobby.create'] })
    .first()
    .click()
  const dialog = page.getByRole('dialog', { name: ko['cowatch.create.title'] })
  await expect(dialog).toBeVisible()

  await dialog
    .getByRole('combobox', { name: ko['cowatch.create.anime.label'] })
    .click()
  await dialog
    .getByRole('textbox', { name: ko['cowatch.create.anime.placeholder'] })
    .fill('진격')
  await dialog.getByRole('option', { name: /^진격의 거인/ }).click()
  // 진격의 거인은 넷플릭스·TVING 링크가 함께 있어 OTT가 안 골라진 채다 — 「넷플릭스」 카드를 누른다.
  await dialog.getByRole('radio', { name: ko['cowatch.ott.NETFLIX'] }).click()
  await dialog
    .getByLabel(ko['cowatch.create.roomTitle.label'])
    .fill('3기 정주행')
  await dialog
    .getByRole('radio', {
      name: new RegExp(ko['cowatch.create.visibility.private']),
    })
    .check()
  await dialog.getByLabel(ko['cowatch.create.password.label']).fill('482913')
  await dialog
    .getByRole('button', { name: ko['cowatch.create.submit'] })
    .click()

  await expect(
    page.getByText(ko['auth.login.cowatchCreate.title']),
  ).toBeVisible()
  // 로그인 창을 닫아도 만들기 모달은 남는다.
  await page.keyboard.press('Escape')
  await expect(
    page.getByText(ko['auth.login.cowatchCreate.title']),
  ).toHaveCount(0)
  await expect(dialog).toBeVisible()
  await expect(
    dialog.getByLabel(ko['cowatch.create.roomTitle.label']),
  ).toHaveValue('3기 정주행')
  await dialog
    .getByRole('button', { name: ko['cowatch.create.submit'] })
    .click()
  await expect(
    page.getByText(ko['auth.login.cowatchCreate.title']),
  ).toBeVisible()

  // Google에서 돌아온 신규 가입자 착지 — 같은 탭이라 복귀 기록과 입력값이 남아 있다.
  await page.goto('/?auth=consent_required')
  await page.getByLabel(/^생년월일/).fill('2001-04-16')
  await page
    .getByRole('checkbox', { name: ko['auth.consent.item.privacy'] })
    .check()
  await page
    .getByRole('checkbox', { name: ko['auth.consent.item.terms'] })
    .check()
  await page.getByRole('button', { name: ko['auth.consent.submit'] }).click()

  // 가입이 끝나면 곧바로 돌아온다 — 프로필 안내는 같이보기를 떠날 때까지 미룬다.
  await expect(page).toHaveURL(/\/cowatch\?create=1$/)
  await expect(
    page.getByRole('heading', { name: ko['funnel.intro.title'] }),
  ).toHaveCount(0)
  const restored = page.getByRole('dialog', {
    name: ko['cowatch.create.title'],
  })
  await expect(restored).toBeVisible()
  await expect(
    restored.getByLabel(ko['cowatch.create.roomTitle.label']),
  ).toHaveValue('3기 정주행')
  await expect(
    restored.getByRole('combobox', { name: ko['cowatch.create.anime.label'] }),
  ).toContainText('진격의 거인')
  await expect(
    restored.getByLabel(ko['cowatch.create.password.label']),
  ).toHaveValue('')
})

test('비회원에게 시청자 목록의 남의 줄 메뉴 「차단」은 잠겨 있고, 올리면 안내가 뜨고 누르면 그 자리에 안내와 로그인이 펼쳐져 로그인 창으로 이어진다', async ({
  page,
}) => {
  await page.setViewportSize({ width: 1440, height: 900 })
  await page.goto('/cowatch')
  await page
    .getByRole('button', {
      name: ko['cowatch.room.joinLabel'].replace('{{title}}', R1_TITLE),
    })
    .click()
  await page
    .getByRole('dialog', { name: ko['cowatch.guest.age.title'] })
    .getByRole('button', { name: ko['cowatch.guest.age.confirm'] })
    .click()
  await page
    .getByRole('dialog', { name: ko['cowatch.chat.syncNotice.title'] })
    .getByRole('button', { name: ko['cowatch.chat.syncNotice.ok'] })
    .click()

  await page.getByRole('button', { name: ko['panel.room.menu'] }).click()
  await page.getByRole('button', { name: /시청자 목록/ }).click()
  const viewers = page.getByRole('dialog', {
    name: ko['panel.chat.viewers.title'],
  })
  await viewers.getByRole('button', { name: /민우#.* 메뉴/ }).click()
  const locked = page.getByRole('menuitem', {
    name: ko['panel.chat.block.menu'],
  })

  await locked.hover()
  await expect(
    page
      .getByRole('tooltip')
      .filter({ hasText: ko['panel.chat.block.locked'] }),
  ).toBeVisible()

  await locked.click()
  const login = page
    .getByRole('menu')
    .getByRole('group', { name: ko['panel.chat.block.locked'] })
    .getByRole('menuitem', { name: ko['panel.guest.login'] })
  await expect(login).toBeVisible()
  await expect(login).toBeFocused()
  await login.click()

  await expect(page.getByText(ko['auth.login.cowatch.title'])).toBeVisible()
  await expect(
    page.getByRole('dialog', { name: ko['panel.chat.block.title'] }),
  ).toHaveCount(0)
  // 로그인하면 지금 채팅 화면으로 돌아온다.
  const loginReturn = await page.evaluate(() =>
    window.sessionStorage.getItem('yris.loginReturn'),
  )
  expect(JSON.parse(loginReturn ?? '{}').to).toMatch(
    /^\/cowatch\/rooms\/r_[0-9a-f]{32}\/chat$/,
  )
})
