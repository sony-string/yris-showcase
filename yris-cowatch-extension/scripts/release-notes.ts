/**
 * GitHub 릴리스 본문을 만든다. `.github/workflows/release.yml`이 부르고, 손으로도 같은 명령을 쓴다.
 *
 *   npm pkg set version=1.2.3 && npx wxt zip && npx wxt zip --mode development
 *   node scripts/release-notes.ts --tag v1.2.3 > release-notes.md
 *
 * 빌드 정보(버전·권한·확장 ID·zip 크기)는 `.output/`의 매니페스트와 zip에서 읽고, 변경 목록은
 * GitHub 자동 노트(이전 vX.Y.Z 태그부터 머지된 PR)를 PR 제목 유형별로 다시 묶는다.
 * gh CLI 로그인(또는 GH_TOKEN)이 필요하다.
 */
import { execFileSync } from 'node:child_process'
import { createHash } from 'node:crypto'
import { existsSync, readFileSync, statSync } from 'node:fs'
import { parseArgs } from 'node:util'

interface Manifest {
  version: string
  minimum_chrome_version?: string
  permissions?: string[]
  host_permissions?: string[]
  externally_connectable?: { matches?: string[] }
  key?: string
}

interface Build {
  label: string
  use: string
  dir: string
  zipSuffix: string
  /** 매니페스트 key에서 나와야 하는 확장 ID. 다르면 본문을 만들지 않고 멈춘다. */
  expectedId?: string
}

interface PullRequest {
  group: string
  scope?: string
  subject: string
  breaking: boolean
  number: string
  author: string
}

/** 크롬 웹 스토어가 준 ID(README 「스토어 확장 ID」). `key` 없는 운영 빌드는 스토어 설치 때 이 ID를 갖는다. */
const STORE_EXTENSION_ID = 'bfeeeonfknhgbggnaimejilgfcbengpn'

/**
 * 산출물 자리와 zip 이름(`{{name}}-{{version}}-chrome<접미>.zip`). 스토어 ID 판은 WXT가 아니라
 * 릴리스 워크플로가 운영 빌드에 스토어 공개키를 더해 만든다(스토어 업로드 zip에는 key를 넣지 않는다).
 */
const BUILDS: Build[] = [
  {
    label: '운영',
    use: '스토어 업로드 · 운영 서버',
    dir: '.output/chrome-mv3',
    zipSuffix: '',
  },
  {
    label: '운영 · 스토어 ID',
    use: '압축 해제 시험 · 운영 서버',
    dir: '.output/chrome-mv3-store-id',
    zipSuffix: '-store-id',
    expectedId: STORE_EXTENSION_ID,
  },
  {
    label: '개발',
    use: '로컬 시험 · localhost 서버',
    dir: '.output/chrome-mv3-dev',
    zipSuffix: '-dev',
  },
]

/** PR 제목 유형 → 절. 순서가 곧 본문 순서다. */
const GROUPS: [string, string][] = [
  ['feat', '✨ 새 기능'],
  ['fix', '🐛 버그 수정'],
  ['perf', '⚡ 성능'],
  ['refactor', '♻️ 구조 개선'],
  ['test', '🧪 테스트'],
  ['docs', '📝 문서'],
  ['deps', '📦 의존성'],
  ['chore', '🔧 빌드·설정'],
  ['other', '📌 기타'],
]
const CHORE_TYPES = new Set(['build', 'ci', 'chore', 'style'])

const SEMVER_TAG = /^v(\d+)\.(\d+)\.(\d+)$/
/** 자동 노트의 PR 한 줄: `* <제목> by @<작성자> in <PR 주소>` */
const PR_LINE = /^\* (.+) by @(\S+) in \S+\/pull\/(\d+)$/
/** Conventional Commits 제목: `type(scope)!: subject` */
const PR_TITLE = /^(\w+)(?:\(([^)]+)\))?(!)?:\s*(.+)$/

