package com.yris.core.users.moderation;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.core.io.ClassPathResource;

/**
 * 자판 읽기 × 실제 목록 — 영문 자판으로 친 금칙어는 실제 목록에서 걸리고, 흔한 영어 닉네임은 읽기 때문에 새로 막히지 않는다.
 *
 * <p>규칙 테스트({@link NicknameModeratorTest})와 달리 실제 리소스 목록을 쓴다. 읽기가 만드는 오탐은 읽기 규칙과 목록 <b>내용</b>이 함께
 * 정한다 — 목록에 낱말 하나를 더했을 때 영어 닉네임이 그 낱말로 읽혀 새로 막히기 시작하면 여기서 드러나야 한다. 사전 23만 6천 단어 실측은 일회성이라 테스트에 두지
 * 않고, 그 결과(규칙 전 막혔던 단어)를 감시 목록 끝에 박아 둔다.
 */
class KeyboardReadingWordListTest {

  private static final String NICKNAMES = "users/moderation/english-nicknames.txt";

  private final NicknameModerator moderator =
      new NicknameModerator(new ForbiddenWordList(), new ReservedWordList(), new AllowList());

  @Test
  @DisplayName("흔한 영어 닉네임은 원형·소문자·첫 글자 대문자·전부 대문자 어느 꼴로도 통과한다")
  void passesCommonEnglishNicknames() throws IOException {
    Set<String> forms = new LinkedHashSet<>();
    for (String name : nicknames()) {
      String lower = name.toLowerCase(Locale.ROOT);
      forms.add(name);
      forms.add(lower);
      forms.add(Character.toUpperCase(lower.charAt(0)) + lower.substring(1));
      forms.add(name.toUpperCase(Locale.ROOT));
    }

    List<String> rejected =
        forms.stream()
            .filter(form -> moderator.check(form).rejected())
            .map(form -> form + " → " + moderator.check(form))
            .toList();

    assertThat(forms).hasSizeGreaterThan(1_000);
    assertThat(rejected).isEmpty();
  }

  @Test
  @DisplayName("감시 목록의 일부는 실제로 읽힌다 — 읽기가 안 붙는 목록이면 위 케이스가 아무것도 재지 않는다")
  void someNicknamesActuallyRead() throws IOException {
    long readable =
        nicknames().stream().filter(name -> DubeolsikReader.read(name).isPresent()).count();

    assertThat(readable).isGreaterThan(30);
  }

  private static List<String> nicknames() throws IOException {
    ClassPathResource resource = new ClassPathResource(NICKNAMES);
    try (BufferedReader reader =
        new BufferedReader(
            new InputStreamReader(resource.getInputStream(), StandardCharsets.UTF_8))) {
      return reader
          .lines()
          .map(String::trim)
          .filter(line -> !line.isEmpty() && !line.startsWith("#"))
          .toList();
    }
  }
}
