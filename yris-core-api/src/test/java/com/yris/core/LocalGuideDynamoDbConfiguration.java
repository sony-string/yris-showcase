package com.yris.core;

import java.net.URI;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.utility.DockerImageName;
import software.amazon.awssdk.auth.credentials.AwsBasicCredentials;
import software.amazon.awssdk.auth.credentials.StaticCredentialsProvider;
import software.amazon.awssdk.enhanced.dynamodb.document.EnhancedDocument;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.dynamodb.DynamoDbAsyncClient;
import software.amazon.awssdk.services.dynamodb.model.AttributeDefinition;
import software.amazon.awssdk.services.dynamodb.model.AttributeValue;
import software.amazon.awssdk.services.dynamodb.model.BillingMode;
import software.amazon.awssdk.services.dynamodb.model.CreateTableRequest;
import software.amazon.awssdk.services.dynamodb.model.KeySchemaElement;
import software.amazon.awssdk.services.dynamodb.model.KeyType;
import software.amazon.awssdk.services.dynamodb.model.PutItemRequest;
import software.amazon.awssdk.services.dynamodb.model.ScalarAttributeType;

/**
 * 로컬 실행({@code ./gradlew bootTestRun}) 전용 DynamoDB 공급 + 가이드 게시본 데모 시드.
 *
 * <p>메인 설정은 endpoint가 비면 리전 기본(실 AWS)으로 향해 로컬에서 가이드 조회가 아예 성립하지 않는다 — 여기서 dynamodb-local 컨테이너를 띄우고
 * {@code @Primary}로 갈아끼운다. 컨테이너·클라이언트 구성은 integrationTest의 {@code
 * DynamoDbTestcontainersConfiguration}과 같은 형태다(소스셋이 갈라 복제 — 두 번째 사용처가 생겼으므로 testFixtures 승격 후보,
 * SPEC-FDH-7-serving §6의 관찰 대상).
 *
 * <p>시드는 <b>scripts/seed-local.sql과 결합</b>이다: 대상 작품은 그 시드의 '별의 항해자'(첫 작품이라 id 1, 시즌 2×12화)이고, 게시
 * 상한은 통산 3(1~3화 게시·4화부터 404 마스킹 데모). 블록 payload는 계약 예시 6종을 그대로 옮겼다 — FE 목({@code
 * yris-core-web/src/mocks/block-views.ts})과 같은 예시라, 목을 켜고 본 가이드와 실서버 가이드가 같은 모양이다. 컨테이너는 실행마다 새로
 * 뜨므로(비휘발 볼륨 없음) 재시드 걱정 없이 시작 시 한 번 심는다.
 */
@TestConfiguration(proxyBeanMethods = false)
public class LocalGuideDynamoDbConfiguration {

  /** application.yaml의 {@code yris.dynamodb.guide-table-name} 기본값과 동일 — 오버라이드 불요. */
  private static final String GUIDE_TABLE = "yris-guide-published-view";

  private static final long SEED_ANIME_ID = 1;
  private static final int PUBLISHED_CEILING = 3;
  private static final List<String> SEED_LANGS = List.of("ko", "en");

