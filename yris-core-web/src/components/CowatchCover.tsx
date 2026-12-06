import { useState } from 'react'

/**
 * 같이보기 방 카드의 작품 커버 — 로비 카드·메인 큰 카드·캐러셀 카드·순위 행 썸네일이 함께 쓴다.
 *
 * 슬롯 상자가 크기를 쥐고(`overflow-hidden`, 크기는 `className`) 그림은 그 안을 채운다. 어느 포스터를
 * 그릴지는 부르는 쪽이 자리에 맞게 골라 넘긴다 — 로비 카드·순위 썸네일은 목록용, 메인 큰 카드·캐러셀
 * 카드는 배너용이다. URL은 서버가 CDN 주소를 붙인 절대값이라 그대로 쓴다. 주소가 없거나 불러오지
 * 못하면 같은 상자에 작품명 자리표시를 그려 카드 모양이 흔들리지 않게 한다. 순위 행 썸네일은 바로 옆
 * 줄에 작품명이 있어 자리표시 글씨 없이 바탕만 그리고 대체 텍스트도 비운다.
 */

interface CowatchCoverProps {
  /** 이 자리에 그릴 포스터 주소 — 다른 포스터로 대체하지 않는다. */
  url: string | null
  /** 고른 작품명(없으면 「작품 정보 없음」) — 그림의 대체 텍스트이자 자리표시 문구다. */
  animeTitle: string
  /** 슬롯 상자의 크기·모양. */
  className: string
  /** 첫 화면에 크게 보이는 카드면 즉시 불러온다. 목록·캐러셀 카드·썸네일은 지연 로딩이다. */
  isEager?: boolean
  /** 옆에 작품명이 따로 있는 썸네일 — 자리표시 글씨와 대체 텍스트를 두지 않는다. */
  isDecorative?: boolean
  /** 자리표시에 작품명을 적는가 — 글씨를 얹는 메인 블록 카드는 작품명 줄이 따로 있어 바탕만 둔다. */
  hasPlaceholderLabel?: boolean
  /**
   * 커버 위에 흰 글씨를 얹는 카드 — 자리표시 바탕을 모드와 무관한 어두운 색으로 고정한다. 기본
   * 바탕(accent)은 다크 모드에서 밝은 색이 되어 그 위 흰 글씨가 보이지 않는다.
   */
  hasTextOverlay?: boolean
}

export function CowatchCover({
  url,
  animeTitle,
  className,
  isEager = false,
  isDecorative = false,
  hasPlaceholderLabel = !isDecorative,
  hasTextOverlay = false,
}: CowatchCoverProps) {
  // 실패한 URL을 기억한다 — 재조회로 URL이 바뀌면 새 그림을 다시 시도한다.
  const [failedUrl, setFailedUrl] = useState<string | null>(null)
  const hasImage = url !== null && failedUrl !== url
  const tone = hasTextOverlay
    ? { fill: 'bg-cover-under-text', label: 'text-on-cover-under-text' }
    : { fill: 'bg-accent', label: 'text-on-accent' }

  return (
    <div className={`${tone.fill} overflow-hidden ${className}`}>
      {hasImage ? (
        <img
          src={url}
          alt={isDecorative ? '' : animeTitle}
          className="size-full object-cover"
          loading={isEager ? undefined : 'lazy'}
          onError={() => setFailedUrl(url)}
        />
      ) : (
        hasPlaceholderLabel && (
          <p
            className={`${tone.label} flex size-full items-end p-3 text-[13px] font-bold`}
          >
            {animeTitle}
          </p>
        )
      )}
    </div>
  )
}
