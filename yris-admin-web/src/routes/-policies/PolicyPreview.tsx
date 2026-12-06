/*
 * 원본: yris-core-web/src/components/PolicyDocument.tsx:36-93 (사용자 정책 페이지 본문 영역).
 * 원본의 모양(제목·메타 줄·본문)이 바뀌면 이 파일을 함께 고친다(ARCH-FDH-289 §7 · LD-3).
 */
import { SegmentedControl, SegmentedControlItem } from '@astryxdesign/core'
import { Heading } from '@astryxdesign/core/Heading'
import { Text } from '@astryxdesign/core/Text'
import type { PolicySlug } from '@/schemas/policies'
import type { PolicyLang } from './draft-state'
import {
  POLICY_MESSAGES,
  previewEmptyDetail,
  previewEmptyTitle,
  previewTitle,
} from './messages'

/**
 * 미리보기 메타 줄 — 작성 중이면 `v{n} · 시행 전`, 시행된 버전이면 사용자 웹과 같은
 * `new Intl.DateTimeFormat(lang)` 날짜다(SPEC-FDH-289-admin-fe §2 미리보기 · §3.5).
 */
export function previewMeta(
  version: number,
  publishedAt: string | null,
  lang: PolicyLang,
): string {
  if (publishedAt === null) return `v${version} · 시행 전`
  const at = new Date(publishedAt)
  // 파싱이 안 되면 받은 값을 그대로 둔다 — Intl 은 잘못된 날짜에 예외를 던진다.
  if (Number.isNaN(at.getTime())) return `v${version} · ${publishedAt}`
  return `v${version} · ${new Intl.DateTimeFormat(lang).format(at)}`
}

interface PolicyPreviewProps {
  slug: PolicySlug
  lang: PolicyLang
  version: number
  /** 작성 중이면 null — 메타 줄이 「시행 전」이 된다. */
  publishedAt: string | null
  /** 저장 전 편집 값 그대로다. 빈 문자열이면 점선 빈 상자를 그린다. */
  body: string
}

/**
 * 사용자 정책 페이지 본문 영역의 재현(LD-3) — 제목 Astryx `Heading` 1단계, 메타 `Text` sm·secondary,
 * 본문 `whitespace-pre-line`.
 *
 * 제목은 보기 크기만 1단계다. 이 화면에는 버전 제목 h1이 이미 있어 접근성 단계는 2로 낮춘다
 * (`accessibilityLevel`) — 한 화면에 h1이 둘이면 화면 낭독기의 제목 탐색이 흐려진다.
 */
export function PolicyPreview({
  slug,
  lang,
  version,
  publishedAt,
  body,
}: PolicyPreviewProps) {
  return (
    <section className="flex flex-col gap-4">
      <Heading level={1} accessibilityLevel={2}>
        {previewTitle(slug, lang)}
      </Heading>
      <Text size="sm" color="secondary">
        {previewMeta(version, publishedAt, lang)}
      </Text>
      {body === '' ? (
        <div
          data-testid="policy-preview-empty"
          className="border-border-strong flex flex-col items-center gap-1.5 rounded-[10px] border border-dashed px-6 py-8 text-center"
        >
          <p className="text-primary text-[13px] font-bold">
            {previewEmptyTitle(lang)}
          </p>
          <p className="text-secondary text-[11px]">
            {previewEmptyDetail(lang)}
          </p>
        </div>
      ) : (
        // 서버가 준 본문은 마크업이 아니라 텍스트다 — 줄바꿈만 살린다(원본과 같다).
        <div
          data-testid="policy-preview-body"
          className="text-primary whitespace-pre-line"
        >
          {body}
        </div>
      )}
    </section>
  )
}

interface PreviewPanelProps extends PolicyPreviewProps {
  /** 시행본 화면 — 머리 오른쪽 안내가 「데스크톱 폭 하나 · 읽기 전용」이 된다. */
  isReadOnly: boolean
  onLangChange: (lang: PolicyLang) => void
}

/** 미리보기 카드 — 머리(이름·폭 안내·언어 세그먼트)와 사용자 화면 틀(시안 2A·4A). */
export function PreviewPanel({
  isReadOnly,
  onLangChange,
  ...preview
}: PreviewPanelProps) {
  return (
    <section
      aria-label={POLICY_MESSAGES.previewTitle}
      className="bg-surface flex min-w-0 flex-col gap-3 rounded-[14px] px-5 py-5"
    >
      <div className="flex flex-wrap items-center justify-between gap-3">
        <h2 className="text-primary text-[13px] font-bold">
          {POLICY_MESSAGES.previewTitle}
        </h2>
        <div className="flex items-center gap-3">
          <p className="text-secondary/70 text-[10px]">
            {isReadOnly
              ? POLICY_MESSAGES.previewWidthReadOnly
              : POLICY_MESSAGES.previewWidth}
          </p>
          {/* 편집 칸의 세그먼트와 따로 움직인다(SPEC §2 미리보기). */}
          <SegmentedControl
            label={POLICY_MESSAGES.previewLangLabel}
            size="sm"
            value={preview.lang}
            onChange={(value) => onLangChange(value === 'en' ? 'en' : 'ko')}
          >
            <SegmentedControlItem value="ko" label="한국어" />
            <SegmentedControlItem value="en" label="영어" />
          </SegmentedControl>
        </div>
      </div>
      <div className="border-border max-h-[760px] overflow-y-auto rounded-[10px] border px-8 py-7">
        <PolicyPreview {...preview} />
      </div>
    </section>
  )
}
