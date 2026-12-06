import { hasPlayableLink, isProvider } from '@/lib/cowatch-links'
import type { Provider } from '@/lib/cowatch-links'
import type { CowatchBotSettings } from '@/schemas/cowatch-bots'
import type { CowatchTitle } from '@/schemas/cowatch-titles'
import {
  BOT_MESSAGES,
  MAX_NOTICE_TEXT_LENGTH,
  MAX_ROOM_TITLE_LENGTH,
  MAX_WAIT_LEAD_SEC,
  MIN_WAIT_LEAD_SEC,
  WAIT_NOTICE_DEFAULTS,
  reasonText,
  startUnlinkedText,
} from './messages'
import type { SettingsField } from './messages'
import { DEFAULT_PROVIDER, keepIfLinked } from './ott'
import { MAX_END_TRIM_SEC } from './summary'

/**
 * 방 설정 폼의 입력값과 화면 검사 (SPEC-FDH-307-admin-fe §3.4 방 설정).
 *
 * 화면이 막는 것은 형식뿐이다 — 금칙어는 서버만 판정한다(422 `ROOM_TITLE_REJECTED`). 범위·글자 수는
 * admin-be §3.2 설정 검사 표와 같다(앞당김 0~180 · 대기 안내 10~600 · 제목 1~50 · 문구 0~200).
 */
export interface SettingsDraft {
  /** 방 OTT — 새 봇은 넷플릭스(SPEC-FDH-409-admin §3.11). */
  provider: Provider
  cowatchTitleId: number | null
  startId: number | null
  endId: number | null
  roomTitle: string
  reopenAfterFinal: boolean
  /** 입력칸 그대로 — 정수 검사는 `validateDraft`. */
  endTrimSec: string
  /** 대기 안내 — 몇 초 전(입력칸 그대로)·다음 화 안내·마지막 화 안내. */
  waitLeadSec: string
  nextNoticeText: string
  finalNoticeText: string
}

/** 「다시 열기」에 맞는 마지막 화 안내 기본값. */
export function defaultFinalNoticeText(reopenAfterFinal: boolean): string {
  return reopenAfterFinal
    ? WAIT_NOTICE_DEFAULTS.finalEpisodeTextReopen
    : WAIT_NOTICE_DEFAULTS.finalEpisodeTextClose
}

export const EMPTY_DRAFT: SettingsDraft = {
  provider: DEFAULT_PROVIDER,
  cowatchTitleId: null,
  startId: null,
  endId: null,
  roomTitle: '',
  reopenAfterFinal: true,
  endTrimSec: '0',
  waitLeadSec: String(WAIT_NOTICE_DEFAULTS.leadSec),
  nextNoticeText: WAIT_NOTICE_DEFAULTS.nextEpisodeText,
  finalNoticeText: defaultFinalNoticeText(true),
}

/**
 * 받은 설정으로 폼을 채운다. 모르는 OTT 값이면 넷플릭스로 채운다 — 「바뀌는 점」에 「OTT」 줄이 떠서 저장 전에
 * 보인다.
 */
export function draftFromSettings(settings: CowatchBotSettings): SettingsDraft {
  return {
    provider: isProvider(settings.provider)
      ? settings.provider
      : DEFAULT_PROVIDER,
    cowatchTitleId: settings.cowatchTitleId,
    startId: settings.startCowatchEpisodeId,
    endId: settings.endCowatchEpisodeId,
    roomTitle: settings.roomTitle,
    reopenAfterFinal: settings.reopenAfterFinal,
    endTrimSec: String(settings.endTrimSec),
    waitLeadSec: String(settings.waitNotice.leadSec),
    nextNoticeText: settings.waitNotice.nextEpisodeText,
    finalNoticeText: settings.waitNotice.finalEpisodeText,
  }
}

/**
 * 「다시 열기」를 바꾼다. 마지막 화 안내 칸을 만지지 않았고 글이 아직 그 전 기본값이면 새 기본값으로
 * 따라 바꾼다 — 직접 쓴 글이나 비운 칸은 그대로 둔다.
 */
