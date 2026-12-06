import { mkdir, readdir, readFile, rm, writeFile } from 'node:fs/promises'
import { join, relative, sep } from 'node:path'
import { fileURLToPath } from 'node:url'
import {
  createZip,
  releaseNotes,
  releaseProblems,
  sha256Line,
  zipFileName,
  type ZipEntry,
} from './release.ts'

/**
 * 운영 릴리스 패키지 (SPEC-FDH-230-ext §6 「운영 배포」, 케이스 41).
 *
 * `npm run package`가 운영 빌드(`npm run build` → `dist`) 뒤에 부른다. `dist`를 검사하고, 하나라도
 * 어긋나면 zip을 만들지 않고 실패한다. 통과하면 `release/`에
 * `yris-admin-extension-vX.Y.Z.zip`·`.zip.sha256`·`notes.md`를 쓴다.
 *
 * 태그: `--tag vX.Y.Z` 인자가 먼저, 없으면 GitHub Actions 태그 실행의 `GITHUB_REF_NAME`. 둘 다 없으면
 * (로컬) 태그 검사는 건너뛴다.
 */

const ROOT = fileURLToPath(new URL('..', import.meta.url))
const DIST = join(ROOT, 'dist')
const OUT = join(ROOT, 'release')

function tagFromArgs(): string | null {
  const index = process.argv.indexOf('--tag')
  if (index !== -1) {
    return process.argv[index + 1] ?? ''
  }
  return process.env.GITHUB_REF_TYPE === 'tag'
    ? (process.env.GITHUB_REF_NAME ?? null)
    : null
}

async function filesOf(dir: string): Promise<string[]> {
  const found: string[] = []
  for (const entry of await readdir(dir, { withFileTypes: true })) {
    const path = join(dir, entry.name)
    if (entry.isDirectory()) {
      found.push(...(await filesOf(path)))
    } else if (entry.isFile()) {
      found.push(path)
    }
  }
  return found
}

async function main() {
  // 실패하면 옛 zip이 남아 있지 않게 먼저 비운다.
  await rm(OUT, { recursive: true, force: true })
  const tag = tagFromArgs()
  const packageJson = JSON.parse(
    await readFile(join(ROOT, 'package.json'), 'utf8'),
  ) as { version: string }
  const manifest = JSON.parse(
    await readFile(join(DIST, 'manifest.json'), 'utf8'),
  ) as Record<string, unknown>

  const problems = releaseProblems({
    manifest,
    packageVersion: packageJson.version,
    tag,
  })
  if (problems.length > 0) {
    for (const problem of problems) console.error(`✗ ${problem}`)
    console.error('릴리스 zip을 만들지 않았다.')
    process.exitCode = 1
    return
  }

  const version = String(manifest.version)
  // 압축을 풀면 맨 위에 manifest.json이 있도록 dist 안 경로를 그대로 쓴다. 순서는 이름순(같은 zip).
  const paths = (await filesOf(DIST)).sort()
  const entries: ZipEntry[] = await Promise.all(
    paths.map(async (path) => ({
      name: relative(DIST, path).split(sep).join('/'),
      data: await readFile(path),
    })),
  )
  const zip = createZip(entries)
  const zipName = zipFileName(version)

  await mkdir(OUT, { recursive: true })
  await writeFile(join(OUT, zipName), zip)
  await writeFile(join(OUT, `${zipName}.sha256`), sha256Line(zip, zipName))
  await writeFile(join(OUT, 'notes.md'), releaseNotes(version))

  console.log(
    `✓ release/${zipName} (${entries.length}개 파일, ${zip.length} bytes)${tag === null ? '' : ` · 태그 ${tag}`}`,
  )
}

await main()
