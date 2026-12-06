import type { BadgeVariant } from '@astryxdesign/core'
import { fromKstLocal, toKstLocal } from '../-chatbot/period'
import { BANNER_DEVICES, BANNER_LANGS } from '@/schemas/main-banners'
import type {
  BannerDevice,
  BannerLang,
  BannerStatus,
  BannerText,
  BannerWriteBody,
  MainBanner,
  SlotKey,
} from '@/schemas/main-banners'

/**
 * 메인 공지 배너 화면의 표기·검증 규칙 (SPEC-FDH-391 §4 검증 · §5 admin-web).
 *
 * 시각은 한국 시간으로 보이고 ISO로 보낸다 — 챗봇 기록 기간 칸과 같은 KST 벽시계 변환을 쓴다.
 */

export interface Slot extends SlotKey {
  id: string
  label: string
}

/** 칸 네 개 — 탭·토글·목록 칩이 이 순서다. */
export const SLOTS: Slot[] = [
  { id: 'ko-pc', lang: 'ko', device: 'pc', label: '한국어 PC' },
  { id: 'ko-mobile', lang: 'ko', device: 'mobile', label: '한국어 모바일' },
  { id: 'en-pc', lang: 'en', device: 'pc', label: '영어 PC' },
  { id: 'en-mobile', lang: 'en', device: 'mobile', label: '영어 모바일' },
]

export const STATUS_LABELS: Record<BannerStatus, string> = {
  ALWAYS: '항상',
  LIVE: '게시 중',
  SCHEDULED: '시작 예정',
  ENDED: '종료됨',
}

export const STATUS_BADGES: Record<BannerStatus, BadgeVariant> = {
  ALWAYS: 'blue',
  LIVE: 'green',
  SCHEDULED: 'orange',
  ENDED: 'neutral',
}

export const COWATCH_TOP_TITLE = '같이보기 1위 방'
export const COWATCH_EYEBROW = '같이보기 · 지금 가장 많이 보는 방'
export const NO_ROOM_NOTICE = '지금 열린 공개방이 없어 사용자에게는 빠져요'

export const LANG_LABELS: Record<BannerLang, string> = {
  ko: '한국어',
  en: '영어',
}

export const DEVICE_LABELS: Record<BannerDevice, string> = {
  pc: 'PC',
  mobile: '모바일',
}

/** 배너를 부르는 이름 — 그 언어 제목, 없으면 다른 언어 제목. 목록은 한국어가 먼저다. */
export function bannerTitle(banner: MainBanner, lang: BannerLang = 'ko') {
  if (banner.kind === 'COWATCH_TOP') return COWATCH_TOP_TITLE
  const other = lang === 'ko' ? 'en' : 'ko'
  return banner.text[lang].title ?? banner.text[other].title ?? '(제목 없음)'
}

/** 그 칸 기기의 사진 주소. */
export function imageUrlOf(banner: MainBanner, device: BannerDevice) {
  return device === 'pc' ? banner.pcImageUrl : banner.mobileImageUrl
}

/** 사진 배너인데 그 언어 문구가 하나도 없다 — 그 언어권에는 사진만 나간다. */
export function textMissingNotice(banner: MainBanner, lang: BannerLang) {
  if (banner.kind === 'COWATCH_TOP') return null
  const text = banner.text[lang]
  return text.title || text.description || text.ctaLabel
    ? null
    : `${LANG_LABELS[lang]} 문구 없음 · 사진만 나가요`
}

/** `MM/DD HH:mm`(KST). */
function shortKst(iso: string) {
  const local = toKstLocal(Date.parse(iso))
  return `${local.slice(5, 7)}/${local.slice(8, 10)} ${local.slice(11)}`
}

export function periodText(banner: MainBanner) {
  if (banner.kind === 'COWATCH_TOP') return '—'
  const end = banner.endsAt === null ? '종료 없음' : shortKst(banner.endsAt)
  return `${shortKst(banner.startsAt)} ~ ${end}`
}

