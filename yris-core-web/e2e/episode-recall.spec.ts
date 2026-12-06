import { expect, test } from '@playwright/test'
import type { Locator, Page } from '@playwright/test'
// Playwright는 스펙을 Node ESM으로 바로 실행한다 — 번들러를 안 거치므로 JSON import에
// import attribute가 필요하다(Vitest 쪽은 Vite가 처리해서 없어도 된다).
import ko from '../src/locales/ko.json' with { type: 'json' }

/**
 * 회차 추론 패널의 [로그인]·찾는 중 점·모달 높이 — SPEC-FDH-112-web §4 케이스 84·98~101
 * (`[E2E]` 계층).
 *
 * 스크롤 잠금은 Astryx `Dialog`가 body를 `position: fixed`로 고정하는 방식이고, 두 대화상자가
 * 겹치면 나중에 닫히는 쪽이 「잠긴 상태」를 복원해 본문이 고정된 채 남는다(FDH-128에서 실측).
 * [로그인]은 회차 모달을 먼저 닫고 로그인 창을 여는 순서로 이를 피한다(§2.2 2) — 그 결과인
 * 「로그인 창을 닫은 뒤 스크롤이 풀려 있다」는 실제 브라우저에서만 끝까지 확인된다.
 */

// 브라우저 기본 언어가 en-US라 한국어 문구 단언이 흔들린다 — 표시 언어를 먼저 못박는다.
test.beforeEach(async ({ page }) => {
  await page.addInitScript(() => {
    window.localStorage.setItem('yris.language', 'ko')
  })
})

test('비로그인 패널의 [로그인]으로 연 로그인 창을 닫으면 본문 스크롤 잠금이 남지 않는다', async ({
  page,
}) => {
  await page.goto('/anime')

  const viewGuide = page.getByRole('button', { name: '가이드 보기' }).first()
  await expect(viewGuide).toBeEnabled()
  await viewGuide.click()
  await page.getByRole('tab', { name: ko['recall.tab.scene'] }).click()
  const panel = page.getByRole('region', { name: ko['recall.title'] })
  await expect(panel.getByText(ko['recall.login.prompt'])).toBeVisible()

  // 헤더에도 「로그인」이 있다 — 패널 안의 [로그인]을 누른다.
  await panel.getByRole('button', { name: ko['recall.login.signIn'] }).click()

  await expect(
    page.getByRole('button', { name: ko['auth.login.google'] }),
  ).toBeVisible()
  await expect(panel).toHaveCount(0)

  await page.getByRole('button', { name: ko['common.close'] }).click()
  await expect(page.getByRole('dialog')).toHaveCount(0)

  const bodyLock = await page.evaluate(() => ({
    position: document.body.style.position,
    overflow: document.body.style.overflow,
  }))
  expect(bodyLock).toEqual({ position: '', overflow: '' })
})

/**
 * 찾는 중 점과 모달 높이(케이스 98~101) — jsdom은 CSS 애니메이션·미디어 쿼리·레이아웃을 계산하지
 * 않는다. 점이 실제로 도는지, 동작 줄이기에서 멈추는지, 모달 높이가 대화 길이·상태 알림·확인 띠와
 * 무관한지는 브라우저에서만 보인다. 찾는 중은 dev 목의 검색 지연(1.5초, `mocks/browser.ts`) 동안
 * 보인다.
 */

