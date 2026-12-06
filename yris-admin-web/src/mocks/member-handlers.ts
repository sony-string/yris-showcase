import { HttpResponse, http } from 'msw'
import type { RequestHandler } from 'msw'
import { currentMockAccountId } from '@/mocks/session-state'
import { MEMBER_SEARCH_BYS } from '@/schemas/members'
import type {
  MemberDetail,
  MemberRow,
  MemberSearchBy,
  NicknameChange,
} from '@/schemas/members'

/**
 * 어드민 회원 관리 목 (계약 정본은 ARCH-FDH-294 §5 · 규칙 정본은 SPEC-FDH-294-admin-be §2·§3).
 *
 * **목이 곧 계약 예시다.** 경로·필드·슬러그를 ARCH §5 철자 그대로 쓰고, 서버와 같은 규칙으로 돈다:
 * 탈퇴 회원 제외 · 가입일 내림차순 · 닉네임 소문자 부분 일치 · 이메일 소문자 정확 일치 · 회원
 * 식별번호는 정식 UUID 표기만 정확 일치(아니면 400이 아니라 0건) · 본문 위반 400 · 같은 닉네임 400 ·
 * 형식 400 · 기대값 비교 409. 목이 느슨하면 화면이 dev 에서만 도는 경로를 갖게 된다.
 *
 * 변경은 목 안의 값을 실제로 고치고 기록 한 줄을 맨 앞에 붙인다. 새 식별 코드는 `052781`부터 정해진
 * 순서로 낸다 — 테스트가 응답 코드를 글자로 단언할 수 있어야 한다.
 *
 * 실서버(FDH-296) 응답 모양도 그대로 흉내 낸다:
 * - 시각(`joinedAt`·`changedAt`)은 Java `Instant` 직렬화라 소수 초가 없거나 3자리·6자리다.
 * - 오류 `detail`은 서버 문구 그대로다(400 `"<칸> is invalid"` 등). 화면은 `detail`로 가르지 않는다.
 * - 식별 코드가 5번 겹치면 500이고, 그 본문은 `type` 없는 Spring 기본 오류 본문이다.
 */

interface MockMember extends Omit<MemberDetail, 'nicknameChanges'> {
  /** 정렬 동률을 가르는 내부 id(`users.id`) — 응답에는 싣지 않는다. */
  id: number
  withdrawn: boolean
  nicknameChanges: NicknameChange[]
}

/** 상세 대상 — SPEC §4 목 기본값. */
export const MOCK_GILDONG_UID = '0199a3c7-5b2e-7f10-8d64-3e9f1a7c2b58'
/** 검색용 회원. */
export const MOCK_ARIS_UID = '01999a4e-7c3b-7d21-9f40-2b6c1e8a5d07'
/** 탈퇴한 회원 — 목록·검색에서 빠지고 상세·변경은 404 `member-withdrawn`이다(SD-9). */
export const MOCK_WITHDRAWN_UID = '0199b2d0-4e1f-7a32-9c11-6f2e8d4a7b90'

/**
 * Java `Instant`처럼 소수 초를 붙인다 — 실서버는 `timestamptz`의 마이크로초까지 싣고, 0인 자리는
 * 3자리 묶음으로 떨군다. `fraction`은 붙일 숫자 그대로다(빈 값이면 소수 초 없음).
 */
function instantText(at: Date, fraction: string) {
  const base = at.toISOString().replace(/\.\d{3}Z$/, '')
  return fraction === '' ? `${base}Z` : `${base}.${fraction}Z`
}

/** 지금 시각을 마이크로초 6자리로 — 변경 기록 시각(`created_at`)의 실서버 모양이다. */
function serverNow() {
  const now = new Date()
  return instantText(
    now,
    `${String(now.getMilliseconds()).padStart(3, '0')}417`,
  )
}

/** 표시가 로컬 시각이라 기록 시각도 로컬 기준으로 만든다 — 시간대가 달라도 같은 글자로 읽힌다. */
function localIso(
  year: number,
  month: number,
  day: number,
  hour: number,
  minute: number,
) {
  return instantText(new Date(year, month - 1, day, hour, minute), '412907')
}

