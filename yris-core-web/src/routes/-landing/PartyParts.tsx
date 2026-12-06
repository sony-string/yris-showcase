import { useState } from 'react'
import { useTranslation } from 'react-i18next'
import type { PartyMember } from './party-demo-data'

/** 같이보기 챕터 목업이 함께 쓰는 작은 조각 — 아바타·그림. 데모 멈춤 버튼은 공용 `LandingDemoToggle`. */

/**
 * 닉네임 첫 글자 동그라미 — 어두운 패널 위 중립색. 나만 흰 동그라미로 구분한다(색 다발을 쓰지 않는다).
 * 이름이 바로 옆에 있어 장식이다.
 */
export function PartyAvatar({
  member,
  className = 'size-8 text-base',
}: {
  member: PartyMember
  className?: string
}) {
  const { t } = useTranslation()

  const tone =
    member === 'me'
      ? 'bg-on-landing-screen text-landing-screen'
      : 'bg-landing-screen-raised text-on-landing-screen-muted'

  return (
    <span
      aria-hidden
      className={`inline-grid shrink-0 place-items-center rounded-full font-bold ${tone} ${className}`}
    >
      {Array.from(t(`landing.cowatch.nick.${member}`))[0]}
    </span>
  )
}

interface PartyPosterProps {
  /** 그림 주소(TMDB 장면) — 실패하면 평평한 자리표시를 그린다. */
  url: string
  /** 크기·자리. */
  className: string
  /** 넓은 자리용 여러 해상도(`srcSet`)와 표시 폭(`sizes`). */
  srcSet?: string
  sizes?: string
}

/**
 * 장식 그림 — 무엇을 보여 주는지는 바깥의 제목·설명이 말해 대체 텍스트를 비운다. 챕터 아래쪽에만 나오므로
 * 늦게 받는다(자리 크기는 쓰는 쪽 상자가 정해 그림이 와도 배치가 흔들리지 않는다). 자리표시는 평평한 면이다.
 */
export function PartyPoster({
  url,
  className,
  srcSet,
  sizes,
}: PartyPosterProps) {
  const [failedUrl, setFailedUrl] = useState<string | null>(null)

  if (failedUrl !== url) {
    return (
      <img
        src={url}
        srcSet={srcSet}
        sizes={sizes}
        alt=""
        draggable={false}
        loading="lazy"
        decoding="async"
        className={`object-cover ${className}`}
        onError={() => setFailedUrl(url)}
      />
    )
  }
  return (
    <span
      aria-hidden
      className={`bg-landing-screen-raised block ${className}`}
    />
  )
}