test('찾는 중 점 3개는 1.2초 주기로 0·0.2·0.4초씩 늦게 돌고 말풍선이 보이는 동안 멈추지 않는다', async ({
  page,
}) => {
  await signUp(page)
  const { panel } = await openRecallPanel(page)

  await sendRecall(panel, '기차에서 싸우는 장면')

  const dots = searchingDots(panel)
  await expect(dots).toHaveCount(3)
  const animations = await dots.evaluateAll((elements) =>
    elements.map((element) => {
      const style = getComputedStyle(element)
      const [animation] = element.getAnimations()
      return {
        name: style.animationName,
        duration: style.animationDuration,
        delay: style.animationDelay,
        running: animation?.playState === 'running',
        iterations: animation?.effect?.getComputedTiming().iterations,
        keyframes: animation?.effect
          ? (animation.effect as KeyframeEffect)
              .getKeyframes()
              .map((frame) => [frame.computedOffset, frame.opacity])
          : [],
      }
    }),
  )
  const keyframes = [
    [0, '0.25'],
    [0.3, '1'],
    [0.6, '0.25'],
    [1, '0.25'],
  ]
  expect(animations).toEqual(
    ['0s', '0.2s', '0.4s'].map((delay) => ({
      name: 'recall-dot',
      duration: '1.2s',
      delay,
      running: true,
      iterations: Infinity,
      keyframes,
    })),
  )
  await expect(panel.getByText(ko['recall.result.candidates'])).toBeVisible()
})

test('동작 줄이기 설정이면 찾는 중 점은 움직이지 않고 불투명도 .7로 멈춰 있다', async ({
  page,
}) => {
  await page.emulateMedia({ reducedMotion: 'reduce' })
  await signUp(page)
  const { panel } = await openRecallPanel(page)

  await sendRecall(panel, '기차에서 싸우는 장면')

  const dots = searchingDots(panel)
  await expect(dots).toHaveCount(3)
  const styles = await dots.evaluateAll((elements) =>
    elements.map((element) => ({
      name: getComputedStyle(element).animationName,
      opacity: getComputedStyle(element).opacity,
      animations: element.getAnimations().length,
    })),
  )
  expect(styles).toEqual(
    [0, 1, 2].map(() => ({ name: 'none', opacity: '0.7', animations: 0 })),
  )
})

test('모달 높이는 폼·패널·대화 길이·상태 알림·확인 띠와 무관하게 같고 말풍선 목록만 스크롤한다', async ({
  page,
}) => {
  test.setTimeout(60_000)
  await signUp(page)
  // 웹 폰트(`font-display: swap`)가 늦게 붙으면 글자 폭이 바뀐다 — 재기 전에 기다린다.
  await page.evaluate(() => document.fonts.ready)
  const heights: number[] = []
  const dialog = await openEpisodeDialog(page)
  heights.push(await heightOf(dialog))
  const panel = await enterRecallPanel(dialog)
  heights.push(await heightOf(dialog))
  const list = panel.locator('[aria-live="polite"]')
  const introBubble = panel.getByText(ko['recall.intro.lead']).locator('..')
  const listWidth = await list.evaluate((element) => element.clientWidth)
  const introWidth = await widthOf(introBubble)

  // 입력 5회 — 말풍선이 목록 높이를 넘기고, 5번째 응답에서 입력창이 닫힘 문구로 바뀐다.
  for (let turn = 1; turn <= 5; turn += 1) {
    await sendRecall(panel, `장면 ${turn}`)
    await expect(panel.getByText(`입력 ${turn} / 5`)).toBeVisible()
    heights.push(await heightOf(dialog))
  }
  await expect(panel.getByText(ko['recall.inputClosed'])).toBeVisible()

  // 확인 띠(상태 알림 자리).
  await panel.getByRole('button', { name: ko['recall.reset'] }).click()
  await expect(
    panel.getByRole('group', { name: ko['recall.reset.title'] }),
  ).toBeVisible()
  heights.push(await heightOf(dialog))

  const scroll = await list.evaluate((element) => ({
    overflowY: getComputedStyle(element).overflowY,
    gutter: getComputedStyle(element).scrollbarGutter,
    overflows: element.scrollHeight > element.clientHeight,
  }))
  expect(scroll).toEqual({
    overflowY: 'auto',
    gutter: 'stable',
    overflows: true,
  })
  // 패널 자체는 넘치지 않는다 — 스크롤은 말풍선 목록에만 있다.
  expect(
    await panel.evaluate(
      (element) => element.scrollHeight <= element.clientHeight,
    ),
  ).toBe(true)
  // 스크롤바가 생겨도 말풍선 자리 폭은 그대로다(스크롤바 자리를 늘 비워 둠).
  expect(await list.evaluate((element) => element.clientWidth)).toBe(listWidth)
  expect(await widthOf(introBubble)).toBe(introWidth)

  // 상태 알림 — 다른 계정의 복구 정보를 둔 채 모달을 다시 열면 다른 계정 알림이 뜬다(§2.9 3).
  await panel.getByRole('button', { name: ko['recall.reset.cancel'] }).click()
  const animeId = await panel.getAttribute('data-anime-id')
  await dialog.getByRole('button', { name: ko['episodeDialog.close'] }).click()
  await expect(dialog).toHaveCount(0)
  await page.evaluate((key) => {
    window.sessionStorage.setItem(
      key,
      JSON.stringify({
        chatId: crypto.randomUUID(),
        uid: 'someone-else',
        lang: 'ko',
        nextSeq: 2,
        answered: true,
        bubbles: [],
        pending: {
          seq: 2,
          text: '다른 계정',
          sentAt: new Date().toISOString(),
        },
      }),
    )
  }, `yris.recall.${animeId}`)
  await page.getByRole('button', { name: '가이드 보기' }).first().click()
  await expect(page.getByText(ko['recall.notice.otherAccount'])).toBeVisible()
  heights.push(await heightOf(page.getByRole('dialog')))

  expect(heights).toHaveLength(9)
  expect(new Set(heights).size, heights.join(', ')).toBe(1)
})

