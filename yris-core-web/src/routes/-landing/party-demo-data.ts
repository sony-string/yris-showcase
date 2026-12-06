/**
 * 같이보기 챕터 데모 데이터 — 채팅·재생 시각 각본.
 *
 * 작품은 페이지 전체와 같은 장송의 프리렌이다(사용자 결정 2026-10-15). 운영 같이보기 목록에는 아직
 * 프리렌이 없어 플레이어 구석에 「예시 화면」 표식을 둔다. 숫자(시청자 수·재생 시각)는 예시라 작게 둔다.
 * 채팅은 줄거리 없는 일반 시청 반응만 쓴다(3화 이후 인물·사건 언급 금지).
 */

/** 채팅에 나오는 사람 — 방장·친구·다른 참여자·나. 이름은 `landing.cowatch.nick.*`이다. */
export type PartyMember = 'host' | 'friend' | 'other' | 'me'

export const PARTY_MEMBERS: readonly PartyMember[] = [
  'host',
  'friend',
  'other',
  'me',
]

export interface PartyMessage {
  id: string
  author: PartyMember
  /** 본문 번역 키 — 없으면 클린챗이 가린 메시지다. */
  textKey?: string
}

/** 패널 채팅 — 앞의 셋은 입장할 때 받는 최근 대화, 끝에서 둘째가 내가 치는 메시지다. */
export const PARTY_MESSAGES: readonly PartyMessage[] = [
  { id: 'first', author: 'friend', textKey: 'landing.cowatch.chat.first' },
  { id: 'snack', author: 'other', textKey: 'landing.cowatch.chat.snack' },
  { id: 'plan', author: 'host', textKey: 'landing.cowatch.chat.plan' },
  { id: 'opening', author: 'friend', textKey: 'landing.cowatch.chat.opening' },
  { id: 'art', author: 'other', textKey: 'landing.cowatch.chat.art' },
  { id: 'masked', author: 'friend' },
  { id: 'mine', author: 'me', textKey: 'landing.cowatch.chat.draft' },
  { id: 'reply', author: 'host', textKey: 'landing.cowatch.chat.reply' },
]

export interface PartyFrame {
  /** 이 장면에 머무는 시간(ms). */
  ms: number
  /** 보이는 메시지 수(`PARTY_MESSAGES` 앞에서부터). */
  count: number
  /** 입력창에 친 글자 수. */
  typed: number
  /** 처음부터 이 장면 직전까지 흐른 시간(ms) — 재생 시각을 센다. */
  elapsedMs: number
}

/**
 * 패널 장면 목록 — 최근 대화 → 새 메시지 둘 → 클린챗 → 한 글자씩 입력 → 전송 → 답장.
 *
 * @param draftLength 내가 칠 메시지의 글자 수(언어마다 다르다)
 */
export function buildPartyFrames(draftLength: number): PartyFrame[] {
  const typing = Array.from({ length: draftLength }, (_, index) => ({
    ms: 110,
    count: 6,
    typed: index + 1,
  }))
  const scenes: Omit<PartyFrame, 'elapsedMs'>[] = [
    { ms: 2000, count: 3, typed: 0 },
    { ms: 1700, count: 4, typed: 0 },
    { ms: 1700, count: 5, typed: 0 },
    { ms: 2800, count: 6, typed: 0 },
    ...typing,
    { ms: 700, count: 6, typed: draftLength },
    { ms: 1700, count: 7, typed: 0 },
    { ms: 3200, count: 8, typed: 0 },
  ]
  let elapsed = 0
  return scenes.map((scene) => {
    const frame = { ...scene, elapsedMs: elapsed }
    elapsed += scene.ms
    return frame
  })
}

/** 데모 플레이어의 재생 시각(초) — 시작 위치와 회차 길이. 예시 값이다. */
export const PARTY_CLOCK = { startSec: 724, totalSec: 1420 } as const

/** 초 → `m:ss`(1시간 미만 회차). 소수점은 버린다. */
export function formatClock(totalSeconds: number): string {
  const seconds = Math.max(0, Math.floor(totalSeconds))
  const minutes = Math.floor(seconds / 60)
  return `${minutes}:${String(seconds % 60).padStart(2, '0')}`
}
