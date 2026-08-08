<!-- Keep a Changelog guide -> https://keepachangelog.com -->

# eGovConstant Changelog

<!--
  Notes for the next release go under [Unreleased]. The release job in .github/workflows/build.yml runs
  patchChangelog, which renames this heading to the version it computed - so writing the version here by
  hand would produce two sections with the same number.
-->

## [Unreleased]

## [2.0.0] - 2026-08-08

### Added

- 영어/한글 UI 동시 지원. IDE 언어 설정을 따르며, 기존에 하드코딩돼 있던 문자열 40여 개를 리소스 번들로 분리.
- 한글 초성 검색. `ㅅㅇㅈ` 로 `사용자`, `승인자`, `사업장` 등을 찾을 수 있습니다.
- 변수명 4종 표기 동시 제공 및 개별 복사/삽입: `camelCase`, `PascalCase`, `snake_case`, `CONSTANT_CASE`.
  기존에는 3종을 만들어 두고 `camelCase` 만 사용했습니다.
- SQL, JavaScript/TypeScript 지원. 이에 따라 WebStorm, DataGrip, PyCharm Community 에도 설치할 수 있습니다.
  표준 용어가 본래 DB 컬럼명을 위해 만들어진 만큼 SQL 은 `snake_case` 를 기본으로 씁니다.
- 즐겨찾기와 최근 사용 항목. 접두어 없이 자동 완성을 호출하면 최근 사용한 항목을 먼저 보여줍니다.
- 검색 결과에 매치 구간 하이라이팅. 동의어나 약어 일부로 매치된 이유를 확인할 수 있습니다.
- AI 코딩 에이전트 연동. IDE 내장 웹서버에 읽기 전용 조회 엔드포인트를 추가하고, 이를 감싸는 MCP 서버를
  `tools/mcp/` 에 제공합니다. 에이전트가 변수명을 지어내는 대신 표준 사전을 조회할 수 있습니다.
- 검색어 기록, 결과 없음 상태 안내, 색인 진행 표시.

### Changed

- 검색 엔진을 역색인 기반으로 교체. `USER_NM` 의 `NM` 처럼 `_` 로 구분된 접미어가 검색됩니다.
  이 표준의 핵심 패턴인 `NM`/`YMD`/`CD`/`NO`/`YN` 이 그동안 사실상 검색되지 않았습니다.
- 랭킹 재설계: 길이 정규화와 IDF 도입. `일자`(1,012건) `여부`(614건) 처럼 지나치게 흔한 접미어가
  검색 신호를 잠식하던 문제와, 짧은 검색어에서 수백 건이 동점이 되던 문제를 해결.
- 사전 데이터와 설정을 프로젝트 단위에서 IDE 단위로 이전. 프로젝트를 여러 개 열어도 한 번만 로딩하며,
  가져온 사전을 프로젝트마다 다시 가져올 필요가 없고, `.idea` 에 상태 파일이 생기지 않습니다.
  기존 프로젝트의 데이터는 처음 열 때 자동으로 이전됩니다.
- 설정을 <kbd>Settings</kbd> → <kbd>Tools</kbd> → <kbd>eGovConstant</kbd> 로 이동. IDE 설정 검색에
  노출되고 확인/취소가 동작합니다. 툴 창은 '사전'과 '가져오기' 두 탭으로 정리.
- 자동 완성 추천이 기본적으로 IDE 자체 추천보다 아래에 표시됩니다. 1.6.2 에서 위로 올렸으나, 이미 선언된
  변수가 목록 아래로 밀리는 문제가 있어 되돌리고 설정으로 선택하도록 바꿨습니다.
- 검색 결과가 페이지 단위 이동에서 연속 스크롤로 바뀌었습니다.
- 라이트/다크 테마 대응 색상 체계와 아이콘 세트 신규 제작. 마켓플레이스 로고 추가.
- 자동 완성 목록의 부가 정보에 데이터 타입(`VARCHAR(100)` 등)을 표시.
- 표기 규칙 통일: `USER_ID_YN` → `userIdYn` / `user_id_yn`. 기존에는 `user_id_YN` 처럼 대소문자가
  섞였습니다(번들 약어 1,230건 해당).
