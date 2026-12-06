package com.yris.admin.character.service;

import static org.assertj.core.api.Assertions.assertThat;

import com.yris.admin.character.dto.interdomain.result.CharacterListResult;
import com.yris.admin.character.dto.interdomain.result.CharacterListResult.CastMatch;
import com.yris.admin.character.dto.interdomain.result.CharacterListResult.Member;
import com.yris.admin.character.dto.interdomain.result.CharacterListResult.Pending;
import com.yris.admin.character.dto.interdomain.result.CharacterListResult.Portrait;
import com.yris.admin.character.dto.interdomain.result.CharacterListResult.Row;
import com.yris.admin.character.dto.interdomain.result.CharacterListResult.Signals;
import com.yris.admin.character.dto.interdomain.result.CharacterListResult.Split;
import com.yris.admin.character.dto.interdomain.result.CharacterListResult.SplitSource;
import com.yris.admin.character.service.CharacterListAssembler.CastRow;
import com.yris.admin.character.service.CharacterListAssembler.IdentityRow;
import com.yris.admin.character.service.CharacterListAssembler.Snapshot;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.function.UnaryOperator;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

/**
 * 인물 목록 조립 — 무리 묶기 · 정렬 · 반영 대기 붙이기 · 초상(SPEC-FDH-355-identity-api §3.1).
 *
 * <p>조립이 순수 함수라 묶음 모양·붙이기 갈래를 여기서 전부 세운다. 같은 규칙이 실제 계약 뷰 위에서도 서는지는 통합 시험이 본다.
 */
class CharacterListAssemblerTest {

  private static final String EMILIA = "18:character:emilia";
  private static final String SATELLA = "18:character:satella";
  private static final String SUBARU = "18:character:subaru";
  private static final String PUCK = "18:character:puck";

  /** 저장 키 앞에 도메인을 붙인다 — 키가 없으면 주소도 없다. */
  private static final UnaryOperator<String> URL =
      key -> key == null ? null : "https://cdn.test/" + key;

  @Nested
  @DisplayName("무리와 정렬")
  class Grouping {

    /** 케이스 1 — 묶인 엔티티는 대표 행의 구성원이 되고, 대표가 맨 앞이다. */
    @Test
    @DisplayName("satella가 emilia에 묶이면 인물 행 하나에 구성원 둘, 대표가 맨 앞이다")
    void groupsMembersUnderRepresentative() {
      CharacterListResult result =
          assemble(
              List.of(
                  identity(EMILIA, EMILIA, 640),
                  identity("18:character:aaa-emilia-alias", EMILIA, 2),
                  identity(SATELLA, EMILIA, 172)),
              List.of(),
              List.of());

      assertThat(result.characters()).hasSize(1);
      Row row = result.characters().getFirst();
      assertThat(row.rootEntityId()).isEqualTo(EMILIA);
      assertThat(row.members())
          .extracting(Member::entityId)
          .as("대표가 맨 앞, 나머지는 엔티티 식별자 오름차순")
          .containsExactly(EMILIA, "18:character:aaa-emilia-alias", SATELLA);
      assertThat(row.factCount()).as("무리 사실 수 합").isEqualTo(814);
    }

    @Test
    @DisplayName("인물 행은 무리 사실 수 합 내림차순, 같으면 대표 식별자 오름차순이다")
    void ordersRowsByGroupFactCountThenRoot() {
      CharacterListResult result =
          assemble(
              List.of(
                  identity(PUCK, PUCK, 30),
                  identity(SUBARU, SUBARU, 500),
                  identity(EMILIA, EMILIA, 300),
                  identity(SATELLA, EMILIA, 200),
                  identity("18:character:beatrice", "18:character:beatrice", 30)),
              List.of(),
              List.of());

      assertThat(result.characters())
          .extracting(Row::rootEntityId)
          .containsExactly(EMILIA, SUBARU, "18:character:beatrice", PUCK);
    }

