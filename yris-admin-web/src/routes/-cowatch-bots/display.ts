import { formatShortTimestamp } from '@/lib/format-timestamp'
import type {
  CowatchBotAccount,
  CowatchBotEvent,
  CowatchBotSummary,
} from '@/schemas/cowatch-bots'
import type { BannerTone, PillTone } from '../-cowatch-titles/ui'
import { BOT_MESSAGES } from './messages'
import { formatLeadBefore } from './summary'

/**
 * 봇 방 화면의 값 → 글 (SPEC-FDH-307-admin-fe §3.3 표기 · §3.6 알약·종료 사유·기록 표).
 *
 * 화면은 `status`·`endReason`을 계산하지 않고 받은 값을 그린다. 모르는 값은 회색 「알 수 없음」·
 * 「끝남」이다.
 */

export interface PillSpec {
  tone: PillTone
  label: string
}

/** 상태 알약 하나 — 운영 중(초록) · 새 방 여는 중(주황) · 꺼짐(회색) · 그 밖 알 수 없음(회색). */
export function statusPill(status: string): PillSpec {
  switch (status) {
    case 'RUNNING':
      return { tone: 'green', label: '운영 중' }
    case 'OPENING':
      return { tone: 'orange', label: '새 방 여는 중' }
    case 'OFF':
      return { tone: 'gray', label: '꺼짐' }
    default:
      return { tone: 'gray', label: BOT_MESSAGES.unknown }
  }
}

/** 「실행」(꺼짐)·「중지」(여는 중·운영 중)·없음(모르는 상태). */
export function commandOf(status: string): 'run' | 'stop' | null {
  if (status === 'OFF') return 'run'
  if (status === 'OPENING' || status === 'RUNNING') return 'stop'
  return null
}

export interface EndReasonSpec {
  /** 사유 이름 — 배너 제목·「봇 종료」 기록 글. 모르는 값·null이면 「끝남」. */
  name: string
  /** 목록 상태 칸 아래 줄·상세 알약. */
  line: string
  tone: 'gray' | 'red'
  /** 종료 사유 배너 본문 — 모르는 값·null이면 없음(제목 「봇이 끝났어요」만). */
  body: string | null
  /** 모르는 값·null이면 배너 제목에 사유 이름을 붙이지 않는다. */
  known: boolean
}

const RERUN = '「실행」하면 같은 설정으로 시작 회차부터 새 방을 열어요.'

const END_REASONS: Record<string, Omit<EndReasonSpec, 'known'>> = {
  ADMIN: {
    name: '어드민 중지',
    line: '어드민이 중지함',
    tone: 'gray',
    body: `어드민이 중지했어요. ${RERUN}`,
  },
  FINAL_EPISODE_ENDED: {
    name: '마지막 화',
    line: '마지막 화로 끝남',
    tone: 'gray',
    body: `마지막 화가 끝났고 다시 열기가 꺼져 있었어요. ${RERUN}`,
  },
  LOGIN_REJECTED: {
    name: '로그인 거절',
    line: '로그인 거절로 끝남',
    tone: 'red',
    body: `봇은 1회용이에요. 다시 붙으려다 로그인 갱신이 거절돼 끝났고, 아무도 다시 띄우지 않아요. ${RERUN}`,
  },
  LOGIN_EXPIRED: {
    name: '로그인 만료',
    line: '로그인 만료로 끝남',
    tone: 'red',
    body: `로그인 값이 만료돼 끝났고, 아무도 다시 띄우지 않아요. ${RERUN}`,
  },
  // 시스템 계정에는 생기지 않는다(ARCH-FDH-336 LD-7). 6종을 맞추려 줄을 둔다.
  RECONSENT_REQUIRED: {
    name: '재동의 필요',
    line: '재동의 필요로 끝남',
    tone: 'red',
    body: '봇 계정에 약관 재동의가 필요해 끝났어요. 아무도 다시 띄우지 않아요.',
  },
  CRASHED: {
    name: '비정상 종료',
    line: '비정상 종료',
    tone: 'red',
    body: '봇 프로세스가 비정상으로 끝났고, 아무도 다시 띄우지 않아요. 원인은 최근 기록의 「봇 종료」 줄에 있어요. 「실행」하면 시작 회차부터 새 방을 열어요.',
  },
}

