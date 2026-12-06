package com.yris.admin.cowatchbot.service.moderation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.yris.admin.testsupport.SiblingRepos;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.core.io.ClassPathResource;

/**
 * 방 제목 금칙어 사본 대조(SPEC-FDH-307-admin-be §3.2 · LD-17) — 어드민 사본의 단어 파일이 cowatch-api 원본과 바이트 단위로 같은가.
 *
 * <p>사본을 손으로 맞추면 cowatch-api 가 목록을 바꾼 날 어드민 검사만 방 만들기와 달라진다. 원본이 바뀌면 이 테스트가 먼저 빨개진다.
 */
class ModerationCopyTest {

  private static final String ORIGINAL_DIRECTORY =
      "yris-cowatch-api/src/main/resources/room/moderation";

  @Test
  @DisplayName("케이스 59 — 금칙어·허용 낱말 사본이 cowatch-api 원본과 바이트 단위로 같다")
  void copiesMatchTheOriginal() throws IOException {
    for (String file : new String[] {"forbidden-words.txt", "allow-words.txt"}) {
      byte[] original =
          Files.readAllBytes(SiblingRepos.directory(ORIGINAL_DIRECTORY).resolve(file));
      byte[] copy;
      try (InputStream in =
          new ClassPathResource("cowatchbot/moderation/" + file).getInputStream()) {
        copy = in.readAllBytes();
      }
      assertThat(copy).as(file).isEqualTo(original);
    }
  }

  @Test
  @DisplayName("케이스 60 — 원본 형제 폴더가 없으면 건너뛰지 않고 실패한다")
  void missingSiblingFails() {
    assertThatThrownBy(() -> SiblingRepos.directory("yris-cowatch-api-missing/room/moderation"))
        .isInstanceOf(IllegalStateException.class);
  }

  @Test
  @DisplayName("사본 목록이 실제로 올라온다 — 금칙어가 0개가 아니다")
  void listsLoad() {
    assertThat(ModerationFixtures.forbiddenWords().size()).isPositive();
  }
}