test('화면 높이가 모달보다 낮으면 모달이 화면 안에 들어오고 말풍선 목록만 스크롤한다', async ({
  page,
}) => {
  await signUp(page)
  const { dialog, panel } = await openRecallPanel(page)
  await sendRecall(panel, '기차에서 싸우는 장면')
  await expect(panel.getByText('입력 1 / 5')).toBeVisible()
  const list = panel.locator('[aria-live="polite"]')
  const input = panel.getByRole('textbox', {
    name: ko['recall.input.placeholder'],
  })

  // 30rem보다 낮은 화면 — 데스크톱(표지가 왼쪽), 가로로 든 휴대폰(표지 포스터의 원래 높이
  // 360px보다도 낮음), 모바일(표지가 위).
  for (const viewport of [
    { width: 1280, height: 440 },
    { width: 844, height: 390 },
    { width: 375, height: 600 },
  ]) {
    await page.setViewportSize(viewport)
    const box = await dialog.boundingBox()
    const panelBox = await panel.boundingBox()
    const inputBox = await input.boundingBox()
    if (!box || !panelBox || !inputBox) {
      throw new Error('모달·패널·입력창 박스를 재지 못했다')
    }
    expect(box.y).toBeGreaterThanOrEqual(0)
    expect(box.y + box.height).toBeLessThanOrEqual(viewport.height)
    // 모달 높이는 오른쪽 칸이 정한다 — 표지 그림이 모달을 키워 패널 아래가 비지 않는다.
    expect(panelBox.y + panelBox.height).toBeCloseTo(box.y + box.height, 0)
    // 입력창이 모달 안에 온전히 보인다 — 줄어드는 것은 말풍선 목록뿐이다.
    expect(inputBox.y + inputBox.height).toBeLessThanOrEqual(box.y + box.height)
    expect(
      await list.evaluate(
        (element) => element.scrollHeight > element.clientHeight,
      ),
    ).toBe(true)
    expect(
      await panel.evaluate(
        (element) => element.scrollHeight <= element.clientHeight,
      ),
    ).toBe(true)
  }
})

/**
 * 진입 탭과 첫 방문 말풍선(케이스 115~119 · SPEC-FDH-112-web §2.1·§2.12) — 말풍선 자리·꼬리·링 움직임·탭 자리는
 * jsdom이 레이아웃·CSS를 계산하지 않아 여기서 본다. 각 테스트는 새 브라우저 문맥이라 닫힘 기록이 없다.
 */