/** 순서 설정 행의 둘째 줄 — 사진 배너만(1위 방은 지금 방으로 채운다). */
export function scheduleText(banner: MainBanner) {
  const end =
    banner.endsAt === null ? '종료 없음' : `${shortKst(banner.endsAt)} 종료`
  return banner.status === 'SCHEDULED'
    ? `${shortKst(banner.startsAt)} 시작 · ${end}`
    : `게시 중 · ${end}`
}

/** 목록 칩 「한국어 PC 2」 — 칸 순서대로. 종료된 배너는 사용자에게 나가지 않으므로 칸을 보이지 않는다. */
export function placementTexts(banner: MainBanner) {
  if (banner.status === 'ENDED') return []
  return SLOTS.flatMap((slot) => {
    const placement = banner.placements.find(
      (p) => p.lang === slot.lang && p.device === slot.device,
    )
    return placement ? [`${slot.label} ${placement.position}`] : []
  })
}

/** 그 칸에서 사용자에게 나가는(종료되지 않은) 배너 수 — 「N번째로 들어감」의 바탕이다. */
export function slotCount(banners: MainBanner[], slot: SlotKey) {
  return banners.filter(
    (b) =>
      b.status !== 'ENDED' &&
      b.placements.some(
        (p) => p.lang === slot.lang && p.device === slot.device,
      ),
  ).length
}