/** 가입 시각 — 소수 초 자릿수를 행마다 돌려 세 모양(없음·3자리·6자리)이 한 쪽에 섞이게 한다. */
function joinedAtOf(date: string, index: number) {
  const fraction = ['', '250', '250731'][index % 3]
  return instantText(new Date(`${date}T03:00:00Z`), fraction)
}

function fillerUid(index: number) {
  return `01990000-0000-7000-8000-${String(index).padStart(12, '0')}`
}

/**
 * 가입일 최신순 45명(활성) — 1A 시안의 20명이 첫 쪽이다.
 *
 * 닉네임 검토 목(`nickname-review-handlers.ts`)이 이 회원들의 지금 닉네임을 그대로 읽는다. 둘째 쪽의
 * `Phantom`·`나쁜말닉네임`은 그 목의 판정 사례라 이 이름이다 — 검토 행을 눌러 온 상세가 같은
 * 회원을 보여야 한다.
 */
const ACTIVE_SEED: [string, string, string][] = [
  ['아리스', '184233', '2026-10-01'],
  ['아리스Aris', '000123', '2026-09-28'],
  ['하늘다람쥐', '031876', '2026-09-27'],
  ['Bob', '240917', '2026-09-20'],
  ['모모', '410552', '2026-09-19'],
  ['길동01012345678', '507311', '2026-09-12'],
  ['nightowl', '090311', '2026-09-10'],
  ['새벽감성', '772045', '2026-09-07'],
  ['Lumi', '318604', '2026-09-05'],
  ['감자튀김', '005921', '2026-09-03'],
  ['별빛산책', '625830', '2026-09-01'],
  ['CloudNine', '118274', '2026-08-30'],
  ['고양이발바닥', '903146', '2026-08-28'],
  ['초코우유', '257719', '2026-08-25'],
  ['Tango', '480065', '2026-08-24'],
  ['여름바다', '036952', '2026-08-21'],
  ['pixelcat', '774108', '2026-08-19'],
  ['달빛라디오', '561293', '2026-08-17'],
  ['민트초코', '209487', '2026-08-14'],
  ['orbit7', '345690', '2026-08-12'],
  ['봄비', '612034', '2026-08-10'],
  ['Sunny', '087412', '2026-08-08'],
  ['구름빵', '439201', '2026-08-05'],
  ['milkyway', '150398', '2026-08-03'],
  ['단풍잎', '826745', '2026-08-01'],
  ['Phantom', '301956', '2026-07-29'],
  ['호두과자', '574830', '2026-07-27'],
  ['bluebird', '962017', '2026-07-25'],
  ['나쁜말닉네임', '048563', '2026-07-22'],
  ['Nova', '713290', '2026-07-20'],
  ['바닐라라떼', '265184', '2026-07-18'],
  ['kiwi', '590427', '2026-07-15'],
  ['은하수', '134076', '2026-07-13'],
  ['Maple', '807359', '2026-07-11'],
  ['도토리', '462981', '2026-07-08'],
  ['Comet', '029734', '2026-07-06'],
  ['사과나무', '685102', '2026-07-04'],
  ['lemon', '371846', '2026-07-01'],
  ['해바라기', '918263', '2026-06-28'],
  ['Juno', '243570', '2026-06-26'],
  ['파도소리', '506817', '2026-06-24'],
  ['Pebble', '157928', '2026-06-21'],
  ['눈사람', '820346', '2026-06-19'],
  ['Ollie', '394051', '2026-06-17'],
  ['첫눈', '671209', '2026-06-15'],
]

