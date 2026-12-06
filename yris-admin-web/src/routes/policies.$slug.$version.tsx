import { useState } from 'react'
import type { ReactNode } from 'react'
import {
  Link,
  createFileRoute,
  notFound,
  redirect,
  useBlocker,
} from '@tanstack/react-router'
import { useQuery } from '@tanstack/react-query'
import {
  policyListQueryOptions,
  policyVersionQueryOptions,
} from '@/api/policies'
import { AreaError } from '@/components/AreaError'
import { useConfirm } from '@/components/confirm/use-confirm'
import { isPolicySlug } from '@/schemas/policies'
import type {
  PolicyHistoryAction,
  PolicySlug,
  PolicyVersion,
} from '@/schemas/policies'
import { DraftEditor } from './-policies/DraftEditor'
import { HistoryCard } from './-policies/HistoryCard'
import { PreviewPanel } from './-policies/PolicyPreview'
import { StatusPill } from './-policies/StatusPill'
import { VersionInfoCard } from './-policies/VersionInfoCard'
import {
  POLICY_LANGS,
  baselineOf,
  canPublish,
  emptyLangs,
  isDirty,
  langDot,
  toBodiesInput,
} from './-policies/draft-state'
import type { PolicyBodies, PolicyLang } from './-policies/draft-state'
import {
  POLICY_MESSAGES,
  continueDraftLabel,
  deleteConfirmTitle,
  emptyBodyDetail,
  emptyBodyTitle,
  lastSavedText,
  lockDetail,
  policyName,
  publishConfirmTitle,
  publishedSubtitle,
  slugOf,
  versionTitle,
} from './-policies/messages'
import type { PolicyWriteFailure } from './-policies/messages'
import { BUTTON, Banner } from './-policies/ui'
import {
  useCreatePolicyVersion,
  useIsPolicyWriting,
  usePolicyVersionWrites,
} from './-policies/use-policy-writes'

/** 양의 정수만 — `1e1`·`02`·`0x2` 같은 꼴도 버전 번호가 아니다. */
const VERSION_PATTERN = /^[1-9][0-9]*$/

function parseVersion(raw: string): number | null {
  if (!VERSION_PATTERN.test(raw)) return null
  const version = Number(raw)
  return Number.isSafeInteger(version) ? version : null
}

/**
 * 정책 버전 화면 — 작성 중이면 편집·미리보기·저장·지금 시행·삭제, 시행된 버전이면 읽기 전용
 * (SPEC-FDH-289-admin-fe §2 · 시안 289.2A~2C·4A·4B).
 *
 * 없는 버전은 **목록으로 되돌린다**(선례 `inquiries.$inquiryId.tsx`). 형식이 틀린 주소는 서버에 묻지
 * 않고 없는 페이지다(LD-4).
 */
export const Route = createFileRoute('/policies/$slug/$version')({
  beforeLoad: ({ params }) => {
    if (!isPolicySlug(params.slug) || parseVersion(params.version) === null) {
      throw notFound()
    }
  },
  loader: async ({ context, params }) => {
    const version = parseVersion(params.version)
    if (!isPolicySlug(params.slug) || version === null) return
    try {
      await context.queryClient.ensureQueryData(
        policyVersionQueryOptions(params.slug, version),
      )
    } catch (error) {
      if (slugOf(error) === 'policy-version-not-found') {
        // 배너는 주소가 아니라 history state 로 넘긴다 — 새로고침에 남지 않아야 한다.
        throw redirect({
          to: '/policies',
          replace: true,
          state: { policyVersionNotFound: true },
        })
      }
      // 그 밖의 실패는 화면 안에서 다시 시도한다.
    }
  },
  component: PolicyVersionPage,
})

function PolicyVersionPage() {
  const params = Route.useParams()
  const version = parseVersion(params.version)
  // beforeLoad 가 이미 걸렀다 — 타입을 좁히기 위한 확인이다.
  if (!isPolicySlug(params.slug) || version === null) return null
  return <PolicyVersionLoader slug={params.slug} version={version} />
}

function PolicyVersionLoader({
  slug,
  version,
}: {
  slug: PolicySlug
  version: number
}) {
  const query = useQuery(policyVersionQueryOptions(slug, version))

  if (query.data === undefined) {
    return query.isError ? (
      <section>
        <AreaError
          area="정책 버전"
          message={POLICY_MESSAGES.temporary}
          onRetry={() => void query.refetch()}
        />
      </section>
    ) : (
      <p className="text-secondary py-16 text-center text-[13px]">
        {POLICY_MESSAGES.loading}
      </p>
    )
  }

  // 버전이 바뀌면 편집 값·배너를 새로 시작한다.
  return <VersionScreen key={`${slug}/${version}`} data={query.data} />
}

function lastEntry(data: PolicyVersion, action: PolicyHistoryAction) {
  return data.history.filter((entry) => entry.action === action).at(-1) ?? null
}

