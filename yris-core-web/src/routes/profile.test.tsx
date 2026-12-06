import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { act, screen, waitFor, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { http, HttpResponse } from 'msw'
import { server } from '@/mocks/server'
import { setMockSignedIn } from '@/mocks/handlers'
import { i18n } from '@/lib/i18n'
import { renderApp } from '@/test/test-utils'
import ko from '@/locales/ko.json'

/**
 * 프로필 조회/수정 — SPEC-FDH-209-web §4 케이스 1·2·4~20·31 (이탈 확인은 `profile-leave.test.tsx`,
 * 계정 관리는 `profile-account.test.tsx`).
 *
 * 편집 폼 자체(세 항목·생년월일 잠금·닉네임 밴드)는 FDH-128이 만들었고, 이 파일은 그 위에 얹힌
 * 3구역 배치·계정 카드·지우기 제거·저장 응답 반영을 페이지 단위로 본다.
 */

const requests: { method: string; path: string; body: unknown }[] = []

server.events.on('request:start', async ({ request }) => {
  const path = new URL(request.url).pathname
  requests.push({
    method: request.method,
    path,
    body:
      request.method === 'PUT' && path === '/v1/users/me/profile'
        ? await request.clone().json()
        : undefined,
  })
})

afterEach(() => {
  requests.length = 0
})

function requestsTo(method: string, path: string) {
  return requests.filter(
    (request) => request.method === method && request.path === path,
  )
}

/** 새 서버의 조회 응답 — 계정 정보가 붙고 옛 3필드가 없다(ARCH-FDH-209 §5). */
function profileResponse(overrides: Record<string, unknown> = {}) {
  return {
    account: {
      name: '의현',
      email: 'yris.user@gmail.com',
      provider: 'GOOGLE',
    },
    birthDate: '2001-04-16',
    nickname: 'meowing',
    nicknameCode: '184233',
    gender: 'MALE',
    countryCode: 'KR',
    ...overrides,
  }
}

async function renderProfilePage() {
  setMockSignedIn(true)
  const rendered = await renderApp({ initialPath: '/profile' })
  return { ...rendered, user: userEvent.setup() }
}

/** 조회가 끝나 폼이 선 상태 — 대부분의 케이스가 여기서 시작한다. */
async function renderLoadedProfilePage() {
  const rendered = await renderProfilePage()
  await screen.findByRole('heading', {
    level: 2,
    name: ko['profile.section.profile'],
  })
  return rendered
}

function saveButton() {
  return screen.getByRole('button', { name: ko['profile.save'] })
}

describe('3구역 배치와 계정 카드', () => {
  it('로그인 사용자가 들어오면 계정 정보·프로필 정보·계정 관리 세 구역이 이 순서로 보인다', async () => {
    await renderLoadedProfilePage()

    const sectionTitles = [
      ko['profile.section.account'],
      ko['profile.section.profile'],
      ko['profile.section.manage'],
    ]
    const shownTitles = screen
      .getAllByRole('heading', { level: 2 })
      .map((heading) => heading.textContent)
      .filter((title) => title !== null && sectionTitles.includes(title))
    expect(shownTitles).toStrictEqual(sectionTitles)
    // 제목이 곧 구역의 이름이다 — 보조기술에서도 세 구역이 따로 잡힌다.
    for (const title of sectionTitles) {
      expect(screen.getByRole('region', { name: title })).toBeVisible()
    }
  })

  it('계정 정보 구역은 이름·이메일·로그인 수단을 보이고 입력칸이 없다', async () => {
    server.use(
      http.get('*/v1/users/me/profile', () =>
        HttpResponse.json(profileResponse()),
      ),
    )
    await renderLoadedProfilePage()

    const account = within(
      screen.getByRole('region', { name: ko['profile.section.account'] }),
    )
    expect(account.getByText('의현')).toBeVisible()
    expect(account.getByText('yris.user@gmail.com')).toBeVisible()
    expect(account.getByText(ko['profile.provider.google'])).toBeVisible()
    // 소셜 계정에서 온 사실이라 고칠 수단이 없다(PRD 비목표 5).
    expect(account.queryAllByRole('textbox')).toStrictEqual([])
    expect(account.queryAllByRole('combobox')).toStrictEqual([])
    expect(account.queryAllByRole('button')).toStrictEqual([])
  })

  it('닉네임 옆에 #를 붙인 식별 코드 #184233이 함께 보인다', async () => {
    await renderLoadedProfilePage()

    const profile = within(
      screen.getByRole('region', { name: ko['profile.section.profile'] }),
    )
    expect(profile.getByRole('textbox', { name: /^닉네임/ })).toHaveValue(
      'meowing',
    )
    expect(profile.getByText('#184233')).toBeVisible()
    // 코드는 서버 발급 값이라 입력칸이 없다 — 닉네임 칸 안 오른쪽에 글자로만 붙는다.
    expect(profile.queryByLabelText(/식별 코드/)).not.toBeInTheDocument()
  })

  it('0으로 채워진 식별 코드 001233은 #001233 그대로 보인다', async () => {
    // 0 채움은 서버 몫이고 화면은 받은 문자열에 `#`만 붙인다(FDH-128 SD-33 · ARCH-FDH-128 §6 D-13).
    server.use(
      http.get('*/v1/users/me/profile', () =>
        HttpResponse.json(profileResponse({ nicknameCode: '001233' })),
      ),
    )
    await renderLoadedProfilePage()

    expect(screen.getByText('#001233')).toBeVisible()
  })

  it('옛 서버 응답에 계정 정보가 없으면 계정 정보 구역 없이 나머지 두 구역을 그린다', async () => {
    // 배포 겹침 동안의 옛 응답 — `account`가 없고 옛 3필드가 있다(SPEC §9 · ARCH-FDH-209 §7).
    server.use(
      http.get('*/v1/users/me/profile', () =>
        HttpResponse.json({
          birthDate: '2001-04-16',
          nickname: 'meowing',
          nicknameCode: '184233',
          gender: 'MALE',
          countryCode: 'KR',
          language: 'ko',
          languageSource: 'saved',
          profileImageUrl: 'https://cdn.yris.test/avatars/1.png',
        }),
      ),
    )
    await renderLoadedProfilePage()

    expect(
      screen.queryByRole('region', { name: ko['profile.section.account'] }),
    ).not.toBeInTheDocument()
    expect(
      screen.getByRole('region', { name: ko['profile.section.manage'] }),
    ).toBeVisible()
    expect(screen.getByRole('textbox', { name: /^닉네임/ })).toHaveValue(
      'meowing',
    )
  })
})

describe('조회 지연·실패', () => {
  it('조회가 끝나지 않으면 진행 중임을 보이고 입력칸을 그리지 않는다', async () => {
    // MSW는 즉답하므로 로딩 상태를 보려면 응답을 붙잡아 둬야 한다.
    let release = () => {}
    const held = new Promise<void>((resolve) => {
      release = resolve
    })
    server.use(
      http.get('*/v1/users/me/profile', async () => {
        await held
        return HttpResponse.json(profileResponse())
      }),
    )
    await renderProfilePage()

    expect(await screen.findByText(ko['common.loading'])).toBeVisible()
    expect(
      screen.queryByRole('textbox', { name: /^닉네임/ }),
    ).not.toBeInTheDocument()
    expect(
      screen.queryByRole('radiogroup', { name: /^성별/ }),
    ).not.toBeInTheDocument()

    release()
    expect(await screen.findByRole('textbox', { name: /^닉네임/ })).toHaveValue(
      'meowing',
    )
  })

  it('조회가 500으로 실패하면 사유와 재시도 버튼을 보이고 입력칸을 그리지 않는다', async () => {
    server.use(
      http.get(
        '*/v1/users/me/profile',
        () => new HttpResponse(null, { status: 500 }),
      ),
    )
    await renderProfilePage()

    const failure = await screen.findByRole('alert')
    expect(failure).toHaveTextContent(ko['common.error.temporary'])
    expect(
      within(failure).getByRole('button', { name: ko['common.retry'] }),
    ).toBeVisible()
    expect(
      screen.queryByRole('textbox', { name: /^닉네임/ }),
    ).not.toBeInTheDocument()
  })

  it('500 뒤 재시도를 누르면 다시 요청하고 성공하면 폼이 보인다', async () => {
    // 첫 요청만 실패시킨다 — 두 번째부터는 공용 핸들러가 받는다.
    server.use(
      http.get(
        '*/v1/users/me/profile',
        () => new HttpResponse(null, { status: 500 }),
        { once: true },
      ),
    )
    const { user } = await renderProfilePage()
    await screen.findByRole('alert')

    await user.click(screen.getByRole('button', { name: ko['common.retry'] }))

    expect(await screen.findByRole('textbox', { name: /^닉네임/ })).toHaveValue(
      'meowing',
    )
    expect(requestsTo('GET', '/v1/users/me/profile')).toHaveLength(2)
  })
})

describe('편집·저장', () => {
  it('성별을 여성으로 국가를 응답 안 함으로 고쳐 저장하면 세 항목 전체를 보내고 저장 안내를 띄운다', async () => {
    const { user } = await renderLoadedProfilePage()

    await user.click(
      screen.getByRole('radio', { name: ko['profile.gender.female'] }),
    )
    await user.click(screen.getByRole('button', { name: /^국가/ }))
    await user.click(
      await screen.findByRole('option', {
        name: ko['profile.country.unknown'],
      }),
    )
    await user.click(saveButton())

    expect(await screen.findByText(ko['profile.saved'])).toBeVisible()
    const puts = requestsTo('PUT', '/v1/users/me/profile')
    expect(puts).toHaveLength(1)
    // 전체 교체다 — 고치지 않은 닉네임도 함께 실린다(FDH-128 SD-27).
    expect(puts[0]?.body).toStrictEqual({
      nickname: 'meowing',
      gender: 'FEMALE',
      countryCode: 'ZZ',
    })
  })

  it('닉네임을 바꿔 저장하면 화면이 응답의 프로필로 갱신돼 #184234가 보이고 헤더 조회만 다시 받는다', async () => {
    const { user } = await renderLoadedProfilePage()
    const header = within(screen.getByRole('banner'))
    await header.findByRole('button', { name: 'meowing' })
    const before = requests.length

    const nickname = screen.getByRole('textbox', { name: /^닉네임/ })
    await user.clear(nickname)
    await user.type(nickname, 'yeongpyo')
    await user.click(saveButton())

    // 목은 닉네임이 바뀌면 코드를 다시 발급해 응답에 싣는다 — 첫 발급이 184234다.
    expect(await screen.findByText('#184234')).toBeVisible()
    expect(screen.getByRole('textbox', { name: /^닉네임/ })).toHaveValue(
      'yeongpyo',
    )
    // 헤더는 닉네임을 보이므로 표시 조회를 다시 받는다(ARCH-FDH-209 §3).
    expect(
      await header.findByRole('button', { name: 'yeongpyo' }),
    ).toBeVisible()
    const afterSave = requests.slice(before)
    expect(
      afterSave.filter(
        (request) =>
          request.method === 'GET' && request.path === '/v1/users/me',
      ),
    ).toHaveLength(1)
    // 응답이 곧 저장된 값이라 프로필 조회는 다시 받지 않는다(LD-6).
    expect(
      afterSave.filter(
        (request) =>
          request.method === 'GET' && request.path === '/v1/users/me/profile',
      ),
    ).toHaveLength(0)
  })

  it('옛 서버가 본문 없는 204로 저장을 끝내면 저장 안내를 띄우고 프로필 조회를 한 번 다시 받아 갱신한다', async () => {
    // 옛 서버 한 벌 — 저장은 204이고 조회는 `account` 없이 옛 3필드를 싣는다(ARCH-FDH-209 §7).
    // 저장된 닉네임을 조회가 돌려줘야 "재조회로 갱신"이 화면에 드러난다.
    let savedNickname: string | undefined
    server.use(
      http.put('*/v1/users/me/profile', async ({ request }) => {
        const body = (await request.json()) as { nickname: string }
        savedNickname = body.nickname
        return new HttpResponse(null, { status: 204 })
      }),
      http.get('*/v1/users/me/profile', () =>
        HttpResponse.json({
          birthDate: '2001-04-16',
          nickname: savedNickname ?? 'meowing',
          nicknameCode: savedNickname === undefined ? '184233' : '184299',
          gender: 'MALE',
          countryCode: 'KR',
          language: 'ko',
          languageSource: 'saved',
          profileImageUrl: 'https://cdn.yris.test/avatars/1.png',
        }),
      ),
    )
    const { user } = await renderLoadedProfilePage()
    const before = requests.length

    const nickname = screen.getByRole('textbox', { name: /^닉네임/ })
    await user.clear(nickname)
    await user.type(nickname, 'yeongpyo')
    await user.click(saveButton())

    expect(await screen.findByText(ko['profile.saved'])).toBeVisible()
    expect(await screen.findByText('#184299')).toBeVisible()
    expect(screen.getByRole('textbox', { name: /^닉네임/ })).toHaveValue(
      'yeongpyo',
    )
    expect(
      requests
        .slice(before)
        .filter(
          (request) =>
            request.method === 'GET' && request.path === '/v1/users/me/profile',
        ),
    ).toHaveLength(1)
  })

  it('닉네임을 지우면 저장 버튼을 누를 수 없다', async () => {
    const { user } = await renderLoadedProfilePage()

    await user.clear(screen.getByRole('textbox', { name: /^닉네임/ }))

    await waitFor(() => expect(saveButton()).toBeDisabled())
    expect(requestsTo('PUT', '/v1/users/me/profile')).toHaveLength(0)
  })

  it('저장이 500으로 실패하면 고친 값을 유지한 채 사유를 보이고 아무 값도 바뀌지 않는다', async () => {
    server.use(
      http.put('*/v1/users/me/profile', () =>
        HttpResponse.json(
          { type: 'about:blank', status: 500, instance: '/mock' },
          { status: 500 },
        ),
      ),
    )
    const { user } = await renderLoadedProfilePage()

    const nickname = screen.getByRole('textbox', { name: /^닉네임/ })
    await user.clear(nickname)
    await user.type(nickname, 'yeongpyo')
    await user.click(saveButton())

    expect(
      await screen.findByText(ko['profile.error.saveFailed']),
    ).toBeVisible()
    expect(screen.getByRole('textbox', { name: /^닉네임/ })).toHaveValue(
      'yeongpyo',
    )
    // 낙관적 표시가 없다 — 완료 안내도, 새 코드도 없다. 코드는 저장 전 값 그대로다.
    expect(screen.queryByText(ko['profile.saved'])).not.toBeInTheDocument()
    expect(screen.getByText('#184233')).toBeVisible()
    expect(requestsTo('GET', '/v1/users/me/profile')).toHaveLength(1)
  })

  it('다른 계정이 쓰는 닉네임도 중복 확인 없이 저장된다', async () => {
    const { user } = await renderLoadedProfilePage()
    const before = requests.length

    const nickname = screen.getByRole('textbox', { name: /^닉네임/ })
    await user.clear(nickname)
    await user.type(nickname, '아리스')
    // 입력하는 동안 어떤 확인 요청도 나가지 않는다(FR-6 · SC-3).
    expect(requests).toHaveLength(before)
    await user.click(saveButton())

    expect(await screen.findByText(ko['profile.saved'])).toBeVisible()
    expect(requestsTo('PUT', '/v1/users/me/profile')).toHaveLength(1)
  })
})

describe('닉네임 검사 결과', () => {
  it('닉네임 바보짱을 저장해 422로 거절되면 닉네임 칸에 오류 밴드를 보이고 값을 유지한다', async () => {
    const { user } = await renderLoadedProfilePage()

    const nickname = screen.getByRole('textbox', { name: /^닉네임/ })
    await user.clear(nickname)
    // 금칙어 판정은 서버만 한다(ARCH-FDH-128 §6 D-7) — 화면 검증은 통과하는 값이다.
    await user.type(nickname, '바보짱')
    await user.click(saveButton())

    expect(await screen.findByText(ko['funnel.nickname.blocked'])).toBeVisible()
    expect(screen.getByRole('textbox', { name: /^닉네임/ })).toHaveValue(
      '바보짱',
    )
    // 표면 안내와 겹치지 않는다 — 고쳐야 할 것이 하나면 안내도 하나다.
    expect(
      screen.queryByText(ko['profile.error.saveFailed']),
    ).not.toBeInTheDocument()
  })

  it('저장이 422로 거절되면 닉네임 칸에 금칙어와 같은 문구만 보이고 응답의 detail은 보이지 않는다', async () => {
    // AI가 막은 이름도 같은 422로 온다(SPEC-FDH-327-web §2). 어느 층이 막았는지는 화면에 없다.
    server.use(
      http.put('*/v1/users/me/profile', () =>
        HttpResponse.json(
          {
            type: 'nickname-rejected',
            status: 422,
            detail: '차단 층: AI',
            instance: '/v1/users/me/profile',
          },
          { status: 422 },
        ),
      ),
    )
    const { user } = await renderLoadedProfilePage()

    const nickname = screen.getByRole('textbox', { name: /^닉네임/ })
    await user.clear(nickname)
    await user.type(nickname, '아리스')
    await user.click(saveButton())

    expect(await screen.findByText(ko['funnel.nickname.blocked'])).toBeVisible()
    expect(screen.queryByText(/차단 층/)).not.toBeInTheDocument()
    expect(screen.getByRole('textbox', { name: /^닉네임/ })).toHaveValue(
      '아리스',
    )
  })

  it('저장이 400 허용 밖 문자로 거절되면 닉네임 칸에 금칙어와 다른 문구의 오류 밴드를 보인다', async () => {
    // `아리스☆` 같은 값은 화면 검증이 먼저 막아 저장 버튼이 잠긴다(FDH-128) — 400이 화면에 닿는
    // 것은 화면과 서버의 허용 문자 규칙이 갈렸을 때뿐이다. 그 경로를 목으로 세운다.
    server.use(
      http.put('*/v1/users/me/profile', () =>
        HttpResponse.json(
          { type: 'invalid-request', status: 400, instance: '/mock' },
          { status: 400 },
        ),
      ),
    )
    const { user } = await renderLoadedProfilePage()

    const nickname = screen.getByRole('textbox', { name: /^닉네임/ })
    await user.clear(nickname)
    await user.type(nickname, '아리스')
    await user.click(saveButton())

    expect(
      await screen.findByText(ko['funnel.nickname.invalidChars']),
    ).toBeVisible()
    expect(
      screen.queryByText(ko['funnel.nickname.blocked']),
    ).not.toBeInTheDocument()
    expect(screen.getByRole('textbox', { name: /^닉네임/ })).toHaveValue(
      '아리스',
    )
  })

  it('닉네임을 바꾼 지 12시간이 안 돼 429로 거절되면 닉네임 칸에 다시 바꿀 수 있는 시각을 담은 밴드를 보이고 값을 유지한다', async () => {
    // 기기 시간대의 10월 18일 정오 — 테스트가 도는 시간대와 상관없이 표시가 같다.
    const nextChangeAt = new Date(2026, 9, 18, 12, 0).toISOString()
    server.use(
      http.put('*/v1/users/me/profile', () =>
        HttpResponse.json(
          {
            type: 'nickname-change-cooldown',
            status: 429,
            instance: '/v1/users/me/profile',
            nextChangeAt,
          },
          { status: 429 },
        ),
      ),
    )
    const { user } = await renderLoadedProfilePage()

    const nickname = screen.getByRole('textbox', { name: /^닉네임/ })
    await user.clear(nickname)
    await user.type(nickname, 'yeongpyo')
    await user.click(saveButton())

    expect(
      await screen.findByText(
        ko['funnel.nickname.cooldownUntil'].replace(
          '{{time}}',
          '10월 18일 오후 12:00',
        ),
      ),
    ).toBeVisible()
    expect(screen.getByRole('textbox', { name: /^닉네임/ })).toHaveValue(
      'yeongpyo',
    )
    expect(
      screen.queryByText(ko['profile.error.saveFailed']),
    ).not.toBeInTheDocument()
    expect(saveButton()).toBeEnabled()
  })

  it('닉네임 검사를 하지 못해 503으로 막히면 닉네임 칸에 잠시 후 다시 시도하라는 밴드를 보이고 값을 유지한다', async () => {
    const { user } = await renderLoadedProfilePage()

    const nickname = screen.getByRole('textbox', { name: /^닉네임/ })
    await user.clear(nickname)
    // 목이 `검사불가`를 503 `nickname-check-unavailable`로 돌려준다.
    await user.type(nickname, '검사불가')
    await user.click(saveButton())

    expect(
      await screen.findByText(ko['funnel.nickname.checkUnavailable']),
    ).toBeVisible()
    expect(screen.getByRole('textbox', { name: /^닉네임/ })).toHaveValue(
      '검사불가',
    )
    // 503이어도 표면 일시 오류가 아니다 — 막힌 것은 닉네임 검사다.
    expect(
      screen.queryByText(ko['profile.error.saveFailed']),
    ).not.toBeInTheDocument()
    expect(saveButton()).toBeEnabled()
  })

  it('검사 불가 503 뒤 다른 이름으로 저장해 성공하면 안내가 지워지고 저장 안내를 띄운다', async () => {
    const { user } = await renderLoadedProfilePage()

    const nickname = screen.getByRole('textbox', { name: /^닉네임/ })
    await user.clear(nickname)
    await user.type(nickname, '검사불가')
    await user.click(saveButton())
    await screen.findByText(ko['funnel.nickname.checkUnavailable'])

    await user.clear(nickname)
    await user.type(nickname, 'yeongpyo')
    await user.click(saveButton())

    expect(await screen.findByText(ko['profile.saved'])).toBeVisible()
    expect(
      screen.queryByText(ko['funnel.nickname.checkUnavailable']),
    ).not.toBeInTheDocument()
  })
})

describe('닉네임 시도 한도', () => {
  /** 목이 `시도초과`에 싣는 시각 = 지금 + 1시간. 지금을 기기 시간대 10월 22일 14:10으로 고정한다. */
  const TODAY_BAND =
    '닉네임 저장이 여러 번 거절됐어요. 오후 3:10 이후에 다시 시도해 주세요.'

  beforeEach(() => {
    vi.useFakeTimers({ toFake: ['Date'] })
    vi.setSystemTime(new Date(2026, 9, 22, 14, 10))
  })

  afterEach(() => {
    vi.useRealTimers()
  })

  /** 목이 `시도초과`를 429 `nickname-attempts-exceeded`로 돌려준다. */
  async function saveAttemptsExceeded() {
    const rendered = await renderLoadedProfilePage()
    const nickname = screen.getByRole('textbox', { name: /^닉네임/ })
    await rendered.user.clear(nickname)
    await rendered.user.type(nickname, '시도초과')
    await rendered.user.click(saveButton())
    await screen.findByText(TODAY_BAND)
    return rendered
  }

  it('시도 한도 429로 거절되면 닉네임 칸에 오늘 다시 시도할 수 있는 시각만 담은 밴드를 보이고 값을 유지하며 저장 버튼이 켜져 있다', async () => {
    await saveAttemptsExceeded()

    expect(screen.getByText(TODAY_BAND)).toBeVisible()
    expect(screen.getByRole('textbox', { name: /^닉네임/ })).toHaveValue(
      '시도초과',
    )
    expect(
      screen.queryByText(ko['profile.error.saveFailed']),
    ).not.toBeInTheDocument()
    expect(saveButton()).toBeEnabled()
  })

  it('시도 한도 안내가 뜬 뒤 닉네임 칸을 고쳐도 안내가 그대로 남는다', async () => {
    const { user } = await saveAttemptsExceeded()

    await user.type(screen.getByRole('textbox', { name: /^닉네임/ }), '다')

    expect(screen.getByRole('textbox', { name: /^닉네임/ })).toHaveValue(
      '시도초과다',
    )
    expect(screen.getByText(TODAY_BAND)).toBeVisible()
  })

  it('시도 한도 안내 뒤 닉네임을 저장된 이름으로 되돌리고 성별을 바꿔 저장하면 요청이 가고 안내가 지워지며 저장 안내를 띄운다', async () => {
    const { user } = await saveAttemptsExceeded()

    const nickname = screen.getByRole('textbox', { name: /^닉네임/ })
    await user.clear(nickname)
    await user.type(nickname, 'meowing')
    await user.click(
      screen.getByRole('radio', { name: ko['profile.gender.female'] }),
    )
    await user.click(saveButton())

    expect(await screen.findByText(ko['profile.saved'])).toBeVisible()
    expect(screen.queryByText(TODAY_BAND)).not.toBeInTheDocument()
    const puts = requestsTo('PUT', '/v1/users/me/profile')
    expect(puts).toHaveLength(2)
    expect(puts[1]?.body).toStrictEqual({
      nickname: 'meowing',
      gender: 'FEMALE',
      countryCode: 'KR',
    })
  })

  it('시도 한도 안내가 뜬 뒤 표시 언어를 en으로 바꾸면 안내가 en 문구로 바뀌고 시각은 같다', async () => {
    await saveAttemptsExceeded()

    await act(async () => {
      await i18n.changeLanguage('en')
    })

    // 영어 시각의 좁은 공백은 기본 정규화가 보통 공백으로 맞춘다.
    expect(
      await screen.findByText(
        'Your nickname was rejected several times. Try again after 3:10 PM.',
      ),
    ).toBeVisible()
    expect(screen.queryByText(TODAY_BAND)).not.toBeInTheDocument()
    await act(async () => {
      await i18n.changeLanguage('ko')
    })
  })
})

describe('생년월일', () => {
  it('생년월일 2001-04-16은 값이 보이지만 입력할 수 없고 고객센터 문의 안내가 붙는다', async () => {
    await renderLoadedProfilePage()

    const birthDate = screen.getByLabelText(/^생년월일/)
    expect(birthDate).toHaveValue('2001.04.16')
    expect(birthDate).toBeDisabled()
    expect(screen.getByText(ko['profile.field.birthDateLocked'])).toBeVisible()
  })
})

/**
 * 성별·국가 — 케이스 17~20 (→FR-7 · FR-11).
 *
 * 둘 다 비울 수 없는 값이다(SD-7) — 새 서버는 비운 저장을 400으로 거부하므로(ARCH §6 LD-7)
 * 지우기 수단이 화면에 남아 있으면 사용자가 거부될 요청을 만들 수 있다.
 */
describe('성별·국가', () => {
  it('성별 선택란에 지우기 수단이 없다', async () => {
    await renderLoadedProfilePage()

    // 성별은 셋 중 하나를 고르는 라디오 묶음이다 — 고르지 않은 상태로 되돌리는 항목이 없다.
    // Astryx의 지우기 버튼은 이름에 라벨을 싣는다(`Clear 성별`) — 그런 버튼도 없어야 한다.
    const gender = screen.getByRole('radiogroup', { name: /^성별/ })
    expect(within(gender).getAllByRole('radio')).toHaveLength(3)
    expect(screen.queryAllByRole('button', { name: /성별/ })).toStrictEqual([])
  })

  it('국가 선택란에 지우기 수단이 없다', async () => {
    await renderLoadedProfilePage()

    // 검색이 달린 선택란은 여는 버튼이 콤보박스가 아니라 평범한 버튼이다 — 라벨을 이름에 담은
    // 버튼은 그 여는 버튼 하나뿐이어야 한다.
    const buttons = screen.getAllByRole('button', { name: /국가/ })
    expect(buttons).toHaveLength(1)
    expect(buttons[0]).toHaveAttribute('aria-haspopup', 'listbox')
  })

  it('국가 목록의 맨 앞 항목이 응답 안 함이다', async () => {
    const { user } = await renderLoadedProfilePage()

    await user.click(screen.getByRole('button', { name: /^국가/ }))

    const options = within(await screen.findByRole('listbox')).getAllByRole(
      'option',
    )
    expect(options[0]).toHaveTextContent(ko['profile.country.unknown'])
  })

  it('가입이 채운 성별 응답 안 함과 국가 대한민국은 직접 고른 값과 같은 모양으로 구분 표시 없이 보인다', async () => {
    // 가입 때 성별을 건너뛰면 서버가 `OTHER`를, 국가는 브라우저 로캘로 `KR`을 채운다(FDH-128 SD-25).
    // 화면은 그 사실을 모른다 — 응답에 출처 필드가 없고, 있어서도 안 된다(FR-7).
    server.use(
      http.get('*/v1/users/me/profile', () =>
        HttpResponse.json(profileResponse({ gender: 'OTHER' })),
      ),
    )
    await renderLoadedProfilePage()

    const gender = screen.getByRole('radio', {
      name: ko['profile.gender.other'],
    })
    const country = screen.getByRole('button', { name: /^국가/ })
    // 고른 값에는 항목 이름만 있다 — 「자동」 같은 꼬리표도, 따로 붙은 설명도 없다.
    expect(gender).toBeChecked()
    expect(country).toHaveTextContent(/^대한민국$/)
    expect(gender).not.toHaveAttribute('aria-describedby')
    expect(country).not.toHaveAttribute('aria-describedby')
  })
})

describe('보호 라우트', () => {
  it('비로그인으로 직접 진입하면 메인으로 되돌리고 프로필을 조회하지 않는다', async () => {
    // 목 기본값이 비로그인이라 부팅 refresh가 401로 끝난다.
    const { router } = await renderApp({ initialPath: '/profile' })

    await waitFor(() => {
      expect(router.state.location.pathname).toBe('/')
    })
    expect(
      screen.queryByRole('heading', { name: ko['profile.title'] }),
    ).not.toBeInTheDocument()
    expect(
      requests.filter((request) => request.path === '/v1/users/me/profile'),
    ).toHaveLength(0)
  })
})
