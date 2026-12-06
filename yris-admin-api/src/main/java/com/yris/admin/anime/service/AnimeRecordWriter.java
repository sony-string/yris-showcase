package com.yris.admin.anime.service;

import com.yris.admin.crossdb.core.entity.Anime;
import com.yris.admin.crossdb.core.entity.Translation;
import com.yris.admin.crossdb.core.repository.AnimeRepository;
import com.yris.admin.crossdb.core.repository.TranslationRepository;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * {@code yris_core} 쓰기 경계 — <strong>별도 빈인 것이 핵심</strong>이다.
 *
 * <p>{@code @Transactional}은 프록시가 건다. 같은 클래스 안에서 부르면 프록시를 타지 않아 <strong>경계가 없는 채로 성공한다</strong> —
 * 예외도 로그도 없이 롤백만 사라지는 실패라, {@link AnimeService}가 자기 메서드로 들고 있으면 D-44(번역 행 INSERT와 부모 포인터 세팅은 동일
 * 트랜잭션)가 조용히 깨진다. 그래서 core 쓰기만 이 빈으로 뺀다.
 *
 * <p>매니저 이름을 명시한다 — 생략하면 primary({@code yris_admin})에 붙어 크로스 DB 쓰기가 엉뚱한 트랜잭션에 묶인다({@code
 * cross-database.md} §4-1). 생략 자체는 {@code TransactionManagerNamingTest}가 막는다.
 */
@Service
@RequiredArgsConstructor
@Transactional(transactionManager = "coreTransactionManager")
public class AnimeRecordWriter {

  private final AnimeRepository animeRepository;
  private final TranslationRepository translationRepository;

  /**
   * 빈 번역 행 + 최소 레코드를 한 경계에 넣고 작품 식별자를 발급한다.
   *
   * <p>번역 행이 빈 채로 드는 것은 의도다 — 제목은 등록 뒤 화면이 따로 저장한다(스토리 결정 SD-17 · ARCH §6 D-10). 등록과 한 본문에 실으면 설정만
   * 고친 저장도 제목 교정 계약을 부르게 된다.
   */
  public long insertMinimalAnime() {
    Translation title = translationRepository.save(Translation.empty());
    return animeRepository.save(Anime.minimal(title.getId())).getId();
  }

  /** 작품 행 삭제. 번역 행은 core 스키마의 고아 회수 트리거가 함께 지운다. */
  public void delete(long animeId) {
    animeRepository.deleteById(animeId);
  }

  @Transactional(transactionManager = "coreTransactionManager", readOnly = true)
  public boolean exists(long animeId) {
    return animeRepository.existsById(animeId);
  }

  /**
   * 커버 키를 붙인다 — 커버 슬라이스가 {@code anime}에 쓰는 컬럼은 이것 하나다.
   *
   * <p>엔티티 메서드를 거치는 것은 불변식의 거처가 엔티티이기 때문이다(구조 표준 관행). 여기서는 «키만 바뀐다»가 그 불변식이다.
   */
  public void attachCover(long animeId, String coverAssetKey) {
    animeRepository.findById(animeId).orElseThrow().attachCover(coverAssetKey);
  }

  /**
   * 편집 화면 표시 정보의 운영 DB 재료 — 제목 두 언어와 커버 키.
   *
   * @return 작품 행이 없으면 비어 있다
   */
  @Transactional(transactionManager = "coreTransactionManager", readOnly = true)
  public Optional<StoredPresentation> readPresentation(long animeId) {
    return animeRepository
        .findById(animeId)
        .map(
            anime -> {
              Translation title =
                  anime.getTitleTranslationId() == null
                      ? null
                      : translationRepository.findById(anime.getTitleTranslationId()).orElse(null);
              return new StoredPresentation(
                  title == null ? null : title.getKoText(),
                  title == null ? null : title.getEnText(),
                  anime.getCoverAssetKey());
            });
  }

  /**
   * 작품 영어 제목을 운영 DB에 쓴다 — 포인터가 가리키는 번역 행의 영어 칸만 고친다(포인터는 옮기지 않는다).
   *
   * <p>파이프라인에는 쓰지 않는다. 계약에 작품 영어 제목의 수기 칸이 없고, 운영 DB에 든 값은 메타 게시가 덮지 않는다 — 메타 게시는 빈 언어 칸만 채운다(스토리
   * 결정 SD-17).
   *
   * @throws java.util.NoSuchElementException 작품 행이나 번역 행이 없다(존재 확인 뒤 그 사이 삭제된 경우)
   */
  public void writeTitleEn(long animeId, String value) {
    Anime anime = animeRepository.findById(animeId).orElseThrow();
    Translation title = translationRepository.findById(anime.getTitleTranslationId()).orElseThrow();
    title.updateTexts(title.getKoText(), value);
  }

  /** 운영 DB에 든 작품 표시 재료. 값이 없으면 {@code null}. */
  public record StoredPresentation(String titleKo, String titleEn, String coverAssetKey) {}
}