    /** 신호·짝·후보·초상은 생성기가 대표에만 기록한다 — 구성원 행의 값이 새어 들면 묶인 인물의 낡은 신호가 보인다. */
    @Test
    @DisplayName("행의 신호·짝·후보·표기는 대표 행의 값이다")
    void takesRowValuesFromRepresentative() {
      IdentityRow representative =
          new IdentityRow(
              EMILIA,
              member(EMILIA, 640),
              true,
              "person",
              null,
              null,
              List.of("88572", "88573"),
              new Signals(true, false, false, List.of("ambiguous_name")),
              null,
              null,
              Instant.parse("2026-10-26T09:00:00Z"),
              null);
      IdentityRow mergedMember =
          new IdentityRow(
              EMILIA,
              member(SATELLA, 172),
              true,
              "descriptive",
              "88999",
              new CastMatch("88999", "real"),
              List.of(),
              new Signals(false, true, true, List.of("surname_family")),
              "88999",
              4,
              null,
              null);

      Row row =
          assemble(List.of(mergedMember, representative), List.of(), List.of())
              .characters()
              .getFirst();

      assertThat(row.nameClass()).isEqualTo("person");
      assertThat(row.displayKo()).isEqualTo("표기 " + EMILIA);
      assertThat(row.castDesignation()).isNull();
      assertThat(row.castMatch()).isNull();
      assertThat(row.castCandidates()).containsExactly("88572", "88573");
      assertThat(row.signals())
          .isEqualTo(new Signals(true, false, false, List.of("ambiguous_name")));
      assertThat(row.portrait()).isNull();
    }

    /** 사슬이 끊겨 대표 행이 없는 무리도 목록이 서야 한다 — 식별자가 가장 앞선 구성원이 그 자리를 대신한다. */
    @Test
    @DisplayName("대표 행이 없는 무리는 맨 앞 구성원이 값을 낸다")
    void survivesMissingRepresentative() {
      CharacterListResult result =
          assemble(
              List.of(identity(SATELLA, EMILIA, 5), identity(PUCK, EMILIA, 7)),
              List.of(),
              List.of());

      Row row = result.characters().getFirst();
      assertThat(row.rootEntityId()).isEqualTo(EMILIA);
      assertThat(row.members()).extracting(Member::entityId).containsExactly(PUCK, SATELLA);
      assertThat(row.factCount()).isEqualTo(12);
    }

    /** 케이스 4 — 출연 목록이 없는 작품. 신호 기록 전 작품은 기준 시각이 없다. */
    @Test
    @DisplayName("출연 목록이 비면 castAvailable이 거짓이고, 신호 기록이 없으면 observedAt이 null이다")
    void reportsCastAvailabilityAndObservedAt() {
      CharacterListResult empty =
          assemble(List.of(identity(EMILIA, EMILIA, 1)), List.of(), List.of());
      assertThat(empty.castAvailable()).isFalse();
      assertThat(empty.cast()).isEmpty();
      assertThat(empty.observedAt()).isNull();

      Instant observed = Instant.parse("2026-10-26T09:00:00Z");
      CharacterListResult recorded =
          assemble(
              List.of(observedIdentity(EMILIA, observed), identity(SATELLA, EMILIA, 1)),
              List.of(cast("88572", null)),
              List.of());
      assertThat(recorded.castAvailable()).isTrue();
      assertThat(recorded.observedAt()).isEqualTo(observed);
    }
  }

  @Nested
  @DisplayName("반영 대기 붙이기")
  class PendingAttachment {

    /** 케이스 3 — 엔티티 결정은 그 엔티티의 대표 행에, 초상 결정은 그 초상이 붙은 대표 행과 출연 목록 행에. */
    @Test
    @DisplayName("구성원을 대상으로 한 결정도 대표 행에 붙고, 초상 결정은 인물 행과 출연 목록 행 둘 다에 붙는다")
    void attachesEntityAndPortraitDecisions() {
      Pending designate = entityPending("cast_designate", EMILIA);
      Pending unmerge = entityPending("entity_unmerge", SATELLA);
      Pending reveal = portraitPending("portrait_reveal", "88572");

      CharacterListResult result =
          assemble(
              List.of(
                  portraitIdentity(EMILIA, "88572", null, null, 2),
                  identity(SATELLA, EMILIA, 1),
                  identity(SUBARU, SUBARU, 1)),
              List.of(cast("88572", "portraits/emilia.webp"), cast("90001", null)),
              List.of(designate, unmerge, reveal));

      Row emilia = row(result, EMILIA);
      assertThat(emilia.pending()).containsExactly(designate, unmerge, reveal);
      assertThat(row(result, SUBARU).pending()).isEmpty();
      assertThat(result.cast().getFirst().pending()).containsExactly(reveal);
      assertThat(result.cast().get(1).pending()).isEmpty();
    }