export function withReopen(
  draft: SettingsDraft,
  reopenAfterFinal: boolean,
  finalNoticeTouched: boolean,
): SettingsDraft {
  const follows =
    !finalNoticeTouched &&
    draft.finalNoticeText === defaultFinalNoticeText(draft.reopenAfterFinal)
  return {
    ...draft,
    reopenAfterFinal,
    finalNoticeText: follows
      ? defaultFinalNoticeText(reopenAfterFinal)
      : draft.finalNoticeText,
  }
}

/**
 * OTT를 바꾼다 — 고른 시작·끝 회차에 새 OTT 링크가 없으면 그 칸을 비운다. 앞당김 초·대기 안내 초는 그대로
 * 둔다(TVING에 맞는 값은 어드민이 고름, SD-25).
 */
export function withProvider(
  draft: SettingsDraft,
  provider: Provider,
  title: CowatchTitle | undefined,
): SettingsDraft {
  const episodes = title?.episodes
  return {
    ...draft,
    provider,
    startId: keepIfLinked(episodes, draft.startId, provider),
    endId: keepIfLinked(episodes, draft.endId, provider),
  }
}

/** 제어 문자(Cc)·줄 구분자(Zl)·문단 구분자(Zp). */
const CONTROL = /[\p{Cc}\p{Zl}\p{Zp}]/u

/** 앞뒤 공백을 뺀 코드 포인트 수. */
export function roomTitleLength(roomTitle: string): number {
  return [...roomTitle.trim()].length
}

/** 안내 글 길이 — 방 제목과 같이 앞뒤 공백을 뺀 코드 포인트 수(보낼 때도 앞뒤 공백을 뺀다). */
export const noticeTextLength = roomTitleLength

/** 「몇 초 전에 보낼까요」 — 10~600 정수면 그 값, 아니면 null. */
export function parseWaitLead(raw: string): number | null {
  if (!/^\d+$/.test(raw.trim())) return null
  const value = Number(raw.trim())
  return value >= MIN_WAIT_LEAD_SEC && value <= MAX_WAIT_LEAD_SEC ? value : null
}

/** 안내 글 한 칸의 사유 — 비면 통과(보내지 않음). */
function noticeTextError(text: string): string | undefined {
  if (noticeTextLength(text) > MAX_NOTICE_TEXT_LENGTH) {
    return BOT_MESSAGES.noticeTooLong
  }
  if (CONTROL.test(text)) return BOT_MESSAGES.badChars
  return undefined
}

/** 「회차 끝 앞당기기」 — 0~180 정수면 그 값, 아니면 null. */
export function parseEndTrim(raw: string): number | null {
  if (!/^\d+$/.test(raw.trim())) return null
  const value = Number(raw.trim())
  return value <= MAX_END_TRIM_SEC ? value : null
}

export type DraftErrors = Partial<Record<SettingsField, string>>

/** (시즌, 화) 순서로 시작이 끝보다 뒤인지 — 서버 `RANGE_REVERSED`와 같은 기준. */
function isReversed(
  start: { seasonNumber: number; episodeNumber: number },
  end: { seasonNumber: number; episodeNumber: number },
): boolean {
  return (
    start.seasonNumber > end.seasonNumber ||
    (start.seasonNumber === end.seasonNumber &&
      start.episodeNumber > end.episodeNumber)
  )
}

/**
 * 화면 검사 — 칸마다 사유 한 줄. 작품 회차를 아직 못 받았으면 회차 칸은 검사하지 않는다
 * (저장은 작품이 없으면 막힌다).
 */