  /**
   * 표준 블록 6종의 view — 계약 예시({@code yris-guide-generator/contracts/fe-view/samples/})의 JSON 사본이고, FE
   * 목 {@code block-views.ts}도 같은 예시를 쓴다.
   *
   * <p>인물 관계도의 {@code image}는 계약대로 객체 키다. 주소로 바꾸는 것은 서빙이라(SPEC-FDH-7-serving §2), 로컬에서도 응답에는 {@code
   * yris.asset.base-url}이 붙은 주소가 실린다 — 그 주소에 실제 파일이 없으면 화면은 이름칩으로 내린다.
   */
  private static final Map<String, String> BLOCK_VIEWS =
      Map.of(
          "episode-summary",
          """
          {
            "epNum": 12,
            "epTitle": "진짜 영웅",
            "synopsisText": "프리렌 일행은 북부 산악지대의 '검의 마을'에 도착한다. 용사 힘멜이 뽑지 못했다는 전설의 검을 둘러싼 마을의 사정과, 그곳에서 만난 사람들의 \
          이야기가 펼쳐진다.",
            "summaryBase": [
              {
                "title": "검의 마을 도착",
                "description": "북부 여정 중 전설의 검이 잠든 검의 마을에 당도한다."
              },
              {
                "title": "뽑히지 않는 검",
                "description": "용사 힘멜조차 뽑지 못했던 검의 전설이 마을의 정체성이 되었다."
              },
              {
                "title": "영웅의 정의",
                "description": "검을 뽑는 것보다 사람을 대하는 태도가 진짜 영웅을 만든다는 회상."
              }
            ]
          }
          """,
          "character-graph",
          """
          {
            "animeTitle": "장송의 프리렌",
            "seasonId": 1,
            "episodeId": 12,
            "episodeAbsolute": 12,
            "imageMode": "image",
            "characters": [
              {
                "name": "프리렌",
                "alias": "장송의 프리렌",
                "image": "character/21/21:character:frieren.img",
                "color": "#7c9fd6",
                "x": 0.32,
                "y": 0.3,
                "groupTag": [
                  "엘프",
                  "마법사",
                  "전 용사 파티"
                ],
                "description": "마왕을 쓰러뜨린 용사 파티의 마법사. 1000년 넘게 사는 엘프.",
                "subDescription": [
                  {
                    "title": "목표",
                    "content": "죽은 자와 대화하는 마법을 찾아 오레올에 닿는 것."
                  },
                  {
                    "title": "성향",
                    "content": "무던하고 느긋하지만 마법 수집에는 진심."
                  },
                  {
                    "title": "행적",
                    "content": "힘멜의 죽음 이후 사람을 알아가는 여정을 시작한다."
                  }
                ],
                "relations": [
                  {
                    "characterName": "페른",
                    "tag": [
                      "동료",
                      "호감"
                    ],
                    "description": "프리렌은 페른을 제자로 받아들였으며, 긴 여정 속에서 동료이자 가족처럼 아낀다."
                  },
                  {
                    "characterName": "힘멜",
                    "tag": [
                      "동료",
                      "호감"
                    ],
                    "description": "과거 용사 파티에서 함께했고, 그의 죽음이 여행의 계기가 됐다."
                  },
                  {
                    "characterName": "아우라",
                    "tag": [
                      "적",
                      "적대"
                    ],
                    "description": "과거에 격파했던 적과 다시 대치한다."
                  }
                ]
              },
              {
                "name": "페른",
                "alias": "프리렌의 제자",
                "image": "character/21/21:character:fern.img",
                "color": "#c98ab0",
                "x": 0.64,
                "y": 0.26,
                "groupTag": [
                  "인간",
                  "마법사",
                  "제자"
                ],
                "description": "하이터가 거둔 고아 출신. 프리렌에게 마법을 배운다.",
                "subDescription": [
                  {
                    "title": "목표",
                    "content": "프리렌과 함께 여정을 끝까지 하는 것."
                  },
                  {
                    "title": "성향",
                    "content": "성실하고 야무지며 살림에 능하다."
                  },
                  {
                    "title": "행적",
                    "content": "슈타르크와 함께 일행의 균형을 잡는다."
                  }
                ],
                "relations": [
                  {
                    "characterName": "프리렌",
                    "tag": [
                      "동료",
                      "호감"
                    ],
                    "description": "페른은 프리렌을 스승으로 의지하면서도 생활면에서는 오히려 보호자 역할을 한다."
                  },
                  {
                    "characterName": "슈타르크",
                    "tag": [
                      "동료",
                      "호감"
                    ],
                    "description": "동행하며 티격태격하지만 신뢰가 쌓이고 있다."
                  }
                ]
              },
              {
                "name": "슈타르크",
                "alias": "전사",
                "image": "character/21/21:character:stark.img",
                "color": "#d6a55a",
                "x": 0.6,
                "y": 0.72,
                "groupTag": [
                  "인간",
                  "전사"
                ],
                "description": "아이젠의 제자. 겁이 많지만 결정적인 순간에 강하다.",
                "subDescription": [
                  {
                    "title": "목표",
                    "content": "자신이 약하지 않음을 증명하는 것."
                  },
                  {
                    "title": "성향",
                    "content": "소심하지만 동료를 위해선 물러서지 않는다."
                  },
                  {
                    "title": "행적",
                    "content": "일행에 합류해 전투를 담당한다."
                  }
                ],
                "relations": [
                  {
                    "characterName": "페른",
                    "tag": [
                      "동료",
                      "중립"
                    ],
                    "description": "같이 다니는 동료지만 아직 거리를 재는 중이다."
                  },
                  {
                    "characterName": "프리렌",
                    "tag": [
                      "동료",
                      "호감"
                    ],
                    "description": "스승의 스승 격으로 존경하며 따른다."
                  }
                ]
              },
              {
                "name": "힘멜",
                "alias": "용사",
                "image": "character/21/21:character:himmel.img",
                "color": "#6fb6a6",
                "x": 0.16,
                "y": 0.68,
                "groupTag": [
                  "인간",
                  "용사",
                  "고인"
                ],
                "description": "용사 파티의 리더. 프리렌에게 사람의 마음을 남겼다.",
                "subDescription": [
                  {
                    "title": "목표",
                    "content": "모두가 웃을 수 있는 여정을 만드는 것."
                  },
                  {
                    "title": "성향",
                    "content": "밝고 이타적이며 동료를 먼저 챙긴다."
                  },
                  {
                    "title": "행적",
                    "content": "여정 이후 천수를 누리고 세상을 떠난다."
                  }
                ],
                "relations": [
                  {
                    "characterName": "프리렌",
                    "tag": [
                      "동료",
                      "호감"
                    ],
                    "description": "짧은 생애 동안 그녀에게 깊은 인상을 남기고 싶어 했다."
                  }
                ]
              },
              {
                "name": "아우라",
                "alias": "단두대의 아우라",
                "image": "character/21/21:character:aura.img",
                "color": "#9b6cc4",
                "x": 0.85,
                "y": 0.64,
                "groupTag": [
                  "마족",
                  "칠붕현"
                ],
                "description": "칠붕현의 마족. 천칭으로 마력을 재어 상대를 복종시킨다.",
                "subDescription": [
                  {
                    "title": "목표",
                    "content": "인간 영토를 침공해 세력을 넓히는 것."
                  },
                  {
                    "title": "성향",
                    "content": "오만하며 자신의 천칭을 맹신한다."
                  },
                  {
                    "title": "행적",
                    "content": "프리렌의 마력 은폐에 당해 패배한다."
                  }
                ],
                "relations": [
                  {
                    "characterName": "프리렌",
                    "tag": [
                      "적",
                      "적대"
                    ],
                    "description": "굴욕을 안긴 상대로 복수심을 품고 있다."
                  }
                ]
              }
            ],
            "relationType": [
              {
                "color": "#2563eb",
                "name": "동료"
              },
              {
                "color": "#dc2626",
                "name": "적"
              },
              {
                "color": "#9333ea",
                "name": "스승"
              }
            ],
            "relationLine": [
              {
                "type": "solid",
                "name": "호감"
              },
              {
                "type": "zigzag",
                "name": "적대"
              },
              {
                "type": "dotted",
                "name": "중립"
              },
              {
                "type": "dashed",
                "name": "복합"
              }
            ]
          }
          """,
          "season-summary",
          """
          {
            "season": [
              {
                "seasonNum": 1,
                "summaryTitle": "여정의 끝, 그리고 시작",
                "startEpNum": 1,
                "endEpNum": 4,
                "summaryDescription": "마왕 토벌 후 해산한 용사 파티. 힘멜의 죽음을 계기로 프리렌이 사람을 알기 위한 새 여정을 시작한다."
              },
              {
                "seasonNum": 2,
                "summaryTitle": "북부 고원의 마족",
                "startEpNum": 5,
                "endEpNum": 16,
                "summaryDescription": "오레올로 향하는 길목에서 마족들과 마주치고, 페른·슈타르크와 함께 북부 여정을 이어간다."
              },
              {
                "seasonNum": 3,
                "summaryTitle": "일급 마법사 시험",
                "startEpNum": 17,
                "endEpNum": 28,
                "summaryDescription": "오레올로 가기 위한 통행 허가를 얻고자 일급 마법사 시험에 참가하며 새로운 인물들과 얽힌다."
              }
            ]
          }
          """,
          "clue-board",
          """
          {
            "seasonId": 1,
            "episodeId": 12,
            "episodeAbsolute": 12,
            "clue": [
              {
                "title": "단두대의 아우라의 천칭",
                "seasonNumber": 1,
                "episodeNumber": 10,
                "description": "아우라는 마력의 크기를 천칭으로 재어 상대를 복종시킨다. 마력을 속이면 천칭이 역전될 수 있다는 약점이 드러난다."
              },
              {
                "title": "마족의 언어 모방",
                "seasonNumber": 1,
                "episodeNumber": 6,
                "description": "마족은 사람의 말을 학습해 흉내 낼 뿐, 그 감정을 공유하지는 않는다는 사실이 반복해서 확인된다."
              },
              {
                "title": "검의 마을의 뽑히지 않는 검",
                "seasonNumber": 1,
                "episodeNumber": 12,
                "description": "용사 힘멜조차 뽑지 못했다는 전설의 검. 마을의 정체성과 영웅에 대한 기준을 상징한다."
              }
            ]
          }
          """,
          "world-memo",
          """
          {
            "seasonId": 1,
            "episodeId": 12,
            "episodeAbsolute": 12,
            "worldMemo": [
              {
                "title": "마법의 본질",
                "description": "마법은 이미지를 현실로 구현하는 기술이다. '할 수 없다'고 믿으면 정말로 발동하지 않으며, 상대를 속이는 마력 은폐가 큰 변수가 된다."
              },
              {
                "title": "마족이라는 존재",
                "description": "마족은 인간을 잡아먹기 위해 진화한 마법 생물이다. 사람의 언어를 흉내 내지만 가족·동료 같은 감정은 공유하지 않는다."
              },
              {
                "title": "엘프의 시간 감각",
                "description": "엘프는 수천 년을 살기에 인간의 짧은 생을 가볍게 여기기 쉽다. 프리렌의 여정은 그 감각을 다시 배우는 과정이다."
              },
              {
                "title": "여신의 마법과 오레올",
                "description": "오레올은 죽은 자의 영혼이 머문다는 천국으로, 죽은 이와 대화할 수 있다고 전해진다. 프리렌 여정의 종착지다."
              }
            ]
          }
          """,
          "battle-record",
          """
          {
            "note": "본 회차까지 시작된 전투를 기록 형식으로 정리합니다. 결과·영향은 전투가 끝난 뒤 공개됩니다.",
            "battle": [
              {
                "startEp": 8,
                "endEp": 10,
                "title": "단두대의 아우라 토벌전",
                "titleSub": "칠붕현 vs 프리렌 일행",
                "place": "그라나트 백작령 (북부 요새 도시)",
                "cause": "칠붕현의 마족 '단두대의 아우라'가 인간 영토를 침공",
                "sidesLabel": "교전 세력",
                "sides": [
                  {
                    "name": "프리렌 일행",
                    "forces": [
                      {
                        "role": "지휘",
                        "members": [
                          "프리렌"
                        ]
                      },
                      {
                        "role": "참여",
                        "members": [
                          "페른",
                          "슈타르크"
                        ]
                      }
                    ]
                  },
                  {
                    "name": "칠붕현 (마족)",
                    "forces": [
                      {
                        "role": "수괴",
                        "members": [
                          "아우라"
                        ]
                      },
                      {
                        "role": "병력",
                        "members": [
                          "시체 병사"
                        ]
                      }
                    ]
                  }
                ],
                "result": "프리렌 일행의 승리 — 아우라는 자신의 천칭에 역으로 굴복해 자결한다.",
                "aftermath": [
                  "북부 마족 전력 약화",
                  "프리렌 일행 북부 여정 계속"
                ]
              },
              {
                "startEp": 11,
                "endEp": null,
                "title": "북부 고원의 마족 추격전",
                "titleSub": "검의 마을로 향하는 길목",
                "place": "북부 산악 고원",
                "cause": "잔존 마족이 일행의 이동 경로를 노린다",
                "sidesLabel": "참여자",
                "sides": [
                  {
                    "name": "프리렌 일행",
                    "forces": [
                      {
                        "role": "지휘",
                        "members": [
                          "프리렌"
                        ]
                      },
                      {
                        "role": "참여",
                        "members": [
                          "페른",
                          "슈타르크"
                        ]
                      }
                    ]
                  }
                ],
                "result": "진행 중 — 미정",
                "aftermath": []
              }
            ]
          }
          """);