/** 종료 사유(§3.6 종료 사유 표). */
export function endReasonOf(endReason: string | null): EndReasonSpec {
  const known = endReason === null ? undefined : END_REASONS[endReason]
  if (known) return { ...known, known: true }
  return {
    name: BOT_MESSAGES.ended,
    line: BOT_MESSAGES.ended,
    tone: 'gray',
    body: null,
    known: false,
  }
}

/** 배너 색 — 회색 사유는 info, 빨강 사유는 error. */
export function endReasonBannerTone(spec: EndReasonSpec): BannerTone {
  return spec.tone === 'red' ? 'error' : 'info'
}

interface EpisodeNumbers {
  seasonNumber: number | null
  episodeNumber: number | null
}

/** `S1E7` — 번호가 null이면 「—」. */
export function episodeCode(episode: EpisodeNumbers): string {
  if (episode.seasonNumber === null || episode.episodeNumber === null) {
    return '—'
  }
  return `S${episode.seasonNumber}E${episode.episodeNumber}`
}

/** `S1E7 · 작은 칼날: …` — 제목이 없으면 번호만. */
export function episodeWithTitle(
  episode: EpisodeNumbers & { titleKo: string | null },
): string {
  const code = episodeCode(episode)
  return episode.titleKo && code !== '—' ? `${code} · ${episode.titleKo}` : code
}

/** `S1E1–S4E35` — 한 끝이라도 번호가 null이면 범위 전체 「—」. */
export function rangeText(range: CowatchBotSummary['range']): string {
  const start = episodeCode(range.start)
  const end = episodeCode(range.end)
  if (start === '—' || end === '—') return '—'
  return `${start}–${end}`
}

/** 작품 이름 — 지운 작품이면 「—」. */
export function titleName(title: CowatchBotSummary['title']): string {
  return title.titleKo ?? '—'
}

type AccountNames = Pick<CowatchBotAccount, 'nickname' | 'nicknameCode'>

/** 「진격봇」 — 닉네임이 null이면 「닉네임 없음」. */
export function accountName(account: AccountNames): string {
  return account.nickname ?? BOT_MESSAGES.noNickname
}

/** 「진격봇 #004213」 — 닉네임 null이면 「닉네임 없음」, 코드 null이면 `#코드`를 뺀다. */
export function accountWithCode(account: AccountNames): string {
  if (account.nickname === null) return BOT_MESSAGES.noNickname
  return account.nicknameCode === null
    ? account.nickname
    : `${account.nickname} #${account.nicknameCode}`
}

/** 목적격 조사를 붙인다 — 마지막 글자가 한글이면 받침 따라 을·를, 한글이 아니면 「을(를)」. */
export function withObjectParticle(name: string): string {
  const last = name.at(-1)
  const code = last === undefined ? -1 : last.charCodeAt(0)
  if (code < 0xac00 || code > 0xd7a3) return `${name}을(를)`
  return (code - 0xac00) % 28 === 0 ? `${name}를` : `${name}을`
}

/** 방 번호를 줄여 쓴다 — 앞 6자 + `…` + 뒤 4자, 10자 이하는 그대로. */
export function shortRoomId(roomId: string): string {
  return roomId.length <= 10
    ? roomId
    : `${roomId.slice(0, 6)}…${roomId.slice(-4)}`
}

function pad(value: number) {
  return String(value).padStart(2, '0')
}

function startOfDay(at: Date): number {
  return new Date(at.getFullYear(), at.getMonth(), at.getDate()).getTime()
}

/**
 * 상대 시각 — 방금 · n분 전 · 오늘 HH:mm · 어제 HH:mm · MM-DD HH:mm. 날짜 경계는 브라우저 시간대다
 * (어드민 웹의 공용 시각 표기와 같다 — `lib/format-timestamp.ts`).
 */
