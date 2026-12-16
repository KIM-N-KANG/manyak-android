<!-- ① 히어로: 로고 제목, 한 줄 소개, 플랫폼 전환 줄, 링크 배지, 상태 배지, 대표 화면 -->
<div align="center">

<h1><img src="docs/readme/logo.svg" alt="마냑" height="72"></h1>

**나만의 스토리를 만들고 채팅으로 이어가는 AI 스토리챗**

[Web](https://github.com/KIM-N-KANG/manyak-web) &nbsp;&nbsp;|&nbsp;&nbsp; **Android** &nbsp;&nbsp;|&nbsp;&nbsp; [iOS](https://github.com/KIM-N-KANG/manyak-ios)

[![Web](https://img.shields.io/badge/Web-manyak.app-05A66B?style=for-the-badge&logo=googlechrome&logoColor=white)](https://manyak.app)
[![Google Play](https://img.shields.io/badge/Google_Play-Download-414141?style=for-the-badge&logo=googleplay&logoColor=white)](https://play.google.com/store/apps/details?id=app.manyak)
![App Store](https://img.shields.io/badge/App_Store-Coming_soon-0D96F6?style=for-the-badge&logo=appstore&logoColor=white)

[![Android CI](https://github.com/KIM-N-KANG/manyak-android/actions/workflows/android-ci.yml/badge.svg?branch=dev)](https://github.com/KIM-N-KANG/manyak-android/actions/workflows/android-ci.yml)
[![Version](https://img.shields.io/github/v/tag/KIM-N-KANG/manyak-android?sort=semver&label=version&style=flat-square&color=05A66B)](https://github.com/KIM-N-KANG/manyak-android/tags)
[![Last commit](https://img.shields.io/github/last-commit/KIM-N-KANG/manyak-android/dev?style=flat-square)](https://github.com/KIM-N-KANG/manyak-android/commits/dev)
![Min SDK](https://img.shields.io/badge/minSdk-24-3DDC84?style=flat-square&logo=android&logoColor=white)
![AI·SW Maestro](https://img.shields.io/badge/AI%C2%B7SW_Maestro-17th-1F2937?style=flat-square)

<img src="docs/readme/screen-home.png" alt="홈" width="22%">&nbsp;
<img src="docs/readme/screen-create.png" alt="스토리 만들기" width="22%">&nbsp;
<img src="docs/readme/screen-detail.png" alt="스토리 상세" width="22%">&nbsp;
<img src="docs/readme/screen-chat.png" alt="채팅" width="22%">

</div>

<!-- ② 소개: 2~3문장과 프로젝트 정보 표 -->
## 소개

키워드를 고르면 AI가 스토리와 주변 인물 이미지를 만들고, 사용자는 그 스토리 속 인물과 채팅으로 이야기를 이어갑니다. 대화에 따라 인물의 표정과 장소가 바뀌는 실시간 이미지를 지원합니다. 이 레포지토리는 Google Play에 출시한 Android 앱입니다.

| 항목 | 내용                                                                              |
| ---- | --------------------------------------------------------------------------------- |
| 기간 | 2026.07 ~ 운영 중                                                                 |
| 소속 | AI·SW마에스트로 17기, 팀 김앤강                                                   |
| 배포 | [Google Play](https://play.google.com/store/apps/details?id=app.manyak)           |

<!-- ③ 아키텍처: stack-diagram 그림 -->
## 아키텍처

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="docs/readme/architecture-dark.png">
  <img src="docs/readme/architecture.png" alt="마냑 Android 아키텍처: Presentation 계층의 Jetpack Compose 화면이 ViewModel에 Intent를 보내고 State를 받는다. ViewModel은 Domain 계층의 Repository 인터페이스를 부르고, Data 계층의 Repository 구현이 이를 구현해 Retrofit으로 OCI의 마냑 API를, Room과 DataStore로 로컬 저장소를 쓴다. 아래는 :app이 :feature 모듈들에, :feature가 :core 모듈에 의존하는 Gradle 모듈 구성이다." width="100%">
</picture>

<!-- ④ 기술 스택: 분류별 배지 표 -->
## 기술 스택

| Category          | Stack |
| ----------------- | ----- |
| Language          | ![Kotlin](https://img.shields.io/badge/Kotlin_2.3-7F52FF?style=flat-square&logo=kotlin&logoColor=white) |
| UI                | ![Jetpack Compose](https://img.shields.io/badge/Jetpack_Compose-4285F4?style=flat-square&logo=jetpackcompose&logoColor=white) ![Material 3](https://img.shields.io/badge/Material_3-757575?style=flat-square&logo=materialdesign&logoColor=white) ![Coil](https://img.shields.io/badge/Coil_3-1F2937?style=flat-square) |
| Navigation        | ![Navigation 3](https://img.shields.io/badge/Navigation_3-3DDC84?style=flat-square&logo=android&logoColor=white) |
| Architecture      | ![MVI](https://img.shields.io/badge/MVI-1F2937?style=flat-square) ![Multi-module](https://img.shields.io/badge/Multi--module-1F2937?style=flat-square) |
| Dependency Injection | ![Hilt](https://img.shields.io/badge/Hilt-2196F3?style=flat-square&logo=android&logoColor=white) |
| Concurrency       | ![Coroutines](https://img.shields.io/badge/Coroutines-7F52FF?style=flat-square&logo=kotlin&logoColor=white) ![Flow](https://img.shields.io/badge/Flow-7F52FF?style=flat-square&logo=kotlin&logoColor=white) |
| Networking        | ![Retrofit](https://img.shields.io/badge/Retrofit_3-48B983?style=flat-square&logo=square&logoColor=white) ![OkHttp](https://img.shields.io/badge/OkHttp_5_(SSE)-3E4348?style=flat-square&logo=square&logoColor=white) ![kotlinx.serialization](https://img.shields.io/badge/kotlinx.serialization-7F52FF?style=flat-square&logo=kotlin&logoColor=white) |
| Local Storage     | ![Room](https://img.shields.io/badge/Room-3DDC84?style=flat-square&logo=android&logoColor=white) ![DataStore](https://img.shields.io/badge/DataStore-3DDC84?style=flat-square&logo=android&logoColor=white) |
| Authentication    | ![Credential Manager](https://img.shields.io/badge/Credential_Manager-4285F4?style=flat-square&logo=google&logoColor=white) ![Kakao SDK](https://img.shields.io/badge/Kakao_SDK-FFCD00?style=flat-square&logo=kakao&logoColor=000000) |
| In-App Billing    | ![Google Play Billing](https://img.shields.io/badge/Google_Play_Billing-414141?style=flat-square&logo=googleplay&logoColor=white) |
| Push Notification | ![FCM](https://img.shields.io/badge/FCM-DD2C00?style=flat-square&logo=firebase&logoColor=white) |
| Crash Reporting   | ![Crashlytics](https://img.shields.io/badge/Crashlytics-DD2C00?style=flat-square&logo=firebase&logoColor=white) |
| Product Analytics | ![Amplitude](https://img.shields.io/badge/Amplitude-1E61F0?style=flat-square) |
| Attribution       | ![Install Referrer](https://img.shields.io/badge/Install_Referrer-414141?style=flat-square&logo=googleplay&logoColor=white) ![Meta SDK](https://img.shields.io/badge/Meta_SDK-0467DF?style=flat-square&logo=meta&logoColor=white) |
| Testing           | ![JUnit 4](https://img.shields.io/badge/JUnit_4-25A162?style=flat-square&logo=junit5&logoColor=white) ![MockWebServer](https://img.shields.io/badge/MockWebServer-3E4348?style=flat-square&logo=square&logoColor=white) ![Compose UI Test](https://img.shields.io/badge/Compose_UI_Test-4285F4?style=flat-square&logo=jetpackcompose&logoColor=white) |
| Code Quality      | ![ktlint](https://img.shields.io/badge/ktlint-7F52FF?style=flat-square&logo=kotlin&logoColor=white) ![detekt](https://img.shields.io/badge/detekt-1F2937?style=flat-square) ![Android Lint](https://img.shields.io/badge/Android_Lint-3DDC84?style=flat-square&logo=android&logoColor=white) |
| Build             | ![Gradle](https://img.shields.io/badge/Gradle_9-02303A?style=flat-square&logo=gradle&logoColor=white) ![Convention Plugins](https://img.shields.io/badge/Convention_Plugins-02303A?style=flat-square&logo=gradle&logoColor=white) ![R8](https://img.shields.io/badge/R8-3DDC84?style=flat-square&logo=android&logoColor=white) |
| CI/CD             | ![GitHub Actions](https://img.shields.io/badge/GitHub_Actions-2088FF?style=flat-square&logo=githubactions&logoColor=white) |

<!-- ⑤ 폴더 구조: 트리와 구조 규칙 -->
## 폴더 구조

```text
manyak-android/
├── app/                      # Application, DI 조립, Navigation 3 백 스택과 메인 탭, 세션 시작 순서
├── core/
│   ├── common/               # 공용 entity, domain, MviViewModel, DomainError, 기능 간 계약
│   ├── designsystem/         # ManyakTheme 토큰과 공용 Compose 컴포넌트
│   ├── navigation/           # 라우트 등록부, 딥링크, 푸시 진입점
│   ├── network/              # OkHttp, Retrofit 설정, 인터셉터, 오류 변환
│   ├── auth/                 # 토큰, 세션, Google, 카카오 로그인, Keystore 암호화
│   ├── analytics/            # 이벤트 계약, Amplitude, Crashlytics, Install Referrer
│   ├── report/               # 스토리 신고
│   └── testing/              # 테스트 규칙과 공용 Fake
├── feature/                  # 기능 모듈(등록 목록은 settings.gradle.kts). 기능끼리는 서로 의존하지 않음
│   └── home/ chat/ create/ story/ studio/ credit/ my/ login/ notification/ notice/ onboarding/ legal/ update/
├── build-logic/              # Convention Plugin과 모듈 아키텍처 검사
├── config/detekt/            # detekt 설정
├── .agents/skills/           # 코딩 에이전트 스킬 원본
├── AGENTS.md                 # 에이전트 작업 규칙
└── DESIGN.md                 # 디자인 시스템
```

- 모듈마다 `entity`, `domain`, `data`, `presentation` 중 실제로 필요한 레이어만 둡니다. `checkModuleArchitecture`가 Kotlin 컴파일러 PSI로 모듈 의존과 레이어 참조 규칙을 검사하고, `./gradlew check`에 포함됩니다.
- feature 모듈은 core 모듈에만 의존합니다. 기능 사이의 연결은 `core/common`의 계약과 `app`의 조립으로 합니다.
- 화면 ViewModel은 공용 `MviViewModel`을 상속해 Intent, State, Effect의 단방향 흐름을 따릅니다.

<!-- ⑥ 브랜치 전략: 브랜치 그림과 표 -->
## 브랜치 전략

Git Flow를 바탕으로 `develop` 대신 `dev`를 씁니다. AAB는 `main` 머지 커밋에서만 빌드합니다.

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="docs/readme/branch-strategy-dark.png">
  <img src="docs/readme/branch-strategy.png" alt="브랜치 전략: 기능 브랜치는 dev에서 갈라져 dev로 squash 머지한다. release 브랜치는 dev에서 갈라져 main과 dev에 머지 커밋으로 합쳐지고, main 머지 커밋에 버전 태그를 달고 AAB를 빌드한다. hotfix 브랜치는 main에서 갈라져 main과 dev에 합쳐진다." width="100%">
</picture>

| 브랜치                         | 분기 기준 | 머지 대상     | 머지 방식                                        | 배포                                                                     |
| ------------------------------ | --------- | ------------- | ------------------------------------------------ | ------------------------------------------------------------------------ |
| `main`                         |           |               |                                                  | [Google Play](https://play.google.com/store/apps/details?id=app.manyak)  |
| `dev`                          |           |               |                                                  |                                                                          |
| `{tag}/KNK-123-short-title`    | `dev`     | `dev`         | Squash                                           |                                                                          |
| `release/vX.Y.Z`               | `dev`     | `main`, `dev` | Merge commit. `main` 머지 커밋에 `vX.Y.Z` 태그   |                                                                          |
| `hotfix/KNK-123-short-title`   | `main`    | `main`, `dev` | Merge commit. `main` 머지 커밋에 patch 버전 태그 |                                                                          |

- `{tag}`는 작업 종류입니다: `feat`, `fix`, `docs`, `design`, `cicd`, `refactor`, `chore`
- 커밋 메시지는 `[KNK-123] Feat: 설명`처럼 Jira 키를 앞에 붙입니다.
- `release` 브랜치에서는 `versionName`과 `versionCode`만 올립니다. `versionCode`는 업로드마다 1씩 올리고 다시 쓰지 않습니다.
- 같은 AAB를 내부 테스트, 비공개 테스트, 프로덕션 순서로 올리고, 프로덕션은 20%부터 단계적으로 출시합니다. 자세한 절차는 하네스 [배포 문서](https://github.com/KIM-N-KANG/knk-harness/blob/dev/docs/operations/DEPLOYMENT.md)를 따릅니다.

<!-- ⑦ 시작하기: 요구사항, 실행, 설정 키, 명령 -->
## 시작하기

**요구사항**: JDK 17 이상(데몬용 JDK 25는 Gradle이 자동으로 내려받음), Android Studio 최신 안정판, Android SDK 37

```bash
cp local.properties.example local.properties   # 로그인, 분석 키 채우기
./gradlew installDebug                          # 연결한 기기나 에뮬레이터에 디버그 앱 설치
```

디버그 빌드는 기본으로 개발 서버(`dev-api.manyak.app`)를 씁니다. 키가 비어 있어도 빌드는 되고, 해당 기능만 실행 중에 실패합니다.

| `local.properties` 키                                   | 설명                                              |
| ------------------------------------------------------- | ------------------------------------------------- |
| `BASE_URL`                                              | 디버그 API 주소. 비우면 개발 서버. `/`로 끝나야 함 |
| `GOOGLE_SERVER_CLIENT_ID_DEBUG`, `_RELEASE`             | Google 로그인용 서버 클라이언트 ID                |
| `KAKAO_NATIVE_APP_KEY_DEBUG`, `_RELEASE`                | 카카오 네이티브 앱 키                             |
| `AMPLITUDE_API_KEY_DEBUG`, `_RELEASE`                   | Amplitude 키                                      |
| `META_APP_ID`, `META_CLIENT_TOKEN`                      | Meta SDK 앱 ID와 클라이언트 토큰                  |
| `RELEASE_STORE_FILE` 등 `RELEASE_*` 4개                 | 릴리스 서명 키스토어 경로, 별칭, 비밀번호         |

| 명령                        | 설명                                                          |
| --------------------------- | ------------------------------------------------------------- |
| `./gradlew check`           | 모듈 아키텍처 검사, ktlint, detekt, Android Lint, 단위 테스트 |
| `./gradlew assembleDebug`   | 디버그 APK 빌드                                               |
| `./gradlew installDebug`    | 디버그 앱 설치                                                |
| `./gradlew ktlintFormat`    | 코드 포맷                                                     |
| `./gradlew bundleRelease`   | Play Console에 올릴 릴리스 AAB                                |
| `./gradlew :app:minifyReleaseWithR8 -x :app:uploadCrashlyticsMappingFileRelease` | 서명 없이 release R8 축소만 확인. 업로드 태스크를 빼지 않으면 매핑이 Crashlytics에 올라감 |

<!-- ⑧ 문서: 레포지토리 안 문서와 하네스 링크. 하네스는 절대 URL -->
## 문서

| 문서                                                                                                            | 내용                                              |
| --------------------------------------------------------------------------------------------------------------- | ------------------------------------------------- |
| [AGENTS.md](AGENTS.md)                                                                                          | 코드 컨벤션, 모듈 규칙, 에이전트 작업 규칙        |
| [DESIGN.md](DESIGN.md)                                                                                          | 디자인 시스템 (색, 타이포그래피, 컴포넌트)        |
| [.agents/skills](.agents/skills)                                                                                | 브랜치, 커밋, PR, 릴리스, 리뷰 스킬               |
| [기능 스펙](https://github.com/KIM-N-KANG/knk-harness/blob/dev/docs/spec/AGENTS.md)                             | 도메인별 사용자 스토리, 화면, 구현 설계, 검증     |
| [Android 플랫폼 기반](https://github.com/KIM-N-KANG/knk-harness/blob/dev/docs/platform/CLIENT/ANDROID/AGENTS.md) | 아키텍처, 상태 관리, 실행, 검증, 배포 규칙        |

<!-- ⑨ 관련 레포지토리: 세 클라이언트 README에 같은 표 -->
## 관련 레포지토리

| 레포지토리 | 설명 |
| ------ | ---- |
| [manyak-web](https://github.com/KIM-N-KANG/manyak-web) | 웹 클라이언트 (Next.js, React) |
| [manyak-ios](https://github.com/KIM-N-KANG/manyak-ios) | iOS 앱 (Swift, SwiftUI) |
| [manyak-server](https://github.com/KIM-N-KANG/manyak-server) | API 서버 (Kotlin, Spring Boot) |
| [manyak-ai](https://github.com/KIM-N-KANG/manyak-ai) | AI 서버 (Python, FastAPI) |
| [knk-harness](https://github.com/KIM-N-KANG/knk-harness) | 기능 스펙과 에이전트 공통 하네스 |