test.describe('진입 탭과 첫 방문 말풍선', () => {
  test('케이스 115 — PC는 말풍선이 모달 윗변 위 어두운 배경에 뜨고 꼬리가 [장면으로 찾기] 가운데를 가리키며, 말풍선·✕를 눌러도 모달이 닫히지 않는다', async ({
    page,
  }) => {
    await page.setViewportSize({ width: 1280, height: 800 })
    await page.goto('/anime')
    const dialog = await openEpisodeDialog(page)
    const close = await coachmarkClose(page)

    const geo = await coachmarkGeometry(page)
    // 꼬리 끝까지 모달 윗변 위에 있다.
    expect(geo.tail.bottom).toBeLessThanOrEqual(geo.dialog.top + 0.5)
    expect(geo.bubble.top).toBeGreaterThanOrEqual(0)
    expect(geo.tail.centerX).toBeCloseTo(geo.sceneTab.centerX, 0)
    expect(geo.hint).toBe(ko['recall.coachmark.hint'])

    await page.getByText(ko['recall.coachmark.title']).click()
    await expect(dialog).toBeVisible()
    await close.click()
    await expect(close).toHaveCount(0)
    await expect(dialog).toBeVisible()
  })

  test('케이스 116 — PC에서 모달 위 빈 자리가 말풍선 높이 + 8px보다 작으면 왼쪽 표지 칸 위로 옮기고 꼬리는 오른쪽, 보조 줄은 낮은 화면 문구다', async ({
    page,
  }) => {
    await page.setViewportSize({ width: 1366, height: 620 })
    await page.goto('/anime')
    await openEpisodeDialog(page)
    await coachmarkClose(page)

    const geo = await coachmarkGeometry(page)
    expect(geo.dialog.top).toBeLessThan(geo.bubble.height + 8 + 8)
    expect(geo.hint).toBe(ko['recall.coachmark.hintSide'])
    // 표지 칸(모달 왼쪽) 위, 탭 줄 왼쪽에 서고 꼬리가 오른쪽(탭 쪽)으로 난다.
    expect(geo.bubble.left).toBeGreaterThanOrEqual(geo.dialog.left)
    expect(geo.tail.left).toBeGreaterThanOrEqual(geo.bubble.right - 1)
    expect(geo.tail.right).toBeLessThanOrEqual(geo.tablist.left)
    expect(geo.tail.centerY).toBeCloseTo(geo.tablist.centerY, 0)
    // 화면 밖으로 넘치지 않는다.
    expect(geo.bubble.top).toBeGreaterThanOrEqual(0)
    expect(geo.bubble.bottom).toBeLessThanOrEqual(620)
  })

  test('케이스 117 — 모바일은 탭 바로 위 표지 영역(모달 안)에 뜨고 꼬리가 [장면으로 찾기] 가운데를 가리키며 첫 탭 글은 「직접 고르기」다', async ({
    page,
  }) => {
    await page.setViewportSize({ width: 390, height: 844 })
    await page.goto('/anime')
    const dialog = await openEpisodeDialog(page)
    await coachmarkClose(page)

    const geo = await coachmarkGeometry(page)
    expect(geo.bubble.top).toBeGreaterThanOrEqual(geo.dialog.top)
    expect(geo.bubble.left).toBeGreaterThanOrEqual(geo.dialog.left)
    expect(geo.bubble.right).toBeLessThanOrEqual(geo.dialog.right)
    expect(geo.tail.bottom).toBeLessThanOrEqual(geo.tablist.top)
    expect(geo.tail.centerX).toBeCloseTo(geo.sceneTab.centerX, 0)
    await expect(
      dialog.getByRole('tab', { name: ko['recall.tab.pick'] }),
    ).toHaveText(ko['recall.tab.pickShort'], { useInnerText: true })
  })

  test('케이스 118 — 강조 링은 3번 번진 뒤 안쪽 링만 남고, 동작 줄이기면 번짐 없이 링만 보인다', async ({
    page,
  }) => {
    await page.goto('/anime')
    const dialog = await openEpisodeDialog(page)
    const scene = dialog.getByRole('tab', { name: ko['recall.tab.scene'] })
    const halo = scene.locator('span.shadow-coachmark-ring')
    const ring = scene.locator('span.border-brand-violet')
    await expect(ring).toBeVisible()
    expect(
      await halo.evaluate((element) => {
        const [animation] = element.getAnimations()
        return {
          name: getComputedStyle(element).animationName,
          iterations: animation?.effect?.getComputedTiming().iterations,
        }
      }),
    ).toEqual({ name: 'coachmark-ring', iterations: 3 })
    // 번짐(3 × 1.2초)이 끝나면 번지는 겹은 투명하게 남는다.
    await expect
      .poll(
        () => halo.evaluate((element) => getComputedStyle(element).opacity),
        {
          timeout: 6_000,
        },
      )
      .toBe('0')
    await expect(ring).toBeVisible()

    await page.emulateMedia({ reducedMotion: 'reduce' })
    await page.reload()
    const reduced = await openEpisodeDialog(page)
    const reducedScene = reduced.getByRole('tab', {
      name: ko['recall.tab.scene'],
    })
    expect(
      await reducedScene
        .locator('span.shadow-coachmark-ring')
        .evaluate((element) => ({
          name: getComputedStyle(element).animationName,
          animations: element.getAnimations().length,
        })),
    ).toEqual({ name: 'none', animations: 0 })
    await expect(reducedScene.locator('span.border-brand-violet')).toBeVisible()
  })

  for (const viewport of [
    { width: 1280, height: 800 },
    { width: 390, height: 844 },
  ]) {
    test(`케이스 119 — 폼과 패널을 오가도 탭 줄과 ✕ 자리가 그대로다 (${viewport.width}×${viewport.height})`, async ({
      page,
    }) => {
      await page.setViewportSize(viewport)
      await page.goto('/anime')
      const dialog = await openEpisodeDialog(page)
      // 창이 열리며 도는 확대 애니메이션이 끝난 뒤 잰다.
      await coachmarkClose(page)
      const tablist = dialog.getByRole('tablist')
      // 「닫기」는 「안내 닫기」에도 부분 일치한다 — 창 닫기 칩만 집는다.
      const close = dialog.getByRole('button', {
        name: ko['episodeDialog.close'],
        exact: true,
      })
      const before = [await tablist.boundingBox(), await close.boundingBox()]

      // 비로그인이라 패널은 로그인 안내로 열린다 — 자리만 본다.
      await dialog.getByRole('tab', { name: ko['recall.tab.scene'] }).click()
      await expect(
        dialog.getByRole('region', { name: ko['recall.title'] }),
      ).toBeVisible()
      expect([await tablist.boundingBox(), await close.boundingBox()]).toEqual(
        before,
      )
      await dialog.getByRole('tab', { name: ko['recall.tab.pick'] }).click()
      await expect(
        dialog.getByRole('button', { name: ko['episodeDialog.confirm'] }),
      ).toBeVisible()
      expect([await tablist.boundingBox(), await close.boundingBox()]).toEqual(
        before,
      )
    })
  }
})

