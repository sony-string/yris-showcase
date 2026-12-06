import { useEffect, useRef, useState } from 'react'
import type { ReactNode } from 'react'
import { Link, useNavigate } from '@tanstack/react-router'
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query'
import {
  Banner,
  SegmentedControl,
  SegmentedControlItem,
  TextArea,
  TextInput,
} from '@astryxdesign/core'
import {
  MAIN_BANNER_KEY,
  createMainBanner,
  deleteMainBanner,
  mainBannerListQueryOptions,
  updateMainBanner,
  uploadBannerImage,
} from '@/api/main-banners'
import { useConfirm } from '@/components/confirm/use-confirm'
import { PosterCropDialog } from '@/components/poster/PosterCropDialog'
import { POSTER_ACCEPT, POSTER_LABELS } from '@/components/poster/poster-files'
import type { PosterKind } from '@/components/poster/poster-export'
import { usePosterCrop } from '@/components/poster/use-poster-crop'
import type { PosterNotice } from '@/components/poster/use-poster-crop'
import { BANNER_DEVICES, BANNER_LANGS } from '@/schemas/main-banners'
import type {
  BannerDevice,
  BannerLang,
  MainBanner,
} from '@/schemas/main-banners'
import { BUTTON } from '../-cowatch-titles/ui'
import { FIELD } from '../-chatbot/ui'
import { PcStack, PhoneFrame } from './BannerPreview'
import { useSlotWarning } from './SlotWarningDialog'
import type { SlideContent } from './BannerPreview'
import {
  DEVICE_LABELS,
  EMPTY_DRAFT,
  LANG_LABELS,
  LIMITS,
  SLOTS,
  TEXT_FIELDS,
  bodyOf,
  contentOfDraft,
  draftOf,
  draftPeriodText,
  hasImage,
  slotCount,
  slotWarnings,
  validateDraft,
} from './display'
import type { BannerDraft, DraftErrors, ImageDraft } from './display'

/** 기기별 자르기 틀 — PC 5:2 · 1860×744, 모바일 4:3 · 1200×900(§5). */
const IMAGE_KINDS = {
  pc: 'main-banner-pc',
  mobile: 'main-banner-mobile',
} as const satisfies Record<BannerDevice, PosterKind>

/** 자르기 도구 안내는 포스터 칸 문구라 이 화면 말로 옮긴다 — 이유(제목)는 살리고 뒤는 사진으로. */
const noticeText = (notice: PosterNotice | null) =>
  notice &&
  `${notice.title.replaceAll('포스터', '사진')} — 다른 파일을 골라 주세요. 지금 사진은 그대로예요`

const SEGMENT = (on: boolean) =>
  `h-9 rounded-lg border px-3 text-[13px] ${
    on
      ? 'border-accent bg-accent text-on-accent'
      : 'border-border-strong bg-surface text-primary'
  }`

/**
 * 배너 편집 (SPEC-FDH-391 §5 편집 · US-4) — 왼쪽 입력, 오른쪽 미리보기.
 *
 * 사진은 PC(5:2)·모바일(4:3) 두 장을 포스터와 같은 자르기 창으로 잘라 따로 올린다. 자른 사진은 곧바로
 * 미리보기에 그리고, 올리는 동안은 저장을 잠근다. 문구는 한국어·영어를 따로 넣는다(모두 선택). 검증은 서버 규칙(§4)을 화면에서 먼저 밟고, 저장을 눌렀을 때 처음 보인다.
 */
