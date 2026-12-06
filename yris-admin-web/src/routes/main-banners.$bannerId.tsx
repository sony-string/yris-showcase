import { Link, createFileRoute } from '@tanstack/react-router'
import { useQuery } from '@tanstack/react-query'
import { mainBannerQueryOptions } from '@/api/main-banners'
import { AreaError } from '@/components/AreaError'
import { BannerEditor } from './-main-banners/BannerEditor'

export const Route = createFileRoute('/main-banners/$bannerId')({
  component: BannerEditPage,
})

/** 배너 고치기 — 1위 방 배너는 고칠 것이 없어 칸 넣고 빼기를 순서 설정으로 안내한다(SD-1). */
function BannerEditPage() {
  const { bannerId } = Route.useParams()
  const banner = useQuery(mainBannerQueryOptions(Number(bannerId)))

  if (banner.isError) {
    return <AreaError area="배너" onRetry={() => void banner.refetch()} />
  }
  if (!banner.data) {
    return <p className="text-secondary text-[13px]">불러오는 중…</p>
  }
  if (banner.data.kind === 'COWATCH_TOP') {
    return (
      <div className="flex flex-col gap-2">
        <h1 className="text-primary text-[26px] font-bold">같이보기 1위 방</h1>
        <p className="text-secondary text-[13px]">
          1위 방 배너는 고칠 수 없어요. 칸에 넣고 빼기는{' '}
          <Link to="/main-banners/order" className="text-brand-coral underline">
            순서 설정
          </Link>
          에서 해요.
        </p>
      </div>
    )
  }
  // 다른 배너로 옮겨 가면 입력을 새로 채운다.
  return <BannerEditor key={banner.data.id} banner={banner.data} />
}