function VersionScreen({ data }: { data: PolicyVersion }) {
  const slug = data.slug
  const confirm = useConfirm()
  const list = useQuery(policyListQueryOptions)
  const isWriting = useIsPolicyWriting(slug)
  const [failure, setFailure] = useState<PolicyWriteFailure | null>(null)
  const [editorLang, setEditorLang] = useState<PolicyLang>('ko')
  const [previewLang, setPreviewLang] = useState<PolicyLang>('ko')

  /**
   * 편집 값은 화면 지역 상태다. 버전 응답을 새로 받으면(저장 성공·경쟁 뒤 다시 받기) 기준값과 편집
   * 값을 함께 바꾼다(SPEC §5). `synced`를 비우면 지금 응답으로 다시 맞춘다 — 같은 응답이 다시 와도
   * 편집 값을 버려야 하는 경쟁 처리가 쓴다.
   */
  const [synced, setSynced] = useState<PolicyVersion | null>(data)
  const [edits, setEdits] = useState<PolicyBodies>(() => baselineOf(data))
  if (synced !== data) {
    setSynced(data)
    setEdits(baselineOf(data))
  }

  const baseline = baselineOf(data)
  const isDraft = data.status === 'DRAFT'
  const isGone = failure === 'gone'
  const dirty = isDraft && isDirty(baseline, edits)
  const missing = isDraft ? emptyLangs(baseline) : []

  const writes = usePolicyVersionWrites(slug, data.version, {
    onFailure: setFailure,
    onResync: () => setSynced(null),
  })
  const create = useCreatePolicyVersion(slug, setFailure)

  // 저장하지 않은 변경은 이 화면에만 있다 — 떠나기 전과 창을 닫기 전에 묻는다(§2).
  useBlocker({
    shouldBlockFn: () => dirty && !window.confirm(POLICY_MESSAGES.leaveConfirm),
    enableBeforeUnload: dirty,
  })

  const listItem = list.data?.policies.find((policy) => policy.slug === slug)
  const openDraft = listItem?.versions.find((row) => row.status === 'DRAFT')
  const activeVersion =
    listItem?.versions.find((row) => row.status === 'ACTIVE')?.version ?? null

  const isLocked = isWriting || isGone
  const publishable = !isGone && canPublish({ baseline, edits, isWriting })

  async function handlePublish() {
    const confirmed = await confirm({
      title: publishConfirmTitle(slug, data.version),
      description: POLICY_MESSAGES.publishDescription,
      cancelLabel: POLICY_MESSAGES.cancel,
      confirmLabel: POLICY_MESSAGES.publish,
    })
    if (confirmed) writes.publish.mutate()
  }

  async function handleDelete() {
    const confirmed = await confirm({
      title: deleteConfirmTitle(slug, data.version),
      description: POLICY_MESSAGES.deleteDescription,
      cancelLabel: POLICY_MESSAGES.cancel,
      confirmLabel: POLICY_MESSAGES.delete,
      destructive: true,
    })
    if (confirmed) writes.remove.mutate()
  }

  const lastSave = lastEntry(data, 'SAVE')
  const publishedBy = lastEntry(data, 'PUBLISH')?.actorName ?? null

  const header = (
    <header className="flex flex-wrap items-start justify-between gap-4">
      <div className="flex min-w-0 flex-col gap-1.5">
        {/* 목록으로 돌아가는 길은 링크다 — 뒤로 가기는 깊은 링크로 들어온 사람을 앱 밖으로 보낸다. */}
        <p className="text-secondary text-[12px]">
          <Link
            to="/policies"
            className="hover:underline hover:underline-offset-4"
          >
            {POLICY_MESSAGES.listTitle}
          </Link>
          {' › '}
          <span className="text-primary font-bold">{policyName(slug)}</span>
        </p>
        <div className="flex flex-wrap items-center gap-3">
          <h1 className="text-primary text-[26px] font-bold">
            {versionTitle(slug, data.version)}
          </h1>
          <StatusPill status={data.status} />
        </div>
        {isDraft ? (
          <p className="text-secondary flex flex-wrap items-center gap-2 text-[13px]">
            <span>{lastSavedText(lastSave)}</span>
            {dirty && (
              <span className="text-orange-vivid flex items-center gap-1.5 font-bold">
                <span
                  aria-hidden="true"
                  className="bg-orange-vivid size-1.5 rounded-full"
                />
                {POLICY_MESSAGES.unsaved}
              </span>
            )}
          </p>
        ) : (
          <p className="text-secondary text-[13px]">
            {publishedSubtitle(
              data.publishedAt,
              publishedBy,
              data.history.length,
            )}
          </p>
        )}
      </div>
      {isDraft && (
        <div className="flex flex-col items-end gap-2">
          <div className="flex gap-2">
            <button
              type="button"
              className={BUTTON.danger}
              disabled={isLocked}
              onClick={() => void handleDelete()}
            >
              {POLICY_MESSAGES.delete}
            </button>
            <button
              type="button"
              className={BUTTON.outline}
              disabled={isLocked}
              onClick={() => writes.save.mutate(toBodiesInput(edits))}
            >
              {POLICY_MESSAGES.save}
            </button>
            <button
              type="button"
              className={BUTTON.dark}
              disabled={!publishable}
              onClick={() => void handlePublish()}
            >
              {POLICY_MESSAGES.publish}
            </button>
          </div>
          {dirty && (
            <p className="text-orange-vivid text-[11px]">
              {POLICY_MESSAGES.saveBeforePublish}
            </p>
          )}
        </div>
      )}
    </header>
  )

  const failureBanner = <FailureBanner failure={failure} />

  if (!isDraft) {
    const detail = lockDetail(data.status, activeVersion)
    return (
      <section className="flex flex-col gap-5">
        {header}
        {failureBanner}
        <Banner
          tone="lock"
          title={POLICY_MESSAGES.lockTitle}
          detail={detail ?? undefined}
          action={
            openDraft === undefined ? (
              <button
                type="button"
                className={BUTTON.dark}
                disabled={isWriting}
                onClick={() => create.mutate()}
              >
                {POLICY_MESSAGES.newVersion}
              </button>
            ) : (
              <Link
                to="/policies/$slug/$version"
                params={{ slug, version: String(openDraft.version) }}
                className={BUTTON.dark}
              >
                {continueDraftLabel(openDraft.version)}
              </Link>
            )
          }
        />
        <div className="grid items-start gap-5 lg:grid-cols-[minmax(0,1fr)_340px]">
          <PreviewPanel
            isReadOnly
            slug={slug}
            lang={previewLang}
            onLangChange={setPreviewLang}
            version={data.version}
            publishedAt={data.publishedAt}
            body={baseline[previewLang]}
          />
          <div className="flex flex-col gap-4">
            <VersionInfoCard
              status={data.status}
              publishedAt={data.publishedAt}
              publishedBy={publishedBy}
              lastSaved={lastSave}
            />
            <HistoryCard history={data.history} />
          </div>
        </div>
      </section>
    )
  }

  const dots = Object.fromEntries(
    POLICY_LANGS.map((lang) => [lang, langDot(lang, baseline, edits)]),
  ) as Record<PolicyLang, ReturnType<typeof langDot>>

  return (
    <section className="flex flex-col gap-5">
      {header}
      {failureBanner}
      {missing.length > 0 && (
        <Banner
          tone="error"
          title={emptyBodyTitle(missing)}
          detail={emptyBodyDetail(missing)}
        />
      )}
      <div className="grid items-start gap-5 lg:grid-cols-2">
        <div className="flex min-w-0 flex-col gap-4">
          <DraftEditor
            lang={editorLang}
            onLangChange={setEditorLang}
            value={edits[editorLang]}
            onChange={(value) =>
              setEdits((previous) => ({ ...previous, [editorLang]: value }))
            }
            dots={dots}
            isDisabled={isLocked}
          />
          <HistoryCard history={data.history} />
        </div>
        <PreviewPanel
          isReadOnly={false}
          slug={slug}
          lang={previewLang}
          onLangChange={setPreviewLang}
          version={data.version}
          publishedAt={null}
          body={edits[previewLang]}
        />
      </div>
    </section>
  )
}

