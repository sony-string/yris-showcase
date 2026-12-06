import { expect, test } from '@playwright/test'
import type { Page } from '@playwright/test'
// Playwright는 스펙을 Node ESM으로 바로 실행한다 — 번들러를 안 거치므로 JSON import에
// import attribute가 필요하다(Vitest 쪽은 Vite가 처리해서 없어도 된다).
import ko from '../src/locales/ko.json' with { type: 'json' }

/**
 * 고객센터 여정 E2E — 비회원 제휴 문의와 가이드 오류 신고.
 *
 * 통합 계층이 조각마다 이미 초록인데도 이 둘을 브라우저에서 다시 보는 이유는 **여정이 끊기는
 * 자리가 조각 사이**이기 때문이다: 푸터에서 창구로, 창구에서 폼으로, 본문 선택에서 칩으로
 * 넘어가는 지점은 각 테스트가 자기 쪽 끝만 본다.
 *
 * 특히 선택 칩은 jsdom 에서 검증할 수 없는 것을 여기서만 본다 — 실제 드래그로 생긴 선택,
 * 레이아웃이 계산된 좌표 위의 칩.
 */

// 브라우저 기본 언어가 en-US라 한국어 문구 단언이 흔들린다 — 표시 언어를 먼저 못박는다.
test.beforeEach(async ({ page }) => {
  await page.addInitScript(() => {
    window.localStorage.setItem('yris.language', 'ko')
  })
})

test('비회원이 푸터에서 제휴 문의를 접수한다', async ({ page }) => {
  await page.goto('/')

  await page
    .getByRole('contentinfo')
    .getByRole('link', {
      name: ko['footer.contact'],
    })
    .click()

  await expect(
    page.getByRole('heading', { name: ko['support.page.title'] }),
  ).toBeVisible()
  await page.getByRole('button', { name: '제휴 문의' }).click()

  await page
    .getByRole('textbox', { name: new RegExp(`^${ko['support.field.title']}`) })
    .fill('광고 제휴 제안')
  await page
    .getByRole('textbox', {
      name: new RegExp(`^${ko['support.field.content']}`),
    })
    .fill('제안 배경과 소속을 적습니다.')
  await page
    .getByRole('textbox', {
      name: new RegExp(`^${ko['support.field.replyEmail']}`),
    })
    .fill('partner@example.com')
  await page.getByRole('button', { name: ko['support.submit.default'] }).click()

  await expect(page.getByText(ko['support.done.title'])).toBeVisible()
  await expect(
    page.getByRole('link', { name: ko['support.done.toMain'] }),
  ).toBeVisible()
})

test('회원이 가이드 본문을 긁어 오류를 신고한다', async ({ page }) => {
  // 가이드에 선 채로 가입을 마친다 — 인증 콜백 파라미터의 소유가 셸이라 어느 화면에서든
  // 모달이 열리고, 그래서 전체 이동 없이 그 자리에서 회원이 된다(목 세션은 새로고침에 사라진다).
  await signUp(page, '/anime/501/guide/1/3?auth=consent_required')

  const synopsis = page
    .locator('#episode-summary p')
    .filter({ hasText: '북부 산악지대의' })
    .first()
  await expect(synopsis).toBeVisible()

  await selectText(page, synopsis)

  // 히어로 버튼과 같은 문구라, 절대 배치된 쪽이 칩이다.
  const chip = page
    .getByRole('button', { name: ko['guide.report.open'] })
    .last()
  await expect(chip).toBeVisible()
  await chip.click()

  await expect(
    page.getByRole('heading', { name: ko['guide.report.title'] }),
  ).toBeVisible()
  // 인용문이 내용 첫 줄로 들어와 있다.
  await expect(
    page.getByRole('textbox', {
      name: new RegExp(`^${ko['support.field.content']}`),
    }),
  ).toHaveValue(/북부 산악지대의/)

  await page
    .getByLabel(new RegExp(`^${ko['support.field.reportType']}`))
    .selectOption('spoiler')
  await page
    .getByRole('textbox', {
      name: new RegExp(`^${ko['support.field.content']}`),
    })
    .press('End')
  await page.keyboard.type(' 3화 기준으로 뒤 사건이 보입니다.')
  await page
    .getByRole('button', { name: ko['support.submit.guide-error-report'] })
    .click()

  await expect(page.getByText(ko['support.done.title'])).toBeVisible()
})

