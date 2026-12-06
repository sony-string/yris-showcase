import { describe, expect, it } from 'vitest'
import ko from '@/locales/ko.json'
import en from '@/locales/en.json'

/**
 * 번들은 SPEC-FDH-28-auth-fe §9 문구 표의 **기계 반영본**이다 — 표에 없는 키를 번들에만
 * 추가하지 않는다(§3.7). 케이스 36.
 *
 * 키 집합이 갈리면 한쪽 언어에서 키 문자열이 그대로 화면에 노출된다. 폴백(`fallbackLng: 'en'`)이
 * 그 사고를 **가려 주기 때문에** 더 위험하다 — ko에만 있는 키는 en에서 조용히 영어가 아니라
 * 한국어로 나오고, 아무도 못 본 채 배포된다.
 */

const koEntries = Object.entries(ko as Record<string, string>)
const enEntries = Object.entries(en as Record<string, string>)

/** `{{count}}` 같은 보간 자리표시자 — 한쪽에만 있으면 그 언어에서 값이 사라진다. */
function interpolations(value: string): string[] {
  return [...value.matchAll(/\{\{(\w+)\}\}/g)].map((match) => match[1]).sort()
}

/**
 * 한국어에만 쓰는 보간 자리 — 영어 문구는 이 값을 받지 않는다. 검색어·작품명 뒤 조사 「로/으로」와
 * 챗봇 첫 강조 질문 틀의 「이랑/랑」·「이/가」는 그 끝 글자로 고르는 한국어 문법이라 영어에 짝이 없다.
 */
const KO_ONLY_INTERPOLATIONS: Record<string, readonly string[]> = {
  'cowatch.lobby.empty.filteredWithQuery': ['ro'],
  'cowatch.lobby.shelf.createWith': ['ro'],
  'chat.nudge.question.character-graph': ['rang', 'ga'],
  'chat.nudge.question.world-memo': ['ga'],
  // 티어표 마지막 이동 줄·드래그 낭독의 작품명 뒤 「을/를」, 회원 댓글 칸의 닉네임 뒤 「으로/로」.
  'tierList.activity.toTier': ['eul'],
  'tierList.activity.toUnranked': ['eul'],
  'tierList.dnd.start': ['eul'],
  'tierList.dnd.endTier': ['eul'],
  'tierList.dnd.endUnranked': ['eul'],
  'tierList.comment.asMember': ['ro'],
}

function withoutKoOnly(key: string, names: string[]): string[] {
  const koOnly = KO_ONLY_INTERPOLATIONS[key] ?? []
  return names.filter((name) => !koOnly.includes(name))
}

