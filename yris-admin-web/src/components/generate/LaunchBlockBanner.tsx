import { Banner } from '@astryxdesign/core'
import { Link } from '@tanstack/react-router'

interface LaunchBlockBannerProps {
  title: string
  reasons: string[]
  /** 등록을 고쳐야 풀리는 차단에만 그 작품의 설정 편집 링크를 붙인다. */
  manageAnimeId?: number
}

/** 발주가 막힌 이유를 폼 맨 위에 모아 보인다 — 실행 버튼을 눌러 보고 알게 되지 않도록. */
export function LaunchBlockBanner({
  title,
  reasons,
  manageAnimeId,
}: LaunchBlockBannerProps) {
  return (
    <Banner
      status="error"
      title={title}
      description={
        <div className="flex flex-col gap-2">
          <ul className="list-inside list-disc text-[12px]">
            {reasons.map((reason) => (
              <li key={reason}>{reason}</li>
            ))}
          </ul>
          {manageAnimeId !== undefined && (
            <Link
              to="/anime/manage/$animeId"
              params={{ animeId: String(manageAnimeId) }}
              className="text-brand-coral text-[12px] underline"
            >
              작품 관리로 이동
            </Link>
          )}
        </div>
      }
    />
  )
}
