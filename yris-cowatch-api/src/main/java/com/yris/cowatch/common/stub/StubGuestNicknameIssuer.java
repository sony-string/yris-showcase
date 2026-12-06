package com.yris.cowatch.common.stub;

import com.yris.cowatch.common.profile.DisplayName;
import com.yris.cowatch.common.profile.GuestNicknameIssuer;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;

/**
 * 비회원의 방 이름을 core 없이 짓는다 — 작은 낱말 목록에서 꾸미말과 명사를 하나씩 뽑고 6자리 식별 코드를 붙인다. {@code Accept-Language}에 한국어가
 * 있으면 한국어, 아니면 영어다(core와 같은 규칙).
 *
 * <p>{@code stub} 프로파일에서만 쓴다. 그 밖의 프로파일은 core가 발급한다.
 */
@Component
@Profile("stub")
public class StubGuestNicknameIssuer implements GuestNicknameIssuer {

  private static final List<String> KO_MODIFIERS = List.of("졸린", "배고픈", "신난", "느긋한");
  private static final List<String> KO_NOUNS = List.of("고양이", "수달", "펭귄", "다람쥐");
  private static final List<String> EN_MODIFIERS = List.of("Sleepy", "Hungry", "Happy", "Calm");
  private static final List<String> EN_NOUNS = List.of("Cat", "Otter", "Penguin", "Squirrel");

  @Override
  public Optional<DisplayName> issue(UUID guestId, String acceptLanguage) {
    boolean korean =
        acceptLanguage != null && acceptLanguage.toLowerCase(Locale.ROOT).contains("ko");
    ThreadLocalRandom random = ThreadLocalRandom.current();
    List<String> modifiers = korean ? KO_MODIFIERS : EN_MODIFIERS;
    List<String> nouns = korean ? KO_NOUNS : EN_NOUNS;
    return Optional.of(
        new DisplayName(
            guestId,
            modifiers.get(random.nextInt(modifiers.size()))
                + nouns.get(random.nextInt(nouns.size())),
            "%06d".formatted(random.nextInt(1_000_000))));
  }
}