function createMembers(): MockMember[] {
  const active = ACTIVE_SEED.map(([nickname, code, date], index) => {
    const base: MockMember = {
      id: 1000 - index,
      uid: fillerUid(index + 1),
      nickname,
      nicknameCode: code,
      joinedAt: joinedAtOf(date, index),
      provider: 'GOOGLE',
      email: `member${index + 1}@example.com`,
      // 인증 안 된 이메일도 섞는다 — 배지 두 갈래가 목만으로 보인다.
      emailVerified: index % 7 !== 3,
      withdrawn: false,
      nicknameChanges: [],
    }
    if (nickname === '아리스') {
      return {
        ...base,
        uid: MOCK_ARIS_UID,
        email: 'yris.user@gmail.com',
        emailVerified: true,
        // 어드민이 두 번 바꾼 회원(US-2.4) — 사이의 「산들바람 → 아리스01098765432」는 회원 본인
        // 변경이라 기록에 없다.
        nicknameChanges: [
          {
            actorName: 'admin-example',
            changedAt: localIso(2026, 10, 8, 16, 40),
            beforeNickname: '아리스01098765432',
            beforeNicknameCode: '552190',
            afterNickname: '아리스',
            afterNicknameCode: '184233',
            reason: '전화번호 포함',
          },
          {
            actorName: 'admin-example2',
            changedAt: localIso(2026, 10, 2, 14, 30),
            beforeNickname: '하늘이실명',
            beforeNicknameCode: '330981',
            afterNickname: '산들바람',
            afterNicknameCode: '771204',
            reason: '실명 포함',
          },
        ],
      }
    }
    if (nickname === '길동01012345678') {
      return {
        ...base,
        uid: MOCK_GILDONG_UID,
        email: 'gildong.yris@gmail.com',
        emailVerified: true,
      }
    }
    return base
  })

  const withdrawn: MockMember = {
    id: 1001,
    uid: MOCK_WITHDRAWN_UID,
    // 「아리」 검색에 걸릴 이름이다 — 탈퇴 제외가 깨지면 검색 결과가 늘어난다.
    nickname: '아리아',
    nicknameCode: '620114',
    joinedAt: '2026-10-03T03:00:00.000731Z',
    provider: 'GOOGLE',
    email: 'left.user@gmail.com',
    emailVerified: true,
    withdrawn: true,
    nicknameChanges: [],
  }

  return [...active, withdrawn]
}

/** 새 식별 코드를 내는 순서 — 첫 변경은 `052781`이다(SPEC §3.2). */
const ISSUED_CODES = ['052781', '663920', '118405', '940263', '307518']

let members = createMembers()
let issuedCount = 0
let changeCount = 0

/** 테스트 간 격리 — 변경이 목 상태를 실제로 고치므로 파일·테스트마다 초기 상태에서 시작한다. */
export function resetMemberMocks(): void {
  members = createMembers()
  issuedCount = 0
  changeCount = 0
}

function find(uid: string): MockMember | undefined {
  const key = uid.toLowerCase()
  return members.find((member) => member.uid === key)
}

/**
 * 회원 본인이 프로필 화면에서 닉네임을 바꾼 것처럼 — 어드민 기록은 남지 않고, 코드는 본인 변경
 * 규칙대로 새로 정해진다(SD-8 · 케이스 49).
 */
export function setMockMemberNickname(
  uid: string,
  nickname: string,
  nicknameCode = '771204',
): void {
  const member = find(uid)
  if (!member) throw new Error(`목에 없는 회원: ${uid}`)
  member.nickname = nickname
  member.nicknameCode = nicknameCode
}

/** 회원이 탈퇴한 것처럼 — 목록·검색에서 빠지고 상세·변경은 404 `member-withdrawn`이다. */
export function withdrawMockMember(uid: string): void {
  const member = find(uid)
  if (!member) throw new Error(`목에 없는 회원: ${uid}`)
  member.withdrawn = true
}

/** 지금까지 성공한 어드민 닉네임 변경 수 — 두 번 바뀌지 않았는지를 본다(케이스 54). */
export function mockMemberChangeCount(): number {
  return changeCount
}

/** 지금 목 상태의 회원 값 — 테스트가 목이 실제로 바뀌었는지 볼 때 쓴다. */
export function mockMemberNickname(
  uid: string,
): { nickname: string; nicknameCode: string } | undefined {
  const member = find(uid)
  return member
    ? { nickname: member.nickname, nicknameCode: member.nicknameCode }
    : undefined
}

