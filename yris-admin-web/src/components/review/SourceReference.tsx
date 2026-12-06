import { REVIEW_MESSAGES } from './messages'

interface SourceReferenceProps {
  english: string
  korean: string
}

/** 한국어 뷰에서 원천 사실을 고칠 때 — 영어 원문이 정본이고 한국어는 참고다. */
export function SourceReference({ english, korean }: SourceReferenceProps) {
  return (
    <dl className="bg-muted flex flex-col gap-1 rounded-[8px] px-3 py-2.5 text-[12px]">
      <dt className="text-secondary">영어 원문 현재 값</dt>
      <dd className="text-primary break-all">{english}</dd>
      <dt className="text-secondary">한국어 현재 값(참고)</dt>
      <dd className="text-primary break-all">{korean}</dd>
      <dd className="text-secondary">{REVIEW_MESSAGES.correctionKoFollows}</dd>
    </dl>
  )
}