/** 말풍선의 ✕ — 말풍선은 창이 열리는 애니메이션이 끝난 뒤 자리를 잡고 보인다. */
async function coachmarkClose(page: Page) {
  const close = page.getByRole('button', { name: ko['recall.coachmark.close'] })
  await expect(close).toBeVisible()
  return close
}

/** 말풍선·꼬리·탭·모달의 화면 좌표. */
async function coachmarkGeometry(page: Page) {
  return page.evaluate((closeLabel) => {
    const box = (element: Element | null | undefined) => {
      if (!element) throw new Error('요소가 없다')
      const rect = element.getBoundingClientRect()
      return {
        top: rect.top,
        bottom: rect.bottom,
        left: rect.left,
        right: rect.right,
        height: rect.height,
        centerX: rect.left + rect.width / 2,
        centerY: rect.top + rect.height / 2,
      }
    }
    const close = document.querySelector(`button[aria-label="${closeLabel}"]`)
    const bubble = close?.closest('.fixed')
    const scene = [...document.querySelectorAll('[role="tab"]')][1]
    return {
      dialog: box(document.querySelector('dialog[open]')),
      tablist: box(document.querySelector('[role="tablist"]')),
      sceneTab: box(scene),
      bubble: box(bubble),
      tail: box(bubble?.querySelector('svg.absolute')),
      hint: bubble?.querySelectorAll('p')[1]?.textContent ?? null,
    }
  }, ko['recall.coachmark.close'])
}