export function validateDraft(
  draft: SettingsDraft,
  title: CowatchTitle | undefined,
): DraftErrors {
  const errors: DraftErrors = {}
  if (draft.cowatchTitleId === null) {
    errors.cowatchTitleId = BOT_MESSAGES.pickTitleFirst
  } else if (title !== undefined && !title.published) {
    errors.cowatchTitleId = reasonText('TITLE_NOT_PUBLISHED', draft.provider)
  }
  if (title !== undefined && draft.startId !== null && draft.endId !== null) {
    const from = title.episodes.findIndex(
      (e) => e.cowatchEpisodeId === draft.startId,
    )
    const to = title.episodes.findIndex(
      (e) => e.cowatchEpisodeId === draft.endId,
    )
    if (from < 0) {
      errors.startCowatchEpisodeId = reasonText(
        'EPISODE_NOT_IN_TITLE',
        draft.provider,
      )
    } else if (!hasPlayableLink(title.episodes[from], draft.provider)) {
      errors.startCowatchEpisodeId = startUnlinkedText(draft.provider)
    }
    if (to < 0) {
      errors.endCowatchEpisodeId = reasonText(
        'EPISODE_NOT_IN_TITLE',
        draft.provider,
      )
    } else if (
      from >= 0 &&
      isReversed(title.episodes[from], title.episodes[to])
    ) {
      errors.endCowatchEpisodeId = BOT_MESSAGES.rangeReversed
    }
  }
  const length = roomTitleLength(draft.roomTitle)
  if (length < 1 || length > MAX_ROOM_TITLE_LENGTH) {
    errors.roomTitle = BOT_MESSAGES.roomTitleLength
  } else if (CONTROL.test(draft.roomTitle)) {
    errors.roomTitle = BOT_MESSAGES.badChars
  }
  if (parseEndTrim(draft.endTrimSec) === null) {
    errors.endTrimSec = BOT_MESSAGES.endTrimInvalid
  }
  if (parseWaitLead(draft.waitLeadSec) === null) {
    errors['waitNotice.leadSec'] = BOT_MESSAGES.waitLeadInvalid
  }
  const nextError = noticeTextError(draft.nextNoticeText)
  if (nextError !== undefined) {
    errors['waitNotice.nextEpisodeText'] = nextError
  }
  const finalError = noticeTextError(draft.finalNoticeText)
  if (finalError !== undefined) {
    errors['waitNotice.finalEpisodeText'] = finalError
  }
  return errors
}

/** 저장 본문의 `settings` — 검사를 통과한 입력값만 바꾼다. 통과하지 못하면 null. */
export function settingsFromDraft(
  draft: SettingsDraft,
): CowatchBotSettings | null {
  const endTrimSec = parseEndTrim(draft.endTrimSec)
  const leadSec = parseWaitLead(draft.waitLeadSec)
  if (
    draft.cowatchTitleId === null ||
    draft.startId === null ||
    draft.endId === null ||
    endTrimSec === null ||
    leadSec === null
  ) {
    return null
  }
  return {
    provider: draft.provider,
    cowatchTitleId: draft.cowatchTitleId,
    startCowatchEpisodeId: draft.startId,
    endCowatchEpisodeId: draft.endId,
    roomTitle: draft.roomTitle.trim(),
    reopenAfterFinal: draft.reopenAfterFinal,
    endTrimSec,
    waitNotice: {
      leadSec,
      nextEpisodeText: draft.nextNoticeText.trim(),
      finalEpisodeText: draft.finalNoticeText.trim(),
    },
  }
}

export function sameSettings(
  a: CowatchBotSettings,
  b: CowatchBotSettings,
): boolean {
  return (
    a.provider === b.provider &&
    a.cowatchTitleId === b.cowatchTitleId &&
    a.startCowatchEpisodeId === b.startCowatchEpisodeId &&
    a.endCowatchEpisodeId === b.endCowatchEpisodeId &&
    a.roomTitle === b.roomTitle &&
    a.reopenAfterFinal === b.reopenAfterFinal &&
    a.endTrimSec === b.endTrimSec &&
    a.waitNotice.leadSec === b.waitNotice.leadSec &&
    a.waitNotice.nextEpisodeText === b.waitNotice.nextEpisodeText &&
    a.waitNotice.finalEpisodeText === b.waitNotice.finalEpisodeText
  )
}