export function relativeTime(iso: string, now: number): string {
  const at = new Date(iso)
  const time = at.getTime()
  if (Number.isNaN(time)) return iso
  const diff = now - time
  if (diff < 60_000) return '방금'
  if (diff < 3_600_000) return `${Math.floor(diff / 60_000)}분 전`
  const clock = `${pad(at.getHours())}:${pad(at.getMinutes())}`
  const today = startOfDay(new Date(now))
  if (time >= today) return clock
  if (time >= startOfDay(new Date(today - 1))) return `어제 ${clock}`
  return formatShortTimestamp(iso)
}

/** 경과 분(내림) — 「마지막 보고 n분 전」. */
export function minutesSince(iso: string, now: number): number {
  const time = Date.parse(iso)
  if (Number.isNaN(time)) return 0
  return Math.max(0, Math.floor((now - time) / 60_000))
}

/** 「MM-DD」 — 가입일. */
export function monthDay(iso: string): string {
  const at = new Date(iso)
  if (Number.isNaN(at.getTime())) return iso
  return `${pad(at.getMonth() + 1)}-${pad(at.getDate())}`
}

/** 절대 시각 — 기록·열림·봇 서버 시작·종료·실행, `MM-DD HH:mm`. */
export const eventTime = formatShortTimestamp

/**
 * 대기 안내 표기 — 다음 화 문구가 있으면 「다음 화 {표기}」, 다음 화만 비면 「마지막 화만 {표기}」,
 * 둘 다 비면 「보내지 않음」. 초가 정수가 아니면(입력 중) 「—」.
 */
export function waitNoticeTimingText(
  leadSec: number | null,
  nextEpisodeText: string,
  finalEpisodeText: string,
): string {
  const hasNext = nextEpisodeText.trim() !== ''
  const hasFinal = finalEpisodeText.trim() !== ''
  if (!hasNext && !hasFinal) return BOT_MESSAGES.noticeNotSent
  if (leadSec === null) return '—'
  const lead = formatLeadBefore(leadSec)
  return hasNext ? `다음 화 ${lead}` : `마지막 화만 ${lead}`
}

/* ─────────────── 최근 기록 (§3.6 기록 표) ─────────────── */

export type EventTone = 'plain' | 'gray' | 'orange' | 'red'

export interface EventText {
  kind: string
  tone: EventTone
  body: string
}

function str(value: unknown): string | null {
  return typeof value === 'string' ? value : null
}

function num(value: unknown): number | null {
  return typeof value === 'number' && Number.isFinite(value) ? value : null
}

/** `detail` 안 회차 조각 — 모양이 다르면 null. */
function episodeOf(value: unknown): string | null {
  if (typeof value !== 'object' || value === null) return null
  const record = value as Record<string, unknown>
  const season = num(record.seasonNumber)
  const number = num(record.episodeNumber)
  if (season === null || number === null) return null
  return `S${season}E${number}`
}

/** `{code}`가 null이면 괄호째 뺀다. */
function withCode(label: string, code: number | null): string {
  return code === null ? label : `${label}(${code})`
}

/** `BOT_ENDED.cause` 글(ARCH §4 판정 표의 `CRASHED` 원인). 그 밖 슬러그는 글자 그대로. */
const CAUSE_TEXT: Record<string, string> = {
  'room-title-rejected': '방 제목이 금칙어로 거절됨',
  'anime-not-supported': '작품을 같이보기로 열 수 없음',
  'episode-range-invalid': '회차 범위를 쓸 수 없음',
  'cowatch-title-not-found': '작품을 찾을 수 없음(지웠거나 비공개)',
  'account-mismatch': '로그인 계정이 봇 계정과 다름',
}

function disconnectedText(detail: Record<string, unknown>): EventText {
  const code = num(detail.code)
  const reason = str(detail.reason)
  switch (str(detail.cause)) {
    case 'SERVER_CLOSED': {
      const body =
        reason !== null && reason.startsWith('room-ended:')
          ? `방이 끝남(${reason.slice('room-ended:'.length)})`
          : code === 1012
            ? '서버 배포(1012)'
            : withCode('서버가 연결을 닫음', code)
      return { kind: '연결 끊김', tone: 'orange', body }
    }
    case 'NETWORK':
      return {
        kind: '연결 끊김',
        tone: 'orange',
        body: withCode('네트워크 끊김', code),
      }
    case 'HOST_LOST':
      return {
        kind: '방장 넘어감',
        tone: 'orange',
        body: '방장이 다른 시청자에게 넘어갔어요',
      }
    default:
      return { kind: '연결 끊김', tone: 'orange', body: '' }
  }
}