/** 쓰기 실패 배너 — 머리 아래 한 줄(SPEC §2 경쟁·오류). 빈 본문 응답은 빈 본문 배너가 말한다. */
function FailureBanner({ failure }: { failure: PolicyWriteFailure | null }) {
  let banner: ReactNode = null
  switch (failure) {
    case 'already-published':
      banner = (
        <Banner
          tone="info"
          live="status"
          title={POLICY_MESSAGES.raceAlreadyPublished}
        />
      )
      break
    case 'gone':
      banner = (
        <Banner
          tone="error"
          live="alert"
          title={
            <>
              {POLICY_MESSAGES.raceDeletedLead}
              <Link to="/policies" className="underline underline-offset-4">
                {POLICY_MESSAGES.raceDeletedLink}
              </Link>
              {POLICY_MESSAGES.raceDeletedTail}
            </>
          }
        />
      )
      break
    case 'draft-exists':
      banner = (
        <Banner
          tone="info"
          live="status"
          title={POLICY_MESSAGES.raceDraftExists}
        />
      )
      break
    case 'conflict':
      banner = (
        <Banner
          tone="error"
          live="alert"
          title={POLICY_MESSAGES.versionConflict}
        />
      )
      break
    case 'temporary':
      banner = (
        <Banner tone="error" live="alert" title={POLICY_MESSAGES.temporary} />
      )
      break
    default:
      banner = null
  }
  return banner
}
