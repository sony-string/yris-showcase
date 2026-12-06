package com.yris.cowatch.sync.service;

import static org.assertj.core.api.Assertions.assertThat;

import com.yris.cowatch.common.catalog.OttProvider;
import com.yris.cowatch.common.catalog.Season;
import com.yris.cowatch.common.catalog.SupportedTitle;
import com.yris.cowatch.common.room.EpisodeRef;
import com.yris.cowatch.sync.service.EpisodeSequence.Last;
import com.yris.cowatch.sync.service.EpisodeSequence.Next;
import com.yris.cowatch.sync.service.EpisodeSequence.Step;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** 회차 끝 계산(SPEC §5.4). 표시 이름의 {@code #n}은 SPEC §4 케이스 번호다. */
class EpisodeSequenceTest {

  static EpisodeRef ref(long id, Integer season, Integer episode) {
    return new EpisodeRef(id, season, episode);
  }

  @Test
  @DisplayName("다음 링크 있는 회차 — 4131 다음은 4132(2·6), 종료 회차 아님, 건너뜀 없음")
  void nextLinked() {
    Step step =
        EpisodeSequence.after(
            Optional.of(SyncTitles.a1()), OttProvider.NETFLIX, ref(4131, 2, 5), 4138);

    assertThat(step).isInstanceOf(Next.class);
    Next next = (Next) step;
    assertThat(next.episode().ref()).isEqualTo(ref(4132, 2, 6));
    assertThat(next.episode().videoId()).isEqualTo("81004132");
    assertThat(next.episode().runtimeMs()).isEqualTo(1_560_000L);
    assertThat(next.finalEpisode()).isFalse();
    assertThat(next.skipped()).isEmpty();
  }

  @Test
  @DisplayName("#76 지금 회차가 목록에서 사라지면 (시즌, 화) 바로 뒤 — (2, 5) 다음은 4132 / 범위 끝 ID가 없으면 종료")
  void listChanged() {
    SupportedTitle without4131 =
        new SupportedTitle(
            17,
            9L,
            null,
            null,
            null,
            List.of(
                new Season(
                    2,
                    SyncTitles.a1().seasons().getFirst().episodes().stream()
                        .filter(e -> e.cowatchEpisodeId() != 4131)
                        .toList())));

    Step moved =
        EpisodeSequence.after(Optional.of(without4131), OttProvider.NETFLIX, ref(4131, 2, 5), 4138);
    Step endMissing =
        EpisodeSequence.after(
            Optional.of(SyncTitles.a1()), OttProvider.NETFLIX, ref(4131, 2, 5), 9999);

    assertThat(((Next) moved).episode().ref()).isEqualTo(ref(4132, 2, 6));
    assertThat(endMissing).isEqualTo(new Last(List.of(), ref(9999, null, null)));
  }

  @Test
  @DisplayName("#73 가운데 링크 없음 — 2301 다음은 2303(종료 회차, 러닝타임 없음), 2302를 건너뜀")
  void skipsMiddle() {
    Next next =
        (Next)
            EpisodeSequence.after(
                Optional.of(SyncTitles.a2()), OttProvider.NETFLIX, ref(2301, 1, 1), 2303);

    assertThat(next.episode().ref()).isEqualTo(ref(2303, 1, 3));
    assertThat(next.episode().runtimeMs()).isNull();
    assertThat(next.finalEpisode()).isTrue();
    assertThat(next.skipped()).containsExactly(ref(2302, 1, 2));
  }

  @Test
  @DisplayName("#74 범위 끝이 링크 없음 — 4136 다음 4137은 종료 회차 / 4137 끝은 종료이고 4138을 건너뜀")
  void skipsRangeEnd() {
    Optional<SupportedTitle> a1Prime = Optional.of(SyncTitles.a1(Set.of(4138L)));

    Next next = (Next) EpisodeSequence.after(a1Prime, OttProvider.NETFLIX, ref(4136, 2, 10), 4138);
    Step last = EpisodeSequence.after(a1Prime, OttProvider.NETFLIX, ref(4137, 2, 11), 4138);

    assertThat(next.episode().ref()).isEqualTo(ref(4137, 2, 11));
    assertThat(next.finalEpisode()).isTrue();
    assertThat(last).isEqualTo(new Last(List.of(ref(4138, 2, 12)), ref(4138, 2, 12)));
    assertThat(EpisodeSequence.completed(ref(4137, 2, 11), last))
        .containsExactly(ref(4137, 2, 11), ref(4138, 2, 12));
  }

  @Test
  @DisplayName("범위 끝 회차 자신은 종료 — 건너뜀 없음")
  void rangeEndIsFinal() {
    Step last =
        EpisodeSequence.after(
            Optional.of(SyncTitles.a1()), OttProvider.NETFLIX, ref(4138, 2, 12), 4138);
    assertThat(last).isEqualTo(new Last(List.of(), ref(4138, 2, 12)));
    assertThat(EpisodeSequence.completed(ref(4138, 2, 12), last)).containsExactly(ref(4138, 2, 12));
    assertThat(
            EpisodeSequence.isFinal(
                Optional.of(SyncTitles.a1()), OttProvider.NETFLIX, ref(4138, 2, 12), 4138))
        .isTrue();
    assertThat(
            EpisodeSequence.isFinal(
                Optional.of(SyncTitles.a1()), OttProvider.NETFLIX, ref(4127, 2, 1), 4138))
        .isFalse();
  }

  @Test
  @DisplayName(
      "#72 작품 조회가 빈 값이면 종료(건너뜀 없음) — 완료는 4131 → {4138, null, null} / 번호 없는 지금 회차를 목록에서 못 찾아도 종료")
  void emptyTitle() {
    Step empty =
        EpisodeSequence.after(Optional.empty(), OttProvider.NETFLIX, ref(4131, 2, 5), 4138);

    assertThat(empty).isEqualTo(new Last(List.of(), ref(4138, null, null)));
    assertThat(EpisodeSequence.completed(ref(4131, 2, 5), empty))
        .containsExactly(ref(4131, 2, 5), ref(4138, null, null));
    assertThat(
            EpisodeSequence.after(
                Optional.of(SyncTitles.a1()), OttProvider.NETFLIX, ref(9999, null, null), 4138))
        .isEqualTo(new Last(List.of(), ref(4138, 2, 12)));
  }

  @Test
  @DisplayName("#116 범위 끝 4138이 목록에 없으면 종료 — 완료는 4131 → {4138, null, null}")
  void rangeEndAbsent() {
    SupportedTitle without4138 =
        new SupportedTitle(
            17,
            9L,
            null,
            null,
            null,
            List.of(
                new Season(
                    2,
                    SyncTitles.a1().seasons().getFirst().episodes().stream()
                        .filter(e -> e.cowatchEpisodeId() != 4138)
                        .toList())));

    Step step =
        EpisodeSequence.after(Optional.of(without4138), OttProvider.NETFLIX, ref(4131, 2, 5), 4138);

    assertThat(step).isEqualTo(new Last(List.of(), ref(4138, null, null)));
    assertThat(EpisodeSequence.completed(ref(4131, 2, 5), step))
        .containsExactly(ref(4131, 2, 5), ref(4138, null, null));
  }

  @Test
  @DisplayName("다음 회차로 넘어가면 완료는 끝난 회차와 건너뛴 회차뿐이다")
  void nextHasNoRangeEnd() {
    Step step =
        EpisodeSequence.after(
            Optional.of(SyncTitles.a2()), OttProvider.NETFLIX, ref(2301, 1, 1), 2303);

    assertThat(EpisodeSequence.completed(ref(2301, 1, 1), step))
        .containsExactly(ref(2301, 1, 1), ref(2302, 1, 2));
  }

  @Test
  @DisplayName("회차 하나 — 링크 없음은 영상 ID null, 러닝타임 0은 없음, 작품에 없으면 번호 없이 ID만")
  void entry() {
    SupportedTitle zeroRuntime =
        new SupportedTitle(
            23,
            null,
            null,
            null,
            null,
            List.of(new Season(1, List.of(SyncTitles.episode(2303, 3, true, 0)))));

    assertThat(
            EpisodeSequence.entry(Optional.of(SyncTitles.a2()), OttProvider.NETFLIX, 2302)
                .videoId())
        .isNull();
    assertThat(
            EpisodeSequence.entry(Optional.of(zeroRuntime), OttProvider.NETFLIX, 2303).runtimeMs())
        .isNull();
    assertThat(EpisodeSequence.entry(Optional.empty(), OttProvider.NETFLIX, 4127))
        .isEqualTo(new EpisodeSequence.Entry(ref(4127, null, null), null, null));
  }

  @Test
  @DisplayName(
      "FDH-409 케이스 56 단위 — A1-T5 TVING 방 4130 다음은 4132(TVING 영상·1,446초), 4131을 건너뛰고 완료는 4130 → 4131 / 넷플릭스 방"
          + " 4130 다음은 4131")
  void skipsByRoomProvider() {
    Optional<SupportedTitle> a1t5 = Optional.of(SyncTitles.a1Tving(Set.of(4131L)));

    Next tving = (Next) EpisodeSequence.after(a1t5, OttProvider.TVING, ref(4130, 2, 4), 4138);
    Next netflix = (Next) EpisodeSequence.after(a1t5, OttProvider.NETFLIX, ref(4130, 2, 4), 4138);

    assertThat(tving.episode().ref()).isEqualTo(ref(4132, 2, 6));
    assertThat(tving.episode().videoId()).isEqualTo("E003278311");
    assertThat(tving.episode().runtimeMs()).isEqualTo(1_446_000L);
    assertThat(tving.skipped()).containsExactly(ref(4131, 2, 5));
    assertThat(EpisodeSequence.completed(ref(4130, 2, 4), tving))
        .containsExactly(ref(4130, 2, 4), ref(4131, 2, 5));
    assertThat(netflix.episode().ref()).isEqualTo(ref(4131, 2, 5));
    assertThat(netflix.episode().videoId()).isEqualTo("81004131");
    assertThat(netflix.episode().runtimeMs()).isEqualTo(1_560_000L);
  }

  @Test
  @DisplayName("FDH-409 — 시작 회차 entry는 방 OTT 영상·길이, TVING 링크가 없으면 영상 null·회차 길이(1,560초)다")
  void entryByProvider() {
    Optional<SupportedTitle> a1t5 = Optional.of(SyncTitles.a1Tving(Set.of(4131L)));

    assertThat(EpisodeSequence.entry(a1t5, OttProvider.TVING, 4127))
        .isEqualTo(new EpisodeSequence.Entry(ref(4127, 2, 1), "E003278306", 1_446_000L));
    assertThat(EpisodeSequence.entry(a1t5, OttProvider.TVING, 4131))
        .isEqualTo(new EpisodeSequence.Entry(ref(4131, 2, 5), null, 1_560_000L));
    assertThat(EpisodeSequence.isFinal(a1t5, OttProvider.TVING, ref(4127, 2, 1), 4127)).isTrue();
  }
}