- 사전 가져오기 결과에 추가/병합/건너뜀 건수를 표시하고, 잘못된 항목은 해당 항목만 건너뜁니다.
- 번들 데이터 파일 정리로 크기 47% 감소 (3.73MB → 1.98MB).
- 버전 올리기와 CHANGELOG 작성, 릴리스 생성을 자동화.

### Fixed

- 표준 용어 149건이 조용히 사라지던 문제. 용어(TERM)와 단어(WORD)가 같은 영문 약어를 쓰면 하나가 다른
  하나를 덮어쓰면서 도메인·포맷 정보까지 함께 사라졌습니다.
- 변수명 자동 완성 중 오류가 발생하던 문제. `val userNm` 처럼 중간에 대문자를 입력하면 재현됐습니다.
- 자동 완성 목록에 보이는 이름과 실제로 삽입되는 이름이 다르던 문제.
- '표준 용어로 변경'(Alt+Enter)이 실제 이름 변경이 아니라 커서 위치의 글자만 바꿔, 해당 변수를 사용하는
  모든 곳이 컴파일되지 않게 되던 문제. 이제 사용처까지 함께 변경됩니다. 또한 JSON, Markdown 등 관련 없는
  파일에서 이 메뉴가 나타나던 문제도 해결.
- 검색어가 사전에 없을 때 '결과 없음' 대신 전체 항목이 표시되던 문제.
- 추천 개수를 적게 설정하면 상위 결과가 아닌 임의의 항목이 표시되던 문제.
- 유형 필터를 걸면 일치하는 항목이 있는데도 결과가 비던 문제.
- 도메인 항목을 복사·삽입하면 한글이 코드에 삽입되던 문제(도메인 106건 전체). 이제 해당 항목은 변수명을
  만들 수 없음을 안내합니다.
- 선택된 검색 결과의 유형 표시와 약어가 배경색과 겹쳐 읽기 어렵던 문제.
- 라이트 테마에서 툴 창 아이콘이 거의 보이지 않던 문제.
- 툴 창을 처음 열 때 IDE가 멈추던 문제.
- 검색 중 이전 검색 결과가 최신 결과를 덮어쓰던 문제.
- 툴 창을 키보드만으로 조작할 수 없던 문제. Enter 와 더블클릭으로 삽입, 검색창에서 ↓ 로 목록 이동.
- '초기화' 버튼이 확인 없이 가져온 사전을 전부 삭제하던 문제.
- 사전 가져오기 화면에서 `{` 를 입력할 수 없던 문제.
- 상세 정보에 '동의어: -', '허용값: -' 처럼 빈 값이 표시되던 문제.
- 한국어 Windows 에서 빌드하면 마켓플레이스 설명의 한글이 깨진 채 배포되던 문제.
- 사용자 화면에 내부 값(`TERM`, `WORD`, `XLSX`)이 그대로 노출되던 문제.

## [1.6.4]

### Added

- 변수 추천 개수 옵션 다양화: 추천 개수 설정을 5, 10, 20, 40개 중에서 선택할 수 있도록 개선.
- 코틀린 변수 추천 기능 개선: `val`, `var` 이후 접두어 없이도 변수명 추천이 즉시 나타나도록 수정.
- 변수 추천 우선순위 상향: 전자정부 표준 용어 추천이 IDE 기본 추천보다 먼저 표시되도록 개선.
- 설정 화면 리뉴얼:
  - '변수 추가' 탭 신설: JSON 데이터를 통한 사용자 정의 변수 추가 기능을 별도 탭으로 분리.
  - '변수 추천 활성화' 옵션 추가.
  - '변수 추천 개수' 설정 추가 (20개 또는 40개 선택 가능).
  - '커스텀 데이터만 사용' 체크박스 유지.

## [1.5.2]

### Fixed

- 사용 중지된(Deprecated) 및 실험적(Experimental) API 사용 제거를 통한 플러그인 안정성 강화.
- icon 변경 및 ToolWindowFactory 수정.

## [1.5.1]

### Fixed

- 사용 중지된(Deprecated) 및 실험적(Experimental) API 사용 제거를 통한 플러그인 안정성 강화.
- 도구 창 팩토리(`ToolWindowFactory`)의 구식 메서드들을 선언적 설정(`plugin.xml`)으로 대체.