const { values } = parseArgs({
  options: { tag: { type: 'string' }, repo: { type: 'string' } },
})
const tag = values.tag ?? ''
if (!SEMVER_TAG.test(tag)) {
  throw new Error(`--tag는 vX.Y.Z 꼴이어야 합니다: "${tag}"`)
}

const run = (command: string, args: string[]): string =>
  execFileSync(command, args, { encoding: 'utf8' }).trim()

const repo =
  values.repo ??
  process.env.GITHUB_REPOSITORY ??
  run('gh', [
    'repo',
    'view',
    '--json',
    'nameWithOwner',
    '--jq',
    '.nameWithOwner',
  ])
const repoUrl = `https://github.com/${repo}`
const version = tag.slice(1)
const packageName = (
  JSON.parse(readFileSync('package.json', 'utf8')) as { name: string }
).name

function semverParts(name: string): number[] {
  return (SEMVER_TAG.exec(name) ?? []).slice(1).map(Number)
}

/** 이 태그에서 닿는 vX.Y.Z 태그 중 바로 앞 버전. 첫 릴리스면 없다. */
function previousTag(): string | undefined {
  const [major = 0, minor = 0, patch = 0] = semverParts(tag)
  const current = [major, minor, patch]
  return run('git', ['tag', '--list', 'v*.*.*', '--merged', tag])
    .split('\n')
    .filter((name) => SEMVER_TAG.test(name))
    .map((name) => ({ name, parts: semverParts(name) }))
    .filter(({ parts }) => compare(parts, current) < 0)
    .sort((a, b) => compare(b.parts, a.parts))[0]?.name
}

function compare(a: number[], b: number[]): number {
  for (let i = 0; i < 3; i += 1) {
    const diff = (a[i] ?? 0) - (b[i] ?? 0)
    if (diff !== 0) return diff
  }
  return 0
}

/** 매니페스트 `key`(공개키 DER, base64)에서 크롬 확장 ID를 낸다. */
function extensionId(key: string): string {
  const hex = createHash('sha256')
    .update(Buffer.from(key, 'base64'))
    .digest('hex')
    .slice(0, 32)
  return [...hex]
    .map((digit) => String.fromCharCode(97 + parseInt(digit, 16)))
    .join('')
}

function readManifest(build: Build): Manifest {
  const manifest = JSON.parse(
    readFileSync(`${build.dir}/manifest.json`, 'utf8'),
  ) as Manifest
  if (manifest.version !== version) {
    throw new Error(
      `${build.dir} 매니페스트 버전 ${manifest.version} ≠ 태그 ${version} — npm pkg set version을 먼저 하세요.`,
    )
  }
  return manifest
}

function parsePullRequest(line: string): PullRequest | undefined {
  const match = PR_LINE.exec(line.trim())
  if (!match) return undefined
  const [, title = '', author = '', number = ''] = match
  const parsed = PR_TITLE.exec(title)
  const type = parsed?.[1]?.toLowerCase() ?? ''
  const scope = parsed?.[2]
  let group = GROUPS.some(([key]) => key === type) ? type : 'other'
  if (CHORE_TYPES.has(type)) group = 'chore'
  if (author.startsWith('dependabot') || scope?.startsWith('deps')) {
    group = 'deps'
  }
  return {
    group,
    scope,
    subject: parsed?.[4] ?? title,
    breaking: parsed?.[3] === '!',
    number,
    author,
  }
}

function pullRequests(previous: string | undefined): PullRequest[] {
  const args = [
    'api',
    `repos/${repo}/releases/generate-notes`,
    '-f',
    `tag_name=${tag}`,
    '--jq',
    '.body',
  ]
  if (previous) args.push('-f', `previous_tag_name=${previous}`)
  return run('gh', args)
    .split('\n')
    .map(parsePullRequest)
    .filter((pr) => pr !== undefined)
}

const code = (value: string): string => `\`${value}\``
const codeList = (items: string[] | undefined): string =>
  items?.length ? items.map(code).join('<br>') : '없음'
const megabytes = (bytes: number): string =>
  `${(bytes / 1024 / 1024).toFixed(1)} MB`