    /** 초상이 아직 안 붙은 인물(짝만 있거나 지정만 있는)에도 그 번호의 초상 결정은 보여야 한다. */
    @Test
    @DisplayName("그 번호의 초상이 붙은 행이 없으면 그 번호와 짝지어졌거나 지정된 행에 붙는다")
    void fallsBackToMatchedOrDesignatedRow() {
      Pending reveal = portraitPending("portrait_reveal", "88572");
      Pending hide = portraitPending("portrait_reveal", "77777");

      CharacterListResult result =
          assemble(
              List.of(
                  matchIdentity(EMILIA, "88572", null),
                  matchIdentity(SUBARU, null, "77777"),
                  identity(PUCK, PUCK, 1)),
              List.of(),
              List.of(reveal, hide));

      assertThat(row(result, EMILIA).pending()).containsExactly(reveal);
      assertThat(row(result, SUBARU).pending()).containsExactly(hide);
      assertThat(row(result, PUCK).pending()).isEmpty();
    }

    /** 초상이 붙은 행이 있으면 짝만 있는 다른 행에는 붙이지 않는다 — 그 결정이 실제로 움직이는 그림은 하나다. */
    @Test
    @DisplayName("초상이 붙은 행이 있으면 짝만 있는 행에는 붙지 않는다")
    void prefersPortraitRowOverMatchedRow() {
      Pending reveal = portraitPending("portrait_reveal", "88572");

      CharacterListResult result =
          assemble(
              List.of(
                  portraitIdentity(EMILIA, "88572", null, null, 1),
                  matchIdentity(SATELLA, "88572", null)),
              List.of(cast("88572", null)),
              List.of(reveal));

      assertThat(row(result, EMILIA).pending()).containsExactly(reveal);
      assertThat(row(result, SATELLA).pending()).isEmpty();
    }

    /** 지정 해제 뒤처럼 그 번호에 붙은 인물이 없으면 출연 목록 행에만 남는다. 대상이 목록에 없는 엔티티 결정은 붙을 자리가 없다. */
    @Test
    @DisplayName("붙을 인물이 없는 초상 결정은 출연 목록 행에만, 목록에 없는 엔티티 결정은 어디에도 붙지 않는다")
    void dropsUnplaceableDecisions() {
      Pending reveal = portraitPending("portrait_reveal_clear", "88572");
      Pending orphan = entityPending("entity_merge", "18:character:gone");

      CharacterListResult result =
          assemble(
              List.of(identity(EMILIA, EMILIA, 1)),
              List.of(cast("88572", null)),
              List.of(reveal, orphan));

      assertThat(row(result, EMILIA).pending()).isEmpty();
      assertThat(result.cast().getFirst().pending()).containsExactly(reveal);
    }
  }

  @Nested
  @DisplayName("초상")
  class Portraits {

    /** 케이스 5 — 저장 키가 주소로 바뀐다. 사람 값이 없으면 계산 회차 그대로다. */
    @Test
    @DisplayName("초상 주소는 출연 목록 행의 저장 키로 만들고, 사람 값이 없으면 계산 회차를 싣는다")
    void buildsPortraitFromCastRow() {
      CharacterListResult result =
          assemble(
              List.of(portraitIdentity(EMILIA, "88572", null, null, 3)),
              List.of(cast("88572", "portraits/emilia.webp")),
              List.of());

      assertThat(row(result, EMILIA).portrait())
          .isEqualTo(
              new Portrait("88572", "https://cdn.test/portraits/emilia.webp", 3, false, false));
      assertThat(result.cast().getFirst().portraitUrl())
          .isEqualTo("https://cdn.test/portraits/emilia.webp");
    }

    @Test
    @DisplayName("사람이 정한 공개 회차가 계산 회차보다 먼저다")
    void prefersHumanRevealEpisode() {
      CharacterListResult result =
          assemble(
              List.of(portraitIdentity(EMILIA, "88572", null, null, 9)),
              List.of(overriddenCast("88572", 1, false)),
              List.of());

      assertThat(row(result, EMILIA).portrait())
          .isEqualTo(new Portrait("88572", "https://cdn.test/k", 1, true, false));
    }