## [1.5.0]

### Fixed

- 화면이 작아질 때 버튼 및 설정 체크박스가 가려지거나 사라지는 UI 문제 개선 (수직 스택 레이아웃 적용).
- 검색 결과 페이지 이동 기능 고도화: 현재 페이지 번호를 직접 입력하여 이동할 수 있는 기능 추가.
- 검색 결과 페이지 이동 버튼이 간헐적으로 비활성화되거나 작동하지 않는 버그 수정.
- 설정 탭의 '커스텀 데이터만 사용' 체크박스 위치를 버튼 아래로 조정하여 시인성 개선.
- UI 버튼 텍스트 간소화(이름 복사->복사, 초기화(Reset)->초기화 등) 및 여백 최적화를 통해 좁은 화면에서도 UI가 깨지지 않도록 개선.

## [1.4.1]

### Removed

- 더 이상 사용되지 않는 Apache POI 의존성 및 관련 엑셀 로더 코드 제거.
- 빌드 스크립트에서 엑셀 변환 관련 태스크 정리.

## [1.4.0]

### Added

- 검색 추천 알고리즘 고도화 (가중치 기반 스코어링 및 유사도 개선).
- CamelCase 대응 자동 완성 지원 (예: adminU 입력 시 'U'로 시작하는 용어 추천).
- 자동 완성 추천 개수 확대 (20개 -> 40개).
- 검색 결과 페이지당 표시 개수 설정 기능 추가 (50, 100, 200, 500).

## [1.3.0]

### Added

- UI 한글화 지원 (Search 및 Settings 탭).
- "커스텀 데이터만 사용" 옵션 실시간 반영 기능 추가.
- 설정 변경 시 검색 결과 및 상태 라벨 즉시 업데이트.
- 검색 엔진 최적화 (불필요한 컬렉션 생성 방지).

## [1.2.0]

### Added

- 설정에서 JSON 템플릿 자동 완성 지원(‘{’ 입력 시 템플릿 삽입).
- "커스텀 데이터만 사용" 동작 개선(커스텀 데이터가 없으면 아무것도 표시하지 않음).
- 내부 상태를 DEFAULT/CUSTOM 데이터를 위한 Map 기반 구조 개념으로 리팩터링.
- "커스텀 데이터만 사용" 설정값의 영속 저장(유지) 문제 수정.

## [1.1.0]

### Added

- 설정에 "커스텀 데이터만 사용" 토글을 추가하여 항목 필터링 지원.
- CanonicalStore의 데이터 관리 방식 개선.

## [1.0.0]

### Added

- 최초 릴리스.
- 전자정부(eGov) 표준 용어/단어/도메인 지원.
- 커스텀 JSON 사전 가져오기 지원.
- 변수 검색 및 자동 완성 지원.

[Unreleased]: https://github.com/YoHanKi/eGovConstant/compare/v2.0.0...HEAD
[2.0.0]: https://github.com/YoHanKi/eGovConstant/compare/v1.6.4...v2.0.0
[1.6.4]: https://github.com/YoHanKi/eGovConstant/compare/v1.5.2...v1.6.4
[1.5.2]: https://github.com/YoHanKi/eGovConstant/compare/v1.5.1...v1.5.2
[1.5.1]: https://github.com/YoHanKi/eGovConstant/compare/v1.5.0...v1.5.1
[1.5.0]: https://github.com/YoHanKi/eGovConstant/compare/v1.4.1...v1.5.0
[1.4.1]: https://github.com/YoHanKi/eGovConstant/compare/v1.4.0...v1.4.1
[1.4.0]: https://github.com/YoHanKi/eGovConstant/compare/v1.3.0...v1.4.0
[1.3.0]: https://github.com/YoHanKi/eGovConstant/compare/v1.2.0...v1.3.0
[1.2.0]: https://github.com/YoHanKi/eGovConstant/compare/v1.1.0...v1.2.0
[1.1.0]: https://github.com/YoHanKi/eGovConstant/compare/v1.0.0...v1.1.0
[1.0.0]: https://github.com/YoHanKi/eGovConstant/commits/v1.0.0