  private static final GenericContainer<?> DYNAMODB =
      new GenericContainer<>(DockerImageName.parse("amazon/dynamodb-local:2.5.2"))
          .withExposedPorts(8000);

  static {
    DYNAMODB.start();
    try (DynamoDbAsyncClient bootstrap = client()) {
      createGuideTable(bootstrap);
      seedPublishedGuide(bootstrap);
    }
  }

  private static DynamoDbAsyncClient client() {
    return DynamoDbAsyncClient.builder()
        .region(Region.US_EAST_1)
        .endpointOverride(
            URI.create("http://" + DYNAMODB.getHost() + ":" + DYNAMODB.getMappedPort(8000)))
        .credentialsProvider(
            StaticCredentialsProvider.create(AwsBasicCredentials.create("local", "local")))
        .build();
  }

  private static void createGuideTable(DynamoDbAsyncClient db) {
    db.createTable(
            CreateTableRequest.builder()
                .tableName(GUIDE_TABLE)
                .billingMode(BillingMode.PAY_PER_REQUEST)
                .attributeDefinitions(
                    AttributeDefinition.builder()
                        .attributeName("PK")
                        .attributeType(ScalarAttributeType.S)
                        .build(),
                    AttributeDefinition.builder()
                        .attributeName("SK")
                        .attributeType(ScalarAttributeType.S)
                        .build())
                .keySchema(
                    KeySchemaElement.builder().attributeName("PK").keyType(KeyType.HASH).build(),
                    KeySchemaElement.builder().attributeName("SK").keyType(KeyType.RANGE).build())
                .build())
        .join();
  }