/**
 * 목 서버에서 로그인 상태를 만드는 유일한 경로 — 실제 가입 여정이다.
 *
 * 목에 로그인 상태를 심는 뒷문을 두지 않는 이유는, 그 뒷문이 곧 "E2E 에서만 도는 경로"가 되기
 * 때문이다. 콜백 착지부터 동의 제출까지가 실제 사용자가 지나는 길이고, 그 길로 세션을 세운다.
 */
async function signUp(page: Page, path = '/?auth=consent_required') {
  await page.goto(path)
  // 생년월일은 달력이 아니라 숫자 마스크 입력이다(FDH-248 · SPEC-FDH-128-fe §3.1).
  await page.getByLabel(/^생년월일/).fill('2001-04-16')
  // 이름에 대괄호가 들어 있어 정규식으로 쓰면 문자 클래스가 된다 — 문자열 부분 일치로 찾는다.
  await page
    .getByRole('checkbox', { name: ko['auth.consent.item.privacy'] })
    .check()
  await page
    .getByRole('checkbox', { name: ko['auth.consent.item.terms'] })
    .check()
  // 익명으로 본 회차가 로컬에 남아 있으면 가입 직후 읽음 이력 동기화 모달이 따라붙는다. 이
  // 여정이 보려는 것은 신고라 그 분기를 만들지 않는다 — 동기화 자체는 그 슬라이스가 검증한다.
  await page.evaluate(() =>
    window.localStorage.removeItem('yris.readingHistory'),
  )
  await page.getByRole('button', { name: ko['auth.consent.submit'] }).click()

  // 가입 204 뒤 모달은 닫히지 않고 그 자리에서 가입 퍼널 인트로로 이어진다(FDH-128 SD-8).
  // 이 여정이 보려는 것은 신고라 「나중에 할게요」로 요청 없이 닫는다.
  await page.getByRole('button', { name: ko['funnel.intro.later'] }).click()
  await expect(page.getByRole('dialog')).toBeHidden()
}

/** 실제 드래그로 선택을 만든다 — 브라우저에서만 할 수 있는 일이고, 칩의 유일한 입력이다. */
async function selectText(page: Page, locator: ReturnType<Page['locator']>) {
  // 화면 밖 좌표로는 드래그가 성립하지 않는다 — 문단을 화면 가운데로 옮긴다. 화면 아래쪽에 걸쳐 두면
  // 하단에 고정된 챗봇 입력바가 문단을 덮어, 드래그가 글이 아니라 입력바에서 시작된다.
  await locator.evaluate((element) =>
    element.scrollIntoView({ block: 'center' }),
  )
  const box = await locator.boundingBox()
  if (box === null) throw new Error('선택할 문단의 좌표를 찾지 못했습니다.')
  // 첫 줄을 긁는다 — 문단이 여러 줄로 접히면 세로 가운데는 줄과 줄 사이다.
  const y = box.y + Math.min(box.height / 2, 15)
  await page.mouse.move(box.x + 4, y)
  await page.mouse.down()
  await page.mouse.move(box.x + box.width - 4, y, { steps: 8 })
  await page.mouse.up()
}

/**
 * 바탕이 본문 영역을 끝까지 덮는지 — 레이아웃이 계산돼야만 보이는 결함이라 여기서만 본다.
 *
 * 이 페이지는 셸의 바탕을 뒤집는다. 뒤집는 주체가 페이지 자신이면 칠해지는 높이가 그 내용
 * 높이뿐인데 셸의 본문 영역은 창을 채우도록 늘어나므로, 창구를 고르기 전처럼 내용이 짧은
 * 화면은 아래가 원래 바탕으로 비친다. jsdom 은 높이를 계산하지 않아 이 차이를 볼 수 없다.
 */
test('창구를 고르기 전에도 본문 영역 바탕에 이음새가 없다', async ({
  page,
}) => {
  await page.setViewportSize({ width: 1440, height: 1200 })
  await page.goto('/support')
  await page.getByRole('heading', { name: ko['support.page.title'] }).waitFor()

  // 본문 영역의 위·가운데·아래에서 실제로 보이는 배경색을 뜬다.
  const colors = await page.evaluate(() => {
    const main = document.querySelector('main')
    if (main === null) throw new Error('본문 영역이 없다')
    const box = main.getBoundingClientRect()
    const paintedAt = (y: number) => {
      let node = document.elementFromPoint(12, y)
      while (node !== null) {
        const color = getComputedStyle(node).backgroundColor
        if (color !== 'rgba(0, 0, 0, 0)') return color
        node = node.parentElement
      }
      return 'none'
    }
    return [box.top + 4, (box.top + box.bottom) / 2, box.bottom - 4].map(
      paintedAt,
    )
  })

  expect(new Set(colors).size).toBe(1)
})