    /** 「안 보임」은 어느 회차에도 붙지 않는다 — 계산 회차가 남아 있어도 싣지 않는다. */
    @Test
    @DisplayName("안 보임이면 회차가 없고 사람 값으로 표시된다")
    void hiddenPortraitHasNoEpisode() {
      CharacterListResult result =
          assemble(
              List.of(portraitIdentity(EMILIA, "88572", null, null, 9)),
              List.of(overriddenCast("88572", null, true)),
              List.of());

      assertThat(row(result, EMILIA).portrait())
          .isEqualTo(new Portrait("88572", "https://cdn.test/k", null, true, true));
    }

    @Test
    @DisplayName("초상 번호의 출연 목록 행이 없으면 주소 없이 계산 회차만 싣는다")
    void survivesMissingCastRow() {
      CharacterListResult result =
          assemble(List.of(portraitIdentity(EMILIA, "88572", null, null, 2)), List.of(), List.of());

      assertThat(row(result, EMILIA).portrait())
          .isEqualTo(new Portrait("88572", null, 2, false, false));
    }
  }

  /** 회차 기준 나누기(SPEC-FDH-355-split 케이스 12) — 규칙은 나뉜 구성원에, 출처는 새 인물이 든 무리 행에 선다. */
  @Nested
  @DisplayName("회차 기준 나누기")
  class Splitting {

    private static final String SATELLA_14 = "18:character:satella~14";
    private static final String WITCH = "18:character:witch";

    @Test
    @DisplayName("나뉜 구성원에 규칙이, 새 인물 행에 원래 엔티티와 기준 회차가 실린다")
    void carriesRuleAndSource() {
      CharacterListResult result =
          assemble(
              List.of(
                  splitIdentity(EMILIA, EMILIA, null, null),
                  splitIdentity(SATELLA, EMILIA, new Split(14, SATELLA_14), null),
                  splitIdentity(SATELLA_14, SATELLA_14, null, SATELLA)),
              List.of(),
              List.of());

      Row emilia = row(result, EMILIA);
      assertThat(emilia.members())
          .extracting(Member::split)
          .containsExactly(null, new Split(14, SATELLA_14));
      assertThat(emilia.splitSource()).isNull();
      assertThat(row(result, SATELLA_14).splitSource()).isEqualTo(new SplitSource(SATELLA, 14));
    }

    /** 새 인물을 다른 인물로 이어서 묶어도(PRD SD-4) 그 무리 행에 출처가 남는다. */
    @Test
    @DisplayName("새 인물이 다른 인물에 묶이면 그 무리 행에 출처가 선다")
    void findsSourceAmongMembers() {
      CharacterListResult result =
          assemble(
              List.of(
                  splitIdentity(SATELLA, SATELLA, new Split(14, SATELLA_14), null),
                  splitIdentity(WITCH, WITCH, null, null),
                  splitIdentity(SATELLA_14, WITCH, null, SATELLA)),
              List.of(),
              List.of());

      assertThat(row(result, WITCH).splitSource()).isEqualTo(new SplitSource(SATELLA, 14));
    }

    @Test
    @DisplayName("무리에 출처가 둘이면 대표 것이 먼저다")
    void prefersRepresentativeSource() {
      String puck5 = "18:character:puck~5";
      CharacterListResult result =
          assemble(
              List.of(
                  splitIdentity(SATELLA, SATELLA, new Split(14, SATELLA_14), null),
                  splitIdentity(PUCK, PUCK, new Split(5, puck5), null),
                  splitIdentity(puck5, puck5, null, PUCK),
                  splitIdentity(SATELLA_14, puck5, null, SATELLA)),
              List.of(),
              List.of());

      assertThat(row(result, puck5).splitSource()).isEqualTo(new SplitSource(PUCK, 5));
    }

    @Test
    @DisplayName("원래 엔티티의 규칙을 못 찾으면 출처를 싣지 않는다 — 기준 회차 없는 표시는 화면이 그릴 수 없다")
    void survivesMissingOrigin() {
      CharacterListResult result =
          assemble(
              List.of(splitIdentity(SATELLA_14, SATELLA_14, null, SATELLA)), List.of(), List.of());

      assertThat(row(result, SATELLA_14).splitSource()).isNull();
    }

