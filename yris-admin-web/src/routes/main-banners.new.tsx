import { createFileRoute } from '@tanstack/react-router'
import { BannerEditor } from './-main-banners/BannerEditor'

export const Route = createFileRoute('/main-banners/new')({
  component: () => <BannerEditor />,
})
