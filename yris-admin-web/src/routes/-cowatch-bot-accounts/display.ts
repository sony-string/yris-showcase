import type {
  CowatchBotAccountBot,
  CowatchBotAccountItem,
} from '@/schemas/cowatch-bot-accounts'
import { statusPill } from '../-cowatch-bots/display'

/**
 * 봇 계정 화면의 값 → 글 (SPEC-FDH-336-admin-fe §3.3 글자 수 · §3.4 쓰는 봇 표시).
 *
 * 쓰는 봇 글과 고를 수 있음은 받은 `bot`·`reachable`로만 정한다(§5). 상태 글은 봇 방 상태 알약과 같은
 * 말이고(`statusPill`), 알약 없이 글 한 줄로 보인다.
 */

/** 닉네임 상한(코드 포인트) — admin-be §3.2·DB `VARCHAR(50)`과 같은 단위다. */
export const MAX_NICKNAME_LENGTH = 50

/**
 * 닉네임 글자 수 — 코드 포인트로 센다(`[...value].length`). HTML `maxLength`는 UTF-16 단위라 서버와 달라
 * 쓰지 않는다. 앞뒤 공백을 다듬지 않고 그대로 센다.
 */
export function nicknameLength(value: string): number {
  return [...value].length
}

export interface NicknameCheck {
  length: number
  /** 「{n} / 50」 */
  counter: string
  /** 50자를 넘었다 — 칸 오류와 주의 색. */
  tooLong: boolean
  /** 「만들기」를 켤 수 있다 — 1~50자. 공백만·제어 문자는 막지 않는다(SD-2). */
  canSubmit: boolean
}

export function checkNickname(value: string): NicknameCheck {
  const length = nicknameLength(value)
  return {
    length,
    counter: `${length} / ${MAX_NICKNAME_LENGTH}`,
    tooLong: length > MAX_NICKNAME_LENGTH,
    canSubmit: length > 0 && length <= MAX_NICKNAME_LENGTH,
  }
}

/** 「진격봇 #004213」 */
export function accountLabel(
  account: Pick<CowatchBotAccountItem, 'nickname' | 'nicknameCode'>,
): string {
  return `${account.nickname} #${account.nicknameCode}`
}

/** 「운영 중 · 진격의 거인」 — 작품 이름이 null이면 「—」. */
export function botStateText(bot: CowatchBotAccountBot): string {
  return `${statusPill(bot.status).label} · ${bot.titleKo ?? '—'}`
}

/**
 * 쓰는 봇 칸(6A)·① 행 아래 줄(§3.4) — 연결 실패면 「알 수 없음」, 봇이 없으면 「쓰는 봇 없음」, 있으면
 * 「{상태} · {작품}」(`OFF`도 「꺼짐 · …」).
 */
export function usingBotText(
  bot: CowatchBotAccountBot | null,
  reachable: boolean,
): string {
  if (!reachable) return '알 수 없음'
  return bot === null ? '쓰는 봇 없음' : botStateText(bot)
}

/** ① 고르기 — 연결됐고 쓰는 봇이 없을 때만. 꺼진 봇이 쓰는 계정도 막는다(ARCH-FDH-307 LD-13). */
export function isPickable(
  account: Pick<CowatchBotAccountItem, 'bot'>,
  reachable: boolean,
): boolean {
  return reachable && account.bot === null
}

/** 도구 카드 「쓰는 봇 {m}」 — `bot`이 있는 행 수(`OFF` 포함). */
export function usingBotCount(
  items: ReadonlyArray<Pick<CowatchBotAccountItem, 'bot'>>,
): number {
  return items.filter((item) => item.bot !== null).length
}

/** 6C 작은 줄 — 그 행의 마지막으로 받은 `bot`이 `OPENING`·`RUNNING`일 때만(409 응답에는 봇 칸이 없다). */
export function blockedBotLine(
  bot: CowatchBotAccountBot | null,
): string | null {
  if (bot === null || bot.status === 'OFF') return null
  return `쓰는 봇: ${botStateText(bot)}`
}