    @Test
    @DisplayName("나누기 · 나누기 해제 결정은 대상 엔티티의 대표 행에 붙는다")
    void attachesSplitDecisionsToRepresentative() {
      CharacterListResult result =
          assemble(
              List.of(
                  splitIdentity(EMILIA, EMILIA, null, null),
                  splitIdentity(SATELLA, EMILIA, null, null)),
              List.of(),
              List.of(
                  entityPending("entity_split", SATELLA),
                  entityPending("entity_split_clear", SATELLA)));

      assertThat(row(result, EMILIA).pending())
          .extracting(Pending::commandType)
          .containsExactly("entity_split", "entity_split_clear");
    }
  }

  private static CharacterListResult assemble(
      List<IdentityRow> identities, List<CastRow> cast, List<Pending> pending) {
    return CharacterListAssembler.assemble(new Snapshot(identities, cast, pending), URL);
  }

  private static Row row(CharacterListResult result, String root) {
    return result.characters().stream()
        .filter(row -> row.rootEntityId().equals(root))
        .findFirst()
        .orElseThrow();
  }

  private static Member member(String entityId, int factCount) {
    return new Member(entityId, List.of(), "표기 " + entityId, null, false, factCount, null);
  }

  private static IdentityRow identity(String entityId, String root, int factCount) {
    return new IdentityRow(
        root,
        member(entityId, factCount),
        true,
        null,
        null,
        null,
        List.of(),
        new Signals(false, false, false, List.of()),
        null,
        null,
        null,
        null);
  }

  /**
   * 나누기에 걸린 엔티티 한 줄.
   *
   * @param split 이 엔티티에 걸린 규칙. 없으면 {@code null}
   * @param splitSource 이 엔티티가 나누기로 생긴 새 인물이면 그 원래 엔티티. 아니면 {@code null}
   */
  private static IdentityRow splitIdentity(
      String entityId, String root, Split split, String splitSource) {
    return new IdentityRow(
        root,
        new Member(entityId, List.of(), null, null, false, 1, split),
        true,
        null,
        null,
        null,
        List.of(),
        new Signals(false, false, false, List.of()),
        null,
        null,
        null,
        splitSource);
  }

  private static IdentityRow observedIdentity(String entityId, Instant observedAt) {
    return new IdentityRow(
        entityId,
        member(entityId, 1),
        true,
        null,
        null,
        null,
        List.of(),
        new Signals(false, false, false, List.of()),
        null,
        null,
        observedAt,
        null);
  }

  private static IdentityRow portraitIdentity(
      String entityId,
      String portraitCast,
      String designation,
      CastMatch match,
      Integer portraitReveal) {
    return new IdentityRow(
        entityId,
        member(entityId, 1),
        true,
        null,
        designation,
        match,
        List.of(),
        new Signals(false, false, false, List.of()),
        portraitCast,
        portraitReveal,
        null,
        null);
  }

  /** 초상은 없고 짝이나 지정만 있는 대표. */
  private static IdentityRow matchIdentity(String entityId, String matchCast, String designation) {
    return portraitIdentity(
        entityId,
        null,
        designation,
        matchCast == null ? null : new CastMatch(matchCast, "real"),
        null);
  }

  private static CastRow cast(String castId, String portraitKey) {
    return new CastRow(
        castId,
        "Name " + castId,
        null,
        "MAIN",
        List.of(),
        List.of(),
        portraitKey,
        true,
        false,
        null,
        false);
  }

  private static CastRow overriddenCast(String castId, Integer revealFrom, boolean hidden) {
    return new CastRow(
        castId,
        "Name " + castId,
        null,
        "MAIN",
        List.of(),
        List.of(),
        "k",
        true,
        true,
        revealFrom,
        hidden);
  }

  private static Pending entityPending(String commandType, String entityId) {
    return new Pending(
        UUID.randomUUID(),
        commandType,
        entityId,
        null,
        null,
        "사유",
        "admin-example",
        Instant.parse("2026-10-27T01:00:00Z"),
        null);
  }

  private static Pending portraitPending(String commandType, String castId) {
    return new Pending(
        UUID.randomUUID(),
        commandType,
        null,
        castId,
        null,
        "사유",
        "admin-example",
        Instant.parse("2026-10-27T01:00:00Z"),
        null);
  }
}
