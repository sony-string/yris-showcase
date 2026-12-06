package com.yris.admin.testsupport;

import java.nio.file.Files;
import java.nio.file.Path;

/**
 * 형제 레포(워크스페이스 루트 아래 나란한 폴더)의 경로를 짚는다 — 스키마 적재와 원문 대조 테스트가 같은 규약·같은 실패 문구를 쓴다.
 *
 * <p>형제 폴더가 <strong>유일한 수단</strong>이다 — 환경변수 오버라이드를 두지 않는다(워크스페이스 규약이 이미 형제 배치이고, 경로 선택지를 늘리면 "어디를
 * 읽었는지"가 실행마다 달라진다). 없으면 시끄럽게 실패한다 — 조용히 건너뛰면 빈 스키마·빈 원문 위에서 테스트가 초록으로 거짓말한다.
 *
 * <p>{@code TestcontainersConfiguration}과 따로 둔 것은 그 클래스의 정적 초기화가 컨테이너를 띄우기 때문이다 — 단위 테스트가 경로만 짚으려다
 * 컨테이너를 띄우면 안 된다.
 */
public final class SiblingRepos {

  private SiblingRepos() {}

  /** 형제 레포 안의 디렉터리. 없으면 시끄럽게 실패한다. */
  public static Path directory(String relativePath) {
    Path path = resolve(relativePath);
    if (!Files.isDirectory(path)) {
      throw missing(path);
    }
    return path;
  }

  /** 형제 레포 안의 파일. 없으면 디렉터리와 같은 문구로 실패한다. */
  public static Path file(String relativePath) {
    Path path = resolve(relativePath);
    if (!Files.isRegularFile(path)) {
      throw missing(path);
    }
    return path;
  }

  private static Path resolve(String relativePath) {
    return Path.of("..").resolve(relativePath).normalize().toAbsolutePath();
  }

  private static IllegalStateException missing(Path path) {
    return new IllegalStateException(
        """
        %s 가 없다.
        이 테스트는 스키마 소유 레포의 마이그레이션 **원본**을 읽는다(사본을 두지 않는다 — 두면 스키마 드리프트를 놓친다).
        워크스페이스 루트 아래 형제 폴더로 그 레포를 두고(최신 상태로) 다시 실행하라.\
        """
            .formatted(path));
  }
}
