package com.yris.admin.animemeta.service;

import com.yris.admin.crossdb.core.entity.Anime;
import com.yris.admin.crossdb.core.entity.Episode;
import com.yris.admin.crossdb.core.entity.Translation;
import com.yris.admin.crossdb.core.repository.AnimeRepository;
import com.yris.admin.crossdb.core.repository.EpisodeRepository;
import com.yris.admin.crossdb.core.repository.TranslationRepository;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 사용자에게 보이는 제목을 쓰는 경계 — <strong>별도 빈인 것이 핵심</strong>이다.
 *
 * <p>{@code @Transactional}은 프록시가 건다. 같은 클래스 안에서 부르면 프록시를 타지 않아 <strong>경계가 없는 채로 성공한다</strong> —
 * 예외도 로그도 없이 롤백만 사라지는 실패다. {@link AnimeMetaService}가 이 쓰기를 자기 메서드로 들고 있으면 「번역 행 INSERT와 부모 포인터 세팅은
 * 동일 커넥션·동일 트랜잭션」({@code decisions.md} D-44)이 조용히 깨져 아무도 안 가리키는 번역 행이 쌓인다.
 *
 * <p>매니저 이름을 명시한다 — 생략하면 primary({@code yris_admin})에 붙어 크로스 DB 쓰기가 엉뚱한 트랜잭션에 묶인다({@code
 * cross-database.md} §4-1). 생략 자체는 {@code TransactionManagerNamingTest}가 막는다.
 *
 * <p><strong>한 경계에 두 논리 DB 쓰기를 넣지 않는다.</strong> 계약 호출은 이 빈 밖에서, 이 빈이 열리기 전에 끝나 있다(같은 문서 §4-4 규칙 1).
 *
 * <p>값을 고칠 때 포인터를 옮기지 않고 <strong>가리키는 번역 행의 내용</strong>을 고친다. 포인터가 {@code UNIQUE}라 옮기면 남겨진 행이 고아가
 * 되고, 그것은 회수 트리거의 일이 아니라 이 경로의 실수다.
 */
@Service
@RequiredArgsConstructor
@Transactional(transactionManager = "coreTransactionManager")
public class EpisodeTitleWriter {

  private final AnimeRepository animeRepository;
  private final EpisodeRepository episodeRepository;
  private final TranslationRepository translationRepository;

  /**
   * 작품 한국어 제목을 서빙 축에 쓴다.
   *
   * <p>작품 행의 번역 포인터는 {@code NOT NULL}이라 등록 시점에 이미 서 있다 — 여기서 새로 만들 자리가 없고, 가리키는 행의 한국어 칸만 바뀐다. 영어
   * 칸은 손대지 않는다: 이 화면이 여는 작품 축 교정은 한국어 하나뿐이다.
   *
   * @return 그 작품이 서빙 축에 없으면 거짓. 계약 쪽은 이미 반영됐으므로 실패가 아니라 <strong>반영 시점이 미뤄진 것</strong>이다
   */
  public boolean writeAnimeTitleKo(long animeId, String value) {
    Optional<Anime> anime = animeRepository.findById(animeId);
    if (anime.isEmpty()) {
      return false;
    }
    Translation title = requireTranslation(anime.get().getTitleTranslationId());
    title.updateTexts(value, title.getEnText());
    return true;
  }

  /**
   * 회차 제목을 서빙 축에 쓴다 — 번역 행 확보와 포인터 세팅이 <strong>한 트랜잭션</strong>이다.
   *
   * <p>포인터가 비어 있으면 번역 행을 만들어 붙인다. 두 쓰기가 한 경계 안에 들어야 하는 이유가 D-44이고, 그것이 이 클래스가 별도 빈인 이유다.
   *
   * <p>{@code null}은 <strong>「그 언어는 손대지 않는다」</strong>는 뜻이다 — 「비우라」가 아니다. 빈 값으로 제목을 지우는 경로는 계약도 이
   * 화면도 열지 않으므로 두 뜻을 가를 필요가 없다.
   *
   * @param episodeOrdinal 통산 회차 번호 — 저장 컬럼으로 바로 찾는다. 시즌 축과의 변환을 만들지 않는다
   * @return 그 통산 회차의 서빙 회차 행이 없으면 거짓. 회차를 새로 만들지 않는다 — 회차 축을 세우는 것은 이 화면의 일이 아니다
   */
  public boolean writeEpisodeTitle(long animeId, int episodeOrdinal, String koText, String enText) {
    Optional<Episode> episode =
        episodeRepository.findByAnimeIdAndAbsoluteNumber(animeId, episodeOrdinal);
    if (episode.isEmpty()) {
      return false;
    }
    Long pointer = episode.get().getTitleTranslationId();
    if (pointer == null) {
      Translation created = translationRepository.save(Translation.authored(koText, enText));
      episode.get().attachTitle(created.getId());
      return true;
    }
    Translation title = requireTranslation(pointer);
    title.updateTexts(
        koText == null ? title.getKoText() : koText, enText == null ? title.getEnText() : enText);
    return true;
  }

  /**
   * 포인터가 가리키는 번역 행.
   *
   * <p>없으면 시끄럽게 터뜨린다 — 스키마가 외래키로 막는 상태라 여기 도달했다면 데이터가 깨진 것이고, 조용히 건너뛰면 「저장했다」는 응답과 함께 값이 사라진다.
   */
  private Translation requireTranslation(long translationId) {
    return translationRepository
        .findById(translationId)
        .orElseThrow(
            () ->
                new IllegalStateException(
                    "translation %d is referenced but missing".formatted(translationId)));
  }
}
