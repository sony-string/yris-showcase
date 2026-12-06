import { useState } from 'react'

/**
 * 편성 작품 그림 — 편성표 블록·로비 방송 띠·편성하기 미리보기가 작품 색 면 위에 얹는다. 그림은 꾸밈이라
 * 대체 텍스트를 비운다(작품명은 옆 글자가 말한다). 주소가 없거나 불러오지 못하면 아무것도 그리지 않아
 * 그림 없는 작품 색 단색 면이 그대로 남는다. 같이보기 카드 커버(`CowatchCover`)는 실패하면 자리표시 면을
 * 그려 작품 색을 덮으므로 여기서는 쓰지 않는다.
 *
 * URL은 서버가 CDN 주소를 붙인 절대값이라 그대로 쓴다.
 */

/** 불러오지 못한 주소를 기억한다 — 재조회로 주소가 바뀌면 새 그림을 다시 시도한다. */
function useArtUrl(url: string | null) {
  const [failedUrl, setFailedUrl] = useState<string | null>(null)
  return {
    src: url !== null && failedUrl !== url ? url : null,
    handleError: () => setFailedUrl(url),
  }
}

interface ScheduleArtBackdropProps {
  url: string | null
  /** 그림 위에 덮는 작품 색 막 — 흰 글자가 늘 읽히게 진하게 둔다. */
  veilClassName: string
  /** 첫 화면에 크게 보이는 자리(로비 띠)면 즉시 불러온다. */
  isEager?: boolean
}

/**
 * 면 전체를 덮는 배경 그림과 그 위 작품 색 막. 부모는 `isolate`(쌓임 맥락)여야 한다 — 이 층이 부모 바탕색
 * 위, 글자 아래(`-z-10`)에 깔린다.
 */
export function ScheduleArtBackdrop({
  url,
  veilClassName,
  isEager = false,
}: ScheduleArtBackdropProps) {
  const { src, handleError } = useArtUrl(url)

  if (src === null) return null
  return (
    <span aria-hidden className="absolute inset-0 -z-10 overflow-hidden">
      <img
        src={src}
        alt=""
        className="size-full object-cover"
        loading={isEager ? undefined : 'lazy'}
        onError={handleError}
      />
      <span className={`absolute inset-0 ${veilClassName}`} />
    </span>
  )
}

interface ScheduleCoverThumbProps {
  url: string | null
  /** 폭 — 높이는 16:9로 따라간다. */
  className: string
  isEager?: boolean
}

/** 16:9 작은 커버 썸네일 — 둥근 모서리. */
export function ScheduleCoverThumb({
  url,
  className,
  isEager = false,
}: ScheduleCoverThumbProps) {
  const { src, handleError } = useArtUrl(url)

  if (src === null) return null
  return (
    <img
      src={src}
      alt=""
      className={`aspect-video shrink-0 rounded-md object-cover ${className}`}
      loading={isEager ? undefined : 'lazy'}
      onError={handleError}
    />
  )
}
