# 앱 서명 열쇠와 배포 (2026-12-10 결정)

사람과 에이전트(집 노트북·교무실 PC·원격 Claude) 모두 이 글을 기준으로 삼는다.

## 무엇을 정했나

1. **서명 열쇠는 비공개 하나**(`cooler-release.jks`)만 쓴다. 집 노트북, 교무실 PC, GitHub Actions 가 같은 열쇠로 서명한다.
2. **폰에 올리는 것은 늘 디버그 변종**이고 패키지 이름은 `com.yoshi0311.cooler` 하나다. 어디서 만든 것이든 서로 덮어 깔린다(자료가 남는다).
3. **원격 배포는 GitHub Actions** 가 한다. `master` 에 앱 변경이 올라오면 빌드·서명해서 Releases 에 올리고, 폰은 설정의 「앱 업데이트」로 받는다.
4. **판 번호는 커밋 수**(`git rev-list --count HEAD`)다. 손으로 올리지 않는다.
5. 저장소와 Releases(APK)는 **공개**로 둔다. APK 에는 열쇠도 쪽지도 들어 있지 않다. (비공개로 돌리면 Render 중계 서버가 저장소를 못 읽는다.)

## 왜 이렇게 했나

- 안드로이드는 **패키지 이름과 서명이 같아야** 덮어 깔게 해 준다. 디버그와 릴리스가 다른 열쇠·다른 이름이면 한쪽은 늘 따로 깔려 빈 앱이 된다(2026-12-10 에 실제로 겪었다).
- 저장소에 든 `app/debug.keystore` 는 공개된 열쇠라, 그것으로 서명한 APK 는 누구나 만들 수 있다. 진짜 앱을 그 열쇠에 맡겨 둘 수 없다.
- 하고 싶은 일은 둘이다: (가) PC 앞에서 USB 로 바로 덮어 깔며 디버깅하기, (나) 밖에서 Claude 에게 고치게 하고 폰의 업데이트 버튼으로 받아 확인하기. 열쇠가 하나면 둘이 섞여도 된다.
- 폰에 디버그 변종을 올리는 까닭: `adb shell run-as` 로 저장값을 들여다보며 디버깅할 수 있어서. 혼자 쓰는 앱이라 릴리스 변종의 이점이 없다.

## 열쇠가 있는 곳 (저장소 밖)

| 무엇 | 어디 |
|---|---|
| 열쇠 | `~/.gradle/cooler/cooler-release.jks` (별칭 `cooler`, RSA 4096, PKCS12) |
| 비밀번호 | `~/.gradle/gradle.properties` 의 `coolerReleaseStorePassword=…` 한 줄 |
| 옛 열쇠→새 열쇠 계보 | `~/.gradle/cooler/cooler-lineage.bin` (첫 전환 때만 쓴다. 보관용) |
| GitHub Actions | 저장소 Secrets `COOLER_KEYSTORE_B64`(열쇠를 base64 로), `COOLER_STORE_PASSWORD` |

`~` 는 윈도우에서 `C:\Users\<사용자>` 다. 인증서 지문(SHA-256)은 `gradle.properties` 의 `coolerReleaseCert` 에 있다 — 지문은 공개 값이다.

**열쇠·비밀번호를 저장소, OneDrive 같은 클라우드 폴더, 채팅, 로그에 두지 않는다.** `.gitignore` 가 `*.jks` 를 막고 있지만 그것만 믿지 않는다.
열쇠를 잃으면 폰의 앱을 지우고 새로 깔아야 한다(설정의 「자료 내보내기」로 먼저 옮긴다). 그러니 USB 같은 곳에 사본을 하나 둔다.

## 새 PC 에서 준비하기 (교무실 PC 등)

1. 열쇠 파일을 `C:\Users\<사용자>\.gradle\cooler\cooler-release.jks` 에 놓는다(USB 로 옮긴다).
2. `C:\Users\<사용자>\.gradle\gradle.properties` 에 `coolerReleaseStorePassword=…` 한 줄을 넣는다(집 노트북의 같은 파일에서 옮겨 적는다).
3. 평소처럼 `./gradlew assembleDebug` → `adb install -r app/build/outputs/apk/debug/app-debug.apk`.

`app/build.gradle.kts` 가 열쇠와 비밀번호를 찾으면 그 열쇠로 서명한다. **못 찾으면** 공개 `debug.keystore` 로 서명하고 패키지 이름에 `.debug` 를 붙인다 —
그 APK 는 진짜 앱 옆에 빈 앱으로 따로 깔린다(진짜 앱은 건드리지 못한다). 폰에 꿀메신저가 둘 보이면 이 경우다: 열쇠 준비가 안 된 것이다.
열쇠 없는 환경(원격 Claude 의 작업 공간 등)은 컴파일·단위 시험까지만 하고, 폰에 올릴 APK 는 푸시해서 GitHub Actions 가 만들게 한다.

## 흐름

- **PC 앞**: 고친다 → `assembleDebug` → `adb install -r`. 폰에 더 높은 판(GitHub 가 만든 뒤 커밋)이 깔려 있으면 설치가 거부된다 —
  먼저 `git pull` 한다. 그래도 낮은 판을 올려야 하면 `adb install -r -d`.
- **원격**: 고친다 → `master` 에 푸시 → Actions(`.github/workflows/release.yml`)가 단위 시험·빌드·서명 → Releases 에 `cooler-<판>.apk` 와 `update.json` →
  폰 설정의 「앱 업데이트」. 앱은 받은 APK 의 해시·패키지·판 번호·서명 지문을 확인한 뒤에만 설치 화면을 띄운다(`Updater.kt`).
- 앱과 상관없는 변경(문서, `pc/`, `relay/`, `tools/`)만 올리면 릴리스가 생기지 않는다.

## 한 번만 하는 전환 (옛 공개 열쇠 → 새 열쇠)

폰의 앱이 아직 옛 `debug.keystore` 서명이면 새 열쇠로 서명한 APK 가 덮어 깔리지 않는다. 계보(옛 열쇠가 새 열쇠를 보증)를 붙여 서명한 APK 를 한 번 깔면 넘어간다:

```
apksigner sign --ks app/debug.keystore --ks-key-alias androiddebugkey --ks-pass pass:android --key-pass pass:android \
  --next-signer --ks <열쇠> --ks-key-alias cooler --ks-pass env:KSPW --key-pass env:KSPW \
  --lineage <계보> --rotation-min-sdk-version 28 --out cooler-transition.apk app-debug.apk
```

그 뒤로는 계보 없이 새 열쇠만으로 서명한 APK 가 덮어 깔린다. 계보에서 옛 열쇠의 롤백 권한을 뺐으므로 옛 열쇠로 되돌아가지는 못한다.
전환 뒤에는 옛 `debug.keystore` 로 서명한 APK(예전에 만들어 둔 것)는 더 이상 폰의 앱에 깔리지 않는다.

## 바뀐 것

- `tools/release.py`(손으로 판을 올리고 릴리스 변종을 계보 서명해 올리던 계획)는 쓰지 않는다: GitHub Actions 와 커밋 수 판 번호로 바꿨다.
- `gradle.properties` 의 `coolerVersionCode`/`coolerVersionName` 은 없앴다: 커밋 수에서 나온다.
- 디버그 빌드에 무조건 붙이던 `.debug` 는 열쇠가 없을 때만 붙는다.
