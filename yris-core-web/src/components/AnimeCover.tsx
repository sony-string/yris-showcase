import { useState } from 'react'
import { useTranslation } from 'react-i18next'
import { CoverLoadFailedIcon, CoverPendingIcon } from '@/components/CoverIcons'

/**
 * 작품 커버 자리 — 작품 목록 카드·큐레이션 카드·이어보기 카드·회차 선택 모달·가이드 헤더가 함께 쓴다.
 *
 * 슬롯 상자가 크기를 쥐고(크기·모양은 `className`) 그림은 그 안에 겹쳐 채운다 — 그림의 원래 크기가
 * 상자를 키우지 않는다. URL은 서버가 CDN 주소를 붙인 절대값이라 그대로 쓴다(FE는 base를 붙이지
 * 않는다).
 *
 * 그림이 없는 두 경우를 **구분해** 그린다. 커버가 아직 없는 작품(`url === null`)은 「커버 준비 중」,
 * 주소는 있는데 그림이 오지 않으면 「커버를 불러오지 못했어요」다 — 앞은 기다리면 채워지고 뒤는
 * 장애다. 작품은 커버 없이도 게시되므로 앞쪽은 오류가 아니라 정상 상태다.
 *
 * 같이보기 방 카드의 `CowatchCover`와 다른 컴포넌트다 — 그쪽 자리표시는 작품명을 적는데, 이쪽
 * 다섯 자리는 전부 바로 옆에 작품명이 있어 상태만 알린다.
 */

interface AnimeCoverProps {
  /** 서버가 조립한 절대 URL. 커버가 아직 없는 작품이면 null이다. */
  url: string | null
  /** 작품명 — 그림의 대체 텍스트. */
  animeTitle: string
  /** 슬롯 상자의 크기·모양. 바탕과 글씨 색은 이 컴포넌트가 정한다. */
  className: string
  /** 옆에 작품명이 따로 있어 그림이 장식인 자리 — 대체 텍스트를 비우고 자리표시를 보조 기술에서 숨긴다. */
  isDecorative?: boolean
  /** 어두운 바탕 위의 자리(가이드 헤더) — 자리표시가 밝은 전경을 쓴다. */
  isOnDark?: boolean
  /**
   * 화면 가까이 올 때 그림을 받는다(브라우저 지연 로딩) — 한 화면에 여러 장이 늘어서 대부분이 처음에 안 보이는 자리(메인 큐레이션)용.
   * 첫 화면 맨 위에 하나만 있는 자리(가이드 헤더)는 켜지 않는다 — 늦게 받으면 첫 화면이 늦게 그려진다.
   */
  isLazy?: boolean
}

export function AnimeCover({
  url,
  animeTitle,
  className,
  isDecorative = false,
  isOnDark = false,
  isLazy = false,
}: AnimeCoverProps) {
  const { t } = useTranslation()
  // 실패한 URL을 기억한다 — 재조회로 URL이 바뀌면 새 그림을 다시 시도한다.
  const [failedUrl, setFailedUrl] = useState<string | null>(null)

  const hasImage = url !== null && failedUrl !== url
  const tone = isOnDark ? 'bg-white/10 text-on-dark' : 'bg-muted text-secondary'
  const PlaceholderIcon = url === null ? CoverPendingIcon : CoverLoadFailedIcon

  return (
    <div className={`${tone} relative overflow-hidden ${className}`}>
      {hasImage ? (
        <img
          src={url}
          alt={isDecorative ? '' : animeTitle}
          loading={isLazy ? 'lazy' : undefined}
          className="absolute inset-0 size-full object-cover"
          onError={() => setFailedUrl(url)}
        />
      ) : (
        // break-keep — 좁은 자리(큐레이션 카드 128px)에서 한국어 문구가 글자 중간이 아니라 띄어쓰기에서 접힌다.
        <p
          aria-hidden={isDecorative || undefined}
          className="absolute inset-0 flex flex-col items-center justify-center gap-2 p-3 text-center text-sm font-medium break-keep"
        >
          <PlaceholderIcon aria-hidden className="size-7 shrink-0" />
          {t(url === null ? 'cover.pending' : 'cover.loadFailed')}
        </p>
      )}
    </div>
  )
}