describe('locales', () => {
  it('ko와 en의 키 집합이 같다', () => {
    expect(Object.keys(ko).sort()).toStrictEqual(Object.keys(en).sort())
  })

  it('빈 값을 가진 키가 없다', () => {
    const empty = [...koEntries, ...enEntries]
      .filter(([, value]) => value.trim() === '')
      .map(([key]) => key)

    expect(empty).toStrictEqual([])
  })

  it('같은 키의 보간 자리표시자가 두 언어에서 일치한다', () => {
    const mismatched = koEntries
      .filter(
        ([key, value]) =>
          withoutKoOnly(key, interpolations(value)).join() !==
          interpolations((en as Record<string, string>)[key] ?? '').join(),
      )
      .map(([key]) => key)

    expect(mismatched).toStrictEqual([])
  })

  it('§9 문구 표의 도메인을 빠짐없이 담는다', () => {
    const domains = new Set(
      Object.keys(ko).map((key) => key.split('.')[0] ?? key),
    )

    // `common`·`auth`·`account`·`policy`·`sync`는 §3.7이 못박은 키 규약의 도메인이고,
    // `profile`·`progress`는 각각 FR-18~20·FDH-106 공급분이다.
    expect([...domains]).toEqual(
      expect.arrayContaining([
        'common',
        'auth',
        'account',
        'policy',
        'sync',
        'profile',
        'progress',
      ]),
    )
  })

  it('구현이 FDH-106인 동기화·진행도 문구까지 이 슬라이스가 공급한다', () => {
    const suppliedForOthers = Object.keys(ko).filter(
      (key) => key.startsWith('sync.') || key.startsWith('progress.'),
    )

    // 문구 정본의 자리는 §9 한 곳이다(D-56) — 소비 슬라이스가 자기 번들을 따로 만들지 않는다.
    expect(suppliedForOthers).toContain('sync.done.skipped')
    expect(suppliedForOthers).toContain('progress.error.episodeUnavailable')
  })

  it('가입 퍼널 문구 표의 키를 양쪽 언어가 빠짐없이 담는다', () => {
    // SPEC-FDH-128-fe §9 신설·변경분(케이스 50). 표에 있는데 번들에 없으면 화면에 키 문자열이
    // 그대로 뜨고, 폴백(`fallbackLng: 'en'`)이 그 사고를 가려 준다.
    const funnelKeys = [
      'auth.consent.birthDateNote',
      'auth.consent.laterNote',
      'auth.error.underage',
      'funnel.intro.title',
      'funnel.intro.description',
      'funnel.intro.start',
      'funnel.intro.later',
      'funnel.step',
      'funnel.skip',
      'funnel.back',
      'funnel.gender.title',
      'funnel.gender.description',
      'funnel.gender.next',
      'funnel.nickname.title',
      'funnel.nickname.description',
      'funnel.nickname.codeHint',
      'funnel.nickname.preview',
      'funnel.nickname.submit',
      'funnel.nickname.blocked',
      'funnel.nickname.cooldown',
      'funnel.nickname.cooldownUntil',
      'funnel.nickname.attemptsExceeded',
      'funnel.nickname.attemptsExceededUntil',
      'funnel.nickname.attemptsExceededUntilDay',
      'funnel.nickname.checkUnavailable',
      'funnel.nickname.invalidChars',
      'funnel.nickname.digitsOnly',
      'funnel.nickname.tooLong',
      'funnel.nickname.nameUnavailable',
      'funnel.complete.title',
      'funnel.complete.description',
      'funnel.complete.skippedNote',
      'funnel.complete.submit',
      'profile.field.nickname',
      'profile.field.nicknamePlaceholder',
      'profile.field.birthDateLocked',
      'profile.country.unknown',
      'account.menu',
    ]

    expect(Object.keys(ko)).toEqual(expect.arrayContaining(funnelKeys))
    expect(Object.keys(en)).toEqual(expect.arrayContaining(funnelKeys))
  })

  it('프로필 3구역·이탈 확인 문구 표의 키를 양쪽 언어가 빠짐없이 담는다', () => {
    // SPEC-FDH-209-web §5 신설분. 로그인 수단 문구는 `provider` 값을 소문자로 바꿔 찾으므로
    // (D-43) 계약의 세 값이 모두 있어야 한다.
    const profileKeys = [
      'profile.section.account',
      'profile.section.profile',
      'profile.section.manage',
      'profile.field.name',
      'profile.field.email',
      'profile.field.loginMethod',
      'profile.provider.google',
      'profile.provider.kakao',
      'profile.provider.naver',
      'profile.leave.title',
      'profile.leave.body',
      'profile.leave.stay',
      'profile.leave.leave',
      'profile.subtitle',
      'profile.field.birthDateLabel',
      'profile.field.statsHint',
      'profile.field.nicknameCodeNote',
      'profile.note.choices',
      'profile.note.language',
      'profile.manage.logoutDescription',
    ]

    expect(Object.keys(ko)).toEqual(expect.arrayContaining(profileKeys))
    expect(Object.keys(en)).toEqual(expect.arrayContaining(profileKeys))
  })

  it('가입 퍼널이 걷어낸 키가 번들에 남지 않는다', () => {
    // §9의 (삭제) 행. 남아 있으면 지워진 화면의 문구가 번역 대상으로 계속 따라다닌다.
    const removedKeys = [
      'auth.consent.profileSection',
      'profile.field.language',
      'profile.field.languageAutoDetected',
      // 성별·국가는 비울 수 없게 되어 「선택사항」 안내가 사실과 어긋난다(FDH-209 SD-7).
      'profile.optionalNote',
    ]

    expect(Object.keys(ko).filter((key) => removedKeys.includes(key))).toEqual(
      [],
    )
    expect(Object.keys(en).filter((key) => removedKeys.includes(key))).toEqual(
      [],
    )
  })

  it('회차 추론 문구는 PRD-FDH-112 §6 표 문장을 두 언어가 그대로 담는다', () => {
    // SPEC-FDH-112-web §3.7 — 값은 PRD 표 그대로, 자리표시는 i18next 보간(`{{n}}`)으로.
    // 폴백이 빠진 키를 가려 주므로 대표 문장을 값까지 못박는다.
    // 진입 탭과 첫 방문 말풍선(SD-24) — 옛 글자 진입점 「앗, 어디까지 봤더라?」는 없앴다.
    expect(ko).not.toHaveProperty(['recall.trigger'])
    expect(en).not.toHaveProperty(['recall.trigger'])
    expect(ko['recall.tab.pick']).toBe('회차 직접 고르기')
    expect(ko['recall.tab.pickShort']).toBe('직접 고르기')
    expect(en['recall.tab.pick']).toBe('Pick an episode')
    expect(ko['recall.tab.scene']).toBe('장면으로 찾기')
    expect(en['recall.tab.scene']).toBe('Find by scene')
    expect(ko['recall.coachmark.title']).toBe(
      '장면만 적어도 회차를 찾아드려요!',
    )
    expect(en['recall.coachmark.title']).toBe(
      "Just describe a scene and we'll find the episode!",
    )
    expect(ko['recall.coachmark.hint']).toBe(
      '어디까지 봤는지 기억 안 나면 눌러보세요',
    )
    expect(ko['recall.coachmark.hintSide']).toBe(
      '기억이 안 나면 「장면으로 찾기」 탭을 눌러보세요',
    )
    expect(en['recall.coachmark.hintSide']).toBe(
      'Can\'t remember? Tap "Find by scene"',
    )
    expect(ko['recall.coachmark.close']).toBe('안내 닫기')
    expect(ko['recall.quota']).toBe('오늘 남은 대화 {{n}} / 5')
    expect(en['recall.quota']).toBe('Chats left today: {{n}} / 5')
    expect(ko['recall.notice.quotaExhausted']).toBe(
      '사용 가능한 대화 5회를 모두 사용했어요. {{t}} 뒤 다시 충전돼요.',
    )
    expect(ko['recall.candidate']).toBe('시즌 {{s}} · {{e}}화')
    expect(en['recall.candidate']).toBe('Season {{s}} · Episode {{e}}')
    // [대화 초기화]와 확인 띠(SD-19).
    expect(ko['recall.reset']).toBe('대화 초기화')
    expect(en['recall.reset']).toBe('Reset chat')
    expect(ko['recall.reset.body']).toBe(
      '지금 대화가 사라져요. 새 대화에서 답을 받으면 오늘 남은 대화가 1 줄어요.',
    )
    expect(en['recall.reset.body']).toBe(
      "This chat will be cleared. Your first answer in the new chat uses 1 of today's chats.",
    )
    expect(ko['recall.reset.title']).toBe('대화를 초기화할까요?')
    expect(en['recall.reset.title']).toBe('Reset this chat?')
    expect([ko['recall.reset.cancel'], ko['recall.reset.confirm']]).toEqual([
      '취소',
      '초기화',
    ])
    expect([en['recall.reset.cancel'], en['recall.reset.confirm']]).toEqual([
      'Cancel',
      'Reset',
    ])
    const recallKeys = Object.keys(ko).filter((key) =>
      key.startsWith('recall.'),
    )
    expect(recallKeys).toHaveLength(43)
    expect(Object.keys(en).filter((key) => key.startsWith('recall.'))).toEqual(
      recallKeys,
    )
  })

  it('닉네임 시도 한도 문구 키 셋은 ko·en 둘 다 있고 자리표시가 같다', () => {
    // SPEC-FDH-327-web §3.4 — 시안 그대로 확정한 문장이라 값까지 못박는다. 날짜 말(`{{day}}`)은
    // ko에선 시각 앞, en에선 시각 뒤에 온다.
    const koBundle = ko as Record<string, string>
    const enBundle = en as Record<string, string>
    expect(koBundle['funnel.nickname.attemptsExceeded']).toBe(
      '닉네임 저장이 여러 번 거절됐어요. 잠시 후 다시 시도해 주세요.',
    )
    expect(enBundle['funnel.nickname.attemptsExceeded']).toBe(
      'Your nickname was rejected several times. Please try again in a moment.',
    )
    expect(koBundle['funnel.nickname.attemptsExceededUntil']).toBe(
      '닉네임 저장이 여러 번 거절됐어요. {{time}} 이후에 다시 시도해 주세요.',
    )
    expect(enBundle['funnel.nickname.attemptsExceededUntil']).toBe(
      'Your nickname was rejected several times. Try again after {{time}}.',
    )
    expect(koBundle['funnel.nickname.attemptsExceededUntilDay']).toBe(
      '닉네임 저장이 여러 번 거절됐어요. {{day}} {{time}} 이후에 다시 시도해 주세요.',
    )
    expect(enBundle['funnel.nickname.attemptsExceededUntilDay']).toBe(
      'Your nickname was rejected several times. Try again after {{time}} {{day}}.',
    )
    for (const key of [
      'funnel.nickname.attemptsExceeded',
      'funnel.nickname.attemptsExceededUntil',
      'funnel.nickname.attemptsExceededUntilDay',
    ]) {
      expect(interpolations(koBundle[key] ?? '')).toStrictEqual(
        interpolations(enBundle[key] ?? ''),
      )
    }
  })

  it('평면 키 규약을 지킨다 — 중첩 객체가 없다', () => {
    // `keySeparator: false`가 전제다. `account.withdraw`(문자열)와 `account.withdraw.title`이
    // 공존해야 해서 중첩 JSON으로는 애초에 표현되지 않는다(§3.7).
    const nested = [...koEntries, ...enEntries]
      .filter(([, value]) => typeof value !== 'string')
      .map(([key]) => key)

    expect(nested).toStrictEqual([])
  })
})