/**
 * 시드 닉네임으로 그 회원의 식별번호를 찾는다 — 다른 목이 시드 회원을 가리킬 때 쓴다. 지금 목 상태가
 * 아니라 처음 시드 기준이라, 테스트가 닉네임을 바꾼 뒤에도 같은 회원을 가리킨다.
 */
export function seedMemberUid(nickname: string): string {
  const member = createMembers().find((seed) => seed.nickname === nickname)
  if (!member) throw new Error(`시드에 없는 회원: ${nickname}`)
  return member.uid
}

/**
 * 다른 목이 읽는 회원 한 명의 지금 모습 — 닉네임 검토 목이 쓴다. 실서버에서는 두 화면이 같은 회원
 * 표를 읽으므로, 목도 닉네임을 따로 들지 않고 여기서 읽는다(상세에서 바꾸면 검토 행도 따라 바뀐다).
 *
 * `lastAdminChange`는 어드민 변경 기록의 맨 앞 줄이다 — 회원 본인 변경은 기록에 없다.
 */
export function mockMemberSnapshot(uid: string):
  | {
      nickname: string
      nicknameCode: string
      withdrawn: boolean
      lastAdminChange: { actorName: string; changedAt: string } | null
    }
  | undefined {
  const member = find(uid)
  if (!member) return undefined
  const last = member.nicknameChanges.at(0)
  return {
    nickname: member.nickname,
    nicknameCode: member.nicknameCode,
    withdrawn: member.withdrawn,
    lastAdminChange: last
      ? { actorName: last.actorName, changedAt: last.changedAt }
      : null,
  }
}

function problem(status: number, type: string, detail: string) {
  // `detail`은 진단용 영문이다 — 화면은 이것을 그리지 않는다.
  return HttpResponse.json({ type, title: type, status, detail }, { status })
}

/** 본문 칸 위반 — 서버 문구 `"<칸> is invalid"`(admin-api `MemberException.invalidRequest`). */
function invalidRequest(field: string) {
  return problem(400, 'invalid-request', `${field} is invalid`)
}

function memberNotFound() {
  return problem(404, 'member-not-found', 'member not found')
}

function memberWithdrawn() {
  return problem(404, 'member-withdrawn', 'member is withdrawn')
}

/** 두 POST는 JSON 본문만 받는다 — 다른 형식은 415 `invalid-request`(CSRF 방어). */
function unsupportedMediaType() {
  return problem(415, 'invalid-request', 'Content-Type is not supported.')
}

/**
 * 처리하지 못한 500 — `type` 슬러그가 없는 Spring 기본 오류 본문이다(데이터 불변식 위반·식별 코드
 * 5회 겹침). 화면은 이것을 «결과 모름»으로 다룬다.
 */
export function springDefaultError(path: string) {
  return HttpResponse.json(
    {
      timestamp: new Date().toISOString(),
      status: 500,
      error: 'Internal Server Error',
      path,
    },
    { status: 500 },
  )
}

/** 정식 UUID 표기 — admin-be §3.1. */
const UUID_PATTERN =
  /^[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}$/

/** 닉네임 형식 — core-api `ProfileUpdateRequest`와 같은 글자(admin-be §3.4, SD-4). */
const NICKNAME_PATTERN = /^(?=.*[가-힣A-Za-z])[가-힣A-Za-z0-9]{1,20}$/

const EXPECTED_CODE_PATTERN = /^[0-9]{6}$/

/** 검색어 상한 — `user_email.email` 칸 폭(admin-be §3.1). */
const QUERY_MAX_LENGTH = 320

const REASON_MAX_LENGTH = 200

function isJsonRequest(request: Request) {
  return (
    request.headers
      .get('content-type')
      ?.toLowerCase()
      .startsWith('application/json') ?? false
  )
}

async function readJson(request: Request): Promise<unknown> {
  try {
    return await request.json()
  } catch {
    return undefined
  }
}

function isRecord(value: unknown): value is Record<string, unknown> {
  return typeof value === 'object' && value !== null && !Array.isArray(value)
}

type SearchBody =
  | { ok: true; by: MemberSearchBy; q: string; page: number; size: number }
  | { ok: false; field: string }

