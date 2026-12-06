package com.yris.core.architecture;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;

import com.tngtech.archunit.core.domain.JavaClasses;
import com.yris.core.progress.dto.interdomain.command.RecentViewRecordCommand;
import com.yris.core.progress.service.RecentViewService;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * 가이드 서빙의 게이팅-무판정 구조 룰 (SPEC-FDH-7-serving 케이스 21 · ARCH-FDH-7 §6 LD-7).
 *
 * <p>게이팅은 생성·게시 시점에 끝났다(D-17) — 서빙에 판정 로직이 <b>없는 것</b>이 정상이고, 이 룰은 "게이팅 로직을 넣지 못하게 막는" 형태다(전역 미해결
 * 「게이팅 강제 방식」의 서빙측 해소 — decision.md 갱신 제안).
 */
class GuideArchitectureRulesTest {

  private static final JavaClasses CLASSES = MainClasses.importAll();

  /**
   * guide가 progress에서 만질 수 있는 것은 최근 조회 훅 진입점(service)과 그 계약 record뿐이다.
   *
   * <p>진행도 저장소·엔티티·조회 서비스에 손이 닿으면 "진행도를 읽어 응답을 바꾸는" 코드가 물리적으로 가능해진다 — 그 표면 자체를 막는다(C-1).
   */
  @Test
  @DisplayName("guide → progress 의존은 최근 조회 훅(서비스 + 계약 record)뿐이다")
  void guideTouchesProgressOnlyThroughRecentViewHook() {
    noClasses()
        .that()
        .resideInAPackage("..guide..")
        .should()
        .dependOnClassesThat(
            com.tngtech.archunit.base.DescribedPredicate.describe(
                "progress의 훅 진입점·계약 밖 클래스",
                target ->
                    target.getPackageName().startsWith("com.yris.core.progress")
                        && !target.isEquivalentTo(RecentViewService.class)
                        && !target.isEquivalentTo(RecentViewRecordCommand.class)))
        .check(CLASSES);
  }

  /** 서빙 응답 경로에 사용자별 판정이 스밀 통로 자체를 막는다 — 컨트롤러·서비스 어디서도 진행도 축을 읽지 않는다. */
  @Test
  @DisplayName("guide는 두 축 리포지토리(guide_progress·guide_recent_view)에 의존하지 않는다")
  void guideNeverReadsReadingHistoryStorage() {
    noClasses()
        .that()
        .resideInAPackage("..guide..")
        .should()
        .dependOnClassesThat()
        .haveNameMatching(".*(GuideProgress|GuideRecentView|ReadingHistory).*")
        .check(CLASSES);
  }
}
