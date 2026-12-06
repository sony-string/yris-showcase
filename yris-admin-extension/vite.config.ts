import { fileURLToPath, URL } from 'node:url'
import { defineConfig, type Plugin } from 'vite'
import {
  allowedOrigins,
  buildManifest,
  SERVICE_WORKER_FILE,
  type ExtensionMode,
} from './src/manifest.ts'

/**
 * 어드민 넷플릭스 수집 확장 빌드 (SPEC-FDH-230-ext §6, LD-9).
 *
 * 입구 둘 — 서비스 워커(`background.js`)와 툴바 팝업(`popup.html`) — 을 묶고 모드별 `manifest.json`을
 * 쓴다. `public/icons/`는 그대로 `icons/`로 복사된다.
 *
 * - 운영: `npm run build` → `dist`
 * - 개발: `npm run build:dev`(`--mode development`) → `dist-dev` — `http://localhost` 화면도 받음
 *
 * 테스트 설정은 `vitest.config.ts`다 — 빌드 값(`define`)을 테스트가 직접 꽂게 여기와 나눈다.
 */
export default defineConfig(({ mode }) => {
  const extensionMode: ExtensionMode =
    mode === 'development' ? 'development' : 'production'
  return {
    // 확장 페이지는 chrome-extension://<id>/ 아래라 상대 경로로 둔다.
    base: './',
    resolve: {
      alias: {
        '@': fileURLToPath(new URL('./src', import.meta.url)),
      },
    },
    // 허용 출처는 모드별 목록을 통째로 박는다 — 운영 번들의 허용 목록에는 개발 출처가 없다.
    define: {
      __YRIS_ALLOWED_ORIGINS__: JSON.stringify(allowedOrigins(extensionMode)),
      __YRIS_EXTENSION_MODE__: JSON.stringify(extensionMode),
    },
    build: {
      outDir: extensionMode === 'development' ? 'dist-dev' : 'dist',
      emptyOutDir: true,
      target: 'chrome116',
      // 관리자가 서비스 워커 콘솔에서 바로 읽게 압축하지 않는다(압축 해제 로드라 크기 부담이 없다).
      minify: false,
      modulePreload: false,
      reportCompressedSize: false,
      rolldownOptions: {
        input: {
          background: fileURLToPath(
            new URL('./src/background.ts', import.meta.url),
          ),
          popup: fileURLToPath(new URL('./popup.html', import.meta.url)),
        },
        output: {
          format: 'es',
          entryFileNames: (chunk) =>
            chunk.name === 'background'
              ? SERVICE_WORKER_FILE
              : 'assets/[name].js',
          chunkFileNames: 'assets/[name].js',
          assetFileNames: 'assets/[name][extname]',
        },
      },
    },
    plugins: [manifestFile(extensionMode)],
  }
})

function manifestFile(mode: ExtensionMode): Plugin {
  return {
    name: 'yris-extension-manifest',
    generateBundle() {
      this.emitFile({
        type: 'asset',
        fileName: 'manifest.json',
        source: `${JSON.stringify(buildManifest(mode), null, 2)}\n`,
      })
    },
  }
}
