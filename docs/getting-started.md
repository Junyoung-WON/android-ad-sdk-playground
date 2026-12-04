# 개발 환경과 샘플 앱 실행

최종 내용 갱신일: 2026-12-01

개발 환경을 구성하고 모의 서버에 연결해 샘플 앱을 실행하는 방법입니다. 아래 명령은 프로젝트 루트에서 실행합니다. 프로젝트의 목적과 구조는 [README](../README.md), SDK 연동은 [SDK 사용 가이드](sdk-guide.md)를 참고합니다.

## 개발 환경

| 항목 | 초기 구성 |
| --- | --- |
| Gradle 실행 JDK | 17 |
| Gradle Wrapper | 8.13 |
| Android Gradle Plugin | 8.11.1 |
| Kotlin | 2.2.21 |
| compileSdk / sample targetSdk | 36 / 36 |
| minSdk | 26, 기존 템플릿 기준 유지 |
| Java / Kotlin 바이트코드 | 11 |
| 샘플 UI | Android Views/XML, AppCompat 1.7.1, Material 1.13.0 |
| AndroidX Core KTX | 1.17.0 |
| SDK HTTP / 이미지 | OkHttp 4.12.0 / Coil 2.7.0 |
| 비동기 / JSON | Coroutines 1.10.2 / kotlinx.serialization JSON 1.9.0 |

