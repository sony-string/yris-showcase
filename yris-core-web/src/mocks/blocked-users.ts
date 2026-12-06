import type { BlockedUser } from '@/schemas/blocked-users'

/**
 * 차단 목록 목 — 조회 · 해제 · 차단 목이 함께 읽는 한 벌(SPEC-FDH-243-block-list §3.3).
 *
 * `DELETE` · `PUT`이 이 목록을 실제로 바꾼다. 그래야 "해제한 뒤 화면을 다시 열면 그 사람의 행이
 * 없다"가 목 위에서 성립한다. 목록을 같은 탭 저장소(sessionStorage)에도 적어 두는 것은 새로고침
 * 때문이다 — 목 서버는 페이지 메모리에 살아 새로고침하면 처음 상태로 돌아가는데, 실서버라면
 * 해제가 남아 있어야 한다. 테스트 사이에 새지 않게 `resetMockBlockedUsers`를 `test/setup.ts`가
 * 매 테스트 뒤 부른다.
 */

const STORAGE_KEY = 'yris.mock.blocked-users'

/** 실서버와 같은 상한 — 넘으면 차단 목이 409 `chat-block-list-full`을 낸다. */
export const MOCK_BLOCK_LIMIT = 300

/** 기본 목록 3명 — 최근에 차단한 사람이 앞이다. 구성이 곧 테스트 입력이다. */
export const MOCK_BLOCKED_USERS: readonly BlockedUser[] = [
  {
    userId: '00000000-0000-7000-8000-0000000000b1',
    nickname: '별빛감자',
    nicknameCode: '482113',
  },
  {
    userId: '00000000-0000-7000-8000-0000000000b2',
    nickname: 'MidnightOtaku',
    nicknameCode: '093245',
  },
  {
    userId: '00000000-0000-7000-8000-0000000000b3',
    nickname: '라면왕',
    nicknameCode: '771024',
  },
]

/** 다시 차단할 때 닉네임을 되찾는 명부 — 목록에서 빠진 사람도 남는다. */
const directory = new Map<string, BlockedUser>()

let blockedUsers: BlockedUser[] = load()

function load(): BlockedUser[] {
  const users = readStored() ?? [...MOCK_BLOCKED_USERS]
  for (const user of [...MOCK_BLOCKED_USERS, ...users]) {
    directory.set(user.userId, user)
  }
  return users
}

function readStored(): BlockedUser[] | null {
  try {
    const stored = globalThis.sessionStorage?.getItem(STORAGE_KEY)
    return stored ? (JSON.parse(stored) as BlockedUser[]) : null
  } catch {
    return null
  }
}

function store(users: BlockedUser[]): void {
  blockedUsers = users
  try {
    globalThis.sessionStorage?.setItem(STORAGE_KEY, JSON.stringify(users))
  } catch {
    // 저장소가 막힌 환경이면 메모리 목록만 쓴다.
  }
}

export function getMockBlockedUsers(): readonly BlockedUser[] {
  return blockedUsers
}

/** 테스트가 목록을 통째로 바꾼다 — 빈 목록 · 긴 목록 · 닉네임 없는 사용자. */
export function setMockBlockedUsers(users: readonly BlockedUser[]): void {
  for (const user of users) directory.set(user.userId, user)
  store([...users])
}

export function unblockMockUser(userId: string): void {
  store(blockedUsers.filter((user) => user.userId !== userId))
}

/**
 * 차단 목 — 이미 있으면 그대로 두고, 없으면 맨 앞에 넣는다(실서버도 차단 시각이 새로 찍혀 다음
 * 조회에서 맨 앞에 온다).
 *
 * @returns 목록이 가득 차 넣지 못했으면 false
 */
export function blockMockUser(userId: string): boolean {
  if (blockedUsers.some((user) => user.userId === userId)) return true
  if (blockedUsers.length >= MOCK_BLOCK_LIMIT) return false
  store([
    directory.get(userId) ?? { userId, nickname: null, nicknameCode: null },
    ...blockedUsers,
  ])
  return true
}

export function resetMockBlockedUsers(): void {
  directory.clear()
  for (const user of MOCK_BLOCKED_USERS) directory.set(user.userId, user)
  blockedUsers = [...MOCK_BLOCKED_USERS]
  try {
    globalThis.sessionStorage?.removeItem(STORAGE_KEY)
  } catch {
    // 위와 같다.
  }
}
