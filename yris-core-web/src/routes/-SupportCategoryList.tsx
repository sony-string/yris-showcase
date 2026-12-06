import { useTranslation } from 'react-i18next'
import type { InquiryCategory } from '@/schemas/inquiry'

/**
 * 창구 목록 — 무엇을 물을 수 있는지 한눈에 보이는 칩 줄.
 *
 * 로그인 여부로 갈리는 칩이 없다. 창구는 전부 두 경로에 열려 있고, 로그인의 차이는 답장이 계정
 * 이메일로 가느냐 적어 낸 주소로 가느냐 하나뿐이다.
 */
export function SupportCategoryList({
  categories,
  selectedSlug,
  onPick,
}: {
  categories: InquiryCategory[]
  selectedSlug?: string
  onPick: (category: InquiryCategory) => void
}) {
  const { t } = useTranslation()

  return (
    // 목록에 이름을 준다 — 칩 줄이 무엇의 목록인지 제목과 떨어져 읽히면 화면 낭독에서 맥락이 없다.
    <ul
      aria-label={t('support.page.categoryLabel')}
      className="flex list-none flex-wrap gap-2 p-0"
    >
      {categories.map((category) => {
        const isSelected = category.slug === selectedSlug
        return (
          <li key={category.slug}>
            <button
              type="button"
              aria-pressed={isSelected}
              onClick={() => onPick(category)}
              title={category.description ?? undefined}
              // 고른 칩은 가장 진한 면이고 나머지는 테두리만 있는 알약이다(시안).
              className={`rounded-full px-5 py-2.5 text-sm ${
                isSelected
                  ? 'bg-accent text-on-accent font-medium'
                  : 'border-border text-primary hover:bg-overlay-hover border'
              }`}
            >
              {category.label}
            </button>
          </li>
        )
      })}
    </ul>
  )
}

/** 고르기 전 자리 — 입력 항목 없이 안내만 둔다. */
export function SupportCategoryHint() {
  const { t } = useTranslation()

  return (
    /* 시안은 회색 채움 상자에 가운데 정렬 안내다 — 비어 있는 상태가 「고르면 여기가 찬다」로 읽힌다. */
    <div className="bg-body text-secondary flex flex-col items-center gap-1 rounded-xl px-6 py-8 text-center text-sm">
      <p>{t('support.page.pickCategory')}</p>
    </div>
  )
}