function botEndedText(detail: Record<string, unknown>): EventText {
  const reason = endReasonOf(str(detail.reason))
  const parts = [reason.name]
  const cause = str(detail.cause)
  if (cause !== null) parts.push(CAUSE_TEXT[cause] ?? cause)
  const signal = str(detail.signal)
  if (signal !== null) parts.push(`시그널 ${signal}`)
  const exitCode = num(detail.exitCode)
  if (exitCode !== null && exitCode !== 0) parts.push(`종료 코드 ${exitCode}`)
  return { kind: '봇 종료', tone: reason.tone, body: parts.join(' · ') }
}

export function eventText(event: CowatchBotEvent): EventText {
  const detail = event.detail
  switch (event.type) {
    case 'ROOM_OPENED': {
      const title = str(detail.roomTitle)
      const episode = episodeOf(detail.episode)
      const parts = [
        title === null ? null : `「${title}」`,
        episode === null ? null : `${episode}부터`,
      ].filter((part) => part !== null)
      return { kind: '방 열림', tone: 'plain', body: parts.join(' ') }
    }
    case 'NEXT_EPISODE': {
      const from = episodeOf(detail.from)
      const to = episodeOf(detail.to)
      return {
        kind: '다음 화로',
        tone: 'plain',
        body: from !== null && to !== null ? `${from} → ${to}` : '',
      }
    }
    case 'DISCONNECTED':
      return disconnectedText(detail)
    case 'RECONNECTED': {
      const afterMs = num(detail.afterMs)
      return {
        kind: '다시 붙음',
        tone: 'plain',
        body:
          afterMs === null ? '' : `${Math.ceil(afterMs / 1000)}초 뒤 다시 연결`,
      }
    }
    case 'LOGIN_REFRESHED':
      return {
        kind: '로그인 갱신',
        tone: 'plain',
        body: '봇이 로그인 값을 새로 받았어요',
      }
    case 'LOGIN_REJECTED': {
      const state = str(detail.loginState)
      const body =
        state === 'REJECTED'
          ? '로그인 갱신이 거절됐어요'
          : state === 'EXPIRED'
            ? '로그인 값이 만료됐어요'
            : state === 'RECONSENT_REQUIRED'
              ? '약관 재동의가 필요해요'
              : ''
      return { kind: '로그인 거절', tone: 'red', body }
    }
    case 'FINAL_EPISODE_ENDED': {
      const reopen = detail.reopen
      return {
        kind: '마지막 화 끝',
        tone: 'plain',
        body:
          reopen === true
            ? '마지막 화가 끝나 같은 설정으로 새 방을 열어요'
            : reopen === false
              ? '마지막 화가 끝났어요'
              : '',
      }
    }
    case 'WAIT_NOTICE_SENT': {
      const final = detail.final
      const episode = episodeOf(detail.episode)
      const which =
        final === true
          ? '마지막 화 안내'
          : final === false
            ? '다음 화 안내'
            : null
      return {
        kind: '대기 안내 보냄',
        tone: 'plain',
        body:
          which === null
            ? ''
            : episode === null
              ? which
              : `${which} · ${episode}`,
      }
    }
    case 'BOT_ENDED':
      return botEndedText(detail)
    default:
      return { kind: '기타', tone: 'plain', body: '' }
  }
}

/** 오늘(브라우저 날짜) 일어난 `DISCONNECTED` 수 — 받은 기록 안에서만 센다. */
export function disconnectsToday(
  events: readonly CowatchBotEvent[],
  now: number,
): number {
  const today = startOfDay(new Date(now))
  const tomorrow = startOfDay(new Date(today + 36 * 3_600_000))
  return events.filter((event) => {
    if (event.type !== 'DISCONNECTED') return false
    const at = Date.parse(event.occurredAt)
    return at >= today && at < tomorrow
  }).length
}