/** 링크 주소를 줄여 보인다 — `https://`를 떼어 목록 둘째 줄에 쓴다. */
export function linkText(url: string | null) {
  return url?.replace(/^https:\/\//, '') ?? ''
}

export const LIMITS = {
  linkUrl: 2048,
  title: 40,
  description: 80,
  ctaLabel: 20,
} as const

export const TEXT_FIELDS = ['title', 'description', 'ctaLabel'] as const
export type TextField = (typeof TEXT_FIELDS)[number]
type TextDraft = Record<TextField, string>

/** 사진 칸 하나. */
export interface ImageDraft {
  /** 화면에 그릴 주소 — 새로 자른 사진이면 로컬 `blob:` 주소다. */
  url: string | null
  /** 서버가 준 사진 키. 올리는 중이거나 아직 고르지 않았으면 `undefined`다. */
  key: string | undefined
}

export interface BannerDraft {
  pc: ImageDraft
  mobile: ImageDraft
  linkUrl: string
  text: Record<BannerLang, TextDraft>
  startMode: 'now' | 'at'
  /** `YYYY-MM-DDTHH:mm`(KST) — `datetime-local` 값. */
  startAt: string
  /** 고치기를 열 때의 `startAt` — 그대로면 시작을 보내지 않는다(분 단위로 잘려 원래 초가 사라지지 않게). */
  savedStartAt: string
  endMode: 'none' | 'at'
  endAt: string
  /** 새로 넣을 칸 id. */
  addSlotIds: string[]
}

const EMPTY_TEXT: TextDraft = { title: '', description: '', ctaLabel: '' }
const NO_IMAGE: ImageDraft = { url: null, key: undefined }

export const EMPTY_DRAFT: BannerDraft = {
  pc: NO_IMAGE,
  mobile: NO_IMAGE,
  linkUrl: '',
  text: { ko: EMPTY_TEXT, en: EMPTY_TEXT },
  startMode: 'now',
  startAt: '',
  savedStartAt: '',
  endMode: 'none',
  endAt: '',
  addSlotIds: [],
}

const textDraftOf = (text: BannerText): TextDraft => ({
  title: text.title ?? '',
  description: text.description ?? '',
  ctaLabel: text.ctaLabel ?? '',
})

/** 사진이 있는가 — 주소가 비어도 서버가 준 키가 있으면 있다(주소는 CDN 설정이 없는 환경에서 빈다). */
export const hasImage = (image: ImageDraft) =>
  image.url !== null || image.key !== undefined

/** 고치기 — 저장된 시작 시각을 「시각 지정」으로 채운다(「즉시」로 바꾸면 저장 순간이 새 시작이다). */
export function draftOf(banner: MainBanner): BannerDraft {
  const startAt = toKstLocal(Date.parse(banner.startsAt))
  return {
    pc: { url: banner.pcImageUrl, key: banner.pcImageAssetKey ?? undefined },
    mobile: {
      url: banner.mobileImageUrl,
      key: banner.mobileImageAssetKey ?? undefined,
    },
    linkUrl: banner.linkUrl ?? '',
    text: { ko: textDraftOf(banner.text.ko), en: textDraftOf(banner.text.en) },
    startMode: 'at',
    startAt,
    savedStartAt: startAt,
    endMode: banner.endsAt === null ? 'none' : 'at',
    endAt: banner.endsAt === null ? '' : toKstLocal(Date.parse(banner.endsAt)),
    addSlotIds: [],
  }
}

export type DraftErrors = Partial<
  Record<
    | 'pcImage'
    | 'mobileImage'
    | 'linkUrl'
    | `${BannerLang}.${TextField}`
    | 'startAt'
    | 'endAt',
    string
  >
>

const tooLong = (limit: number) =>
  `${limit.toLocaleString('ko-KR')}자까지 넣을 수 있어요`

/** 서버 검증(§4)을 화면에서 먼저 밟는다. `now`는 「즉시」 시작을 비교할 기준이다. */
export function validateDraft(
  draft: BannerDraft,
  now = Date.now(),
): DraftErrors {
  const errors: DraftErrors = {}
  if (!hasImage(draft.pc)) errors.pcImage = 'PC 사진을 올려 주세요'
  if (!hasImage(draft.mobile)) errors.mobileImage = '모바일 사진을 올려 주세요'

  const link = draft.linkUrl.trim()
  if (link === '') errors.linkUrl = '링크 주소를 넣어 주세요'
  else if (
    !(link.startsWith('https://') || link.startsWith('/')) ||
    link.startsWith('//')
  )
    errors.linkUrl =
      'https:// 로 시작하는 주소나 / 로 시작하는 사이트 안 경로를 넣어 주세요'
  else if (link.length > LIMITS.linkUrl)
    errors.linkUrl = tooLong(LIMITS.linkUrl)

  for (const lang of BANNER_LANGS) {
    for (const field of TEXT_FIELDS) {
      if (draft.text[lang][field].trim().length > LIMITS[field])
        errors[`${lang}.${field}`] = tooLong(LIMITS[field])
    }
  }

  const start = draft.startMode === 'now' ? now : fromKstLocal(draft.startAt)
  if (draft.startMode === 'at' && Number.isNaN(start))
    errors.startAt = '시작 시각을 골라 주세요'
  if (draft.endMode === 'at') {
    const end = fromKstLocal(draft.endAt)
    if (Number.isNaN(end)) errors.endAt = '종료 시각을 골라 주세요'
    else if (!Number.isNaN(start) && end <= start)
      errors.endAt = '종료는 시작보다 뒤여야 해요'
  }
  return errors
}

const blankToNull = (value: string) => value.trim() || null

const textBodyOf = (text: TextDraft): BannerText => ({
  title: blankToNull(text.title),
  description: blankToNull(text.description),
  ctaLabel: blankToNull(text.ctaLabel),
})

/**
 * 저장 본문. 만들기의 「즉시」는 시작을 빼서 서버가 저장 시각을 넣게 하고, 고치기의 「즉시」는 지금
 * 시각을 보낸다 — 고치기에서 빼면 원래 시작이 남는다. 문구는 늘 두 언어를 다 보낸다(고치기도 덮는다).
 */
export function bodyOf(draft: BannerDraft, isCreate: boolean): BannerWriteBody {
  const startsAt =
    draft.startMode === 'at'
      ? !isCreate && draft.startAt === draft.savedStartAt
        ? undefined
        : new Date(fromKstLocal(draft.startAt)).toISOString()
      : isCreate
        ? undefined
        : new Date().toISOString()
  return {
    ...(draft.pc.key === undefined ? {} : { pcImageAssetKey: draft.pc.key }),
    ...(draft.mobile.key === undefined
      ? {}
      : { mobileImageAssetKey: draft.mobile.key }),
    linkUrl: draft.linkUrl.trim(),
    text: { ko: textBodyOf(draft.text.ko), en: textBodyOf(draft.text.en) },
    ...(startsAt === undefined ? {} : { startsAt }),
    endsAt:
      draft.endMode === 'at'
        ? new Date(fromKstLocal(draft.endAt)).toISOString()
        : null,
    addToSlots: SLOTS.filter((slot) => draft.addSlotIds.includes(slot.id)).map(
      ({ lang, device }) => ({ lang, device }),
    ),
  }
}

/** 칸에 넣을 때 보는 내용 — 기기별 사진과 언어별 문구 칸이 채워졌는가. */
export interface SlotContent {
  hasImage: Record<BannerDevice, boolean>
  text: Record<BannerLang, Record<TextField, boolean>>
}

export function contentOfBanner(banner: MainBanner): SlotContent {
  const filled = (text: BannerText) => ({
    title: text.title !== null,
    description: text.description !== null,
    ctaLabel: text.ctaLabel !== null,
  })
  return {
    hasImage: {
      pc: banner.pcImageAssetKey !== null,
      mobile: banner.mobileImageAssetKey !== null,
    },
    text: { ko: filled(banner.text.ko), en: filled(banner.text.en) },
  }
}

export function contentOfDraft(draft: BannerDraft): SlotContent {
  const filled = (text: TextDraft) => ({
    title: text.title.trim() !== '',
    description: text.description.trim() !== '',
    ctaLabel: text.ctaLabel.trim() !== '',
  })
  return {
    hasImage: { pc: hasImage(draft.pc), mobile: hasImage(draft.mobile) },
    text: { ko: filled(draft.text.ko), en: filled(draft.text.en) },
  }
}

const MISSING_FIELD: Record<TextField, string> = {
  title: '제목이 없어요',
  description: '설명이 없어요',
  ctaLabel: 'CTA 버튼 문구가 없어요',
}

/**
 * 칸에 넣기 전 확인할 것 — 넣을 칸의 기기 사진, 언어 문구 칸 중 빈 것을 하나씩 든다. 칸이 여럿이면 어느
 * 칸에 해당하는지 뒤에 붙인다. 모두 일부러 비웠을 수 있어 막지 않고 확인만 받는다. 1위 방은 없다.
 */
export function slotWarnings(
  banner: MainBanner | null,
  content: SlotContent,
  slots: SlotKey[],
): string[] {
  if (banner?.kind === 'COWATCH_TOP') return []
  const where = (picked: SlotKey[]) =>
    slots.length > 1
      ? ` (${picked.map((slot) => slotLabel(slot)).join(' · ')} 칸)`
      : ''
  const images = BANNER_DEVICES.flatMap((device) => {
    const picked = slots.filter((slot) => slot.device === device)
    return picked.length > 0 && !content.hasImage[device]
      ? [`${DEVICE_LABELS[device]} 사진이 없어요${where(picked)}`]
      : []
  })
  const texts = BANNER_LANGS.flatMap((lang) => {
    const picked = slots.filter((slot) => slot.lang === lang)
    if (picked.length === 0) return []
    return TEXT_FIELDS.filter((field) => !content.text[lang][field]).map(
      (field) => `${LANG_LABELS[lang]} ${MISSING_FIELD[field]}${where(picked)}`,
    )
  })
  return [...images, ...texts]
}

function slotLabel({ lang, device }: SlotKey) {
  return `${LANG_LABELS[lang]} ${DEVICE_LABELS[device]}`
}

/** `YYYY-MM-DDTHH:mm`(KST 벽시계) → `MM/DD HH:mm`. */
const shortLocal = (local: string) =>
  `${local.slice(5, 7)}/${local.slice(8, 10)} ${local.slice(11, 16)}`

/** 편집 중인 게시 기간 — 저장 전이라 「즉시」는 저장하는 순간이다. */
export function draftPeriodText(draft: BannerDraft) {
  const start =
    draft.startMode === 'now' ? '저장하는 즉시' : shortLocal(draft.startAt)
  const end =
    draft.endMode === 'at' ? shortLocal(draft.endAt) : '종료 없음 · 직접 내림'
  return `${start} ~ ${end}`
}