export function BannerEditor({ banner }: { banner?: MainBanner }) {
  const isCreate = banner === undefined
  const navigate = useNavigate()
  const confirm = useConfirm()
  const slotWarning = useSlotWarning()
  const queryClient = useQueryClient()
  const list = useQuery(mainBannerListQueryOptions())

  const [draft, setDraft] = useState<BannerDraft>(() =>
    banner ? draftOf(banner) : EMPTY_DRAFT,
  )
  const [submitted, setSubmitted] = useState(false)
  const [textLang, setTextLang] = useState<BannerLang>('ko')
  const [previewLang, setPreviewLang] = useState<BannerLang>('ko')
  const [device, setDevice] = useState<BannerDevice>('pc')
  const [uploading, setUploading] = useState<Record<BannerDevice, boolean>>({
    pc: false,
    mobile: false,
  })
  const [imageError, setImageError] = useState<
    Record<BannerDevice, string | null>
  >({ pc: null, mobile: null })
  /** 지금 그리는 로컬 사진 주소 — 바꾸거나 떠날 때 놓는다. */
  const localUrls = useRef<Partial<Record<BannerDevice, string>>>({})
  /** PC로 고른 원본 — 모바일이 비어 있으면 같은 원본으로 모바일 자르기를 이어 연다. */
  const pcSource = useRef<File | null>(null)

  // 떠날 때 로컬 미리보기 주소를 놓는다.
  useEffect(
    () => () => {
      for (const url of Object.values(localUrls.current))
        URL.revokeObjectURL(url)
    },
    [],
  )

  const errors: DraftErrors = submitted ? validateDraft(draft) : {}
  const update = (patch: Partial<BannerDraft>) =>
    setDraft((prev) => ({ ...prev, ...patch }))
  const setImage = (target: BannerDevice, image: ImageDraft) =>
    setDraft((prev) => ({ ...prev, [target]: image }))
  const setText = (field: (typeof TEXT_FIELDS)[number], value: string) =>
    setDraft((prev) => ({
      ...prev,
      text: {
        ...prev.text,
        [textLang]: { ...prev.text[textLang], [field]: value },
      },
    }))

  /** 잘라 만든 WebP를 곧바로 그리고 뒤에서 올린다. 실패하면 그 칸을 원래 사진으로 돌린다. */
  async function uploadImage(target: BannerDevice, file: File) {
    const previous = draft[target]
    const url = URL.createObjectURL(file)
    setImage(target, { url, key: undefined })
    setUploading((prev) => ({ ...prev, [target]: true }))
    try {
      const uploaded = await uploadBannerImage(file)
      const old = localUrls.current[target]
      if (old) URL.revokeObjectURL(old)
      localUrls.current[target] = url
      setImage(target, { url, key: uploaded.imageAssetKey })
    } catch {
      URL.revokeObjectURL(url)
      setImage(target, previous)
      setImageError((prev) => ({
        ...prev,
        [target]: '사진을 올리지 못했어요. 다시 시도해 주세요',
      }))
    } finally {
      setUploading((prev) => ({ ...prev, [target]: false }))
    }
  }

  const mobileCrop = usePosterCrop(IMAGE_KINDS.mobile, {
    onNotice: (notice) =>
      setImageError((prev) => ({ ...prev, mobile: noticeText(notice) })),
    onExported: (file) => void uploadImage('mobile', file),
  })
  const pcCrop = usePosterCrop(IMAGE_KINDS.pc, {
    onNotice: (notice) =>
      setImageError((prev) => ({ ...prev, pc: noticeText(notice) })),
    onExported: (file) => {
      void uploadImage('pc', file)
      // 모바일 칸이 비어 있으면 같은 원본으로 모바일도 잘라 받는다 — 취소하면 빈 채로 둔다.
      if (pcSource.current && !hasImage(draft.mobile) && !uploading.mobile)
        void mobileCrop.pick(pcSource.current)
    },
  })
  const crops = { pc: pcCrop, mobile: mobileCrop }
  const isImageBusy = BANNER_DEVICES.some(
    (d) => uploading[d] || crops[d].isReading || crops[d].isExporting,
  )

  function pickImage(target: BannerDevice, file: File | undefined) {
    if (!file) return
    if (target === 'pc') pcSource.current = file
    void crops[target].pick(file)
  }

  const save = useMutation({
    mutationFn: () =>
      isCreate
        ? createMainBanner(bodyOf(draft, true))
        : updateMainBanner(banner.id, bodyOf(draft, false)),
    onSuccess: async () => {
      await queryClient.invalidateQueries({ queryKey: MAIN_BANNER_KEY })
      void navigate({ to: '/main-banners' })
    },
  })

  const remove = useMutation({
    mutationFn: deleteMainBanner,
    onSuccess: async () => {
      await queryClient.invalidateQueries({ queryKey: MAIN_BANNER_KEY })
      void navigate({ to: '/main-banners' })
    },
  })

  async function handleSubmit() {
    setSubmitted(true)
    const found = validateDraft(draft)
    if (Object.keys(found).length > 0) {
      // 걸린 문구가 다른 언어 탭에만 있으면 그 탭을 연다.
      const hasError = (lang: BannerLang) =>
        TEXT_FIELDS.some((field) => found[`${lang}.${field}`])
      if (!hasError(textLang)) {
        const other = BANNER_LANGS.find(hasError)
        if (other) setTextLang(other)
      }
      return
    }
    const slots = SLOTS.filter((slot) => draft.addSlotIds.includes(slot.id))
    const ok = await slotWarning.ask(
      slotWarnings(banner ?? null, contentOfDraft(draft), slots),
      draftPeriodText(draft),
      '저장하고 넣기',
    )
    if (ok) save.mutate()
  }

  async function handleDelete() {
    const ok = await confirm({
      title: '이 배너를 지울까요?',
      description: '들어 있는 모든 칸에서 함께 빠져요. 되돌릴 수 없어요.',
      confirmLabel: '삭제',
      cancelLabel: '취소',
      destructive: true,
    })
    if (ok && banner) remove.mutate(banner.id)
  }

  const previewText = draft.text[previewLang]
  const front: SlideContent = {
    key: 'draft',
    imageUrl: draft[device].url,
    title: previewText.title.trim() || null,
    description: previewText.description.trim() || null,
    ctaLabel: previewText.ctaLabel.trim() || null,
  }
  const text = draft.text[textLang]
  const textError = (field: (typeof TEXT_FIELDS)[number]) => {
    const message = errors[`${textLang}.${field}`]
    return message ? { type: 'error' as const, message } : undefined
  }

  return (
    <div className="flex flex-col gap-[18px]">
      <div className="flex flex-col gap-1">
        <span className="text-secondary text-[13px]">
          <Link to="/main-banners" className="text-secondary">
            메인 배너
          </Link>{' '}
          › {isCreate ? '새 배너' : '배너 고치기'}
        </span>
        <h1 className="text-primary text-[26px] font-bold">
          {isCreate ? '새 배너' : '배너 고치기'}
        </h1>
      </div>

      <div className="flex items-start gap-6">
        <form
          aria-label="배너 입력"
          noValidate
          onSubmit={(event) => {
            event.preventDefault()
            void handleSubmit()
          }}
          className="border-border bg-surface flex w-[500px] shrink-0 flex-col gap-[18px] rounded-xl border p-6"
        >
          <div className="flex flex-col gap-1.5">
            <div className="grid grid-cols-[3fr_2fr] gap-3">
              {BANNER_DEVICES.map((target) => (
                <ImageField
                  key={target}
                  kind={IMAGE_KINDS[target]}
                  image={draft[target]}
                  status={
                    crops[target].isReading
                      ? '읽는 중…'
                      : uploading[target]
                        ? '올리는 중…'
                        : null
                  }
                  error={imageError[target] ?? errors[`${target}Image`]}
                  onPick={(file) => pickImage(target, file)}
                />
              ))}
            </div>
            <span className="text-secondary text-[12px]">
              JPG·PNG·WebP 원본을 골라 칸 비율로 잘라 올려요. PC 사진을 먼저
              고르면 같은 원본으로 모바일 자르기가 이어 열려요.
            </span>
          </div>

          <TextInput
            label="링크 주소"
            description="필수 · https:// 로 시작하는 주소나 / 로 시작하는 사이트 안 경로"
            value={draft.linkUrl}
            placeholder="https://yris.live/… 또는 /anime/1/guide"
            onChange={(value) => update({ linkUrl: value })}
            status={
              errors.linkUrl
                ? { type: 'error', message: errors.linkUrl }
                : undefined
            }
          />
          <div className="flex flex-col gap-3">
            <div className="flex items-center justify-between">
              <Label>문구</Label>
              <SegmentedControl
                label="문구 언어"
                size="sm"
                value={textLang}
                onChange={(value) => {
                  setTextLang(value as BannerLang)
                  setPreviewLang(value as BannerLang)
                }}
              >
                {BANNER_LANGS.map((lang) => (
                  <SegmentedControlItem
                    key={lang}
                    value={lang}
                    label={LANG_LABELS[lang]}
                  />
                ))}
              </SegmentedControl>
            </div>
            <TextInput
              label={`${LANG_LABELS[textLang]} 제목`}
              description={`선택 · ${text.title.length}/${LIMITS.title}`}
              value={text.title}
              onChange={(value) => setText('title', value)}
              status={textError('title')}
            />
            <TextArea
              label={`${LANG_LABELS[textLang]} 오버레이 설명`}
              description="선택"
              rows={2}
              maxLength={LIMITS.description}
              value={text.description}
              onChange={(value) => setText('description', value)}
              status={textError('description')}
            />
            <TextInput
              label={`${LANG_LABELS[textLang]} CTA 버튼 문구`}
              description={`선택 · 비우면 버튼 없음 · ${text.ctaLabel.length}/${LIMITS.ctaLabel}`}
              value={text.ctaLabel}
              onChange={(value) => setText('ctaLabel', value)}
              status={textError('ctaLabel')}
            />
            <span className="text-secondary text-[12px]">
              문구가 없는 언어권에는 사진만 나가요.
            </span>
          </div>

          <fieldset className="flex flex-col gap-2">
            <legend className="text-primary pb-1.5 text-[13px] font-bold">
              게시 기간
            </legend>
            <PeriodRow
              label="시작"
              options={[
                { value: 'now', label: '즉시' },
                { value: 'at', label: '시각 지정' },
              ]}
              mode={draft.startMode}
              onMode={(mode) =>
                update({ startMode: mode as BannerDraft['startMode'] })
              }
              inputLabel="시작 시각"
              showInput={draft.startMode === 'at'}
              value={draft.startAt}
              onValue={(value) => update({ startAt: value })}
              error={errors.startAt}
            />
            <PeriodRow
              label="종료"
              options={[
                { value: 'none', label: '없음 · 직접 내림' },
                { value: 'at', label: '시각 지정' },
              ]}
              mode={draft.endMode}
              onMode={(mode) =>
                update({ endMode: mode as BannerDraft['endMode'] })
              }
              inputLabel="종료 시각"
              showInput={draft.endMode === 'at'}
              value={draft.endAt}
              onValue={(value) => update({ endAt: value })}
              error={errors.endAt}
            />
            <span className="text-secondary text-[12px]">한국 시간이에요.</span>
          </fieldset>

          <fieldset className="flex flex-col gap-2">
            <legend className="text-primary pb-0.5 text-[13px] font-bold">
              칸에 넣기
            </legend>
            <span className="text-secondary text-[12px]">
              고른 칸의 맨 뒤에 들어가요. 순서는 「배너 순서 설정」 탭에서
              바꿔요.
            </span>
            <div className="grid grid-cols-2 gap-2">
              {SLOTS.map((slot) => {
                const already = banner?.placements.find(
                  (p) => p.lang === slot.lang && p.device === slot.device,
                )
                const on =
                  already !== undefined || draft.addSlotIds.includes(slot.id)
                const count = list.data ? slotCount(list.data, slot) : null
                const hint = already
                  ? `이미 들어 있음 · ${already.position}번째`
                  : on
                    ? count === null
                      ? '맨 뒤에 들어감'
                      : `${count + 1}번째로 들어감`
                    : '넣지 않음'
                return (
                  <button
                    key={slot.id}
                    type="button"
                    aria-pressed={on}
                    disabled={already !== undefined}
                    onClick={() =>
                      update({
                        addSlotIds: on
                          ? draft.addSlotIds.filter((id) => id !== slot.id)
                          : [...draft.addSlotIds, slot.id],
                      })
                    }
                    className={`text-primary flex h-[52px] flex-col items-start justify-center gap-0.5 rounded-lg px-3 text-left text-[13px] disabled:cursor-default ${
                      on
                        ? 'border-accent bg-muted border-[1.5px]'
                        : 'border-border-strong bg-surface border border-dashed'
                    }`}
                  >
                    <span className="font-bold">{slot.label}</span>
                    <span className="text-[12px] opacity-80">{hint}</span>
                  </button>
                )
              })}
            </div>
          </fieldset>

          {save.isError && (
            <Banner
              status="error"
              title="저장하지 못했어요"
              description="입력을 확인하고 다시 시도해 주세요."
            />
          )}
          {remove.isError && (
            <Banner
              status="error"
              title="지우지 못했어요"
              description="다시 시도해 주세요."
            />
          )}

          <div className="border-border flex items-center justify-between border-t pt-4">
            {isCreate ? (
              <span />
            ) : (
              <button
                type="button"
                onClick={() => void handleDelete()}
                disabled={remove.isPending}
                className="text-brand-coral h-10 px-3.5 text-[14px]"
              >
                삭제
              </button>
            )}
            <div className="flex gap-2">
              <Link to="/main-banners" className={BUTTON.outline}>
                취소
              </Link>
              <button
                type="submit"
                disabled={isImageBusy || save.isPending}
                className={BUTTON.dark}
              >
                {isImageBusy
                  ? '사진 올리는 중…'
                  : save.isPending
                    ? '저장 중…'
                    : '저장'}
              </button>
            </div>
          </div>
        </form>
        {slotWarning.dialog}

        <section
          aria-label="미리보기"
          className="border-border bg-surface flex min-w-0 flex-1 flex-col gap-3.5 rounded-xl border p-5"
        >
          <div className="flex items-center justify-between">
            <span className="text-primary text-[15px] font-bold">미리보기</span>
            <div className="flex gap-2">
              <SegmentedControl
                label="미리보기 언어"
                size="sm"
                value={previewLang}
                onChange={(value) => setPreviewLang(value as BannerLang)}
              >
                {BANNER_LANGS.map((lang) => (
                  <SegmentedControlItem
                    key={lang}
                    value={lang}
                    label={LANG_LABELS[lang]}
                  />
                ))}
              </SegmentedControl>
              <SegmentedControl
                label="기기"
                size="sm"
                value={device}
                onChange={(value) => setDevice(value as BannerDevice)}
              >
                {BANNER_DEVICES.map((d) => (
                  <SegmentedControlItem
                    key={d}
                    value={d}
                    label={DEVICE_LABELS[d]}
                  />
                ))}
              </SegmentedControl>
            </div>
          </div>
          <div className="border-border bg-muted/50 flex flex-col items-center gap-2.5 rounded-[10px] border px-6 py-7">
            {device === 'pc' ? (
              <>
                <PcStack
                  className="w-full max-w-[600px]"
                  slides={[
                    front,
                    { key: 'back-1', imageUrl: null },
                    { key: 'back-2', imageUrl: null },
                  ]}
                />
                <span className="text-secondary self-start text-[12px]">
                  실제 크기 860×344의 약 60% · 뒤 장은 다른 배너 자리
                </span>
              </>
            ) : (
              <PhoneFrame slide={front} total={3} index={0} />
            )}
          </div>
          <p className="text-secondary text-[12px]">
            입력하는 대로 바로 바뀌어요. 저장 전까지 사용자 화면에는 나가지
            않아요.
          </p>
        </section>
      </div>

      {BANNER_DEVICES.map((target) => {
        const crop = crops[target]
        return (
          crop.cropping !== null && (
            <PosterCropDialog
              key={target}
              kind={IMAGE_KINDS[target]}
              imageUrl={crop.cropping.imageUrl}
              image={crop.cropping.image}
              isExporting={crop.isExporting}
              onCancel={crop.cancel}
              onApply={(area) => void crop.apply(area)}
              onImageError={crop.failImage}
            />
          )
        )
      })}
    </div>
  )
}