/** 검색 본문 검사 — admin-be §3.1 표 순서대로, 첫 위반 칸만 낸다. */
function readSearchBody(raw: unknown): SearchBody {
  if (!isRecord(raw)) return { ok: false, field: 'body' }

  let by: MemberSearchBy = 'nickname'
  if (raw.by !== undefined && raw.by !== null) {
    if (typeof raw.by !== 'string') return { ok: false, field: 'by' }
    const value = raw.by.trim()
    if (value !== '') {
      if (!(MEMBER_SEARCH_BYS as readonly string[]).includes(value)) {
        return { ok: false, field: 'by' }
      }
      by = value as MemberSearchBy
    }
  }

  let q = ''
  if (raw.q !== undefined && raw.q !== null) {
    if (typeof raw.q !== 'string') return { ok: false, field: 'q' }
    q = raw.q.trim()
    if (q.length > QUERY_MAX_LENGTH) return { ok: false, field: 'q' }
  }

  let page = 1
  if (raw.page !== undefined && raw.page !== null) {
    if (!Number.isInteger(raw.page) || (raw.page as number) < 1) {
      return { ok: false, field: 'page' }
    }
    page = raw.page as number
  }

  let size = 20
  if (raw.size !== undefined && raw.size !== null) {
    const value = raw.size
    if (
      !Number.isInteger(value) ||
      (value as number) < 1 ||
      (value as number) > 100
    ) {
      return { ok: false, field: 'size' }
    }
    size = value as number
  }

  return { ok: true, by, q, page, size }
}

function matches(member: MockMember, by: MemberSearchBy, q: string) {
  if (q === '') return true
  const needle = q.toLowerCase()
  switch (by) {
    case 'nickname':
      return member.nickname.toLowerCase().includes(needle)
    case 'email':
      return member.email.toLowerCase() === needle
    case 'uid':
      // 정식 UUID 표기가 아니면 DB를 읽지 않고 0건이다 — 400이 아니다(US-1.4).
      return UUID_PATTERN.test(q) && member.uid === needle
  }
}

function toRow(member: MockMember): MemberRow {
  return {
    uid: member.uid,
    nickname: member.nickname,
    nicknameCode: member.nicknameCode,
    joinedAt: member.joinedAt,
  }
}

function toDetail(member: MockMember): MemberDetail {
  return {
    uid: member.uid,
    nickname: member.nickname,
    nicknameCode: member.nicknameCode,
    joinedAt: member.joinedAt,
    provider: member.provider,
    email: member.email,
    emailVerified: member.emailVerified,
    // 최근 100건까지만 싣는다(admin-be §2 상세).
    nicknameChanges: member.nicknameChanges
      .slice(0, 100)
      .map((change) => ({ ...change })),
  }
}

/** 코드 발급 시도 상한 — 넘으면 500(admin-be §3.4 겹침 확인). */
const ISSUE_ATTEMPTS = 5

/** 겹치지 않는 (닉네임, 코드)를 순서대로 뽑는다. 5번 모두 겹치면 `null`이다. */
function issueCode(nickname: string): string | null {
  for (let attempt = 0; attempt < ISSUE_ATTEMPTS; attempt += 1) {
    const code =
      issuedCount < ISSUED_CODES.length
        ? ISSUED_CODES[issuedCount]
        : String((issuedCount * 7919 + 104729) % 1_000_000).padStart(6, '0')
    issuedCount += 1
    const taken = members.some(
      (member) => member.nickname === nickname && member.nicknameCode === code,
    )
    if (!taken) return code
  }
  return null
}

/**
 * 닉네임 변경 한 건을 서버 규칙대로 처리한다 — 핸들러가 쓰고, «커밋은 됐는데 응답이 끊긴» 경우를
 * 흉내 내는 테스트(케이스 53)도 이것을 부른 뒤 네트워크 오류를 돌려준다.
 *
 * 검사 순서: 본문 위반 → 같은 닉네임 → 형식 → `uid` 표기 → 없음·탈퇴 → 기대값 다름(ARCH §5).
 */