/** 빌드마다 매니페스트와 zip(이름·크기). 둘 중 하나라도 없으면 멈춘다. */
const builds = BUILDS.map((build) => {
  const manifest = readManifest(build)
  const zip = `${packageName}-${version}-chrome${build.zipSuffix}.zip`
  const zipPath = `.output/${zip}`
  if (!existsSync(zipPath)) throw new Error(`${zipPath}이 없습니다.`)
  const id = manifest.key ? extensionId(manifest.key) : undefined
  if (build.expectedId && id !== build.expectedId) {
    throw new Error(
      `${build.dir} 확장 ID ${id ?? '(key 없음)'} ≠ ${build.expectedId} — 공개키를 확인하세요.`,
    )
  }
  return { build, manifest, zip, size: statSync(zipPath).size }
})

function downloadTable(): string[] {
  const row = (name: string, cells: string[]): string =>
    `| ${name} | ${cells.join(' | ')} |`
  return [
    row(
      '',
      builds.map(({ build }) => build.label),
    ),
    row(
      '---',
      builds.map(() => '---'),
    ),
    row(
      '파일',
      builds.map(
        ({ zip, size }) =>
          `[내려받기](${repoUrl}/releases/download/${tag}/${zip}) (${megabytes(size)})`,
      ),
    ),
    row(
      '용도',
      builds.map(({ build }) => build.use),
    ),
    row(
      '확장 ID',
      builds.map(({ manifest }) =>
        manifest.key
          ? code(extensionId(manifest.key))
          : `${code(STORE_EXTENSION_ID)} (스토어 설치 · 압축 해제는 경로마다 다름)`,
      ),
    ),
    row(
      '권한',
      builds.map(({ manifest }) =>
        (manifest.permissions ?? []).map(code).join(' '),
      ),
    ),
    row(
      '호스트 권한',
      builds.map(({ manifest }) => codeList(manifest.host_permissions)),
    ),
    row(
      '웹 연결',
      builds.map(({ manifest }) =>
        codeList(manifest.externally_connectable?.matches),
      ),
    ),
  ]
}

function changeSection(previous: string | undefined): string[] {
  const prs = pullRequests(previous)
  const lines = [`## 변경 사항 (PR ${prs.length}건)`, '']
  if (prs.length === 0) {
    lines.push('머지된 PR이 없습니다.', '')
  }
  for (const [key, heading] of GROUPS) {
    const items = prs.filter((pr) => pr.group === key)
    if (items.length === 0) continue
    lines.push(`### ${heading}`, '')
    for (const pr of items) {
      const scope = pr.scope ? `**${pr.scope}** ` : ''
      const breaking = pr.breaking ? ' ⚠️ 호환 깨짐' : ''
      lines.push(
        `- ${scope}${pr.subject}${breaking} · #${pr.number} @${pr.author}`,
      )
    }
    lines.push('')
  }
  lines.push(
    previous
      ? `**전체 변경**: [${previous}...${tag}](${repoUrl}/compare/${previous}...${tag})`
      : `**전체 변경**: [첫 릴리스 커밋 목록](${repoUrl}/commits/${tag})`,
  )
  return lines
}

const sha = run('git', ['rev-parse', `${tag}^{commit}`])
const commitDate = run('git', ['log', '-1', '--format=%cs', sha])
const minimumChrome = builds[0]?.manifest.minimum_chrome_version
const previous = previousTag()

const body = [
  [
    `YRIS 같이보기 크롬 확장 ${code(version)}`,
    `커밋 [${code(sha.slice(0, 7))}](${repoUrl}/commit/${sha}) (${commitDate})`,
    ...(minimumChrome ? [`Chrome ${minimumChrome} 이상`] : []),
  ].join(' · '),
  '',
  '## 내려받기',
  '',
  ...downloadTable(),
  '',
  'zip을 풀고 `chrome://extensions` → 개발자 모드 → 「압축해제된 확장 프로그램을 로드」에서 푼 폴더를 고른다.',
  '',
  ...changeSection(previous),
]

process.stdout.write(`${body.join('\n')}\n`)