function Label({
  children,
  required,
}: {
  children: ReactNode
  required?: boolean
}) {
  return (
    <span className="text-primary text-[13px] font-bold">
      {children}
      {required && <span className="text-brand-coral"> *</span>}
    </span>
  )
}

/** 사진 칸 하나 — 고르면 그 칸 비율 자르기 창이 열린다. */
function ImageField({
  kind,
  image,
  status,
  error,
  onPick,
}: {
  kind: PosterKind
  image: ImageDraft
  status: string | null
  error: string | null | undefined
  onPick: (file: File | undefined) => void
}) {
  const { name, ratio } = POSTER_LABELS[kind]
  const input = useRef<HTMLInputElement>(null)
  const aspect = kind === 'main-banner-pc' ? 'aspect-[5/2]' : 'aspect-[4/3]'
  return (
    <div className="flex min-w-0 flex-col gap-1.5">
      <Label required>{`${name} ${ratio}`}</Label>
      <input
        ref={input}
        type="file"
        accept={POSTER_ACCEPT}
        aria-label={`${name} 파일`}
        className="hidden"
        onChange={(event) => {
          onPick(event.target.files?.[0])
          event.target.value = ''
        }}
      />
      {image.url !== null || image.key !== undefined ? (
        <div
          className={`border-border bg-muted relative overflow-hidden rounded-[10px] border ${aspect}`}
        >
          {image.url && (
            <img
              src={image.url}
              alt={`올린 ${name}`}
              className="size-full object-cover"
            />
          )}
          <button
            type="button"
            aria-label={`${name} 바꾸기`}
            onClick={() => input.current?.click()}
            className="bg-surface/90 text-primary absolute right-2 bottom-2 h-7 rounded-lg px-2.5 text-[12px] font-bold"
          >
            {status ?? '바꾸기'}
          </button>
        </div>
      ) : (
        <button
          type="button"
          aria-label={`${name} 고르기`}
          onClick={() => input.current?.click()}
          className={`border-border-strong bg-muted text-secondary flex items-center justify-center rounded-[10px] border border-dashed text-[13px] ${aspect} ${
            error ? 'border-error' : ''
          }`}
        >
          {status ?? '사진 고르기'}
        </button>
      )}
      {error && (
        <span role="alert" className="text-error text-[12px]">
          {error}
        </span>
      )}
    </div>
  )
}

function PeriodRow({
  label,
  options,
  mode,
  onMode,
  inputLabel,
  showInput,
  value,
  onValue,
  error,
}: {
  label: string
  options: { value: string; label: string }[]
  mode: string
  onMode: (mode: string) => void
  inputLabel: string
  showInput: boolean
  value: string
  onValue: (value: string) => void
  error?: string
}) {
  return (
    <div className="flex flex-col gap-1">
      <div className="flex items-center gap-2.5 text-[14px]">
        <span className="text-secondary w-9">{label}</span>
        {options.map((option) => (
          <button
            key={option.value}
            type="button"
            aria-pressed={mode === option.value}
            onClick={() => onMode(option.value)}
            className={SEGMENT(mode === option.value)}
          >
            {option.label}
          </button>
        ))}
        {showInput && (
          <input
            type="datetime-local"
            aria-label={inputLabel}
            step={60}
            value={value}
            onChange={(event) => onValue(event.target.value)}
            className={`${FIELD} w-[200px] ${error ? 'border-error' : ''}`}
          />
        )}
      </div>
      {error && (
        <span role="alert" className="text-error pl-[46px] text-[12px]">
          {error}
        </span>
      )}
    </div>
  )
}