export function runMockNicknameChange(uid: string, raw: unknown) {
  if (!isRecord(raw)) return invalidRequest('body')
  const { nickname, expectedNickname, expectedNicknameCode, reason } = raw
  if (typeof nickname !== 'string') {
    return invalidRequest('nickname')
  }
  if (typeof expectedNickname !== 'string' || expectedNickname.trim() === '') {
    return invalidRequest('expectedNickname')
  }
  if (
    typeof expectedNicknameCode !== 'string' ||
    !EXPECTED_CODE_PATTERN.test(expectedNicknameCode)
  ) {
    return invalidRequest('expectedNicknameCode')
  }
  if (typeof reason !== 'string') {
    return invalidRequest('reason')
  }
  const trimmedReason = reason.trim()
  if (trimmedReason === '' || trimmedReason.length > REASON_MAX_LENGTH) {
    return invalidRequest('reason')
  }
  if (nickname === expectedNickname) {
    return invalidRequest('nickname')
  }
  if (!NICKNAME_PATTERN.test(nickname)) {
    return problem(
      400,
      'nickname-invalid-format',
      'nickname does not match the nickname format',
    )
  }
  if (!UUID_PATTERN.test(uid)) return memberNotFound()

  const member = find(uid)
  if (!member) return memberNotFound()
  if (member.withdrawn) return memberWithdrawn()
  if (
    member.nickname !== expectedNickname ||
    member.nicknameCode !== expectedNicknameCode
  ) {
    return problem(
      409,
      'member-nickname-changed',
      'nickname or nickname code differs from the expected',
    )
  }

  const code = issueCode(nickname)
  // 5번 모두 겹치면 아무것도 바꾸지 않고 500이다(admin-be §2 닉네임 변경).
  if (code === null) {
    return springDefaultError(`/v1/members/${uid}/nickname-changes`)
  }
  member.nicknameChanges.unshift({
    // 행위자는 세션 계정이다 — 본문에 같은 이름 키가 와도 무시한다.
    actorName: currentMockAccountId() ?? 'admin-example',
    changedAt: serverNow(),
    beforeNickname: member.nickname,
    beforeNicknameCode: member.nicknameCode,
    afterNickname: nickname,
    afterNicknameCode: code,
    reason: trimmedReason,
  })
  member.nickname = nickname
  member.nicknameCode = code
  changeCount += 1

  return HttpResponse.json({ nickname, nicknameCode: code })
}

export const memberHandlers: RequestHandler[] = [
  http.post('*/v1/members/search', async ({ request }) => {
    if (!isJsonRequest(request)) return unsupportedMediaType()
    const body = readSearchBody(await readJson(request))
    if (!body.ok) return invalidRequest(body.field)

    // 정렬은 서버가 끝낸다 — 가입 시각 내림차순, 같으면 내부 id 내림차순.
    const matched = members
      .filter((member) => !member.withdrawn && matches(member, body.by, body.q))
      // 소수 초 자릿수가 행마다 달라 글자로 비교하면 순서가 틀린다 — 시각으로 비교한다.
      .sort(
        (a, b) =>
          Date.parse(b.joinedAt) - Date.parse(a.joinedAt) || b.id - a.id,
      )
    const from = (body.page - 1) * body.size

    // 마지막 쪽 뒤도 200이다 — 빈 `items`와 실제 `totalCount`로 화면이 쪽을 되돌린다.
    return HttpResponse.json({
      items: matched.slice(from, from + body.size).map(toRow),
      page: body.page,
      size: body.size,
      totalCount: matched.length,
    })
  }),

  http.get('*/v1/members/:uid', ({ params }) => {
    const uid = String(params.uid)
    // 형식이 틀린 `uid`도 「없는 회원」이다(ARCH §5 오류 표).
    if (!UUID_PATTERN.test(uid)) return memberNotFound()
    const member = find(uid)
    if (!member) return memberNotFound()
    if (member.withdrawn) return memberWithdrawn()
    return HttpResponse.json(toDetail(member))
  }),

  http.post(
    '*/v1/members/:uid/nickname-changes',
    async ({ params, request }) => {
      if (!isJsonRequest(request)) return unsupportedMediaType()
      return runMockNicknameChange(String(params.uid), await readJson(request))
    },
  ),
]
