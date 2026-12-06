import { useTranslation } from 'react-i18next'
import { MusicLinkButton } from '@/blocks/MusicLinkButton'
import { linkKindOf } from '@/blocks/music-links'

/**
 * Spotify 규격 버튼 (SPEC-FDH-149-web §2·§3 · PRD-FDH-149 FR-3·FR-4·FR-6).
 *
 * 문구는 Spotify가 지정한 4종 안의 `LISTEN ON SPOTIFY`를 영문 원문 그대로 쓴다 — 번역 허용 여부가
 * 규정에 없어 i18n 번들에 넣지 않는다(장부 SD-3). 로고는 풀로고(아이콘+워드마크) 높이 24px —
 * 가로 약 80px로 최소 70px을 넘는다(FR-6). 그린 로고는 흰 surface 위에만 놓인다(FR-7).
 */

/** 공식 배포본 `2024-spotify-full-logo.zip`의 파일명 그대로 — 출처·수령일은 `public/brand/README.md`. */
const SPOTIFY_LOGO_SRC = '/brand/Full_Logo_Green_RGB.svg'
const SPOTIFY_LABEL = 'LISTEN ON SPOTIFY'

interface SpotifyLinkButtonProps {
  title: string
  url: string
}

export function SpotifyLinkButton({ title, url }: SpotifyLinkButtonProps) {
  const { t } = useTranslation()
  const linkKind = linkKindOf('spotify', url)

  return (
    <MusicLinkButton
      provider="spotify"
      href={url}
      linkKind={linkKind}
      ariaLabel={t(`guide.music.spotify.aria.${linkKind}`, { title })}
      logo={<img src={SPOTIFY_LOGO_SRC} alt="" className="h-6 w-auto" />}
    >
      {SPOTIFY_LABEL}
    </MusicLinkButton>
  )
}