버전은 [버전 카탈로그](../gradle/libs.versions.toml)에 고정합니다. 기존 템플릿의 Core 1.19.1은 API 37·AGP 9.1 이상을 요구해 빌드되지 않았습니다. 설치된 API 36·JDK 17에 맞춘 조합을 선택했으며, 근거와 한계는 [D-004](decisions.md#d-004--초기-프로젝트-세팅)에 기록했습니다. 최소 지원 API는 향후 SDK 연동 대상에 따라 재검토할 수 있습니다.

## 처음 실행하기

1. Android Studio에서 이 루트를 열고 Gradle JDK를 **JDK 17**로 설정합니다.
2. SDK Manager에서 **Android SDK Platform 36**, **Build-Tools 35.0.0**, **Platform-Tools**를 설치합니다. 가상 기기를 사용하려면 SDK Tools 탭의 **Android Emulator**도 설치합니다. 실행할 기기는 API 26 이상이어야 합니다.
3. Gradle Sync를 실행합니다. 최초 빌드에는 Google Maven·Maven Central·Gradle 배포 서버에 접근할 수 있어야 합니다.
4. 아래 절차로 가상 기기를 선택하고 실행 구성을 `sample-app`으로 선택해 Run 합니다. 서버를 연결하지 않아도 앱은 실행되며, 광고 요청은 아래 모의 서버 절차로 확인합니다.

## 가상 기기 선택과 실행

### Android Studio에서 실행하기

1. 프로젝트를 연 상태에서 **View → Tool Windows → Device Manager**를 엽니다.
2. 목록에서 실행할 가상 기기(AVD)를 찾습니다. 이 프로젝트에서 기기 테스트에 사용한 기기는 `Small_Phone_API_34`입니다. 다른 개발 환경에서는 이름이 다를 수 있습니다.
3. 해당 기기 행의 **▶** 버튼으로 부팅하고 Android 홈 화면이 나타날 때까지 기다립니다.
4. 상단 툴바의 실행 구성을 **sample-app**으로, 실행 대상 기기를 방금 부팅한 AVD로 선택합니다.
5. 상단의 **Run ▶**를 누릅니다. 샘플 앱을 빌드하고 선택한 기기에 설치한 뒤 실행합니다.

가상 기기만 부팅하는 것과 샘플 앱을 실행하는 것은 별개입니다. AVD를 만든 뒤 상단의 실행 대상에서 선택하고 Run을 눌러 에뮬레이터 부팅과 앱 실행을 함께 진행할 수도 있습니다.

목록이 비어 있으면 Device Manager의 **+ → Create Virtual Device**에서 휴대전화 프로필을 고르고 API 34 시스템 이미지를 내려받아 생성합니다. API 34는 이 프로젝트에서 검증한 실행 환경입니다. 빌드에 사용하는 compileSdk 36과 가상 기기의 API 레벨이 같을 필요는 없으며, 앱의 minSdk인 26 이상이어야 합니다.

절차의 기준은 Android 공식 문서의 [가상 기기 관리](https://developer.android.com/studio/run/managing-avds)와 [에뮬레이터에서 앱 실행](https://developer.android.com/studio/run/emulator)입니다.

### 터미널에서 실행하기

Android CLI가 설치된 환경에서는 다음 명령을 사용합니다. 설치하지 않았다면 위 Android Studio 절차로 실행할 수 있습니다.

```sh
android emulator list
android emulator start Small_Phone_API_34
adb devices
```

첫 명령의 목록에서 원하는 AVD 이름을 골라 start 인자에 넣습니다. `Small_Phone_API_34`는 이 개발 환경에 등록된 이름입니다. 실행 후 `adb devices`에서 `emulator-5554` 같은 기기의 상태가 `device`인지 확인합니다. `offline`이면 기기가 아직 사용 가능한 상태가 아니므로 부팅 완료 후 다시 확인합니다.

AVD 이름은 부팅할 가상 기기를 선택할 때 사용하고, ADB serial은 실행 중인 기기에 명령을 보낼 때 사용합니다. 예를 들어 `Small_Phone_API_34`와 `emulator-5554`는 같은 기기를 가리킬 수 있지만 서로 대신 넣는 값은 아닙니다. 기기의 serial은 실행할 때 달라질 수 있습니다.

### IDE의 가상 기기 목록이 비어 있을 때

기존에 쓰던 기기가 갑자기 사라져 보이면 먼저 `android emulator list`로 설정이 남아 있는지 확인합니다. CLI에는 목록이 있는데 IDE에서만 비어 있다면 기기 삭제와 IDE의 목록 조회 문제를 구분해야 합니다.

1. Android Studio를 정상 종료한 뒤 다시 열고 Device Manager 목록을 확인합니다. 이는 원인을 확정한 해결책이 아니라 IDE 상태를 다시 읽게 하는 첫 확인 절차입니다.
2. 계속 비어 있으면 **Tools → SDK Manager**의 Android SDK Location을 프로젝트 local.properties의 sdk.dir 및 CLI가 사용하는 SDK 경로와 비교합니다. 이 개발 환경의 경로는 `/Users/hodu/Library/Android/sdk`입니다. 다른 환경에서는 자신의 SDK 경로를 기준으로 비교합니다.
3. 별도 AVD 경로를 사용 중이면 IDE 실행 환경의 ANDROID_AVD_HOME과 ANDROID_USER_HOME 설정도 확인합니다. 기본 AVD 위치와 환경 변수의 의미는 [공식 경로 설명](https://developer.android.com/tools/variables)을 참고합니다.
4. 기기 추가도 계속 실패하면 IDE의 오류 메시지와 Help 메뉴에서 열 수 있는 idea.log를 확인합니다. 재시작만으로 원인이 해결됐다고 단정하지 않습니다.

`adb devices`의 `offline`은 실행 중인 기기와의 연결 상태이며 저장된 AVD 목록과는 다릅니다. IDE의 목록 조회와 ADB 연결 문제는 나눠 확인합니다. 연결 문제가 계속되면 **Tools → Troubleshoot Device Connections**의 ADB 재시작 절차를 참고할 수 있습니다. 이는 연결된 디버깅 세션에도 영향을 주므로 작업을 마친 뒤 수행합니다. [Android 공식 연결 문제 해결 안내](https://developer.android.com/studio/run/device#troubleshoot-device-connection)

2026-12-01 조사에서는 CLI에 기존 AVD 6개가 조회됐고 각 설정 파일과 시스템 이미지 경로도 존재했습니다. SDK 경로는 프로젝트와 CLI에서 같았지만 실행 중인 기기는 offline이었습니다. 이후 사용자가 IDE 재시작으로 목록이 복구됐다고 보고했습니다. 빈 목록과 기기 추가 실패의 직접 원인은 확정하지 못했습니다.

### 이미 실행 중이라는 오류가 나지만 기기를 사용할 수 없을 때

오류에 표시된 현재 PID를 `ps -p PID -o pid=,comm=,args=`로 확인합니다. PID 부분은 오류에 나온 실제 값으로 바꾸고, 명령줄의 `-avd` 뒤 이름이 종료하려는 기기인지 대조합니다. 과거 기록의 PID를 그대로 사용하지 않습니다.

해당 프로세스에 `kill -TERM PID`로 종료 신호를 보내고 프로세스가 사라졌는지 확인한 뒤 다시 실행합니다. 종료되지 않을 때만 확인한 그 프로세스를 강제 종료합니다. 기기 설정이나 데이터를 지우는 절차는 아닙니다.

Android CLI가 부팅 성공을 출력했는데 곧 프로세스가 사라지는 경우에는 SDK 실행기로 직접 실행해 비교할 수 있습니다. 다음은 macOS의 기본 SDK 경로를 사용하는 예입니다. SDK 위치와 AVD 이름이 다르면 해당 부분을 바꾸고, 실행한 터미널은 기기 사용 중 열어 둡니다.

```sh
"$HOME/Library/Android/sdk/emulator/emulator" -avd Medium_Phone -no-snapshot-load
```

`-no-snapshot-load`는 저장된 스냅샷을 불러오지 않고 부팅하는 옵션이며 기존 앱과 기기 데이터를 초기화하지 않습니다. [공식 에뮬레이터 실행 옵션](https://developer.android.com/studio/run/emulator-commandline#startup-options)을 참고합니다. 실행 후에는 `adb devices`의 device 상태뿐 아니라 `adb -s SERIAL emu avd name`과 `adb -s SERIAL shell getprop sys.boot_completed`로 기기 이름과 부팅 완료 값 1을 확인합니다. SERIAL은 현재 기기의 실제 serial로 바꿉니다.

## 빌드와 설치

로컬 SDK 경로는 Android Studio가 생성하는 `local.properties`로 지정합니다. CLI에서 필요한 경우 다음처럼 로컬 경로를 직접 설정할 수 있습니다. 이 파일은 Git에서 제외됩니다.

```properties
sdk.dir=/absolute/path/to/Android/sdk
```

macOS/Linux 빌드:

```sh
./gradlew :sample-app:assembleDebug :ad-sdk:assembleDebug
```

- APK: `sample-app/build/outputs/apk/debug/sample-app-debug.apk`
- AAR: `ad-sdk/build/outputs/aar/ad-sdk-debug.aar`

기기 한 대를 연결한 CLI 설치·실행:

```sh
./gradlew :sample-app:installDebug
adb shell am start -n io.github.junyoungwon.androidadsdkplayground/.MainActivity
```

여러 기기가 연결돼 있을 때 터미널에서 한 기기에만 설치하려면, APK를 빌드한 뒤 `adb devices`에 나온 serial을 직접 지정합니다.

```sh
adb -s emulator-5554 install -r sample-app/build/outputs/apk/debug/sample-app-debug.apk
adb -s emulator-5554 shell am start -n io.github.junyoungwon.androidadsdkplayground/.MainActivity
```

모의 서버 포트 연결도 같은 기기를 지정해 `adb -s emulator-5554 reverse tcp:8080 tcp:8080`으로 실행합니다. Android Studio에서는 상단 실행 대상을 선택하면 됩니다. Windows에서는 `./gradlew` 대신 `gradlew.bat`를 사용합니다. Android CLI는 개발 편의 도구이며 빌드 필수 조건은 아닙니다.

## 모의 서버와 배너 확인

Python 3.9 이상에서 별도 터미널을 열어 서버를 실행하고, 연결된 Android 기기의 루프백 포트를 연결합니다. 에뮬레이터·USB 기기에서 같은 방법을 사용할 수 있습니다.

```sh
python3 mock-server/server.py
adb reverse tcp:8080 tcp:8080
```

기본 주소는 `http://127.0.0.1:8080/ads`입니다. 서버는 개발 컴퓨터의 `127.0.0.1:8080`에서만 수신합니다. 포트가 사용 중이면 `--port 8081`처럼 변경하고 reverse·앱 주소도 같은 포트로 맞춥니다. 기기를 다시 연결하거나 서버 포트를 바꾸면 reverse 설정을 확인합니다.

1. 앱에서 **정상 이미지 배너 → 로드**를 누릅니다.
2. 로드 완료 안내가 표시돼도 배너 영역은 비어 있습니다.
3. **광고 표시**를 누르면 합성 이미지와 광고 라벨이 나타납니다. 이 동작을 노출 집계로 취급하지 않습니다.
4. **해제**는 배너를 완전히 종료합니다. **새 배너**로 새 객체를 만든 뒤 다시 로드할 수 있습니다.

화면 회전과 광고 교체, 노출 조건 및 전송 재시도의 확인 절차는 [테스트 가이드](testing.md)를 참고합니다.

실행 중이던 서버는 수정 사항을 자동 반영하지 않으므로 재시작합니다. 기존 8080 서버를 유지하려면 별도로 `python3 mock-server/server.py --port 8081`, `adb reverse tcp:8081 tcp:8081`을 실행하고 앱 주소를 `http://127.0.0.1:8081/ads`로 바꿉니다.

`NETWORK` 오류에 `Failed to connect`가 포함되면 서버 실행과 기기의 포트 연결을 각각 확인합니다. 앱의 주소가 어느 포트를 가리키는지도 확인해야 합니다. `adb reverse --list`가 비어 있으면 연결을 다시 설정합니다. 예를 들어 앱 주소가 `http://127.0.0.1:8084/ads`이고 개발 컴퓨터의 서버는 8080에서 실행 중이라면 `adb reverse tcp:8084 tcp:8080`으로 연결할 수 있습니다. 첫 포트는 기기, 두 번째 포트는 개발 컴퓨터의 포트입니다. 기기를 다시 연결한 뒤에는 reverse 상태를 재확인합니다.

슬라이더를 3초로 설정해도 즉시 완료된다면 앱 주소의 서버가 최신 프로세스인지 먼저 확인합니다. 소스 파일만 수정하고 서버를 재시작하지 않으면 이전 서버는 `delayMs`를 무시할 수 있습니다. 다음 요청은 광고 데이터 응답까지 약 3초 이상 걸려야 합니다.

```sh
curl -sS -o /dev/null -w 'response time: %{time_total}s\n' 'http://127.0.0.1:8080/ads?placementId=demo-banner&delayMs=3000'
```

2026-11-23에는 구버전 8080 서버가 약 0.003초에 응답하는 현상을 재현했습니다. 해당 서버를 최신 코드로 재시작한 뒤 서버 응답 약 3.008초, 샘플의 로드 시작부터 성공 콜백까지 약 3.301초를 확인했습니다. 이미지 준비가 추가되므로 전체 로드는 지정한 서버 응답 지연보다 길 수 있습니다.

| 모의 응답 | 기대 결과 |
| --- | --- |
| 정상 이미지 배너 | 준비 완료 후 명시적 광고 표시 가능 |
| 광고 없음 | `NO_FILL` |
| 서버 오류 | `HTTP_ERROR` |
| 잘못된 응답 | `INVALID_RESPONSE` |
| 이미지 준비 실패 | `IMAGE_LOAD`, 성공 콜백 없음 |
| 응답 지연 · 시간 초과 | `TIMEOUT` |

서버를 종료한 뒤 로드하면 통신 장애를 관찰할 수 있습니다. 지연 응답 중 다시 로드하거나 해제해 이전 결과가 반영되지 않는지도 확인할 수 있습니다. 서버 종료는 터미널의 Ctrl+C, reverse 해제는 `adb reverse --remove tcp:8080`입니다.

Debug 샘플은 `127.0.0.1`의 HTTP만 예외로 허용합니다. SDK와 Release 앱에 전역 HTTP 허용을 추가하지 않았습니다. 다른 서버를 사용하려면 HTTPS와 호스트 앱의 네트워크 정책을 확인합니다.