/** 첫 「가이드 보기」로 회차 모달(폼)을 연다. */
async function openEpisodeDialog(page: Page) {
  await page.getByRole('button', { name: '가이드 보기' }).first().click()
  const dialog = page.getByRole('dialog')
  await expect(
    dialog.getByRole('tab', { name: ko['recall.tab.scene'] }),
  ).toBeVisible()
  return dialog
}

/** [장면으로 찾기] 탭으로 패널에 들어간다. */
async function enterRecallPanel(dialog: Locator) {
  await dialog.getByRole('tab', { name: ko['recall.tab.scene'] }).click()
  const panel = dialog.getByRole('region', { name: ko['recall.title'] })
  await expect(panel.getByText(ko['recall.intro.lead'])).toBeVisible()
  return panel
}

async function openRecallPanel(page: Page) {
  const dialog = await openEpisodeDialog(page)
  return { dialog, panel: await enterRecallPanel(dialog) }
}

async function sendRecall(panel: Locator, text: string) {
  const input = panel.getByRole('textbox', {
    name: ko['recall.input.placeholder'],
  })
  await input.fill(text)
  await input.press('Enter')
  await expect(panel.getByText(ko['recall.searching'])).toBeVisible()
}

/** 「지금 찾고있어요」 뒤의 점 3개. */
function searchingDots(panel: Locator) {
  return panel
    .getByText(ko['recall.searching'])
    .locator('xpath=following-sibling::*[1]/*')
}

/** 레이아웃 크기 — 모달이 열리며 도는 확대 애니메이션(transform)에 흔들리지 않게 `offset*`으로 잰다. */
async function heightOf(locator: Locator) {
  return locator.evaluate((element) =>
    element instanceof HTMLElement ? element.offsetHeight : Number.NaN,
  )
}

async function widthOf(locator: Locator) {
  return locator.evaluate((element) =>
    element instanceof HTMLElement ? element.offsetWidth : Number.NaN,
  )
}

/**
 * 목 서버에서 로그인 상태를 만드는 유일한 경로 — 실제 가입 여정이다(`profile.spec.ts`와 같은 이유).
 * 목에 로그인 상태를 심는 뒷문을 두면 그것이 곧 "E2E에서만 도는 경로"가 된다.
 */
async function signUp(page: Page) {
  await page.goto('/?auth=consent_required')
  await page.getByLabel(/^생년월일/).fill('2001-04-16')
  // 이름에 대괄호가 들어 있어 정규식으로 쓰면 문자 클래스가 된다 — 문자열 부분 일치로 찾는다.
  await page
    .getByRole('checkbox', { name: ko['auth.consent.item.privacy'] })
    .check()
  await page
    .getByRole('checkbox', { name: ko['auth.consent.item.terms'] })
    .check()
  // 익명으로 본 회차가 남아 있으면 가입 직후 읽음 이력 동기화 모달이 따라붙는다 — 그 분기를 만들지
  // 않는다.
  await page.evaluate(() =>
    window.localStorage.removeItem('yris.readingHistory'),
  )
  await page.getByRole('button', { name: ko['auth.consent.submit'] }).click()

  // 가입 뒤 모달은 그 자리에서 가입 퍼널 인트로로 이어진다(FDH-128 SD-8) — 「나중에 할게요」로 닫는다.
  await page.getByRole('button', { name: ko['funnel.intro.later'] }).click()
  await expect(page.getByRole('dialog')).toBeHidden()
}