  private static void seedPublishedGuide(DynamoDbAsyncClient db) {
    Map<String, AttributeValue> meta = new HashMap<>();
    meta.put("PK", AttributeValue.fromS(SEED_ANIME_ID + "#meta"));
    meta.put("SK", AttributeValue.fromS("meta"));
    meta.put("publishedCeiling", AttributeValue.fromN(Integer.toString(PUBLISHED_CEILING)));
    db.putItem(PutItemRequest.builder().tableName(GUIDE_TABLE).item(meta).build()).join();

    // en에도 같은 payload를 심는다(내용은 한국어) — 로컬 데모는 조회 경로 확인이 목적이라
    // 언어별 콘텐츠 분리는 파이프라인(yris-guide-generator) 몫으로 남긴다.
    for (String lang : SEED_LANGS) {
      for (int n = 1; n <= PUBLISHED_CEILING; n++) {
        for (Map.Entry<String, String> block : BLOCK_VIEWS.entrySet()) {
          Map<String, AttributeValue> item = new HashMap<>();
          item.put("PK", AttributeValue.fromS(SEED_ANIME_ID + "#" + lang + "#" + n));
          item.put("SK", AttributeValue.fromS(block.getKey()));
          item.put(
              "payload",
              AttributeValue.fromM(
                  EnhancedDocument.fromJson("{\"view\":" + block.getValue() + "}").toMap()));
          item.put("contentVersion", AttributeValue.fromS("local-seed"));
          item.put("publishedAt", AttributeValue.fromS("2026-07-30T00:00:00Z"));
          db.putItem(PutItemRequest.builder().tableName(GUIDE_TABLE).item(item).build()).join();
        }
      }
    }
  }

  /** 메인 {@code DynamoDbConfig} 빈을 밀어내고 컨테이너로 향하게 한다. */
  @Bean
  @Primary
  public DynamoDbAsyncClient localDynamoDbAsyncClient() {
    return client();
  }
}
